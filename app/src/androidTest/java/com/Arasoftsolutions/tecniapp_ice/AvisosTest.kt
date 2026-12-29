package com.Arasoftsolutions.tecniapp_ice

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.graphics.Bitmap
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.notifications.SyncStatusNotifications
import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.notifications.VehiculoNotifications
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaNotificationDispatcher
import com.Arasoftsolutions.tecniapp_ice.ui.averias.LugarDeAviso
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.AvisosPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionNotifications
import com.Arasoftsolutions.tecniapp_ice.update.ActualizacionSheet
import com.Arasoftsolutions.tecniapp_ice.update.Actualizador
import com.Arasoftsolutions.tecniapp_ice.update.Paso
import com.Arasoftsolutions.tecniapp_ice.update.UpdateNotifications
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Cada aviso sale con el ícono de su tipo, y la actualización muestra en qué va. */
@RunWith(AndroidJUnit4::class)
class AvisosTest {
    private val instrumentacion = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentacion.targetContext.applicationContext
    private val barra = app.getSystemService(NotificationManager::class.java)

    private fun capturar(nombre: String) {
        val carpeta = File(app.getExternalFilesDir(null), "capturas").apply { mkdirs() }
        val imagen = instrumentacion.uiAutomation.takeScreenshot() ?: return
        File(carpeta, "aviso_$nombre.png").outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun cadaAvisoLlevaSuIcono() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentacion.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val caso = AveriaEntity(
            caseId = "2026-118209", estado = "Pendiente", nombreAgencia = "Guácimo", direccion = "200 m norte de la escuela",
            localizacion = "0483-081-700-00", nise = "7004512", observaciones = "Sin servicio en el sector", clientesAfectados = "14",
            fechaInicioMillis = System.currentTimeMillis()
        )
        val orden = mapOf(
            "actividad" to "Poda", "localizacion" to "048308170000", "placa" to "9559",
            "descripcion" to "Ramas sobre la línea", "supervisor" to "Jefatura", "lat" to "10.21", "lng" to "-83.68"
        )
        listOf<Triple<String, TipoAviso, () -> Unit>>(
            Triple("averia", TipoAviso.AVERIA_NUEVA) { AveriaNotificationDispatcher.notifyNewCases(app, listOf(caso), emptyMap()) },
            Triple("asignada", TipoAviso.AVERIA_ASIGNADA) { AveriaNotificationDispatcher.notifyAssignedCase(app, caso.copy(vehiculoAsignado = "9559"), LugarDeAviso()) },
            Triple("resuelta", TipoAviso.AVERIA_RESUELTA) { AveriaNotificationDispatcher.notifyResolvedCases(app, listOf(caso.copy(estado = "Resuelta", causa = "Rama")), emptyMap()) },
            Triple("programacion", TipoAviso.PROGRAMACION) { ProgramacionNotifications.notifyAsignada(app, "o1", orden) },
            Triple("aprobada", TipoAviso.PLANILLA_APROBADA) { AvisosPlanilla.mostrar(app, 1, TipoAviso.dePlanilla("PLANILLA_APROBADA"), "Planilla del 20/12/2026 aprobada", "Revisada por la jefatura.") },
            Triple("devuelta", TipoAviso.PLANILLA_DEVUELTA) { AvisosPlanilla.mostrar(app, 2, TipoAviso.dePlanilla("PLANILLA_DEVUELTA"), "Planilla del 20/12/2026 devuelta", "Falta una hora.") },
            Triple("colaboracion", TipoAviso.COLABORACION) { AvisosPlanilla.mostrar(app, 3, TipoAviso.dePlanilla("COLABORACION"), "La cuadrilla 9593 trabajó contigo", "Completa las horas.") },
            Triple("planilla", TipoAviso.PLANILLA) { AvisosPlanilla.mostrar(app, 4, TipoAviso.dePlanilla(null), "Planilla", "Novedad") },
            Triple("mantenimiento", TipoAviso.MANTENIMIENTO) { VehiculoNotifications.notifyMantenimientoProximo(app, "Cambio de aceite vencido", "Vehículo 9559") },
            Triple("sincronizado", TipoAviso.LISTO) { SyncStatusNotifications.notifySynced(app) },
            Triple("descarga", TipoAviso.ACTUALIZACION) { UpdateNotifications.progreso(app, "1.4.4", 42) },
            Triple("lista", TipoAviso.ACTUALIZACION) { UpdateNotifications.notifyInstallReady(app, "1.4.4") }
        ).forEach { (nombre, tipo, publicar) ->
            barra.cancelAll()
            Thread.sleep(300)
            publicar()
            Thread.sleep(700)
            // El trabajo en segundo plano puede poner a la vez el suyo de actualización.
            // El resumen que Android arma al agrupar no es un aviso de la app.
            val suyo = barra.activeNotifications.map { it.notification }.filter { it.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }.firstOrNull { it.smallIcon.resId == tipo.icono }
            assertTrue(nombre, suyo != null)
            // En Samsung el ícono pequeño no se ve: el tipo tiene que estar también en el grande.
            assertTrue("$nombre sin ícono grande", suyo?.getLargeIcon() != null)
            instrumentacion.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            Thread.sleep(900)
            capturar(nombre)
            instrumentacion.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        barra.cancelAll()
    }

    /** Necesita internet: baja la imagen de Google. El mapa debe verse entero, no recortado. */
    @Test
    fun elAvisoAmpliadoMuestraElMapa() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentacion.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val caso = AveriaEntity(
            caseId = "2026-118210", estado = "Pendiente", nombreAgencia = "Guápiles", direccion = "Bella Vista, 200 m al norte de la escuela, casa verde a mano derecha",
            localizacion = "0483-081-700-00", nise = "7004512", observaciones = "Sin servicio en el sector", clientesAfectados = "14",
            fechaInicioMillis = System.currentTimeMillis(), lat = 10.2147, lng = -83.7871
        )
        barra.cancelAll()
        AveriaNotificationDispatcher.notifyNewCases(app, listOf(caso), emptyMap())
        Thread.sleep(700)
        @Suppress("DEPRECATION")
        assertTrue("sin mapa", barra.activeNotifications.first { it.id == caso.caseId.hashCode() }.notification.bigContentView != null)
        instrumentacion.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        Thread.sleep(1200)
        // Se toca la flecha del aviso, que Android no deja ampliar desde el código.
        val m = app.resources.displayMetrics
        instrumentacion.uiAutomation.executeShellCommand("input tap ${(m.widthPixels * 0.893).toInt()} ${(m.widthPixels * 0.633).toInt()}").close()
        Thread.sleep(1200)
        capturar("con_mapa")
        instrumentacion.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        barra.cancelAll()
    }

    /** Necesita internet: consulta y descarga la versión publicada, que no se puede instalar sobre la de pruebas. */
    @Test
    fun laActualizacionMuestraEnQueVa() {
        assumeTrue(BuildConfig.VERSION_CODE == 1)
        val vistos = linkedSetOf<String>()
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            escenario.onActivity { ActualizacionSheet.mostrar(it.supportFragmentManager) }
            val limite = System.currentTimeMillis() + 90_000
            var final: Paso = Paso.Inactivo
            while (System.currentTimeMillis() < limite) {
                final = Actualizador.paso.value
                val nombre = final.javaClass.simpleName
                if (vistos.add(nombre)) { Thread.sleep(350); capturar("paso_$nombre") }
                if (final is Paso.Lista || final is Paso.FaltaPermiso || final is Paso.Fallo) break
                Thread.sleep(50)
            }
            assertTrue("Terminó en $final tras $vistos", final is Paso.Lista || final is Paso.FaltaPermiso)
            capturar("paso_final")
            (final as? Paso.Lista)?.let { p ->
                Actualizador.instalar(app, p.info)
                // El sistema copia y revisa el APK antes de responder; el tiempo depende del equipo.
                val tope = System.currentTimeMillis() + 60_000
                Thread.sleep(500)
                while (Actualizador.paso.value is Paso.Instalando && System.currentTimeMillis() < tope) Thread.sleep(250)
                capturar("paso_rechazada")
                assumeFalse("Play Protect espera a que una persona responda", Actualizador.paso.value is Paso.Instalando)
                assertTrue("${Actualizador.paso.value}", (Actualizador.paso.value as? Paso.Lista)?.aviso != null)
            }
        }
    }
}
