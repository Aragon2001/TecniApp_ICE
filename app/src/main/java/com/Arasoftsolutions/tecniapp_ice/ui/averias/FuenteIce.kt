package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.Normalizer
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Las averías tal como las publica el ICE, pedidas por el propio teléfono al abrir la lista o al bajarla. No pasa por
 * Firebase ni escribe en él: solo adelanta lo que el servidor también traerá. La web hace lo mismo en `logica/fuenteIce.ts`.
 */
object FuenteIce {
    private const val URL = "https://agenciaelectricidad.cn.ice.go.cr/api/AveriasAranda/"
    /** Bajar la lista varias veces seguidas no repite la consulta. */
    private const val PAUSA_MS = 15_000L
    private val cliente by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }
    @Volatile private var pedida = 0L

    /** Nulo si se acaba de consultar. Lanza [IOException] si el ICE no responde. */
    fun leer(ahora: Long = System.currentTimeMillis()): List<AveriaEntity>? {
        if (ahora - pedida in 0 until PAUSA_MS) return null
        cliente.newCall(Request.Builder().url(URL).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("El servicio del ICE respondió ${r.code}.")
            val casos = casos(r.body?.string().orEmpty())
            pedida = ahora
            return casos
        }
    }

    internal fun casos(texto: String): List<AveriaEntity> {
        val raiz = texto.trim()
        val lista = if (raiz.startsWith("[")) JSONArray(raiz) else JSONObject(raiz).let { o ->
            listOf("respuesta", "data", "items", "averias", "Averias").firstNotNullOfOrNull { o.optJSONArray(it) } ?: JSONArray()
        }
        return (0 until lista.length()).mapNotNull { i -> lista.optJSONObject(i)?.let(::caso) }
    }

    private fun caso(o: JSONObject): AveriaEntity? {
        fun t(campo: String) = if (o.isNull(campo)) "" else o.optString(campo).trim()
        val id = t("noCaso").takeIf { it.isNotEmpty() && it.none { c -> c in ".#$[]/" } } ?: return null
        val crudo = t("estado")
        val cerrada = estadoDe(crudo) == "RESUELTA"
        return AveriaEntity(
            caseId = id, region = t("region"), agencia = t("agencia"), nombreAgencia = t("nombreAgencia").ifEmpty { t("agencia") }, nise = t("nise"),
            clientesAfectados = t("clientesAfectados"), lat = t("latitud").toDoubleOrNull(), lng = t("longitud").toDoubleOrNull(),
            fechaInicioMillis = millis(t("fechaInicio")) ?: 0L, estado = if (cerrada) "Resuelta" else "Pendiente",
            estadoClor = if (cerrada) "RESUELTA" else "PENDIENTE", observacionesClor = t("observaciones"), causaClor = t("causa"),
            estadoIce = crudo, salidaIceMillis = millis(t("manualSalidaVehiculo")), cierreIceMillis = millis(t("horaCierreInterrupcion")),
            // Cero: en cuanto el servidor la publique, la suya manda.
            isSynced = true, lastUpdated = 0L
        )
    }

    private fun estadoDe(v: String) =
        if (Normalizer.normalize(v, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").uppercase() in setOf("RESUELTO", "RESUELTA", "SOLUCIONADO")) "RESUELTA" else "PENDIENTE"

    private val DIA_MES = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4})[ T](\\d{1,2}):(\\d{2})")
    private val ISO = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})[ T](\\d{1,2}):(\\d{2})")

    /** El ICE escribe las fechas de varias maneras, siempre en hora de Costa Rica. */
    internal fun millis(v: String): Long? {
        val n = DIA_MES.find(v)?.groupValues?.drop(1)?.map { it.toInt() }?.let { listOf(it[2], it[1], it[0], it[3], it[4]) }
            ?: ISO.find(v)?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
        return runCatching { LocalDateTime.of(n[0], n[1], n[2], n[3], n[4]).atZone(ZONA_CR).toInstant().toEpochMilli() }.getOrNull()
    }

    /**
     * Lo que aporta el ICE a un caso que ya está en el teléfono, o nulo si no cambia nada. Lo del técnico no se toca, y
     * el momento del último cambio tampoco: ese lo pone el servidor.
     */
    internal fun unir(local: AveriaEntity, ice: AveriaEntity): AveriaEntity? {
        // Lo que resolvió un técnico sigue siendo suyo aunque el ICE lo cierre después.
        val delTecnico = local.estado.trim().lowercase() in setOf("resuelta", "anulada") && local.estadoClor?.trim()?.uppercase() != "RESUELTA"
        val cerrada = ice.estadoClor == "RESUELTA"
        fun dato(nuevo: String?, viejo: String?) = nuevo?.takeIf { it.isNotBlank() } ?: viejo
        val unida = local.copy(
            estadoIce = dato(ice.estadoIce, local.estadoIce), salidaIceMillis = ice.salidaIceMillis ?: local.salidaIceMillis,
            cierreIceMillis = ice.cierreIceMillis ?: local.cierreIceMillis, clientesAfectados = dato(ice.clientesAfectados, local.clientesAfectados),
            estadoClor = if (delTecnico) local.estadoClor else ice.estadoClor,
            observacionesClor = if (delTecnico) local.observacionesClor else dato(ice.observacionesClor, local.observacionesClor),
            causaClor = if (delTecnico) local.causaClor else dato(ice.causaClor, local.causaClor),
            // Lo que alguien tiene en sus manos sin subir no se cierra por debajo.
            estado = if (cerrada && !delTecnico && local.isSynced) "Resuelta" else local.estado
        )
        return unida.takeIf { it != local }
    }

    /** Se dice cuándo empezó la más reciente si ya es raro: en el país entran varias averías por hora. */
    fun texto(consultado: Long, ultima: Long?): String = "Consultado al ICE a las ${hora(consultado)}." +
        ultima?.takeIf { consultado - it > ATRASO_MS }?.let { " La avería más reciente que publica es de las ${hora(it)}." }.orEmpty()

    private fun hora(ms: Long) = horaTexto(ms.minutoDelDia())
    private const val ATRASO_MS = 45 * 60_000L
}
