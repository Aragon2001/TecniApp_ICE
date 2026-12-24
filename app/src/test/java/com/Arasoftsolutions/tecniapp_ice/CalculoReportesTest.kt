package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.reportes.CalculoReportes
import com.Arasoftsolutions.tecniapp_ice.reportes.Caso
import com.Arasoftsolutions.tecniapp_ice.reportes.Conteo
import com.Arasoftsolutions.tecniapp_ice.reportes.Gasto
import com.Arasoftsolutions.tecniapp_ice.reportes.Material
import com.Arasoftsolutions.tecniapp_ice.reportes.MaterialTotal
import com.Arasoftsolutions.tecniapp_ice.reportes.Periodo
import com.Arasoftsolutions.tecniapp_ice.reportes.Revision
import com.Arasoftsolutions.tecniapp_ice.reportes.TipoPeriodo
import com.Arasoftsolutions.tecniapp_ice.reportes.Trabajo
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los mismos casos que `reportes.test.ts` en la web: las dos deben dar lo mismo. */
class CalculoReportesTest {

    private val lunes = LocalDate.of(2026, 1, 5)
    private val ahora = LocalDate.of(2026, 1, 20).aMillis()
    private val p = ParametrosJornada()

    private val base = Caso(
        reportada = lunes.aMillis(450), salida = null, llegada = null, final = null, estado = "Resuelta", causa = "Rama en la línea", agencia = "",
        localizacion = "010203000100", direccion = "", cliente = "", nise = "", medidor = "", clientes = 12, observaciones = "", conTecnicos = true
    )

    private fun averia(id: String, desde: Int, hasta: Int?, km: Pair<Double?, Double?> = 100.0 to 110.0, caso: Caso.() -> Caso = { this }): Trabajo {
        val inicio = lunes.aMillis(desde)
        val fin = hasta?.let { lunes.aMillis(it) }
        return Trabajo(
            id = id, tipo = TipoTramo.AVERIA, titulo = "Avería $id", inicio = inicio, fin = fin, referencia = id, placa = "103001", tecnicos = "Ana",
            kmInicio = km.first, kmFin = km.second, caso = base.copy(salida = inicio, llegada = inicio + 20 * 60_000, final = fin).caso()
        )
    }

    private fun motivos(t: Trabajo) = Revision.revisar(listOf(t), ahora).firstOrNull()?.motivos

    @Test fun `suma horas una vez y promedia lo que tiene datos`() {
        val r = CalculoReportes.resumen(
            listOf(averia("1", 480, 540), averia("2", 600, 720, 110.0 to 130.0), averia("3", 700, null)), p, lunes, lunes.plusDays(6), ahora
        )
        assertEquals(Horas(ordinarias = 180), r.horas)
        assertEquals(listOf(2, 1, 20, 90, 24), listOf(r.terminados[TipoTramo.AVERIA], r.enCurso, r.minutosEnLlegar, r.minutosPorAveria, r.clientes))
        assertEquals(30.0, r.kilometros, 0.0)
        assertEquals(listOf(Conteo("010203000100", 2)), r.repetidos)
        assertEquals(7, r.barras.size)
    }

    @Test fun `agrupa las barras por semana y por mes`() {
        val t = listOf(averia("1", 480, 540))
        val enero = LocalDate.of(2026, 1, 1)
        assertEquals(
            listOf(1, 5, 12, 19, 26),
            CalculoReportes.resumen(t, p, enero, LocalDate.of(2026, 1, 31), ahora).barras.map { it.desde.dayOfMonth }
        )
        assertEquals(12, CalculoReportes.resumen(t, p, enero, LocalDate.of(2026, 12, 31), ahora).barras.size)
    }

    @Test fun `no pide nada si todo cuadra`() =
        assertTrue(Revision.revisar(listOf(averia("1", 480, 540), averia("2", 600, 660, 110.0 to 111.0)), ahora).isEmpty())

    @Test fun `senala lo que falta o no cuadra`() {
        assertEquals(listOf("Falta la hora final"), motivos(averia("1", 480, null)))
        assertTrue(Revision.revisar(listOf(averia("1", 480, null)), lunes.aMillis(500)).isEmpty())
        assertEquals(listOf("Falta el kilometraje"), motivos(averia("1", 480, 540, 100.0 to null)))
        assertEquals(listOf("El kilometraje final es menor que el inicial"), motivos(averia("1", 480, 540, 100.0 to 90.0)))
        assertEquals(
            listOf("Falta la hora de llegada", "La causa «Tg» no dice qué pasó"),
            motivos(averia("1", 480, 540) { copy(causa = "Tg", llegada = null) })
        )
        assertEquals(
            listOf("Falta la causa", "Falta la localización", "Falta indicar quiénes atendieron"),
            motivos(averia("1", 480, 540) { copy(causa = "Pendiente de verificar", localizacion = "", conTecnicos = false) })
        )
        assertTrue("Termina antes de empezar" in motivos(averia("1", 540, 480) { copy(llegada = lunes.aMillis(540)) }).orEmpty())
    }

    @Test fun `senala los cruces y las lecturas que retroceden`() {
        val r = Revision.revisar(listOf(averia("1", 480, 600), averia("2", 540, 660, 105.0 to 120.0)), ahora)
        assertEquals(listOf("Empieza con 5 km menos que el trabajo anterior", "Se cruza con avería 1"), r.single().motivos)
    }

    @Test fun `suma cada material por su codigo`() {
        fun g(codigo: String, n: Double, trabajo: String) = Gasto(Material(codigo, "M$codigo", n), TipoTramo.AVERIA, trabajo, "", "", 0)
        assertEquals(
            listOf(MaterialTotal("1", "M1", 3.0, 2, 8.0), MaterialTotal("2", "M2", 1.5, 1, null)),
            CalculoReportes.materiales(listOf(g("1", 2.0, "a"), g("2", 1.5, "a"), g("1", 1.0, "b")), mapOf("1" to 8.0))
        )
    }

    @Test fun `el periodo nunca pasa de hoy y se mueve completo`() {
        val hoy = LocalDate.of(2026, 3, 18)
        val mes = Periodo.de(TipoPeriodo.MES, hoy, hoy)
        assertEquals(LocalDate.of(2026, 3, 1) to hoy, mes.desde to mes.hasta)
        assertFalse(mes.hayPosterior)
        val febrero = mes.mover(-1)
        assertEquals(LocalDate.of(2026, 2, 1) to LocalDate.of(2026, 2, 28), febrero.desde to febrero.hasta)
        assertTrue(febrero.hayPosterior)
        val fechas = Periodo.entre(LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 1), hoy).mover(-1)
        assertEquals(LocalDate.of(2026, 2, 19) to LocalDate.of(2026, 2, 28), fechas.desde to fechas.hasta)
    }
}
