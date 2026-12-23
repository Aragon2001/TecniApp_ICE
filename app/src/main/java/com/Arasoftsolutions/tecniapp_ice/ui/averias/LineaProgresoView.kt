package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R

/** Recorrido del caso: Reportada, Asignada, En atención, Resuelta. Avanza al cambiar de paso. */
class LineaProgresoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val pasos = listOf(
        R.string.progreso_reportada,
        R.string.progreso_asignada,
        R.string.progreso_atencion,
        R.string.progreso_resuelta
    ).map(context::getString)
    private val densidad = resources.displayMetrics.density
    private val radio = 9 * densidad
    private val hecho = ContextCompat.getColor(context, R.color.primary)
    private val pendiente = ContextCompat.getColor(context, R.color.outline_variant)
    private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 5 * densidad
        strokeCap = Paint.Cap.ROUND
    }
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        typeface = ResourcesCompat.getFont(context, R.font.barlow_semibold)
    }
    private var avance = 0f
    private var animador: ValueAnimator? = null

    /** [paso] va de 0 (reportada) a 3 (resuelta). */
    fun irA(paso: Int) {
        contentDescription = context.getString(R.string.progreso_descripcion, paso + 1, pasos[paso])
        animador?.cancel()
        animador = ValueAnimator.ofFloat(avance, paso.toFloat()).apply {
            duration = 420
            interpolator = DecelerateInterpolator()
            addUpdateListener { avance = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animador?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val alto = radio * 2 + 8 * densidad + texto.fontSpacing
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), alto.toInt() + 1)
    }

    override fun onDraw(canvas: Canvas) {
        val inicio = radio
        val tramo = (width - 2 * radio) / (pasos.size - 1)
        linea.color = pendiente
        canvas.drawLine(inicio, radio, width - radio, radio, linea)
        linea.color = hecho
        if (avance > 0f) canvas.drawLine(inicio, radio, inicio + tramo * avance, radio, linea)
        pasos.forEachIndexed { i, nombre ->
            val x = inicio + tramo * i
            val alcanzado = avance >= i - 0.05f
            linea.color = if (alcanzado) hecho else pendiente
            canvas.drawCircle(x, radio, radio, linea)
            texto.color = ContextCompat.getColor(
                context, if (alcanzado) R.color.on_surface else R.color.on_surface_variant
            )
            texto.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                pasos.lastIndex -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val tx = when (i) { 0 -> 0f; pasos.lastIndex -> width.toFloat(); else -> x }
            canvas.drawText(nombre, tx, height - texto.descent(), texto)
        }
    }
}
