package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import android.graphics.Bitmap
import android.widget.ImageView
import com.Arasoftsolutions.tecniapp_ice.R
import com.bumptech.glide.Glide
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.concurrent.TimeUnit

object AveriaStaticMapProvider {
    private const val DEFAULT_WIDTH = 640
    private const val DEFAULT_HEIGHT = 360
    private const val MAPAS_POR_DIA = 8
    private const val MAPAS_DE_AVISOS_POR_DIA = 20

    fun buildUrl(context: Context, lat: Double?, lng: Double?, label: String?): String? {
        if (lat == null || lng == null) return null
        val key = context.getString(R.string.google_maps_key)
        val labelChar = label?.takeIf { it.isNotBlank() }
            ?.trim()?.firstOrNull()
            ?.let { URLEncoder.encode(it.uppercaseChar().toString(), StandardCharsets.UTF_8.toString()) }
        val marker = labelChar?.let { "&markers=color:red%7Clabel:$it%7C$lat,$lng" }
            ?: "&markers=color:red%7C$lat,$lng"
        return "https://maps.googleapis.com/maps/api/staticmap?center=$lat,$lng&zoom=17&size=${DEFAULT_WIDTH}x${DEFAULT_HEIGHT}&scale=2&maptype=roadmap$marker&key=$key"
    }

    fun loadInto(context: Context, imageView: ImageView, url: String) {
        Glide.with(context)
            .load(url.takeIf { permitido(context, it) })
            .placeholder(R.drawable.mapa_vacio)
            .error(R.drawable.mapa_vacio)
            .fallback(R.drawable.mapa_vacio)
            .into(imageView)
    }

    /** Espera la imagen. [aunqueHayaTope] es para lo que la persona pide a mano, como compartir. */
    fun bitmapOrNull(context: Context, url: String?, aunqueHayaTope: Boolean = false, deAviso: Boolean = false): Bitmap? {
        if (url == null || (!permitido(context, url, deAviso) && !aunqueHayaTope)) return null
        return runCatching {
            // Un mapa de bits de hardware no se puede dibujar en la imagen que se comparte.
            Glide.with(context.applicationContext).asBitmap().disallowHardwareConfig().load(url)
                .submit(DEFAULT_WIDTH, DEFAULT_HEIGHT)
                .get(8, TimeUnit.SECONDS)
        }.getOrNull()
    }

    /**
     * Google cobra estos mapas a partir de unos 10.000 al mes entre todos los teléfonos. Pasado el
     * tope del día se muestra la imagen genérica; el botón de abrir el mapa sigue funcionando. Los
     * avisos llevan su propia cuenta para que revisar casos no los deje sin mapa.
     */
    @Synchronized
    private fun permitido(context: Context, url: String, deAviso: Boolean = false): Boolean {
        val prefs = context.getSharedPreferences(if (deAviso) "mapas_avisos" else "mapas_estaticos", Context.MODE_PRIVATE)
        val hoy = LocalDate.now().toString()
        val usados = if (prefs.getString("dia", null) == hoy) prefs.getStringSet("usados", null).orEmpty() else emptySet()
        val clave = url.hashCode().toString()
        if (clave in usados) return true // ya descargado; Glide lo tiene guardado
        if (usados.size >= if (deAviso) MAPAS_DE_AVISOS_POR_DIA else MAPAS_POR_DIA) return false
        prefs.edit().putString("dia", hoy).putStringSet("usados", usados + clave).apply()
        return true
    }
}
