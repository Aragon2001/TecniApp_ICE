package com.Arasoftsolutions.tecniapp_ice.ui.programacion

object ProgramacionDeepLink {
    @Volatile
    var pendingProgramacionId: String? = null

    fun consume(): String? {
        val id = pendingProgramacionId
        pendingProgramacionId = null
        return id
    }
}
