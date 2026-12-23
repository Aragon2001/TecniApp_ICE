package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity

fun shouldNotifyForAgency(averia: AveriaEntity, filters: Set<String>): Boolean {
    if (filters.isEmpty()) return true
    val candidatos = listOfNotNull(
        averia.agencia,
        averia.nombreAgencia,
        averia.agenciaTag
    ).map { normalizeAveriaText(it) }
    if (candidatos.isEmpty()) return false
    return candidatos.any { agency ->
        filters.any { filter -> agency.contains(filter) || filter.contains(agency) }
    }
}