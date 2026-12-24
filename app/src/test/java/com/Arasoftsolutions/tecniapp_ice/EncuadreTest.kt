package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.User.Encuadre
import org.junit.Assert.assertEquals
import org.junit.Test

/** Los mismos casos que `encuadre.test.ts` en la web. */
class EncuadreTest {
    private fun Encuadre.es(z: Float, x: Float, y: Float) {
        assertEquals(z, zoom, 0.001f); assertEquals(x, this.x, 0.001f); assertEquals(y, this.y, 0.001f)
    }

    @Test fun `no deja bordes vacios`() {
        val e = Encuadre(2000, 1000)
        e.mover(3f, 3f); e.es(1f, 0.5f, 0f)
        e.acercar(2f); e.es(2f, 1f, 0f)
        e.mover(-9f, -9f); e.es(2f, -1.5f, -0.5f)
        e.acercar(0.2f); e.es(1f, -0.5f, 0f)
    }

    @Test fun `acerca sobre el punto tocado`() = Encuadre(1000, 1000).run { acercar(2f, 0.25f, 0f); es(2f, -0.25f, 0f) }

    @Test fun `al girar sigue viendose lo mismo`() {
        val e = Encuadre(2000, 1000)
        e.mover(0.3f, 0f); e.girar(); e.es(1f, 0f, 0.3f)
        repeat(3) { e.girar() }; e.es(1f, 0.3f, 0f); assertEquals(0, e.giro)
    }
}
