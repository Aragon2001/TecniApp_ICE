package com.Arasoftsolutions.tecniapp_ice.ui.bienvenida

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.Arasoftsolutions.tecniapp_ice.R
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Línea eléctrica continua que recorre la bienvenida, el ingreso y el arranque.
 *
 * [posicion] es el avance (0 = primera escena). Al moverse corre el paisaje, avanza la energía por
 * el cable y pasa el día: pueblo, avería, cuadrilla en camino y, de noche, la luminaria encendida.
 * Las animaciones son finitas para no gastar batería con la pantalla quieta.
 */
class PaisajeView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var posicion = 0f
        set(value) {
            field = value.coerceIn(0f, ESCENAS - 1f)
            invalidate()
        }

    /** Avance del destello que recorre el cable; en -1 no se dibuja. */
    private var destello = -1f
    private var animador: ValueAnimator? = null

    private val cielos = intArrayOf(
        R.color.paisaje_cielo_1, R.color.paisaje_cielo_2, R.color.paisaje_cielo_3, R.color.paisaje_cielo_4
    ).map { color(it) }
    private val lomaLejos = color(R.color.paisaje_loma_lejos)
    private val lomaCerca = color(R.color.paisaje_loma_cerca)
    private val suelo = color(R.color.paisaje_suelo)
    private val objeto = color(R.color.paisaje_objeto)
    private val sombra = color(R.color.paisaje_sombra)
    private val apagado = color(R.color.paisaje_apagado)
    private val cable = color(R.color.paisaje_cable)
    private val energia = color(R.color.marca_rayo)

    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val camino = Path()
    private val densidad = resources.displayMetrics.density

    /** Unidad de dibujo: los objetos crecen con la pantalla, con un tope en tabletas. */
    private var u = 1f
    private var piso = 0f

    private fun color(id: Int) = ContextCompat.getColor(context, id)

    fun lanzarDestello() {
        animador?.cancel()
        animador = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_400L
            interpolator = DecelerateInterpolator(1.2f)
            addUpdateListener {
                destello = it.animatedValue as Float
                if (it.animatedFraction >= 1f) destello = -1f
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animador?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        u = min(min(w / 360f, h / 330f), 1.9f * densidad)
        piso = h - 34f * u
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val i = floor(posicion).toInt().coerceAtMost(ESCENAS - 2)
        val cielo = ColorUtils.blendARGB(cielos[i], cielos[i + 1], posicion - i)
        relleno.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(), cielo, ColorUtils.blendARGB(cielo, lomaLejos, 0.55f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), relleno)
        relleno.shader = null

        astros(canvas)
        loma(canvas, lomaLejos, 0.25f, 96f, 26f, 260f)
        loma(canvas, lomaCerca, 0.5f, 58f, 18f, 190f)
        relleno.color = suelo
        canvas.drawRect(0f, piso, width.toFloat(), height.toFloat(), relleno)

        for (escena in 0 until ESCENAS) {
            val x = (escena - posicion) * width + width * CENTRO
            if (x < -width * 0.7f || x > width * 1.7f) continue
            canvas.save()
            canvas.translate(x, piso)
            canvas.scale(u, u)
            // 1 cuando la escena está de frente; cada objeto se enciende o entra con este valor.
            val presencia = (1f - kotlin.math.abs(escena - posicion) * 1.6f).coerceIn(0f, 1f)
            when (escena) {
                0 -> pueblo(canvas)
                1 -> averia(canvas, presencia)
                2 -> camion(canvas)
                else -> luminaria(canvas, presencia)
            }
            canvas.restore()
        }
        tendido(canvas)
    }

    private fun astros(canvas: Canvas) {
        val noche = (posicion - 1.8f).coerceIn(0f, 1f)
        if (noche > 0f) {
            relleno.color = ColorUtils.setAlphaComponent(objeto, (noche * 200).toInt())
            for (n in 0 until 26) {
                val x = ((n * 73 + 31) % 100) / 100f * width - posicion * 6f * u
                val y = ((n * 47 + 13) % 100) / 100f * piso * 0.55f
                canvas.drawCircle((x + width) % width, y, (if (n % 5 == 0) 1.7f else 1f) * u, relleno)
            }
        }
        // El sol baja mientras se avanza.
        val sol = (1f - posicion / 1.7f).coerceIn(0f, 1f)
        if (sol > 0f) {
            relleno.color = ColorUtils.setAlphaComponent(energia, (sol * 235).toInt())
            canvas.drawCircle(width * 0.80f - posicion * 30f * u, piso * 0.34f + (1f - sol) * piso * 0.55f, 21f * u, relleno)
        }
    }

    private fun loma(canvas: Canvas, tono: Int, parallax: Float, alto: Float, onda: Float, periodo: Float) {
        relleno.color = tono
        camino.rewind()
        camino.moveTo(0f, height.toFloat())
        val corrido = posicion * width * parallax
        var x = 0f
        val paso = 8f * densidad
        while (x <= width + paso) {
            val t = (x + corrido) / (periodo * u)
            val y = piso - (alto + onda * sin(t * 2f * PI.toFloat()) + onda * 0.5f * sin(t * 4.6f + 1f)) * u
            camino.lineTo(x, y)
            x += paso
        }
        camino.lineTo(width.toFloat(), height.toFloat())
        camino.close()
        canvas.drawPath(camino, relleno)
    }

    // ── Tendido ──

    private fun posteX(k: Int) = (k * PASO - 0.12f - posicion) * width

    private fun tendido(canvas: Canvas) {
        val alto = min(232f * u, piso - 26f * u)
        val cruceta = piso - alto
        val brazo = 30f * u
        // La energía llega hasta la mitad de la pantalla, así que avanza junto con quien desliza.
        val frente = width * 0.62f
        val ultimo = (ESCENAS / PASO).toInt() + 2
        for (k in -1..ultimo) {
            val x0 = posteX(k)
            val x1 = posteX(k + 1)
            if (x1 < -brazo * 2 || x0 > width + brazo * 2) continue
            for (lado in intArrayOf(-1, 1)) {
                val a = x0 + lado * brazo * 0.8f
                val b = x1 + lado * brazo * 0.8f
                val y = cruceta - 9f * u
                val comba = 30f * u
                curva(a, b, y, comba)
                trazo.strokeWidth = 1.8f * u
                trazo.color = cable
                canvas.drawPath(camino, trazo)
                if (lado == 1) {
                    canvas.save()
                    canvas.clipRect(0f, 0f, frente, height.toFloat())
                    trazo.strokeWidth = 2.8f * u
                    trazo.color = energia
                    canvas.drawPath(camino, trazo)
                    canvas.restore()
                    val fx = if (destello >= 0f) destello * (width + 40f * u) - 20f * u else frente
                    if (fx in a..b) {
                        val t = (fx - a) / (b - a)
                        chispa(canvas, fx, y + 4f * comba * t * (1f - t) * 0.5f)
                    }
                }
            }
        }
        for (k in -1..ultimo) {
            val x = posteX(k)
            if (x in -brazo * 2..width + brazo * 2) poste(canvas, x, cruceta, brazo)
        }
    }

    private fun curva(a: Float, b: Float, y: Float, comba: Float) {
        camino.rewind()
        camino.moveTo(a, y)
        camino.quadTo((a + b) / 2f, y + comba, b, y)
    }

    private fun chispa(canvas: Canvas, x: Float, y: Float) {
        for ((radio, alfa) in HALOS) {
            relleno.color = ColorUtils.setAlphaComponent(energia, alfa)
            canvas.drawCircle(x, y, radio * u, relleno)
        }
    }

    private fun poste(canvas: Canvas, x: Float, cruceta: Float, brazo: Float) {
        relleno.color = objeto
        canvas.drawRoundRect(x - 3.4f * u, cruceta - 6f * u, x + 3.4f * u, piso, 2f * u, 2f * u, relleno)
        canvas.drawRoundRect(x - brazo, cruceta, x + brazo, cruceta + 6.5f * u, 3f * u, 3f * u, relleno)
        for (lado in intArrayOf(-1, 1)) {
            val c = x + lado * brazo * 0.8f
            canvas.drawRoundRect(c - 3f * u, cruceta - 9f * u, c + 3f * u, cruceta, 1.5f * u, 1.5f * u, relleno)
        }
    }

    // ── Escenas: origen en el suelo, unidades de 360 de ancho ──

    private fun casa(canvas: Canvas, x: Float, ancho: Float, alto: Float, luz: Float) {
        relleno.color = objeto
        canvas.drawRect(x, -alto, x + ancho, 0f, relleno)
        relleno.color = sombra
        camino.rewind()
        camino.moveTo(x - 7f, -alto)
        camino.lineTo(x + ancho / 2f, -alto - ancho * 0.42f)
        camino.lineTo(x + ancho + 7f, -alto)
        camino.close()
        canvas.drawPath(camino, relleno)
        relleno.color = ColorUtils.blendARGB(apagado, energia, luz)
        val v = ancho * 0.22f
        canvas.drawRoundRect(x + ancho * 0.16f, -alto * 0.72f, x + ancho * 0.16f + v, -alto * 0.72f + v, 2f, 2f, relleno)
        canvas.drawRoundRect(x + ancho * 0.62f, -alto * 0.72f, x + ancho * 0.62f + v, -alto * 0.72f + v, 2f, 2f, relleno)
        relleno.color = apagado
        canvas.drawRect(x + ancho * 0.40f, -alto * 0.40f, x + ancho * 0.60f, 0f, relleno)
    }

    private fun arbol(canvas: Canvas, x: Float, alto: Float) {
        relleno.color = suelo
        canvas.drawRect(x - 2f, -alto * 0.4f, x + 2f, 0f, relleno)
        canvas.drawOval(x - alto * 0.27f, -alto, x + alto * 0.27f, -alto * 0.28f, relleno)
    }

    private fun pueblo(canvas: Canvas) {
        arbol(canvas, -88f, 62f)
        casa(canvas, -68f, 54f, 44f, 1f)
        casa(canvas, 40f, 48f, 38f, 1f)
        casa(canvas, -14f, 62f, 62f, 1f)
        arbol(canvas, 104f, 50f)
    }

    private fun averia(canvas: Canvas, presencia: Float) {
        arbol(canvas, 66f, 66f)
        casa(canvas, -40f, 78f, 58f, luz = 0f)
        // El aviso sale de la casa sin luz.
        canvas.save()
        canvas.translate(0f, -122f + (1f - presencia) * 34f)
        canvas.scale(0.6f + 0.4f * presencia, 0.6f + 0.4f * presencia)
        relleno.color = ColorUtils.setAlphaComponent(objeto, (presencia * 255).toInt())
        canvas.drawRoundRect(-72f, -27f, 72f, 27f, 12f, 12f, relleno)
        camino.rewind()
        camino.moveTo(-8f, 26f); camino.lineTo(8f, 26f); camino.lineTo(0f, 37f); camino.close()
        canvas.drawPath(camino, relleno)
        relleno.color = ColorUtils.setAlphaComponent(energia, (presencia * 255).toInt())
        canvas.drawRoundRect(-63f, -18f, -27f, 18f, 9f, 9f, relleno)
        relleno.color = ColorUtils.setAlphaComponent(suelo, (presencia * 255).toInt())
        rayo(canvas, -45f, 0f, 0.62f)
        canvas.drawRoundRect(-18f, -13f, 56f, -5f, 4f, 4f, relleno)
        relleno.color = ColorUtils.setAlphaComponent(sombra, (presencia * 255).toInt())
        canvas.drawRoundRect(-18f, 4f, 34f, 11f, 3.5f, 3.5f, relleno)
        canvas.restore()
    }

    private fun rayo(canvas: Canvas, x: Float, y: Float, escala: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(escala, escala)
        camino.rewind()
        camino.moveTo(-4f, -18f); camino.lineTo(9f, -18f); camino.lineTo(4f, -6f); camino.lineTo(12f, -6f)
        camino.lineTo(-7f, 18f); camino.lineTo(-3f, 2f); camino.lineTo(-11f, 2f); camino.close()
        canvas.drawPath(camino, relleno)
        canvas.restore()
    }

    private fun camion(canvas: Canvas) {
        arbol(canvas, 112f, 54f)
        // Brazo hidráulico y canasta
        trazo.color = sombra
        trazo.strokeWidth = 7f
        camino.rewind()
        camino.moveTo(-34f, -44f); camino.lineTo(-4f, -98f); camino.lineTo(50f, -128f)
        canvas.drawPath(camino, trazo)
        relleno.color = energia
        canvas.drawRoundRect(42f, -130f, 70f, -104f, 4f, 4f, relleno)
        relleno.color = objeto
        canvas.drawCircle(56f, -141f, 8f, relleno)
        relleno.color = energia
        canvas.drawArc(46.5f, -152f, 65.5f, -133f, 180f, 180f, true, relleno)
        // Caja y cabina
        relleno.color = objeto
        canvas.drawRoundRect(-78f, -46f, 28f, -13f, 5f, 5f, relleno)
        canvas.drawRoundRect(24f, -62f, 78f, -13f, 9f, 9f, relleno)
        relleno.color = apagado
        canvas.drawRoundRect(47f, -54f, 72f, -36f, 4f, 4f, relleno)
        relleno.color = energia
        canvas.drawRect(-78f, -31f, 78f, -25f, relleno)
        for (x in floatArrayOf(-48f, 48f)) {
            relleno.color = suelo
            canvas.drawCircle(x, -11f, 14f, relleno)
            relleno.color = sombra
            canvas.drawCircle(x, -11f, 6f, relleno)
            // Las ruedas giran con el deslizamiento.
            canvas.save()
            canvas.rotate(posicion * 720f, x, -11f)
            relleno.color = suelo
            canvas.drawRect(x - 5f, -12f, x + 5f, -10f, relleno)
            canvas.restore()
        }
    }

    private fun luminaria(canvas: Canvas, presencia: Float) {
        // Haz de luz
        relleno.shader = LinearGradient(
            0f, -150f, 0f, 0f,
            ColorUtils.setAlphaComponent(energia, (presencia * 150).toInt()), ColorUtils.setAlphaComponent(energia, 0),
            Shader.TileMode.CLAMP
        )
        camino.rewind()
        camino.moveTo(-28f, -146f); camino.lineTo(-6f, -146f); camino.lineTo(62f, 0f); camino.lineTo(-96f, 0f); camino.close()
        canvas.drawPath(camino, relleno)
        relleno.shader = null
        // Poste curvo
        trazo.color = objeto
        trazo.strokeWidth = 6f
        camino.rewind()
        camino.moveTo(84f, 0f); camino.lineTo(84f, -120f); camino.quadTo(84f, -154f, 46f, -154f); camino.lineTo(0f, -154f)
        canvas.drawPath(camino, trazo)
        relleno.color = objeto
        canvas.drawRoundRect(-34f, -161f, 4f, -147f, 6f, 6f, relleno)
        relleno.color = ColorUtils.blendARGB(apagado, energia, presencia)
        canvas.drawRoundRect(-29f, -149f, -4f, -144f, 2f, 2f, relleno)
        // Planilla: las filas se completan solas al llegar.
        relleno.color = objeto
        canvas.drawRoundRect(-62f, -92f, 26f, -10f, 7f, 7f, relleno)
        for (fila in 0 until 4) {
            val lleno = (presencia * 4f - fila).coerceIn(0f, 1f)
            val y = -78f + fila * 17f
            relleno.color = sombra
            canvas.drawRoundRect(-52f, y, 16f, y + 8f, 4f, 4f, relleno)
            if (lleno > 0f) {
                relleno.color = if (fila == 3) energia else lomaLejos
                canvas.drawRoundRect(-52f, y, -52f + (34f + fila * 11f).coerceAtMost(68f) * lleno, y + 8f, 4f, 4f, relleno)
            }
        }
    }

    companion object {
        const val ESCENAS = 4

        /** Separación entre postes y centro de cada escena, en anchos de pantalla. */
        private const val PASO = 1f
        private const val CENTRO = 0.48f
        private val HALOS = listOf(15f to 40, 9f to 90, 4.5f to 255)
    }
}
