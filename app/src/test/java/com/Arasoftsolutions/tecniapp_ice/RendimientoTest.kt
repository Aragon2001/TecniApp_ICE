package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.*
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Los mismos casos de `rendimiento` y `protecciones` en la web. */
class RendimientoTest {
    private fun ana(n: Int, min: Int) = mapOf("nombre" to "Ana Mora", "n" to n, "am" to 600, "llegar" to mapOf("n" to n, "min" to n * min), "lum" to 1, "lumMin" to mapOf("n" to 1, "min" to 20))
    private fun linea(n: Int, flora: Int, floraAm: Int = 0) = mapOf("707_2_A15" to mapOf("c" to "707 - 2", "s" to "A15", "n" to n, "flora" to flora, "floraAm" to floraAm))
    private val dias = listOf(
        "20261201" to mapOf("personas" to mapOf("ANA" to ana(1, 40)), "lineas" to linea(2, 1, 6000)),
        "20261211" to mapOf("personas" to mapOf("ANA" to ana(3, 20), "LUIS" to mapOf("nombre" to "Luis", "n" to 1)), "lineas" to linea(1, 1)),
        "20261221" to mapOf("lineas" to linea(3, 1) + ("OTRA" to mapOf("c" to "707 - 3", "n" to 4))), "20261001" to mapOf("personas" to mapOf("ANA" to ana(9, 9)))
    ).map { (d, v) -> d to CalculoRendimiento.leer(v)!! }

    @Test fun sumaLoDeCadaPersonaYPonderaLosTiempos() {
        val (a, l) = CalculoRendimiento.rendimiento(dias, "20261201", "20261231", 100) { it.personas }
        assertEquals(FilaRinde("ANA", "Ana Mora", 4, 2, 25, null, 20, 0.2), a)
        assertEquals(listOf("Luis", null, 0.0), listOf(l.nombre, l.llegar, l.dpir))
    }

    @Test fun pidePodarDondeLaVegetacionSeRepite() {
        val d = CalculoRendimiento.descuaje(dias, "20261201", "20261231", 100).single()
        assertEquals(listOf("707 - 2", "A15", 6, 3, 10, "20261221", 1.0, Prioridad.ALTA), listOf(d.circuito, d.seccion, d.fallas, d.flora, d.cada, d.ultima, d.dpir, d.prioridad))
        assertEquals("Programar la poda ya: 3 fallas por vegetación, una cada 10 días.", d.motivo)
        val una = CalculoRendimiento.descuaje(listOf("20261001" to CalculoRendimiento.leer(mapOf("lineas" to linea(1, 1)))!!), "20260901", "20261231", null).single()
        assertEquals(listOf(Prioridad.BAJA, null, null), listOf(una.prioridad, una.cada, una.dpir))
    }

    private val p = Protecciones.leer("707 - 3", "CARIARI,S,1026230,-8375584,,|NAJERA,R,1032876,-8375527,033971211900,0|COLEGIO CARIARI,R,1037318,-8372890,,1\n301,0|303,1|310,2|311,2")
    private fun caso(id: String, s: String, c: String = "707 - 3") = CasoDeRed(id, id, Estado.PENDIENTE, 100, seccion = s, circuito = c, recloser = if (c == "707 - 3") p.recloser(s)?.clave.orEmpty() else "")

    @Test fun sabeQueRecloserProtegeCadaSeccion() {
        assertEquals(listOf("COLEGIO CARIARI", "NAJERA", "CARIARI"), p.cadena("310").map { it.nombre })
        assertNull(p.recloser("301"))
        assertNull(p.recloser("999"))
        assertEquals(listOf("Recloser Najera", "033971211900", 10.32876), p.equipos[1].let { listOf(it.titulo, it.poste, it.lat) })
        assertNull(Protecciones.leer("1", "").recloser("301"))
    }

    @Test fun juntaLasDelMismoRecloserYEncuentraElComun() {
        val a = caso("a", "310")
        val l = listOf(a, caso("b", "311"), caso("c", "303"), caso("d", "301"), caso("e", "310", "709 - 3"))
        assertEquals(listOf("b" to Lazo.RECLOSER, "c" to Lazo.CIRCUITO, "d" to Lazo.CIRCUITO), Fallas.mismaFalla(a, l).map { it.caso.caseId to it.lazo })
        assertEquals("NAJERA" to 2, p.comun(a, l.drop(1))?.let { it.equipo.nombre to it.otras })
        assertEquals("COLEGIO CARIARI" to 1, p.comun(a, listOf(l[1]))?.let { it.equipo.nombre to it.otras })
        assertNull(p.comun(a, l.drop(3)))
    }
}
