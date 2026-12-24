package com.Arasoftsolutions.tecniapp_ice.session

/** Interpretación única del campo `rol`. Las funciones de Firebase usan el mismo criterio (`rolPlanilla`). */
object Rol {
    fun esAdministrador(rol: String?): Boolean = rol.orEmpty().contains("admin", ignoreCase = true)

    fun esJefatura(rol: String?): Boolean =
        esAdministrador(rol) || rol.orEmpty().contains("super", ignoreCase = true)
}
