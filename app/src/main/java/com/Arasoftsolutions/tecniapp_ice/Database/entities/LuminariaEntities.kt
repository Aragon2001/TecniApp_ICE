package com.Arasoftsolutions.tecniapp_ice.Database.entities

import androidx.annotation.Keep
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.google.firebase.database.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
@Entity(
    tableName = "luminaria_reparacion",
    indices = [
        Index(value = ["vehiculoId"]),
        Index(value = ["estado"])
    ]
)
data class LuminariaReparacionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vehiculoId: Int,
    val localizacion: String,
    val cliente: String? = null,
    val contacto: String? = null,
    val observaciones: String? = null,
    val materialesJson: String? = null,
    val estado: String = LuminariaEstado.REPARADA.name,
    val ejecutorNombre: String = "",
    val ejecutorCedula: String? = null,
    val fechaRegistro: Long = System.currentTimeMillis(),
    val fechaCarga: Long = System.currentTimeMillis(),
    val fechaReparacion: Long? = null,
    /** Inicio de la reparación; [fechaReparacion] es el final. */
    val horaInicio: Long? = null,
    val tecnicosJson: String? = null,
    /** 0 en los reportes anteriores: la cantidad venía escrita en las observaciones. */
    @ColumnInfo(defaultValue = "0") val cantidad: Int = 0,
    val falla: String? = null,
    val creadoPor: String? = null,
    val creadoPorUid: String? = null,
    /** `FUNCIONABA` si estaba bien al llegar. */
    val resultado: String? = null,
    /** Por qué sigue pendiente después de una visita o de devolverla. */
    val motivo: String? = null,
    val motivoPor: String? = null,
    val motivoEn: Long? = null,
    val corregidoPor: String? = null,
    /** Agencia normalizada: un reporte puede no tener camión. */
    @ColumnInfo(defaultValue = "''") val agencia: String = "",
    /** La lámpara que quedó instalada, si se cambió (ver `LamparaInstalada`). */
    val instaladaJson: String? = null
)

enum class LuminariaEstado {
    PENDIENTE,
    REPARADA;

    companion object {
        fun fromRaw(raw: String?): LuminariaEstado {
            val cleaned = raw?.trim().orEmpty()
            return when {
                cleaned.equals(PENDIENTE.name, ignoreCase = true) -> PENDIENTE
                cleaned.equals(REPARADA.name, ignoreCase = true) -> REPARADA
                cleaned.startsWith("pend", ignoreCase = true) -> PENDIENTE
                cleaned.startsWith("repar", ignoreCase = true) -> REPARADA
                else -> REPARADA
            }
        }
    }
}
