package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import java.io.Serializable

/**
 * Representación de una avería lista para mostrarse en la UI.
 */
data class AveriaUI(
    val id: String,
    val descripcion: String,
    val fechaMillis: Long,
    val causa: String,
    val estado: String,
    val tecnico: String,
    val tecnicoUid: String?,
    val atendidoPor: String,
    val atendidoPorUid: String?,
    val observaciones: String,
    val nise: String,
    val agencia: String,
    val region: String,
    val zonaTag: String?,
    val lat: Double,
    val lng: Double,
    val vehiculo: String?,
    val materialesResumen: String,
    val materialesDetalle: List<MaterialUso>,
    val horaAtencionInicio: Long?,
    val horaAtencionFinal: Long?,
    val horaLlegada: Long?,
    val kilometrajeInicio: Double?,
    val kilometrajeLlegada: Double?,
    val kilometrajeFinal: Double?,
    val horaInicio: Long?,
    val horaFinal: Long?,
    val cliente: String?,
    val localizacion: String?,
    val direccion: String?,
    val tecnicosAtendieron: List<TecnicoAtencion>,
    val tipoAfectacion: TipoAfectacion,
    val numeroMedidor: String?,
    val medidorCalle: String?,
    val medidorPueblo: String?,
    val medidorMetros: String?,
    val medidorPoste: String?,
    val estadoClor: String?,
    val causaClor: String?,
    val observacionesClor: String?,
    val evidencias: List<EvidenciaFoto>,
    val numeroIce: String? = null,
    /** La registró un técnico, no llegó del ICE. */
    val manual: Boolean = false,
    val registradaPor: String? = null,
    /** De Aranda: el estado que escribe el ICE y sus horas. */
    val estadoIce: String = "",
    val salidaIce: Long? = null,
    /** Cuándo volvió el servicio según el ICE. */
    val cierreIce: Long? = null,
    /** De la red eléctrica. */
    val red: Red = Red(),
    /** Si al atenderla se instaló otro medidor. */
    val cambio: CambioMedidorData? = null,
    val pueblo: String = "",
    val cerca: Cerca? = null,
    val clientes: String = "",
    /** Agencias que la ven a esta hora. */
    val atienden: List<String> = emptyList(),
    val restablecidoMillis: Long? = null,
    val kilometrajeRestablecido: Double? = null,
    val causaTipo: String = "",
    val proteccion: String = "",
    val danos: List<Dano> = emptyList(),
    val reporte: ReporteSupervisor? = null,
    val vinculadaA: String = "",
    val union: Union? = null,
    val emergencia: String = ""
) : Serializable {

    val seccion: String get() = red.s
    val circuito: String get() = red.c
    val numero: String get() = numeroIce?.trim().orEmpty().ifEmpty { id }

    fun ownerUidFor(estado: Estado): String? {
        return when (estado) {
            Estado.EN_ATENCION, Estado.RESUELTA -> atendidoPorUid ?: tecnicoUid
            else -> tecnicoUid
        }
    }

    fun resolvedAtendidoDisplay(emptyValue: String): String {
        if (atendidoPor.isNotBlank()) return atendidoPor
        val tecnicos = resolvedTechniciansDisplay()
        return if (tecnicos.isNotEmpty()) tecnicos.joinToString(", ") else emptyValue
    }

    fun resolvedAtendidoLines(emptyValue: String): List<String> {
        if (atendidoPor.isNotBlank()) return listOf(atendidoPor)
        val tecnicos = resolvedTechniciansDisplay()
        return if (tecnicos.isNotEmpty()) tecnicos else listOf(emptyValue)
    }

    fun resolvedTechniciansDisplay(): List<String> = tecnicosAtendieron
        .mapNotNull { tecnico ->
            val nombre = tecnico.nombre.trim()
            val cedula = tecnico.cedula?.trim().orEmpty()
            when {
                nombre.isNotBlank() && cedula.isNotBlank() -> "$nombre ($cedula)"
                nombre.isNotBlank() -> nombre
                cedula.isNotBlank() -> cedula
                else -> null
            }
        }
}

/** Sin elegir todavía: si el ICE reporta un solo cliente, es de ese cliente. */
fun AveriaEntity.afectacion(): TipoAfectacion = if (tipoAfectacion.isNullOrBlank() && clientesAfectados?.trim() == "1") TipoAfectacion.CLIENTE else TipoAfectacion.fromRaw(tipoAfectacion)

/** [senas]: las recién calculadas; sin ellas, las guardadas. */
fun AveriaEntity.aUi(senas: String? = null): AveriaUI {
    val materiales = MaterialesSerializer.fromJson(materialesDetalleJson)
    return AveriaUI(
        id = caseId, descripcion = "Avería #$numero", fechaMillis = fechaInicioMillis, causa = causa?.trim().orEmpty(), estado = estado,
        tecnico = tecnicoAsignadoNombre.orEmpty(), tecnicoUid = tecnicoAsignadoUid, atendidoPor = atendidoPorNombre.orEmpty(), atendidoPorUid = atendidoPorUid,
        observaciones = observaciones?.trim().orEmpty(), nise = nise.orEmpty(), agencia = nombreAgencia ?: agencia.orEmpty(), region = region.orEmpty(), zonaTag = agenciaTag,
        lat = lat ?: 0.0, lng = lng ?: 0.0, vehiculo = vehiculoAsignado, materialesResumen = materialesTexto ?: MaterialesSerializer.toSummary(materiales), materialesDetalle = materiales,
        horaAtencionInicio = atencionHoraInicioMillis, horaAtencionFinal = atencionHoraFinalMillis, horaLlegada = horaLlegadaMillis,
        kilometrajeInicio = kilometrajeInicio, kilometrajeLlegada = kilometrajeLlegada, kilometrajeFinal = kilometrajeFinal, horaInicio = horaInicioMillis, horaFinal = horaFinalMillis,
        cliente = cliente?.trim(), localizacion = localizacionEfectiva(), direccion = deRed("d").takeIf { it.isNotEmpty() && registradaPorUid.isNullOrBlank() } ?: senas ?: direccion?.trim(),
        tecnicosAtendieron = TecnicosSerializer.fromJson(tecnicosAtendieronJson),
        tipoAfectacion = afectacion(),
        numeroMedidor = numeroMedidor?.trim(), medidorCalle = medidorCalle?.trim(), medidorPueblo = medidorPueblo?.trim(), medidorMetros = medidorMetros?.trim(), medidorPoste = medidorPoste?.trim(),
        causaClor = causaClor?.trim(), estadoClor = estadoClor?.trim(), observacionesClor = observacionesClor?.trim(), evidencias = EvidenciasSerializer.fromJson(evidenciasJson),
        numeroIce = numeroIce, manual = !registradaPorUid.isNullOrBlank(), registradaPor = registradaPor,
        estadoIce = estadoIce.orEmpty(), salidaIce = salidaIceMillis?.takeIf { it > 0 }, cierreIce = cierreIceMillis?.takeIf { it > 0 }, red = FichaServicio.red(redJson),
        cambio = CambioMedidorSerializer.fromJson(cambioMedidorJson),
        pueblo = puebloEfectivo(), cerca = if (localizacionEfectiva().isEmpty()) leerCerca(cercaJson) else null, clientes = clientesAfectados.orEmpty().trim(), atienden = ZonasAtencion.atienden(this),
        restablecidoMillis = restablecidoMillis?.takeIf { it > 0 }, kilometrajeRestablecido = kilometrajeRestablecido, causaTipo = causaTipo.orEmpty(), proteccion = proteccion.orEmpty(),
        danos = CatalogoTrabajo.leerDanos(danosJson), reporte = CatalogoTrabajo.leerReporte(reporteSupervisorJson), vinculadaA = vinculadaA.orEmpty(), union = Union.leer(unionJson), emergencia = emergencia.orEmpty()
    )
}

/** Hora en que volvió el servicio: la que anotó el técnico y, si no, la del ICE. Misma regla en la web (`verRestablecido`). */
fun AveriaUI.restablecido(context: android.content.Context, formato: (Long) -> String): String = when {
    restablecidoMillis != null -> formato(restablecidoMillis)
    cierreIce != null -> formato(cierreIce)
    Estado.fromLabel(estado) == Estado.RESUELTA || estadoClor.equals("RESUELTA", true) -> context.getString(com.Arasoftsolutions.tecniapp_ice.R.string.averia_restablecido_sin_hora)
    Estado.fromLabel(estado) == Estado.ANULADA -> "—"
    else -> context.getString(com.Arasoftsolutions.tecniapp_ice.R.string.averia_sin_restablecer)
}
