package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.CasoCompartido
import com.Arasoftsolutions.tecniapp_ice.ui.averias.DatosCompartidos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Las mismas comprobaciones que `casoCompartido.test.ts` en la web. */
class CasoCompartidoTest {
    @Test fun tomaDelTextoLoQueHaceFalta() {
        val d = CasoCompartido.leer("Caso IM-1501483-3-453822\nNISE: 1234567\nMedidor No. 987654\nLocalización 0483-081-700-15\nCoordenadas 10.215432, -83.781234\nPoste inclinado")
        assertEquals(DatosCompartidos("IM-1501483-3-453822", "987654", "1234567", "048308170015", 10.215432, -83.781234, d.texto), d)
        assertTrue("Poste inclinado" in d.texto)
        assertEquals(DatosCompartidos(texto = "Se cayó un árbol"), CasoCompartido.leer("Se cayó un árbol"))
    }
}
