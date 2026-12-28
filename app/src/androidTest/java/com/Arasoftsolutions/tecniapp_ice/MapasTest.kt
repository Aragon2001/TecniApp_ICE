package com.Arasoftsolutions.tecniapp_ice

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavController
import androidx.navigation.Navigation
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaStaticMapProvider
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaUI
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasAdapter
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TipoAfectacion
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Elegido
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.MapaFragment
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.MapaViewModel
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.VistaCalleActivity
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Mapas con datos locales. Deja capturas en files/capturas; necesita internet para ver las imágenes de Google. */
@RunWith(AndroidJUnit4::class)
class MapasTest {
    private val instrumentacion = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentacion.targetContext
    private val db by lazy { AppDatabase.getInstance(app) }
    private val carpeta = File(app.getExternalFilesDir(null), "capturas").apply { mkdirs() }

    @Before
    fun preparar() {
        assumeTrue("Requiere no tener sesión iniciada", FirebaseAuth.getInstance().currentUser == null)
        listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION").forEach {
            instrumentacion.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.$it")
        }
        runBlocking {
            db.localizacionDao().insertAll(List(24) { i ->
                LocalizacionesEntity(ID + i, 30 + i / 6, "Calle de prueba ${30 + i / 6}", 10.2085 + (i % 6) * 0.0008, -83.7925 + (i / 6) * 0.0012, PUEBLO, 10 * (i % 6) + 9, 10 * (i % 6) + 1)
            })
        }
    }

    @After
    fun limpiar() = runBlocking { db.localizacionDao().eliminarPorPueblo(PUEBLO) }

    private fun capturar(nombre: String) = File(carpeta, "$nombre.png").outputStream().use {
        instrumentacion.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 90, it)
    }

    private fun deslizar() {
        instrumentacion.uiAutomation.executeShellCommand("input swipe 700 1100 400 1100 400").close()
        Thread.sleep(2500)
    }

    @Test
    fun elPuntoQuedaFijoAlGirar() {
        ActivityScenario.launch<VistaCalleActivity>(VistaCalleActivity.intent(app, 10.2100, -83.7900, "Avería de prueba")).use {
            Thread.sleep(12_000)
            capturar("calle1")
            deslizar(); capturar("calle2")
            repeat(3) { deslizar() }
            capturar("calle3")
        }
    }

    /** Un punto en la montaña, lejos de cualquier calle: avisa que no hay fotos y no se cierra. */
    @Test
    fun sinFotosCercaLoDiceYNoSeCierra() {
        ActivityScenario.launch<VistaCalleActivity>(VistaCalleActivity.intent(app, SIN_FOTOS.first, SIN_FOTOS.second, "Avería de prueba")).use { escenario ->
            Thread.sleep(8000)
            capturar("calleSinFotos")
            escenario.onActivity { assertTrue(it.findViewById<android.view.View>(R.id.sinFoto).isShown) }
        }
    }

    /** La red del ICE de unos postes de ejemplo: se dibuja, se toca, se busca y Street View se abre y se cierra dos veces. */
    @Test
    fun mapaConLaRed() {
        val carpetaRed = File(app.filesDir, "mapa").apply { mkdirs() }
        File(carpetaRed, "version").writeText("0")
        val postes = (1..12).joinToString("|") { n -> "P,${1021000 + n * 30},${-8379000 + n * 8},%04d031%03d00,C,10,A,1,1,S,,,707-1,102,,1".format(PUEBLO, n) }
        File(carpetaRed, "detalle-1021_8378.0").writeText("T;S;2 ACSR;707-1;102;\n0,1021030,-8378992,330,88\n$postes|T,1021090,-8378975,%04d03100300,R,25,73627,A,,707-1,102|L,1021060,-8378984,%04d03100200,L91120".format(PUEBLO, PUEBLO))
        File(carpetaRed, "lineas-102_837.0").writeText("A;RST;336 ACSR;1/0 ACSR;707-1;102;\n0,1021030,-8378992,330,88\nF,1021150,-8378960,R,R,707-1,102,DE PRUEBA")
        try {
            ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
                val f = MapaFragment()
                lateinit var vm: MapaViewModel
                escenario.onActivity { a ->
                    val vista = a.findViewById<ViewGroup>(android.R.id.content)
                    vista.removeAllViews()
                    Navigation.setViewNavController(vista, NavController(a))
                    a.supportFragmentManager.beginTransaction().replace(android.R.id.content, f).commitNow()
                    vm = ViewModelProvider(f)[MapaViewModel::class.java]
                }
                fun <T> en(hacer: () -> T): T { var r: Result<T>? = null; escenario.onActivity { r = runCatching(hacer) }; return r!!.getOrThrow() }
                fun vista(id: Int) = f.requireView().findViewById<android.view.View>(id)
                Thread.sleep(9000); capturar("mapa1")
                val l = "%04d03100300".format(PUEBLO)
                en { vm.elegir(Elegido.DePoste(l, Coordenada(10.2109, -83.78976)), 18.0) }
                // El emulador a veces tarda en mover el mapa: se espera a que cargue, no un tiempo fijo.
                for (i in 1..40) { if (en { vm.red.value.detalle.postes.size } == 12) break; Thread.sleep(1000) }
                Thread.sleep(2000); capturar("mapa_poste")
                assertEquals(12, en { vm.red.value.detalle.postes.size })
                assertTrue(en { vista(R.id.tarjeta).isShown })
                en { vm.elegirDeLaRed(mapOf("que" to "primaria", "t" to "A", "f" to "RST", "c" to "336 ACSR", "ct" to "707-1", "s" to "102"), Coordenada(10.2115, -83.7896)) }
                Thread.sleep(1500); capturar("mapa_linea")
                en { vista(R.id.btnCapas).performClick() }
                Thread.sleep(1500); capturar("mapa_capas")
                en { (f.childFragmentManager.findFragmentByTag("capas") as androidx.fragment.app.DialogFragment).dismiss(); vista(R.id.etBuscar).requestFocus(); f.requireView().findViewById<android.widget.EditText>(R.id.etBuscar).setText("%04d-31".format(PUEBLO)) }
                Thread.sleep(2000); capturar("mapa_buscar")
                assertTrue(en { vista(R.id.cajaSugerencias).isShown })
                en { vm.elegir(Elegido.DePoste(l, Coordenada(10.2109, -83.78976))); vista(R.id.etBuscar).clearFocus() }
                Thread.sleep(1500)
                repeat(2) { vez ->
                    en { vista(R.id.btnVerCalle).performClick() }
                    Thread.sleep(8000); capturar("mapaCalle${vez + 1}")
                    en { vista(R.id.btnCerrarCalle).performClick() }
                    Thread.sleep(1500)
                }
            }
        } finally {
            carpetaRed.listFiles().orEmpty().filter { it.name.startsWith("detalle-") || it.name.startsWith("lineas-") || it.name == "version" }.forEach { it.delete() }
        }
    }

    @Test
    fun opcionesEImagenCompartida() {
        val averia = AveriaUI(
            id = "PRUEBA", descripcion = "Avería #PRUEBA", fechaMillis = 0, causa = "", estado = "Pendiente", tecnico = "", tecnicoUid = null,
            atendidoPor = "", atendidoPorUid = null, observaciones = "", nise = "", agencia = "Guápiles", region = "HUETAR ATLÁNTICA", zonaTag = null,
            lat = 10.2100, lng = -83.7900, vehiculo = null, materialesResumen = "", materialesDetalle = emptyList(), horaAtencionInicio = null,
            horaAtencionFinal = null, horaLlegada = null, kilometrajeInicio = null, kilometrajeLlegada = null, kilometrajeFinal = null, horaInicio = null,
            horaFinal = null, cliente = "Persona", localizacion = null, direccion = "Frente al parque", tecnicosAtendieron = emptyList(),
            tipoAfectacion = TipoAfectacion.values().first(), numeroMedidor = null, medidorCalle = null, medidorPueblo = null, medidorMetros = null,
            medidorPoste = null, estadoClor = null, causaClor = "Falta de servicio", observacionesClor = null, evidencias = emptyList()
        )
        val mapa = AveriaStaticMapProvider.bitmapOrNull(app, AveriaStaticMapProvider.buildUrl(app, averia.lat, averia.lng, averia.agencia), aunqueHayaTope = true)
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            escenario.onActivity { a ->
                val padre = a.findViewById<ViewGroup>(android.R.id.content)
                val imagen = AveriasAdapter({}, {}, {}, {}, {}, {}).onCreateViewHolder(padre, 0).dibujar(averia, 1000, mapa, padre)
                File(carpeta, "compartida.png").outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 90, it) }
                AveriaMapLauncher.show(a, averia.lat, averia.lng, averia.descripcion)
            }
            Thread.sleep(1200); capturar("opciones")
        }
        assertTrue("No bajó el mapa de Google", mapa != null)
    }

    private companion object {
        const val PUEBLO = 9901
        val SIN_FOTOS = 10.15 to -83.95
        const val ID = 990_000_000
    }
}
