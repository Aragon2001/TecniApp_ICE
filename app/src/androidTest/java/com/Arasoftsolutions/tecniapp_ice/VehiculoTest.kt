package com.Arasoftsolutions.tecniapp_ice

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.DialogFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.MiVehiculoFragment
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoLogEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo.DIA
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Nivel
import com.Arasoftsolutions.tecniapp_ice.vehiculo.TipoServicio
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoRepository
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Guardado del vehículo en Room con datos inventados. No toca el servidor. */
@RunWith(AndroidJUnit4::class)
class VehiculoTest {
    private val contexto = ApplicationProvider.getApplicationContext<Context>()
    private val db = AppDatabase.getInstance(contexto)
    private val repo = VehiculoRepository.getInstance(contexto)
    private val hoy get() = JornadaRepository.hoy()

    @Before
    fun preparar() = runBlocking {
        assumeTrue("Solo sin sesión iniciada", FirebaseAuth.getInstance().currentUser == null)
        limpiar()
        JornadaRepository.getInstance(contexto).sesion = { UID }
        db.usuarioDao().upsert(UserEntity(uid = UID).apply { nombre = "Persona"; placaVehiculo = "100-900" })
        db.vehiculoDao().upsertVehiculo(VehiculoEntity(vehiculoId = "PV", placaRaw = "100-900", placa = 100900, id = 9009, tipo = "Pick-up", kmActual = 84_200.0))
    }

    @After
    fun limpiar() {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("DELETE FROM vehiculo_log WHERE vehiculoId = 'PV'")
        sql.execSQL("DELETE FROM vehiculo WHERE vehiculoId = 'PV'")
        sql.execSQL("DELETE FROM averias WHERE caseId LIKE 'PV-%'")
        JornadaRepository.getInstance(contexto).sesion = { FirebaseAuth.getInstance().currentUser?.uid }
    }

    @Test
    fun elServicioCalculaElSiguienteYQuedaPendienteDeSubir() = runBlocking {
        repo.guardarServicio("PV", TipoServicio.ACEITE, hoy.minusDays(30), 80_000.0, 84_500.0, hoy.plusMonths(5), "Filtro nuevo", null)
        val f = repo.propio()!!
        assertEquals("Un servicio pasado no cambia la lectura", 84_200.0, f.lectura, 0.0)
        assertEquals(Nivel.PRONTO, f.vencimientos.single().nivel)
        assertEquals(300.0, f.vencimientos.single().restante!!, 0.0)
        assertEquals("Persona", f.servicios.single().por)
        assertEquals(1, f.pendientes)

        repo.guardarServicio("PV", TipoServicio.FRENOS, hoy, 84_210.0, null, null, null, f.servicios.single())
        val editado = repo.propio()!!
        assertEquals(TipoServicio.FRENOS, editado.servicios.single().tipo)
        repo.eliminarServicio(editado.servicios.single())
        assertTrue(repo.propio()!!.servicios.isEmpty())
    }

    @Test
    fun laLecturaSePuedeCorregirYUnCasoNuncaLaBaja() = runBlocking {
        repo.guardarLectura("PV", 842_500.0)
        repo.guardarLectura("PV", 84_250.0)
        assertEquals(84_250.0, repo.propio()!!.lectura, 0.0)
        repo.lecturaDeCaso("100900", 84_000.0)
        assertEquals(84_250.0, repo.propio()!!.lectura, 0.0)
        repo.lecturaDeCaso("ICE 100-900", 84_300.0)
        assertEquals(84_300.0, repo.propio()!!.lectura, 0.0)
    }

    @Test
    fun elRitmoUsaLosKilometrajesDeLasAverias() = runBlocking {
        val ahora = System.currentTimeMillis()
        db.averiaDao().upsertAll(listOf(40 to 82_200.0, 20 to 83_200.0, 0 to 84_200.0).map { (dias, km) ->
            AveriaEntity(caseId = "PV-$dias", vehiculoAsignado = "100900", kilometrajeFinal = km, atencionHoraFinalMillis = ahora - dias * DIA, estado = "Resuelta")
        })
        assertEquals(50.0, repo.propio()!!.ritmo!!, 0.5)
    }

    @Test
    fun elDanoSigueAbiertoHastaRepararlo() = runBlocking {
        repo.reportarDano("PV", "Fuga de aceite", detiene = true)
        val f = repo.propio()!!
        assertTrue(f.detenido)
        repo.resolverDano(f.danos.single(), "Cambio de manguera")
        val g = repo.propio()!!
        assertFalse(g.detenido)
        assertNotNull(g.danos.single().resueltoEn)
        assertEquals("Cambio de manguera", g.danos.single().solucion)
    }

    @Test
    fun conservaLosMantenimientosDeVersionesAnteriores() = runBlocking {
        db.vehiculoLogDao().upsert(
            VehiculoLogEntity(
                logId = "mant_PV_1", vehiculoId = "PV", tipo = "MANTENIMIENTO", timestamp = System.currentTimeMillis() - 10 * DIA, km = 83_000.0,
                payloadJson = """{"tipoMantenimiento":"Aceite","proximoMantenimiento":88000.0}"""
            )
        )
        val v = repo.propio()!!.vencimientos.single()
        assertEquals(TipoServicio.ACEITE, v.servicio.tipo)
        assertEquals(3_800.0, v.restante!!, 0.0)
    }

    /** Abre la pantalla y sus formularios con datos, en claro y en oscuro, y deja las imágenes. */
    @Test
    fun laPantallaMuestraLoQueSigue() {
        runBlocking {
            repo.guardarServicio("PV", TipoServicio.FRENOS, hoy.minusDays(200), 70_000.0, 90_000.0, hoy.plusDays(165), null, null)
            repo.guardarServicio("PV", TipoServicio.ACEITE, hoy.minusDays(80), 79_500.0, 84_500.0, hoy.plusDays(100), "Filtro nuevo", null)
            repo.guardarServicio("PV", TipoServicio.BATERIA, hoy.minusDays(800), 40_000.0, null, hoy.minusDays(20), null, null)
            repo.reportarDano("PV", "Fuga de aceite en el brazo de la canasta", detiene = true)
            db.averiaDao().upsertAll(listOf(40 to 82_200.0, 0 to 84_200.0).map { (dias, km) ->
                AveriaEntity(caseId = "PV-$dias", vehiculoAsignado = "100900", kilometrajeFinal = km, atencionHoraFinalMillis = System.currentTimeMillis() - dias * DIA, estado = "Resuelta")
            })
        }
        for (oscuro in listOf(false, true)) {
            val i = InstrumentationRegistry.getInstrumentation()
            i.runOnMainSync { AppCompatDelegate.setDefaultNightMode(if (oscuro) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO) }
            val sufijo = if (oscuro) "Oscuro" else ""
            ActivityScenario.launch(RegistroActivity::class.java).use { e ->
                lateinit var f: MiVehiculoFragment
                e.onActivity { a ->
                    val raiz = a.findViewById<ViewGroup>(android.R.id.content)
                    raiz.removeAllViews()
                    f = MiVehiculoFragment()
                    a.supportFragmentManager.beginTransaction().replace(android.R.id.content, f).commitNow()
                }
                Thread.sleep(1_800)
                e.onActivity {
                    assertEquals(3, f.requireView().findViewById<ViewGroup>(R.id.listaVencimientos).childCount)
                    assertEquals(1, f.requireView().findViewById<ViewGroup>(R.id.listaDanos).childCount)
                }
                capturar("Vehiculo$sufijo")
                e.onActivity { f.requireView().findViewById<NestedScrollView>(R.id.scrollVehiculo).fullScroll(View.FOCUS_DOWN) }
                Thread.sleep(700)
                capturar("VehiculoFinal$sufijo")
                listOf(R.id.btnLectura to "Lectura", R.id.btnServicio to "Servicio", R.id.btnDano to "Dano").forEach { (boton, nombre) ->
                    e.onActivity { f.requireView().findViewById<View>(boton).performClick() }
                    Thread.sleep(1_100)
                    if (nombre == "Lectura") {
                        i.sendStringSync("842500")
                        Thread.sleep(400)
                    }
                    capturar("Hoja$nombre$sufijo")
                    e.onActivity { (f.childFragmentManager.findFragmentByTag("hoja") as DialogFragment).dismissNow() }
                }
            }
        }
    }

    private fun capturar(nombre: String) {
        val i = InstrumentationRegistry.getInstrumentation()
        val carpeta = File(i.targetContext.getExternalFilesDir(null), "capturas").apply { mkdirs() }
        val imagen = i.uiAutomation.takeScreenshot() ?: return
        File(carpeta, "$nombre.png").outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private companion object { const val UID = "prueba-vehiculo" }
}
