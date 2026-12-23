package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

object LuminariaDeepLink {
    @Volatile
    var pendingLuminariaId: Long? = null

    fun consume(): Long? {
        val id = pendingLuminariaId
        pendingLuminariaId = null
        return id
    }
}
