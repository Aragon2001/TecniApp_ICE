// Database/entities/UserEntity.kt
package com.Arasoftsolutions.tecniapp_ice.Database.entities

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.google.firebase.database.IgnoreExtraProperties
import com.google.firebase.database.PropertyName

@Keep
@IgnoreExtraProperties
@Entity(
    tableName = "usuarios",
    indices = [
        Index(value = ["email_lower"]),
        Index(value = ["cedula"]),
        Index(value = ["telefono"])
    ]
)
data class UserEntity(
    @PrimaryKey var uid: String = "",
    var email: String? = null,
    var email_lower: String? = null,
    var nombre: String? = null,
    var apellidos: String? = null,
    @get:PropertyName("primer_apellido") @set:PropertyName("primer_apellido")
    var primerApellido: String? = null,
    @get:PropertyName("segundo_apellido") @set:PropertyName("segundo_apellido")
    var segundoApellido: String? = null,
    var cedula: String? = null,
    var region: String? = null,
    @get:PropertyName("region_nombre") @set:PropertyName("region_nombre")
    var regionNombre: String? = null,
    var subregion: String? = null,
    @get:PropertyName("subregion_nombre") @set:PropertyName("subregion_nombre")
    var subregionNombre: String? = null,
    @get:PropertyName("agencia_id") @set:PropertyName("agencia_id")
    var agenciaId: String? = null,
    var agencia: String? = null,
    var placaVehiculo: String? = null,
    var telefono: String? = null,
    // DEPRECADO: no debe usarse ni persistirse. La autenticación se gestiona
    // exclusivamente con Firebase Auth. Se mantiene solo para compatibilidad de esquema Room;
    // eliminar en una migración v32 dedicada. Siempre debe valer null.
    @Deprecated("No persistir contraseñas en texto plano; usar Firebase Auth")
    var password: String? = null,
    var fotoUrl: String? = null,
    var rol: String? = null,
    /** Contratación y trabajo; los lleva la jefatura. */
    var planilla: String? = null,
    var puesto: String? = null,
    @get:PropertyName("centro_gestor") @set:PropertyName("centro_gestor")
    var centroGestor: String? = null,
    /** Departamento y lo que la jefatura cambió para esta persona; vacío, lo del departamento. Ver `session/Permisos.kt`. */
    var departamento: String? = null,
    @get:PropertyName("permiso_averias") @set:PropertyName("permiso_averias")
    var permisoAverias: String? = null,
    @get:PropertyName("permiso_guardias") @set:PropertyName("permiso_guardias")
    var permisoGuardias: String? = null,
    @get:PropertyName("permiso_luminarias") @set:PropertyName("permiso_luminarias")
    var permisoLuminarias: String? = null,
    @get:PropertyName("permiso_medidores") @set:PropertyName("permiso_medidores")
    var permisoMedidores: String? = null,
    /** Se registró por su cuenta y su jefatura todavía no la aprueba. */
    var porConfirmar: Boolean? = null
) {
    constructor() : this(
        uid = "",
        email = null,
        email_lower = null,
        nombre = null,
        apellidos = null,
        primerApellido = null,
        segundoApellido = null,
        cedula = null,
        region = null,
        regionNombre = null,
        subregion = null,
        subregionNombre = null,
        agenciaId = null,
        agencia = null,
        placaVehiculo = null,
        telefono = null,
        password = null,
        fotoUrl = null,
        rol = null,
        planilla = null,
        puesto = null,
        centroGestor = null
    )
}

val UserEntity.apellidosCompletos: String?
    get() {
        val partes = listOfNotNull(
            primerApellido?.takeIf { it.isNotBlank() },
            segundoApellido?.takeIf { it.isNotBlank() }
        )
        val combinados = partes.joinToString(" ").trim()
        return when {
            combinados.isNotEmpty() -> combinados
            else -> apellidos?.takeIf { it.isNotBlank() }
        }
    }
