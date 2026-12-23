package com.Arasoftsolutions.tecniapp_ice

import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.Navigation
import androidx.navigation.fragment.FragmentNavigator
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Abre cada destino de navegación, lo recrea (como al girar) y lo cierra. Detecta fallos de
 * layout, tema y ciclo de vida. Sin sesión, para no tocar datos reales.
 */
@RunWith(AndroidJUnit4::class)
class PantallasTest {

    @Test
    fun todasLasPantallasAbrenSeRecreanYCierran() {
        assumeTrue("Requiere no tener sesión iniciada", FirebaseAuth.getInstance().currentUser == null)
        val fallos = mutableListOf<String>()
        var probadas = 0
        destinos().forEach { clase ->
            runCatching {
                ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
                    escenario.onActivity { activity ->
                        val vista = activity.findViewById<android.view.View>(android.R.id.content)
                        Navigation.setViewNavController(vista, NavController(activity))
                        activity.supportFragmentManager.beginTransaction()
                            .replace(android.R.id.content, Class.forName(clase).newInstance() as Fragment)
                            .commitNow()
                    }
                    Thread.sleep(700)
                    escenario.recreate()
                    Thread.sleep(300)
                    escenario.moveToState(Lifecycle.State.CREATED)
                    escenario.moveToState(Lifecycle.State.RESUMED)
                }
                probadas++
            }.onFailure { fallos += "${clase.substringAfterLast('.')}: ${it.cause ?: it}" }
            android.util.Log.i("PantallasTest", "$clase ok=${fallos.none { f -> f.startsWith(clase.substringAfterLast('.')) }}")
        }
        assertTrue("Fallaron:\n${fallos.joinToString("\n")}", fallos.isEmpty())
        assertTrue("Se esperaban al menos 10 pantallas, hubo $probadas", probadas >= 10)
    }

    @Test
    fun principalSinSesionNoSeCierra() {
        assumeTrue(FirebaseAuth.getInstance().currentUser == null)
        ActivityScenario.launch(ActivityMain::class.java).use { Thread.sleep(1500) }
    }

    private fun destinos(): List<String> {
        var clases = emptyList<String>()
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            escenario.onActivity { activity ->
                val nav = NavController(activity)
                nav.navigatorProvider.addNavigator(
                    FragmentNavigator(activity, activity.supportFragmentManager, android.R.id.content)
                )
                clases = nav.navInflater.inflate(R.navigation.mobile_navigation)
                    .filterIsInstance<FragmentNavigator.Destination>()
                    .map { it.className }
                    .distinct()
            }
        }
        return clases
    }
}
