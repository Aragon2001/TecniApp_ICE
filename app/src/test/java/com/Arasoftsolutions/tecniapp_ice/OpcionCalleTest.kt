package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.OpcionCalle
import org.junit.Assert.assertEquals
import org.junit.Test

class OpcionCalleTest {

    private fun calle(id: Int, calle: Int, direccion: String, del: Int = 1, al: Int = 1) =
        LocalizacionesEntity(id = id, calle = calle, direccion = direccion, pueblo = 4810, delPoste = del, alPoste = al)

    @Test
    fun ordenaPorNumeroYNoPorTexto() {
        val textos = OpcionCalle.desde(listOf(calle(1, 950, "Norte"), calle(2, 20, "Sur"))).map { it.toString() }
        assertEquals(listOf("20 - Sur", "950 - Norte"), textos)
    }

    @Test
    fun unaCalleSinDireccionSiguePudiendoElegirse() {
        assertEquals("30", OpcionCalle.desde(listOf(calle(1, 30, "  "))).single().toString())
    }

    @Test
    fun losTramosRepetidosSeDistinguenPorSusPostes() {
        val textos = OpcionCalle.desde(
            listOf(calle(1, 10, "Centro", 21, 40), calle(2, 10, "Centro", 1, 20), calle(3, 11, "Centro", 5, 5))
        ).map { it.toString() }
        assertEquals(listOf("10 - Centro · postes 1 a 20", "10 - Centro · postes 21 a 40", "11 - Centro"), textos)
    }
}
