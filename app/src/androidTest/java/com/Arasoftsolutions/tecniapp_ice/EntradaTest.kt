package com.Arasoftsolutions.tecniapp_ice

import android.graphics.Bitmap
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import com.Arasoftsolutions.tecniapp_ice.ui.onboarding.OnboardingActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Bienvenida e ingreso, sin iniciar sesión. Deja capturas en files/capturas. */
@RunWith(AndroidJUnit4::class)
class EntradaTest {

    @Test
    fun laBienvenidaRecorreSusCuatroEscenas() {
        ActivityScenario.launch(OnboardingActivity::class.java).use { escenario ->
            repeat(4) { pagina ->
                Thread.sleep(700)
                escenario.onActivity {
                    assertEquals(pagina, it.findViewById<ViewPager2>(R.id.viewPager).currentItem)
                }
                capturar("bienvenida_${pagina + 1}")
                if (pagina < 3) escenario.onActivity { it.findViewById<View>(R.id.buttonNext).performClick() }
            }
            escenario.onActivity {
                assertEquals(
                    it.getString(R.string.onboarding_action_start),
                    it.findViewById<MaterialButton>(R.id.buttonNext).text.toString()
                )
                assertEquals(View.INVISIBLE, it.findViewById<View>(R.id.buttonSkip).visibility)
            }
        }
    }

    @Test
    fun elIngresoVacioSeñalaLosCampos() {
        assumeTrue("Requiere no tener sesión iniciada", FirebaseAuth.getInstance().currentUser == null)
        ActivityScenario.launch(LoginActivity::class.java).use { escenario ->
            Thread.sleep(500)
            capturar("ingreso")
            escenario.onActivity {
                it.findViewById<View>(R.id.sign_in_button).performClick()
                assertNotNull(it.findViewById<TextInputLayout>(R.id.til_email).error)
                assertNotNull(it.findViewById<TextInputLayout>(R.id.til_password).error)
            }
            Thread.sleep(700)
            capturar("ingreso_error")
        }
    }

    private fun capturar(nombre: String) {
        val instrumentacion = InstrumentationRegistry.getInstrumentation()
        val carpeta = File(instrumentacion.targetContext.getExternalFilesDir(null), "capturas").apply { mkdirs() }
        val imagen = instrumentacion.uiAutomation.takeScreenshot() ?: return
        File(carpeta, "$nombre.png").outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}
