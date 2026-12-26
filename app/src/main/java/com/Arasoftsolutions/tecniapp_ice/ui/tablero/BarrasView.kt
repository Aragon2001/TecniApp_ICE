package com.Arasoftsolutions.tecniapp_ice.ui.tablero

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R

class Barra(val nombre: String, val n: Double, val texto: String, val mal: Boolean = false)

/** Barras horizontales; [limite] dibuja la línea de la norma. */
class BarrasView(context: Context, private val filas: List<Barra>, private val limite: Double? = null) : View(context) {
    private val d = resources.displayMetrics.density
    private val letra = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14 * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.barlow_medium)
        color = ContextCompat.getColor(context, R.color.on_surface)
    }
    private val barra = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = letra.color
        strokeWidth = 2 * d
        pathEffect = DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
    }
    private val normal = ContextCompat.getColor(context, R.color.primary)
    private val alta = ContextCompat.getColor(context, R.color.on_state_danger)
    private val alto = maxOf(34 * d, letra.textSize * 1.9f)
    private val tope = maxOf(0.0001, limite ?: 0.0, filas.maxOfOrNull { it.n } ?: 0.0) * if (limite != null) 1.08 else 1.0

    init {
        contentDescription = filas.joinToString(". ") { "${it.nombre}: ${it.texto}${if (it.mal) ", sobre el límite" else ""}" }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onMeasure(ancho: Int, altura: Int) = setMeasuredDimension(MeasureSpec.getSize(ancho), (alto * filas.size).toInt())

    override fun onDraw(c: Canvas) {
        val anchoTexto = filas.maxOfOrNull { letra.measureText(it.texto) } ?: 0f
        val nombre = width * 0.34f
        val desde = nombre + 10 * d
        val largo = width - anchoTexto - 12 * d - desde
        filas.forEachIndexed { i, f ->
            val medio = alto * (i + 0.5f)
            val base = medio - (letra.ascent() + letra.descent()) / 2
            c.drawText(TextUtils.ellipsize(f.nombre, letra, nombre, TextUtils.TruncateAt.END).toString(), 0f, base, letra)
            barra.color = if (f.mal) alta else normal
            c.drawRoundRect(desde, medio - 8 * d, desde + maxOf((largo * f.n / tope).toFloat(), 2 * d), medio + 8 * d, 3 * d, 3 * d, barra)
            c.drawText(f.texto, width - anchoTexto, base, letra)
        }
        limite?.let { l -> (desde + largo * l / tope).toFloat().let { x -> c.drawLine(x, 0f, x, height.toFloat(), linea) } }
    }
}
