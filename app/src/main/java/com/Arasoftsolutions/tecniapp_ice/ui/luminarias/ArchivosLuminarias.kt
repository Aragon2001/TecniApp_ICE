package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import android.content.Context
import android.net.Uri
import com.Arasoftsolutions.tecniapp_ice.formatos.Emisor
import com.Arasoftsolutions.tecniapp_ice.reportes.Columna
import com.Arasoftsolutions.tecniapp_ice.reportes.Informe
import com.Arasoftsolutions.tecniapp_ice.reportes.InformeExcel
import com.Arasoftsolutions.tecniapp_ice.reportes.InformePdf
import com.Arasoftsolutions.tecniapp_ice.reportes.Tabla
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.Descarga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DescargaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.LaboresImportadas
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaExcel
import java.time.LocalDate
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Machote y reportes de luminarias, iguales a los de la web. */
internal object ArchivosLuminarias {
    private val INDICACIONES = listOf(
        "La localización lleva pueblo, calle y poste: 10 dígitos.", "Una fila por poste. En Cantidad, cuántas lámparas están malas.",
        "El camión se puede dejar vacío: la verá toda la agencia.", "Lo ya pendiente no se duplica."
    )

    fun machote(e: EstadoLuminarias): Descarga {
        val placas = e.vehiculos.map { e.placa(it.id) }
        val opciones = List(maxOf(Falla.entries.size, placas.size, INDICACIONES.size)) { i -> listOf(Falla.entries.getOrNull(i)?.texto, placas.getOrNull(i), INDICACIONES.getOrNull(i)) }
        return Descarga("${Documentos.nombre("Machote luminarias", e.agencia)}.xlsx", DescargaPlanilla.EXCEL) { salida ->
            PlanillaExcel.libro(salida) { hoja ->
                hoja("Luminarias", ReglasLuminaria.COLUMNAS, listOf(20, 10, 18, 28, 18, 40, 12), emptyList())
                hoja("Opciones", listOf("Fallas", "Camiones", "Indicaciones"), listOf(20, 12, 64), opciones)
            }
        }
    }

    fun leer(c: Context, uri: Uri): List<FilaMachote> {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
        val esExcel = bytes.size > 4 && ((bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) || bytes[0] == 0xD0.toByte())
        val hojas = if (!esExcel) listOf("1" to LaboresImportadas.csv(bytes).mapIndexed { i, f -> i + 1 to f }) else WorkbookFactory.create(bytes.inputStream()).use { libro ->
            val formato = DataFormatter()
            libro.sheetIterator().asSequence().map { h -> h.sheetName to h.map { f -> f.rowNum + 1 to List(maxOf(f.lastCellNum.toInt(), 0)) { formato.formatCellValue(f.getCell(it)) } } }.toList()
        }
        return hojas.filter { ReglasLuminaria.normalizar(it.first) != "opciones" }.flatMap { (hoja, filas) -> filas(hoja, filas) }
    }

    /** La primera fila con «Localización» trae los títulos. */
    fun filas(hoja: String, filas: List<Pair<Int, List<String>>>): List<FilaMachote> {
        val i = filas.indexOfFirst { (_, f) -> f.any { "localizacion" in ReglasLuminaria.normalizar(it) } }
        if (i < 0) return emptyList()
        val titulos = filas[i].second
        return filas.drop(i + 1).map { (n, f) -> FilaMachote(hoja, n, titulos.mapIndexed { k, t -> t to f.getOrElse(k) { "" } }.filter { it.first.isNotBlank() }.toMap()) }
    }

    suspend fun reporte(c: Context, e: EstadoLuminarias, excel: Boolean): Descarga? {
        if (e.lista.isEmpty()) return null
        val (hechas, pendientes) = e.lista.partition { it.reparada }
        val promedio = if (hechas.isEmpty()) 0 else Math.round(hechas.map { ReglasLuminaria.dias(it.fechaRegistro, it.fechaReparacion ?: it.fechaRegistro) }.average())
        val ordenes = OrdenesSap.deLamparas(c, e.lista.map { it.localizacion })
        val i = Informe(
            "Reporte general de luminarias", TextoLuminaria.fecha(System.currentTimeMillis()), listOf("Agencia" to e.agencia, "Preparó" to e.yo.nombre),
            listOf("Reportes" to "${e.lista.size}", "Pendientes" to "${pendientes.size}", "Reparadas" to "${hechas.size}", "Días promedio" to "$promedio"),
            listOf(Tabla(
                "Luminarias",
                listOf(
                    Columna("Estado", 58f), Columna("Localización", 92f), Columna("Orden SAP", 60f), Columna("Lámparas", 50f, true), Columna("Falla", 66f), Columna("Cliente", 84f), Columna("Contacto", 0f), Columna("Observaciones", 94f), Columna("Reportó", 0f),
                    Columna("Ejecutor", 100f), Columna("Vehículo", 55f), Columna("Fecha registro", 65f), Columna("Fecha reparación", 65f), Columna("Días", 0f, true), Columna("Luminaria instalada", 0f), Columna("Materiales", 0f), Columna("Por qué sigue pendiente", 0f)
                ),
                e.lista.sortedByDescending { it.fechaRegistro }.map { l ->
                    listOf(
                        TextoLuminaria.estado(l), ReglasLuminaria.verPoste(l.localizacion), ordenes[l.localizacion], l.cantidad, ReglasLuminaria.nombreFalla(l.falla), l.cliente, l.contacto, l.observaciones, l.creadoPor,
                        l.ejecutorNombre, e.placa(l.vehiculoId), TextoLuminaria.fechaHora(l.fechaRegistro), TextoLuminaria.fechaHora(l.fechaReparacion), ReglasLuminaria.dias(l.fechaRegistro, l.fechaReparacion ?: System.currentTimeMillis()), l.instalada?.let(ReglasLuminaria::verInstalada), TextoLuminaria.materiales(l), l.motivo
                    )
                }
            ))
        )
        val nombre = Documentos.nombre("Luminarias", e.agencia, LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM", Locale("es", "CR"))).replace(".", ""))
        return if (excel) Descarga("$nombre.xlsx", DescargaPlanilla.EXCEL) { InformeExcel.escribir(i, it, Emisor.de(c.applicationContext)) } else Descarga("$nombre.pdf", DescargaPlanilla.PDF) { InformePdf(c.applicationContext, i).escribir(it) }
    }
}
