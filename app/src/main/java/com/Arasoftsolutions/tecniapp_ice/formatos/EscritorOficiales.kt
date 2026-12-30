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
import org.apache.poi.ss.usermodel.PageMargin
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.ss.util.WorkbookUtil
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFClientAnchor
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.OutputStream
import java.util.Base64
import kotlin.math.roundToInt

private const val EMU_POR_PUNTO = 12_700f

/** Dibuja las hojas del ICE con sus medidas, letras y bordes, sin nada de TecniApp. Igual que `dibujarOficiales` en la web. */
internal class OficialPdf(context: Context) {
    private val plantillas = Plantillas.leer(context)
    /** Android usa su propia letra en lugar de Arial, que es de pago; las medidas son casi las mismas. */
    private val normal = Typeface.create("arial", Typeface.NORMAL)
    private val negrita = Typeface.create("arial", Typeface.BOLD)
    /** La cursiva del ICE es de Microsoft y no se puede incluir: esta es libre y mide lo mismo (`licencias/`). */
    private val corsiva = ResourcesCompat.getFont(context, R.font.tecni_corsiva)
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)

    fun escribir(l: List<Oficial>, salida: OutputStream) {
        val pdf = PdfDocument()
        try {
            l.map(plantillas::armar).forEach { dibujar(pdf, it) }
            pdf.writeTo(salida)
        } finally {
            pdf.close()
        }
    }

    private fun dibujar(pdf: PdfDocument, h: HojaArmada) {
        val papel = h.papel
        val (arriba, derecha, abajo, izquierda) = papel.margen
        val anchos = h.anchos.map { it * 0.75f }
        val libreX = papel.ancho - izquierda - derecha
        val libreY = papel.alto - arriba - abajo
        val z = if (papel.ajustar) minOf(1f, libreX / anchos.sum(), libreY / h.altos.sum()) else papel.escala / 100f
        // Lo que no cabe en una página sigue en la otra, por filas completas.
        val paginas = mutableListOf<IntRange>()
        var desde = 0
        var y = 0f
        h.altos.forEachIndexed { i, a -> if ((y + a) * z > libreY + 0.5f) { paginas.add(desde until i); desde = i; y = a } else y += a }
        paginas.add(desde until h.altos.size)
        val fotos = h.imagenes.map { Base64.getDecoder().decode(it.datos).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) } }
        paginas.forEach { filas ->
            val hoja = pdf.startPage(PdfDocument.PageInfo.Builder(papel.ancho.roundToInt(), papel.alto.roundToInt(), pdf.pages.size + 1).create())
            pagina(hoja.canvas, h, filas, z, anchos, izquierda + if (papel.centroH) (libreX - anchos.sum() * z) / 2 else 0f, arriba, libreY, fotos)
            pdf.finishPage(hoja)
        }
    }

    private fun pagina(lienzo: Canvas, h: HojaArmada, filas: IntRange, z: Float, anchos: List<Float>, x0: Float, arriba: Float, libreY: Float, fotos: List<Bitmap?>) {
        val a = filas.first
        val y0 = arriba + if (h.papel.centroV) ((libreY - h.altos.slice(filas).sum() * z) / 2).coerceAtLeast(0f) else 0f
        val xs = anchos.runningFold(x0) { p, w -> p + w * z }
        val ys = h.altos.subList(a, h.altos.size).runningFold(y0) { p, w -> p + w * z }
        fun y(f: Int) = ys[(f - a).coerceIn(0, ys.lastIndex)]
        val celdas = h.celdas.filter { it.f in filas }
        fun unida(c: CeldaOficial) = h.unidas.firstOrNull { c.f in it[0]..it[2] && c.c in it[1]..it[3] }
        celdas.forEach { c ->
            val fondo = c.e.fondo ?: return@forEach
            val u = unida(c)
            if (u != null && (u[0] != c.f || u[1] != c.c)) return@forEach
            pincel.color = Color.parseColor("#$fondo")
            lienzo.drawRect(xs[c.c], y(c.f), xs[c.c2 + 1], y(c.f2 + 1), pincel)
        }
        h.imagenes.forEachIndexed { n, i ->
            val (f1, c1, dx1, dy1) = i.esquinas
            val (f2, c2, dx2, dy2) = i.esquinas.drop(4)
            val e = z / EMU_POR_PUNTO
            fotos[n]?.takeIf { f1 in filas }?.let { lienzo.drawBitmap(it, null, RectF(xs[c1] + dx1 * e, y(f1) + dy1 * e, xs[c2] + dx2 * e, y(f2) + dy2 * e), pincel) }
        }
        pincel.color = Color.BLACK
        celdas.forEach { c ->
            val u = unida(c)
            val (t, r, b, i) = c.e.bordes
            fun raya(g: String, xa: Float, ya: Float, xb: Float, yb: Float, adentro: Boolean) {
                if (g == "NONE" || adentro) return
                pincel.strokeWidth = (when (g) { "THICK" -> 2.25f; "MEDIUM" -> 1.5f; else -> 0.6f }) * z
                lienzo.drawLine(xa, ya, xb, yb, pincel)
            }
            raya(t, xs[c.c], y(c.f), xs[c.c + 1], y(c.f), u != null && c.f > u[0])
            raya(b, xs[c.c], y(c.f + 1), xs[c.c + 1], y(c.f + 1), u != null && c.f < u[2])
            raya(i, xs[c.c], y(c.f), xs[c.c], y(c.f + 1), u != null && c.c > u[1])
            raya(r, xs[c.c + 1], y(c.f), xs[c.c + 1], y(c.f + 1), u != null && c.c < u[3])
        }
        celdas.filter { it.texto.isNotEmpty() }.forEach { texto(lienzo, it, xs[it.c], y(it.f), xs[it.hasta + 1] - xs[it.c], y(it.f2 + 1) - y(it.f), z) }
    }

    private fun texto(lienzo: Canvas, c: CeldaOficial, x: Float, y: Float, ancho: Float, alto: Float, z: Float) {
        val m = 2 * z
        val cabe = ancho - m * 2
        val t = c.texto.replace('\u00a0', ' ').trimEnd('\n')
        letra.typeface = if (c.e.letra == "Monotype Corsiva") corsiva else if (c.e.negrita) negrita else normal
        letra.isFakeBoldText = c.e.negrita && letra.typeface === corsiva
        letra.color = Color.parseColor("#${c.e.color ?: "000000"}")
        letra.textSize = c.e.tam * z
        fun partir() = if (c.e.ajusta) t.split('\n').flatMap { parrafo(it, cabe) } else t.split('\n')
        var r = partir()
        fun pasa() = r.size * letra.textSize * SALTO > alto + 1
        // El encabezado de la boleta trae renglones que Excel esconde por la altura de la fila: aquí se juntan para que se lean.
        if (!c.puesto && c.e.ajusta && pasa()) r = parrafo(t.trim().replace(Regex("\\s+"), " "), cabe)
        // Lo que llena TecniApp se encoge hasta caber; los demás textos del formato quedan como están.
        if (c.puesto || (c.e.ajusta && pasa())) while (letra.textSize > 3.5f && (pasa() || r.any { letra.measureText(it) > cabe })) { letra.textSize -= 0.25f; r = partir() }
        val salto = letra.textSize * SALTO
        val arriba = when (c.e.vertical) { "TOP" -> m / 2; "CENTER", "JUSTIFY" -> (alto - r.size * salto) / 2; else -> alto - r.size * salto - m / 2 }
        r.forEachIndexed { i, s ->
            val base = y + arriba + salto * i + letra.textSize * 0.93f
            when {
                c.e.horizontal == "CENTER" -> s.trim().let { lienzo.drawText(it, x + (ancho - letra.measureText(it)) / 2, base, letra) }
                c.e.horizontal == "RIGHT" || (c.e.horizontal == null && c.v is Number) -> s.trim().let { lienzo.drawText(it, x + ancho - m - letra.measureText(it), base, letra) }
                else -> lienzo.drawText(s, x + m, base, letra)
            }
        }
    }

    private fun parrafo(t: String, cabe: Float): List<String> {
        val salida = mutableListOf<String>()
        var linea = ""
        t.split(' ').forEach { p ->
            val junta = if (linea.isEmpty() && salida.isEmpty()) p else if (linea.isEmpty()) p else "$linea $p"
            if (linea.isNotBlank() && letra.measureText(junta) > cabe) { salida += linea; linea = p } else linea = if (linea.isEmpty() && p.isEmpty()) " " else junta
        }
        return salida + linea
    }

    private companion object { const val SALTO = 1.17f }
}

/** El Excel de las hojas del ICE, con el mismo aspecto del archivo original. Igual que `libroOficial.ts`. */
internal object OficialExcel {
    fun escribir(plantillas: Plantillas, l: List<Oficial>, salida: OutputStream) = XSSFWorkbook().use { libro ->
        val estilos = HashMap<Triple<EstiloOficial, Boolean, Boolean>, XSSFCellStyle>()
        val fotos = HashMap<String, Int>()
        l.map(plantillas::armar).forEach { h ->
            val hoja = libro.createSheet(WorkbookUtil.createSafeSheetName(h.nombre.take(31)))
            h.anchos.forEachIndexed { i, a -> hoja.setColumnWidth(i, (a * 256 / 7.0).roundToInt()) }
            val filas = h.altos.mapIndexed { i, a -> hoja.createRow(i).apply { heightInPoints = a } }
            h.celdas.forEach { c ->
                val encoger = c.puesto && !c.e.ajusta && c.hasta == c.c2
                filas[c.f].createCell(c.c).apply {
                    cellStyle = estilos.getOrPut(Triple(c.e, encoger, c.v is Number)) { estilo(libro, c.e, encoger) }
                    when (val v = c.v) { null -> Unit; is Number -> setCellValue(v.toDouble()); else -> setCellValue(v.toString()) }
                }
            }
            h.unidas.forEach { (a, b, c, d) -> hoja.addMergedRegion(CellRangeAddress(a, c, b, d)) }
            if (h.imagenes.isNotEmpty()) {
                val dibujo = hoja.createDrawingPatriarch()
                h.imagenes.forEach { i ->
                    val foto = fotos.getOrPut(i.datos) { libro.addPicture(Base64.getDecoder().decode(i.datos), if (i.tipo == "png") Workbook.PICTURE_TYPE_PNG else Workbook.PICTURE_TYPE_JPEG) }
                    val (f1, c1, dx1, dy1) = i.esquinas
                    val (f2, c2, dx2, dy2) = i.esquinas.drop(4)
                    dibujo.createPicture(XSSFClientAnchor(dx1, dy1, dx2, dy2, c1, f1, c2, f2), foto)
                }
            }
            val p = h.papel
            hoja.fitToPage = p.ajustar
            hoja.horizontallyCenter = p.centroH
            hoja.verticallyCenter = p.centroV
            hoja.printSetup.apply { landscape = true; paperSize = p.codigo.toShort(); if (p.ajustar) { fitWidth = 1; fitHeight = 1 } else scale = p.escala.toShort() }
            listOf(PageMargin.TOP, PageMargin.RIGHT, PageMargin.BOTTOM, PageMargin.LEFT).forEachIndexed { i, m -> hoja.setMargin(m, p.margen[i] / 72.0) }
        }
        libro.write(salida)
    }

    private fun color(c: String) = XSSFColor(ByteArray(3) { c.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, null)

    private fun estilo(libro: XSSFWorkbook, e: EstiloOficial, encoger: Boolean): XSSFCellStyle = libro.createCellStyle().apply {
        setFont(libro.createFont().apply {
            fontName = e.letra
            setFontHeight(e.tam.toDouble())
            bold = e.negrita
            italic = e.cursiva
            if (e.subrayado) underline = org.apache.poi.ss.usermodel.Font.U_SINGLE
            e.color?.let { setColor(color(it)) }
        })
        e.fondo?.let { setFillForegroundColor(color(it)); fillPattern = FillPatternType.SOLID_FOREGROUND }
        e.horizontal?.let { alignment = HorizontalAlignment.valueOf(it) }
        verticalAlignment = e.vertical?.let { VerticalAlignment.valueOf(it) } ?: VerticalAlignment.BOTTOM
        wrapText = e.ajusta
        shrinkToFit = encoger
        val (t, r, b, i) = e.bordes.map { BorderStyle.valueOf(it) }
        borderTop = t; borderRight = r; borderBottom = b; borderLeft = i
        when (e.numero) { "0" -> dataFormat = 1; "0.00" -> dataFormat = 2; "h:mm" -> dataFormat = 20; "m/d/yy" -> dataFormat = 14 }
    }
}
