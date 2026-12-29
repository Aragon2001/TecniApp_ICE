package com.Arasoftsolutions.tecniapp_ice.Database.entities

import androidx.annotation.Keep
import androidx.room.*
import com.google.firebase.database.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
@Entity(
    tableName = "averias",
    indices = [
        Index(value = ["caseId"], unique = true),
        Index(value = ["estado"]),
        Index(value = ["agenciaTag"]),
        Index(value = ["fechaInicioMillis"])
    ]
)
data class AveriaEntity(
    @PrimaryKey val caseId: String = "",
    val region: String? = null,
    val provincia: Int? = null,
    val agencia: String? = null,
    val nombreAgencia: String? = null,
    val nise: String? = null,
    val causa: String? = null,
    val observaciones: String? = null,
    val estado: String = "",
    val idEstadoAve: Int? = null,
    val idEstadoAranda: Int? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val clientesAfectados: String? = null,
    val fechaInicioMillis: Long = 0L,
    val horaInicioMillis: Long? = null,
    val horaFinalMillis: Long? = null,
    val atencionHoraInicioMillis: Long? = null,
    val atencionHoraFinalMillis: Long? = null,
    val horaLlegadaMillis: Long? = null,
    val kilometrajeInicio: Double? = null,
    val kilometrajeLlegada: Double? = null,
    val kilometrajeFinal: Double? = null,
    val agenciaTag: String = "",
    val vehiculoAsignado: String? = null,
    val tecnicoAsignadoUid: String? = null,
    val tecnicoAsignadoNombre: String? = null,
    val atendidoPorUid: String? = null,
    val atendidoPorNombre: String? = null,
    val materialesTexto: String? = null,

    val materialesDetalleJson: String? = null, // campo nuevo unificado
    val tecnicosAtendieronJson: String? = null,

    val cliente: String? = null,
    val localizacion: String? = null,
    val direccion: String? = null,
    val tipoAfectacion: String? = null,
    val numeroMedidor: String? = null,
    val medidorCalle: String? = null,
    val medidorPueblo: String? = null,
    val medidorMetros: String? = null,
    val medidorPoste: String? = null,
    val isSynced: Boolean = true,
    val lastUpdated: Long = 0L,
    val estadoClor: String? = null,
    val causaClor: String? = null,
    val observacionesClor: String? = null,
    val evidenciasJson: String? = null,
    val cambioMedidorJson: String? = null,

    /** Solo en las que registró un técnico: el número oficial (cuando se conoce) y quién la registró. */
    val numeroIce: String? = null,
    val registradaPorUid: String? = null,
    val registradaPor: String? = null,
    val creadaEn: Long? = null,
    /** El servidor todavía no tiene el reporte: al subirlo van también los datos con que se creó. */
    @ColumnInfo(defaultValue = "0") val porCrear: Boolean = false,

    /** De Aranda: el estado tal como lo escribe el ICE, la salida del vehículo y el cierre. Solo los escribe el servidor. */
    val estadoIce: String? = null,
    val salidaIceMillis: Long? = null,
    val cierreIceMillis: Long? = null,
    /** El servicio en la red eléctrica, según su NISE (ver `deRed`). */
    val redJson: String? = null,

    /** Cuando el técnico devolvió el servicio y el kilometraje en ese momento; el cierre puede ser después. */
    val restablecidoMillis: Long? = null,
    val kilometrajeRestablecido: Double? = null,
    /** Lo que se cambió en la red, según el catálogo (ver `Danos.kt`). */
    val danosJson: String? = null,
    /** El primer caso de la misma falla (ver `Fallas`); nulo en ese primero. */
    val vinculadaA: String? = null,
    /** Lo que el técnico le pide a la jefatura (ver `ReporteSupervisor`). */
    val reporteSupervisorJson: String? = null,
    /** Causa y protección según el catálogo; `causa` conserva el detalle escrito. */
    val causaTipo: String? = null,
    val proteccion: String? = null,
    /** El motivo, si se atendió con un permiso de emergencia. */
    val emergencia: String? = null,
    /** La calle más cercana a su punto (ver `leerCerca`). Solo la escribe el servidor. */
    val cercaJson: String? = null,
    /** Quién la unió a otra, cuándo y por qué (ver `Union`). */
    val unionJson: String? = null
) {
    constructor() : this(
        caseId = "",
        region = null,
        provincia = null,
        agencia = null,
        nombreAgencia = null,
        nise = null,
        causa = null,
        observaciones = null,
        estado = "",
        idEstadoAve = null,
        idEstadoAranda = null,
        lat = null,
        lng = null,
        clientesAfectados = null,
        fechaInicioMillis = 0L,
        horaInicioMillis = null,
        horaFinalMillis = null,
        atencionHoraInicioMillis = null,
        atencionHoraFinalMillis = null,
        horaLlegadaMillis = null,
        kilometrajeInicio = null,
        kilometrajeLlegada = null,
        kilometrajeFinal = null,
        agenciaTag = "",
        vehiculoAsignado = null,
        tecnicoAsignadoUid = null,
        tecnicoAsignadoNombre = null,
        atendidoPorUid = null,
        atendidoPorNombre = null,
        materialesTexto = null,

        materialesDetalleJson = null, // también en constructor vacío

        tecnicosAtendieronJson = null,
        cliente = null,
        localizacion = null,
        direccion = null,
        tipoAfectacion = null,
        numeroMedidor = null,
        medidorCalle = null,
        medidorPueblo = null,
        medidorMetros = null,
        medidorPoste = null,
        isSynced = true,
        estadoClor = null,
        causaClor= null,
        observacionesClor = null,
        evidenciasJson = null,
        cambioMedidorJson = null,
        lastUpdated = 0L
    )
}

/** El número que se muestra: el del ICE o, si aún no lo tiene, el provisional. */
val AveriaEntity.numero: String get() = numeroIce?.trim().orEmpty().ifEmpty { caseId }
