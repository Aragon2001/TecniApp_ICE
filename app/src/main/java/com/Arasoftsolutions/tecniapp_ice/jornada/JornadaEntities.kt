package com.Arasoftsolutions.tecniapp_ice.jornada

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TipoTramo { LABOR, AVERIA, LUMINARIA, PROGRAMACION, COLABORACION }

enum class EstadoPlanilla { ABIERTA, ENVIADA, APROBADA, DEVUELTA }

enum class EstadoColaboracion { PENDIENTE, COMPLETADA, RECHAZADA, CANCELADA }

/** Un rato de trabajo de una persona. [fin] nulo significa que sigue en curso. */
@Entity(tableName = "jornada_tramo", primaryKeys = ["uid", "id"], indices = [Index("uid", "dia")])
data class TramoEntity(
    val id: String,
    val uid: String,
    val dia: String,
    val inicio: Long,
    val fin: Long?,
    val tipo: String,
    val labor: String,
    val ordenSap: String? = null,
    val referencia: String? = null,
    val detalle: String? = null,
    val lugar: String? = null,
    val placa: String? = null,
    val participantesJson: String? = null,
    val kmInicio: Double? = null,
    val kmFin: Double? = null,
    /** Corregido a mano: la carga automática ya no lo sobrescribe. */
    val editado: Boolean = false,
    /** Se conserva la marca para que la carga automática no lo vuelva a crear. */
    val eliminado: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    /** Planilla 08: minutos de traslado antes de llegar al plantel y después de salir. */
    val trasladoAntes: Int? = null,
    val trasladoDespues: Int? = null,
    /** Qué se hizo en una labor, en JSON (`TrabajoLabor`). */
    val trabajoJson: String? = null
) {
    /** [contrato]: el de la persona; sin él se cuenta solo el tiempo efectivo. */
    fun intervalo(ahora: Long, contrato: Contrato? = null): Intervalo =
        // Algo abierto desde hace más de un día quedó olvidado: no suma horas hasta corregirlo.
        Intervalo(inicio, fin ?: ahora.takeIf { it - inicio in 0..86_400_000L } ?: inicio, tipo == TipoTramo.AVERIA.name || tipo == TipoTramo.COLABORACION.name, contrato, trasladoAntes ?: 0, trasladoDespues ?: 0)
}

@Entity(tableName = "jornada_planilla", primaryKeys = ["uid", "dia"])
data class PlanillaDiaEntity(
    val uid: String,
    val dia: String,
    val estado: String = EstadoPlanilla.ABIERTA.name,
    val firma: String? = null,
    val comentario: String? = null,
    val revisadoPor: String? = null,
    val revisadoEn: Long? = null,
    val pendiente: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

/** Trabajo en que participó otra cuadrilla. La invitada completa sus propios datos. */
@Entity(tableName = "jornada_colaboracion", indices = [Index("referencia"), Index("placaDestino")])
data class ColaboracionEntity(
    @PrimaryKey val id: String,
    val tipo: String,
    val referencia: String,
    val titulo: String,
    val lugar: String? = null,
    val placaOrigen: String,
    val placaDestino: String,
    val origenUid: String,
    val origenNombre: String,
    val inicio: Long,
    val fin: Long? = null,
    val pideKm: Boolean = true,
    val pideMateriales: Boolean = true,
    val estado: String = EstadoColaboracion.PENDIENTE.name,
    val respInicio: Long? = null,
    val respFin: Long? = null,
    val respKmInicio: Double? = null,
    val respKmFin: Double? = null,
    val respTecnicosJson: String? = null,
    val respMaterialesJson: String? = null,
    val respDetalle: String? = null,
    val respNombre: String? = null,
    /** La respuesta ya se sumó al caso de la cuadrilla que invitó. */
    val aplicada: Boolean = false,
    val pendiente: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "jornada_labor", indices = [Index("nombre")])
data class LaborEntity(
    @PrimaryKey val id: String,
    val nombre: String,
    val categoria: String = "",
    val ordenSap: String? = null,
    val agencia: String? = null,
    val ultimoUso: Long = 0,
    /** Códigos separados por coma; vacío si la orden sirve en todos. */
    val circuito: String? = null
)

/** Parámetros y guardias, en JSON: son pocos y se leen siempre enteros. */
@Entity(tableName = "jornada_config")
data class ConfigJornadaEntity(@PrimaryKey val clave: String, val json: String, val pendiente: Boolean = false)
