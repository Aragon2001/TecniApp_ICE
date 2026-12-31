package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.FichaServicio
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Red
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.ArchivosLuminarias
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.CampoLuminaria
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.DatosLuminaria
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.FilaMachote
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.Luminaria
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.QuienLuminaria
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.ReglasLuminaria
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.instalada
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.Resultado
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.Abonados
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.CalculoTablero
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.Grupo
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.Indice
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.ResumenDia
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.Tiempo
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los mismos casos de `luminarias.test.ts`, `postes`, `ficha.test.ts` y `tablero.test.ts` en la web. */
class LuminariasTest {
    private val zona = ZoneId.of("America/Costa_Rica")
    private fun aMs(minuto: Int) = ZonedDateTime.of(2026, 12, 24, minuto / 60, minuto % 60, 0, 0, zona).toInstant().toEpochMilli()
    private val ahora = aMs(15 * 60)
    private val dia = 86_400_000L
    private val hoy = LocalDate.of(2026, 12, 24)
    private val base = Luminaria(id = 1, vehiculoId = 1, localizacion = "0102030044", estado = "PENDIENTE", fechaRegistro = ahora, cantidad = 1)
    private val tecnico = QuienLuminaria("Luis", "1", false, 1)
    private val jefe = QuienLuminaria("Ana", "2", true, null)

    @Test fun laJefaturaLlevaElReporteYElTecnicoLaReparacion() {
        ReglasLuminaria.permisos(base, tecnico).let { assertTrue(it.atiende); assertFalse(it.editaReporte || it.corrige || it.elimina) }
        ReglasLuminaria.permisos(base, jefe).let { assertTrue(it.editaReporte && it.elimina); assertFalse(it.atiende || it.corrige) }
        val ajena = base.copy(estado = "REPARADA", vehiculoId = 9)
        assertFalse(ReglasLuminaria.permisos(ajena, tecnico).corrige)
        assertTrue(ReglasLuminaria.permisos(ajena.copy(ejecutorNombre = "LUIS"), tecnico).corrige)
        assertTrue(ReglasLuminaria.permisos(ajena, jefe).corrige)
    }

    @Test fun pideLoQueFaltaSegunElResultado() {
        val d = DatosLuminaria("0102-030-044-00", "1", "Luis", 780, 840, "", Resultado.REPARADA, hoy)
        fun errores(x: DatosLuminaria, visita: Boolean = true) = ReglasLuminaria.validar(x, visita, ahora, zona).errores.keys
        ReglasLuminaria.validar(d, true, ahora, zona).let { assertTrue(it.errores.isEmpty()); assertEquals(aMs(780), it.inicio); assertEquals(aMs(840), it.fin) }
        assertEquals(setOf(CampoLuminaria.INICIO), errores(DatosLuminaria("0102030044", "1", "Luis", null, 840, "", Resultado.REPARADA, hoy)))
        assertEquals(setOf(CampoLuminaria.FIN), errores(DatosLuminaria("0102030044", "1", "Luis", 780, 780, "", Resultado.REPARADA, hoy)))
        assertEquals(setOf(CampoLuminaria.LOCALIZACION, CampoLuminaria.CANTIDAD), errores(DatosLuminaria("123", "0", "", null, null, "", Resultado.REPARADA, hoy), false))
        assertEquals(setOf(CampoLuminaria.MOTIVO), errores(DatosLuminaria("0102030044", "1", "Luis", null, 840, "", Resultado.PENDIENTE, hoy)))
    }

    /** Una hora que aún no llega no se pasa sola al día anterior: se dice, y se elige el día. */
    @Test fun laReparacionQuedaEnElDiaQueSeIndica() {
        fun de(inicio: Int, fin: Int, d: LocalDate) = ReglasLuminaria.validar(DatosLuminaria("0102030044", "1", "Luis", inicio, fin, "", Resultado.REPARADA, d), true, ahora, zona)
        de(960, 1020, hoy).let { assertEquals(mapOf(CampoLuminaria.INICIO to "Esa hora aún no ha llegado. Revisa el día."), it.errores); assertNull(it.inicio) }
        de(960, 1020, hoy.minusDays(2)).let { assertTrue(it.errores.isEmpty()); assertEquals(aMs(960) - 2 * dia, it.inicio); assertEquals(aMs(1020) - 2 * dia, it.fin) }
        assertEquals(aMs(20) - dia, de(1410, 20, hoy.minusDays(2)).fin)
        assertEquals(mapOf(CampoLuminaria.DIA to "Ese día aún no ha llegado."), de(780, 840, hoy.plusDays(1)).errores)
    }

    @Test fun leeLaCantidadYLaFallaDeLoEscrito() {
        assertEquals(
            listOf(2 to "APAGADA", 1 to "INTERMITENTE", 3 to "DANADA", 1 to "DE_DIA", 1 to null),
            listOf("Dos lámparas malas", "Una lámpara intermitente", "3 luminarias quebradas", "Encendida todo el día", "Revisar").map(ReglasLuminaria::leerReporte)
        )
    }

    @Test fun filtraPorCamionYOrdena() {
        val t = listOf(base.copy(id = 1, localizacion = "0102030050", fechaRegistro = 5), base.copy(id = 2, localizacion = "102030044", fechaRegistro = 9), base.copy(id = 3, vehiculoId = 0, localizacion = "0102030060", fechaRegistro = 1), base.copy(id = 4, vehiculoId = 2))
        assertEquals(listOf(2L, 1L, 3L), ReglasLuminaria.filtrar(t, "", 1, false).first.map { it.id })
        assertEquals(listOf(3L, 1L, 2L), ReglasLuminaria.filtrar(t, "", 1, true).first.map { it.id })
        assertEquals(4, ReglasLuminaria.filtrar(t, "", null, false).first.size)
        assertEquals(listOf("88881111", "22223333"), ReglasLuminaria.contactos("8888 1111, 2222-3333/8888 1111"))
    }

    @Test fun avisaSiYaSeHabiaReparadoOHayVariasEnLaCalle() {
        val antes = base.copy(id = 7, estado = "REPARADA", fechaReparacion = ahora - 20 * dia)
        assertEquals(7L, ReglasLuminaria.reparadaAntes(base, listOf(antes))?.id)
        assertNull(ReglasLuminaria.reparadaAntes(base, listOf(antes.copy(fechaReparacion = ahora - 120 * dia))))
        assertEquals(3, ReglasLuminaria.mismaCalle(base, listOf(base, base.copy(id = 2, localizacion = "0102030051", cantidad = 2))))
        assertEquals(0, ReglasLuminaria.mismaCalle(base, listOf(base)))
    }

    @Test fun revisaElMachoteNuevoYElAnterior() {
        fun f(hoja: String, n: Int, vararg p: Pair<String, String>) = FilaMachote(hoja, n, p.toMap())
        val r = ReglasLuminaria.revisarMachote(
            listOf(
                f("Luminarias", 2, "Localización" to "483001002", "Cantidad" to "2", "Falla" to "apagada", "Camión" to "9559"),
                f("9559", 2, "Localización" to "4830-001-003", "Observaciones" to "Tres lámparas quemadas"), f("Luminarias", 3, "Localización" to "12"),
                f("Luminarias", 4, "Localización" to "4830001009", "Camión" to "1111"), f("Luminarias", 5, "Localización" to "0483001002", "Cliente" to "Ana"),
                f("Luminarias", 6, "Localización" to "0102030044", "Contacto" to "8888"), f("Luminarias", 7, "Localización" to "")
            ), listOf(base)
        ) { if (it == "9559") 5 else null }
        assertEquals(listOf("0483001002", "4830001003"), r.nuevas.map { it.localizacion })
        assertEquals(listOf(2, 3), r.nuevas.map { it.cantidad })
        assertEquals(listOf("APAGADA", "APAGADA"), r.nuevas.map { it.falla })
        assertEquals("Ana", r.nuevas[0].cliente)
        assertTrue(r.nuevas.all { it.vehiculo == 5 })
        assertEquals("8888", r.completadas.single().contacto)
        assertEquals(2 to 1, r.errores.size to r.repetidas)
        assertEquals("031000120250", ReglasLuminaria.localizacion("31000120250"))
        val filas = ArchivosLuminarias.filas("Luminarias", listOf(1 to listOf("Agencia Guácimo"), 3 to listOf("Localización", "Cantidad"), 4 to listOf("0483001002", "2")))
        assertEquals(mapOf("Localización" to "0483001002", "Cantidad" to "2"), filas.single().fila)
    }

    @Test fun ubicaElPosteYDiceQueLamparasTiene() {
        val p = PostesRed.leer("030044,1030012,-8390012,L3090+L3090+T25|03004420,1030020,-8390020|030060,1030100,-8390100,A100")
        PostesRed.posteDe(p, "0102030044")!!.let { assertTrue(it.exacto); assertEquals(10.30012, it.poste.lat, 1e-9); assertEquals(listOf("T25"), it.poste.equipos) }
        assertEquals("03004420", PostesRed.posteDe(p, "010203004420")?.poste?.codigo)
        PostesRed.posteDe(p, "0102030055")!!.let { assertFalse(it.exacto); assertEquals("030060", it.poste.codigo) }
        assertNull(PostesRed.posteDe(p, "0102030099"))
        assertEquals("2 LED de 30 a 90 W", PostesRed.verLamparas(p[0].lamparas))
    }

    @Test fun losReportesDeLaMismaCalleVanPorPoste() {
        val otras = listOf(base, base.copy(id = 2, localizacion = "0102030051"), base.copy(id = 3, localizacion = "0102030009"), base.copy(id = 4, localizacion = "0102031009"), base.copy(id = 5, localizacion = "0102030010", estado = "REPARADA"))
        assertEquals(listOf(3L, 2L), ReglasLuminaria.deLaCalle(base, otras).map { it.id })
    }

    @Test fun laLamparaNuevaReemplazaALaQueSeQuito() {
        assertEquals(listOf("L91120", "A100", "C150"), ReglasLuminaria.trasElCambio(listOf("A100", "C150", "C150"), "C150", "L91120", 1))
        assertEquals(listOf("L3090", "L3090"), ReglasLuminaria.trasElCambio(listOf("A100", "A100"), "A100", "L3090", 2))
        assertEquals(listOf("L3090"), ReglasLuminaria.trasElCambio(emptyList(), "", "L3090", 1))
        assertEquals("LED de 91 a 120 W, n.° 123", ReglasLuminaria.verInstalada(base.copy(instaladaJson = """{"codigo":"L91120","numero":"123"}""").instalada!!))
        assertEquals(listOf(null, null, null), listOf("", "{}", null).map { base.copy(instaladaJson = it).instalada })
    }

    @Test fun laRutaRecorreMenosCamino() {
        fun p(id: Int, lat: Double) = id to Coordenada(lat, -83.0)
        val desde = Coordenada(10.0, -83.0)
        assertEquals(listOf(1, 2, 3), ReglasLuminaria.ordenarRuta(desde, listOf(p(3, 10.03), p(1, 10.01), p(2, 10.02))).map { it.first })
        // El más cercano cada vez iría 1, 2, 3 y volvería hasta el 4: conviene empezar por el 4.
        assertEquals(listOf(4, 1, 2, 3), ReglasLuminaria.ordenarRuta(desde, listOf(p(1, 10.01), p(2, 10.03), p(3, 10.07), p(4, 9.985))).map { it.first })
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=10.020000,-83.000000&waypoints=10.010000,-83.000000&travelmode=driving", ReglasLuminaria.enlaceDeRuta(listOf(Coordenada(10.01, -83.0), Coordenada(10.02, -83.0))))
    }

    @Test fun laFichaDiceQueHayEnElPosteYDondeEstaElTransformador() {
        val postes = PostesRed.leer("031000,1021000,-8379500,F|031001,1021000,-8379400,T25+L3090|031050,1023000,-8379500")
        assertEquals(listOf("Circuito" to "707 - 2", "Fase" to "R", "Voltaje" to "120-240 V", "Medidor" to "1"), FichaServicio.datosDeRed(Red(c = "707 - 2", f = "A", v = "120-240", m = "1")))
        assertEquals(listOf("Poste" to "031-000", "En el poste" to "Fusible", "Transformador más cercano" to "25 kVA, poste 031-001 a 109 m"), FichaServicio.datosDelPoste(postes, "010203100000")?.filas)
        assertEquals(listOf("Poste" to "031-001", "En el poste" to "Transformador de 25 kVA", "Alumbrado" to "1 LED de 30 a 90 W"), FichaServicio.datosDelPoste(postes, "0102031001")?.filas)
        assertNull(FichaServicio.datosDelPoste(postes, "0102031050")?.transformador)
        assertNull(FichaServicio.datosDelPoste(postes, ""))
    }

    @Test fun calculaElDpirYElFpiComoLaNorma() {
        fun dia(n: Int, min: Int) = ResumenDia(Grupo("Región", n, n - 1), agencias = mapOf("LIMON" to Grupo("Limón", n, n - 1)), causas = mapOf("VIENTO" to Grupo("Viento", 1)), salida = Tiempo(n, (n * min).toDouble()))
        val x = ResumenDia(Grupo("Región", 2, 1, 100.0, 12000.0), 1, mapOf("LIMON" to Grupo("Limón", 2, 1, 100.0, 12000.0)), mapOf("707_2" to Grupo("707 - 2", ab = 50.0, am = 6000.0)), plazos = mapOf("h1" to 1, "h4" to 3))
        val t = CalculoTablero.sumar(listOf("20261223" to x, "20261224" to x), "20261201", "20261231", Abonados(200, mapOf("LIMON" to 100), mapOf("707_2" to 400)))
        assertEquals(Indice("Región", 2.0, 1.0), t.total)
        assertEquals(4.0, t.porAgencia[0].dpir, 1e-9)
        assertEquals(0.5, t.porCircuito[0].dpir, 1e-9)
        assertEquals(listOf("202612" to 2.0), t.meses)
        assertEquals(2, t.sinDato)
        assertEquals(listOf(25.0, 0.0, 75.0, 0.0, 0.0), t.plazos.map { it.pct })
        assertNull(CalculoTablero.sumar(listOf("20261223" to x), "20261201", "20261231").total)
        val s = CalculoTablero.sumar(listOf("20261223" to dia(1, 100), "20261224" to dia(3, 20), "20261201" to dia(9, 9)), "20261220", "20261224")
        assertEquals(listOf<Any?>(4, 2, 40, null, 4, 2), listOf<Any?>(s.n, s.resueltas, s.salida, s.servicio, s.agencias[0].n, s.causas[0].n))
        assertEquals(listOf("—", "40 min", "2 h 5 min"), listOf(null, 40, 125).map(CalculoTablero::duracion))
        assertEquals(12000.0, CalculoTablero.leerDia(mapOf("n" to 2L, "am" to 12000L, "salida" to mapOf("n" to 1L, "min" to 9L)))!!.total.am, 0.0)
    }
}
