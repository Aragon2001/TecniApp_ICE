package com.Arasoftsolutions.tecniapp_ice.registro

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.LoginActivity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityEsperaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.SessionManager
import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Quien se registró y su jefatura todavía no aprueba. En la web, `Entrada` con la cuenta en revisión. */
class EsperaActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityEsperaBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnRevisar.setOnClickListener {
            b.btnRevisar.isEnabled = false
            lifecycleScope.launch(ErrorReporter.handler) {
                try {
                    if (!revisar()) Toast.makeText(this@EsperaActivity, R.string.espera_todavia, Toast.LENGTH_LONG).show()
                } finally {
                    b.btnRevisar.isEnabled = true
                }
            }
        }
        b.btnSalir.setOnClickListener {
            lifecycleScope.launch(ErrorReporter.handler) { SessionManager.signOutAndClear(applicationContext); abrir(LoginActivity::class.java) }
        }
        lifecycleScope.launch(ErrorReporter.handler) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    revisar()
                    delay(CADA_MS)
                }
            }
        }
    }

    /** Aprobada, la sesión también tiene que llevar su lugar: hasta entonces el servidor no le entrega nada. */
    private suspend fun revisar(): Boolean {
        val cuenta = FirebaseAuth.getInstance().currentUser ?: return false.also { abrir(LoginActivity::class.java) }
        val usuario = RoomRepository.getInstance(applicationContext).refreshUsuarioActual()
        if (usuario == null || usuario.esperaAprobacion || cuenta.getIdToken(true).await().claims["region"] == null) return false
        abrir(ActivityMain::class.java)
        return true
    }

    private fun abrir(pantalla: Class<*>) {
        startActivity(Intent(this, pantalla).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private companion object { const val CADA_MS = 30_000L }
}
