package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Rol

/** Si alguna de esas agencias (normalizadas) la atiende. [atienden] puede venir ya calculado en el aviso. */
fun shouldNotifyForAgency(averia: AveriaEntity, filters: Set<String>, atienden: List<String> = ZonasAtencion.atienden(averia)): Boolean {
    if (filters.isEmpty()) return true
    return atienden.map { normalizeAveriaText(it) }.any { agencia -> agencia.isNotEmpty() && filters.any { it.isNotEmpty() && (it in agencia || agencia in it) } }
}

/** La agencia de su perfil, como la usa [shouldNotifyForAgency]. Sin agencia, vacío: todas las de su región. */
fun agenciaDe(user: UserEntity?): Set<String> =
    setOfNotNull(normalizeAveriaText(user?.agencia?.ifBlank { null } ?: user?.agenciaId).ifEmpty { null })

/** La agencia cuyos pueblos ve en Inicio y en el mapa. Coordinación y administración ven toda la región. Igual que `agenciaQueVe` en la web. */
fun agenciaQueVe(user: UserEntity?): Set<String> =
    if (Rol.de(user?.rol) in setOf(NombreRol.COORDINADOR, NombreRol.ADMINISTRADOR)) emptySet() else agenciaDe(user)
