package com.Arasoftsolutions.tecniapp_ice.User

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.R

/** Muestra la foto detrás de un círculo: se arrastra con un dedo y se acerca con dos. */
class EncuadreView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var foto: Bitmap? = null; private set
    var encuadre: Encuadre? = null; private set
    var alCambiar: () -> Unit = {}

    private val pincelFoto = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val velo = Paint().apply { color = ContextCompat.getColor(context, R.color.background); alpha = 190 }
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * resources.displayMetrics.density
        color = ContextCompat.getColor(context, R.color.ice_blue)
    }
    private val matriz = Matrix()
    private val fuera = Path()
    private var dedos = 0
    private var ultimoX = 0f
    private var ultimoY = 0f

    private val radio get() = minOf(width, height) / 2f - borde.strokeWidth
    private val lado get() = radio * 2

    private val gesto = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            encuadre?.run { acercar(zoom * d.scaleFactor, (d.focusX - width / 2f) / lado, (d.focusY - height / 2f) / lado) }
            cambio()
            return true
        }
    })

    fun mostrar(foto: Bitmap, encuadre: Encuadre) {
        this.foto = foto
        this.encuadre = encuadre
        cambio()
    }

    fun cambio() {
        invalidate()
        alCambiar()
    }

    override fun onSizeChanged(w: Int, h: Int, viejoW: Int, viejoH: Int) {
        fuera.reset()
        fuera.fillType = Path.FillType.EVEN_ODD
        fuera.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        fuera.addCircle(w / 2f, h / 2f, radio, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        pintar(canvas, width / 2f, height / 2f, lado)
        canvas.drawPath(fuera, velo)
        canvas.drawCircle(width / 2f, height / 2f, radio, borde)
    }

    private fun pintar(canvas: Canvas, cx: Float, cy: Float, lado: Float) {
        val f = foto ?: return
        val e = encuadre ?: return
        matriz.setTranslate(-f.width / 2f, -f.height / 2f)
        matriz.postRotate(90f * e.giro)
        matriz.postScale(e.escala(lado), e.escala(lado))
        matriz.postTranslate(cx + e.x * lado, cy + e.y * lado)
        canvas.drawBitmap(f, matriz, pincelFoto)
    }

    /** Lo que quedó dentro del círculo, como imagen cuadrada. */
    fun recortar(tamano: Int): Bitmap = Bitmap.createBitmap(tamano, tamano, Bitmap.Config.ARGB_8888).also {
        val lienzo = Canvas(it)
        lienzo.drawColor(Color.WHITE)
        pintar(lienzo, tamano / 2f, tamano / 2f, tamano.toFloat())
    }

    // El zoom y el giro tienen también controles propios, para quien no puede usar gestos.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val actual = encuadre ?: return false
        // Sin esto, arrastrar la foto hacia abajo cerraría la hoja.
        parent?.requestDisallowInterceptTouchEvent(true)
        gesto.onTouchEvent(e)
        val levantado = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        val activos = (0 until e.pointerCount).filter { it != levantado }
        val x = activos.map { e.getX(it) }.average().toFloat()
        val y = activos.map { e.getY(it) }.average().toFloat()
        if (e.actionMasked == MotionEvent.ACTION_MOVE && activos.size == dedos) {
            actual.mover((x - ultimoX) / lado, (y - ultimoY) / lado)
            cambio()
        }
        dedos = activos.size
        ultimoX = x
        ultimoY = y
        return true
    }
}
