package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Los mismos casos de `danos`, `fallas`, `filtros`, `atencion` y `zonas` en la web. */
class TrabajoAveriaTest {
    private val c = CatalogoTrabajo(File("src/main/res/raw/trabajo.json").readText())
    private fun ms(d: String, minuto: Int) = LocalDate.parse(d).atStartOfDay(ZONA_CR).toInstant().toEpochMilli() + minuto * 60_000L

    @Test fun elPosteNuevoSoloSePideSiSeInstalo() {
        assertEquals(listOf("accion", "falla"), c.camposDe(Dano("POSTE", mapOf("accion" to "Reparación"))).map { it.id })
        assertEquals("material", c.faltaEn(Dano("POSTE", mapOf("accion" to "Reemplazo")))?.id)
        val d = Dano("POSTE", mapOf("accion" to "Reemplazo", "material" to "Concreto", "altura" to "12 m", "materialAnterior" to "Madera"))
        assertNull(c.faltaEn(d))
        assertEquals("Poste: reemplazo · Concreto, 12 m", c.resumen(d))
        assertTrue(("Material del retirado" to "Madera") in c.filas(d))
        assertEquals(mapOf("accion" to "Retiro", "alturaAnterior" to "9 m"), c.limpio(Dano("POSTE", mapOf("accion" to "Retiro", "material" to "Metal", "alturaAnterior" to " 9 m "))).datos)
        assertEquals(listOf("accion", "numero", "capacidad", "tipo"), c.camposDe(Dano("TRANSFORMADOR", mapOf("accion" to "Reemplazo"))).filter { it.exige }.map { it.id })
    }

    @Test fun elFusibleInstaladoSaleDelCamionSinEscribirloDosVeces() {
        fun f(codigo: String, fase: String = "") = Dano("FUSIBLE", mapOf("codigo" to codigo, "fase" to fase, "instalado" to "15 A"))
        assertEquals(listOf("15 A tipo K", "80 A tipo T", "Dual 0.4", "Dual 1.4", "1 A tipo K"), listOf("FUSIBLE PARA A.T. TIPO K 15 A ", "FUSIBLE TIPO T 19 34.5 KV 80 AMP ", "FUSIBLE DUAL O.4 ", "FUSIBLE DUAL 1.4", "FUSIBLE 1 TIPO K").map(CatalogoTrabajo::nombreDeFusible))
        assertEquals("2001", c.limpio(f("2001").let { it.copy(datos = it.datos + ("lugar" to "De línea")) }).datos["codigo"])
        fun con(m: List<MaterialUso>, a: List<Dano>, b: List<Dano>) = CatalogoTrabajo.materialesConFusibles(m, a, b) { "Fusible" }.map { it.codigo to it.cantidad }
        val uno = listOf(MaterialUso("2001", "Fusible", 1))
        assertEquals(listOf("2001" to 3), con(emptyList(), emptyList(), listOf(f("2001"), f("2001", "R-S"))))
        assertEquals("ya estaba agregado a mano", listOf("2001" to 1), con(uno, emptyList(), listOf(f("2001"))))
        assertEquals(emptyList<Pair<String, Int>>(), con(uno, listOf(f("2001")), emptyList()))
        assertEquals(listOf("2002" to 1), con(uno, listOf(f("2001")), listOf(f("2002"))))
        assertEquals("lo usado de más se conserva", listOf("2001" to 4), con(listOf(MaterialUso("2001", "Fusible", 4)), listOf(f("2001")), listOf(f("2001", "R-S"))))
        assertEquals(emptyList<Pair<String, Int>>(), con(emptyList(), emptyList(), listOf(f(CatalogoTrabajo.AJENO))))
    }

    @Test fun leeLoGuardadoYLaCausaDeLosCasosViejos() {
        assertEquals(emptyList<Dano>(), CatalogoTrabajo.leerDanos("mal"))
        val d = listOf(Dano("FUSIBLE", mapOf("instalado" to "15 A")))
        assertEquals(d, CatalogoTrabajo.leerDanos(CatalogoTrabajo.escribirDanos(d)))
        assertEquals("FLORA", CatalogoTrabajo.causaDe("", "Rama sobre la línea", ""))
        assertEquals("VIENTO", CatalogoTrabajo.causaDe("VIENTO", "Rama", ""))
        assertEquals("PODA", c.trabajoPara("FLORA"))
        assertEquals("", c.trabajoPara("VIENTO"))
    }

    private fun caso(id: String, min: Long, l: String = "", s: String = "", ci: String = "", v: String = "", e: Estado = Estado.PENDIENTE) = CasoDeRed(id, id, e, min * 60_000L, l, s, ci, vinculadaA = v)

    @Test fun relacionaLasQuePuedenSerLaMismaFalla() {
        val a = caso("a", 100, "048308170000", "S1", "C1")
        val l = listOf(a, caso("b", 110, ci = "C1"), caso("c", 120, s = "S1"), caso("d", 90, "048308199000"), caso("e", 221, s = "S1"), caso("f", 100, s = "S1", e = Estado.ANULADA), caso("g", 100, "048308270000"))
        assertEquals(listOf("c" to Lazo.SECCION, "d" to Lazo.CALLE, "b" to Lazo.CIRCUITO), Fallas.mismaFalla(a, l).map { it.caso.caseId to it.lazo })
        assertEquals("Otras 3 averías pueden ser la misma falla", Fallas.titulo(Fallas.mismaFalla(a, l)))
        assertEquals(mapOf("a" to "b", "c" to "b"), Fallas.alVincular(a, caso("b", 50), listOf(a, caso("b", 50), caso("c", 200, v = "a"))))
        assertEquals(mapOf("b" to null, "c" to "b"), Fallas.alSoltar(a, listOf(a, caso("b", 110, v = "a"), caso("c", 120, v = "a"))))
    }

    @Test fun pideElMotivoYAnotaQuienLasUnio() {
        assertEquals(listOf("", "Mismo transformador", "Mismo sector de la red", "", "", ""), Lazo.entries.map(Fallas::motivoSeguro))
        assertEquals("Son de circuitos distintos: C1 y C2.", Fallas.duda(caso("a", 1, ci = "C1"), caso("b", 1, ci = "C2")))
        assertEquals("", Fallas.duda(caso("a", 1, ci = "C1"), caso("b", 1)))
        val u = Union("Luis Mora", "tec1", ms("2026-12-28", 620), "Lo confirmó el operador")
        assertEquals("Unida por Luis Mora el 28/12/2026 a las 10:20. Lo confirmó el operador", Union.leer(u.json())?.texto)
        assertEquals(null, Union.leer("{malo"))
    }

    private fun averia(id: String, inicio: Long, agencia: String = "Guácimo", f: (AveriaEntity) -> AveriaEntity = { it }) = f(AveriaEntity().copy(caseId = id, fechaInicioMillis = inicio, nombreAgencia = agencia, estado = "Pendiente"))

    @Test fun filtraPorFechaHoraYPueblo() {
        val l = listOf(averia("1", ms("2026-12-20", 450)), averia("2", ms("2026-12-21", 1390)) { it.copy(localizacion = "031000120250") }, averia("3", ms("2026-12-22", 720)))
        fun ve(f: Filtros) = l.filter { FiltrosAverias.pasa(it, f, "", "") }.joinToString("") { it.caseId }
        val d20 = LocalDate.of(2026, 12, 20)
        assertEquals(listOf("123", "2", "13", "2", "1", "13", "123"), listOf(Filtros(), Filtros(pueblo = "0310"), Filtros(pueblo = PueblosAverias.SIN_PUEBLO), Filtros(desde = d20.plusDays(1)), Filtros(desde = d20, hasta = d20.plusDays(1), horaFin = 1380),
            Filtros(horaInicio = 420, horaFin = 780), Filtros(horaInicio = 480)).map(::ve))
        assertEquals(listOf("20/12/2026 → 21/12/2026", "Cariari", "Huetar"), FiltrosAverias.resumen(Filtros(desde = d20, hasta = d20.plusDays(1)), "Huetar", "Guácimo", "Cariari", ""))
        assertEquals(listOf("Bella Vista"), FiltrosAverias.resumen(Filtros(pueblo = "0310"), "", "GUACIMO", "Guácimo", "Bella Vista"))
    }

    @Test fun ordenaBuscaYRespetaElTurno() {
        val l = listOf(averia("1", 1) { it.copy(clientesAfectados = "5") }, averia("2", 2) { it.copy(localizacion = "031000120250", redJson = "{\"c\":\"C1\"}", tecnicoAsignadoUid = "yo", tipoAfectacion = "CLIENTE") }, averia("3", 3, "Cariari") { it.copy(clientesAfectados = "40", direccion = "Jiménez") }, averia("4", 4) { it.copy(localizacion = "048300100100") })
        fun ids(x: List<AveriaEntity>) = x.joinToString("") { it.caseId }
        assertEquals(listOf("4321", "1234", "3142"), listOf(OrdenAverias.RECIENTES, OrdenAverias.ANTIGUAS, OrdenAverias.CLIENTES).map { ids(l.sortedWith(FiltrosAverias.orden(it))) })
        val zona = Zona("Guácimo", pueblos = mapOf("0310" to "D", "0483" to "N"))
        fun turno(t: String) = ids(l.filter { a -> FiltrosAverias.delTurno(a.puebloEfectivo(), t, zona) { a.nombreAgencia == "Guácimo" } })
        assertEquals(listOf("12", "14", "124"), listOf("D", "N", "T").map(::turno))
        assertEquals(listOf("2", "134", "2"), listOf(Filtros(quien = "mias"), Filtros(quien = "sin"), Filtros(circuito = "C1")).map { f -> ids(l.filter { FiltrosAverias.pasa(it, f, "yo", "") }) })
        assertEquals("3", ids(l.filter { FiltrosAverias.contiene(it, "jimenez", emptyMap()) }))
        assertEquals("2", ids(l.filter { FiltrosAverias.contiene(it, "bella vista", mapOf("0310" to "Bella Vista")) }))
    }

    private val dia = "2026-01-05"
    private val previo = HorasCaso(inicio = ms(dia, 480))
    private val base = FormularioCaso(inicio = "08:00", fin = "14:00", restablecido = "13:00", kmInicio = "100", kmFinal = "120", vehiculo = "103001", causa = "Rama", observaciones = "Listo", localizacion = "010203001")
    private fun mal(d: FormularioCaso, para: Guardado = Guardado.RESOLVER, ultimo: Double? = null) = (ReglasDeCaso.revisar(d, para, previo, ultimo, ms(dia, 900)) as? Revision.Mal)?.campo

    /** Una avería devuelta a pendiente se puede iniciar otra vez, y su salida es de hoy. */
    @Test fun alIniciarNoCuentaLaAtencionAnterior() {
        val viejo = HorasCaso(ms(dia, 480), ms(dia, 500), ms(dia, 510), ms(dia, 520)); val ahora = ms("2026-01-07", 900)
        val r = ReglasDeCaso.revisar(base.copy(inicio = "14:50", llegada = "08:20", fin = "08:40", restablecido = "08:30"), Guardado.INICIAR, viejo, null, ahora) as Revision.Bien
        assertEquals(HorasCaso(inicio = ms("2026-01-07", 890), kmInicio = 100.0), r.horas)
    }

    @Test fun diceQueTieneLaHora() {
        fun texto(d: FormularioCaso, ahora: Long = ms(dia, 900), p: HorasCaso = previo) = (ReglasDeCaso.revisar(d, Guardado.RESOLVER, p, null, ahora) as Revision.Mal).mensaje
        assertEquals("Es la misma hora del inicio. Debe pasar al menos un minuto.", texto(base.copy(fin = "08:00", restablecido = "08:00")))
        assertEquals("Es la misma hora del inicio. Debe pasar al menos un minuto.", texto(base.copy(fin = "08:00", restablecido = "08:00"), p = HorasCaso(ms(dia, 480) + 30_000)))
        assertEquals("Esa hora aún no ha llegado.", texto(base.copy(fin = "15:30")))
        assertEquals("Es antes del inicio (08:00).", texto(base.copy(fin = "07:00")))
        assertEquals("Serían más de 20 horas desde el inicio (08:00 del 05/01). Corrige la hora de inicio.", texto(base.copy(fin = "07:00"), ms("2026-01-06", 450)))
    }

    @Test fun ahoraMarcaLaSalidaDeHoy() {
        val hoy = ms("2026-01-07", 890) + 20_000
        val r = ReglasDeCaso.revisar(base.copy(inicio = "14:50", restablecido = "14:55", fin = "14:58", diaSalida = hoy), Guardado.RESOLVER, previo, null, ms("2026-01-07", 900)) as Revision.Bien
        assertEquals(listOf(hoy, ms("2026-01-07", 898)), listOf(r.horas.inicio, r.horas.fin))
    }

    @Test fun alResolverPideCadaDato() {
        val h = (ReglasDeCaso.revisar(base, Guardado.RESOLVER, previo, 5000.0, ms(dia, 900)) as Revision.Bien).horas
        assertEquals(listOf("08:00", "14:00"), listOf(h.inicio, h.fin).map { horaTexto(it!!.minutoDelDia()) })
        assertEquals(listOf(CampoCaso.INICIO, CampoCaso.FIN, CampoCaso.KM_INICIO, CampoCaso.KM_FINAL, CampoCaso.VEHICULO, CampoCaso.CAUSA, CampoCaso.OBSERVACIONES, CampoCaso.LOCALIZACION, CampoCaso.LOCALIZACION),
            listOf(base.copy(inicio = ""), base.copy(fin = ""), base.copy(kmInicio = ""), base.copy(kmFinal = ""), base.copy(vehiculo = ""), base.copy(causa = " "), base.copy(observaciones = ""), base.copy(localizacion = ""), base.copy(localizacion = "12345678")).map { mal(it) })
        assertEquals(listOf(CampoCaso.FIN, CampoCaso.FIN, CampoCaso.LLEGADA, CampoCaso.KM_FINAL, CampoCaso.KM_LLEGADA, CampoCaso.KM_INICIO),
            listOf(base.copy(fin = "08:00"), base.copy(fin = "15:30"), base.copy(llegada = "14:30"), base.copy(kmFinal = "99"), base.copy(kmLlegada = "99"), base.copy(kmInicio = "abc")).map { mal(it) })
        assertNull(mal(base.copy(causa = "", causaTipo = "FLORA")))
    }

    @Test fun elRestablecidoVaEntreLaLlegadaYElFin() {
        assertEquals(listOf(CampoCaso.RESTABLECIDO, CampoCaso.RESTABLECIDO, CampoCaso.RESTABLECIDO, CampoCaso.KM_RESTABLECIDO, CampoCaso.KM_RESTABLECIDO, CampoCaso.KM_RESTABLECIDO, null),
            listOf(base.copy(restablecido = ""), base.copy(restablecido = "14:30"), base.copy(llegada = "13:30"), base.copy(kmRestablecido = "99"), base.copy(kmRestablecido = "121"), base.copy(kmLlegada = "110", kmRestablecido = "105"), base.copy(kmRestablecido = "110")).map { mal(it) })
    }

    @Test fun laUltimaLecturaSoloLimitaAlIniciar() {
        assertEquals(CampoCaso.KM_INICIO, mal(base.copy(kmInicio = "90", fin = ""), Guardado.INICIAR, 100.0))
        assertNull(mal(base.copy(fin = "", kmFinal = "", causa = "", localizacion = ""), Guardado.INICIAR, 100.0))
        assertNull(mal(base, ultimo = 5000.0))
    }

    @Test fun elPermisoDeEmergenciaSumaLaAgenciaMientrasDura() {
        val hora = 3_600_000L
        val z = mapOf("GUACIMO" to Zona("Guácimo", pueblos = mapOf("0480" to "A"), emergencia = Emergencia(0, 10 * hora, "Inundación", setOf("0310"), setOf("CARIARI"))), "SIQUIRRES" to Zona("Siquirres", pueblos = mapOf("0310" to "A")))
        assertEquals(listOf("SIQUIRRES", "GUACIMO"), ReglasZona.agenciasQueAtienden("SIQUIRRES", "0310", z, hora))
        assertEquals(listOf("CARIARI", "GUACIMO"), ReglasZona.agenciasQueAtienden("CARIARI", "", z, hora))
        assertEquals(listOf("SIQUIRRES"), ReglasZona.agenciasQueAtienden("SIQUIRRES", "0310", z, 10 * hora))
        assertEquals(listOf("Inundación", "", ""), listOf(ReglasZona.motivoDeEmergencia("Guácimo", "SIQUIRRES", "0310", z, hora), ReglasZona.motivoDeEmergencia("Siquirres", "SIQUIRRES", "0310", z, hora), ReglasZona.motivoDeEmergencia("Guácimo", "GUACIMO", "0480", z, hora)))
    }
}
