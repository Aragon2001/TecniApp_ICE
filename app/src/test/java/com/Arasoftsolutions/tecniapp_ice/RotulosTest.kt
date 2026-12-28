package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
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
}
