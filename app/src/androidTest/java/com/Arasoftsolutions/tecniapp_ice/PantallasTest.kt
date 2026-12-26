package com.Arasoftsolutions.tecniapp_ice

import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.Navigation
import androidx.navigation.fragment.FragmentNavigator
import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Zona
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.*
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.*
import com.Arasoftsolutions.tecniapp_ice.ui.zonas.*
import com.google.firebase.auth.FirebaseAuth
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Abre cada destino de navegación, lo recrea (como al girar) y lo cierra. Detecta fallos de
 * layout, tema y ciclo de vida. Sin sesión, para no tocar datos reales.
 */
@Suppress("UNCHECKED_CAST")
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
                        (vista as ViewGroup).removeAllViews()
                        Navigation.setViewNavController(vista, NavController(activity))
                        activity.supportFragmentManager.beginTransaction()
                            .replace(android.R.id.content, Class.forName(clase).newInstance() as Fragment)
                            .commitNow()
                    }
                    Thread.sleep(900)
                    capturar(clase.substringAfterLast('.'))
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

    private fun abrirCon(pantalla: Fragment, usar: (ActivityScenario<RegistroActivity>) -> Unit) {
        assumeTrue(FirebaseAuth.getInstance().currentUser == null)
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            escenario.onActivity { a ->
                val vista = a.findViewById<ViewGroup>(android.R.id.content)
                vista.removeAllViews()
                Navigation.setViewNavController(vista, NavController(a))
                a.supportFragmentManager.beginTransaction().replace(android.R.id.content, pantalla).commitNow()
            }
            Thread.sleep(1500)
            usar(escenario)
        }
    }

    /** Lista, detalle, creación con error y visita que queda pendiente. No guarda nada. */
    @Test
    fun luminariasMuestraListaFormularioYErrores() {
        val ahora = System.currentTimeMillis()
        val dia = 86_400_000L
        val base = Luminaria(id = 1, vehiculoId = 1, localizacion = "0310003044", estado = "PENDIENTE", fechaRegistro = ahora - 3 * dia, cantidad = 2, falla = "APAGADA", cliente = "Cliente de prueba", contacto = "8888-1111, 2222-3333", creadoPor = "Jefatura")
        val lista = listOf(
            base, base.copy(id = 2, localizacion = "0310003050", cantidad = 1, falla = null, vehiculoId = 0, cliente = null), base.copy(id = 3, localizacion = "0310003061", motivo = "Faltó material", motivoPor = "Luis", motivoEn = ahora - dia),
            base.copy(id = 4, localizacion = "0310004010", estado = "REPARADA", fechaReparacion = ahora - dia, ejecutorNombre = "Luis Prueba", resultado = "REPARADA", horaInicio = ahora - dia - 3_600_000)
        )
        val pantalla = LuminariasFragment()
        abrirCon(pantalla) { escenario ->
            val vm = androidx.lifecycle.ViewModelProvider(pantalla)[LuminariasViewModel::class.java]
            val estado = LuminariasViewModel::class.java.getDeclaredField("_estado").apply { isAccessible = true }.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<EstadoLuminarias>
            val yo = QuienLuminaria("Luis Prueba", "1", false, 1)
            estado.value = EstadoLuminarias(false, "Guácimo", "u", yo, pueblos = mapOf(310 to "Guápiles"), lista = lista, filtro = FiltroLuminarias(camion = 1))
            Thread.sleep(800); capturar("luz_lista")
            escenario.onActivity { pantalla.mostrar(lista[2], AccionLuminaria.VER) }
            Thread.sleep(1500); capturar("luz_ver")
            fun hoja() = pantalla.childFragmentManager.fragments.filterIsInstance<LuminariaSheet>().single()
            fun textos(v: android.view.View): List<String> = if (v is ViewGroup) (0 until v.childCount).flatMap { textos(v.getChildAt(it)) } else listOfNotNull((v as? android.widget.TextView)?.text?.toString())
            fun boton(texto: String) = escenario.onActivity { a ->
                val encontrados = ArrayList<android.view.View>()
                hoja().requireView().findViewsWithText(encontrados, texto, android.view.View.FIND_VIEWS_WITH_TEXT)
                encontrados.first { it is android.widget.Button && it.isShown }.performClick()
            }
            boton("Atender"); Thread.sleep(1200); capturar("luz_atender")
            boton("No se pudo reparar"); Thread.sleep(500)
            escenario.onActivity { hoja().requireView().findViewById<android.view.View>(R.id.btnGuardar).performClick() }
            Thread.sleep(800); capturar("luz_motivo")
            escenario.onActivity { assertTrue("falta «por qué queda pendiente»", textos(hoja().requireView()).any { "motivo" in it.lowercase() || "por qué" in it.lowercase() }) }
            escenario.recreate()
            Thread.sleep(1200); capturar("luz_recreada")
        }
        val jefe = LuminariasFragment()
        abrirCon(jefe) { escenario ->
            val vm = androidx.lifecycle.ViewModelProvider(jefe)[LuminariasViewModel::class.java]
            val estado = LuminariasViewModel::class.java.getDeclaredField("_estado").apply { isAccessible = true }.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<EstadoLuminarias>
            estado.value = EstadoLuminarias(false, "Guácimo", "u", QuienLuminaria("Ana Jefa", "2", true, null), pueblos = mapOf(310 to "Guápiles"), lista = lista)
            Thread.sleep(600); capturar("luz_jefatura")
            escenario.onActivity { jefe.mostrar(vm.nueva(), AccionLuminaria.CREAR) }
            Thread.sleep(1200); capturar("luz_crear")
        }
    }

    /** Al elegir una calle el panel se recoge y deja ver el mapa; el botón lo vuelve a abrir. */
    @Test
    fun localizacionRecogeElPanel() {
        val pantalla = com.Arasoftsolutions.tecniapp_ice.ui.localizacion.LocalizacionFragment()
        abrirCon(pantalla) { escenario ->
            val campos = { pantalla.requireView().findViewById<android.view.View>(R.id.camposBusqueda) }
            escenario.onActivity {
                assertTrue(campos().isShown)
                val vm = androidx.lifecycle.ViewModelProvider(pantalla)[com.Arasoftsolutions.tecniapp_ice.ui.localizacion.LocalizacionViewModel::class.java]
                vm.elegirCalle(com.Arasoftsolutions.tecniapp_ice.ui.localizacion.OpcionCalle(
                    com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity(id = 1, calle = 3, direccion = "Bella Vista", latitud = 10.2052, longitud = -83.7434, pueblo = 310, alPoste = 99, delPoste = 44), false))
                assertTrue("el panel sigue abierto", !campos().isShown)
            }
            Thread.sleep(3000); capturar("mapa_recogido")
            escenario.onActivity { pantalla.requireView().findViewById<android.view.View>(R.id.btnBusqueda).performClick(); assertTrue(campos().isShown) }
            Thread.sleep(800); capturar("mapa_abierto")
        }
    }

    @Test
    fun tableroYZonasConDatos() {
        val hoy = java.time.LocalDate.now()
        val dias = (1..29).map { i ->
            val n = 3 + i % 7
            hoy.minusDays(i.toLong()).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) to ResumenDia(
                Grupo("Región", n, n - 1, 400.0 * n, 42_000.0 * n), i % 3, mapOf("GUAPILES" to Grupo("Guápiles", n, n - 1, 300.0 * n, 40_000.0 * n), "LIMON" to Grupo("Limón", 1, 1, 100.0, 2_000.0)),
                mapOf("707_2" to Grupo("707 - 2", ab = 300.0, am = 9_000.0)), mapOf("RAMA" to Grupo("Ramas sobre la línea", n), "X" to Grupo("Fusible quemado", 1)), mapOf("h1" to 2, "h2" to 1, "mas" to 1), Tiempo(n, n * 25.0), Tiempo(n, n * 95.0)
            )
        }
        val tablero = TableroFragment()
        abrirCon(tablero) { escenario ->
            escenario.onActivity { TableroFragment.pintarDatos(tablero.requireView().findViewById<android.widget.LinearLayout>(R.id.contenido).apply { removeAllViews() }, EstadoTablero("Huetar Atlántica", datos = dias, abonados = Abonados(60_000, mapOf("GUAPILES" to 40_000, "LIMON" to 20_000), mapOf("707_2" to 5_000))), hoy) }
            Thread.sleep(800); capturar("tablero")
            escenario.onActivity { (tablero.requireView() as androidx.core.widget.NestedScrollView).scrollTo(0, 1900) }
            Thread.sleep(500); capturar("tablero_2")
        }
        val zonas = ZonasFragment()
        abrirCon(zonas) {
            val vm = androidx.lifecycle.ViewModelProvider(zonas)[ZonasViewModel::class.java]
            val estado = ZonasViewModel::class.java.getDeclaredField("_estado").apply { isAccessible = true }.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<EstadoZonas>
            Thread.sleep(1000)
            estado.value = EstadoZonas(false, "Guácimo", listOf("Guácimo", "Guápiles"), Zona("Guácimo", pueblos = mapOf("0310" to "N", "0483" to "A")),
                pueblos = listOf(PuebloRed("0483", "Guácimo", mapOf("GUACIMO" to 900)), PuebloRed("0310", "Guápiles", mapOf("GUAPILES" to 1200)), PuebloRed("0484", "Pocora", mapOf("GUACIMO" to 300))))
            Thread.sleep(1000); capturar("zonas")
        }
    }

    /** El formulario de avería nueva abre, avisa lo que falta y muestra los datos del cliente. No guarda nada. */
    @Test
    fun nuevaAveriaAvisaLoQueFalta() {
        assumeTrue(FirebaseAuth.getInstance().currentUser == null)
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            lateinit var lista: Fragment
            escenario.onActivity { a ->
                val vista = a.findViewById<ViewGroup>(android.R.id.content)
                vista.removeAllViews()
                Navigation.setViewNavController(vista, NavController(a))
                lista = com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasFragment()
                a.supportFragmentManager.beginTransaction().replace(android.R.id.content, lista).commitNow()
            }
            Thread.sleep(1500); capturar("averias_boton")
            escenario.onActivity { lista.requireView().findViewById<android.view.View>(R.id.fabNueva).performClick() }
            Thread.sleep(1500); capturar("nueva_sector")
            fun tocar(id: Int) = escenario.onActivity {
                lista.childFragmentManager.fragments.filterIsInstance<com.Arasoftsolutions.tecniapp_ice.ui.averias.NuevaAveriaSheet>().single().requireView().findViewById<android.view.View>(id).performClick()
            }
            tocar(R.id.btnCliente)
            Thread.sleep(600)
            tocar(R.id.btnPendiente)
            Thread.sleep(1200); capturar("nueva_falta")
        }
    }

    /** Asignar una avería y la hoja de alertas abren y sobreviven a un giro. */
    @Test
    fun asignarYAlertasAbren() {
        assumeTrue(FirebaseAuth.getInstance().currentUser == null)
        val db = com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase.getInstance(InstrumentationRegistry.getInstrumentation().targetContext)
        val caso = com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity(caseId = "PRUEBA-1", estado = "Pendiente", agencia = "Guácimo", fechaInicioMillis = System.currentTimeMillis())
        kotlinx.coroutines.runBlocking { db.averiaDao().upsertAll(listOf(caso)) }
        try {
            val lista = com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasFragment()
            abrirCon(lista) { escenario ->
                capturar("averias_pueblos")
                escenario.onActivity { com.Arasoftsolutions.tecniapp_ice.ui.averias.AsignarSheet.nueva("PRUEBA-1").showNow(lista.childFragmentManager, "asignar") }
                Thread.sleep(1200); capturar("asignar")
                escenario.onActivity {
                    val hoja = lista.childFragmentManager.findFragmentByTag("asignar") as androidx.fragment.app.DialogFragment
                    assertTrue(hoja.requireView().findViewById<android.widget.TextView>(R.id.tvCaso).text.contains("PRUEBA-1"))
                    hoja.dismissNow()
                    com.Arasoftsolutions.tecniapp_ice.ui.averias.AlertasSheet().showNow(lista.childFragmentManager, "alertas")
                }
                Thread.sleep(1200); capturar("alertas")
                escenario.recreate()
                Thread.sleep(800)
            }
        } finally {
            db.openHelper.writableDatabase.execSQL("DELETE FROM averias WHERE caseId = 'PRUEBA-1'")
        }
    }

    @Test
    fun principalSinSesionNoSeCierra() {
        assumeTrue(FirebaseAuth.getInstance().currentUser == null)
        ActivityScenario.launch(ActivityMain::class.java).use { Thread.sleep(1500) }
    }

    /** Deja una imagen por pantalla en files/capturas para revisarlas con adb pull. */
    private fun capturar(nombre: String) {
        val instrumentacion = InstrumentationRegistry.getInstrumentation()
        val carpeta = File(instrumentacion.targetContext.getExternalFilesDir(null), "capturas").apply { mkdirs() }
        val imagen = instrumentacion.uiAutomation.takeScreenshot() ?: return
        File(carpeta, "$nombre.png").outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 90, it) }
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
