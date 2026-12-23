package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import java.io.File

object PdfReportExporter {

    data class ExportPayload(
        val tipo: ReportType,
        val data: ReportExportData,
        val resumen: ResumenTotales?,
        val rango: String
    )

    fun export(context: Context, payload: ExportPayload, outputFile: File) {
        val document = PdfDocument()
        try {
            Hoja(context, document, payload).dibujar()
            outputFile.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
    }

    fun buildContentUri(context: Context, file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    /** Bloques del documento, en el orden en que se imprimen. */
    private sealed interface Bloque {
        data class Seccion(val texto: String) : Bloque
        data class Ficha(val titulo: String, val estado: String, val datos: List<Pair<String, String>>) : Bloque
        data class Fila(val texto: String, val valor: String) : Bloque
    }

    private fun bloques(context: Context, data: ReportExportData): List<Bloque> = buildList {
        fun seccion(res: Int) = add(Bloque.Seccion(context.getString(res)))
        when (data) {
            is ReportExportData.MiResumen -> {
                seccion(R.string.reportes_pdf_seccion_resumen)
                data.items.forEach { add(Bloque.Fila(it.titulo, it.valor)) }
            }
            is ReportExportData.MisAverias -> {
                seccion(R.string.reportes_pdf_seccion_averias)
                data.items.forEach { item ->
                    add(
                        Bloque.Ficha(
                            titulo = "Caso ${item.caseId}",
                            estado = item.estado,
                            datos = listOf(
                                "Región / Provincia" to unir(item.region, item.provincia),
                                "Agencia" to item.agencia,
                                "Cliente / NISE" to unir(item.cliente, item.nise),
                                "Ubicación" to item.ubicacion,
                                "Dirección" to item.direccion,
                                "Causa" to item.causa,
                                "Observaciones" to item.observaciones,
                                "Afectación" to item.tipoAfectacion,
                                "Clientes afectados" to item.clientesAfectados,
                                "Medidor" to item.numeroMedidor,
                                "Referencia de medidor" to item.medidorReferencia,
                                "Técnico asignado" to item.tecnicoAsignado,
                                "Técnico que atendió" to item.tecnicoAtendio,
                                "Vehículo" to item.vehiculoAsignado,
                                "Reporte" to item.fechaReporte,
                                "Llegada" to item.fechaLlegada,
                                "Atención" to item.fechaAtencion,
                                "Km inicio / llegada / final" to
                                    unir(item.kilometrajeInicio, item.kilometrajeLlegada, item.kilometrajeFinal),
                                "Materiales (${item.materialesCantidad})" to item.materialesResumen
                            ).filter { (_, valor) -> valor.isNotBlank() }
                        )
                    )
                }
            }
            is ReportExportData.MisLuminarias -> {
                seccion(R.string.reportes_pdf_seccion_luminarias)
                data.items.forEach { add(Bloque.Fila("${it.localizacion} · ${it.fecha}", "${it.estado}")) }
            }
            is ReportExportData.MiInventario -> {
                seccion(R.string.reportes_pdf_seccion_inventario)
                data.generales.forEach { add(Bloque.Fila(it.descripcion, "${it.cantidad} ${it.unidad}")) }
            }
            is ReportExportData.MiBitacora -> {
                seccion(R.string.reportes_pdf_seccion_bitacora)
                with(data.resumen) {
                    listOf(
                        context.getString(R.string.reportes_bitacora_horas, horasTrabajadas),
                        context.getString(R.string.reportes_bitacora_km, kilometros),
                        context.getString(R.string.reportes_bitacora_km_inicial, kilometrajeInicial),
                        context.getString(R.string.reportes_bitacora_km_final, kilometrajeFinal),
                        context.getString(R.string.reportes_bitacora_averias, averiasAtendidas),
                        context.getString(R.string.reportes_bitacora_luminarias, luminariasReparadas),
                        context.getString(R.string.reportes_bitacora_labores, laboresEjecutadas)
                    )
                }.forEach { add(Bloque.Fila(it, "")) }
                data.eventos.forEach { add(Bloque.Fila("${it.tipo}: ${it.descripcion}", "")) }
            }
            is ReportExportData.MiEtmCamion -> {
                seccion(R.string.reportes_pdf_seccion_etm)
                data.eventos.forEach {
                    add(Bloque.Fila("${it.fecha} · ${it.referencia}: ${it.descripcion}", "${it.cantidad}"))
                }
            }
        }
    }

    private fun unir(vararg partes: String): String =
        if (partes.all { it.isBlank() }) "" else partes.joinToString(" / ") { it.ifBlank { "-" } }

    private class Hoja(
        private val context: Context,
        private val document: PdfDocument,
        private val payload: ExportPayload
    ) {
        // Colores fijos del tema de día: el papel es blanco aunque la app esté en modo noche.
        private val tinta = Color.parseColor("#0E1B2A")
        private val apagado = Color.parseColor("#51606E")
        private val azul = Color.parseColor("#005DAA")
        private val tarjeta = Color.parseColor("#F1F2EF")
        private val borde = Color.parseColor("#D5D8D2")

        private val negrita = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
        private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT

        private val relleno = Paint(Paint.ANTI_ALIAS_FLAG)
        private var numero = 0
        private lateinit var page: PdfDocument.Page
        private lateinit var canvas: Canvas
        private var y = 0f

        private fun letra(tam: Float, color: Int, fuente: Typeface = media) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = fuente }

        private val pTitulo = letra(20f, Color.WHITE, negrita)
        private val pCabecera = letra(11f, Color.parseColor("#D3E6F7"))
        private val pSeccion = letra(14f, tinta, negrita)
        private val pFicha = letra(12f, tinta, negrita)
        private val pEtiqueta = letra(9f, apagado)
        private val pTexto = letra(10.5f, tinta)
        private val pValor = letra(10.5f, tinta, negrita)
        private val pCifra = letra(20f, tinta, negrita)
        private val pPie = letra(9f, apagado)

        fun dibujar() {
            abrir()
            payload.resumen?.let(::indicadores)
            val bloques = bloques(context, payload.data)
            bloques.forEach {
                when (it) {
                    is Bloque.Seccion -> seccion(it.texto)
                    is Bloque.Ficha -> ficha(it)
                    is Bloque.Fila -> fila(it)
                }
            }
            if (bloques.size <= 1) fila(Bloque.Fila(context.getString(R.string.reportes_pdf_sin_datos), ""))
            cerrar()
        }

        private fun abrir() {
            numero++
            page = document.startPage(PdfDocument.PageInfo.Builder(ANCHO, ALTO, numero).create())
            canvas = page.canvas
            relleno.color = azul
            if (numero == 1) {
                canvas.drawRect(0f, 0f, ANCHO.toFloat(), 96f, relleno)
                canvas.drawText(context.getString(payload.tipo.titleRes), MARGEN, 44f, pTitulo)
                canvas.drawText(context.getString(R.string.reportes_pdf_title), MARGEN, 63f, pCabecera)
                canvas.drawText(context.getString(R.string.reportes_pdf_rango, payload.rango), MARGEN, 79f, pCabecera)
                y = 116f
            } else {
                canvas.drawRect(0f, 0f, ANCHO.toFloat(), 8f, relleno)
                y = 36f
            }
        }

        private fun cerrar() {
            canvas.drawText(context.getString(R.string.reportes_pdf_footer), MARGEN, ALTO - 24f, pPie)
            val pagina = context.getString(R.string.reportes_pdf_pagina, numero)
            canvas.drawText(pagina, ANCHO - MARGEN - pPie.measureText(pagina), ALTO - 24f, pPie)
            document.finishPage(page)
        }

        private fun reservar(alto: Float) {
            if (y + alto > LIMITE) {
                cerrar()
                abrir()
            }
        }

        private fun indicadores(r: ResumenTotales) {
            val datos = listOf(
                r.totalAverias to R.string.reportes_pdf_kpi_averias,
                r.totalMateriales to R.string.reportes_pdf_kpi_materiales,
                r.totalMaterialesDistintos to R.string.reportes_pdf_kpi_codigos
            )
            val ancho = (UTIL - 2 * 10f) / 3
            datos.forEachIndexed { i, (valor, etiqueta) ->
                val x = MARGEN + i * (ancho + 10f)
                relleno.color = tarjeta
                canvas.drawRoundRect(x, y, x + ancho, y + 54f, 8f, 8f, relleno)
                canvas.drawText(valor.toString(), x + 12f, y + 27f, pCifra)
                canvas.drawText(context.getString(etiqueta), x + 12f, y + 43f, pEtiqueta)
            }
            y += 74f
        }

        private fun seccion(texto: String) {
            reservar(50f)
            canvas.drawText(texto, MARGEN, y + 14f, pSeccion)
            y += 26f
        }

        private fun ficha(f: Bloque.Ficha) {
            val columna = (UTIL - 36f) / 2
            // Los textos largos ocupan todo el ancho; los cortos van de dos en dos.
            val filas = mutableListOf<List<Pair<String, List<String>>>>()
            var pendiente: Pair<String, List<String>>? = null
            f.datos.forEach { (etiqueta, valor) ->
                if (pTexto.measureText(valor) <= columna) {
                    val actual = etiqueta to listOf(valor)
                    val previo = pendiente
                    if (previo == null) pendiente = actual
                    else { filas += listOf(previo, actual); pendiente = null }
                } else {
                    pendiente?.let { filas += listOf(it) }
                    pendiente = null
                    filas += listOf(etiqueta to wrapLine(valor, pTexto, UTIL - 24f))
                }
            }
            pendiente?.let { filas += listOf(it) }

            fun alto(fila: List<Pair<String, List<String>>>) = 14f + fila.maxOf { it.second.size } * 13f + 4f
            val total = 32f + filas.sumOf { alto(it).toDouble() }.toFloat() + 6f
            val cabe = total <= LIMITE - 36f
            reservar(if (cabe) total else 80f)
            if (cabe) {
                relleno.color = tarjeta
                canvas.drawRoundRect(MARGEN, y, MARGEN + UTIL, y + total, 8f, 8f, relleno)
            }
            canvas.drawText(f.titulo, MARGEN + 12f, y + 20f, pFicha)
            canvas.drawText(f.estado, MARGEN + UTIL - 12f - pValor.measureText(f.estado), y + 20f, pValor)
            y += 32f
            filas.forEach { fila ->
                if (!cabe) reservar(alto(fila))
                fila.forEachIndexed { i, (etiqueta, renglones) ->
                    val x = MARGEN + 12f + i * (columna + 12f)
                    canvas.drawText(etiqueta, x, y + 9f, pEtiqueta)
                    renglones.forEachIndexed { n, r -> canvas.drawText(r, x, y + 22f + n * 13f, pTexto) }
                }
                y += alto(fila)
            }
            y += 6f + 10f
        }

        private fun fila(f: Bloque.Fila) {
            val anchoValor = if (f.valor.isEmpty()) 0f else pValor.measureText(f.valor) + 12f
            val renglones = wrapLine(f.texto, pTexto, UTIL - anchoValor)
            val alto = renglones.size * 14f + 10f
            reservar(alto)
            renglones.forEachIndexed { i, r -> canvas.drawText(r, MARGEN, y + 13f + i * 14f, pTexto) }
            if (f.valor.isNotEmpty()) {
                canvas.drawText(f.valor, MARGEN + UTIL - pValor.measureText(f.valor), y + 13f, pValor)
            }
            y += alto
            relleno.color = borde
            canvas.drawRect(MARGEN, y - 4f, MARGEN + UTIL, y - 3.5f, relleno)
        }
    }

    private const val ANCHO = 595
    private const val ALTO = 842
    private const val MARGEN = 40f
    private const val UTIL = ANCHO - 2 * MARGEN
    private const val LIMITE = ALTO - 48f

    private fun wrapLine(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isBlank()) return listOf("")
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var current = ""
        words.forEach { word ->
            val candidate = if (current.isBlank()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotBlank()) {
                    lines += current
                }
                current = word
            }
        }
        if (current.isNotBlank()) lines += current
        return if (lines.isEmpty()) listOf("") else lines
    }

}
