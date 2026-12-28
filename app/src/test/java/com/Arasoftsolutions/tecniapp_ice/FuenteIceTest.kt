package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.ui.averias.FuenteIce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Las mismas comprobaciones que `fuenteIce.test.ts` en la web. */
class FuenteIceTest {
    private fun en(h: Int, m: Int) = LocalDate.of(2026, 12, 28).aMillis(h * 60 + m)

    @Test fun entiendeLasFormasEnQueEscribeLasFechas() {
        assertEquals(listOf(en(9, 12), en(9, 12), en(9, 12), null), listOf("28/12/2026 09:12:00", "2026-12-28T09:12", "2026-12-28 09:12", "No registra").map(FuenteIce::millis))
    }

    @Test fun armaElCasoYNoTocaLoDelTecnico() {
        val l = FuenteIce.casos("""{"respuesta":[{"noCaso":"IM-1-3-453822","region":"Huetar","nombreAgencia":"Guácimo","estado":"Solucionado","fechaInicio":"28/12/2026 09:12:00","horaCierreInterrupcion":"2026-12-28T10:05","manualSalidaVehiculo":"No registra","causa":"Rama"},{"noCaso":"a/b"},{}]}""")
        val ice = l.single()
        assertEquals("Resuelta", ice.estado)
        assertEquals(en(10, 5), ice.cierreIceMillis)
        assertNull(ice.salidaIceMillis)
        val delTecnico = FuenteIce.unir(ice.copy(estado = "Resuelta", causa = "Del técnico", estadoClor = "PENDIENTE", cierreIceMillis = null, lastUpdated = 5), ice)!!
        assertEquals(listOf("PENDIENTE", "Del técnico", en(10, 5), 5L), listOf(delTecnico.estadoClor, delTecnico.causa, delTecnico.cierreIceMillis, delTecnico.lastUpdated))
        assertEquals("Resuelta", FuenteIce.unir(ice.copy(estado = "Pendiente", estadoClor = "PENDIENTE"), ice)!!.estado)
        assertEquals("En atención", FuenteIce.unir(ice.copy(estado = "En atención", estadoClor = null, isSynced = false), ice)!!.estado)
        assertNull(FuenteIce.unir(ice, ice))
    }

    @Test fun diceDeCuandoEsSoloSiEstaAtrasado() {
        assertEquals("Consultado al ICE a las 10:41. La avería más reciente que publica es de las 09:12.", FuenteIce.texto(en(10, 41), en(9, 12)))
        assertEquals("Consultado al ICE a las 10:41.", FuenteIce.texto(en(10, 41), en(10, 30)))
    }
}
