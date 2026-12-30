package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.BaseDeAveria
import org.junit.Assert.assertEquals
import org.junit.Test

class BaseDeAveriaTest {
    private val antes = mapOf("caseId" to "1", "estado" to "Asignada", "causa" to null, "kilometrajeInicio" to 10.0, "horaFinalMillis" to 5L, "observaciones" to "Rama")

    @Test
    fun subeSoloLoQueCambioAqui() {
        val ahora = antes + mapOf("causa" to "Fusible", "observaciones" to null)
        assertEquals(mapOf("caseId" to "1", "estado" to "Asignada", "causa" to "Fusible", "observaciones" to null), BaseDeAveria.soloCambios(ahora, BaseDeAveria.escribir(antes), setOf("caseId", "estado")))
    }

    @Test
    fun sinCopiaSubeTodo() {
        assertEquals(antes, BaseDeAveria.soloCambios(antes, null, emptySet()))
        assertEquals(antes, BaseDeAveria.soloCambios(antes, "dañada", emptySet()))
    }
}
