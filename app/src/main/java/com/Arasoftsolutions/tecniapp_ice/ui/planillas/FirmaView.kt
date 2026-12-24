package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.Firma

/** Área para firmar con el dedo. Guarda el trazo, no una imagen: ocupa menos de 2 KB. */
class FirmaView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val trazos = mutableListOf<MutableList<Pair<Int, Int>>>()
    private val densidad = resources.displayMetrics.density
    private val lapiz = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * densidad
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ContextCompat.getColor(context, R.color.on_surface)
    }
    private val linea = Paint().apply {
        strokeWidth = densidad
        color = ContextCompat.getColor(context, R.color.outline)
    }
    var soloLectura = false
    var alCambiar: (() -> Unit)? = null

    /** Vacía si solo hay un toque suelto. */
    var firma: String?
        get() = trazos.takeIf { t -> t.sumOf { it.size } >= MINIMO_PUNTOS }?.let(Firma::aTexto)
        set(valor) {
            trazos.clear()
            Firma.deTexto(valor).forEach { trazos += it.toMutableList() }
            invalidate()
        }

    init {
        setBackgroundResource(R.drawable.bg_campo)
    }

    fun limpiar() {
        trazos.clear()
        invalidate()
        alCambiar?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (soloLectura || width == 0) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Si no, la hoja se desplaza al firmar.
                parent?.requestDisallowInterceptTouchEvent(true)
                trazos += mutableListOf(punto(e.x, e.y))
            }
            MotionEvent.ACTION_MOVE -> trazos.lastOrNull()?.let { t ->
                val p = punto(e.x, e.y)
                val u = t.last()
                if (kotlin.math.abs(p.first - u.first) + kotlin.math.abs(p.second - u.second) >= PASO) t += p
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> alCambiar?.invoke()
            else -> return false
        }
        invalidate()
        return true
    }

    /** Escala por el ancho en ambos ejes para no deformar el trazo en otra pantalla. */
    private fun punto(x: Float, y: Float) =
        (x * 1000 / width).toInt().coerceIn(0, 1000) to (y * 1000 / width).toInt().coerceIn(0, 1000 * height / width)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val base = height * 0.78f
        canvas.drawLine(24 * densidad, base, width - 24 * densidad, base, linea)
        val alto = trazos.flatten().maxOfOrNull { it.second } ?: return
        dibujar(canvas, trazos, 0f, 0f, minOf(width / 1000f, if (soloLectura) (height - 8 * densidad) / maxOf(alto, 1) else Float.MAX_VALUE), lapiz)
    }

    companion object {
        private const val PASO = 5
        private const val MINIMO_PUNTOS = 12

        fun dibujar(canvas: Canvas, trazos: List<List<Pair<Int, Int>>>, x: Float, y: Float, escala: Float, lapiz: Paint) {
            trazos.forEach { t ->
                val camino = Path()
                t.forEachIndexed { i, (px, py) ->
                    if (i == 0) camino.moveTo(x + px * escala, y + py * escala) else camino.lineTo(x + px * escala, y + py * escala)
                }
                canvas.drawPath(camino, lapiz)
            }
        }
    }
}
