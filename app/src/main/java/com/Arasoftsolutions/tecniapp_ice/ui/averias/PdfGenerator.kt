package com.Arasoftsolutions.tecniapp_ice.ui.averias

import androidx.core.content.res.ResourcesCompat
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.icu.util.Calendar
import android.net.Uri
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.reportes.ReportDownloadNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

object PdfGenerator {
    private const val PAGE_WIDTH = 595 // A4
    private const val PAGE_HEIGHT = 842
    private const val PAGE_MARGIN = 36f
    private const val FOOTER_HEIGHT = 30f

    private fun parseMedidorLecturas(raw: String?): Pair<String?, String?> {
        if (raw.isNullOrBlank()) return null to null
        val parts = raw.split("|", limit = 2)
        val nueva = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val anterior = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return nueva to anterior
    }

    private lateinit var document: PdfDocument
    private var negrita: Typeface = Typeface.DEFAULT_BOLD
    private var normal: Typeface = Typeface.DEFAULT

    suspend fun exportAveria(context: Context, item: AveriaUI) = withContext(Dispatchers.IO) {
        ResourcesCompat.getFont(context, R.font.barlow_bold)?.let { negrita = it }
        ResourcesCompat.getFont(context, R.font.barlow_medium)?.let { normal = it }
        document = PdfDocument()
        try {
            val now = Date()
            val dateTimeFormatter = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            val dateOnlyFormatter = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
            val yearFormatter = SimpleDateFormat("yyyy", Locale.getDefault())
            val shortTimeFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())

            fun formatDateOnly(millis: Long?, fallback: String): String =
                millis?.takeIf { it > 0 }
                    ?.let { dateOnlyFormatter.format(Date(it)) }
                    ?: fallback

            val generatedAt = dateTimeFormatter.format(now)
            val currentYear = yearFormatter.format(now)

            val headerLogos = loadLogos(context)
            val style = PdfStyle(context)

            val bottomSpace = PAGE_MARGIN + FOOTER_HEIGHT
            val state = PageState(
                document = document,
                bottomMargin = bottomSpace,
                onPageStarted = { canvas, pageNumber ->
                    if (pageNumber == 1) {
                        drawHeader(
                            context = context,
                            canvas = canvas,
                            logos = headerLogos,
                            item = item,
                            generatedAt = generatedAt
                        )
                    } else {
                        PAGE_MARGIN
                    }
                },
                onPageFinished = { canvas, pageNumber ->
                    drawFooter(context, canvas, style, pageNumber, currentYear)
                }
            )

            state.startPage()

            val emptyValue = context.getString(R.string.averia_pdf_empty_value)
            val assigned = item.tecnico.ifBlank { context.getString(R.string.averia_sin_asignar) }
            val attended = item.resolvedAtendidoDisplay(emptyValue)
            val vehicle = item.vehiculo ?: emptyValue
            val nise = item.nise.ifBlank { emptyValue }
            val observations = item.observaciones.ifBlank { emptyValue }
            val client = item.cliente?.takeIf { it.isNotBlank() } ?: emptyValue
            val textualLocation = item.localizacion?.takeIf { it.isNotBlank() } ?: emptyValue
            val geocodedAddress = item.direccion?.takeIf { it.isNotBlank() } ?: emptyValue
            val kilometrajeLlegada = item.kilometrajeLlegada?.toString() ?: emptyValue
            val kilometrajeInicio = item.kilometrajeInicio?.toString() ?: emptyValue
            val kilometrajeFinal = item.kilometrajeFinal?.toString() ?: emptyValue
            val eventDate = formatDateOnly(item.fechaMillis, emptyValue)
            val startAttentionDate = formatDateOnly(item.horaAtencionInicio, emptyValue)
            val arrivalAttentionDate = formatDateOnly(item.horaLlegada, emptyValue)
            val endAttentionDate = formatDateOnly(item.horaAtencionFinal, emptyValue)
            val startAttentionTime = item.horaAtencionInicio?.takeIf { it > 0 }
                ?.let { shortTimeFormatter.format(Date(it)) }
                ?: "--"
            val arrivalAttentionTime = item.horaLlegada?.takeIf { it > 0 }
                ?.let { shortTimeFormatter.format(Date(it)) }
                ?: "--"
            val endAttentionTime = item.horaAtencionFinal?.takeIf { it > 0 }
                ?.let { shortTimeFormatter.format(Date(it)) }
                ?: "--"
            val region = item.region.ifBlank { emptyValue }
            val agency = item.agencia.ifBlank { emptyValue }

            val affectation = when (item.tipoAfectacion) {
                TipoAfectacion.CLIENTE -> context.getString(R.string.averia_tipo_cliente)
                TipoAfectacion.SECTOR -> context.getString(R.string.averia_tipo_sector)
            }
            val medidorNumero = item.numeroMedidor?.takeIf { it.isNotBlank() } ?: emptyValue

            val infoRows = listOfNotNull(
                InfoRow(context.getString(R.string.averia_pdf_table_label_case), item.numero),
                InfoRow(context.getString(R.string.averia_pdf_table_label_status), item.estado),
                InfoRow(context.getString(R.string.averia_pdf_table_label_assigned), assigned),
                InfoRow(context.getString(R.string.averia_pdf_table_label_attended_by), attended),
                InfoRow(context.getString(R.string.averia_pdf_table_label_vehicle), vehicle),
                if (item.tipoAfectacion == TipoAfectacion.CLIENTE) {
                    InfoRow(context.getString(R.string.averia_pdf_table_label_client), client)
                } else {
                    null
                },
                InfoRow(context.getString(R.string.averia_pdf_table_label_nise), nise),

                InfoRow(context.getString(R.string.averia_pdf_table_label_region), region),
                InfoRow(context.getString(R.string.averia_pdf_table_label_agency), agency),
                InfoRow(context.getString(R.string.averia_pdf_table_label_location_text), textualLocation),
                InfoRow(context.getString(R.string.averia_pdf_table_label_address), geocodedAddress),
                InfoRow(context.getString(R.string.averia_pdf_table_label_affectation), affectation),
                InfoRow(context.getString(R.string.averia_pdf_table_label_event_date), eventDate),
                InfoRow(context.getString(R.string.averia_restablecido), item.restablecido(context) { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(it)) }),
                if (item.manual) InfoRow(context.getString(R.string.averia_registrada_por), item.registradaPor?.ifBlank { null } ?: emptyValue) else null,

                if (item.tipoAfectacion == TipoAfectacion.CLIENTE) {
                    InfoRow(context.getString(R.string.averia_pdf_table_label_medidor), medidorNumero)
                } else {
                    null
                }
            )

            drawInfoGrid(state, style, infoRows)
            state.currentY += 16f

            drawSectionHeader(state, style, context.getString(R.string.averia_pdf_section_timeline_dates), contentHeight = TIMELINE_HEIGHT)
            drawTimeline(
                context = context,
                state = state,
                style = style,
                items = listOf(
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_event_date),
                        date = eventDate,
                        time = item.fechaMillis.takeIf { it > 0 }?.let { shortTimeFormatter.format(Date(it)) } ?: "--"
                    ),
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_start_time),
                        date = startAttentionDate,
                        time = startAttentionTime
                    ),
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_arrival_time),
                        date = arrivalAttentionDate,
                        time = arrivalAttentionTime
                    ),
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_end_time),
                        date = endAttentionDate,
                        time = endAttentionTime
                    ),
                )
            )

            drawSectionHeader(state, style, context.getString(R.string.averia_pdf_section_timeline_km), contentHeight = TIMELINE_HEIGHT)
            drawTimeline(
                context = context,
                state = state,
                style = style,
                items = listOf(
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_kilometers_start),
                        date = kilometrajeInicio,
                        time = ""
                    ),
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_kilometers_arrival),
                        date = kilometrajeLlegada,
                        time = ""
                    ),
                    TimelineEntry(
                        title = context.getString(R.string.averia_pdf_table_label_kilometers_end),
                        date = kilometrajeFinal,
                        time = ""
                    )
                )
            )

            val cards = listOf(
                DetailCard(
                    title = context.getString(R.string.averia_pdf_section_cause),
                    content = listOf(item.causa.ifBlank { emptyValue })
                ),
                DetailCard(
                    title = context.getString(R.string.averia_pdf_section_notes),
                    content = listOf(observations)
                )
            )

            cards.forEach { card ->
                drawDetailCard(context, state, style, card)
            }

            val materialLines = when {
                item.materialesDetalle.any { it.cantidad > 0 } -> item.materialesDetalle
                    .filter { it.cantidad > 0 }
                    .map { m ->
                        val base = m.descripcion.ifBlank { m.codigo }
                        val detalle = buildList {
                            m.selloNumero?.takeIf { it.isNotBlank() }?.let {
                                add(context.getString(R.string.material_sello_detalle, it))
                            }
                            m.medidorInstalado?.let { meta ->
                                meta.numero?.takeIf { it.isNotBlank() }?.let {
                                    add(context.getString(R.string.averia_medidor_detalle_numero, it))
                                }
                                val (lecturaNuevaPdf, lecturaAnteriorPdf) = parseMedidorLecturas(meta.lectura)
                                lecturaNuevaPdf?.let {
                                    add(context.getString(R.string.averia_medidor_detalle_lectura, it))
                                }
                                lecturaAnteriorPdf?.let {
                                    add(context.getString(R.string.averia_medidor_detalle_lectura_anterior, it))
                                }
                            }
                        }.takeIf { it.isNotEmpty() }
                        val nombre = if (!detalle.isNullOrEmpty()) {
                            "$base (${detalle.joinToString(" • ")})"
                        } else {
                            base
                        }
                        context.getString(
                            R.string.averia_pdf_material_line,
                            nombre,
                            m.cantidad,
                            m.codigo
                        )
                    }
                item.materialesResumen.isNotBlank() -> item.materialesResumen.split("[\\n;,]".toRegex())
                    .map { it.trim() }.filter { it.isNotEmpty() }
                else -> listOf(context.getString(R.string.averia_pdf_no_materials))
            }

            drawDetailCard(
                context,
                state,
                style,
                DetailCard(
                    title = context.getString(R.string.averia_pdf_section_materials),
                    content = materialLines,
                    bullet = true
                )
            )

            val principalAtendioLine = item.atendidoPor.takeIf { it.isNotBlank() }?.let { nombre ->
                val tecnicoPrincipal = item.tecnicosAtendieron.firstOrNull { tecnico ->
                    tecnico.uid == item.atendidoPorUid || tecnico.nombre.trim().equals(nombre.trim(), ignoreCase = true)
                }
                val cedulaPrincipal = tecnicoPrincipal?.cedula?.trim().orEmpty()
                if (cedulaPrincipal.isNotBlank()) "$nombre - $cedulaPrincipal" else nombre
            }

            val techniciansLines = item.tecnicosAtendieron
                .mapNotNull { tecnico ->
                    val nombre = tecnico.nombre.trim()
                    val cedula = tecnico.cedula?.trim().orEmpty()
                    val key = cedula.ifBlank { nombre.lowercase(Locale.getDefault()) }
                    when {
                        key.isBlank() -> null
                        nombre.isNotBlank() && cedula.isNotBlank() -> key to "${nombre} - ${cedula}"
                        nombre.isNotBlank() -> key to nombre
                        else -> key to cedula
                    }
                }
                .distinctBy { it.first }
                .map { it.second }
                .let { lines ->
                    val withPrincipal = principalAtendioLine?.let { listOf(it) + lines } ?: lines
                    withPrincipal.distinct()
                }
                .ifEmpty {
                    val fallback = item.resolvedAtendidoLines(emptyValue)
                        .filter { it.isNotBlank() && it != emptyValue }
                    if (fallback.isNotEmpty()) fallback else listOf(context.getString(R.string.averia_pdf_no_technicians))
                }

            drawDetailCard(
                context,
                state,
                style,
                DetailCard(
                    title = context.getString(R.string.averia_pdf_section_technicians),
                    content = techniciansLines,
                    bullet = true
                )
            )

            drawEvidenciasCard(context, state, style, item.evidencias)

            state.finish()

            val parentDir = context.getExternalFilesDir(null) ?: context.filesDir
            val reportsDir = File(parentDir, "TecniApp/Reportes")
            if (!reportsDir.exists()) reportsDir.mkdirs()
            val calendar = Calendar.getInstance(Locale.getDefault())
            val yearComponent = calendar.get(Calendar.YEAR)
            val monthFormatter = SimpleDateFormat("LLLL", Locale("es", "ES"))
            val monthComponent = monthFormatter.format(now).lowercase(Locale.getDefault())
            val dayComponent = String.format(Locale.getDefault(), "%02d", calendar.get(Calendar.DAY_OF_MONTH))
            val sanitizedId = item.numero.replace("[^A-Za-z0-9_-]".toRegex(), "").ifBlank { item.id }
            val fileName = "Averia_IM_${sanitizedId}_${yearComponent}_${monthComponent}_${dayComponent}.pdf"
            // Ajustar nombre del PDF al formato solicitado por ICE
            val file = File(reportsDir, fileName)
            FileOutputStream(file).use { output -> document.writeTo(output) }

            withContext(Dispatchers.Main) {
                val fileUri: Uri = FileProvider.getUriForFile(
                    context,
                    context.packageName + ".fileprovider",
                    file
                )
                ReportDownloadNotifier.show(
                    context = context,
                    fileName = fileName,
                    fileUri = fileUri,
                    locationUri = ReportDownloadNotifier.buildLocationUriForFile(context, file)
                )
                Toast.makeText(
                    context,
                    context.getString(R.string.averia_export_success, fileName),
                    Toast.LENGTH_LONG
                ).show()
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, fileUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(
                        shareIntent,
                        context.getString(R.string.averia_export_share_title)
                    )
                )
            }
        } catch (t: Throwable) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(R.string.averia_export_error),
                    Toast.LENGTH_LONG
                ).show()
            }
        } finally {
            document.close()
        }
    }

    private fun loadLogos(context: Context): List<Bitmap> {
        val desiredSize = 96
        val resIds = listOfNotNull(
            R.mipmap.ic_launcher,
            R.drawable.ice
        )
        return resIds.mapNotNull { resId ->
            val drawable = ContextCompat.getDrawable(context, resId) ?: return@mapNotNull null
            val bitmap = Bitmap.createBitmap(desiredSize, desiredSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, desiredSize, desiredSize)
            drawable.draw(canvas)
            bitmap
        }
    }

    private data class PdfStyle(
        val titlePaint: Paint,
        val bodyPaint: Paint,
        val labelPaint: Paint,
        val cardBackgroundPaint: Paint,
        val cardBorderPaint: Paint,
        val cardAccentPaint: Paint,
        val timelinePaint: Paint,
        val timelineDotFillPaint: Paint,
        val timelineLabelPaint: Paint,
        val timelineLabelBoldPaint: Paint,
        val sectionTitlePaint: Paint,
        val sectionLinePaint: Paint,
        val footerTextPaint: Paint,
        val tagPaint: Paint,
        val tagTextPaint: Paint
    )

    private fun PdfStyle(context: Context): PdfStyle {
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 14f
            color = Color.parseColor("#0E1B2A")
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = normal
            textSize = 12f
            color = Color.parseColor("#0E1B2A")
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 9f
            color = Color.parseColor("#51606E")
        }
        val cardBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F2EF")
        }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D5D8D2")
            strokeWidth = 1.2f
            style = Paint.Style.STROKE
        }
        val cardAccent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#005DAA")
            style = Paint.Style.FILL
        }
        val timeline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D3E6F7")
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        val timelineDotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#005DAA")
            style = Paint.Style.FILL
        }
        val timelineLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = normal
            textSize = 10f
            color = Color.parseColor("#51606E")
        }
        val timelineLabelBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 9f
            color = Color.parseColor("#51606E")
        }
        val sectionTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 14f
            color = Color.parseColor("#0E1B2A")
        }
        val sectionLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D5D8D2")
            strokeWidth = 1f
            style = Paint.Style.STROKE
        }
        val footerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = normal
            textSize = 9.5f
            color = Color.parseColor("#51606E")
        }
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E3E5E0")
            style = Paint.Style.FILL
        }
        val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 10f
            color = Color.parseColor("#005DAA")
        }
        return PdfStyle(
            titlePaint = titlePaint,
            bodyPaint = bodyPaint,
            labelPaint = labelPaint,
            cardBackgroundPaint = cardBackground,
            cardBorderPaint = cardBorder,
            cardAccentPaint = cardAccent,
            timelinePaint = timeline,
            timelineDotFillPaint = timelineDotFill,
            timelineLabelPaint = timelineLabel,
            timelineLabelBoldPaint = timelineLabelBold,
            sectionTitlePaint = sectionTitle,
            sectionLinePaint = sectionLine,
            footerTextPaint = footerText,
            tagPaint = tagPaint,
            tagTextPaint = tagText
        )
    }

    private class PageState(
        private val document: PdfDocument,
        private val bottomMargin: Float,
        private val onPageStarted: (Canvas, Int) -> Float,
        private val onPageFinished: (Canvas, Int) -> Unit
    ) {
        var currentY: Float = 0f
            internal set
        private var pageNumber = 0
        private lateinit var page: PdfDocument.Page
        lateinit var canvas: Canvas
            private set

        fun startPage() {
            finishCurrentPage()
            pageNumber++
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            page = document.startPage(pageInfo)
            canvas = page.canvas
            currentY = onPageStarted(canvas, pageNumber)
        }

        fun ensureSpace(requiredHeight: Float) {
            val usableBottom = PAGE_HEIGHT - bottomMargin
            if (!::page.isInitialized) {
                startPage()
            }
            if (currentY + requiredHeight > usableBottom) {
                startPage()
            }
        }

        fun finish() {
            finishCurrentPage()
        }

        private fun finishCurrentPage() {
            if (::page.isInitialized) {
                onPageFinished(canvas, pageNumber)
                document.finishPage(page)
            }
        }
    }

    private fun drawHeader(
        context: Context,
        canvas: Canvas,
        logos: List<Bitmap>,
        item: AveriaUI,
        generatedAt: String
    ): Float {
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 22f
            color = Color.parseColor("#0E1B2A")
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = normal
            textSize = 13f
            color = Color.parseColor("#0E1B2A")
            alpha = 210
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = normal
            textSize = 11f
            color = Color.parseColor("#51606E")
            alpha = 190
        }

        val top = PAGE_MARGIN
        val left = PAGE_MARGIN
        val availableWidth = PAGE_WIDTH - PAGE_MARGIN * 2
        val logoSize = 60f
        val logoSpacing = 10f

        val logosWidth = if (logos.isNotEmpty()) {
            logos.size * logoSize + (logos.size - 1) * logoSpacing
        } else {
            0f
        }
        val textWidth = (availableWidth - logosWidth - if (logosWidth > 0) 24f else 0f).coerceAtLeast(0f)
        val textX = left
        var textY = top + titlePaint.textSize

        val title = context.getString(R.string.averia_pdf_header_title)
        val subtitle = context.getString(R.string.averia_pdf_header_subtitle)
        canvas.drawText(title, textX, textY, titlePaint)
        textY += subtitlePaint.textSize + 4f
        canvas.drawText(subtitle, textX, textY, subtitlePaint)
        textY += metaPaint.textSize + 8f

        val caseLabel = context.getString(R.string.averia_pdf_table_label_case)
        // Case number as pill tag
        val tagText = "$caseLabel: ${item.numero}"
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E3E5E0"); style = Paint.Style.FILL }
        val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = negrita
            textSize = 14f
            color = Color.parseColor("#0E1B2A")
        }
        val tagW = tagTextPaint.measureText(tagText) + 16f
        val tagH = tagTextPaint.textSize + 8f
        val tagRect = RectF(textX, textY - tagTextPaint.textSize, textX + tagW, textY - tagTextPaint.textSize + tagH)
        canvas.drawRoundRect(tagRect, 8f, 8f, tagPaint)
        canvas.drawText(tagText, textX + 8f, tagRect.bottom - 5f, tagTextPaint)

        textY = tagRect.bottom + 6f
        canvas.drawText(
            context.getString(R.string.averia_pdf_table_label_generated) + ": " + generatedAt,
            textX,
            textY + metaPaint.textSize,
            metaPaint
        )
        textY += metaPaint.textSize + 4f

        if (logos.isNotEmpty()) {
            var currentLeft = left + textWidth + 24f
            val topLogo = top
            logos.forEach { bitmap ->
                val dest = RectF(currentLeft, topLogo, currentLeft + logoSize, topLogo + logoSize)
                canvas.drawBitmap(bitmap, null, dest, null)
                currentLeft += logoSize + logoSpacing
            }
        }

        val contentBottom = max(textY + 16f, top + logoSize + 12f)

        // Accent separator line
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#005DAA")
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
        canvas.drawLine(left, contentBottom + 4f, left + PAGE_WIDTH * 0.35f, contentBottom + 4f, accentPaint)
        val faintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D5D8D2")
            strokeWidth = 1f
            style = Paint.Style.STROKE
        }
        canvas.drawLine(left + PAGE_WIDTH * 0.35f + 6f, contentBottom + 4f, PAGE_WIDTH - PAGE_MARGIN, contentBottom + 4f, faintPaint)

        return contentBottom + 20f
    }
    private fun drawFooter(
        context: Context,
        canvas: Canvas,
        style: PdfStyle,
        pageNumber: Int,
        currentYear: String
    ) {
        val linea = PAGE_HEIGHT - FOOTER_HEIGHT
        canvas.drawLine(PAGE_MARGIN, linea, PAGE_WIDTH - PAGE_MARGIN, linea, style.sectionLinePaint)
        val pie = context.getString(R.string.averia_pdf_footer_copyright, currentYear)
        canvas.drawText(pie, PAGE_MARGIN, linea + 16f, style.footerTextPaint)
        val pagina = context.getString(R.string.averia_pdf_pagina, pageNumber)
        canvas.drawText(
            pagina,
            PAGE_WIDTH - PAGE_MARGIN - style.footerTextPaint.measureText(pagina),
            linea + 16f,
            style.footerTextPaint
        )
    }

    private fun drawEvidenciasCard(
        context: Context,
        state: PageState,
        style: PdfStyle,
        evidencias: List<EvidenciaFoto>
    ) {
        if (evidencias.isEmpty()) {
            drawDetailCard(
                context,
                state,
                style,
                DetailCard(
                    title = context.getString(R.string.averia_pdf_section_evidencias),
                    content = listOf(context.getString(R.string.averia_pdf_no_evidencias))
                )
            )
            return
        }

        state.currentY += 8f
        // Section header reserva espacio para header + primera fila de fotos
        drawSectionHeader(state, style, context.getString(R.string.averia_pdf_section_evidencias), contentHeight = 148f)

        val thumb = 120f
        val gap = 10f
        val labelTagHeight = 18f
        var x = PAGE_MARGIN
        var y = state.currentY
        val maxX = PAGE_WIDTH - PAGE_MARGIN

        evidencias.forEachIndexed { idx, evidencia ->
            if (x + thumb > maxX) {
                x = PAGE_MARGIN
                state.currentY = y + thumb + labelTagHeight + gap + 6f
                state.ensureSpace(thumb + labelTagHeight + 24f)
                y = state.currentY
            }

            val imgRect = RectF(x, y, x + thumb, y + thumb)
            val bmp = cargarFoto(context, evidencia.uri)

            if (bmp != null) {
                // Clip to rounded rect for photo
                state.canvas.save()
                val clipPath = Path().apply {
                    addRoundRect(imgRect, 10f, 10f, Path.Direction.CW)
                }
                state.canvas.clipPath(clipPath)
                val lado = minOf(bmp.width, bmp.height)
                val recorte = Rect((bmp.width - lado) / 2, (bmp.height - lado) / 2, (bmp.width + lado) / 2, (bmp.height + lado) / 2)
                state.canvas.drawBitmap(bmp, recorte, imgRect, Paint(Paint.FILTER_BITMAP_FLAG))
                state.canvas.restore()
            } else {
                // Placeholder when image not available
                val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#D3E6F7")
                }
                state.canvas.drawRoundRect(imgRect, 10f, 10f, placeholderPaint)
            }

            // Border over image
            state.canvas.drawRoundRect(imgRect, 10f, 10f, style.cardBorderPaint)

            // Tag label below image
            val tagText = "#${idx + 1}"
            val tagW = style.tagTextPaint.measureText(tagText) + 14f
            val tagRect = RectF(x, y + thumb + 4f, x + tagW, y + thumb + 4f + labelTagHeight)
            state.canvas.drawRoundRect(tagRect, 6f, 6f, style.tagPaint)
            state.canvas.drawText(tagText, tagRect.left + 7f, tagRect.top + style.tagTextPaint.textSize + 2f, style.tagTextPaint)

            x += thumb + gap
        }
        state.currentY = y + thumb + labelTagHeight + 18f
    }

    /** Abre la foto reducida: a tamaño completo varias fotos agotan la memoria. */
    private fun cargarFoto(context: Context, uri: String): Bitmap? = runCatching {
        val origen = Uri.parse(uri)
        val opciones = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(origen)?.use { BitmapFactory.decodeStream(it, null, opciones) }
        opciones.inSampleSize = (minOf(opciones.outWidth, opciones.outHeight) / 480).coerceAtLeast(1)
        opciones.inJustDecodeBounds = false
        context.contentResolver.openInputStream(origen)?.use { BitmapFactory.decodeStream(it, null, opciones) }
    }.getOrNull()

    private data class InfoRow(val label: String, val value: String)

    /** Ficha del caso: una sola tarjeta con los datos en dos columnas. */
    private fun drawInfoGrid(state: PageState, style: PdfStyle, rows: List<InfoRow>) {
        val margen = 16f
        val columna = (PAGE_WIDTH - PAGE_MARGIN * 2 - margen * 3) / 2
        val interlineado = style.bodyPaint.textSize + 3f
        val filas = rows.chunked(2).map { par ->
            par.map { it.label to wrapText(style.bodyPaint, it.value.ifBlank { "—" }, columna).ifEmpty { listOf("—") } }
        }
        val altos = filas.map { fila -> style.labelPaint.textSize + 4f + fila.maxOf { it.second.size } * interlineado + 9f }
        val alto = altos.sum() + margen * 2 - 9f
        state.ensureSpace(alto)

        val tarjeta = RectF(PAGE_MARGIN, state.currentY, PAGE_WIDTH - PAGE_MARGIN, state.currentY + alto)
        state.canvas.drawRoundRect(tarjeta, 14f, 14f, style.cardBackgroundPaint)
        var arriba = tarjeta.top + margen
        filas.forEachIndexed { i, fila ->
            fila.forEachIndexed { c, (etiqueta, lineas) ->
                val x = tarjeta.left + margen + (columna + margen) * c
                var y = arriba + style.labelPaint.textSize
                state.canvas.drawText(etiqueta, x, y, style.labelPaint)
                y += 4f
                lineas.forEach {
                    y += interlineado
                    state.canvas.drawText(it, x, y - 3f, style.bodyPaint)
                }
            }
            arriba += altos[i]
        }
        state.currentY = tarjeta.bottom
    }

    private fun drawSectionHeader(state: PageState, style: PdfStyle, title: String, contentHeight: Float = 0f) {
        // Reserva también el contenido: el título nunca queda solo al final de una página.
        val alto = style.sectionTitlePaint.textSize + 10f
        state.ensureSpace(alto + contentHeight)
        state.canvas.drawText(title, PAGE_MARGIN, state.currentY + style.sectionTitlePaint.textSize, style.sectionTitlePaint)
        state.currentY += alto
    }

    private const val TIMELINE_HEIGHT = 88f

    private data class TimelineEntry(val title: String, val date: String, val time: String)

    private fun drawTimeline(context: Context, state: PageState, style: PdfStyle, items: List<TimelineEntry>) {
        if (items.isEmpty()) return

        val alto = if (items.any { it.time.isNotBlank() && it.time != "--" }) TIMELINE_HEIGHT else TIMELINE_HEIGHT - 14f
        // El espacio ya lo reservó drawSectionHeader, que mantiene título y tarjeta juntos.
        val rect = RectF(PAGE_MARGIN, state.currentY, PAGE_WIDTH - PAGE_MARGIN, state.currentY + alto)
        val fondo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F1F2EF") }
        val centro = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        state.canvas.drawRoundRect(rect, 14f, 14f, fondo)

        val columna = rect.width() / items.size
        val lineY = rect.top + 20f
        fun x(i: Int) = rect.left + columna * (i + 0.5f)
        if (items.size > 1) state.canvas.drawLine(x(0), lineY, x(items.lastIndex), lineY, style.timelinePaint)

        items.forEachIndexed { i, entry ->
            state.canvas.drawCircle(x(i), lineY, 8f, style.timelineDotFillPaint)
            state.canvas.drawCircle(x(i), lineY, 4f, centro)
            var y = lineY + 26f
            wrapText(style.timelineLabelBoldPaint, entry.title, columna - 12f).take(1).forEach {
                drawCenteredText(state.canvas, it, x(i), y, style.timelineLabelBoldPaint)
                y += 12f
            }
            y = lineY + 41f
            val fecha = entry.date.ifBlank { context.getString(R.string.averia_pdf_empty_value) }
            drawCenteredText(state.canvas, fecha, x(i), y, style.timelineLabelPaint)
            if (entry.time.isNotBlank() && entry.time != "--") {
                drawCenteredText(state.canvas, entry.time, x(i), y + 13f, style.timelineLabelPaint)
            }
        }

        state.currentY = rect.bottom + 10f
    }

    private fun drawCenteredText(canvas: Canvas, text: String, centerX: Float, baseline: Float, paint: Paint) {
        val textWidth = paint.measureText(text)
        canvas.drawText(text, centerX - textWidth / 2f, baseline, paint)
    }

    private data class DetailCard(
        val title: String,
        val content: List<String>,
        val bullet: Boolean = false
    )

    private fun drawDetailCard(context: Context, state: PageState, style: PdfStyle, card: DetailCard) {
        val innerPadding = 14f
        val lineSpacing = style.bodyPaint.textSize + 4f
        val titleGap = 10f
        val bulletPrefix = "• "
        val indentWidth = style.bodyPaint.measureText(bulletPrefix)
        val availableWidth = PAGE_WIDTH - PAGE_MARGIN * 2 - innerPadding * 2
        val lines = buildList {
            card.content.forEach { raw ->
                val text = raw.ifBlank { "—" }
                val paragraphs = wrapText(
                    paint = style.bodyPaint,
                    text = if (card.bullet) text.removePrefix(bulletPrefix) else text,
                    maxWidth = if (card.bullet) availableWidth - indentWidth else availableWidth
                )
                if (card.bullet) {
                    paragraphs.forEachIndexed { index, paragraph ->
                        val prefix = if (index == 0) bulletPrefix else "   "
                        add(prefix + paragraph)
                    }
                } else if (paragraphs.isEmpty()) {
                    add("—")
                } else {
                    addAll(paragraphs)
                }
            }
            if (isEmpty()) add("—")
        }

        val usableBottom = PAGE_HEIGHT - (FOOTER_HEIGHT + PAGE_MARGIN)
        val baseHeight = innerPadding * 2 + style.titlePaint.textSize + titleGap
        var startIndex = 0
        while (startIndex < lines.size) {
            state.ensureSpace(baseHeight + lineSpacing)

            val availableHeight = usableBottom - state.currentY
            val maxLinesHere = ((availableHeight - baseHeight) / lineSpacing).toInt().coerceAtLeast(1)
            val endIndex = (startIndex + maxLinesHere).coerceAtMost(lines.size)
            val linesForPage = lines.subList(startIndex, endIndex)
            val cardHeight = baseHeight + linesForPage.size * lineSpacing
            if (state.currentY + cardHeight > usableBottom) {
                state.startPage()
                continue
            }
            val rect = RectF(
                PAGE_MARGIN,
                state.currentY,
                PAGE_WIDTH - PAGE_MARGIN,
                state.currentY + cardHeight
            )
            state.canvas.drawRoundRect(rect, 14f, 14f, style.cardBackgroundPaint)
            val textLeft = rect.left + innerPadding
            val titleBaseline = rect.top + innerPadding + style.titlePaint.textSize
            val displayTitle = if (startIndex == 0) {
                card.title
            } else {
                context.getString(R.string.averia_pdf_card_continuation_title, card.title)
            }
            state.canvas.drawText(displayTitle, textLeft, titleBaseline, style.titlePaint)

            var lineY = titleBaseline + titleGap / 2f + style.bodyPaint.textSize
            linesForPage.forEach { line ->
                state.canvas.drawText(line, textLeft, lineY, style.bodyPaint)
                lineY += lineSpacing
            }
            state.currentY += cardHeight + 10f
            startIndex = endIndex
        }
    }

    private fun wrapText(paint: Paint, text: String, maxWidth: Float): List<String> {
        val cleaned = text.replace("\r", "\n").trimEnd()
        if (cleaned.isEmpty()) return emptyList()
        val paragraphs = cleaned.split('\n')
        val lines = mutableListOf<String>()
        paragraphs.forEach { paragraph ->
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) {
                lines += ""
            } else {
                var remaining = trimmed
                while (remaining.isNotEmpty()) {
                    var count = paint.breakText(remaining, true, maxWidth, null)
                    if (count <= 0) break
                    if (count < remaining.length) {
                        val lastSpace = remaining.substring(0, count).lastIndexOf(' ')
                        if (lastSpace > 0) {
                            count = lastSpace + 1
                        }
                    }
                    val piece = remaining.substring(0, count).trimEnd()
                    lines += piece
                    remaining = remaining.substring(count).trimStart()
                }
            }
        }
        return lines
    }
}