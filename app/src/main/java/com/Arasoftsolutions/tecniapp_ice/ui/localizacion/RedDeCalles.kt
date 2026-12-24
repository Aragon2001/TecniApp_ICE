package com.Arasoftsolutions.tecniapp_ice.ui.localizacion

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

data class Coordenada(val lat: Double, val lng: Double)

/** Un tramo de calle con ubicación. */
data class Tramo(val id: Int, val pueblo: Int, val calle: Int, val poste: Int, val punto: Coordenada)

data class Trazo(val calle: Int, val puntos: List<Coordenada>)

/** La red de calles sobre el mapa. Las mismas reglas que `src/logica/calles.ts` en la web: cambiar las dos a la vez. */
object RedDeCalles {
    /** Más separados que esto, dos tramos seguidos no se unen: sería una línea inventada. */
    private const val SEPARACION_MAXIMA = 1500.0
    private const val RADIO = 6_371_000.0

    fun metros(a: Coordenada, b: Coordenada): Double {
        val x = Math.toRadians(b.lng - a.lng) * cos(Math.toRadians((a.lat + b.lat) / 2))
        return hypot(x, Math.toRadians(b.lat - a.lat)) * RADIO
    }

    /** Hacia dónde queda [b] desde [a]: 0 es norte, 90 es este. */
    fun rumbo(a: Coordenada, b: Coordenada): Double {
        val l = Math.toRadians(b.lng - a.lng)
        val la = Math.toRadians(a.lat)
        val lb = Math.toRadians(b.lat)
        val grados = Math.toDegrees(atan2(sin(l) * cos(lb), cos(la) * sin(lb) - sin(la) * cos(lb) * cos(l)))
        return (grados + 360) % 360
    }

    /** Cuánto hay que girar de [desde] a [hacia], entre -180 y 180. */
    fun giro(desde: Double, hacia: Double): Double = ((hacia - desde) % 360 + 540) % 360 - 180

    private fun ordenar(tramos: List<Tramo>) = tramos.sortedWith(compareBy({ it.pueblo }, { it.calle }, { it.poste }))

    /** Una línea por calle, en el orden de los postes. */
    fun trazos(tramos: List<Tramo>): List<Trazo> {
        val lineas = mutableListOf<Pair<Int, MutableList<Coordenada>>>()
        var previo: Tramo? = null
        for (t in ordenar(tramos)) {
            val p = previo
            if (p != null && p.pueblo == t.pueblo && p.calle == t.calle && metros(p.punto, t.punto) <= SEPARACION_MAXIMA) {
                lineas.last().second.add(t.punto)
            } else {
                lineas.add(t.calle to mutableListOf(t.punto))
            }
            previo = t
        }
        return lineas.filter { it.second.size > 1 }.map { Trazo(it.first, it.second) }
    }

    fun masCercano(tramos: List<Tramo>, punto: Coordenada): Pair<Tramo, Double>? =
        tramos.map { it to metros(punto, it.punto) }.minByOrNull { it.second }

    /** El tramo anterior (-1) o siguiente (1), siguiendo calle y poste. */
    fun vecino(tramos: List<Tramo>, id: Int, paso: Int): Tramo? {
        val lista = ordenar(tramos)
        val i = lista.indexOfFirst { it.id == id }
        return if (i < 0) null else lista.getOrNull(i + paso)
    }

    fun indiceDeColor(calle: Int, colores: Int): Int = abs(calle) % colores

    fun textoDistancia(m: Double): String =
        if (m < 1000) "${m.roundToInt()} m" else String.format(Locale.ROOT, "%.1f km", m / 1000).replace('.', ',')
}
