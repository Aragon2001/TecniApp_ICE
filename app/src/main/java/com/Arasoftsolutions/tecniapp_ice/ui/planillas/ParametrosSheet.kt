package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetParametrosBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaMapeo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaWorker
import com.Arasoftsolutions.tecniapp_ice.jornada.LaborEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.google.android.material.chip.Chip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import java.time.DayOfWeek
import java.time.format.TextStyle

/** Reglas de la jornada y catálogo de labores. Solo la abre la jefatura. */
class ParametrosSheet : HojaPlanilla(R.layout.sheet_parametros) {

    private val repo by lazy { JornadaRepository.getInstance(requireContext()) }
    private var p = ParametrosJornada()

    private val selector = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::importar) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetParametrosBinding.bind(view)
        lanzar {
            p = savedInstanceState?.getString("p")?.let(JornadaMapeo::parametros) ?: repo.parametros()
            pintar(b)
            b.etAlmuerzoMin.setText(p.almuerzoMinutos.toString())
            b.etExtraMinimo.setText(p.extraMinimo.toString())
            b.etGarantia.setText(p.garantiaSalida.toString())
            b.etTraslado.setText(p.trasladoMaximo.toString())
            b.swAlmuerzoAveria.isChecked = p.almuerzoEnAveriaEsExtra
            b.swFeriados.isChecked = p.feriadosNacionales
            DayOfWeek.values().forEach { d ->
                b.chipsDias.addView(Chip(requireContext()).apply {
                    text = d.getDisplayName(TextStyle.SHORT, ES_CR).replace(".", "").replaceFirstChar { it.titlecase(ES_CR) }
                    isCheckable = true
                    isChecked = d in p.diasLaborales
                    setOnCheckedChangeListener { _, si -> p = p.copy(diasLaborales = if (si) p.diasLaborales + d else p.diasLaborales - d) }
                })
            }
            contarLabores(b)
        }
        b.etEntrada.setOnClickListener { elegirHora(p.entrada, getString(R.string.planilla_entrada)) { p = p.copy(entrada = it); pintar(b) } }
        b.etSalida.setOnClickListener { elegirHora(p.salida, getString(R.string.planilla_salida)) { p = p.copy(salida = it); pintar(b) } }
        b.etSalidaViernes.setOnClickListener { elegirHora(p.salidaViernes, getString(R.string.planilla_salida_viernes)) { p = p.copy(salidaViernes = it); pintar(b) } }
        b.etAlmuerzo.setOnClickListener { elegirHora(p.almuerzoInicio, getString(R.string.planilla_almuerzo)) { p = p.copy(almuerzoInicio = it); pintar(b) } }
        b.etFeriadosPropios.setOnClickListener {
            elegirFecha(JornadaRepository.hoy(), getString(R.string.planilla_feriados_propios), permitirFuturo = true) {
                p = p.copy(feriadosPropios = p.feriadosPropios + it)
                pintar(b)
            }
        }
        b.etFeriadosPropios.setOnLongClickListener {
            p = p.copy(feriadosPropios = emptySet())
            pintar(b)
            true
        }
        b.btnImportar.setOnClickListener {
            selector.launch(arrayOf(DescargaPlanilla.EXCEL, "application/vnd.ms-excel", "text/csv", "text/comma-separated-values", "text/plain"))
        }
        b.btnGuardar.setOnClickListener { boton ->
            val almuerzo = b.etAlmuerzoMin.texto().toIntOrNull()
            val minimo = b.etExtraMinimo.texto().ifBlank { "0" }.toIntOrNull()
            if (!b.tilSalida.exigir(p.salida > p.entrada, R.string.planilla_salida_antes)) return@setOnClickListener
            if (!b.tilSalidaViernes.exigir(p.salidaViernes > p.entrada, R.string.planilla_salida_antes)) return@setOnClickListener
            if (!b.tilAlmuerzoMin.exigir(almuerzo in 0..240, R.string.planilla_minutos_invalidos)) return@setOnClickListener
            if (!b.tilExtraMinimo.exigir(minimo in 0..240, R.string.planilla_minutos_invalidos)) return@setOnClickListener
            val garantia = b.etGarantia.texto().ifBlank { "0" }.toIntOrNull()
            val traslado = b.etTraslado.texto().ifBlank { "0" }.toIntOrNull()
            if (!b.tilGarantia.exigir(garantia in 0..480, R.string.planilla_minutos_invalidos)) return@setOnClickListener
            if (!b.tilTraslado.exigir(traslado in 0..180, R.string.planilla_minutos_invalidos)) return@setOnClickListener
            guardarYCerrar(boton) {
                repo.guardarParametros(
                    p.copy(
                        almuerzoMinutos = almuerzo ?: 0, extraMinimo = minimo ?: 0, garantiaSalida = garantia ?: 0, trasladoMaximo = traslado ?: 0,
                        almuerzoEnAveriaEsExtra = b.swAlmuerzoAveria.isChecked, feriadosNacionales = b.swFeriados.isChecked
                    )
                )
                JornadaWorker.ahora(requireContext())
            }
        }
    }

    private fun pintar(b: SheetParametrosBinding) {
        b.etEntrada.setText(horaTexto(p.entrada))
        b.etSalida.setText(horaTexto(p.salida))
        b.etSalidaViernes.setText(horaTexto(p.salidaViernes))
        b.etAlmuerzo.setText(horaTexto(p.almuerzoInicio))
        b.etFeriadosPropios.setText(p.feriadosPropios.sorted().joinToString { it.corta() })
    }

    private suspend fun contarLabores(b: SheetParametrosBinding) {
        b.tvCatalogo.text = getString(R.string.planilla_catalogo_cuenta, repo.labores().size)
    }

    private fun importar(uri: Uri) = lanzar {
        val b = SheetParametrosBinding.bind(requireView())
        b.btnImportar.isEnabled = false
        try {
            val labores = withContext(Dispatchers.IO) { LaboresImportadas.leer(filas(uri)) }
            if (labores.isEmpty()) {
                avisar(getString(R.string.planilla_importar_vacio))
            } else {
                repo.importarLabores(labores)
                contarLabores(b)
                avisar(getString(R.string.planilla_importadas, labores.size))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter.registrar("importar labores", e)
            avisar(getString(R.string.planilla_importar_error))
        } finally {
            b.btnImportar.isEnabled = true
        }
    }

    private fun filas(uri: Uri): List<List<String>> {
        val bytes = requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
        // Los .xlsx son un ZIP y los .xls un contenedor OLE; lo demás se trata como texto.
        val esExcel = bytes.size > 4 && ((bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) || bytes[0] == 0xD0.toByte())
        if (!esExcel) return LaboresImportadas.csv(bytes)
        return WorkbookFactory.create(bytes.inputStream()).use { libro ->
            val formato = DataFormatter()
            libro.getSheetAt(0).map { fila -> List(maxOf(fila.lastCellNum.toInt(), 0)) { formato.formatCellValue(fila.getCell(it)) } }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("p", JornadaMapeo.json(p))
    }
}

/** Lee el catálogo que entrega la jefatura; acepta las columnas en cualquier orden. */
internal object LaboresImportadas {

    fun csv(bytes: ByteArray): List<List<String>> {
        // Excel en español guarda los CSV en Windows-1252 y con punto y coma.
        val utf8 = bytes.toString(Charsets.UTF_8)
        val texto = (if ('\uFFFD' in utf8) bytes.toString(charset("windows-1252")) else utf8).removePrefix("\uFEFF")
        val separador = listOf(';', '\t', ',').maxBy { s -> texto.lineSequence().firstOrNull().orEmpty().count { it == s } }
        return texto.lineSequence().filter { it.isNotBlank() }.map { celdas(it, separador) }.toList()
    }

    private fun celdas(linea: String, separador: Char): List<String> {
        val salida = mutableListOf<String>()
        val actual = StringBuilder()
        var comillas = false
        var i = 0
        while (i < linea.length) {
            val c = linea[i]
            when {
                c == '"' && comillas && linea.getOrNull(i + 1) == '"' -> { actual.append('"'); i++ }
                c == '"' -> comillas = !comillas
                c == separador && !comillas -> { salida += actual.toString(); actual.clear() }
                else -> actual.append(c)
            }
            i++
        }
        return salida + actual.toString()
    }

    fun leer(filas: List<List<String>>): List<LaborEntity> {
        val titulos = filas.firstOrNull()?.map { it.trim().paraBuscar() } ?: return emptyList()
        fun columna(vararg nombres: String) = titulos.indexOfFirst { t -> nombres.any { it in t } }
        val orden = columna("orden", "sap")
        val categoria = columna("categoria", "tipo", "area")
        val encontrada = columna("labor", "funcion", "actividad", "descripcion", "nombre")
        // Sin títulos reconocibles, la primera columna es la labor y la primera fila también cuenta.
        val nombre = if (encontrada >= 0) encontrada else 0
        val conTitulos = encontrada >= 0
        return filas.drop(if (conTitulos) 1 else 0).mapNotNull { f ->
            val n = f.getOrNull(nombre)?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
            if (n.isBlank()) null else LaborEntity(
                id = "", nombre = n.take(160),
                categoria = f.getOrNull(categoria)?.trim().orEmpty(),
                ordenSap = f.getOrNull(orden)?.trim()?.ifBlank { null }
            )
        }.distinctBy { it.nombre.paraBuscar() to it.ordenSap }
    }
}
