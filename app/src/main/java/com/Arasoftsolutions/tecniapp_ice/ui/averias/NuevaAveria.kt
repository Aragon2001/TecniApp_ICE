package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.HorasDeCaso
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.LocalizacionUtils
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

data class DatosNuevaAveria(
    val cliente: Boolean = false, val agencia: String = "", val medidor: String = "", val nombreCliente: String = "", val nise: String = "",
    val localizacion: String = "", val direccion: String = "", val lat: Double? = null, val lng: Double? = null, val clientes: String = "",
    val descripcion: String = "", val minuto: Int = 0, val numeroIce: String = ""
)

enum class CampoNueva { NUMERO, MEDIDOR, LOCALIZACION, AGENCIA }

/** Una avería que registra el técnico. Las mismas reglas están en la web (`src/logica/nuevaAveria.ts`): cambiar las dos a la vez. */
object NuevaAveria {
    private const val LETRAS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private val CR = ZoneId.of("America/Costa_Rica")
    private val NUMERO = Regex("[A-Za-z0-9-]{3,30}")

    /** Número propio mientras el ICE no dé el suyo: mes y día de Costa Rica y cuatro letras o números al azar. */
    fun numeroProvisional(ahora: Long, azar: () -> Int = { Random.nextInt(LETRAS.length) }): String =
        "TA-" + DateTimeFormatter.ofPattern("MMdd", Locale.ROOT).format(Instant.ofEpochMilli(ahora).atZone(CR)) +
            "-" + String(CharArray(4) { LETRAS[azar()] })

    /** El reporte ya ocurrió: una hora que todavía no llega es de ayer. */
    fun horaDelReporte(minuto: Int, ahora: Long): Long = HorasDeCaso.inicio(minuto, null, ahora, CR)

    fun esDeAyer(minuto: Int, ahora: Long): Boolean =
        Instant.ofEpochMilli(horaDelReporte(minuto, ahora)).atZone(CR).toLocalDate() < Instant.ofEpochMilli(ahora).atZone(CR).toLocalDate()

    fun revisarNumeroIce(v: String): String? =
        if (v.isBlank() || NUMERO.matches(v.trim())) null else "El número solo lleva letras, números y guiones."

    /** Se inicia con el número de Aranda y el medidor o la localización; lo demás es para completar. */
    fun validar(d: DatosNuevaAveria, yaExiste: Boolean): Pair<CampoNueva, String>? {
        if (d.numeroIce.isBlank()) return CampoNueva.NUMERO to "Escribe el número de Aranda."
        revisarNumeroIce(d.numeroIce)?.let { return CampoNueva.NUMERO to it }
        if (yaExiste) return CampoNueva.NUMERO to "Esa avería ya está en la lista."
        if (d.localizacion.isNotBlank()) {
            LocalizacionUtils.validarYNormalizar(d.localizacion).exceptionOrNull()?.let { return CampoNueva.LOCALIZACION to it.message.orEmpty() }
        } else if (d.medidor.isBlank()) return CampoNueva.MEDIDOR to "Escribe el medidor o la localización."
        if (d.agencia.isBlank()) return CampoNueva.AGENCIA to "Elige la agencia."
        return null
    }

    fun crear(d: DatosNuevaAveria, uid: String, nombre: String, placa: String?, region: String, atender: Boolean, ahora: Long): AveriaEntity {
        fun n(v: String?) = v?.trim()?.ifEmpty { null }
        val base = AveriaEntity(
            caseId = numeroProvisional(ahora), estado = "Pendiente", idEstadoAve = 1, region = region, agencia = d.agencia, nombreAgencia = d.agencia, agenciaTag = etiqueta(d.agencia),
            nise = n(d.nise), clientesAfectados = n(d.clientes), observacionesClor = n(d.descripcion), lat = d.lat, lng = d.lng,
            fechaInicioMillis = horaDelReporte(d.minuto, ahora), tipoAfectacion = if (d.cliente) TipoAfectacion.CLIENTE.name else TipoAfectacion.SECTOR.name,
            cliente = if (d.cliente) n(d.nombreCliente) else null, numeroMedidor = if (d.cliente) n(d.medidor) else null,
            localizacion = LocalizacionUtils.validarYNormalizar(d.localizacion).getOrNull(), direccion = n(d.direccion), numeroIce = n(d.numeroIce),
            registradaPorUid = uid, registradaPor = nombre, creadaEn = ahora, porCrear = true, lastUpdated = ahora, isSynced = false
        )
        // Quien la atiende de una vez se la queda: así no se avisa a los demás de algo que ya tiene cuadrilla.
        return if (!atender) base
        else base.copy(estado = "Asignada", idEstadoAve = 2, tecnicoAsignadoUid = uid, tecnicoAsignadoNombre = nombre, vehiculoAsignado = n(placa), horaInicioMillis = ahora)
    }

    private fun etiqueta(v: String): String = Normalizer.normalize(v.trim().uppercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("[\u0300-\u036f]"), "").replace(Regex("[^A-Z0-9]+"), "_").trim('_')
}
