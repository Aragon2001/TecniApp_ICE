package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.google.android.gms.maps.StreetViewPanorama
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.StreetViewPanoramaCamera
import com.google.android.gms.maps.model.StreetViewPanoramaOrientation
import kotlin.math.atan2
import kotlin.math.max

/**
 * Marca un punto dentro de Street View. Se queda en su lugar aunque la persona gire, acerque o
 * avance; cuando queda fuera de la vista, una flecha en el borde dice hacia dónde está.
 */
class PuntoFijoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private val azul = ContextCompat.getColor(context, R.color.primary)
    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = azul }
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.on_primary)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * dp
        strokeJoin = Paint.Join.ROUND
    }
    private val sombra = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.on_primary)
        textSize = 14 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.barlow_semibold) }.getOrNull()
    }
    private val trazo = Path()
    private val caja = RectF()
    private val flecha = RectF()

    private var panorama: StreetViewPanorama? = null
    private var destino: Coordenada? = null
    private var mirado: Coordenada? = null

    /** Llamar al recibir el panorama; con `null` deja de dibujar. */
    fun usar(p: StreetViewPanorama?) {
        panorama = p
        mirado = null
        invalidate()
    }

    fun marcar(punto: LatLng) {
        val nuevo = Coordenada(punto.latitude, punto.longitude)
        if (nuevo != destino) mirado = null
        destino = nuevo
        invalidate()
    }

    /** Al llegar a la foto de un punto nuevo, gira hacia él una sola vez. */
    fun alCambiarFoto() {
        if (mirado != destino && origen() != null) {
            mirado = destino
            mirarAlPunto(0)
        }
        invalidate()
    }

    fun mirarAlPunto(duracion: Long = 600) {
        val p = panorama ?: return
        val desde = origen() ?: return
        val hasta = destino ?: return
        val rumbo = RedDeCalles.rumbo(desde, hasta).toFloat()
        p.animateTo(StreetViewPanoramaCamera.Builder(p.panoramaCamera).bearing(rumbo).tilt(0f).build(), duracion)
    }

    private fun origen() = panorama?.location?.position?.let { Coordenada(it.latitude, it.longitude) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        flecha.setEmpty()
        val p = panorama ?: return
        val desde = origen() ?: return
        val hasta = destino ?: return
        val distancia = RedDeCalles.metros(desde, hasta)
        val rumbo = RedDeCalles.rumbo(desde, hasta)
        val inclinacion = -Math.toDegrees(atan2(ALTURA_CAMARA, max(distancia, 3.0)))
        val texto = RedDeCalles.textoDistancia(distancia)
        val lugar = runCatching { p.orientationToPoint(StreetViewPanoramaOrientation(inclinacion.toFloat(), rumbo.toFloat())) }.getOrNull()
        val giro = RedDeCalles.giro(p.panoramaCamera.bearing.toDouble(), rumbo)
        if (lugar != null && giro in -90.0..90.0 && lugar.x in 0..width && lugar.y in 0..height + (60 * dp).toInt()) {
            dibujarPunto(canvas, lugar.x.toFloat(), lugar.y.toFloat(), texto)
        } else {
            dibujarFlecha(canvas, aLaDerecha = giro >= 0, texto)
        }
    }

    private fun dibujarPunto(canvas: Canvas, x: Float, y: Float, texto: String) {
        val r = 17 * dp
        val cy = y - 42 * dp
        canvas.drawOval(x - 9 * dp, y - 3 * dp, x + 9 * dp, y + 3 * dp, sombra)
        trazo.reset()
        trazo.moveTo(x, y)
        trazo.cubicTo(x - 3 * dp, y - 12 * dp, x - r, y - 22 * dp, x - r, cy)
        trazo.arcTo(x - r, cy - r, x + r, cy + r, 180f, 180f, false)
        trazo.cubicTo(x + r, y - 22 * dp, x + 3 * dp, y - 12 * dp, x, y)
        trazo.close()
        canvas.drawPath(trazo, relleno)
        canvas.drawPath(trazo, borde)
        canvas.drawCircle(x, cy, 6 * dp, Paint(borde).apply { style = Paint.Style.FILL })
        rotulo(canvas, x, cy - r - 18 * dp, texto)
    }

    private fun dibujarFlecha(canvas: Canvas, aLaDerecha: Boolean, texto: String) {
        val r = 26 * dp
        val x = if (aLaDerecha) width - r - 12 * dp else r + 12 * dp
        val y = height / 2f
        val s = if (aLaDerecha) 1 else -1
        canvas.drawCircle(x, y, r, relleno)
        canvas.drawCircle(x, y, r, borde)
        trazo.reset()
        trazo.moveTo(x - 5 * dp * s, y - 9 * dp)
        trazo.lineTo(x + 5 * dp * s, y)
        trazo.lineTo(x - 5 * dp * s, y + 9 * dp)
        canvas.drawPath(trazo, borde)
        val ancho = letra.measureText(texto) / 2 + 10 * dp
        rotulo(canvas, if (aLaDerecha) minOf(x, width - ancho) else max(x, ancho), y + r + 18 * dp, texto)
        flecha.set(x - r, y - r, x + r, y + r)
    }

    private fun rotulo(canvas: Canvas, x: Float, y: Float, texto: String) {
        val ancho = letra.measureText(texto) / 2 + 8 * dp
        caja.set(x - ancho, y - 12 * dp, x + ancho, y + 12 * dp)
        canvas.drawRoundRect(caja, 8 * dp, 8 * dp, relleno)
        canvas.drawText(texto, x, y - (letra.ascent() + letra.descent()) / 2, letra)
    }

    /** Solo la flecha recibe toques; lo demás pasa a Street View. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) return flecha.contains(event.x, event.y)
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        mirarAlPunto()
        return true
    }

    private companion object {
        /** Metros a los que va la cámara del vehículo de Google. */
        const val ALTURA_CAMARA = 2.5
    }
}
