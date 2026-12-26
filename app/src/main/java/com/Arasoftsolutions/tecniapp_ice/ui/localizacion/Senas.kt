package com.Arasoftsolutions.tecniapp_ice.ui.localizacion

import android.content.Context
import android.location.Geocoder
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.ui.averias.deRed
import com.Arasoftsolutions.tecniapp_ice.ui.averias.localizacionEfectiva
import java.text.Normalizer
import java.util.Locale

/**
 * Dónde queda una avería. Primero la localización: el catálogo del ICE dice qué señas tiene ese tramo de
 * postes. Solo sin ella se busca la calle registrada más cercana al punto. Google queda de último y solo da
 * el barrio y el cantón: sus nombres de calle suelen ser los de la carretera y no los del lugar.
 * Misma regla en la web (`logica/direccion.ts`) y en `senasDe` del servidor.
 */
object Senas {
    private const val EN_LA_CALLE = 150.0
    private const val MAXIMO = 2000.0
    /** Un grado son unos 111 km. */
    private const val CERCA_GRADOS = 0.02

    fun porLocalizacion(localizacion: String, calles: List<LocalizacionesEntity>): String {
        val l = localizacion.filter(Char::isDigit)
        if (l.length != 10 && l.length != 12) return ""
        val poste = l.substring(7, 10).toInt()
        val tramos = calles.filter { it.direccion.isNotBlank() && it.pueblo == l.take(4).toInt() && it.calle == l.substring(4, 7).toInt() }
        return (tramos.firstOrNull { poste in it.delPoste..it.alPoste } ?: tramos.firstOrNull())?.direccion?.trim().orEmpty()
    }

    fun porPunto(lat: Double, lng: Double, calles: List<LocalizacionesEntity>): String {
        val aqui = Coordenada(lat, lng)
        val (calle, m) = calles.filter { it.direccion.isNotBlank() }.map { it to RedDeCalles.metros(aqui, Coordenada(it.latitud, it.longitud)) }.minByOrNull { it.second } ?: return ""
        return when {
            m > MAXIMO -> ""
            m <= EN_LA_CALLE -> calle.direccion.trim()
            else -> "Cerca de ${calle.direccion.trim()} (a ${RedDeCalles.textoDistancia(m)})"
        }
    }

    /** «Costado sur de la plaza» no dice dónde: se le agrega el pueblo. */
    fun conPueblo(senas: String, pueblo: String): String =
        if (senas.isEmpty() || pueblo.isBlank() || plano(pueblo) in plano(senas)) senas else "$senas, ${pueblo.trim()}"

    private fun plano(t: String) = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT)

    /** Vacío si no se conoce. No llamar desde el hilo principal. */
    suspend fun de(context: Context, a: AveriaEntity): String {
        if (!a.registradaPorUid.isNullOrBlank() && !a.direccion.isNullOrBlank()) return a.direccion.trim()
        a.deRed("d").ifEmpty { null }?.let { return it }
        val db = AppDatabase.getInstance(context)
        suspend fun conNombre(senas: String, calles: List<LocalizacionesEntity>): String {
            val de = calles.firstOrNull { senas.contains(it.direccion.trim()) && it.direccion.isNotBlank() } ?: return senas
            return conPueblo(senas, db.puebloDao().buscarPorId(de.pueblo)?.nombre.orEmpty())
        }
        val l = a.localizacionEfectiva().filter(Char::isDigit)
        if (l.length == 10 || l.length == 12) {
            val calles = db.localizacionDao().buscarPorCalle(l.take(4).toInt(), l.substring(4, 7).toInt())
            porLocalizacion(l, calles).ifEmpty { null }?.let { return conNombre(it, calles) }
        }
        val lat = a.lat ?: return ""
        val lng = a.lng ?: return ""
        if (lat == 0.0 && lng == 0.0) return ""
        val calles = db.localizacionDao().obtenerEnZona(lat - CERCA_GRADOS, lat + CERCA_GRADOS, lng - CERCA_GRADOS, lng + CERCA_GRADOS)
        porPunto(lat, lng, calles).ifEmpty { null }?.let { return conNombre(it, calles) }
        return deGoogle(context, lat, lng)
    }

    private fun deGoogle(context: Context, lat: Double, lng: Double): String = try {
        @Suppress("DEPRECATION")
        val a = if (Geocoder.isPresent()) Geocoder(context, Locale("es", "CR")).getFromLocation(lat, lng, 1)?.firstOrNull() else null
        listOfNotNull(a?.subLocality, a?.locality, a?.subAdminArea, a?.adminArea).map { it.trim() }.filter { it.isNotEmpty() && '+' !in it }.distinct().take(3).joinToString(", ")
    } catch (_: Exception) {
        "" // Sin conexión o sin servicio de Google.
    }
}
