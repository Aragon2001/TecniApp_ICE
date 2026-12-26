package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Rotulo
import org.junit.Assert.assertEquals
import org.junit.Test

class RotulosTest {
    @Test
    fun codigosComoEnElMapaDelIce() {
        val (uno, dos) = PostesRed.leer("817001,1021577,-8369298,L91120|816002,1021520,-8369304,A100+T25")
        assertEquals("4830-817-001-00", ReglasRotulo.dePoste("4830", uno))
        assertEquals("LED 91 - 120 W", ReglasRotulo.notaDePoste(uno))
        assertEquals("100 W, 25 kVA", ReglasRotulo.notaDePoste(dos))
        assertEquals("0310-003-044", ReglasRotulo.codigo("0310003044"))
        assertEquals("", ReglasRotulo.codigo(null))
    }

    @Test
    fun medidoresDeUnPueblo() {
        val m = PostesRed.leerMedidores("4830", "81700058,1021577,-8369298|81700100,x,y").single()
        assertEquals("4830-817-000-58", ReglasRotulo.codigo(m.localizacion))
        assertEquals(10.21577, m.lat, 1e-9)
    }

    @Test
    fun noEncimaYPonePrimeroLasPrincipales() {
        fun r(t: String, x: Double, principal: Boolean = false) = Rotulo(t, t, 0.0, x, 8, principal = principal)
        val l = listOf(r("0310-003-044", 0.0), r("Calle 3", 5.0, true), r("0310-003-060", 300.0))
        assertEquals(listOf("Calle 3", "0310-003-060"), ReglasRotulo.queCaben(l) { it.lng.toFloat() to 0f }.map { it.texto })
    }
}
