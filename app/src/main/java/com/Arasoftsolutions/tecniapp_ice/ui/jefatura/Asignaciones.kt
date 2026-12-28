package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.paraBuscar
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils.mismaPlaca

data class Camion(val placa: String, val agencia: String, val motivos: List<String> = emptyList())

/** Personas y camiones mal asignados. Mismas reglas y textos que `logica/asignaciones.ts` en la web: cambiar las dos a la vez. */
object Asignaciones {
    /** Qué le falta o no cuadra a cada persona. [flota] son los camiones de la subregión [sub]: a los de otra no se les compara. */
    fun personas(personas: List<Persona>, flota: List<Camion>, sub: String): Map<String, List<String>> {
        val de = personas.associateBy { it.uid }
        return personas.associate { p ->
            val placa = p["placaVehiculo"]
            val agencia = p["agencia"]
            p.uid to buildList {
                if (!p.activo) { if (placa.isNotEmpty()) add("Suspendido y todavía tiene un vehículo"); return@buildList }
                if (agencia.isEmpty()) add("Sin agencia")
                if (p["cedula"].count(Char::isDigit) < 9) add("Sin cédula completa")
                if (p.rol == NombreRol.TECNICO && placa.isEmpty()) add("Sin vehículo")
                if (placa.isNotEmpty() && flota.isNotEmpty() && Rol.claveSubregion(p.subregion) == sub) {
                    val v = flota.firstOrNull { mismaPlaca(it.placa, placa) }
                    if (v == null) add("Su vehículo no está en la flota")
                    else if (v.agencia.isNotEmpty() && agencia.isNotEmpty() && v.agencia.junto() != agencia.junto()) add("Su vehículo es de ${v.agencia}")
                }
                val jefe = de[p["supervisor_uid"]]
                if (jefe != null && (!jefe.activo || jefe.rol == NombreRol.TECNICO)) add("Su supervisor ya no lo es")
            }
        }.filterValues { it.isNotEmpty() }
    }

    /** Camiones sin encargado o sin agencia. */
    fun camiones(flota: List<Camion>, personas: List<Persona>): List<Camion> = flota.map { v ->
        v.copy(motivos = listOfNotNull("Sin agencia".takeIf { v.agencia.isEmpty() }, "Nadie lo tiene asignado".takeIf { personas.none { it.activo && mismaPlaca(it["placaVehiculo"], v.placa) } }))
    }.filter { it.motivos.isNotEmpty() }

    private fun String.junto() = paraBuscar().filter(Char::isLetterOrDigit)
}
