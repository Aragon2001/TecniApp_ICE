package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Poste
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions

/**
 * Leyenda junto a un punto del mapa. [nota]: segunda línea, en morado. [lado]: dp entre el punto y el texto.
 * [desde] y [hasta]: acercamiento en que se ve. [principal]: se coloca antes que las demás. [figura]: lo que se dibuja en el punto.
 */
data class Rotulo(
    val clave: Any, val texto: String, val lat: Double, val lng: Double, val lado: Int,
    val nota: String = "", val desde: Float = 0f, val hasta: Float = 99f, val principal: Boolean = false, val figura: Figura = Figura.NINGUNA,
)

enum class Figura { NINGUNA, POSTE, MEDIDOR }

/** Reglas de las leyendas. Son las mismas de la web (`src/logica/rotulos.ts`): cambiar las dos a la vez. */
object ReglasRotulo {
    const val MAXIMO = 80
    const val MAXIMO_FIGURAS = 250
    const val ZOOM_POSTES = 17f
    const val ZOOM_MEDIDORES = 18f
    private const val ANCHO_LETRA = 7.2f
    private const val ALTO_LINEA = 16f
    private const val AIRE = 3f

    private data class Caja(val x: Float, val y: Float, val ancho: Float, val alto: Float)

    /** Con guiones, como en el mapa del ICE. */
    fun codigo(localizacion: String?): String {
        val d = localizacion.orEmpty().filter(Char::isDigit)
        if (d.length < 10) return ""
        return listOf(d.substring(0, 4), d.substring(4, 7), d.substring(7, 10), d.drop(10)).filter { it.isNotEmpty() }.joinToString("-")
    }

    fun dePoste(pueblo: String, p: Poste): String = codigo(pueblo + p.codigo.take(6) + p.codigo.drop(6).ifEmpty { "00" })

    /** «LED 91 - 120 W», «100 W», «25 kVA» */
    fun notaDePoste(p: Poste): String {
        val rangos = mapOf("3090" to "30 - 90", "91120" to "91 - 120", "121180" to "121 - 180")
        val luces = p.lamparas.filter { (it.drop(1).toIntOrNull() ?: 0) > 0 }
            .map { (if (it[0] == 'L') "LED " else "") + (rangos[it.drop(1)] ?: it.drop(1)) + " W" }
        val trafos = p.equipos.filter { it[0] == 'T' && it.length > 1 }.map { "${it.drop(1)} kVA" }
        return (luces + trafos).distinct().joinToString(", ")
    }

    private fun medida(r: Rotulo): Pair<Float, Float> {
        val lineas = listOf(r.texto, r.nota).filter { it.isNotEmpty() }
        return lineas.maxOf { it.length } * ANCHO_LETRA to lineas.size * ALTO_LINEA
    }

    /** Cuáles caben sin encimarse; [lugar] da el punto en dp de pantalla. */
    fun queCaben(lista: List<Rotulo>, lugar: (Rotulo) -> Pair<Float, Float>): List<Rotulo> {
        val puestas = mutableListOf<Caja>()
        val salida = mutableListOf<Rotulo>()
        for (r in lista.sortedByDescending { it.principal }) {
            if (salida.size >= MAXIMO) break
            val (ancho, alto) = medida(r)
            val (x, y) = lugar(r)
            val c = Caja(x + r.lado, y - alto / 2, ancho, alto)
            if (puestas.any { c.x < it.x + it.ancho + AIRE && it.x < c.x + c.ancho + AIRE && c.y < it.y + it.alto + AIRE && it.y < c.y + c.alto + AIRE }) continue
            puestas += c
            salida += r
        }
        return salida
    }
}

/** Dibuja las leyendas y los postes de la parte visible. [acomodar] se llama al detenerse el mapa. */
class Rotulos(private val context: Context, private val map: GoogleMap) {
    private var lista = emptyList<Rotulo>()
    private val textos = mutableMapOf<Rotulo, Marker>()
    private val figuras = mutableMapOf<Rotulo, Marker>()
    private val densidad = context.resources.displayMetrics.density
    private val letra = runCatching { ResourcesCompat.getFont(context, R.font.barlow_semibold) }.getOrNull()
    private val poste by lazy { dibujarFigura("") }
    private val medidor by lazy { dibujarFigura("M") }

    fun poner(nuevas: List<Rotulo>) {
        lista = nuevas
        acomodar()
    }

    /** Tras `map.clear()`, que ya quitó los dibujos. */
    fun olvidar() {
        textos.clear()
        figuras.clear()
    }

    fun acomodar() {
        val limites = map.projection.visibleRegion.latLngBounds
        val zoom = map.cameraPosition.zoom
        val visibles = lista.filter { zoom >= it.desde && zoom < it.hasta && limites.contains(LatLng(it.lat, it.lng)) }
        ajustar(figuras, visibles.filter { it.figura != Figura.NINGUNA }.take(ReglasRotulo.MAXIMO_FIGURAS)) {
            MarkerOptions().anchor(0.5f, 0.5f).icon(if (it.figura == Figura.MEDIDOR) medidor else poste).zIndex(1f)
        }
        val caben = ReglasRotulo.queCaben(visibles) {
            val p = map.projection.toScreenLocation(LatLng(it.lat, it.lng))
            p.x / densidad to p.y / densidad
        }
        ajustar(textos, caben) {
            val dibujo = dibujar(it)
            MarkerOptions().anchor(-it.lado * densidad / dibujo.width, 0.5f).icon(BitmapDescriptorFactory.fromBitmap(dibujo)).zIndex(2f)
        }
    }

    /** Solo toca lo que cambió, para que no parpadee al mover el mapa. */
    private fun ajustar(puestos: MutableMap<Rotulo, Marker>, nuevos: List<Rotulo>, opciones: (Rotulo) -> MarkerOptions) {
        (puestos.keys - nuevos.toSet()).forEach { puestos.remove(it)?.remove() }
        nuevos.filter { it !in puestos }.forEach { r ->
            map.addMarker(opciones(r).position(LatLng(r.lat, r.lng)))?.let { it.tag = r.clave; puestos[r] = it }
        }
    }

    private fun dibujar(r: Rotulo): Bitmap {
        val lineas = listOf(r.texto to if (r.figura == Figura.MEDIDOR) R.color.rotulo_mapa_medidor else R.color.rotulo_mapa, r.nota to R.color.rotulo_mapa_nota).filter { it.first.isNotEmpty() }
        val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 13 * densidad
            typeface = letra
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 3.5f * densidad
        }
        val alto = 16 * densidad
        val borde = 2 * densidad
        val bitmap = Bitmap.createBitmap((lineas.maxOf { pincel.measureText(it.first) } + borde * 2).toInt(), (lineas.size * alto + borde).toInt(), Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(bitmap)
        lineas.forEachIndexed { i, (texto, color) ->
            val y = alto * i + 13 * densidad
            pincel.style = Paint.Style.STROKE
            pincel.color = android.graphics.Color.WHITE
            lienzo.drawText(texto, borde, y, pincel)
            pincel.style = Paint.Style.FILL
            pincel.color = ContextCompat.getColor(context, color)
            lienzo.drawText(texto, borde, y, pincel)
        }
        return bitmap
    }

    private fun dibujarFigura(texto: String): BitmapDescriptor {
        val lado = (if (texto.isEmpty()) 14 else 18) * densidad
        val bitmap = Bitmap.createBitmap(lado.toInt(), lado.toInt(), Bitmap.Config.ARGB_8888)
        val oscuro = ContextCompat.getColor(context, R.color.rotulo_mapa)
        val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = oscuro }
        val lienzo = Canvas(bitmap)
        lienzo.drawCircle(lado / 2, lado / 2, lado / 2 - 1, pincel)
        pincel.color = android.graphics.Color.WHITE
        lienzo.drawCircle(lado / 2, lado / 2, lado / 2 - (if (texto.isEmpty()) 2f else 1.25f) * densidad, pincel)
        if (texto.isNotEmpty()) {
            pincel.color = oscuro
            pincel.typeface = letra
            pincel.textSize = 12 * densidad
            pincel.textAlign = Paint.Align.CENTER
            lienzo.drawText(texto, lado / 2, lado / 2 + 4.2f * densidad, pincel)
        }
        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}
