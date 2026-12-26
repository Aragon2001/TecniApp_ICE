package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.CuadrillasAverias
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Integrante
import com.Arasoftsolutions.tecniapp_ice.ui.averias.PueblosAverias
import com.Arasoftsolutions.tecniapp_ice.ui.averias.VehiculoUI
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Zona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Los mismos casos de `pueblos.test.ts` en la web. */
class PueblosTest {
    private val z = Zona("Guácimo", 360, 1080, mapOf("0480" to "A", "0310" to "N", "0102" to "D"))
    private val nombres = mapOf("0480" to "Guácimo", "0310" to "Bella Vista")
    private fun a(hora: Int) = 1_798_178_400_000L + hora * 3_600_000L

    @Test fun cuentaPorPueblo() {
        val sin = PueblosAverias.SIN_PUEBLO
        val r = PueblosAverias.porPueblo(
            listOf("0310" to Estado.PENDIENTE, "0310" to Estado.ASIGNADA, "0480" to Estado.EN_ATENCION, sin to Estado.PENDIENTE, sin to Estado.PENDIENTE, "0310" to Estado.RESUELTA, "0999" to Estado.ANULADA),
            listOf("0480", "0102"), nombres
        )
        assertEquals(listOf("Bella Vista: 1 pendiente · 1 asignada", "Guácimo: 1 asignada", "Pueblo 0102: Sin averías", "Sin localización: 2 pendientes"), r.map { "${it.nombre}: ${it.detalle}" })
    }

    @Test fun losPueblosCambianConElTurno() {
        assertEquals(listOf("0102", "0480"), PueblosAverias.delTurno(z, a(9)).sorted())
        assertEquals(listOf("0310", "0480"), PueblosAverias.delTurno(z, a(22)).sorted())
        assertEquals(z, PueblosAverias.zonaDe("Guácimo", mapOf("GUACIMO" to z)))
        assertEquals(listOf("De día, de 06:00 a 18:00", "De noche, de 18:00 a 06:00", "Siempre"), listOf("0102", "0310", "0480").map { PueblosAverias.horario(z, it) })
        assertEquals("Te avisamos de los 3 pueblos que atiende Guácimo.", PueblosAverias.resumenDeAvisos("Guácimo", z))
        assertEquals("Te avisamos de las averías que el ICE asigna a Guácimo.", PueblosAverias.resumenDeAvisos("Guácimo", null))
    }

    @Test fun ordenaLasCuadrillas() {
        val v = listOf(VehiculoUI("103-1", "Guácimo"), VehiculoUI("103-2", "Guácimo"), VehiculoUI("103-3", "GUACIMO"), VehiculoUI("103-4", "Cariari"))
        val r = CuadrillasAverias.armar(v, listOf(Integrante("Luis", "1031"), Integrante("Ana", "1031"), Integrante("Eva", "1032")), listOf("103-1" to Estado.ASIGNADA, "1031" to Estado.RESUELTA), setOf("103-3"))
        assertEquals(listOf("103-3  0", "103-2 Eva 0", "103-1 Ana,Luis 1", "103-4  0"), r.map { "${it.placa} ${it.integrantes.joinToString(",")} ${it.enCurso}" })
        assertEquals(3 to 1, CuadrillasAverias.repartir(v, "Guácimo") { it.agencia }.let { it.first.size to it.second.size })
        assertEquals(4, CuadrillasAverias.repartir(v, "") { it.agencia }.first.size)
    }

    @Test fun laSolicitudDiceQuePasoYExigeTodo() {
        assertEquals("Solicitud enviada: le llegó a 1 persona de la cuadrilla 103-2.", CuadrillasAverias.resultadoSolicitud("103-2", true, 1))
        fun falta(horas: Boolean = true, kmFin: Double? = 112.0, tecnicos: Int = 2, materiales: Int = 1, sin: Boolean = false) = CuadrillasAverias.faltaEnRespuesta(horas, 100.0, kmFin, tecnicos, materiales, sin)
        assertNull(falta())
        assertNull(falta(materiales = 0, sin = true))
        assertEquals(listOf("Indica", "Escribe", "El", "Agrega", "Agrega"), listOf(falta(horas = false), falta(kmFin = null), falta(kmFin = 90.0), falta(tecnicos = 0), falta(materiales = 0)).map { it!!.substringBefore(' ') })
    }
}
