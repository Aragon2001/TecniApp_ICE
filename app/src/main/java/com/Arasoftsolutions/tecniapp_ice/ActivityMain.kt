/**
 * TecniApp ICE © 2025 Arasoft Solutions
 * Todos los derechos reservados.
 * Desarrollado para el Instituto Costarricense de Electricidad (ICE).
 */
package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.registro.EsperaActivity
import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.Rechazos
import com.Arasoftsolutions.tecniapp_ice.session.permisos
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.InventarioFragment
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.AvisosPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaDeepLink
import java.time.LocalDate
import com.google.android.material.snackbar.Snackbar
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomnavigation.BottomNavigationView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import androidx.navigation.NavOptions
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.navigateUp
import androidx.navigation.ui.setupActionBarWithNavController
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityMainBinding
import com.Arasoftsolutions.tecniapp_ice.notifications.VehiculoNotifications
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.permissions.PermissionInitializer
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CasoCompartido
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionNotifications
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncWorker
import com.Arasoftsolutions.tecniapp_ice.ui.legal.StructuredTextFormatter
import com.Arasoftsolutions.tecniapp_ice.ui.legal.StructuredTextParser
import com.Arasoftsolutions.tecniapp_ice.ui.legal.renderStructuredContent
import com.Arasoftsolutions.tecniapp_ice.fcm.TokenAvisos
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroEtm
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.faltaRegistroEtm
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.showRegistroVehiculoPendienteDialog
import com.Arasoftsolutions.tecniapp_ice.ui.guia.Recorrido
import com.Arasoftsolutions.tecniapp_ice.update.ActualizacionSheet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import com.Arasoftsolutions.tecniapp_ice.update.UpdateWorker
import com.Arasoftsolutions.tecniapp_ice.update.Paso
import com.Arasoftsolutions.tecniapp_ice.update.Actualizador
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.DialogFragment
import com.Arasoftsolutions.tecniapp_ice.update.UpdateNotifications
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

class ActivityMain : AppCompatActivity() {

    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var binding: ActivityMainBinding
    private lateinit var auth: FirebaseAuth
    private lateinit var repository: RoomRepository
    private val dataStore by lazy { DataStoreManager.getInstance(applicationContext) }
    private lateinit var permissionInitializer: PermissionInitializer


    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        if (firebaseAuth.currentUser == null) {
            navigateToLogin()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ensureTermsAccepted()
        checkPendingUpdate()

        setSupportActionBar(binding.appBarMain.toolbar)

        auth = FirebaseAuth.getInstance()
        repository = RoomRepository.getInstance(applicationContext)
        permissionInitializer = PermissionInitializer(this, dataStore)

        lifecycleScope.launch(ErrorReporter.handler) { loadUserDataFromDatabase() }
        lifecycleScope.launch(ErrorReporter.handler) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ErrorReporter.errores.collect {
                    Snackbar.make(binding.root, if (Rechazos.es(it)) R.string.error_sin_permiso else R.string.error_operacion_fallida, Snackbar.LENGTH_LONG).show()
                }
            }
        }

        val currentUser = auth.currentUser
        if (currentUser != null) {
            triggerInitialAveriasSyncIfIdle()
            lifecycleScope.launch(ErrorReporter.handler) { TokenAvisos.registrar(applicationContext) }
        }

        permissionInitializer.initializeIfNeeded()

        val navController = findNavController(R.id.nav_host_fragment_content_main)
        appBarConfiguration = AppBarConfiguration(pestanas)
        setupActionBarWithNavController(navController, appBarConfiguration)

        // La pestaña se marca al llegar al destino, no al tocarla: el registro del
        // vehículo puede impedir la navegación.
        binding.barraNavegacion.setOnItemSelectedListener { item ->
            irAPestana(item.itemId)
            false
        }
        navController.addOnDestinationChangedListener { _, destino, _ ->
            val pestana = destino.id.takeIf { it in pestanas } ?: R.id.nav_mas
            binding.barraNavegacion.menu.findItem(pestana)?.isChecked = true
            ajustarCabecera(enInicio = destino.id == R.id.nav_home)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            // Con el teclado abierto la barra solo quitaría espacio al formulario.
            if (binding.barraNavegacion is BottomNavigationView) {
                binding.barraNavegacion.isVisible = !insets.isVisible(WindowInsetsCompat.Type.ime())
            }
            insets
        }

        handleIntentNavigation(intent)
        currentUser?.uid?.let { uid ->
            lifecycleScope.launch(ErrorReporter.handler) {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    RoomRepository.getInstance(applicationContext).observarUsuario(uid).collect { u ->
                        binding.barraNavegacion.menu.findItem(R.id.nav_averias)?.isVisible = u.permisos().veAverias
                    }
                }
            }
        }
        recorrido = Recorrido(this, binding.barraNavegacion)
        val paso = savedInstanceState?.takeIf { it.containsKey(PASO) }?.getInt(PASO)
        if (currentUser != null) binding.barraNavegacion.doOnLayout { recorrido.ofrecer(paso) }
    }

    private lateinit var recorrido: Recorrido
    fun verRecorrido() = recorrido.empezar()
    internal fun irDesdeElRecorrido(id: Int) = irAPestana(id)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        recorrido.paso?.let { outState.putInt(PASO, it) }
    }

    private val pestanas = setOf(
        R.id.nav_home,
        R.id.nav_averias,
        R.id.averiasMapFragment,
        R.id.nav_mi_vehiculo,
        R.id.nav_mas
    )

    /** Inicio dibuja su propia cabecera azul hasta la barra de estado. */
    private fun ajustarCabecera(enInicio: Boolean) {
        binding.appBarMain.toolbar.isVisible = !enInicio
        window.statusBarColor =
            ContextCompat.getColor(this, if (enInicio) R.color.hero else R.color.background)
        val diaClaro = resources.getBoolean(R.bool.barra_clara)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = diaClaro && !enInicio
            isAppearanceLightNavigationBars = diaClaro
        }
    }

    private fun irAPestana(id: Int) {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        if (navController.currentDestination?.id == id) return
        validarEtmAntesDeNavegar(id) {
            if (!navController.popBackStack(id, false)) {
                navController.navigate(id, null, opcionesDePestana(navController.graph.startDestinationId))
            }
        }
    }

    /** Abre una sección encima de la actual, para que Atrás regrese a donde se estaba. */
    fun abrirSeccion(id: Int) {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        validarEtmAntesDeNavegar(id) {
            navController.navigate(id, null, opcionesBase().build())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentNavigation(intent)
    }

    private fun handleIntentNavigation(intent: Intent?) {
        if (intent == null) return

        // Un caso compartido desde otra aplicación: la lista abre «Nueva avería» con sus datos.
        if (CasoCompartido.hay()) {
            val navController = findNavController(R.id.nav_host_fragment_content_main)
            if (navController.currentDestination?.id != R.id.nav_averias) {
                navController.navigate(R.id.nav_averias, null, opcionesDePestana(navController.graph.startDestinationId))
            }
            return
        }

        if (intent.getBooleanExtra(UpdateNotifications.EXTRA_ABRIR, false)) {
            intent.removeExtra(UpdateNotifications.EXTRA_ABRIR)
            actualizacionMostrada = true
            window.decorView.post { ActualizacionSheet.mostrar(supportFragmentManager) }
            return
        }

        // Acción "Abrir mapa" de la notificación: muestra el mismo diálogo de apps de
        // mapa que el detalle (Field Maps / Google Maps / Waze / Navegar).
        if (intent.getBooleanExtra("openMapOptions", false)) {
            val lat = intent.getDoubleExtra("mapLat", 0.0)
            val lng = intent.getDoubleExtra("mapLng", 0.0)
            val label = intent.getStringExtra("mapLabel")
            intent.removeExtra("openMapOptions")
            intent.removeExtra("mapLat")
            intent.removeExtra("mapLng")
            intent.removeExtra("mapLabel")
            if (lat != 0.0 || lng != 0.0) {
                window.decorView.post { AveriaMapLauncher.show(this, lat, lng, label) }
            }
            return
        }

        val caseId = intent.getStringExtra("open_averia") ?: intent.getStringExtra("caseId")
        if (!caseId.isNullOrBlank() && intent.getBooleanExtra("openAveriaDetail", false)) {
            intent.removeExtra("open_averia")
            intent.removeExtra("caseId")
            intent.removeExtra("openAveriaDetail")
            AveriaDeepLink.pendingCaseId = caseId
            val navController = findNavController(R.id.nav_host_fragment_content_main)
            if (navController.currentDestination?.id != R.id.nav_averias) {
                navController.navigate(
                    R.id.nav_averias,
                    null,
                    opcionesDePestana(navController.graph.startDestinationId)
                )
            }
            return
        }

        // Programación asignada: desde la notificación local (extra open_programacion) o
        // desde el tap de un push en bandeja (data keys programacionId/destination).
        val programacionId = intent.getStringExtra(ProgramacionNotifications.EXTRA_OPEN_PROGRAMACION)
            ?: intent.getStringExtra("programacionId")
                ?.takeIf { intent.getStringExtra("destination") == "nav_programacion" }
        if (!programacionId.isNullOrBlank()) {
            intent.removeExtra(ProgramacionNotifications.EXTRA_OPEN_PROGRAMACION)
            intent.removeExtra("programacionId")
            intent.removeExtra("destination")
            ProgramacionDeepLink.pendingProgramacionId = programacionId
            val navController = findNavController(R.id.nav_host_fragment_content_main)
            if (navController.currentDestination?.id != R.id.nav_programacion) {
                navController.navigate(
                    R.id.nav_programacion,
                    null,
                    opcionesDePestana(navController.graph.startDestinationId)
                )
            }
            return
        }

        if (intent.getBooleanExtra(AvisosPlanilla.EXTRA_ABRIR, false)) {
            intent.removeExtra(AvisosPlanilla.EXTRA_ABRIR)
            for ((extra, destino) in listOf(AvisosPlanilla.EXTRA_INVENTARIO to R.id.nav_inventario, AvisosPlanilla.EXTRA_PROGRAMACION to R.id.nav_programacion)) {
                if (!intent.getBooleanExtra(extra, false)) continue
                intent.removeExtra(extra)
                InventarioFragment.abrirDescargo = destino == R.id.nav_inventario && intent.getBooleanExtra(AvisosPlanilla.EXTRA_DESCARGO, false)
                val nav = findNavController(R.id.nav_host_fragment_content_main)
                if (nav.currentDestination?.id != destino) nav.navigate(destino, null, opcionesDePestana(nav.graph.startDestinationId))
                return
            }
            intent.getIntExtra(AvisosPlanilla.EXTRA_DESTINO, 0).takeIf { it != 0 }?.let { destino ->
                intent.removeExtra(AvisosPlanilla.EXTRA_DESTINO)
                val nav = findNavController(R.id.nav_host_fragment_content_main)
                if (nav.currentDestination?.id != destino) nav.navigate(destino, null, opcionesDePestana(nav.graph.startDestinationId))
                return
            }
            PlanillaDeepLink.solicitud = intent.getStringExtra(AvisosPlanilla.EXTRA_SOLICITUD)
            PlanillaDeepLink.dia = intent.getStringExtra(AvisosPlanilla.EXTRA_DIA)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val navController = findNavController(R.id.nav_host_fragment_content_main)
            if (navController.currentDestination?.id != R.id.nav_planillas) {
                navController.navigate(R.id.nav_planillas, null, opcionesDePestana(navController.graph.startDestinationId))
            }
            return
        }

        if (intent.getBooleanExtra(VehiculoNotifications.EXTRA_OPEN_MIVEHICULO, false)) {
            intent.removeExtra(VehiculoNotifications.EXTRA_OPEN_MIVEHICULO)
            val navController = findNavController(R.id.nav_host_fragment_content_main)
            if (navController.currentDestination?.id != R.id.nav_mi_vehiculo) {
                navController.navigate(
                    R.id.nav_mi_vehiculo,
                    null,
                    opcionesDePestana(navController.graph.startDestinationId)
                )
            }
        }
    }

    private fun validarEtmAntesDeNavegar(destinationId: Int, onContinue: () -> Unit) {
        val requiereEtm = destinationId == R.id.nav_averias ||
            destinationId == R.id.averiasMapFragment ||
            destinationId == R.id.nav_luminarias ||
            destinationId == R.id.nav_programacion
        if (!RegistroEtm.activo || !requiereEtm) {
            onContinue()
            return
        }
        requireEtmOrShowDialog(continuar = onContinue)
    }

    private fun getCurrentNavFragment(): androidx.fragment.app.Fragment? {
        val navHost = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment_content_main)
        return navHost?.childFragmentManager?.primaryNavigationFragment
    }

    private fun requireEtmOrShowDialog(continuar: () -> Unit) {
        lifecycleScope.launch(ErrorReporter.handler) {
            val uid = auth.currentUser?.uid ?: return@launch
            if (repository.faltaRegistroEtm(uid)) {
                val currentFragment = getCurrentNavFragment()
                currentFragment?.showRegistroVehiculoPendienteDialog(
                    onRegistroGuardado = { continuar() },
                    onNoVehiculo = { /* mantener bloqueado */ }
                )
                return@launch
            }

            continuar()
        }
    }

    private fun triggerInitialAveriasSyncIfIdle() {
        val workManager = WorkManager.getInstance(applicationContext)
        lifecycleScope.launch(ErrorReporter.handler) {
            val infos = workManager
                .getWorkInfosForUniqueWorkFlow(AveriasSyncWorker.UNIQUE_MANUAL_WORK)
                .first()
            val hasActive = infos.any { info ->
                info.state == WorkInfo.State.ENQUEUED ||
                    info.state == WorkInfo.State.RUNNING ||
                    info.state == WorkInfo.State.BLOCKED
            }
            if (!hasActive) {
                AveriasSyncWorker.triggerNow(applicationContext)
            }
        }
    }

    /** Todos trabajan con la misma versión: al haber otra se pide instalarla, pero nunca encima de un formulario abierto. */
    private fun checkPendingUpdate() {
        lifecycleScope.launch(ErrorReporter.handler) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Actualizador.paso.value.let { if (it is Paso.Inactivo || it is Paso.AlDia || it is Paso.Fallo) UpdateWorker.triggerNow(applicationContext) }
                combine(dataStore.pendingUpdateInfo, Actualizador.paso) { info, paso -> info to paso.obliga }.distinctUntilChanged().collectLatest { (info, obliga) ->
                    if (info == null) return@collectLatest
                    if (!info.isNewerThan(BuildConfig.VERSION_CODE)) {
                        dataStore.setPendingUpdateInfo(null)
                        return@collectLatest
                    }
                    if (actualizacionMostrada && !obliga) return@collectLatest
                    while (hayFormulario(supportFragmentManager)) delay(ESPERA_FORMULARIO_MS)
                    actualizacionMostrada = true
                    ActualizacionSheet.mostrar(supportFragmentManager)
                }
            }
        }
    }

    private fun hayFormulario(fm: FragmentManager): Boolean = fm.fragments.any {
        (it is DialogFragment && it.tag != ActualizacionSheet.TAG && it.dialog?.isShowing == true) || (it.isAdded && hayFormulario(it.childFragmentManager))
    }

    private suspend fun loadUserDataFromDatabase() {
        val uid = auth.currentUser?.uid
        val user: UserEntity? = if (uid != null) {
            repository.obtenerUsuario(uid)
        } else {
            null
        }

        if (user == null) Log.e("ActivityMain", "No se encontró usuario en la base local.")
        if (user.esperaAprobacion && !isFinishing) {
            startActivity(Intent(this, EsperaActivity::class.java))
            finish()
        }
    }

    private fun opcionesBase(): NavOptions.Builder =
        NavOptions.Builder()
            .setLaunchSingleTop(true)
            .setEnterAnim(R.anim.nav_enter_anim)
            .setExitAnim(R.anim.nav_exit_anim)
            .setPopEnterAnim(R.anim.nav_enter_anim)
            .setPopExitAnim(R.anim.nav_exit_anim)

    private fun opcionesDePestana(startDestinationId: Int): NavOptions =
        opcionesBase()
            .setPopUpTo(startDestinationId, inclusive = false)
            .build()

    override fun onSupportNavigateUp(): Boolean {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        return navController.navigateUp(appBarConfiguration) || super.onSupportNavigateUp()
    }

    override fun onResume() {
        super.onResume()
        if (auth.currentUser == null) {
            navigateToLogin()
            return
        }
        lifecycleScope.launch(ErrorReporter.handler) { loadUserDataFromDatabase() }
    }

    override fun onStart() {
        super.onStart()
        (application as TecniApp).iniciarTiempoReal()
        auth.addAuthStateListener(authStateListener)
    }

    override fun onStop() {
        super.onStop()
        auth.removeAuthStateListener(authStateListener)
    }

    private fun navigateToLogin() {
        if (isFinishing) return
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun ensureTermsAccepted() {
        val prefs = getSharedPreferences("TecniAppPrefs", MODE_PRIVATE)
        if (prefs.getBoolean("termsAccepted", false)) {
            return
        }

        val consentView = layoutInflater.inflate(R.layout.dialog_terms, null)
        val replacements = mapOf(
            "year" to Calendar.getInstance().get(Calendar.YEAR).toString(),
            "supportEmail" to getString(R.string.privacy_policy_contact_email)
        )
        val termsContent = runCatching {
            val termsDocument = StructuredTextParser.parse(
                context = this,
                xmlRes = R.xml.terms_of_use,
                replacements = replacements
            )
            StructuredTextFormatter.buildDocument(
                context = this,
                document = termsDocument,
                includeIntro = true,
                includeFooter = true
            )
        }.getOrElse { error ->
            Log.e("ActivityMain", "Error al cargar los términos", error)
            getString(R.string.structured_text_parse_error)
        }
        consentView.findViewById<TextView>(R.id.textTermsContent)
            .renderStructuredContent(termsContent)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.terms_title)
            .setView(consentView)
            .setCancelable(false)
            .setPositiveButton(R.string.terms_accept) { dialog, _ ->
                prefs.edit().putBoolean("termsAccepted", true).apply()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.terms_decline) { _, _ ->
                prefs.edit().putBoolean("termsAccepted", false).apply()
                finishAffinity()
            }
            .show()
    }

    private companion object {
        private const val PASO = "paso_recorrido"
        private const val ESPERA_FORMULARIO_MS = 2_000L
        var actualizacionMostrada = false
    }
}
