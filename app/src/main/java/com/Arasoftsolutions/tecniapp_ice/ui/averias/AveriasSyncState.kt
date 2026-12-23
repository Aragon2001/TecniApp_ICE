package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import android.content.SharedPreferences

/**
 * Hasta dónde llegó la descarga de averías en este teléfono.
 *
 * Antes se deducía de `max(lastUpdated)` en Room. Un push que llegara antes de la primera
 * sincronización dejaba ese máximo en "ahora": la región nunca se descargaba completa. Lo mismo
 * pasaba al cambiar de región, y un teléfono con el reloj adelantado ocultaba cambios a los demás.
 */
internal object AveriasSyncState {

    private const val PREFS = "averias_sync_state"
    private const val KEY_REGION = "region"
    private const val KEY_WATERMARK = "watermark"
    private const val KEY_AGENCIAS = "agencias_extra"

    /** Pasado este tiempo, bajar la región es más barato que el historial nacional de cambios. */
    private const val MAX_DELTA_MS = 7 * 24 * 60 * 60_000L

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** Marca desde la que pedir cambios, o `null` si hay que descargar la región completa. */
    fun watermark(region: String, ahora: Long = System.currentTimeMillis()): Long? {
        val p = prefs ?: return null
        if (p.getString(KEY_REGION, null) != region) return null
        return p.getLong(KEY_WATERMARK, 0L).takeIf { deltaUtil(it, ahora) }
    }

    internal fun deltaUtil(watermark: Long, ahora: Long): Boolean =
        watermark > 0L && ahora - watermark in 0..MAX_DELTA_MS

    fun guardar(region: String, watermark: Long) {
        prefs?.edit()?.putString(KEY_REGION, region)?.putLong(KEY_WATERMARK, watermark)?.apply()
    }

    fun sinRegistro(): Boolean = prefs?.contains(KEY_REGION) != true

    @Synchronized
    fun agenciasDescargadas(): Set<String> = prefs?.getStringSet(KEY_AGENCIAS, null)?.toSet().orEmpty()

    @Synchronized
    fun marcarAgencia(tag: String, descargada: Boolean) {
        val actuales = agenciasDescargadas()
        val nuevas = if (descargada) actuales + tag else actuales - tag
        if (nuevas != actuales) prefs?.edit()?.putStringSet(KEY_AGENCIAS, nuevas)?.apply()
    }

    fun reiniciar() {
        prefs?.edit()?.clear()?.apply()
    }

    /**
     * Nueva marca tras recibir cambios. Se limita a [ahora]: un registro escrito por un teléfono
     * con la hora adelantada no debe hacer que se salten los cambios reales siguientes.
     */
    internal fun avanzar(anterior: Long, recibidos: Iterable<Long>, ahora: Long): Long =
        maxOf(anterior, minOf(recibidos.maxOrNull() ?: 0L, ahora))
}
