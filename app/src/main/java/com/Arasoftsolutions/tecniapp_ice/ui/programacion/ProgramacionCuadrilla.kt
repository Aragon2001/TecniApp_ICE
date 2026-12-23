package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.tasks.await

data class MiembroCuadrilla(val uid: String, val nombre: String)

/**
 * La cuadrilla de un camión son todos los usuarios registrados con esa placa en
 * `placaVehiculo` (asignada en el Paso 4 del registro o en el perfil). No existe una
 * entidad "Cuadrilla": la membresía se deriva de la placa, igual que hace el flujo
 * de asignación de averías a cuadrilla.
 */
object ProgramacionCuadrilla {

    private val dbUsuarios = FirebaseDatabase
        .getInstance("https://tecniapp-ice-user.firebaseio.com")
        .getReference("usuarios")

    /** Normaliza una placa para comparación: solo A-Z0-9, sin ceros a la izquierda. */
    fun normalizarPlaca(raw: String?): String {
        val limpio = raw?.trim()?.uppercase()?.replace(Regex("[^A-Z0-9]"), "").orEmpty()
        return limpio.trimStart('0')
    }

    /**
     * Devuelve los integrantes de la cuadrilla del camión con la placa dada.
     * Lee el nodo de usuarios y filtra por placa normalizada (los formatos de placa
     * varían entre "829-227", "829227", etc.).
     */
    suspend fun obtenerMiembros(placa: String): List<MiembroCuadrilla> {
        val objetivo = normalizarPlaca(placa)
        if (objetivo.isBlank()) return emptyList()
        val snap = dbUsuarios.get().await()
        return snap.children.mapNotNull { userNode ->
            val placaUsuario = userNode.child("placaVehiculo").getValue(String::class.java)
            if (normalizarPlaca(placaUsuario) != objetivo) return@mapNotNull null
            val uid = userNode.child("uid").getValue(String::class.java)
                ?: userNode.key ?: return@mapNotNull null
            val nombre = listOfNotNull(
                userNode.child("nombre").getValue(String::class.java)?.trim(),
                userNode.child("apellidos").getValue(String::class.java)?.trim()
            ).filter { it.isNotEmpty() }.joinToString(" ").ifBlank { uid }
            MiembroCuadrilla(uid, nombre)
        }.sortedBy { it.nombre }
    }
}

/** Catálogo simple de tipos de labor para programaciones (texto libre permitido). */
object ProgramacionCatalogo {
    val TIPOS_LABOR = listOf(
        "Mantenimiento de red",
        "Poda de árboles",
        "Cambio de poste",
        "Cambio de transformador",
        "Revisión de acometida",
        "Cambio de medidor",
        "Alumbrado público",
        "Inspección de línea",
        "Trabajo programado con suspensión",
        "Atención de cliente",
        "Otro"
    )
}
