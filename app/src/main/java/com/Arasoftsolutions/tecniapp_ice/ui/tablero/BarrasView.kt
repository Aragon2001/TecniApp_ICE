package com.Arasoftsolutions.tecniapp_ice.ui.tablero

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R

class Barra(val nombre: String, val n: Double, val texto: String, val mal: Boolean = false)

/** Barras horizontales, con el nombre completo arriba de cada una; [limite] dibuja la línea de la norma. */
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
    private val grueso = 12 * d
    private val aire = 14 * d
    private var nombres = emptyList<StaticLayout>()
    private val anchoTexto = filas.maxOfOrNull { letra.measureText(it.texto) } ?: 0f
    private val tope = maxOf(0.0001, limite ?: 0.0, filas.maxOfOrNull { it.n } ?: 0.0) * if (limite != null) 1.08 else 1.0

    init {
        contentDescription = filas.joinToString(". ") { "${it.nombre}: ${it.texto}${if (it.mal) ", sobre el límite" else ""}" }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private fun alto(i: Int) = nombres[i].height + 4 * d + grueso + aire

    override fun onMeasure(ancho: Int, altura: Int) {
        val w = MeasureSpec.getSize(ancho)
        val libre = (w - anchoTexto - 12 * d).toInt().coerceAtLeast(1)
        nombres = filas.map { StaticLayout.Builder.obtain(it.nombre, 0, it.nombre.length, letra, libre).build() }
        setMeasuredDimension(w, filas.indices.sumOf { alto(it).toDouble() }.toInt())
    }

    override fun onDraw(c: Canvas) {
        var y = 0f
        filas.forEachIndexed { i, f ->
            c.save()
            c.translate(0f, y)
            nombres[i].draw(c)
            c.drawText(f.texto, width - letra.measureText(f.texto), -letra.ascent(), letra)
            val arriba = nombres[i].height + 4 * d
            barra.color = if (f.mal) alta else normal
            c.drawRoundRect(0f, arriba, maxOf((width * f.n / tope).toFloat(), 2 * d), arriba + grueso, 3 * d, 3 * d, barra)
            c.restore()
            y += alto(i)
        }
        limite?.let { l -> (width * l / tope).toFloat().let { x -> c.drawLine(x, 0f, x, height.toFloat(), linea) } }
    }
}
