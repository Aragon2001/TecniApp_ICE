package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.ui.bienvenida.ArranqueView
import com.Arasoftsolutions.tecniapp_ice.ui.onboarding.OnboardingActivity
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SplashActivity : AppCompatActivity() {

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val dataStore by lazy { DataStoreManager.getInstance(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        // Android 12+ ya muestra la marca antes de esta pantalla; aquí la línea se tiende y la enciende.
        findViewById<ArranqueView>(R.id.arranque).animar()
        listOf(R.id.nombre, R.id.ice).forEach { findViewById<View>(it).animate().alpha(1f).setStartDelay(750L).setDuration(350L).start() }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.raiz)) { v, insets ->
            v.findViewById<View>(R.id.ice).translationY = -insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom.toFloat()
            insets
        }

        lifecycleScope.launch(ErrorReporter.handler) {
            delay(if (ValueAnimator.areAnimatorsEnabled()) ArranqueView.DURACION else 300L)
            routeFromSplash()
        }
    }

    private suspend fun routeFromSplash() {
        val onboardingCompleted = dataStore.onboardingCompleted.first()
        if (!onboardingCompleted) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        val nextActivity = if (auth.currentUser == null) {
            Intent(this, LoginActivity::class.java)
        } else {
            Intent(this, ActivityMain::class.java)
        }
        startActivity(nextActivity)
        finish()
    }
}
