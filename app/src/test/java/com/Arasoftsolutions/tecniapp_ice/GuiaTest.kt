package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.guia.Guia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Los mismos casos de `guia.test.ts` en la web. */
class GuiaTest {
    private val g = Guia(File("src/main/res/raw/guia.json").readText())

    @Test fun cadaPasoLlevaAUnaPantallaYLaJefaturaVeLosSuyos() {
        (g.novedadesDe(true).map { it.ir } + g.temasDe(true).map { it.ir }).forEach { assertTrue(it, it in Guia.DESTINOS) }
        assertTrue(g.novedadesDe(true).size > g.novedadesDe(false).size)
        assertFalse(g.temasDe(false).any { it.titulo == "Supervisión" })
        assertFalse(g.temasDe(false).flatMap { it.puntos }.any { it.titulo == "Crear una orden" })
    }

    @Test fun buscaSinImportarTildes() {
        assertEquals(listOf("Materiales"), g.temasDe(false, "descargar sap").map { it.titulo })
        assertEquals(emptyList<Any>(), g.temasDe(true, "xyz"))
    }
}
