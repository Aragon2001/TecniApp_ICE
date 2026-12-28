package com.Arasoftsolutions.tecniapp_ice.reportes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.formatos.Emisor
import com.Arasoftsolutions.tecniapp_ice.formatos.Membrete
import com.Arasoftsolutions.tecniapp_ice.formatos.renglones
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaExcel
import java.io.OutputStream

/** Hoja carta horizontal. Colores de día: el papel es blanco. */
internal class InformePdf(context: Context, private val informe: Informe) {
    private val membrete = Membrete(context, ANCHO.toFloat(), ALTO.toFloat(), MARGEN)
    private var pdf = PdfDocument()
    private var total = 0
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

    /** Se arma dos veces: el total de páginas solo se sabe al terminar la primera. */
    fun escribir(salida: OutputStream) {
        total = armar(null)
        armar(salida)
    }

    private fun armar(salida: OutputStream?): Int = try {
        pdf = PdfDocument()
        abrir()
        datos(informe.persona, letra(11f, tinta, fuerte), 24f)
        datos(informe.cifras, letra(17f, tinta, fuerte), 30f)
        informe.tablas.forEach(::tabla)
        firmas()
        cerrar()
        salida?.let(pdf::writeTo)
        pdf.pages.size
    } finally {
        pdf.close()
    }

    private fun abrir() {
        hoja = pdf.startPage(PdfDocument.PageInfo.Builder(ANCHO, ALTO, pdf.pages.size + 1).create())
        lienzo = hoja.canvas
        y = if (hoja.info.pageNumber == 1) membrete.primera(lienzo, informe.titulo, listOf("Período" to informe.periodo)) else membrete.siguiente(lienzo, "${informe.titulo} · ${informe.periodo}")
    }

    private fun cerrar() {
        membrete.pie(lienzo, hoja.info.pageNumber, total)
        pdf.finishPage(hoja)
    }

    private fun reservar(alto: Float): Boolean {
        if (y + alto <= ALTO - 42f) return false
        cerrar()
        abrir()
        return true
    }

    /** Rótulos con su valor, cinco por renglón. */
    private fun datos(lista: List<Pair<String, String>>, letraValor: Paint, alto: Float) {
        val ancho = UTIL / 5
        lista.chunked(5).forEach { renglon ->
            val renglones = renglon.map { letraValor.renglones(it.second.ifBlank { "Sin dato" }, ancho - 8f) }
            val salto = letraValor.textSize + 3f
            val extra = (renglones.maxOf { it.size } - 1) * salto
            reservar(alto + extra + 14f)
            renglon.forEachIndexed { i, (etiqueta, _) ->
                lienzo.drawText(etiqueta, MARGEN + i * ancho, y + 9f, pEtiqueta)
                renglones[i].forEachIndexed { n, r -> lienzo.drawText(r, MARGEN + i * ancho, y + alto - 1f + n * salto, letraValor) }
            }
            y += extra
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
        val titulos = visibles.map { (_, c) -> pCabeza.renglones(c.titulo, c.ancho * escala - 8f) }
        val altoCabeza = 20f + (titulos.maxOf { it.size } - 1) * 11.5f
        fun cabeza() {
            fondo.color = Color.parseColor("#DCEAF6")
            lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + altoCabeza, fondo)
            visibles.foldIndexed(MARGEN) { k, x, (_, c) ->
                val ancho = c.ancho * escala
                titulos[k].forEachIndexed { r, renglon -> dibujar(renglon, x, ancho, y + 13.5f + r * 11.5f, pCabeza, c.numero) }
                x + ancho
            }
            y += altoCabeza
        }
        cabeza()
        if (t.filas.isEmpty()) {
            lienzo.drawText("Sin registros en este período.", MARGEN + 4f, y + 15f, pCelda)
            y += 24f
        }
        t.filas.forEachIndexed { n, valores ->
            val celdas = visibles.map { (i, c) -> pCelda.renglones(texto(valores[i]), c.ancho * escala - 8f) }
            val total = celdas.maxOf { it.size }
            var desde = 0
            // Una fila más alta que la hoja sigue en la siguiente: nada queda cortado.
            while (desde < total) {
                val quedan = total - desde
                val caben = ((ALTO - 42f - y - 8f) / 11.5f).toInt()
                if (caben < minOf(quedan, FILA_JUNTA)) { cerrar(); abrir(); cabeza(); continue }
                val renglones = minOf(caben, quedan)
                val alto = renglones * 11.5f + 8f
                if (n % 2 == 1) {
                    fondo.color = Color.parseColor("#F5F6F3")
                    lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + alto, fondo)
                }
                visibles.foldIndexed(MARGEN) { k, x, (_, c) ->
                    val ancho = c.ancho * escala
                    celdas[k].drop(desde).take(renglones).forEachIndexed { r, renglon -> dibujar(renglon, x, ancho, y + 12f + r * 11.5f, pCelda, c.numero) }
                    x + ancho
                }
                y += alto
                desde += renglones
            }
            fondo.color = Color.parseColor("#D5D8D2")
            lienzo.drawRect(MARGEN, y - 0.5f, ANCHO - MARGEN, y, fondo)
        }
        y += 12f
    }

    private fun dibujar(texto: String, x: Float, ancho: Float, base: Float, p: Paint, aLaDerecha: Boolean) =
        lienzo.drawText(texto, if (aLaDerecha) x + ancho - 4f - p.measureText(texto) else x + 4f, base, p)

    private fun firmas() {
        val firmas = informe.firmas.ifEmpty { listOf("Elaborado por ${membrete.emisor.quien.ifEmpty { "TecniApp" }}", "Jefatura que revisa") }
        reservar(80f)
        val base = y + 52f
        fondo.color = apagado
        firmas.forEachIndexed { i, quien ->
            val x = MARGEN + i * (ANCHO / 2f - 12f)
            lienzo.drawRect(x, base, x + 260f, base + 0.7f, fondo)
            pEtiqueta.renglones(quien, 300f).forEachIndexed { n, r -> lienzo.drawText(r, x, base + 13f + n * 11f, pEtiqueta) }
        }
    }

    private fun texto(v: Any?): String = when (v) {
        null -> ""
        is Double -> Informes.cantidad(v)
        else -> v.toString()
    }

    private companion object {
        const val ANCHO = 792
        const val ALTO = 612
        const val MARGEN = 32f
        const val UTIL = ANCHO - 2 * MARGEN
        /** Renglones que no se separan de los demás de su fila si caben en la hoja siguiente. */
        const val FILA_JUNTA = 34
    }
}

/** Una hoja con las cifras y otra por tabla. Los números van como número para poder sumarlos. */
internal object InformeExcel {
    fun escribir(i: Informe, salida: OutputStream, emisor: Emisor) = PlanillaExcel.libro(salida) { hoja ->
        hoja("Resumen", listOf("Dato", "Valor"), listOf(28, 40), listOf(listOf("Institución", Emisor.INSTITUCION), listOf("Emitido", emisor.constancia(System.currentTimeMillis())), listOf("Informe", i.titulo), listOf("Período", i.periodo)) + (i.persona + i.cifras).map { listOf(it.first, it.second) })
        i.tablas.forEach { t ->
            hoja(t.titulo, t.columnas.map { it.titulo }, t.columnas.map { c -> if (c.ancho > 0) (c.ancho / 6).toInt().coerceIn(10, 60) else 18 }, t.filas)
        }
    }
}
