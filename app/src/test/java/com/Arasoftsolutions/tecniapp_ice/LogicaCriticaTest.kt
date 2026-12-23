package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.RtdbNodeResolver
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AjusteMaterial
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncState
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.ui.averias.calcularAjustes
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroDiarioVehiculo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.parseRegistrosDiarios
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.serializeRegistrosDiarios
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reglas cuyo fallo ya causó pérdida de datos, cierres o consumo excesivo. */
class LogicaCriticaTest {

    private val dia = 24 * 60 * 60_000L

    @Test
    fun `respuesta shallow distingue nodo ausente de respuesta ilegible`() {
        assertEquals(setOf("Medidores", "Otro"), RtdbNodeResolver.parseClaves("""{"Medidores":true,"Otro":true}"""))
        assertEquals(emptySet<String>(), RtdbNodeResolver.parseClaves("null"))
        assertNull(RtdbNodeResolver.parseClaves("{roto"))
    }

    @Test
    fun `la subregion se encuentra sin importar tildes ni espacios`() {
        assertEquals("San José", RtdbNodeResolver.elegirClave(listOf("Limón", "San José"), listOf("sanjose")))
        assertNull(RtdbNodeResolver.elegirClave(listOf("Limón"), listOf("sanjose")))
    }

    @Test
    fun `volver a guardar los mismos materiales no descuenta otra vez`() {
        val usados = listOf(MaterialUso("A1", "Fusible", 2))
        assertEquals(listOf(AjusteMaterial("A1", "Fusible", -2.0)), calcularAjustes(emptyList(), usados))
        assertTrue(calcularAjustes(usados, usados).isEmpty())
        assertEquals(listOf(AjusteMaterial("A1", "Fusible", 2.0)), calcularAjustes(usados, emptyList()))
    }

    @Test
    fun `un telefono adelantado no hace saltar cambios`() {
        assertEquals(1_000L, AveriasSyncState.avanzar(500L, listOf(700L, 99_000L), 1_000L))
        assertEquals(500L, AveriasSyncState.avanzar(500L, emptyList(), 1_000L))
    }

    @Test
    fun `el delta solo sirve con marca reciente`() {
        val ahora = 100 * dia
        assertTrue(AveriasSyncState.deltaUtil(ahora - dia, ahora))
        assertFalse(AveriasSyncState.deltaUtil(0L, ahora))
        assertFalse(AveriasSyncState.deltaUtil(ahora - 8 * dia, ahora))
        assertFalse(AveriasSyncState.deltaUtil(ahora + dia, ahora))
    }

    @Test
    fun `los ids de luminaria crecen con el tiempo y no caben en Int`() {
        val a = RoomRepository.nuevoIdLuminaria(1_800_000_000_000L)
        val b = RoomRepository.nuevoIdLuminaria(1_800_000_000_001L)
        assertTrue(b > a)
        assertTrue(a > Int.MAX_VALUE)
    }

    @Test
    fun `un registro ETM sin lectura inicial se guarda y se lee`() {
        val leido = parseRegistrosDiarios("""[{"fecha":"2026-12-01","valorFinal":10}]""").single()
        assertNull(leido.valorInicial)
        assertNull(leido.diferencia)
        assertEquals(leido, parseRegistrosDiarios(serializeRegistrosDiarios(listOf(leido))).single())
        assertEquals(5.0, RegistroDiarioVehiculo("2026-12-01", 5.0, 10.0).diferencia!!, 0.0)
    }
}
