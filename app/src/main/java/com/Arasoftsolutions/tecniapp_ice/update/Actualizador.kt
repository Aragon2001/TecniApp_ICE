package com.Arasoftsolutions.tecniapp_ice.update

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import androidx.annotation.StringRes
import com.Arasoftsolutions.tecniapp_ice.BuildConfig
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** En qué va la actualización. Lo muestran [ActualizacionSheet] y la barra de avisos. */
sealed interface Paso {
    data object Inactivo : Paso
    data object Buscando : Paso
    data object AlDia : Paso
    data class Descargando(val info: UpdateInfo, val bajado: Long, val total: Long) : Paso
    data class Comprobando(val info: UpdateInfo) : Paso
    data class FaltaPermiso(val info: UpdateInfo) : Paso
    /** Descargada y comprobada; [aviso] explica por qué no terminó un intento anterior. */
    data class Lista(val info: UpdateInfo, @StringRes val aviso: Int? = null) : Paso
    data class Instalando(val info: UpdateInfo) : Paso
    /** El sistema pide que la persona confirme. */
    data class PorConfirmar(val info: UpdateInfo, val pantalla: Intent) : Paso
    data class Fallo(@StringRes val motivo: Int) : Paso

    /**
     * Ya no se puede seguir en la versión anterior. Sin señal o con una descarga a medias se trabaja mientras tanto, y
     * también si el teléfono no admite la instalación: eso no lo resuelve la persona y no puede quedarse sin atender.
     */
    val obliga: Boolean get() = when (this) {
        is Lista -> aviso == null || aviso == R.string.update_falla_cancelada || aviso == R.string.update_falla_espacio
        is FaltaPermiso, is Instalando, is PorConfirmar -> true
        else -> false
    }
}

/** Busca, descarga e instala. La pantalla y el trabajo en segundo plano comparten el mismo avance. */
object Actualizador {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.IO + ErrorReporter.handler)
    private val uno = Mutex()
    private val _paso = MutableStateFlow<Paso>(Paso.Inactivo)
    val paso: StateFlow<Paso> = _paso.asStateFlow()
    private var tarea: Job? = null

    /** La hoja está a la vista: sobra el aviso en la barra. */
    @Volatile var aLaVista = false
    @Volatile private var sesion = SIN_SESION
    @Volatile private var pantallas = 0

    /** Instalar cierra la app: solo se hace sin preguntar cuando no queda ninguna pantalla abierta. */
    fun iniciar(app: Application) = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(a: Activity, b: Bundle?) { pantallas++ }
        override fun onActivityDestroyed(a: Activity) { pantallas-- }
        override fun onActivityStarted(a: Activity) = Unit
        override fun onActivityResumed(a: Activity) = Unit
        override fun onActivityPaused(a: Activity) = Unit
        override fun onActivityStopped(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
    })

    /** Desde la pantalla. Si ya hay algo en marcha, solo se observa. */
    fun buscar(context: Context) {
        val app = context.applicationContext
        if (tarea?.isActive == true || uno.isLocked) return
        tarea = ambito.launch { revisar(app) }
    }

    /** `false` si no se pudo consultar o descargar y conviene reintentar. */
    suspend fun revisar(app: Context): Boolean = uno.withLock {
        val guardado = DataStoreManager.getInstance(app)
        _paso.value = Paso.Buscando
        when (val r = GithubUpdateChecker(BuildConfig.UPDATE_JSON_URL).checkForUpdate(BuildConfig.VERSION_CODE)) {
            is UpdateCheckResult.Error -> { _paso.value = Paso.Fallo(R.string.update_check_failed); false }
            UpdateCheckResult.UpToDate -> { guardado.setPendingUpdateInfo(null); _paso.value = Paso.AlDia; true }
            is UpdateCheckResult.UpdateAvailable -> { guardado.setPendingUpdateInfo(r.info); preparar(app, r.info) }
        }
    }

    private suspend fun preparar(app: Context, info: UpdateInfo): Boolean {
        var avisado = -1
        val r = try {
            UpdateDownloader.ensureDownloaded(app, info, alComprobar = { _paso.value = Paso.Comprobando(info) }) { bajado, total ->
                _paso.value = Paso.Descargando(info, bajado, total)
                val porcentaje = if (total > 0) (bajado * 100 / total).toInt() else 0
                if (!aLaVista && porcentaje != avisado) {
                    avisado = porcentaje
                    UpdateNotifications.progreso(app, info.versionName, porcentaje)
                }
            }
        } finally {
            UpdateNotifications.cancel(app, UpdateNotifications.NOTIF_ID_PROGRESO)
        }
        if (r is Descarga.Fallo) { _paso.value = Paso.Fallo(r.motivo); return false }
        when {
            !UpdateInstaller.canInstall(app) -> {
                _paso.value = Paso.FaltaPermiso(info)
                if (!aLaVista) UpdateNotifications.notifyInstallPermissionRequired(app)
            }
            pantallas == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> instalarAhora(app, info)
            else -> lista(app, info)
        }
        return true
    }

    private fun lista(app: Context, info: UpdateInfo, @StringRes aviso: Int? = null) {
        _paso.value = Paso.Lista(info, aviso)
        if (!aLaVista) UpdateNotifications.notifyInstallReady(app, info.versionName)
    }

    /** La persona tocó «Instalar». */
    fun instalar(context: Context, info: UpdateInfo) {
        val app = context.applicationContext
        if (tarea?.isActive == true) return
        tarea = ambito.launch {
            uno.withLock {
                if (UpdateInstaller.canInstall(app)) instalarAhora(app, info) else _paso.value = Paso.FaltaPermiso(info)
            }
        }
    }

    private suspend fun instalarAhora(app: Context, info: UpdateInfo) {
        val apk = (UpdateDownloader.ensureDownloaded(app, info) as? Descarga.Lista)?.apk
        if (apk == null) { _paso.value = Paso.Fallo(R.string.update_download_failed); return }
        _paso.value = Paso.Instalando(info)
        if (!UpdateInstaller.install(app, apk) { sesion = it }) { sesion = SIN_SESION; lista(app, info, R.string.update_install_failed) }
    }

    /** La pantalla del sistema ya se abrió: que no se abra otra vez al volver. */
    fun confirmacionAbierta(p: Paso.PorConfirmar) { _paso.compareAndSet(p, Paso.Instalando(p.info)) }

    /** Respuesta del sistema a la instalación. Las de un intento anterior no cuentan. */
    internal fun alResponder(app: Context, idSesion: Int, estado: Int, pantalla: Intent?) {
        val info = when (val p = _paso.value) {
            is Paso.Instalando -> p.info
            is Paso.PorConfirmar -> p.info
            else -> return
        }
        if (idSesion != sesion) return
        when (estado) {
            PackageInstaller.STATUS_SUCCESS -> return
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                if (pantalla != null && aLaVista) _paso.value = Paso.PorConfirmar(info, pantalla) else lista(app, info)
            else -> { sesion = SIN_SESION; lista(app, info, motivo(estado)) }
        }
    }

    @StringRes
    internal fun motivo(estado: Int): Int = when (estado) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> R.string.update_falla_cancelada
        PackageInstaller.STATUS_FAILURE_BLOCKED -> R.string.update_falla_bloqueada
        PackageInstaller.STATUS_FAILURE_STORAGE -> R.string.update_falla_espacio
        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> R.string.update_falla_conflicto
        else -> R.string.update_install_failed
    }

    private const val SIN_SESION = -1
}
