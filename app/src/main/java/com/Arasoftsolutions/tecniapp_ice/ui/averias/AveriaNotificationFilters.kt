package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity

/** Si alguna de esas agencias (normalizadas) la atiende. [atienden] puede venir ya calculado en el aviso. */
fun shouldNotifyForAgency(averia: AveriaEntity, filters: Set<String>, atienden: List<String> = ZonasAtencion.atienden(averia)): Boolean {
    if (filters.isEmpty()) return true
    return atienden.map { normalizeAveriaText(it) }.any { agencia -> agencia.isNotEmpty() && filters.any { it.isNotEmpty() && (it in agencia || agencia in it) } }
}
