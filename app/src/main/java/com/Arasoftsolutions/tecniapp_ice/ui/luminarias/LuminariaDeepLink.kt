package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

object LuminariaDeepLink {
    @Volatile
    var pendingLuminariaId: Long? = null

    /** «Reportar lámpara» desde el mapa: la localización del poste para un reporte nuevo. */
    @Volatile
    var nuevaEn: String? = null

    fun consumirNueva(): String? = nuevaEn.also { nuevaEn = null }

    fun consume(): Long? {
        val id = pendingLuminariaId
        pendingLuminariaId = null
        return id
    }
}
