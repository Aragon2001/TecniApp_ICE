package com.Arasoftsolutions.tecniapp_ice.session

import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.sync.RtdbNodeResolver
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona

/**
 * Qué puede hacer cada rol. Las mismas reglas están en la web (`logica/permisos.ts`) y en el servidor
 * (`functions/equipo.js`): un cambio va en los tres.
 */
enum class NombreRol(val clave: String, val texto: String, val detalle: String) {
    TECNICO("tecnico", "Técnico", "Atiende averías, luminarias y órdenes de su camión."),
    SUPERVISOR("supervisor", "Supervisión", "Asigna trabajo, revisa planillas y administra al personal de su subregión."),
    COORDINADOR("coordinador", "Coordinación", "Ve y asigna en todas las subregiones de su región. No atiende averías."),
    ADMINISTRADOR("administrador", "Administración", "Ve y modifica todo el sistema.")
}

data class Lugar(val rol: String?, val region: String?, val subregion: String?)

object Rol {
    /** Un rol escrito de otra forma en un registro viejo se entiende igual. */
    fun de(rol: String?): NombreRol = rol.orEmpty().let { r ->
        when {
            r.contains("admin", ignoreCase = true) -> NombreRol.ADMINISTRADOR
            r.contains("coord", ignoreCase = true) -> NombreRol.COORDINADOR
            r.contains("super", ignoreCase = true) -> NombreRol.SUPERVISOR
            else -> NombreRol.TECNICO
        }
    }

    fun esAdministrador(rol: String?): Boolean = de(rol) == NombreRol.ADMINISTRADOR
    fun esCoordinador(rol: String?): Boolean = de(rol) == NombreRol.COORDINADOR
    fun esJefatura(rol: String?): Boolean = de(rol) != NombreRol.TECNICO
    fun atiende(rol: String?): Boolean = !esCoordinador(rol)

    fun claveSubregion(v: String?): String = RtdbNodeResolver.normalizar(SubregionNormalizer.canonicalIdOrSelf(v.orEmpty())).orEmpty()

    /** Si el trabajo o la persona de ese lugar queda a su cargo. */
    fun alcanza(yo: Lugar, el: Lugar): Boolean = when (de(yo.rol)) {
        NombreRol.ADMINISTRADOR -> true
        NombreRol.COORDINADOR -> !yo.region.isNullOrBlank() && ReglasZona.region(yo.region) == ReglasZona.region(el.region)
        NombreRol.SUPERVISOR -> claveSubregion(yo.subregion).let { it.isNotEmpty() && it == claveSubregion(el.subregion) }
        NombreRol.TECNICO -> false
    }

    /** Nadie cambia a quien tiene su mismo rol o uno mayor, salvo administración. */
    fun administra(yo: Lugar, el: Lugar): Boolean = alcanza(yo, el) && (esAdministrador(yo.rol) || de(el.rol) < de(yo.rol))
    fun rolesQueDa(rol: String?): List<NombreRol> = NombreRol.values().filter { esAdministrador(rol) || it < de(rol) }
}

fun UserEntity.lugar() = Lugar(rol, regionNombre?.ifBlank { null } ?: region, subregionNombre?.ifBlank { null } ?: subregion)
