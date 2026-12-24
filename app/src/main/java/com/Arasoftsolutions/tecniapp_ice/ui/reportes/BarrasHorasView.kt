package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.reportes.BarraHoras
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as Material
import java.time.format.DateTimeFormatter

/** Horas por día, semana o mes: ordinarias abajo, extras y feriado encima. */
class BarrasHorasView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var barras: List<BarraHoras> = emptyList()
    private val ordinarias = relleno(R.color.primary)
    private val extras = relleno(R.color.text_warning)
    private val feriado = relleno(R.color.on_state_success)
    private val linea = Paint().apply { color = MaterialColors.getColor(this@BarrasHorasView, Material.attr.colorOutlineVariant); strokeWidth = dp(1f) }
    private val valor = letra(MaterialColors.getColor(this, Material.attr.colorOnSurface), R.font.barlow_semibold)
    private val fecha = letra(MaterialColors.getColor(this, Material.attr.colorOnSurfaceVariant), R.font.barlow_medium)

    fun mostrar(lista: List<BarraHoras>) {
        barras = lista
        contentDescription = context.getString(
            R.string.reportes_barras,
            lista.filter { it.horas.total > 0 }.joinToString { "${nombre(it)}, ${duracionTexto(it.horas.total)}" }
                .ifBlank { context.getString(R.string.reportes_sin_datos) }
        )
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (barras.isEmpty()) return
        val paso = width.toFloat() / barras.size
        val ancho = minOf(paso * 0.68f, dp(56f))
        val base = height - fecha.fontSpacing - dp(6f)
        val alto = base - valor.fontSpacing - dp(4f)
        val mayor = maxOf(60, barras.maxOf { it.horas.total })
        // Si las fechas no caben, se escribe una de cada tantas.
        val cada = Math.ceil((barras.maxOf { fecha.measureText(nombre(it)) } + dp(6f)).toDouble() / paso).toInt().coerceAtLeast(1)
        val cabenValores = barras.maxOf { valor.measureText(reloj(it.horas.total)) } + dp(2f) <= paso
        barras.forEachIndexed { i, b ->
            val centro = paso * i + paso / 2
            var y = base
            listOf(b.horas.ordinarias to ordinarias, b.horas.extras to extras, b.horas.feriado to feriado).forEach { (minutos, color) ->
                if (minutos > 0) {
                    val h = alto * minutos / mayor
                    canvas.drawRoundRect(centro - ancho / 2, y - h, centro + ancho / 2, y - dp(1f), dp(3f), dp(3f), color)
                    y -= h
                }
            }
            if (b.horas.total > 0 && cabenValores) canvas.drawText(reloj(b.horas.total), centro, y - dp(5f), valor)
            if (i % cada == 0) {
                val mitad = fecha.measureText(nombre(b)) / 2
                canvas.drawText(nombre(b), centro.coerceIn(mitad, maxOf(mitad, width - mitad)), height - fecha.descent(), fecha)
            }
        }
        canvas.drawLine(0f, base, width.toFloat(), base, linea)
    }

    private fun nombre(b: BarraHoras) = b.desde.format(DIA_MES)
    private fun reloj(minutos: Int) = "%d:%02d".format(minutos / 60, minutos % 60)
    private fun relleno(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = ContextCompat.getColor(context, color) }
    private fun letra(color: Int, fuente: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        if (!isInEditMode) typeface = ResourcesCompat.getFont(context, fuente)
    }
    private fun dp(n: Float) = n * resources.displayMetrics.density

    private companion object {
        val DIA_MES: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM")
    }
}
