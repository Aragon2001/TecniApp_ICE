package com.Arasoftsolutions.tecniapp_ice.session

import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity

/**
 * Lo que puede hacer cada técnico: su departamento da la base y la jefatura lo ajusta por persona. Las mismas reglas
 * están en `functions/equipo.js` y en la web (`logica/permisos.ts`); las bases las comprueban con la sesión.
 */
data class Permisos(val averias: String, val guardias: Boolean, val luminarias: Boolean, val medidores: Boolean) {
    val atiende get() = averias == ATENDER
    val veAverias get() = averias != NO

    companion object {
        const val ATENDER = "atender"
        const val VER = "ver"
        const val NO = "no"
        val TODO = Permisos(ATENDER, guardias = true, luminarias = true, medidores = true)
        val DEPARTAMENTOS = listOf("mantenimiento" to "Mantenimiento", "operaciones" to "Operaciones", "comercial" to "Comercial")
        const val SOLO_CONSULTA = "Puedes consultar averías, pero no atenderlas. Si lo necesitas, pídelo a tu jefatura."
        const val POR_CONFIRMAR = "Tu cuenta espera la aprobación de tu jefatura. Mientras tanto puedes consultar, pero no guardar trabajos."

        fun base(departamento: String?): Permisos = when (departamento) {
            "operaciones" -> Permisos(ATENDER, guardias = true, luminarias = false, medidores = false)
            "comercial" -> Permisos(VER, guardias = false, luminarias = false, medidores = true)
            else -> TODO
        }

        /** Los ajustes vacíos dejan lo del departamento. La jefatura puede todo. */
        fun de(rol: String?, departamento: String?, averias: String?, guardias: String?, luminarias: String?, medidores: String?): Permisos {
            if (Rol.esJefatura(rol)) return TODO
            val b = base(departamento)
            fun si(v: String?, d: Boolean) = if (v.isNullOrBlank()) d else v == "si"
            return Permisos(averias?.takeIf { it in setOf(ATENDER, VER, NO) } ?: b.averias, si(guardias, b.guardias), si(luminarias, b.luminarias), si(medidores, b.medidores))
        }
    }
}

fun UserEntity?.permisos(): Permisos = if (this == null) Permisos.TODO else Permisos.de(rol, departamento, permisoAverias, permisoGuardias, permisoLuminarias, permisoMedidores)
val UserEntity?.esperaAprobacion get() = this?.porConfirmar == true
