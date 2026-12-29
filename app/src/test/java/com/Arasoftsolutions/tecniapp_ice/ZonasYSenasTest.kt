package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Zona
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Senas
import org.junit.Assert.assertEquals
import org.junit.Test

/** Los mismos casos de `zonas.test.ts` y `direccion.test.ts` en la web. */
class ZonasYSenasTest {
    private fun a(hora: Int) = 1_798_178_400_000L + hora * 3_600_000L // 25/12/2026, hora de Costa Rica

    @Test fun elPuebloSaleDeLaLocalizacion() {
        assertEquals("0310", ReglasZona.puebloDe("0310-003-001-00"))
        assertEquals("0310", ReglasZona.puebloDe("310003001"))
        assertEquals("", ReglasZona.puebloDe("310003"))
    }

    @Test fun enInicioElTecnicoVeSoloSuZona() {
        val zonas = mapOf("GUACIMO" to Zona("Guácimo", pueblos = mapOf("4810" to "A", "0334" to "D")))
        fun ve(pueblo: String, hora: Int, z: Map<String, Zona> = zonas, propia: String = "Guácimo") = ReglasZona.deSuZona(propia, "GUACIMO", pueblo, z, a(hora))
        assertEquals(true, ve("4810", 20))
        assertEquals(true, ve("0334", 12))
        assertEquals(false, ve("0334", 20))
        assertEquals(false, ve("0340", 12))
        assertEquals(false, ve("", 12))
        assertEquals(null, ve("5140", 12, propia = "Cariari"))
    }

    @Test fun cadaAgenciaVeSusPueblosSegunElTurno() {
        val zonas = mapOf("GUACIMO" to Zona("Guácimo", pueblos = mapOf("0310" to "N", "0483" to "A")))
        fun ven(agencia: String, pueblo: String, hora: Int) = ReglasZona.agenciasQueAtienden(agencia, pueblo, zonas, a(hora))
        assertEquals(listOf("GUAPILES"), ven("Guápiles", "0310", 12))
        assertEquals(listOf("GUAPILES", "GUACIMO"), ven("Guápiles", "0310", 20))
        assertEquals(listOf("GUACIMO"), ven("Guácimo", "0999", 12))
    }

    private val calles = listOf(
        LocalizacionesEntity(id = 1, pueblo = 310, calle = 3, delPoste = 0, alPoste = 99, direccion = "Bella Vista", latitud = 10.25, longitud = -83.7434),
        LocalizacionesEntity(id = 2, pueblo = 310, calle = 3, delPoste = 100, alPoste = 200, direccion = "Frente a la plaza ", latitud = 10.2052, longitud = -83.7434)
    )

    @Test fun laLocalizacionEligeElTramoDePostes() {
        assertEquals("Frente a la plaza", Senas.porLocalizacion("031000315000", calles))
        assertEquals("Bella Vista", Senas.porLocalizacion("0310003001", calles))
        assertEquals("", Senas.porLocalizacion("0999003001", calles))
        assertEquals("Frente a la plaza, Jiménez", Senas.conPueblo("Frente a la plaza", "Jiménez"))
        assertEquals("Centro de Jimenez", Senas.conPueblo("Centro de Jimenez", "Jiménez"))
    }

    @Test fun sinLocalizacionLaCalleMasCercana() {
        assertEquals("Frente a la plaza", Senas.porPunto(10.2053, -83.7434, calles))
        assertEquals("Cerca de Bella Vista (a 667 m)", Senas.porPunto(10.256, -83.7434, calles))
        assertEquals("", Senas.porPunto(10.29, -83.7434, calles))
    }
}
