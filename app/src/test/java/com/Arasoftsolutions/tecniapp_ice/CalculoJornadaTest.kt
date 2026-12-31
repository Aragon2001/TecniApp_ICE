package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaMapeo
import com.Arasoftsolutions.tecniapp_ice.jornada.Feriados
import com.Arasoftsolutions.tecniapp_ice.jornada.Guardia
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CalculoJornadaTest {

    private val p = ParametrosJornada()
    private val lunes = LocalDate.of(2026, 11, 9)

    private fun t(dia: LocalDate, h1: Double, h2: Double, averia: Boolean = false) =
        Intervalo(dia.aMillis((h1 * 60).toInt()), dia.aMillis() + (h2 * 3_600_000).toLong(), averia)

    private fun horas(vararg i: Intervalo, con: ParametrosJornada = p) = CalculoJornada.clasificar(i.toList(), con)

    @Test fun jornadaCompletaDescuentaAlmuerzo() {
        assertEquals(Horas(ordinarias = 540), horas(t(lunes, 7.0, 17.0)))
        assertEquals(600, p.jornada(lunes))
    }

    @Test fun antesYDespuesDeLaJornadaEsExtra() =
        assertEquals(Horas(ordinarias = 540, extras = 150), horas(t(lunes, 6.0, 18.5)))

    @Test fun solapadosCuentanUnaVez() =
        assertEquals(Horas(ordinarias = 180), horas(t(lunes, 7.0, 9.0), t(lunes, 8.0, 10.0)))

    @Test fun averiaEnAlmuerzoEsExtraYLaborNo() {
        assertEquals(Horas(ordinarias = 60, extras = 60), horas(t(lunes, 11.0, 13.0, averia = true)))
        assertEquals(Horas(ordinarias = 60), horas(t(lunes, 11.0, 13.0)))
        assertEquals(Horas(ordinarias = 540, extras = 60), horas(t(lunes, 7.0, 17.0), t(lunes, 12.0, 13.0, averia = true)))
        assertEquals(
            Horas(ordinarias = 60),
            horas(t(lunes, 11.0, 13.0, averia = true), con = p.copy(almuerzoEnAveriaEsExtra = false))
        )
    }

    @Test fun cruzarMedianocheDeViernesASabado() {
        val viernes = lunes.plusDays(4)
        assertEquals(Horas(extras = 120, feriado = 120), horas(t(viernes, 22.0, 26.0, averia = true)))
    }

    @Test fun feriadoYFinDeSemana() {
        assertEquals(Horas(feriado = 600), horas(t(LocalDate.of(2026, 12, 25), 7.0, 17.0)))
        assertEquals(Horas(feriado = 60), horas(t(lunes.minusDays(1), 8.0, 9.0)))
        assertEquals(Horas(feriado = 60), horas(t(lunes, 8.0, 9.0), con = p.copy(feriadosPropios = setOf(lunes))))
        assertEquals(LocalDate.of(2026, 4, 5), Feriados.pascua(2026))
        assertEquals(LocalDate.of(2027, 3, 28), Feriados.pascua(2027))
        assertTrue(Feriados.esNacional(LocalDate.of(2026, 4, 2)))
        assertTrue(Feriados.esNacional(LocalDate.of(2026, 4, 3)))
        assertFalse(Feriados.esNacional(LocalDate.of(2026, 4, 4)))
    }

    @Test fun extraMinimoSeAplicaPorDia() {
        val con = p.copy(extraMinimo = 30)
        assertEquals(Horas(ordinarias = 60), horas(t(lunes, 16.0, 17.25), con = con))
        assertEquals(Horas(ordinarias = 60, extras = 30), horas(t(lunes, 16.0, 17.5), con = con))
    }

    @Test fun vaciosOInvertidosNoSuman() =
        assertEquals(Horas(), horas(t(lunes, 9.0, 9.0), t(lunes, 10.0, 9.0)))

    @Test fun huecosSinContarAlmuerzoNiFuturo() {
        val tramos = listOf(t(lunes, 7.0, 9.0), t(lunes, 10.0, 12.0))
        assertEquals(
            listOf(t(lunes, 9.0, 10.0), t(lunes, 13.0, 15.0)),
            CalculoJornada.huecos(lunes, tramos, p, lunes.aMillis(15 * 60))
        )
        assertTrue(CalculoJornada.huecos(lunes.minusDays(1), emptyList(), p, Long.MAX_VALUE).isEmpty())
    }

    @Test fun guardiaCadaTresSemanas() {
        val g = Guardia(lunes, cadaSemanas = 3)
        assertTrue(g.enGuardia(lunes.aMillis(7 * 60)))
        assertFalse(g.enGuardia(lunes.aMillis(7 * 60) - 1))
        assertTrue(g.enGuardia(lunes.plusDays(7).aMillis(7 * 60) - 1))
        assertNull(g.periodo(lunes.plusDays(7).aMillis(7 * 60)))
        assertTrue(g.enGuardia(lunes.plusDays(21).aMillis(8 * 60)))
        // También hacia atrás de la fecha de referencia.
        assertTrue(g.enGuardia(lunes.minusDays(20).aMillis()))
        assertEquals(lunes.plusDays(21).aMillis(420), g.actualOSiguiente(lunes.plusDays(10).aMillis()).inicio)
        assertEquals(lunes.aMillis(420), g.actualOSiguiente(lunes.plusDays(3).aMillis()).inicio)
        assertEquals(lunes.minusDays(21).aMillis(420), g.desplazar(g.periodo(lunes.aMillis(500))!!, -1).inicio)
    }

    @Test fun horasDeCasoCruzanMedianocheYConservanElDia() {
        val h = com.Arasoftsolutions.tecniapp_ice.jornada.HorasDeCaso
        val z = com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
        val once = lunes.aMillis(23 * 60)
        val ahora = lunes.plusDays(1).aMillis(120)
        // Atendida a las 00:32 y corregida a las 23:32: es de la noche anterior.
        assertEquals(lunes.aMillis(23 * 60 + 32), h.inicio(23 * 60 + 32, lunes.plusDays(1).aMillis(32), lunes.plusDays(1).aMillis(40), z))
        assertEquals(lunes.plusDays(1).aMillis(60), h.posterior(60, once, ahora, z))
        // A la 1:00, "23:00" fue anoche.
        assertEquals(once, h.inicio(23 * 60, null, ahora, z))
        // Una hora final menor que cae en el futuro es un error de digitación.
        assertNull(h.posterior(13 * 60, lunes.aMillis(14 * 60), lunes.aMillis(16 * 60), z))
        assertNull(h.posterior(13 * 60, lunes.aMillis(14 * 60), lunes.plusDays(9).aMillis(), z))
        assertEquals(lunes.aMillis(480), h.inicio(480, lunes.aMillis(500), lunes.plusDays(3).aMillis(900), z))
    }

    @Test fun losViernesSeTrabajaHastaLasTres() {
        val viernes = lunes.plusDays(4)
        assertEquals(Horas(ordinarias = 420, extras = 120), horas(t(viernes, 7.0, 17.0)))
        assertEquals(listOf(420 to 720, 780 to 900), CalculoJornada.huecos(viernes, emptyList(), p, Long.MAX_VALUE).map { it.inicio.minutoDelDia() to it.fin.minutoDelDia() })
        assertEquals(listOf(600, 480, 0), listOf(lunes, viernes, lunes.plusDays(5)).map(p::jornada))
        // Una avería de 15:30 a 16:00 ya es fuera de la jornada: en planilla 01 se paga el mínimo por salida.
        assertEquals(1, CalculoJornada.reconocidos(listOf(t(viernes, 15.5, 16.0, averia = true).copy(contrato = Contrato.P01)), p).size)
        assertEquals(0, CalculoJornada.reconocidos(listOf(t(lunes, 15.5, 16.0, averia = true).copy(contrato = Contrato.P01)), p).size)
        assertEquals(listOf(900), CalculoJornada.extrasDe(listOf(t(viernes, 14.0, 16.0, averia = true)), p).map { it.inicio.minutoDelDia() })
        assertEquals("Jornada de 07:00 a 17:00 (viernes, a 15:00), almuerzo de 60 min.", p.texto())
    }

    @Test fun reglasGuardadasSinHorarioDeViernes() {
        assertEquals(900, JornadaMapeo.parametros("{\"entrada\":420,\"salida\":1020}").salidaViernes)
        assertEquals(840, JornadaMapeo.parametros("{\"entrada\":420,\"salida\":840}").salidaViernes)
        assertEquals(1020, JornadaMapeo.parametros("{\"entrada\":420,\"salida\":1020,\"salidaViernes\":300}").salidaViernes)
        assertEquals(960, JornadaMapeo.parametros(JornadaMapeo.json(p.copy(salidaViernes = 960))).salidaViernes)
    }

    @Test fun diceCuantoFaltaParaCompletarLaJornada() {
        assertEquals(360, CalculoJornada.porRegistrar(lunes, listOf(t(lunes, 7.0, 10.0)), p))
        assertEquals(0, CalculoJornada.porRegistrar(lunes, listOf(t(lunes, 7.0, 12.0), t(lunes, 13.0, 17.0)), p))
        assertEquals(0, CalculoJornada.porRegistrar(lunes.plusDays(5), emptyList(), p))
    }

    @Test fun guardiaPermanente() {
        val g = Guardia(lunes, cadaSemanas = 1)
        (0..30L).forEach { assertTrue(g.enGuardia(lunes.plusDays(it).aMillis(600))) }
    }
}
