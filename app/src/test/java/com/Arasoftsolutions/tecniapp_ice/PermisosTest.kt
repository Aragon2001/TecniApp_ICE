package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.session.Permisos
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Jefe
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Jefaturas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Mismos casos que `permisos.test.ts` y `jefaturas.test.ts` en la web. */
class PermisosTest {
    private fun de(rol: String, dep: String, a: String = "", g: String = "", l: String = "", m: String = "") = Permisos.de(rol, dep, a, g, l, m)

    @Test
    fun elDepartamentoDaLaBaseYLaJefaturaLaAjusta() {
        assertEquals(Permisos.TODO, de("tecnico", ""))
        assertEquals(Permisos("ver", false, false, true), de("tecnico", "comercial"))
        assertEquals(Permisos("atender", true, false, false), de("tecnico", "comercial", a = "atender", g = "si", m = "no"))
        assertEquals(Permisos.TODO, de("supervisor", "comercial", a = "no"))
    }

    @Test
    fun mandaLaJefaturaDelLugarMasCercano() {
        val ana = Jefe("1", "Ana", "supervisor")
        val luis = Jefe("1", "Luis", "supervisor")
        val rosa = Jefe("1", "Rosa", "coordinador")
        val j = Jefaturas(mapOf("GUACIMO" to ana), mapOf("S_GUAPILES" to luis), mapOf("HUETAR_ATLANTICA" to rosa))
        assertEquals(ana to rosa, j.de("Guácimo", "S.GUAPILES", "Huetar Atlántica"))
        assertEquals("Luis", j.de("Guápiles", "S.GUAPILES", "HUETAR ATLANTICA").first?.nombre)
        assertNull(j.de("", "", "").first)
        assertEquals(null to null, Jefaturas().de("Guácimo", "", "Brunca"))
    }
}
