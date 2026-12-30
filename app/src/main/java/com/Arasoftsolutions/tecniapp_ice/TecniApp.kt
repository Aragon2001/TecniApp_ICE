package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.LugarEnSesion
import kotlinx.coroutines.CancellationException
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncState
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.Database.sync.RtdbNodeResolver
import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaNotifications
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncWorker
import com.Arasoftsolutions.tecniapp_ice.network.NetworkHealthMonitor
import com.Arasoftsolutions.tecniapp_ice.ui.common.NetworkAlertManager
import com.Arasoftsolutions.tecniapp_ice.update.Actualizador
import com.Arasoftsolutions.tecniapp_ice.update.UpdateNotifications
import com.Arasoftsolutions.tecniapp_ice.update.UpdateWorker
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.worker.VehiculoReminderWorker
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TecniApp : Application() {
    /** Para lo que debe terminar aunque se cierre la pantalla que lo pidió. */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + ErrorReporter.handler)
    private val networkAlertManager by lazy { NetworkAlertManager(this) }
    private val roomRepository by lazy { RoomRepository.getInstance(this) }

    // Debounce de los listeners realtime ( .B). Adjuntar un ChildEventListener
    // reenvía un onChildAdded por CADA hijo existente del nodo (re-fetch completo). Antes se
    // desconectaba en cada onStop y se re-adjuntaba en cada onStart, así que cada vez que el técnico
    // reabría la app se re-descargaba todo el inventario/luminarias del alcance. Ahora la desconexión
    // se retrasa: reaperturas rápidas cancelan el stop pendiente y NO re-adjuntan (los listeners
    // siguen vivos). Si el proceso muere durante la espera, el listener se limpia solo (sin fuga).
    @Volatile
    private var realtimeActive = false
    private var realtimeStopJob: Job? = null
    private val lugarEnSesion by lazy { LugarEnSesion(applicationScope, roomRepository) }

    override fun onCreate() {
        super.onCreate()
        com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores.iniciar(this)
        ErrorReporter.install(this)
        applicationScope.launch(Dispatchers.IO) { ErrorReporter.registrarCierresDelSistema(this@TecniApp) }
        RtdbNodeResolver.init(this)
        AveriasSyncState.init(this)
        com.Arasoftsolutions.tecniapp_ice.ui.averias.ZonasAtencion.init(this)
        android.util.Log.d("TecniApp", "Application onCreate() ejecutado")
        AveriaNotifications.ensureChannel(this)
        UpdateNotifications.ensureChannel(this)
        Actualizador.iniciar(this)
        networkAlertManager.start()
        NetworkHealthMonitor.getInstance(this)
        enableFirebasePersistence()
        val dataStore = DataStoreManager.getInstance(this)
        applicationScope.launch {
            val darkThemeEnabled = dataStore.darkThemeEnabled.first()
            val mode = if (darkThemeEnabled) {
                AppCompatDelegate.MODE_NIGHT_YES
            } else {
                AppCompatDelegate.MODE_NIGHT_NO
            }
            withContext(Dispatchers.Main.immediate) {
                AppCompatDelegate.setDefaultNightMode(mode)
            }
        }
        // Se dispara al arrancar y tras iniciar sesión; antes, quien entraba por primera vez se
        // quedaba sin sincronización periódica ni tiempo real hasta reiniciar la app.
        FirebaseAuth.getInstance().addAuthStateListener { auth ->
            if (auth.currentUser == null) {
                detenerTiempoReal(espera = 0L)
                return@addAuthStateListener
            }
            applicationScope.launch {
                AveriasSyncWorker.schedule(this@TecniApp)
                VehiculoReminderWorker.scheduleDaily(this@TecniApp)
            }
        }

        UpdateWorker.schedule(this)
        UpdateWorker.triggerNow(this)
        registerRealtimeSyncObserver()
    }

    private fun enableFirebasePersistence() {
        val urls = listOf(
            "https://tecniapp-ice-user.firebaseio.com",
            "https://tecniapp-ice-datosgenerales.firebaseio.com",
            "https://tecniapp-ice-personal.firebaseio.com/",
            "https://tecniapp-ice-materiales.firebaseio.com/",
            "https://tecniapp-ice-inventario.firebaseio.com/",
            "https://tecniapp-ice-luminarias.firebaseio.com/"
        )

        // Inventario y luminarias se consultan acotados (un vehículo, una agencia) y la
        // persistencia guarda en disco lo registrado sin señal hasta poder enviarlo.
        // Se evita en medidores/localizaciones/averías, de alto volumen, para prevenir OOM al rehidratar caché SQLite de Firebase.

        urls.forEach { url ->
            runCatching {
                FirebaseDatabase.getInstance(url).setPersistenceEnabled(true)
            }.onFailure { error ->
                android.util.Log.w("TecniApp", "No se pudo habilitar persistencia en $url", error)
            }
        }
    }

    private fun registerRealtimeSyncObserver() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = iniciarTiempoReal()

            // No desconectar de inmediato: el técnico suele volver enseguida (una llamada, el mapa).
            override fun onStop(owner: LifecycleOwner) = detenerTiempoReal(REALTIME_KEEPALIVE_MS)
        })
    }

    /** También lo llama la pantalla principal: tras iniciar sesión el proceso ya estaba visible. */
    fun iniciarTiempoReal() {
        realtimeStopJob?.cancel()
        realtimeStopJob = null
        if (realtimeActive) return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        realtimeActive = true
        OrdenesSap.olvidar()
        lugarEnSesion.iniciar(uid)
        applicationScope.launch(Dispatchers.IO) {
            try {
                realtimeActive = !roomRepository.obtenerUsuario(uid).esperaAprobacion && roomRepository.startRealtimeSyncForScope(roomRepository.buildUserScope(uid))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Sin tiempo real la app funciona con la sincronización normal; se reintenta al
                // volver a abrirla.
                realtimeActive = false
                ErrorReporter.registrar("tiempo real", e)
            }
        }
    }

    private fun detenerTiempoReal(espera: Long) {
        realtimeStopJob?.cancel()
        if (!realtimeActive) return
        realtimeStopJob = applicationScope.launch {
            delay(espera)
            roomRepository.stopRealtimeSync()
            lugarEnSesion.detener()
            realtimeActive = false
        }
    }

    companion object {
        // Margen que los listeners realtime permanecen vivos tras pasar a segundo plano, para que
        // reaperturas rápidas no disparen un re-fetch completo del nodo escopeado.
        private const val REALTIME_KEEPALIVE_MS = 7 * 60_000L
    }
}
