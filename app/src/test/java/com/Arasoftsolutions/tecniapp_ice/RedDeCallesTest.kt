package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Tramo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Los mismos casos que `calles.test.ts` en la web. */
class RedDeCallesTest {
    private fun t(id: Int, calle: Int, poste: Int, lat: Double, lng: Double = -83.79) = Tramo(id, 102, calle, poste, Coordenada(lat, lng))
    private val red = listOf(t(3, 1, 30, 10.212), t(1, 1, 10, 10.21), t(2, 1, 20, 10.211), t(4, 1, 90, 10.3), t(5, 2, 5, 10.2115, -83.78))

    @Test
    fun uneLosPostesEnOrdenSinInventarLineasLargas() {
        assertEquals(listOf(10.21, 10.211, 10.212), RedDeCalles.trazos(red).single().puntos.map { it.lat })
    }

    @Test
    fun encuentraLaMasCercanaYRecorreLosPostes() {
        assertEquals(2, RedDeCalles.masCercano(red, Coordenada(10.2112, -83.79))?.first?.id)
        assertNull(RedDeCalles.masCercano(emptyList(), Coordenada(10.0, -83.0)))
        assertEquals(3, RedDeCalles.vecino(red, 2, 1)?.id)
        assertEquals(1, RedDeCalles.vecino(red, 2, -1)?.id)
        assertNull(RedDeCalles.vecino(red, 5, 1))
    }

    @Test
    fun mideDistanciaRumboYGiro() {
        assertEquals(1112.0, RedDeCalles.metros(Coordenada(10.21, -83.79), Coordenada(10.22, -83.79)), 0.5)
        assertEquals(0.0, RedDeCalles.rumbo(Coordenada(10.0, -83.0), Coordenada(11.0, -83.0)), 0.01)
        assertEquals(90.0, RedDeCalles.rumbo(Coordenada(10.0, -83.0), Coordenada(10.0, -82.9)), 0.05)
        assertEquals(20.0, RedDeCalles.giro(350.0, 10.0), 0.001)
        assertEquals(-20.0, RedDeCalles.giro(10.0, 350.0), 0.001)
        assertEquals("250 m", RedDeCalles.textoDistancia(249.6))
        assertEquals("1,5 km", RedDeCalles.textoDistancia(1500.0))
    }
}
