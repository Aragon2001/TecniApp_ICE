package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.util.Patterns
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.databinding.LoginBinding
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import kotlinx.coroutines.CancellationException
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.AppSyncCoordinator
import com.Arasoftsolutions.tecniapp_ice.Database.sync.Synchronizer
import com.Arasoftsolutions.tecniapp_ice.fcm.TokenAvisos
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaNotificationPreferences
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncWorker
import com.Arasoftsolutions.tecniapp_ice.network.NetworkHealthMonitor
import com.Arasoftsolutions.tecniapp_ice.ui.modal.SyncDialogFragment
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Ingreso con correo y contraseña. El perfil vive en RTDB, en `/usuarios/{uid}`. */
class LoginActivity : AppCompatActivity() {

    private lateinit var vista: LoginBinding

    // --- Estado / servicios ---
    private lateinit var auth: FirebaseAuth
    private lateinit var sharedPreferences: SharedPreferences
    private lateinit var database: DatabaseReference
    private lateinit var roomRepository: RoomRepository
    private lateinit var synchronizer: Synchronizer
    private lateinit var dataStoreManager: DataStoreManager

    private companion object {
        // Instancia RTDB que contiene los perfiles de usuario (colección /usuarios)
        const val DATABASE_URL_USERS = "https://tecniapp-ice-user.firebaseio.com"

        // Preferencias históricas (compatibilidad)
        const val LEGACY_PREFS = "TecniAppPrefs"
        const val LEGACY_KEY_LOGGED_IN = "isLoggedIn"

        // Preferencias usadas por el módulo de sincronización
        const val SYNC_PREFS = "app_preferences"
        const val SYNC_KEY_LOGGED_IN = "is_logged_in"

        const val TAG = "LoginActivity"

        /** Última escena del paisaje: la luminaria encendida. */
        /** Algo antes del centro, para que el farol no tape el nombre del ICE. */
        const val ESCENA_NOCTURNA = 2.91f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Inicialización de servicios base
        auth = FirebaseAuth.getInstance()
        database = FirebaseDatabase.getInstance(DATABASE_URL_USERS).reference
        roomRepository = RoomRepository.getInstance(applicationContext)
        synchronizer = Synchronizer(roomRepository)
        dataStoreManager = DataStoreManager.getInstance(applicationContext)

        // Si ya existe sesión (por cualquiera de los dos flags), navegar directo a Main
        sharedPreferences = getSharedPreferences(LEGACY_PREFS, MODE_PRIVATE)
        val isLoggedInLegacy = sharedPreferences.getBoolean(LEGACY_KEY_LOGGED_IN, false)
        val isLoggedInSync = getSharedPreferences(SYNC_PREFS, MODE_PRIVATE)
            .getBoolean(SYNC_KEY_LOGGED_IN, false)
        // Las marcas locales sobreviven a una sesión revocada; sin usuario real, Main devolvería aquí.
        if (auth.currentUser != null && (isLoggedInLegacy || isLoggedInSync)) {
            startActivity(Intent(this, ActivityMain::class.java))
            finish()
            return
        }

        vista = LoginBinding.inflate(layoutInflater)
        setContentView(vista.root)
        // El paisaje llega hasta la barra de estado; el teclado no debe tapar el formulario.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        ViewCompat.setOnApplyWindowInsetsListener(vista.raiz) { v, insets ->
            v.updatePadding(
                bottom = insets.getInsets(WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.navigationBars()).bottom
            )
            vista.ice.root.translationY = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top.toFloat()
            insets
        }
        vista.paisaje.posicion = ESCENA_NOCTURNA
        vista.paisaje.post { vista.paisaje.lanzarDestello() }

        vista.signInButton.setOnClickListener { signIn() }
        vista.registerButton.setOnClickListener { startActivity(Intent(this, RegistroActivity::class.java)) }
        vista.forgotPasswordButton.setOnClickListener { forgotPassword() }
        vista.passwordEditText.setOnEditorActionListener { _, accion, _ ->
            (accion == EditorInfo.IME_ACTION_DONE).also { if (it) signIn() }
        }
        vista.emailEditText.doAfterTextChanged { vista.tilEmail.error = null }
        vista.passwordEditText.doAfterTextChanged { vista.tilPassword.error = null }
    }

    /**
     * Crea el nodo mínimo de usuario en RTDB bajo /usuarios/{uid} si no existe.
     * Se persiste también "email_lower" para futuras búsquedas internas case-insensitive
     * (no se usa en login; la verificación de cuenta se hace con FirebaseAuth).
     */
    private suspend fun createUserRtdbIfMissing(uid: String, email: String) {
        try {
            val userRef = database.child("usuarios").child(uid)
            val snap = userRef.get().await()

            if (!snap.exists()) {
                val emailLower = email.trim().lowercase()
                val userMap = mapOf(
                    "uid" to uid,
                    "email" to email,
                    "email_lower" to emailLower,
                    "nombre" to "",
                    "apellidos" to "",
                    "primer_apellido" to "",
                    "segundo_apellido" to "",
                    "cedula" to "",
                    "region" to "",
                    "region_nombre" to "",
                    "subregion" to "",
                    "subregion_nombre" to "",
                    "agencia" to "",
                    "agencia_id" to "",
                    "placaVehiculo" to "",
                    "telefono" to "",
                    "password" to "",
                    "rol" to ""
                )
                userRef.setValue(userMap).awaitRtdb()
                Log.i(TAG, "Perfil de usuario creado exitosamente en RTDB.")
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo verificar/crear nodo de usuario en RTDB: ${e.message}", e)
        }
    }

    /** Valida, autentica, prepara el perfil y baja los datos de la subregión antes de entrar. */
    private fun signIn() {
        val email = vista.emailEditText.text.toString().trim()
        val password = vista.passwordEditText.text.toString().trim()
        val correoValido = Patterns.EMAIL_ADDRESS.matcher(email).matches()
        vista.tilEmail.error = if (correoValido) null else getString(R.string.ingreso_error_correo)
        vista.tilPassword.error = if (password.isEmpty()) getString(R.string.ingreso_error_contrasena) else null
        if (!correoValido || password.isEmpty()) {
            (if (correoValido) vista.passwordEditText else vista.emailEditText).requestFocus()
            return
        }
        if (NetworkHealthMonitor.getInstance(applicationContext).health.value.blocksLogin) {
            avisar(R.string.ingreso_error_red)
            return
        }
        WindowCompat.getInsetsController(window, vista.root).hide(WindowInsetsCompat.Type.ime())
        ocupado(true)

        lifecycleScope.launch(ErrorReporter.handler) {
            val uid = try {
                auth.signInWithEmailAndPassword(email, password).await().user?.uid
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ocupado(false)
                mostrarErrorDeIngreso(e)
                return@launch
            }
            if (uid.isNullOrBlank()) {
                ocupado(false)
                avisar(R.string.ingreso_error_general)
                return@launch
            }
            markLoggedIn()
            prepararSesion(uid, email)
        }
    }

    private suspend fun prepararSesion(uid: String, email: String) {
        val dialogo = SyncDialogFragment.show(supportFragmentManager).apply {
            update(0, 0, "")
        }
        val subregion = try {
            withContext(Dispatchers.IO) { createUserRtdbIfMissing(uid, email) }
            withContext(Dispatchers.IO) { executePostLoginBootstrap(uid = uid, email = email) }.user.subregion?.trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("ingreso: perfil", e)
            dialogo.dismissAllowingStateLoss()
            ocupado(false)
            avisar(R.string.ingreso_error_red)
            return
        }
        // Después del perfil: el nodo /usuarios/{uid} ya existe.
        lifecycleScope.launch(ErrorReporter.handler) { TokenAvisos.registrar(applicationContext) }
        AveriaNotificationPreferences.pushFiltersToFirebase(this)

        var completo = true
        if (!subregion.isNullOrBlank()) {
            synchronizer.syncSubregion(
                subregion,
                onSyncProgress = { hecho, total, texto, bytes ->
                    runOnUiThread { dialogo.update(hecho, total, texto.orEmpty(), bytes) }
                },
                onSyncSuccess = { },
                // Con señal débil no se deja a nadie fuera: entra y los datos se completan después.
                onSyncError = { error ->
                    completo = false
                    ErrorReporter.registrar("ingreso: datos", error)
                }
            )
        }
        AveriasSyncWorker.triggerNow(applicationContext)
        dialogo.dismissAllowingStateLoss()
        if (!completo) Toast.makeText(this, R.string.ingreso_datos_pendientes, Toast.LENGTH_LONG).show()
        startActivity(Intent(this, ActivityMain::class.java))
        finish()
    }

    private fun ocupado(si: Boolean) {
        vista.signInButton.isEnabled = !si
        vista.registerButton.isEnabled = !si
        vista.forgotPasswordButton.isEnabled = !si
        vista.signInButton.setText(if (si) R.string.ingreso_entrando else R.string.ingreso_entrar)
    }

    private fun avisar(texto: Int) = Snackbar.make(vista.root, texto, Snackbar.LENGTH_LONG).show()

    private data class PostLoginBootstrapResult(
        val user: com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
    )

    private suspend fun executePostLoginBootstrap(uid: String, email: String): PostLoginBootstrapResult {
        val user = AppSyncCoordinator.runExclusive(key = "post_login_bootstrap") {
            val currentSchemaVersion = AppDatabase.SCHEMA_VERSION
            val lastApplied = dataStoreManager.lastSchemaVersionApplied.firstOrNull()
            val shouldApplySchemaBootstrap = lastApplied != currentSchemaVersion

            Log.i(
                TAG,
                "[BOOTSTRAP_POST_LOGIN] start uid=$uid schema_current=$currentSchemaVersion schema_last=$lastApplied apply_schema=$shouldApplySchemaBootstrap"
            )

            if (shouldApplySchemaBootstrap) {
                Log.i(TAG, "[BOOTSTRAP_POST_LOGIN] step=limpiarBaseLocal")
                roomRepository.limpiarBaseLocal()
                Log.i(TAG, "[BOOTSTRAP_POST_LOGIN] step=syncCatalogosGenerales")
                roomRepository.syncCatalogosGenerales()
            }

            val bootstrapUser = try {
                roomRepository.upsertUserFromFirebase(uid)
            } catch (_: Exception) {
                createUserRtdbIfMissing(uid, email)
                roomRepository.upsertUserFromFirebase(uid)
            }

            if (shouldApplySchemaBootstrap) {
                dataStoreManager.setLastSchemaVersionApplied(currentSchemaVersion)
                Log.i(TAG, "[BOOTSTRAP_POST_LOGIN] schema_mark_applied version=$currentSchemaVersion")
            }

            Log.i(TAG, "[BOOTSTRAP_POST_LOGIN] success uid=$uid subregion=${bootstrapUser.subregion}")
            bootstrapUser
        }

        return PostLoginBootstrapResult(user = user)
    }

    /**
     * Marcado de sesión en dos preferencias:
     * - LEGACY_PREFS: usado por código histórico que espera esta bandera.
     * - SYNC_PREFS: usado por el módulo de sincronización.
     */
    private fun markLoggedIn() {
        getSharedPreferences(LEGACY_PREFS, MODE_PRIVATE).edit()
            .putBoolean(LEGACY_KEY_LOGGED_IN, true)
            .apply()

        getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).edit()
            .putBoolean(SYNC_KEY_LOGGED_IN, true)
            .apply()
    }

    /** El mismo texto si falla el correo o la contraseña: no revela qué cuentas existen. */
    private fun mostrarErrorDeIngreso(e: Exception) {
        when (e) {
            is FirebaseAuthInvalidUserException, is FirebaseAuthInvalidCredentialsException ->
                vista.tilPassword.error = getString(R.string.ingreso_error_credenciales)
            is FirebaseNetworkException -> avisar(R.string.ingreso_error_red)
            is FirebaseTooManyRequestsException -> avisar(R.string.ingreso_error_intentos)
            else -> {
                ErrorReporter.registrar("ingreso", e)
                avisar(R.string.ingreso_error_general)
            }
        }
    }

    private fun forgotPassword() {
        val email = vista.emailEditText.text.toString().trim()
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            vista.tilEmail.error = getString(R.string.ingreso_error_correo)
            vista.emailEditText.requestFocus()
            return
        }
        lifecycleScope.launch(ErrorReporter.handler) {
            try {
                auth.setLanguageCode("es")
                auth.sendPasswordResetEmail(email).await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: FirebaseAuthInvalidUserException) {
                // Se responde igual que si existiera.
            } catch (_: Exception) {
                avisar(R.string.ingreso_recuperar_error)
                return@launch
            }
            Snackbar.make(vista.root, getString(R.string.ingreso_recuperar_enviado, email), Snackbar.LENGTH_LONG).show()
        }
    }
}
