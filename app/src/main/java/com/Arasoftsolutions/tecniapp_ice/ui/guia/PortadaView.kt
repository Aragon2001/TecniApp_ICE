package com.Arasoftsolutions.tecniapp_ice.ui.guia

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import com.Arasoftsolutions.tecniapp_ice.R
import com.google.android.material.textview.MaterialTextView
import kotlin.math.max

/** Fondo de la portada: pistas de circuito por las que corre la energía. Los mismos trazos que `Portada` en `Recorrido.tsx`. */
class PortadaView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private fun color(id: Int) = ContextCompat.getColor(context, id)
    private val fondo = Paint()
    private val pista = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.paisaje_cable); alpha = 76; strokeWidth = 2f; style = Paint.Style.STROKE }
    private val chispa = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.marca_rayo) }
    private val pistas = listOf("M40,800V730L85,685V640", "M360,800V740L310,690V655", "M130,800V760L165,725V690", "M270,800V770L235,735V705", "M60,0V60L105,105V150", "M340,0V90L290,140V210", "M200,0V110")
        .map { PathParser.createPathFromPathData(it) }.map { it to PathMeasure(it, false) }
    private val punto = FloatArray(2)
    private var avance = 0f
    private val animador = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = VUELTA
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { avance = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (ValueAnimator.areAnimatorsEnabled()) animador.start() }
    override fun onDetachedFromWindow() { animador.cancel(); super.onDetachedFromWindow() }
    override fun onSizeChanged(w: Int, h: Int, antesW: Int, antesH: Int) {
        fondo.shader = RadialGradient(w / 2f, h * 0.42f, max(w, h) * 0.75f, intArrayOf(color(R.color.arranque_centro), color(R.color.hero_dark), color(R.color.arranque_borde)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.drawPaint(fondo)
        val e = max(width / 400f, height / 800f)
        c.save()
        c.translate((width - 400 * e) / 2, (height - 800 * e) / 2)
        c.scale(e, e)
        pistas.forEachIndexed { i, (p, medida) ->
            c.drawPath(p, pista)
            if (!animador.isRunning) return@forEachIndexed
            val t = (avance + 1f - i / 7f) % 1f
            medida.getPosTan(medida.length * t, punto, null)
            chispa.alpha = (255 * minOf(t / 0.15f, (1 - t) / 0.2f, 1f)).toInt()
            c.drawCircle(punto[0], punto[1], 4f, chispa)
        }
        c.restore()
    }

    private companion object { const val VUELTA = 2_600L }
}

/** Una palabra que se tacha de izquierda a derecha. */
class TachadoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : MaterialTextView(context, attrs) {
    private val raya = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.marca_rayo); strokeWidth = 4 * resources.displayMetrics.density }
    var tachado = 1f
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val y = height * 0.56f
        if (tachado > 0f) c.drawLine(0f, y, width * tachado, y, raya)
    }
}
