package com.Arasoftsolutions.tecniapp_ice.ui.bienvenida

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import com.Arasoftsolutions.tecniapp_ice.R
import kotlin.math.max

/** Al abrir: la línea se tiende, la corriente llega y enciende la marca. Mismo dibujo y tiempos que `Arranque` en la web. */
class ArranqueView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private fun color(id: Int) = ContextCompat.getColor(context, id)
    private val fondo = Paint()
    private val cable = trazo(R.color.paisaje_cable, 2f)
    private val red = trazo(R.color.paisaje_cable, 1f).apply { alpha = 36 }
    private val poste = trazo(R.color.marca_barra, 9f)
    private val aislador = trazo(R.color.marca_barra, 12f)
    private val onda = trazo(R.color.marca_rayo, 2f)
    private val energia = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.marca_rayo) }
    private val hilos = listOf("M-20,146Q80,206 168,167", "M420,146Q320,206 232,167").map { PathMeasure(PathParser.createPathFromPathData(it), false) }
    private val rayo = PathParser.createPathFromPathData("M194,200H226L213,225H232L188,280 198,241H180Z")
    private val tramo = Path()
    private val punto = FloatArray(2)
    private var animador: ValueAnimator? = null
    private var ms = 0f

    private fun trazo(c: Int, ancho: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(c); strokeWidth = ancho; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    /** De 0 a 1 entre dos momentos, frenando al final. */
    private fun entre(desde: Float, dura: Float) = ((ms - desde) / dura).coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) }

    fun animar() {
        animador?.cancel()
        animador = ValueAnimator.ofFloat(0f, DURACION.toFloat()).apply {
            duration = DURACION
            interpolator = LinearInterpolator()
            addUpdateListener { ms = it.animatedValue as Float; invalidate() }
            start()
        }
        // Con las animaciones apagadas en el teléfono se ve terminada.
        if (!ValueAnimator.areAnimatorsEnabled()) { animador?.cancel(); ms = DURACION.toFloat(); invalidate() }
    }

    override fun onDetachedFromWindow() {
        animador?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, antesW: Int, antesH: Int) {
        fondo.shader = RadialGradient(w / 2f, h * 0.42f, max(w, h) * 0.75f, intArrayOf(color(R.color.arranque_centro), color(R.color.hero_dark), color(R.color.arranque_borde)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.drawPaint(fondo)
        val lado = max(width.toFloat(), 480 * resources.displayMetrics.density)
        c.save()
        c.translate(width / 2f - lado / 2, height / 2f - lado * 0.58f)
        c.scale(lado / 400, lado / 400)
        for (r in intArrayOf(60, 100, 140)) c.drawArc(200f - r, 200f - r, 200f + r, 200f + r, 0f, 360 * entre(0f, 1100f), false, red)
        hilos.forEach { h ->
            tramo.rewind()
            h.getSegment(0f, h.length * entre(0f, 450f), tramo, true)
            c.drawPath(tramo, cable)
            if (ms in 350f..750f) { h.getPosTan(h.length * (ms - 350) / 400, punto, null); c.drawCircle(punto[0], punto[1], 4.5f, energia) }
        }
        c.drawLine(160f, 190f, 160f + 80 * entre(0f, 450f), 190f, poste)
        aislador.alpha = (255 * entre(300f, 200f)).toInt()
        c.drawLine(168f, 176f, 168f, 172f, aislador)
        c.drawLine(232f, 176f, 232f, 172f, aislador)
        val e = entre(720f, 300f)
        if (e > 0f) {
            energia.alpha = (255 * e).toInt()
            c.save()
            c.translate(0f, -32 * (1 - e))
            c.scale(0.6f + 0.4f * e, 0.6f + 0.4f * e, 206f, 240f)
            c.drawPath(rayo, energia)
            c.restore()
            energia.alpha = 255
            val o = entre(750f, DURACION - 750f)
            onda.alpha = (204 * (1 - o)).toInt()
            c.drawCircle(200f, 222f, 44 * (0.7f + 1.7f * o), onda)
        }
        c.restore()
    }

    companion object { const val DURACION = 1_300L }
}
