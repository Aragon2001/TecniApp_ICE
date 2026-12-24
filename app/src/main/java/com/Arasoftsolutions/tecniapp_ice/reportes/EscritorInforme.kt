package com.Arasoftsolutions.tecniapp_ice.reportes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaExcel
import java.io.OutputStream

/** Hoja carta horizontal. Colores de día: el papel es blanco. */
internal class InformePdf(context: Context, private val informe: Informe) {
    private val pdf = PdfDocument()
    private val tinta = Color.parseColor("#0E1B2A")
    private val apagado = Color.parseColor("#51606E")
    private val fuerte = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
    private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT
    private val fondo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pCelda = letra(9f, tinta)
    private val pEtiqueta = letra(8.5f, apagado)
    private lateinit var hoja: PdfDocument.Page
    private lateinit var lienzo: Canvas
    private var y = 0f

    private fun letra(tam: Float, color: Int, tipo: Typeface = media) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = tipo }

    fun escribir(salida: OutputStream) = try {
        abrir()
        datos(informe.persona, letra(11f, tinta, fuerte), 24f)
        datos(informe.cifras, letra(17f, tinta, fuerte), 30f)
        informe.tablas.forEach(::tabla)
        firmas()
        cerrar()
        pdf.writeTo(salida)
    } finally {
        pdf.close()
    }

    private fun abrir() {
        hoja = pdf.startPage(PdfDocument.PageInfo.Builder(ANCHO, ALTO, pdf.pages.size + 1).create())
        lienzo = hoja.canvas
        fondo.color = Color.parseColor("#005DAA")
        if (hoja.info.pageNumber == 1) {
            lienzo.drawRect(0f, 0f, ANCHO.toFloat(), 62f, fondo)
            lienzo.drawText(informe.titulo, MARGEN, 28f, letra(18f, Color.WHITE, fuerte))
            lienzo.drawText("Instituto Costarricense de Electricidad · ${informe.periodo}", MARGEN, 47f, letra(10.5f, Color.parseColor("#D3E6F7")))
            y = 78f
        } else {
            lienzo.drawRect(0f, 0f, ANCHO.toFloat(), 6f, fondo)
            lienzo.drawText("${informe.titulo} · ${informe.periodo}", MARGEN, 24f, pEtiqueta)
            y = 34f
        }
    }

    private fun cerrar() {
        lienzo.drawText("Generado con TecniApp", MARGEN, ALTO - 18f, pEtiqueta)
        val texto = "Página ${hoja.info.pageNumber}"
        lienzo.drawText(texto, ANCHO - MARGEN - pEtiqueta.measureText(texto), ALTO - 18f, pEtiqueta)
        pdf.finishPage(hoja)
    }

    private fun reservar(alto: Float): Boolean {
        if (y + alto <= ALTO - 40f) return false
        cerrar()
        abrir()
        return true
    }

    /** Rótulos con su valor, cinco por renglón. */
    private fun datos(lista: List<Pair<String, String>>, letraValor: Paint, alto: Float) {
        val ancho = UTIL / 5
        lista.chunked(5).forEach { renglon ->
            reservar(alto + 14f)
            renglon.forEachIndexed { i, (etiqueta, valor) ->
                lienzo.drawText(etiqueta, MARGEN + i * ancho, y + 9f, pEtiqueta)
                lienzo.drawText(recortar(valor.ifBlank { "Sin dato" }, letraValor, ancho - 8f), MARGEN + i * ancho, y + alto - 1f, letraValor)
            }
            y += alto + 14f
        }
    }

    private fun tabla(t: Tabla) {
        val visibles = t.columnas.withIndex().filter { it.value.ancho > 0 }
        val escala = UTIL / visibles.sumOf { it.value.ancho.toDouble() }.toFloat()
        reservar(64f)
        y += 8f
        lienzo.drawText(t.titulo, MARGEN, y + 10f, letra(12f, tinta, fuerte))
        y += 17f
        val pCabeza = letra(9f, tinta, fuerte)
        fun cabeza() {
            fondo.color = Color.parseColor("#DCEAF6")
            lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + 20f, fondo)
            visibles.fold(MARGEN) { x, (_, c) ->
                val ancho = c.ancho * escala
                dibujar(c.titulo, x, ancho, y + 13.5f, pCabeza, c.numero)
                x + ancho
            }
            y += 20f
        }
        cabeza()
        if (t.filas.isEmpty()) {
            lienzo.drawText("Sin registros en este período.", MARGEN + 4f, y + 15f, pCelda)
            y += 24f
        }
        t.filas.forEachIndexed { n, valores ->
            val celdas = visibles.map { (i, c) -> partir(texto(valores[i]), pCelda, c.ancho * escala - 8f) }
            val alto = celdas.maxOf { it.size } * 11.5f + 8f
            if (reservar(alto)) cabeza()
            if (n % 2 == 1) {
                fondo.color = Color.parseColor("#F5F6F3")
                lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + alto, fondo)
            }
            visibles.foldIndexed(MARGEN) { k, x, (_, c) ->
                val ancho = c.ancho * escala
                celdas[k].forEachIndexed { r, renglon -> dibujar(renglon, x, ancho, y + 12f + r * 11.5f, pCelda, c.numero) }
                x + ancho
            }
            y += alto
            fondo.color = Color.parseColor("#D5D8D2")
            lienzo.drawRect(MARGEN, y - 0.5f, ANCHO - MARGEN, y, fondo)
        }
        y += 12f
    }

    private fun dibujar(texto: String, x: Float, ancho: Float, base: Float, p: Paint, aLaDerecha: Boolean) =
        lienzo.drawText(texto, if (aLaDerecha) x + ancho - 4f - p.measureText(texto) else x + 4f, base, p)

    private fun firmas() {
        if (informe.firmas.isEmpty()) return
        reservar(80f)
        val base = y + 52f
        fondo.color = apagado
        informe.firmas.forEachIndexed { i, quien ->
            val x = MARGEN + i * (ANCHO / 2f - 12f)
            lienzo.drawRect(x, base, x + 260f, base + 0.7f, fondo)
            lienzo.drawText(recortar(quien, pEtiqueta, 260f), x, base + 13f, pEtiqueta)
        }
    }

    private fun texto(v: Any?): String = when (v) {
        null -> ""
        is Double -> Informes.cantidad(v)
        else -> v.toString()
    }

    private fun recortar(texto: String, p: Paint, ancho: Float): String =
        if (p.measureText(texto) <= ancho) texto else texto.take(p.breakText(texto, true, ancho - 8f, null)) + "…"

    private fun partir(texto: String, p: Paint, ancho: Float): List<String> {
        val renglones = mutableListOf("")
        texto.replace('\n', ' ').split(' ').filter { it.isNotEmpty() }.forEach { palabra ->
            val junta = (renglones.last() + " " + palabra).trim()
            when {
                p.measureText(junta) <= ancho -> renglones[renglones.lastIndex] = junta
                else -> {
                    if (renglones.last().isEmpty()) renglones.removeAt(renglones.lastIndex)
                    renglones += recortar(palabra, p, ancho)
                }
            }
        }
        return if (renglones.size <= MAX_RENGLONES) renglones
        else renglones.take(MAX_RENGLONES - 1) + recortar(renglones[MAX_RENGLONES - 1] + " …", p, ancho)
    }

    private companion object {
        const val ANCHO = 792
        const val ALTO = 612
        const val MARGEN = 32f
        const val UTIL = ANCHO - 2 * MARGEN
        const val MAX_RENGLONES = 6
    }
}

/** Una hoja con las cifras y otra por tabla. Los números van como número para poder sumarlos. */
internal object InformeExcel {
    fun escribir(i: Informe, salida: OutputStream) = PlanillaExcel.libro(salida) { hoja ->
        hoja("Resumen", listOf("Dato", "Valor"), listOf(28, 40), listOf(listOf("Informe", i.titulo), listOf("Período", i.periodo)) + (i.persona + i.cifras).map { listOf(it.first, it.second) })
        i.tablas.forEach { t ->
            hoja(t.titulo, t.columnas.map { it.titulo }, t.columnas.map { c -> if (c.ancho > 0) (c.ancho / 6).toInt().coerceIn(10, 60) else 18 }, t.filas)
        }
    }
}
