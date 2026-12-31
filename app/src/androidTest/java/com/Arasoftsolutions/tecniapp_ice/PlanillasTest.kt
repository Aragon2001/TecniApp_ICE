package com.Arasoftsolutions.tecniapp_ice

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.Arasoftsolutions.tecniapp_ice.ui.averias.aUi
import com.Arasoftsolutions.tecniapp_ice.formatos.Emisor
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaReparacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.TecnicoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.ColaboracionEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Firma
import com.Arasoftsolutions.tecniapp_ice.jornada.Guardia
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaEquipo
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.reportes.InformeExcel
import com.Arasoftsolutions.tecniapp_ice.reportes.InformePdf
import com.Arasoftsolutions.tecniapp_ice.reportes.Informes
import com.Arasoftsolutions.tecniapp_ice.reportes.ReportesRepository
import com.Arasoftsolutions.tecniapp_ice.reportes.TipoInforme
import com.Arasoftsolutions.tecniapp_ice.ui.reportes.ReportesFragment
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDetalleBottomSheet
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaUI
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasFragment
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasViewModel
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicoAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TipoAfectacion
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.ColaboracionSheet
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DocumentoPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.FirmaSheet
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.GuardiaSheet
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.ParametrosSheet
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaExcel
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaPdf
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillasHomeFragment
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.RevisionSheet
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.TramoSheet
import com.Arasoftsolutions.tecniapp_ice.jornada.LaborEntity
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.TrabajoLabor
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.detalleCompleto
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.runBlocking
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/** Planillas de punta a punta con datos locales. Sin sesión y con Firebase desconectado. */
@RunWith(AndroidJUnit4::class)
class PlanillasTest {

    @get:Rule
    val migraciones = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val db by lazy { AppDatabase.getInstance(app) }
    private val repo by lazy { JornadaRepository.getInstance(app) }
    private val dia: LocalDate = JornadaRepository.hoy().minusDays(1)
    private val carpeta = File(app.getExternalFilesDir(null), "capturas").apply { mkdirs() }

    @Before
    fun preparar() {
        assumeTrue("Requiere no tener sesión iniciada", FirebaseAuth.getInstance().currentUser == null)
        FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS).goOffline()
        repo.sesion = { UID }
        runBlocking {
            limpiar()
            db.usuarioDao().upsert(
                UserEntity(uid = UID).apply {
                    nombre = "Persona"; primerApellido = "De Prueba"; cedula = CEDULA; placaVehiculo = "100-200"
                    agencia = "Guácimo"; subregionNombre = "Guápiles"; rol = "supervisor"
                }
            )
            db.tecnicoDao().insertAll(listOf(TecnicoEntity(CEDULA, "Persona De Prueba"), TecnicoEntity("702220222", "Compañera De Prueba")))
            db.vehiculoDao().insertAll(listOf(vehiculo("P1", 100200, 1), vehiculo("P2", 100300, 2)))
        }
    }

    private fun vehiculo(id: String, placa: Long, n: Int) =
        VehiculoEntity(vehiculoId = id, placaRaw = placa.toString(), agencia = "Guácimo", placa = placa, id = n)

    @After
    fun terminar() {
        if (FirebaseAuth.getInstance().currentUser == null) limpiar()
    }

    private fun limpiar() {
        val sql = db.openHelper.writableDatabase
        listOf("tramo", "planilla", "colaboracion", "config").forEach { sql.execSQL("DELETE FROM jornada_$it") }
        sql.execSQL("DELETE FROM averias WHERE caseId LIKE 'PRUEBA%'")
        sql.execSQL("DELETE FROM luminaria_reparacion WHERE id < 0")
        sql.execSQL("DELETE FROM usuarios WHERE uid = '$UID'")
        sql.execSQL("DELETE FROM vehiculo WHERE vehiculoId IN ('P1', 'P2')")
        sql.execSQL("DELETE FROM tecnicos WHERE cedula IN ('$CEDULA', '702220222')")
    }

    private fun averia(id: String, inicio: Int, fin: Int?, estado: String = "Resuelta") = AveriaEntity(
        caseId = "PRUEBA$id", estado = estado, causa = "Fusible quemado", nombreAgencia = "Guácimo",
        atencionHoraInicioMillis = dia.aMillis(inicio), atencionHoraFinalMillis = fin?.let { dia.aMillis() + it * 60_000L },
        vehiculoAsignado = "100200", localizacion = "Calle 3, poste 14", kilometrajeInicio = 1000.0, kilometrajeFinal = 1024.0,
        tecnicosAtendieronJson = """[{"cedula":"$CEDULA","nombre":"Persona De Prueba"}]"""
    )

    private fun colaboracion() = ColaboracionEntity(
        id = "C1", tipo = "AVERIA", referencia = "PRUEBA9", titulo = "Avería PRUEBA9", lugar = "Guácimo centro",
        placaOrigen = "100300", placaDestino = "100200", origenUid = "otra", origenNombre = "Compañera De Prueba",
        inicio = dia.aMillis(19 * 60), fin = dia.aMillis(20 * 60 + 30), pideMateriales = false
    )

    private suspend fun llenar() {
        db.averiaDao().upsertAll(listOf(averia("1", 9 * 60, 10 * 60 + 30), averia("2", 22 * 60, 25 * 60), averia("3", 600, 660, "Anulada")))
        db.luminariaReparacionDao().insertar(
            LuminariaReparacionEntity(
                id = -1, vehiculoId = 1, localizacion = "202030301515", estado = "REPARADA", ejecutorCedula = CEDULA,
                ejecutorNombre = "Persona De Prueba", horaInicio = dia.aMillis(13 * 60), fechaReparacion = dia.aMillis(14 * 60)
            )
        )
        repo.guardarTramo(labor(7 * 60, 9 * 60))
        db.jornadaDao().guardarColaboracion(colaboracion())
        repo.armarDia(dia)
    }

    private fun labor(inicio: Int, fin: Int) = TramoEntity(
        id = JornadaRepository.nuevoIdLabor(UID), uid = UID, dia = dia.toString(), inicio = dia.aMillis(inicio), fin = dia.aMillis(fin),
        tipo = TipoTramo.LABOR.name, labor = "Poda de árboles", ordenSap = "10100448886", detalle = "Poda en ramal principal"
    )

    @Test
    fun migracionDe31A32ConservaDatosYCoincideConElEsquema() {
        migraciones.createDatabase("migracion", 31).use {
            it.execSQL("INSERT INTO luminaria_reparacion (id, vehiculoId, localizacion, estado, ejecutorNombre, fechaRegistro, fechaCarga) VALUES (5, 1, 'x', 'REPARADA', 'y', 1, 1)")
        }
        migraciones.runMigrationsAndValidate("migracion", 33, true, AppDatabase.MIGRATION_31_32, AppDatabase.MIGRATION_32_33).use { nueva ->
            nueva.query("SELECT localizacion FROM luminaria_reparacion WHERE id = 5 AND horaInicio IS NULL").use { assertTrue(it.moveToFirst()) }
        }
    }

    @Test
    fun migracionDe35A36ConservaLasLabores() {
        migraciones.createDatabase("migracion36", 35).use { it.execSQL("INSERT INTO jornada_labor (id, nombre, categoria, ultimoUso) VALUES ('sap_1', 'Poda', '', 0)") }
        migraciones.runMigrationsAndValidate("migracion36", 36, true, AppDatabase.MIGRATION_35_36).use { nueva ->
            nueva.query("SELECT nombre FROM jornada_labor WHERE id = 'sap_1' AND circuito IS NULL").use { assertTrue(it.moveToFirst()) }
        }
    }

    @Test
    fun laLaborLlevaSusDatosYSuOrden() = runBlocking {
        db.jornadaDao().renovarOrdenes(listOf(
            LaborEntity("sap_101", "Manto de aisladores Guápiles", "Orden SAP", "101", circuito = "707-4"),
            LaborEntity("sap_102", "Manto de aisladores Cariari", "Orden SAP", "102", circuito = "707-3"),
            LaborEntity("cir_707-4", "Guápiles", "Circuito"), LaborEntity("cir_707-3", "Cariari", "Circuito")
        ))
        assertEquals("Guápiles", repo.circuitos()["707-4"])
        assertTrue(repo.labores().none { it.id.startsWith("cir_") })
        val c = CatalogoLabores.de(app)
        val x = TrabajoLabor("Mantener_Aisladores", ct = "707-4")
        repo.guardarTramo(labor(7 * 60, 9 * 60).copy(labor = c.nombreDe(x.a, null), ordenSap = "101", trabajoJson = CatalogoLabores.escribir(x)))
        val t = repo.tramos(UID, dia, dia).single()
        assertEquals("707-4", CatalogoLabores.leerTrabajo(t.trabajoJson)?.ct)
        assertTrue(t.detalleCompleto.orEmpty().contains("707-4"))
        listOf(false, true).forEach { noche ->
            val s = if (noche) "_n" else ""
            hoja(noche, "h_labor$s") { TramoSheet.editar(dia, t.id) }
            hoja(noche, "h_labor_nueva$s") { TramoSheet.nueva(dia, null, null) }
        }
    }

    /** Tipo, actividad, subactividad y circuito, hasta llegar a la orden. */
    @Test
    fun laLaborSeRespondePasoAPaso() = runBlocking {
        db.jornadaDao().renovarOrdenes(listOf(
            LaborEntity("sap_101", "Manto de aisladores Guápiles", "Orden SAP", "101", circuito = "707-4"),
            LaborEntity("sap_102", "Manto de aisladores Cariari", "Orden SAP", "102", circuito = "707-3"),
            LaborEntity("sap_201", "Inspección ordinaria de red Guápiles", "Orden SAP", "201", circuito = "707-4"),
            LaborEntity("sap_202", "Inspección con dron de red Guápiles", "Orden SAP", "202", circuito = "707-4"),
            LaborEntity("cir_707-4", "Guápiles", "Circuito"), LaborEntity("cir_707-3", "Cariari", "Circuito")
        ))
        abrir(false) { escenario ->
            escenario.onActivity { TramoSheet.nueva(dia, null, null).show(it.supportFragmentManager, "hoja") }
            Thread.sleep(1500)
            fun ver(uso: (View) -> Unit) = escenario.onActivity { a -> uso((a.supportFragmentManager.findFragmentByTag("hoja") as DialogFragment).requireView()) }
            fun textos(v: View): List<android.widget.TextView> = if (v.visibility != View.VISIBLE) emptyList() else if (v is ViewGroup) (0 until v.childCount).flatMap { textos(v.getChildAt(it)) } else listOfNotNull(v as? android.widget.TextView)
            fun tocar(t: String) {
                ver { raiz ->
                    var v: View? = textos(raiz).firstOrNull { it.text.toString() == t }
                    assertTrue("no se ve «$t»", v != null)
                    while (v != null && !v.isClickable) v = v.parent as? View
                    v!!.performClick()
                }
                Thread.sleep(500)
            }
            fun datos(si: Boolean) = ver { assertEquals(if (si) View.VISIBLE else View.GONE, it.findViewById<View>(R.id.bloqueDatos).visibility) }
            fun orden(n: String) = ver { assertEquals(n, it.findViewById<android.widget.TextView>(R.id.etOrden).text.toString()) }
            var lista = false
            for (i in 0 until 40) { ver { raiz -> lista = textos(raiz).any { it.text.toString() == "Comercial" } }; if (lista) break; Thread.sleep(500) }
            datos(false)
            tocar("Mantenimiento Preventivo"); capturar("q_actividad"); datos(false)
            tocar("Inspección de Línea"); capturar("q_sub"); datos(false)
            tocar("Inspección de Red Aérea"); datos(true); orden(""); capturar("q_ordenes")
            tocar("202"); orden("202"); capturar("q_elegida")
            // Cambiar una respuesta borra las que dependían de ella.
            tocar("Inspección de Línea"); datos(false); orden("")
            tocar("Mantenimiento de Aisladores"); datos(true); orden(""); capturar("q_circuito")
            ver { raiz ->
                val circuito = raiz.findViewById<ViewGroup>(R.id.cajaCircuito).getChildAt(0) as com.google.android.material.textfield.TextInputLayout
                (circuito.editText as android.widget.AutoCompleteTextView).onItemClickListener.onItemClick(null, null, 0, 0)
            }
            Thread.sleep(500); orden("102"); capturar("q_lista")
            tocar(app.getString(R.string.planilla_otra_orden)); capturar("q_otra")
            tocar(app.getString(R.string.planilla_volver_ordenes)); orden("102")
            tocar("Mantenimiento Preventivo"); datos(false); tocar(app.getString(R.string.planilla_buscar_nombre)); capturar("q_buscar")
        }
    }

    @Test
    fun laPlanillaSeArmaSolaSinDuplicarNiPisarCorrecciones() = runBlocking {
        llenar()
        fun ids(l: List<TramoEntity>) = l.map { it.id.substringBefore('_') + it.referencia.orEmpty() }
        var t = repo.tramos(UID, dia, dia)
        assertEquals(listOf("LA", "AVPRUEBA1", "LU202030301515", "AVPRUEBA2"), ids(t))
        assertEquals(180, ((t.last().fin!! - t.last().inicio) / 60_000).toInt())

        repo.armarDia(dia)
        assertEquals(4, repo.tramos(UID, dia, dia).size)

        // Lo corregido a mano se respeta aunque el caso cambie después.
        repo.guardarTramo(t[1].copy(fin = dia.aMillis(11 * 60), editado = true))
        repo.eliminarTramo(t[2])
        db.averiaDao().upsertAll(listOf(averia("1", 9 * 60, 12 * 60)))
        repo.armarDia(dia)
        t = repo.tramos(UID, dia, dia)
        assertEquals(dia.aMillis(11 * 60), t[1].fin)
        assertEquals(3, t.size)

        // Un caso anulado después sale de la planilla.
        db.averiaDao().upsertAll(listOf(averia("2", 22 * 60, 25 * 60, "Anulada")))
        repo.armarDia(dia)
        assertEquals(2, repo.tramos(UID, dia, dia).size)

        // Y vuelve si se resuelve otra vez; lo que quitó la persona, no.
        db.averiaDao().upsertAll(listOf(averia("2", 22 * 60, 25 * 60)))
        repo.armarDia(dia)
        assertEquals(3, repo.tramos(UID, dia, dia).size)

        // Con la jornada incompleta no se envía; completarla llena los ratos vacíos.
        val ratos = CalculoJornada.huecos(dia, repo.tramos(UID, dia, dia).map { it.intervalo(System.currentTimeMillis()) }, repo.parametros(), Long.MAX_VALUE)
        if (ratos.isNotEmpty()) {
            assertTrue(runCatching { repo.enviarPlanilla(dia, FIRMA) }.isFailure)
            repo.completarJornada(labor(7 * 60, 8 * 60).copy(inicio = ratos[0].inicio, fin = ratos[0].fin), ratos)
        }
        repo.enviarPlanilla(dia, FIRMA)
        assertEquals(EstadoPlanilla.ENVIADA.name, repo.planillas(UID, dia, dia).single().estado)
        repo.guardarTramo(labor(15 * 60, 16 * 60))
        repo.planillas(UID, dia, dia).single().let {
            assertEquals(EstadoPlanilla.ABIERTA.name, it.estado)
            assertEquals(null, it.firma)
        }
        db.jornadaDao().guardarPlanilla(repo.planillas(UID, dia, dia).single().copy(estado = EstadoPlanilla.APROBADA.name))
        assertTrue(runCatching { repo.guardarTramo(labor(16 * 60, 17 * 60)) }.isFailure)
    }

    @Test
    fun laCuadrillaInvitadaCompletaSuParteConSusPropiasHoras() = runBlocking {
        db.jornadaDao().guardarColaboracion(colaboracion())
        // Al sumarse sus técnicos al caso, no debe contar dos veces.
        db.averiaDao().upsertAll(listOf(averia("9", 18 * 60, 20 * 60)))
        repo.responderColaboracion(
            "C1", dia.aMillis(19 * 60), dia.aMillis(21 * 60), 10.0, 25.0,
            listOf(TecnicoAtencion(cedula = CEDULA, nombre = "Persona De Prueba")), emptyList(), "Cambio de fusible"
        )
        val t = repo.tramos(UID, dia, dia).single()
        assertEquals(TipoTramo.COLABORACION.name, t.tipo)
        assertEquals(dia.aMillis(21 * 60), t.fin)
        assertEquals("PRUEBA9", t.referencia)
        assertTrue(runCatching { repo.responderColaboracion("C1", 0, 1, null, null, emptyList(), emptyList(), "") }.isFailure)
    }

    @Test
    fun loHechoEnLaWebSeUneSinPerderLoDelTelefono() = runBlocking {
        val uid = "union"
        val d = dia.toString()
        fun tramo(id: String, detalle: String, en: Long) =
            TramoEntity(id, uid, d, dia.aMillis(480), dia.aMillis(540), TipoTramo.LABOR.name, "Poda", detalle = detalle, updatedAt = en)
        fun remota(en: Long, quitados: Set<String>, vararg t: TramoEntity) = PlanillaEquipo(
            uid, dia, "", "", "", "", EstadoPlanilla.ABIERTA, null, null, null, en, t.toList(), quitados
        )
        val dao = db.jornadaDao()
        dao.guardarTramos(listOf(tramo("a", "teléfono", 50), tramo("b", "viejo", 10), tramo("c", "se quita", 10)))
        dao.guardarPlanilla(com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaDiaEntity(uid, d, pendiente = true, updatedAt = 50))

        repo.unirRemota(uid, remota(40, setOf("c"), tramo("a", "web", 20), tramo("b", "web", 40), tramo("d", "web", 40)))
        assertEquals(
            mapOf("a" to "teléfono", "b" to "web", "d" to "web"),
            dao.tramosDelDia(uid, d).filter { !it.eliminado }.associate { it.id to it.detalle }
        )
        assertTrue("lo unido debe subirse", dao.planilla(uid, d)!!.pendiente)

        val subida = dao.planilla(uid, d)!!.copy(pendiente = false)
        dao.guardarPlanilla(subida)
        repo.unirRemota(uid, remota(subida.updatedAt - 1, emptySet(), tramo("e", "antiguo", 1)))
        assertEquals("una copia vieja no cambia nada", 3, dao.tramosDelDia(uid, d).count { !it.eliminado })
    }

    @Test
    fun documentosSeGeneranYLasFilasSumanElTotal() = runBlocking {
        llenar()
        val p = ParametrosJornada(feriadosNacionales = false, diasLaborales = java.time.DayOfWeek.values().toSet())
        val base = repo.tramos(UID, dia, dia) + labor(9 * 60, 11 * 60)
        val d = DocumentoPlanilla.de(repo.trabajador()!!, "Planilla de disponibilidad", "9 nov al 16 nov", base, p)
            .copy(firma = FIRMA, estado = EstadoPlanilla.APROBADA, revisadoPor = "Jefatura De Prueba")
        assertEquals(d.total.total, d.filas.sumOf { it.horas.total })
        val largo = d.copy(tramos = (0..11).flatMap { n -> base.map { it.copy(inicio = it.inicio + n * 86_400_000L, fin = it.fin!! + n * 86_400_000L, dia = dia.plusDays(n.toLong()).toString()) } })
        val pdf = File(carpeta, "planilla.pdf")
        pdf.outputStream().use { PlanillaPdf.escribir(app, listOf(d, largo), it) }
        PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            assertTrue(r.pageCount >= 3)
            listOf(0, 1, r.pageCount - 1).forEach { n ->
                r.openPage(n).use { hoja ->
                    val imagen = Bitmap.createBitmap(hoja.width * 2, hoja.height * 2, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
                    hoja.render(imagen, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    guardar("pdf_$n", imagen)
                }
            }
        }
        // Los demás documentos oficiales, con el mismo membrete.
        val t0 = base.first().inicio
        val caso = com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity(caseId = "IM-1501483-3-453822", estado = "Resuelta", fechaInicioMillis = t0)
        val hoja = caso.aUi().copy(
            observaciones = "Se despejó la rama y se cambió el fusible. ".repeat(40), causa = "Rama sobre la línea", atendidoPor = "Ana Mora Prueba",
            horaAtencionInicio = t0 + 1_200_000, horaLlegada = t0 + 2_400_000, restablecidoMillis = t0 + 6_000_000, horaAtencionFinal = t0 + 7_200_000
        ).let { com.Arasoftsolutions.tecniapp_ice.ui.averias.HojaDeAveria.armar(it, com.Arasoftsolutions.tecniapp_ice.ui.averias.CatalogoTrabajo.de(app), emptyMap(), "Sin hora") }
        val horas = com.Arasoftsolutions.tecniapp_ice.formatos.PersonaDeHoras("Ana Mora Prueba", "101110111", "TNE1A", "1510", "Guácimo", null)
        val formatos = com.Arasoftsolutions.tecniapp_ice.formatos.Formatos.deGuardia("Guápiles", dia, dia.plusDays(6), listOf(com.Arasoftsolutions.tecniapp_ice.formatos.FilaGuardia(horas, true, base)), p, dia)
        val averia = File(carpeta, "averia.pdf").also { f -> f.outputStream().use { com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaPdf(app, hoja, listOf("content://otra" to null)).escribir(it) } }
        val oficial = File(carpeta, "formatos.pdf").also { f -> f.outputStream().use { com.Arasoftsolutions.tecniapp_ice.formatos.FormatoPdf(app).escribir(formatos, it) } }
        val deFormatos = com.Arasoftsolutions.tecniapp_ice.formatos.Oficiales
        val gasto = com.Arasoftsolutions.tecniapp_ice.ui.inventario.GastoDeTrabajo("a", com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo.AVERIA, "453822-03", "", t0, List(5) { com.Arasoftsolutions.tecniapp_ice.ui.inventario.MaterialEntrega("40$it", "CONECTOR DE PRUEBA $it", 2.0) }, "10100447634")
        val hojas = deFormatos.deGuardia("Guápiles", dia, dia.plusDays(6), listOf(com.Arasoftsolutions.tecniapp_ice.formatos.FilaGuardia(horas, true, base)), p, dia) +
            deFormatos.boleta(com.Arasoftsolutions.tecniapp_ice.ui.inventario.DatosBoleta("103-9559", "S.GUAPILES", "Ana Mora Prueba", listOf("Ana Mora Prueba"), "12", "34", null, dia), listOf(gasto))
        val ice = File(carpeta, "ice.pdf").also { f -> f.outputStream().use { com.Arasoftsolutions.tecniapp_ice.formatos.OficialPdf(app).escribir(hojas, it) } }
        for (f in listOf(averia, oficial, ice)) PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            for (n in 0 until r.pageCount) r.openPage(n).use { h ->
                val imagen = Bitmap.createBitmap(h.width * 2, h.height * 2, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
                h.render(imagen, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                guardar("pdf_${f.nameWithoutExtension}_$n", imagen)
            }
        }
        val excel = File(carpeta, "planilla.xlsx")
        excel.outputStream().use { PlanillaExcel.escribir(listOf(d), it) }
        WorkbookFactory.create(excel).use { libro ->
            assertEquals(d.filas.size, libro.getSheet("Detalle").lastRowNum)
            assertEquals(d.total.total / 60.0, libro.getSheet("Resumen").getRow(1).getCell(10).numericCellValue, 0.001)
        }
    }

    @Test
    fun pantallasConDatos() {
        runBlocking {
            llenar()
            repo.guardarGuardia("100200", Guardia(dia.minusDays(2)))
        }
        listOf(false, true).forEach { noche ->
            val sufijo = if (noche) "_noche" else ""
            enPantalla(noche, "p_dia$sufijo") { it.irAHoja(R.id.btnAnteriorDia) }
            enPantalla(noche, "p_guardia$sufijo") { it.irAHoja(R.id.btnGuardia) }
            enPantalla(noche, "p_equipo$sufijo") { it.irAHoja(R.id.btnEquipo) }
            val labor = runBlocking { repo.tramos(UID, dia, dia).first().id }
            hoja(noche, "h_tramo$sufijo") { TramoSheet.editar(dia, labor) }
            hoja(noche, "h_nueva$sufijo") { TramoSheet.nueva(dia, null, null) }
            hoja(noche, "h_colaboracion$sufijo") { ColaboracionSheet.nueva("C1") }
            hoja(noche, "h_firma$sufijo") { FirmaSheet.nueva(dia) }
            hoja(noche, "h_guardia$sufijo") { GuardiaSheet() }
            hoja(noche, "h_parametros$sufijo") { ParametrosSheet() }
            hoja(noche, "h_revision$sufijo") {
                RevisionSheet.nueva(
                    PlanillaEquipo(UID, dia, "Persona De Prueba", CEDULA, "100200", "Guácimo", EstadoPlanilla.ENVIADA, FIRMA, null, null, 1,
                        runBlocking { repo.tramos(UID, dia, dia) })
                )
            }
        }
    }

    /** El reporte sale de los mismos tramos que la planilla: las horas tienen que coincidir. */
    @Test
    fun elReporteCoincideConLaPlanillaYSeExporta() {
        runBlocking {
            llenar()
            db.averiaDao().upsertAll(listOf(averia("1", 9 * 60, 10 * 60 + 30).copy(materialesDetalleJson = """[{"codigo":"2001","descripcion":"Fusible 15 A","cantidad":2}]""")))
            repo.armarDia(dia)
        }
        val r = runBlocking { ReportesRepository(app).cargar(dia, dia)!! }
        val tramos = runBlocking { repo.tramos(UID, dia, dia) }
        assertEquals(tramos.map { it.id }.toSet(), r.trabajos.map { it.id }.toSet())
        val planilla = DocumentoPlanilla.de(r.yo, "", "", tramos, r.parametros)
        assertEquals(planilla.total, r.resumen.horas)
        assertEquals(2.0, r.materiales.single().cantidad, 0.0)
        assertTrue(r.reparos.any { "Falta la hora de llegada" in it.motivos })
        TipoInforme.values().filter { it != TipoInforme.HORAS }.forEach { tipo ->
            val informe = Informes.armar(tipo, r)
            val pdf = File(carpeta, "informe_${tipo.name}.pdf")
            pdf.outputStream().use { InformePdf(app, informe).escribir(it) }
            PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { lector ->
                lector.openPage(0).use { hoja ->
                    val imagen = Bitmap.createBitmap(hoja.width * 2, hoja.height * 2, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
                    hoja.render(imagen, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    guardar("informe_${tipo.name}", imagen)
                }
            }
            val excel = File(carpeta, "informe_${tipo.name}.xlsx")
            excel.outputStream().use { InformeExcel.escribir(informe, it, Emisor("Ana Mora", "101110111", "Huetar Caribe", "Guácimo")) }
            WorkbookFactory.create(excel).use { assertTrue(it.numberOfSheets > 0) }
        }
        listOf(false, true).forEach { noche ->
            val sufijo = if (noche) "_noche" else ""
            listOf("resumen" to R.id.btnResumen, "trabajos" to R.id.btnTrabajos, "materiales" to R.id.btnMateriales, "corregir" to R.id.btnCorregir).forEach { (nombre, boton) ->
                abrir(noche, ReportesFragment()) { escenario ->
                    escenario.onActivity { it.findViewById<View>(boton).performClick() }
                    Thread.sleep(1200)
                    escenario.onActivity { a ->
                        assertTrue("$nombre vacío", a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.lista).adapter!!.itemCount > 0)
                    }
                    capturar("r_$nombre$sufijo")
                    if (nombre == "corregir") {
                        escenario.onActivity { it.findViewById<View>(R.id.btnInforme).performClick() }
                        Thread.sleep(1200)
                        capturar("r_informe$sufijo")
                        escenario.recreate()
                        Thread.sleep(500)
                    }
                }
            }
        }
        abrir(false, com.Arasoftsolutions.tecniapp_ice.ui.medidor.MedidorFragment()) { escenario ->
            escenario.onActivity { it.findViewById<View>(R.id.cardResultado).visibility = View.VISIBLE }
            Thread.sleep(500)
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe 500 1800 500 400 300").close()
            Thread.sleep(1000)
            capturar("f_medidor")
        }
    }

    /** Arrastrar mueve la foto sin cerrar la hoja, y lo guardado es lo que se ve en el círculo. */
    @Test
    fun laFotoDePerfilSeEncuadra() {
        val archivo = File(app.cacheDir, "foto_prueba.png")
        Bitmap.createBitmap(1200, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.RED)
            android.graphics.Canvas(this).drawRect(600f, 0f, 1200f, 600f, android.graphics.Paint().apply { color = android.graphics.Color.BLUE })
        }.let { imagen -> archivo.outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        abrir(false, com.Arasoftsolutions.tecniapp_ice.User.UserFragment()) { escenario ->
            fun hoja(a: RegistroActivity) = a.supportFragmentManager.fragments.first { it is com.Arasoftsolutions.tecniapp_ice.User.UserFragment }
                .childFragmentManager.findFragmentByTag("foto") as DialogFragment?
            escenario.onActivity { a ->
                com.Arasoftsolutions.tecniapp_ice.User.FotoSheet.nueva(android.net.Uri.fromFile(archivo))
                    .show(a.supportFragmentManager.fragments.first { it is com.Arasoftsolutions.tecniapp_ice.User.UserFragment }.childFragmentManager, "foto")
            }
            Thread.sleep(2500)
            capturar("f_foto")
            var x = 0; var y = 0
            escenario.onActivity { a ->
                val v = hoja(a)!!.requireView().findViewById<com.Arasoftsolutions.tecniapp_ice.User.EncuadreView>(R.id.encuadre)
                val lugar = IntArray(2).also(v::getLocationOnScreen)
                x = lugar[0] + v.width / 2; y = lugar[1] + v.height / 2
                v.recortar(100).let { assertEquals(android.graphics.Color.RED, it.getPixel(5, 50)); assertEquals(android.graphics.Color.BLUE, it.getPixel(95, 50)) }
            }
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe $x ${y - 100} ${x + 600} ${y + 700} 500").close()
            Thread.sleep(1500)
            escenario.onActivity { a ->
                val v = hoja(a)!!.requireView()
                val vista = v.findViewById<com.Arasoftsolutions.tecniapp_ice.User.EncuadreView>(R.id.encuadre)
                vista.recortar(100).let { assertEquals(android.graphics.Color.RED, it.getPixel(5, 50)); assertEquals(android.graphics.Color.RED, it.getPixel(95, 50)) }
                v.findViewById<View>(R.id.btnGirar).performClick()
                assertEquals(1, vista.encuadre!!.giro)
                v.findViewById<View>(R.id.btnGuardar).performClick()
            }
            Thread.sleep(800)
            escenario.onActivity { assertEquals(null, hoja(it)) }
            capturar("f_perfil")
        }
    }

    /** Sin sesión el formulario de avería oculta la edición, así que se muestran sus bloques a mano. */
    @Test
    fun formulariosDeAveriaYLuminaria() {
        val luz = LuminariaReparacionEntity(id = -2, vehiculoId = 1, localizacion = "202030301515", estado = "PENDIENTE", ejecutorNombre = "")
        abrir(false, com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariasFragment()) { escenario ->
            escenario.onActivity { a ->
                val pantalla = a.supportFragmentManager.fragments.first { it is com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariasFragment }
                (pantalla as com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariasFragment)
                    .mostrar(luz, com.Arasoftsolutions.tecniapp_ice.ui.luminarias.AccionLuminaria.ATENDER)
            }
            Thread.sleep(1500)
            capturar("f_luminaria")
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe 700 2500 700 900 400").close()
            Thread.sleep(1500)
            capturar("f_luminaria_2")
        }
        val caso = casoEnAtencion()
        abrir(false, AveriasFragment()) { escenario ->
            escenario.onActivity { a ->
                val pantalla = a.supportFragmentManager.fragments.first { it is AveriasFragment }
                AveriaDetalleBottomSheet.newInstance(caso).show(pantalla.childFragmentManager, "caso")
            }
            Thread.sleep(2000)
            escenario.onActivity { a ->
                val hoja = a.supportFragmentManager.fragments.first { it is AveriasFragment }.childFragmentManager
                    .findFragmentByTag("caso")!!.requireView()
                hoja.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(R.id.grupoPartes).check(R.id.btnParteCuadrilla)
                listOf(R.id.cardTecnicos, R.id.tilTecnicoBuscar, R.id.btnInvitarCuadrilla,
                    R.id.tvSeccionHorarios, R.id.cardHorarios).forEach { hoja.findViewById<View>(it).visibility = View.VISIBLE }
                hoja.findViewById<View>(R.id.cardTecnicos).let { it.post { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height + 900), true) } }
            }
            Thread.sleep(1500)
            capturar("f_averia")
        }
    }

    private fun casoEnAtencion() = AveriaUI(
        "PRUEBA1", "Sin servicio", dia.aMillis(500), "Fusible", "En atención", "Persona De Prueba", UID, "Persona De Prueba", UID, "", "",
        "Guácimo", "Huetar", null, 0.0, 0.0, "100-200", "", emptyList(), dia.aMillis(540), null, null, 1000.0, null, null, null, null,
        "Cliente", "Calle 3", "Guácimo centro", listOf(TecnicoAtencion(cedula = CEDULA, nombre = "Persona De Prueba")),
        TipoAfectacion.SECTOR, null, null, null, null, null, null, null, null, emptyList()
    )

    /** Con el vehículo de la persona ya elegido, iniciar no puede pedir nada escondido. */
    @Test
    fun iniciarUnaPendienteSinTocarNada() = conCaso(
        casoEnAtencion().copy(estado = "Pendiente", tecnicoUid = null, atendidoPorUid = null, vehiculo = null, horaAtencionInicio = null, kilometrajeInicio = null)
    ) { hoja ->
        assertEquals(View.VISIBLE, hoja.requireView().findViewById<View>(R.id.cardHorarios).visibility)
        assertTrue("Falta la hora", hoja.requireView().findViewById<android.widget.TextView>(R.id.etHoraInicio).text.isNotBlank())
        assertEquals("1500", hoja.requireView().findViewById<android.widget.TextView>(R.id.etKmInicio).text.toString())
        assertTrue("No deja iniciar", datosParaIniciar(hoja) != null)
    }

    /** El vehículo ya rodó más que en el caso: eso no puede impedir corregirlo. */
    @Test
    fun corregirUnaResuelta() = conCaso(
        casoEnAtencion().copy(estado = "Resuelta", vehiculo = "ICE 100200", horaAtencionFinal = dia.aMillis(600), kilometrajeFinal = 1024.0)
    ) { hoja ->
        val v = hoja.requireView()
        v.findViewById<View>(R.id.btnEditar).performClick()
        v.findViewById<android.widget.TextView>(R.id.etCausa).text = "Otra causa"
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.cardHorarios).visibility)
        assertTrue("Guardar sigue apagado", v.findViewById<View>(R.id.btnResolver).isEnabled)
    }

    private fun datosParaIniciar(hoja: AveriaDetalleBottomSheet): Any? {
        val m = hoja.javaClass.declaredMethods.first { it.name == "collectFormData" && it.parameterTypes.size == 1 }.apply { isAccessible = true }
        return m.invoke(hoja, m.parameterTypes[0].enumConstants!!.first { it.toString() == "INICIAR" })
    }

    private fun conCaso(caso: AveriaUI, comprobar: (AveriaDetalleBottomSheet) -> Unit) {
        runBlocking { db.vehiculoDao().insertAll(listOf(vehiculo("P1", 100200, 1).copy(kmActual = 1500.0))) }
        val persona = runBlocking { db.usuarioDao().getByUid(UID) }
        abrir(false, AveriasFragment()) { escenario ->
            escenario.onActivity { a ->
                val pantalla = a.supportFragmentManager.fragments.first { it is AveriasFragment }
                val vm = androidx.lifecycle.ViewModelProvider(pantalla)[AveriasViewModel::class.java]
                @Suppress("UNCHECKED_CAST")
                (vm.javaClass.getDeclaredField("_usuario").apply { isAccessible = true }.get(vm)
                    as kotlinx.coroutines.flow.MutableStateFlow<UserEntity?>).value = persona
                AveriaDetalleBottomSheet.newInstance(caso).show(pantalla.childFragmentManager, "caso")
            }
            Thread.sleep(2000)
            escenario.onActivity { a ->
                comprobar(a.supportFragmentManager.fragments.first { it is AveriasFragment }.childFragmentManager
                    .findFragmentByTag("caso") as AveriaDetalleBottomSheet)
            }
            capturar("f_" + caso.estado.lowercase())
        }
    }

    private fun View.irAHoja(id: Int) = findViewById<View>(id).performClick()

    private fun enPantalla(noche: Boolean, nombre: String, accion: (View) -> Unit) = abrir(noche) { escenario ->
        escenario.onActivity { accion(it.findViewById(android.R.id.content)) }
        Thread.sleep(1500)
        capturar(nombre)
        escenario.recreate()
        Thread.sleep(400)
    }

    private fun hoja(noche: Boolean, nombre: String, crear: () -> DialogFragment) = abrir(noche) { escenario ->
        escenario.onActivity { crear().show(it.supportFragmentManager, "hoja") }
        Thread.sleep(1500)
        escenario.onActivity { assertTrue("$nombre no se mostró", it.supportFragmentManager.findFragmentByTag("hoja") != null) }
        capturar(nombre)
        escenario.onActivity { a ->
            // Segunda parte de los formularios largos.
            val raiz = (a.supportFragmentManager.findFragmentByTag("hoja") as DialogFragment).view
            (raiz as? androidx.core.widget.NestedScrollView)?.fullScroll(View.FOCUS_DOWN)
        }
        Thread.sleep(600)
        capturar(nombre + "_2")
        escenario.recreate()
        Thread.sleep(500)
    }

    private fun abrir(noche: Boolean, pantalla: Fragment = PlanillasHomeFragment(), uso: (ActivityScenario<RegistroActivity>) -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setDefaultNightMode(if (noche) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)
        }
        ActivityScenario.launch(RegistroActivity::class.java).use { escenario ->
            escenario.onActivity { a ->
                (a.findViewById<View>(android.R.id.content) as ViewGroup).removeAllViews()
                a.supportFragmentManager.beginTransaction()
                    .replace(android.R.id.content, pantalla).commitNow()
            }
            Thread.sleep(700)
            uso(escenario)
        }
    }

    private fun capturar(nombre: String) {
        guardar(nombre, InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return)
    }

    private fun guardar(nombre: String, imagen: Bitmap) =
        File(carpeta, "$nombre.png").outputStream().use { imagen.compress(Bitmap.CompressFormat.PNG, 90, it) }

    private companion object {
        const val UID = "prueba-planillas"
        const val CEDULA = "701110111"
        val FIRMA = Firma.aTexto(listOf((0..60).map { 100 + it * 10 to 120 + (60 * kotlin.math.sin(it / 4.0)).toInt() }))
    }
}
