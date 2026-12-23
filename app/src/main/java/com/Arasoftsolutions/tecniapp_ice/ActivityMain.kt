/**
 * TecniApp ICE © 2025 Arasoft Solutions
 * Todos los derechos reservados.
 * Desarrollado para el Instituto Costarricense de Electricidad (ICE).
 */
package com.Arasoftsolutions.tecniapp_ice

import com.google.android.material.snackbar.Snackbar
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import androidx.navigation.NavOptions
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.navigateUp
import androidx.navigation.ui.setupActionBarWithNavController
import androidx.navigation.ui.setupWithNavController
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityMainBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.NavHeaderMainBinding
import com.Arasoftsolutions.tecniapp_ice.notifications.VehiculoNotifications
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.permissions.PermissionInitializer
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionNotifications
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncWorker
import com.Arasoftsolutions.tecniapp_ice.ui.legal.StructuredTextFormatter
import com.Arasoftsolutions.tecniapp_ice.ui.legal.StructuredTextParser
import com.Arasoftsolutions.tecniapp_ice.ui.legal.renderStructuredContent
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.obtenerEstadoEtmVehiculo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.showRegistroVehiculoPendienteDialog
import com.Arasoftsolutions.tecniapp_ice.update.UpdateDownloadManager
import com.bumptech.glide.Glide
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

class ActivityMain : AppCompatActivity() {

    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var binding: ActivityMainBinding
    private lateinit var navView: NavigationView
    private lateinit var auth: FirebaseAuth
    private lateinit var repository: RoomRepository
    private lateinit var headerBinding: NavHeaderMainBinding
    private val dataStore by lazy { DataStoreManager.getInstance(applicationContext) }
    private val updateDownloadManager by lazy { UpdateDownloadManager(this) }
    private lateinit var permissionInitializer: PermissionInitializer
    private var adminRoleEligible = false
    private var adminPrivilegesEnabled = true

    private val isTablet by lazy { resources.configuration.smallestScreenWidthDp >= 600 }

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
        observeUserUpdates()
        lifecycleScope.launch(ErrorReporter.handler) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ErrorReporter.errores.collect {
                    Snackbar.make(binding.root, R.string.error_operacion_fallida, Snackbar.LENGTH_LONG).show()
                }
            }
        }

        val currentUser = auth.currentUser
        if (currentUser != null) {
            triggerInitialAveriasSyncIfIdle()
        }

        permissionInitializer.initializeIfNeeded()

        val drawerLayout: DrawerLayout = binding.drawerLayout
        // Mismo fondo que la app: los iconos de la barra de estado dependen de él.
        drawerLayout.setStatusBarBackground(R.color.background)
        navView = binding.navView
        val navController = findNavController(R.id.nav_host_fragment_content_main)

        headerBinding = NavHeaderMainBinding.bind(navView.getHeaderView(0)).also { header ->
            header.textViewVehicle.isVisible = false
            header.textViewVehicle.text = getString(R.string.nav_header_vehicle_placeholder)
            header.root.setOnClickListener { openUserFragment() }
        }

        val topLevelDestinations = setOf(
            R.id.nav_home,
            R.id.nav_medidor,
            R.id.nav_localizacion,
            R.id.nav_averias,
            R.id.nav_luminarias,
            R.id.nav_inventario,
            R.id.nav_mi_vehiculo,
            R.id.nav_reportes,
            R.id.nav_planillas,
            R.id.nav_programacion,
            R.id.nav_settings
        )

        // En tablet no asociamos el drawer al AppBarConfiguration — no aparece hamburguesa
        appBarConfiguration = if (isTablet) {
            AppBarConfiguration(topLevelDestinations)
        } else {
            AppBarConfiguration(topLevelDestinations, drawerLayout)
        }

        setupActionBarWithNavController(navController, appBarConfiguration)
        navView.setupWithNavController(navController)

        navView.setNavigationItemSelectedListener { item ->
            val currentId = navController.currentDestination?.id
            if (currentId == item.itemId) {
                if (!isTablet) drawerLayout.closeDrawer(GravityCompat.START)
                return@setNavigationItemSelectedListener true
            }
            validarEtmAntesDeNavegar(item.itemId) {
                navController.navigate(
                    item.itemId,
                    null,
                    buildDrawerNavOptions(navController.graph.startDestinationId)
                )
            }
            if (!isTablet) drawerLayout.closeDrawer(GravityCompat.START)
            true
        }

        setupAdaptiveLayout(drawerLayout)

        lifecycleScope.launch(ErrorReporter.handler) {
            dataStore.adminPrivilegesEnabled.collect { enabled ->
                adminPrivilegesEnabled = enabled
                applyAdminMenuVisibility()
            }
        }

        handleIntentNavigation(intent)
    }

    /**
     * Configuración adaptativa: en tablet el drawer queda siempre abierto y sin animación de
     * deslizamiento; en teléfono se aplica el efecto paralax sobre el contenido principal.
     */
    private fun setupAdaptiveLayout(drawerLayout: DrawerLayout) {
        if (isTablet) {
            drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_OPEN)
            // Scrim transparente en tablet (el drawer es permanente, no overlay)
            drawerLayout.setScrimColor(Color.TRANSPARENT)
        } else {
            // Scrim azul oscuro en lugar del negro estándar
            drawerLayout.setScrimColor(Color.argb(200, 7, 20, 40))
            addDrawerParallaxAnimation(drawerLayout)
        }
    }

    /** Efecto de escala/translación sobre el contenido al abrir el drawer. */
    private fun addDrawerParallaxAnimation(drawerLayout: DrawerLayout) {
        val contentView = binding.appBarMain.root
        drawerLayout.addDrawerListener(object : DrawerLayout.DrawerListener {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                val scale = 1f - 0.04f * slideOffset
                contentView.scaleX = scale
                contentView.scaleY = scale
                contentView.pivotX = 0f
                contentView.pivotY = contentView.height / 2f
                contentView.translationX = drawerView.width * slideOffset * 0.06f
            }

            override fun onDrawerOpened(drawerView: View) = Unit
            override fun onDrawerClosed(drawerView: View) {
                contentView.scaleX = 1f
                contentView.scaleY = 1f
                contentView.translationX = 0f
            }

            override fun onDrawerStateChanged(newState: Int) = Unit
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentNavigation(intent)
    }

    private fun handleIntentNavigation(intent: Intent?) {
        if (intent == null) return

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
                    buildDrawerNavOptions(navController.graph.startDestinationId)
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
                    buildDrawerNavOptions(navController.graph.startDestinationId)
                )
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
                    buildDrawerNavOptions(navController.graph.startDestinationId)
                )
            }
        }
    }

    private fun validarEtmAntesDeNavegar(destinationId: Int, onContinue: () -> Unit) {
        val requiereEtm = destinationId == R.id.nav_averias ||
            destinationId == R.id.nav_luminarias ||
            destinationId == R.id.nav_programacion
        if (!requiereEtm) {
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
            val estadoEtm = repository.obtenerEstadoEtmVehiculo(uid)
            val hayPendiente = estadoEtm.registroPendienteCierre != null
            val noTieneHoy = !estadoEtm.tieneRegistroHoy

            if (hayPendiente || noTieneHoy) {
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

    private fun checkPendingUpdate() {
        lifecycleScope.launch(ErrorReporter.handler) {
            val info = dataStore.pendingUpdateInfo.first()
            if (info == null) return@launch
            if (!info.isNewerThan(BuildConfig.VERSION_CODE)) {
                dataStore.setPendingUpdateInfo(null)
                return@launch
            }
            // Actualización automática: descarga en segundo plano e inicia la instalación sin
            // pedirle nada al usuario más allá del prompt final del sistema (obligatorio en apps
            // sideload). Si el APK ya lo bajó el worker, esto solo dispara la instalación.
            updateDownloadManager.downloadAndInstall(info, this@ActivityMain)
        }
    }

    private suspend fun loadUserDataFromDatabase() {
        val uid = auth.currentUser?.uid
        val user: UserEntity? = if (uid != null) {
            repository.obtenerUsuario(uid)
        } else {
            null
        }

        user?.let {
            val nombreLog = listOfNotNull(it.nombre, it.apellidosCompletos)
                .joinToString(" ")
                .ifBlank { it.email ?: it.uid }
            Log.d("ActivityMain", "Usuario local: $nombreLog - ${it.email}")
            updateNavHeader(it)
            updateAdminMenuVisibility(it)
        } ?: run {
            Log.e("ActivityMain", "No se encontró usuario en la base local.")
        }
    }

    private fun updateNavHeader(usuario: UserEntity) {
        val fullName = listOfNotNull(usuario.nombre, usuario.apellidosCompletos)
            .joinToString(" ")
            .trim()
            .ifBlank { getString(R.string.profile_default_name) }

        headerBinding.textViewFullName.text = fullName
        headerBinding.textViewEmail.text = usuario.email ?: getString(R.string.profile_summary_placeholder)
        headerBinding.textViewCedula.text = getString(
            R.string.nav_header_cedula_format,
            displayValue(usuario.cedula)
        )
        headerBinding.textViewSubregion.text = getString(
            R.string.nav_header_subregion_format,
            displayValue(usuario.subregion)
        )
        headerBinding.textViewAgency.text = getString(
            R.string.nav_header_agency_format,
            displayValue(usuario.agencia)
        )

        headerBinding.textViewRole.text = when (usuario.rol?.trim()?.lowercase()) {
            "administrador" -> "ADMINISTRADOR"
            "supervisor" -> "SUPERVISOR"
            else -> "TÉCNICO"
        }

        val vehiculo = usuario.placaVehiculo?.takeUnless { it.isBlank() }
        if (vehiculo.isNullOrBlank()) {
            headerBinding.textViewVehicle.isVisible = false
        } else {
            headerBinding.textViewVehicle.isVisible = true
            headerBinding.textViewVehicle.text = getString(R.string.nav_header_vehicle_format, vehiculo)
        }

        Glide.with(this)
            .load(usuario.fotoUrl)
            .placeholder(R.drawable.default_profile_picture)
            .error(R.drawable.default_profile_picture)
            .into(headerBinding.imageViewProfile)
    }

    private fun updateAdminMenuVisibility(usuario: UserEntity) {
        val rol = usuario.rol?.trim()?.lowercase()
        adminRoleEligible = rol == "administrador" || rol == "supervisor"
        applyAdminMenuVisibility()
    }

    private fun applyAdminMenuVisibility() {
        if (!this::navView.isInitialized) return
        navView.menu.findItem(R.id.nav_admin)?.isVisible = adminRoleEligible && adminPrivilegesEnabled
    }

    private fun displayValue(value: String?): String =
        value?.takeIf { it.isNotBlank() } ?: getString(R.string.profile_summary_placeholder)

    private fun openUserFragment() {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        if (navController.currentDestination?.id == R.id.nav_account) {
            if (!isTablet) binding.drawerLayout.closeDrawer(GravityCompat.START)
            return
        }
        navController.navigate(
            R.id.nav_account,
            null,
            buildDrawerNavOptions(navController.graph.startDestinationId)
        )
        if (!isTablet) binding.drawerLayout.closeDrawer(GravityCompat.START)
    }

    private fun buildDrawerNavOptions(startDestinationId: Int): NavOptions =
        NavOptions.Builder()
            .setLaunchSingleTop(true)
            .setRestoreState(true)
            .setPopUpTo(startDestinationId, inclusive = false, saveState = true)
            .setEnterAnim(R.anim.nav_enter_anim)
            .setExitAnim(R.anim.nav_exit_anim)
            .setPopEnterAnim(R.anim.nav_enter_anim)
            .setPopExitAnim(R.anim.nav_exit_anim)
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

    private fun observeUserUpdates() {
        val uid = auth.currentUser?.uid ?: return
        lifecycleScope.launch(ErrorReporter.handler) {
            repository.observarUsuario(uid).collect { usuario ->
                if (usuario != null) {
                    updateNavHeader(usuario)
                    updateAdminMenuVisibility(usuario)
                }
            }
        }
    }

    private fun navigateToLogin() {
        if (isFinishing) return
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    fun refreshNavHeader() {
        lifecycleScope.launch(ErrorReporter.handler) { loadUserDataFromDatabase() }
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
}
