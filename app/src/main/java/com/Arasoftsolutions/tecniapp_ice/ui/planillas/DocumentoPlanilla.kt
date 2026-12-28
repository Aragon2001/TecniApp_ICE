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
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.formatos.Membrete
import com.Arasoftsolutions.tecniapp_ice.formatos.PersonaDeHoras
import com.Arasoftsolutions.tecniapp_ice.formatos.frases
import com.Arasoftsolutions.tecniapp_ice.formatos.renglones
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Firma
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Trabajador
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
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
    val contrato: Contrato? = null,
    val puesto: String = "",
    val centroGestor: String = "",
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
        val terminados = tramos.filter { it.fin != null }.sortedBy { it.inicio }
        val pendientes = CalculoJornada.reconocidos(terminados.map { it.intervalo(0, contrato) }, parametros).toMutableList()
        val previos = mutableListOf<Intervalo>()
        var acumulado = Horas()
        filas = terminados.map { t ->
            previos += t.intervalo(0)
            val hasta = CalculoJornada.clasificar(previos, parametros)
            val efectivas = Horas(hasta.ordinarias - acumulado.ordinarias, hasta.extras - acumulado.extras, hasta.feriado - acumulado.feriado)
            acumulado = hasta
            // La garantía de una salida va en su primer trabajo.
            val suyos = pendientes.filter { it.inicio >= t.inicio / CalculoJornada.MINUTO * CalculoJornada.MINUTO && it.inicio < t.fin!! }
            pendientes -= suyos.toSet()
            Fila(t, suyos.fold(efectivas) { h, r -> h + CalculoJornada.comoHoras(r, parametros) })
        }
        total = filas.fold(Horas()) { h, x -> h + x.horas }
    }

    val nombreArchivo: String get() = Documentos.nombre(titulo, nombre, periodo)
    fun persona() = PersonaDeHoras(nombre, cedula, puesto, centroGestor, agencia, contrato)

    companion object {
        fun de(yo: Trabajador, titulo: String, periodo: String, tramos: List<TramoEntity>, p: ParametrosJornada) =
            DocumentoPlanilla(titulo, periodo, yo.nombre, yo.cedula, yo.placa, yo.agencia, tramos, p, contrato = yo.contrato, puesto = yo.puesto, centroGestor = yo.centroGestor)

        fun compas(t: TramoEntity): String =
            TecnicosSerializer.fromJson(t.participantesJson).joinToString("\n") { it.nombre }

        fun referencia(t: TramoEntity): String = listOfNotNull(
            t.referencia?.takeIf { t.esAtencion }?.let { "Caso ${Formatos.arandaCorto(it)}" }, t.ordenSap?.let { "SAP $it" }
        ).joinToString("\n")
    }
}

/** Hoja carta horizontal con tabla, totales y espacio de firmas. Colores de día: el papel es blanco. */
internal object PlanillaPdf {
    private const val ANCHO = 792
    private const val ALTO = 612
    private const val MARGEN = 32f
    private const val LIMITE = ALTO - 42f

    private class Columna(val titulo: String, val ancho: Float, val valor: (DocumentoPlanilla.Fila) -> String)

    private val columnas = listOf(
        Columna("Fecha", 48f) { LocalDate.parse(it.t.dia).corta() },
        Columna("Inicio", 36f) { it.t.inicio.hora() },
        Columna("Fin", 36f) { it.t.fin?.hora().orEmpty() },
        Columna("Labor", 158f) { frases(it.t.labor, it.t.detalleCompleto) },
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
            val membrete = Membrete(context, ANCHO.toFloat(), ALTO.toFloat(), MARGEN)
            // Se arma dos veces: el total de páginas solo se sabe al terminar la primera.
            documentos.forEach { d ->
                val prueba = PdfDocument()
                val total = try { Hojas(context, prueba, membrete, d, 0).dibujar() } finally { prueba.close() }
                Hojas(context, pdf, membrete, d, total).dibujar()
            }
            pdf.writeTo(salida)
        } finally {
            pdf.close()
        }
    }

    private class Hojas(context: Context, private val pdf: PdfDocument, private val membrete: Membrete, private val d: DocumentoPlanilla, private val total: Int) {
        private val tinta = Color.parseColor("#0E1B2A")
        private val apagado = Color.parseColor("#51606E")
        private val fuerte = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
        private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT
        private val fondo = Paint(Paint.ANTI_ALIAS_FLAG)
        private lateinit var hoja: PdfDocument.Page
        private lateinit var lienzo: Canvas
        private var y = 0f
        private var numero = 0

        private fun letra(tam: Float, color: Int, tipo: Typeface = media) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = tipo }

        private val pCabeza = letra(9f, tinta, fuerte)
        private val pCelda = letra(9f, tinta)
        private val pEtiqueta = letra(8.5f, apagado)
        private val pDato = letra(11f, tinta, fuerte)
        private val pCifra = letra(17f, tinta, fuerte)

        /** Devuelve cuántas páginas ocupó. */
        fun dibujar(): Int {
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
            return numero
        }

        private fun abrir() {
            hoja = pdf.startPage(PdfDocument.PageInfo.Builder(ANCHO, ALTO, pdf.pages.size + 1).create())
            lienzo = hoja.canvas
            numero++
            y = if (numero == 1) membrete.primera(lienzo, d.titulo, listOf("Período" to d.periodo)) else membrete.siguiente(lienzo, "${d.nombre} · ${d.periodo}")
        }

        private fun cerrar() {
            membrete.pie(lienzo, numero, total)
            pdf.finishPage(hoja)
        }

        private fun reservar(alto: Float) {
            if (y + alto <= LIMITE) return
            cerrar()
            abrir()
        }

        private fun persona() {
            val datos = listOf(
                "Trabajador" to d.nombre, "Cédula" to d.cedula, "Vehículo" to d.placa, "Agencia" to d.agencia,
                "Averías atendidas" to d.atenciones.toString()
            )
            val alto = datos.foldIndexed(MARGEN to 1) { i, (x, alto), (etiqueta, valor) ->
                val ancho = if (i == 0) 230f else 124f
                val renglones = pDato.renglones(valor.ifBlank { "Sin dato" }, ancho - 10f)
                lienzo.drawText(etiqueta, x, y + 9f, pEtiqueta)
                renglones.forEachIndexed { n, r -> lienzo.drawText(r, x, y + 23f + n * 14f, pDato) }
                x + ancho to maxOf(alto, renglones.size)
            }.second
            y += 24f + alto * 14f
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
            val celdas = columnas.map { pCelda.renglones(it.valor(f), it.ancho - 8f) }
            val total = celdas.maxOf { it.size }
            var desde = 0
            // Una fila más alta que la hoja sigue en la siguiente: nada queda cortado.
            while (desde < total) {
                val quedan = total - desde
                val caben = ((LIMITE - y - 8f) / 11.5f).toInt()
                if (caben < minOf(quedan, FILA_JUNTA)) { cerrar(); abrir(); cabezaTabla(); continue }
                val renglones = minOf(caben, quedan)
                val alto = renglones * 11.5f + 8f
                if (indice % 2 == 1) {
                    fondo.color = Color.parseColor("#F5F6F3")
                    lienzo.drawRect(MARGEN, y, ANCHO - MARGEN, y + alto, fondo)
                }
                columnas.foldIndexed(MARGEN) { i, x, c ->
                    celdas[i].drop(desde).take(renglones).forEachIndexed { n, r -> lienzo.drawText(r, x + 4f, y + 12f + n * 11.5f, pCelda) }
                    x + c.ancho
                }
                y += alto
                desde += renglones
            }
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
                MARGEN to "Firma de ${d.nombre}${if (d.cedula.isBlank()) "" else ", cédula ${d.cedula}"}",
                ANCHO / 2f + 20f to when {
                    d.revisadoPor != null && d.estado == EstadoPlanilla.APROBADA -> "Aprobada por ${d.revisadoPor}"
                    else -> "Firma de la jefatura"
                }
            ).forEach { (x, texto) ->
                lienzo.drawRect(x, base, x + 260f, base + 0.7f, fondo)
                pEtiqueta.renglones(texto, 300f).forEachIndexed { n, r -> lienzo.drawText(r, x, base + 13f + n * 11f, pEtiqueta) }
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

    }

    /** Renglones que no se separan de los demás de su fila si caben en la hoja siguiente. */
    const val FILA_JUNTA = 34
}

internal object PlanillaExcel {
    /** Libro con el estilo de la casa. Lo usan también los reportes. */
    fun libro(salida: OutputStream, armar: (hoja: (nombre: String, titulos: List<String>, anchos: List<Int>, filas: List<List<Any?>>) -> Unit) -> Unit) {
        XSSFWorkbook().use { libro ->
            val cabeza = libro.createCellStyle().apply {
                setFont(libro.createFont().apply { bold = true; color = IndexedColors.WHITE.index })
                (this as XSSFCellStyle).setFillForegroundColor(XSSFColor(byteArrayOf(0x00, 0x5D, 0xAA.toByte()), null))
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            val decimal = libro.createCellStyle().apply { dataFormat = libro.createDataFormat().getFormat("0.00") }
            val varios = libro.createCellStyle().apply { wrapText = true }
            armar { nombre, titulos, anchos, filas -> tabla(libro, nombre, cabeza, decimal, varios, titulos, anchos, filas) }
            libro.write(salida)
        }
    }

    /** Una hoja de resumen por persona y otra con cada trabajo. Las horas van como número para sumarlas. */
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
                            t.referencia?.takeIf { t.esAtencion }?.let(Formatos::arandaCorto), t.ordenSap, t.lugar, t.detalleCompleto, DocumentoPlanilla.compas(t), t.placa,
                            t.kmInicio, t.kmFin, h(horas.ordinarias), h(horas.extras), h(horas.feriado))
                    }
                }
            )
        }
    }

    private fun tabla(
        libro: XSSFWorkbook, nombre: String, cabeza: XSSFCellStyle, decimal: XSSFCellStyle, varios: XSSFCellStyle,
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
                    else -> v.toString().take(32_000).let { t -> r.createCell(i).apply { setCellValue(t); if ('\n' in t) cellStyle = varios } }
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
