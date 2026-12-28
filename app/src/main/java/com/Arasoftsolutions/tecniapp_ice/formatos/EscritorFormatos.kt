package com.Arasoftsolutions.tecniapp_ice.formatos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.ss.util.WorkbookUtil
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.OutputStream
import java.util.Locale
import kotlin.math.max

private val SUELTOS = setOf(Estilo.TITULO, Estilo.NOTA, Estilo.LIBRE)
private val A_LA_IZQUIERDA = setOf(Estilo.CELDA, Estilo.ROTULO, Estilo.DATO, Estilo.LIBRE)

internal class FormatoPdf(private val context: Context) {
    private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT
    private val fuerte = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
    private val logo: Bitmap? = BitmapFactory.decodeResource(context.resources, R.drawable.ice)
    private val tinta = Color.parseColor("#0E1B2A")
    private val apagado = Color.parseColor("#51606E")
    private val fondo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = Color.parseColor("#9AA5AF") }
    private val letras = mapOf(
        Estilo.TITULO to letra(12.5f, tinta, fuerte), Estilo.NOTA to letra(9f, apagado, media), Estilo.CABEZA to letra(8f, Color.WHITE, fuerte),
        Estilo.ROTULO to letra(8.5f, tinta, fuerte), Estilo.DATO to letra(9.5f, tinta, media), Estilo.CELDA to letra(9f, tinta, media),
        Estilo.CENTRO to letra(9f, tinta, media), Estilo.NUMERO to letra(9f, tinta, media), Estilo.TOTAL to letra(9.5f, tinta, fuerte), Estilo.LIBRE to letra(9f, tinta, media)
    )

    private fun letra(tam: Float, color: Int, tipo: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = tipo }

    fun escribir(formatos: List<Formato>, salida: OutputStream) {
        val pdf = PdfDocument()
        try {
            // Se arma dos veces: el total de páginas solo se sabe al terminar la primera.
            formatos.forEach { f ->
                val membrete = Membrete(context, if (f.vertical) 612f else 792f, if (f.vertical) 792f else 612f, MARGEN)
                val prueba = PdfDocument()
                val total = try { dibujar(prueba, f, membrete, 0) } finally { prueba.close() }
                dibujar(pdf, f, membrete, total)
            }
            pdf.writeTo(salida)
        } finally {
            pdf.close()
        }
    }

    private fun dibujar(pdf: PdfDocument, f: Formato, membrete: Membrete, total: Int): Int {
        val ancho = if (f.vertical) 612 else 792
        val alto = if (f.vertical) 792 else 612
        val abajo = alto - 38f
        val x = f.anchos.runningFold(MARGEN) { p, a -> p + a * (ancho - MARGEN * 2) / f.anchos.sum() }
        fun ancho(c: Celda) = x[c.c + c.n] - x[c.c]
        fun renglones(c: Celda) = letras.getValue(c.e).renglones((c.v as? Number)?.let { n -> n.toDouble().let { if (c.e == Estilo.CENTRO && it % 1 == 0.0) it.toLong().toString() else "%.2f".format(Locale.ROOT, it) } } ?: c.v.toString(), ancho(c) - 8f)
        val altos = f.filas.map { l -> max(16f, l.filter { it.f == 1 }.maxOfOrNull { renglones(it).size * (letras.getValue(it.e).textSize + 2f) + 6f } ?: 0f) }
        var pagina = 0
        var y = 0f
        lateinit var hoja: PdfDocument.Page
        lateinit var lienzo: Canvas

        fun abrir() {
            hoja = pdf.startPage(PdfDocument.PageInfo.Builder(ancho, alto, pdf.pages.size + 1).create())
            lienzo = hoja.canvas
            pagina++
            y = MARGEN
        }
        fun cerrar() {
            membrete.pie(lienzo, pagina, total)
            pdf.finishPage(hoja)
        }
        fun fila(i: Int) {
            f.filas[i].forEach { c ->
                val w = ancho(c)
                val h = altos.subList(i, i + c.f).sum()
                val caja = RectF(x[c.c], y, x[c.c] + w, y + h)
                when (c.e) {
                    Estilo.CABEZA -> "#005DAA"
                    Estilo.ROTULO, Estilo.TOTAL -> "#EAF2F9"
                    else -> null
                }?.let { fondo.color = Color.parseColor(it); lienzo.drawRect(caja, fondo) }
                if (c.e !in SUELTOS) lienzo.drawRect(caja, linea)
                val p = letras.getValue(c.e)
                val r = renglones(c)
                val salto = p.textSize + 2f
                val base = y + (h - r.size * salto) / 2 + p.textSize
                r.forEachIndexed { n, t -> lienzo.drawText(t, if (c.e in A_LA_IZQUIERDA) caja.left + 4f else caja.centerX() - p.measureText(t) / 2, base + n * salto, p) }
            }
            y += altos[i]
        }

        abrir()
        logo?.let { lienzo.drawBitmap(it, null, RectF(MARGEN, MARGEN - 6f, MARGEN + 42f * it.width / it.height, MARGEN + 36f), Paint(Paint.FILTER_BITMAP_FLAG)) }
        var i = 0
        // Lo que va unido por una celda alta no se separa entre páginas.
        while (i < f.filas.size) {
            val junto = f.filas[i].maxOf { it.f }
            if (y + altos.subList(i, i + junto).sum() > abajo) {
                cerrar()
                abrir()
                f.cabeza?.takeIf { i > it.last }?.forEach(::fila)
            }
            repeat(junto) { fila(i + it) }
            i += junto
        }
        cerrar()
        return pagina
    }

    private companion object { const val MARGEN = 28f }
}

internal object FormatoExcel {
    fun escribir(formatos: List<Formato>, salida: OutputStream) = XSSFWorkbook().use { libro ->
        val estilos = Estilo.values().associateWith { estilo(libro, it) }
        formatos.forEach { f ->
            val hoja = libro.createSheet(WorkbookUtil.createSafeSheetName(f.hoja.take(31)))
            hoja.isDisplayGridlines = false
            f.anchos.forEachIndexed { i, a -> hoja.setColumnWidth(i, (a + 1) * 256) }
            val filas = f.filas.map { l ->
                val alto = l.filter { it.f == 1 }.maxOfOrNull { c -> renglones(c.v.toString(), f.anchos.subList(c.c, c.c + c.n).sum() * 1.05) } ?: 1
                hoja.createRow(hoja.physicalNumberOfRows).apply { heightInPoints = max(18f, alto * 15f + 3f) }
            }
            f.filas.forEachIndexed { i, l ->
                l.forEach { c ->
                    for (a in 0 until c.f) for (b in 0 until c.n) filas[i + a].createCell(c.c + b).cellStyle = estilos.getValue(c.e)
                    filas[i].getCell(c.c).let { celda -> (c.v as? Number)?.let { celda.setCellValue(it.toDouble()) } ?: celda.setCellValue(c.v.toString()) }
                    if (c.n > 1 || c.f > 1) hoja.addMergedRegion(CellRangeAddress(i, i + c.f - 1, c.c, c.c + c.n - 1))
                }
            }
            hoja.fitToPage = true
            hoja.printSetup.apply { landscape = !f.vertical; fitWidth = 1; fitHeight = 0 }
        }
        libro.write(salida)
    }

    /** Renglones que ocupa un texto en una celda de ese ancho, en letras. */
    private fun renglones(texto: String, ancho: Double): Int {
        var r = 1
        var x = 0
        texto.split(Regex("\\s+")).forEach { p ->
            if (x > 0 && x + 1 + p.length > ancho) { r++; x = 0 }
            x += (if (x > 0) 1 else 0) + p.length
            if (p.length > ancho) { r += (p.length / ancho).toInt(); x = (p.length % ancho).toInt() }
        }
        return r
    }

    private fun estilo(libro: XSSFWorkbook, e: Estilo): XSSFCellStyle = libro.createCellStyle().apply {
        setFont(libro.createFont().apply {
            fontName = "Calibri"
            fontHeightInPoints = if (e == Estilo.CABEZA) 10 else 11
            bold = e in setOf(Estilo.TITULO, Estilo.CABEZA, Estilo.ROTULO, Estilo.TOTAL)
            setColor(XSSFColor(if (e == Estilo.CABEZA) byteArrayOf(-1, -1, -1) else byteArrayOf(0x0E, 0x1B, 0x2A), null))
        })
        when (e) {
            Estilo.CABEZA -> byteArrayOf(0, 0x5D, 0xAA.toByte())
            Estilo.ROTULO, Estilo.TOTAL -> byteArrayOf(0xDC.toByte(), 0xEA.toByte(), 0xF6.toByte())
            else -> null
        }?.let { setFillForegroundColor(XSSFColor(it, null)); fillPattern = FillPatternType.SOLID_FOREGROUND }
        if (e !in SUELTOS) { borderTop = BorderStyle.THIN; borderBottom = BorderStyle.THIN; borderLeft = BorderStyle.THIN; borderRight = BorderStyle.THIN }
        alignment = if (e in A_LA_IZQUIERDA) HorizontalAlignment.LEFT else HorizontalAlignment.CENTER
        verticalAlignment = VerticalAlignment.CENTER
        wrapText = true
        if (e == Estilo.NUMERO || e == Estilo.TOTAL) dataFormat = 2
    }
}
