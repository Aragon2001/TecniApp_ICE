package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Firma
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Trabajador
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate

/** Lo que se imprime: una persona y un período. La diaria, la de guardia y la del equipo usan lo mismo. */
data class DocumentoPlanilla(
    val titulo: String,
    val periodo: String,
    val nombre: String,
    val cedula: String,
    val placa: String,
    val agencia: String,
    val tramos: List<TramoEntity>,
    val parametros: ParametrosJornada,
    val estado: EstadoPlanilla? = null,
    val firma: String? = null,
    val revisadoPor: String? = null,
    val atenciones: Int = tramos.count { it.esAtencion }
) {
    data class Fila(val t: TramoEntity, val horas: Horas)

    /**
     * Las horas de cada fila suman exactamente el total: si dos trabajos se cruzan, el rato común se
     * cuenta en el primero.
     */
    val filas: List<Fila>
    val total: Horas

    init {
        val previos = mutableListOf<Intervalo>()
        var acumulado = Horas()
        filas = tramos.filter { it.fin != null }.sortedBy { it.inicio }.map { t ->
            previos += t.intervalo(0)
            val hasta = CalculoJornada.clasificar(previos, parametros)
            Fila(t, Horas(hasta.ordinarias - acumulado.ordinarias, hasta.extras - acumulado.extras, hasta.feriado - acumulado.feriado))
                .also { acumulado = hasta }
        }
        total = acumulado
    }

    val nombreArchivo: String
        get() = "$titulo $nombre $periodo".paraBuscar().replace(Regex("[^a-z0-9]+"), "_").trim('_')

    companion object {
        fun de(yo: Trabajador, titulo: String, periodo: String, tramos: List<TramoEntity>, p: ParametrosJornada) =
            DocumentoPlanilla(titulo, periodo, yo.nombre, yo.cedula, yo.placa, yo.agencia, tramos, p)

        fun compas(t: TramoEntity): String =
            TecnicosSerializer.fromJson(t.participantesJson).joinToString { it.nombre }

        fun referencia(t: TramoEntity): String = listOfNotNull(
            t.referencia?.takeIf { t.esAtencion }?.let { "Caso $it" }, t.ordenSap?.let { "SAP $it" }
        ).joinToString(" · ")
    }
}

/** Hoja carta horizontal con tabla, totales y espacio de firmas. Colores de día: el papel es blanco. */
internal object PlanillaPdf {
    private const val ANCHO = 792
    private const val ALTO = 612
    private const val MARGEN = 32f
    private const val LIMITE = ALTO - 40f

    private class Columna(val titulo: String, val ancho: Float, val valor: (DocumentoPlanilla.Fila) -> String)

    private val columnas = listOf(
        Columna("Fecha", 48f) { LocalDate.parse(it.t.dia).corta() },
        Columna("Inicio", 36f) { it.t.inicio.hora() },
        Columna("Fin", 36f) { it.t.fin?.hora().orEmpty() },
        Columna("Labor", 158f) { listOfNotNull(it.t.labor, it.t.detalle).joinToString(". ") },
        Columna("Caso u orden", 84f) { DocumentoPlanilla.referencia(it.t) },
        Columna("Lugar", 98f) { it.t.lugar.orEmpty() },
        Columna("Participaron", 124f) { DocumentoPlanilla.compas(it.t) },
        Columna("Ord.", 48f) { reloj(it.horas.ordinarias) },
        Columna("Extra", 48f) { reloj(it.horas.extras) },
        Columna("Fer./desc.", 48f) { reloj(it.horas.feriado) }
    )

    private fun reloj(min: Int) = if (min == 0) "" else "%d:%02d".format(java.util.Locale.ROOT, min / 60, min % 60)

    fun escribir(context: Context, documentos: List<DocumentoPlanilla>, salida: OutputStream) {
        val pdf = PdfDocument()
        try {
            documentos.forEach { Hojas(context, pdf, it).dibujar() }
            pdf.writeTo(salida)
        } finally {
            pdf.close()
        }
    }

    private class Hojas(context: Context, private val pdf: PdfDocument, private val d: DocumentoPlanilla) {
        private val tinta = Color.parseColor("#0E1B2A")
        private val apagado = Color.parseColor("#51606E")
        private val azul = Color.parseColor("#005DAA")
        private val fuerte = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
        private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT
        private val fondo = Paint(Paint.ANTI_ALIAS_FLAG)
        private lateinit var hoja: PdfDocument.Page
        private lateinit var lienzo: Canvas
        private var y = 0f
        private var numero = 0

        private fun letra(tam: Float, color: Int, tipo: Typeface = media) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = tipo }

        private val pTitulo = letra(18f, Color.WHITE, fuerte)
        private val pSub = letra(10.5f, Color.parseColor("#D3E6F7"))
        private val pCabeza = letra(9f, tinta, fuerte)
        private val pCelda = letra(9f, tinta)
        private val pEtiqueta = letra(8.5f, apagado)
        private val pDato = letra(11f, tinta, fuerte)
        private val pCifra = letra(17f, tinta, fuerte)

        fun dibujar() {
            abrir()
            persona()
            cabezaTabla()
            if (d.filas.isEmpty()) {
                lienzo.drawText("Sin trabajos registrados en el período.", MARGEN, y + 16f, pCelda)
                y += 26f
            }
            d.filas.forEachIndexed(::fila)
            cierre()
            cerrar()
        }

        private fun abrir() {
            hoja = pdf.startPage(PdfDocument.PageInfo.Builder(ANCHO, ALTO, pdf.pages.size + 1).create())
            lienzo = hoja.canvas
            numero++
            fondo.color = azul
            if (numero == 1) {
                lienzo.drawRect(0f, 0f, ANCHO.toFloat(), 62f, fondo)
                lienzo.drawText(d.titulo, MARGEN, 28f, pTitulo)
                lienzo.drawText("Instituto Costarricense de Electricidad · ${d.periodo}", MARGEN, 47f, pSub)
                y = 78f
            } else {
                lienzo.drawRect(0f, 0f, ANCHO.toFloat(), 6f, fondo)
                lienzo.drawText("${d.nombre} · ${d.periodo}", MARGEN, 24f, pEtiqueta)
                y = 34f
            }
        }

        private fun cerrar() {
            lienzo.drawText("Generado con TecniApp", MARGEN, ALTO - 18f, pEtiqueta)
            val texto = "Página $numero"
            lienzo.drawText(texto, ANCHO - MARGEN - pEtiqueta.measureText(texto), ALTO - 18f, pEtiqueta)
            pdf.finishPage(hoja)
        }

        private fun reservar(alto: Float, conCabeza: Boolean = false) {
            if (y + alto <= LIMITE) return
            cerrar()
            abrir()
            if (conCabeza) cabezaTabla()
        }

        private fun persona() {
            listOf(
                "Trabajador" to d.nombre, "Cédula" to d.cedula, "Vehículo" to d.placa, "Agencia" to d.agencia,
                "Averías atendidas" to d.atenciones.toString()
            ).fold(MARGEN) { x, (etiqueta, valor) ->
                val ancho = if (etiqueta == "Trabajador") 230f else 124f
                lienzo.drawText(etiqueta, x, y + 9f, pEtiqueta)
                lienzo.drawText(recortar(valor.ifBlank { "Sin dato" }, pDato, ancho - 10f), x, y + 23f, pDato)
                x + ancho
            }
            y += 38f
        }

        private fun cabezaTabla() {
            fondo.color = Color.parseColor("#DCEAF6")
            lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + 20f, fondo)
            columnas.fold(MARGEN) { x, c ->
                lienzo.drawText(c.titulo, x + 4f, y + 13.5f, pCabeza)
                x + c.ancho
            }
            y += 20f
        }

        private fun fila(indice: Int, f: DocumentoPlanilla.Fila) {
            val celdas = columnas.map { partir(it.valor(f), pCelda, it.ancho - 8f) }
            val alto = celdas.maxOf { it.size } * 11.5f + 8f
            reservar(alto, conCabeza = true)
            if (indice % 2 == 1) {
                fondo.color = Color.parseColor("#F5F6F3")
                lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + alto, fondo)
            }
            columnas.foldIndexed(MARGEN) { i, x, c ->
                celdas[i].forEachIndexed { n, r -> lienzo.drawText(r, x + 4f, y + 12f + n * 11.5f, pCelda) }
                x + c.ancho
            }
            y += alto
            fondo.color = Color.parseColor("#D5D8D2")
            lienzo.drawRect(MARGEN, y - 0.5f, ANCHO - MARGEN, y, fondo)
        }

        private fun cierre() {
            reservar(158f)
            y += 14f
            val h = d.total
            listOf(
                "Total" to h.total, "Ordinarias" to h.ordinarias, "Extras" to h.extras, "Feriado o descanso" to h.feriado
            ).fold(MARGEN) { x, (etiqueta, valor) ->
                lienzo.drawText(duracionTexto(valor), x, y + 16f, pCifra)
                lienzo.drawText(etiqueta, x, y + 29f, pEtiqueta)
                x + 150f
            }
            y += 42f
            val p = d.parametros
            lienzo.drawText(
                "Jornada de ${com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto(p.entrada)} a ${com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto(p.salida)}, " +
                    "almuerzo de ${p.almuerzoMinutos} min. El tiempo de trabajos que se cruzan se cuenta una sola vez.",
                MARGEN, y + 6f, pEtiqueta
            )
            y += 12f
            val base = y + 62f
            fondo.color = apagado
            listOf(
                MARGEN to "Firma de ${d.nombre}",
                ANCHO / 2f + 20f to when {
                    d.revisadoPor != null && d.estado == EstadoPlanilla.APROBADA -> "Aprobada por ${d.revisadoPor}"
                    else -> "Firma de la jefatura"
                }
            ).forEach { (x, texto) ->
                lienzo.drawRect(x, base, x + 260f, base + 0.7f, fondo)
                lienzo.drawText(texto, x, base + 13f, pEtiqueta)
            }
            val trazos = Firma.deTexto(d.firma)
            val altoFirma = trazos.flatten().maxOfOrNull { it.second } ?: return
            val escala = minOf(0.24f, 54f / maxOf(altoFirma, 1))
            FirmaView.dibujar(lienzo, trazos, MARGEN, base - altoFirma * escala - 2f, escala, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.4f
                strokeCap = Paint.Cap.ROUND
                color = tinta
            })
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
    }

    private const val MAX_RENGLONES = 6
}

internal object PlanillaExcel {
    /** Una hoja de resumen por persona y otra con cada trabajo. Las horas van como número para sumarlas. */
    /** Libro con el estilo de la casa. Lo usan también los reportes. */
    fun libro(salida: OutputStream, armar: (hoja: (nombre: String, titulos: List<String>, anchos: List<Int>, filas: List<List<Any?>>) -> Unit) -> Unit) {
        XSSFWorkbook().use { libro ->
            val cabeza = libro.createCellStyle().apply {
                setFont(libro.createFont().apply { bold = true; color = IndexedColors.WHITE.index })
                (this as XSSFCellStyle).setFillForegroundColor(XSSFColor(byteArrayOf(0x00, 0x5D, 0xAA.toByte()), null))
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            val decimal = libro.createCellStyle().apply { dataFormat = libro.createDataFormat().getFormat("0.00") }
            armar { nombre, titulos, anchos, filas -> tabla(libro, nombre, cabeza, decimal, titulos, anchos, filas) }
            libro.write(salida)
        }
    }

    fun escribir(documentos: List<DocumentoPlanilla>, salida: OutputStream) {
        libro(salida) { hoja ->
            fun h(min: Int) = min / 60.0

            hoja(
                "Resumen",
                listOf("Trabajador", "Cédula", "Vehículo", "Agencia", "Período", "Estado", "Averías", "Ordinarias", "Extras", "Feriado o descanso", "Total"),
                listOf(30, 14, 12, 20, 26, 12, 10, 12, 10, 10, 10),
                documentos.map { d ->
                    listOf(d.nombre, d.cedula, d.placa, d.agencia, d.periodo, d.estado?.name.orEmpty().lowercase(), d.atenciones,
                        h(d.total.ordinarias), h(d.total.extras), h(d.total.feriado), h(d.total.total))
                }
            )
            hoja(
                "Detalle",
                listOf("Fecha", "Trabajador", "Cédula", "Inicio", "Fin", "Tipo", "Labor", "Caso", "Orden SAP", "Lugar", "Detalle",
                    "Participaron", "Vehículo", "Km inicial", "Km final", "Ordinarias", "Extras", "Feriado o descanso"),
                listOf(12, 30, 14, 8, 8, 14, 34, 14, 16, 26, 40, 40, 12, 11, 11, 12, 10, 10),
                documentos.flatMap { d ->
                    d.filas.map { (t, horas) ->
                        listOf(t.dia, d.nombre, d.cedula, t.inicio.hora(), t.fin?.hora(), t.tipo.lowercase(), t.labor,
                            t.referencia.takeIf { t.esAtencion }, t.ordenSap, t.lugar, t.detalle, DocumentoPlanilla.compas(t), t.placa,
                            t.kmInicio, t.kmFin, h(horas.ordinarias), h(horas.extras), h(horas.feriado))
                    }
                }
            )
        }
    }

    private fun tabla(
        libro: XSSFWorkbook, nombre: String, cabeza: XSSFCellStyle, decimal: XSSFCellStyle,
        titulos: List<String>, anchos: List<Int>, filas: List<List<Any?>>
    ) {
        val hoja = libro.createSheet(nombre)
        hoja.createRow(0).let { r -> titulos.forEachIndexed { i, t -> r.createCell(i).apply { setCellValue(t); cellStyle = cabeza } } }
        filas.forEachIndexed { n, valores ->
            val r = hoja.createRow(n + 1)
            valores.forEachIndexed { i, v ->
                when (v) {
                    null -> Unit
                    is Double -> r.createCell(i).apply { setCellValue(v); cellStyle = decimal }
                    is Number -> r.createCell(i).setCellValue(v.toDouble())
                    else -> r.createCell(i).setCellValue(v.toString().take(32_000))
                }
            }
        }
        anchos.forEachIndexed { i, a -> hoja.setColumnWidth(i, a * 256) }
        hoja.createFreezePane(0, 1)
        if (filas.isNotEmpty()) hoja.setAutoFilter(CellRangeAddress(0, filas.size, 0, titulos.lastIndex))
    }
}

/** Guarda en Descargas y ofrece abrir el archivo. */
internal object DescargaPlanilla {
    const val PDF = "application/pdf"
    const val EXCEL = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun guardar(context: Context, nombre: String, tipo: String, escribir: (OutputStream) -> Unit): Uri {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val carpeta = File(context.getExternalFilesDir(null), "TecniApp/Reportes").apply { mkdirs() }
            val archivo = File(carpeta, nombre)
            archivo.outputStream().use(escribir)
            return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", archivo)
        }
        val datos = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, nombre)
            put(MediaStore.Downloads.MIME_TYPE, tipo)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/TecniApp")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val archivos = context.contentResolver
        val uri = archivos.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, datos) ?: throw IOException("Descargas no está disponible")
        try {
            (archivos.openOutputStream(uri) ?: throw IOException("Descargas no está disponible")).use(escribir)
            archivos.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            archivos.delete(uri, null, null)
            throw e
        }
        return uri
    }

    fun abrir(uri: Uri, tipo: String): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, tipo).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun compartir(uri: Uri, tipo: String): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(tipo).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
    )
}
