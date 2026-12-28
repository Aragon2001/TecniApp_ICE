package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.Asignaciones
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.Camion
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.Persona
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import org.junit.Assert.assertEquals
import org.junit.Test

/** Los mismos casos de `asignaciones.test.ts` en la web. */
class AsignacionesTest {
    private val base = mapOf("nombre" to "x", "cedula" to "101110111", "agencia" to "Guácimo", "placaVehiculo" to "103-7696", "subregion" to "Guápiles", "rol" to "tecnico")
    private fun p(uid: String, activo: Boolean = true, vararg d: Pair<String, String>) = Persona(uid, activo, base + d)
    private val flota = listOf(Camion("1037696", "GUACIMO"), Camion("103-9559", "Guápiles"), Camion("103-9593", ""))
    private val sub = Rol.claveSubregion("Guápiles")

    @Test fun senalaSoloLoQueNoCuadra() {
        val r = Asignaciones.personas(listOf(
            p("bien"), p("sin", true, "placaVehiculo" to "", "cedula" to "1"), p("otra", true, "placaVehiculo" to "103-9559"),
            p("lejos", true, "placaVehiculo" to "103-1", "subregion" to "Limón"), p("perdido", true, "placaVehiculo" to "103-1"), p("fuera", false),
            p("jefe", false, "rol" to "supervisor", "placaVehiculo" to ""), p("cargo", true, "supervisor_uid" to "jefe"), p("sup", true, "rol" to "supervisor", "placaVehiculo" to "")
        ), flota, sub)
        assertEquals(mapOf(
            "sin" to listOf("Sin cédula completa", "Sin vehículo"), "otra" to listOf("Su vehículo es de Guápiles"), "perdido" to listOf("Su vehículo no está en la flota"),
            "fuera" to listOf("Suspendido y todavía tiene un vehículo"), "cargo" to listOf("Su supervisor ya no lo es")
        ), r)
        assertEquals(0, Asignaciones.personas(listOf(p("x", true, "placaVehiculo" to "9")), emptyList(), sub).size)
    }

    @Test fun camionesSinEncargadoOSinAgencia() {
        val r = Asignaciones.camiones(flota, listOf(p("a"), p("b", false, "placaVehiculo" to "103-9559")))
        assertEquals(listOf("103-9559" to listOf("Nadie lo tiene asignado"), "103-9593" to listOf("Sin agencia", "Nadie lo tiene asignado")), r.map { it.placa to it.motivos })
    }
}
