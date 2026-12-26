package com.Arasoftsolutions.tecniapp_ice

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.lifecycle.MutableLiveData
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
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.LocalizacionFragment
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.LocalizacionViewModel
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.OpcionPueblo
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.VistaCalleActivity
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test
    fun mapaDeLocalizaciones() {
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            lateinit var vm: LocalizacionViewModel
            escenario.onActivity { a ->
                val vista = a.findViewById<ViewGroup>(android.R.id.content)
                vista.removeAllViews()
                Navigation.setViewNavController(vista, NavController(a))
                val f = LocalizacionFragment()
                a.supportFragmentManager.beginTransaction().replace(android.R.id.content, f).commitNow()
                vm = ViewModelProvider(f)[LocalizacionViewModel::class.java]
            }
            Thread.sleep(3000)
            val pueblo = OpcionPueblo(PUEBLO, "Pueblo de prueba")
            escenario.onActivity {
                @Suppress("UNCHECKED_CAST")
                (vm.pueblos as MutableLiveData<List<OpcionPueblo>>).value = listOf(pueblo)
                vm.elegirPueblo(pueblo)
            }
            Thread.sleep(6000); capturar("mapa1")
            var distancia: Double? = null
            escenario.onActivity { vm.elegirCercana(10.2094, -83.7913, 400.0) { m -> distancia = m } }
            Thread.sleep(5000); capturar("mapa2")
            assertNotNull(distancia)
            assertEquals(31, vm.localizacion.value?.calleValor)
            // Los postes del mapa del ICE salen con su código y su lámpara.
            escenario.onActivity {
                @Suppress("UNCHECKED_CAST")
                (vm.postes as MutableLiveData<List<com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Poste>>).value =
                    com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed.leer("031001,1020980,-8379130,L91120|031002,1021020,-8379080,A100+T25|031003,1020930,-8379180")
            }
            Thread.sleep(2500); capturar("mapaPostes")
            // Un medidor tocado queda elegido con su localización completa.
            escenario.onActivity {
                val m = com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed.leerMedidores("0102", "03100112,1020985,-8379125|03100114,1021000,-8379110")
                @Suppress("UNCHECKED_CAST")
                (vm.medidores as MutableLiveData<List<com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PuntoMedidor>>).value = m
                vm.elegirMedidorDelMapa(m[0])
                assertEquals("010203100112", vm.localizacion.value?.medidor)
            }
            Thread.sleep(3500); capturar("mapaMedidores")
            repeat(2) { vez ->
                escenario.onActivity { a -> a.findViewById<android.view.View>(R.id.actionStreetView).performClick() }
                Thread.sleep(9000); capturar("mapaCalle${vez + 1}")
                escenario.onActivity { a -> a.findViewById<android.view.View>(R.id.streetViewActionClose).performClick() }
                Thread.sleep(1500)
            }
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
        const val PUEBLO = 990001
        val SIN_FOTOS = 10.15 to -83.95
        const val ID = 990_000_000
    }
}
