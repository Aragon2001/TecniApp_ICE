package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import kotlinx.coroutines.CancellationException
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioConVehiculo
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.google.firebase.auth.FirebaseAuth
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class InventarioMensaje {
    data class Exito(val texto: String) : InventarioMensaje()
    data class Error(val texto: String) : InventarioMensaje()
}

data class InventarioUiState(
    val vehiculos: List<VehiculosEntity> = emptyList(),
    val inventario: List<InventarioConVehiculo> = emptyList(),
    val inventarioCompleto: List<InventarioConVehiculo> = emptyList(),
    val vehiculoSeleccionado: Int? = null,
    val isProcessing: Boolean = false,
    val entregas: EntregasDeCamion? = null,
    /** El camión elegido es el propio, o quien mira es de la jefatura: puede responder y entregar. */
    val puedeEntregar: Boolean = false,
    val uid: String = ""
)

/** Lo del camión elegido que pasa por el descargo. */
data class DescargoUiState(
    val placa: String = "", val porDescargar: List<PorDescargar> = emptyList(), val firmas: List<FirmaDeGasto> = emptyList(), val solicitudes: List<Descargo> = emptyList(),
    /** Puede pedir el descargo. */
    val puede: Boolean = false,
    /** Puede aprobar lo que gastó otra cuadrilla: el encargado o, sin encargado, cualquiera del camión. */
    val firma: Boolean = false, val listo: Boolean = false
)

class InventarioViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = RoomRepository.getInstance(app)
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private var vehiculoPreferidoId: Int? = null

    private val _mensajes = MutableStateFlow<InventarioMensaje?>(null)
    val mensajes: StateFlow<InventarioMensaje?> = _mensajes.asStateFlow()

    private val _uiState = MutableStateFlow(InventarioUiState())
    val uiState: StateFlow<InventarioUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            cargarPreferenciasUsuario()
        }
        cargarDatosIniciales()
        observarEntregas()
        observarDescargo()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observarEntregas() {
        val uid = auth.currentUser?.uid ?: return
        viewModelScope.launch(ErrorReporter.handler) {
            _uiState.map { e -> e.vehiculos.firstOrNull { it.id == e.vehiculoSeleccionado } }.distinctUntilChangedBy { it?.id }.flatMapLatest { v ->
                val usuario = repository.obtenerUsuario(uid)
                val cuadrilla = Entregas.cuadrilla(v?.placaRaw?.ifBlank { null } ?: v?.placa?.toString())
                val puede = v != null && (Rol.esJefatura(usuario?.rol) || VehiculoPlacaUtils.mismaPlaca(usuario?.placaVehiculo, cuadrilla))
                if (v == null || cuadrilla.isEmpty()) flowOf(null to false) else Entregas.observar(cuadrilla).map<List<Entrega>, Pair<EntregasDeCamion?, Boolean>> { EntregasDeCamion.de(it, cuadrilla) to puede }.onStart { emit(null to puede) }
            }.collect { (entregas, puede) -> _uiState.update { it.copy(entregas = entregas, puedeEntregar = puede, uid = uid) } }
        }
    }

    private val _descargo = MutableStateFlow(DescargoUiState())
    val descargo: StateFlow<DescargoUiState> = _descargo.asStateFlow()
    private val jornada = JornadaRepository.getInstance(app)

    suspend fun yo() = jornada.trabajador()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observarDescargo() = viewModelScope.launch(ErrorReporter.handler) {
        _uiState.map { e -> e.vehiculos.firstOrNull { it.id == e.vehiculoSeleccionado } }.distinctUntilChangedBy { it?.id }.flatMapLatest { v ->
            val yo = yo()
            val placa = v?.placaRaw?.ifBlank { null } ?: v?.placa?.toString().orEmpty()
            val cuadrilla = Entregas.cuadrilla(placa)
            if (v == null || yo == null || cuadrilla.isEmpty()) return@flatMapLatest flowOf(DescargoUiState())
            val mio = yo.esSupervisor || Entregas.cuadrilla(yo.placa) == cuadrilla
            val encargado = if (mio && !yo.esSupervisor) runCatching { jornada.encargados(listOf(cuadrilla))[cuadrilla] }.getOrNull() else null
            combine(Descargos.firmas(cuadrilla), Descargos.solicitudes(cuadrilla)) { firmas, solicitudes ->
                DescargoUiState(
                    placa, ReglasDescargo.porDescargar(Descargos.gastado(getApplication(), v) + ReglasDescargo.deLabores(firmas, System.currentTimeMillis() - Descargos.VENTANA_MS), firmas, solicitudes), firmas.sortedByDescending { it.en }, solicitudes.sortedByDescending { it.creada },
                    mio, yo.esSupervisor || (mio && (encargado.isNullOrBlank() || encargado == yo.uid)), listo = true
                )
            }.onStart { emit(DescargoUiState(placa, puede = mio)) }
        }.collect { _descargo.value = it }
    }

    suspend fun solicitar(placa: String, id: String, gastos: List<GastoDeTrabajo>) = cerrar("Solicitud hecha") { Descargos.solicitar(placa, id, gastos) }
    suspend fun cerrar(listo: String, accion: suspend () -> Unit) {
        accion()
        _mensajes.value = InventarioMensaje.Exito(listo)
    }

    fun responderGasto(f: FirmaDeGasto, aprobar: Boolean, nota: String = "") = procesando {
        try {
            cerrar(if (aprobar) "Gasto aprobado" else "Gasto rechazado") { Descargos.responder(_descargo.value.placa, f, aprobar, nota) }
        } catch (x: IllegalStateException) {
            if (x is CancellationException) throw x
            _mensajes.value = InventarioMensaje.Error(x.message.orEmpty())
        }
    }

    /** Se envía al servidor de una vez: el otro camión tiene que verla para aprobarla. */
    suspend fun entregar(id: String, de: Int, a: Int, materiales: List<MaterialEntrega>) {
        Entregas.enviar(id, repository.claveDeVehiculo(de), repository.claveDeVehiculo(a), materiales)
        _mensajes.value = InventarioMensaje.Exito("Entrega enviada. Falta que la aprueben.")
    }

    fun responder(e: Entrega, accion: String, listo: String) = procesando {
        try {
            Entregas.responder(e, accion)
            _mensajes.value = InventarioMensaje.Exito(listo)
        } catch (x: IllegalStateException) {
            if (x is CancellationException) throw x
            _mensajes.value = InventarioMensaje.Error(x.message.orEmpty())
        }
    }

    private fun cargarDatosIniciales() {
        viewModelScope.launch(ErrorReporter.handler) {
            val vehiculosFlow = repository.observarVehiculosCatalogo()
            val inventarioFlow = repository.observarInventarioGeneral()
            combine(vehiculosFlow, inventarioFlow) { vehiculos, inventario ->
                vehiculos to inventario
            }.collect { (vehiculos, inventario) ->
                // El vehículo puede llegar después de abrir la pantalla, con la primera descarga.
                if (vehiculoPreferidoId == null) cargarPreferenciasUsuario()
                val seleccionadoActual = _uiState.value.vehiculoSeleccionado
                val seleccionado = resolveVehiculoSeleccionado(vehiculos, seleccionadoActual)
                _uiState.value = _uiState.value.copy(
                    vehiculos = vehiculos,
                    inventarioCompleto = inventario,
                    inventario = filtrarInventario(inventario, seleccionado),
                    vehiculoSeleccionado = seleccionado
                )
            }
        }
    }

    private suspend fun cargarPreferenciasUsuario() {
        val uid = auth.currentUser?.uid ?: return
        val usuario = repository.obtenerUsuario(uid) ?: return
        val placa = usuario.placaVehiculo?.trim().orEmpty()
        val vehiculo = VehiculoPlacaUtils.parsePlacaLong(placa)?.let { repository.obtenerVehiculoPorPlaca(it) }
        vehiculoPreferidoId = vehiculo?.id
        aplicarVehiculoPreferidoSiAplica()
    }

    private fun aplicarVehiculoPreferidoSiAplica() {
        val vehiculos = _uiState.value.vehiculos
        val seleccionadoActual = _uiState.value.vehiculoSeleccionado
        val seleccionado = resolveVehiculoSeleccionado(vehiculos, seleccionadoActual)
        if (seleccionado != seleccionadoActual) {
            _uiState.value = _uiState.value.copy(
                vehiculoSeleccionado = seleccionado,
                inventario = filtrarInventario(_uiState.value.inventarioCompleto, seleccionado)
            )
        }
    }

    private fun resolveVehiculoSeleccionado(
        vehiculos: List<VehiculosEntity>,
        seleccionadoActual: Int?
    ): Int? {
        val actualValido = seleccionadoActual?.takeIf { id -> vehiculos.any { it.id == id } }
        if (actualValido != null) return actualValido
        return vehiculoPreferidoId?.takeIf { id -> vehiculos.any { it.id == id } }
    }

    fun seleccionarVehiculo(id: Int?) {
        _uiState.value = _uiState.value.copy(vehiculoSeleccionado = id)
        filtrarInventario()
    }

    private fun filtrarInventario() {
        val seleccionado = _uiState.value.vehiculoSeleccionado
        val inventario = _uiState.value.inventarioCompleto
        _uiState.value = _uiState.value.copy(
            inventario = filtrarInventario(inventario, seleccionado)
        )
    }

    /** `isProcessing` se restablece también si la operación falla. */
    private fun procesando(bloque: suspend () -> Unit) {
        _uiState.value = _uiState.value.copy(isProcessing = true)
        viewModelScope.launch(ErrorReporter.handler) {
            try {
                bloque()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ErrorReporter.registrar("inventario", e)
                _mensajes.value = InventarioMensaje.Error("No se pudo guardar el cambio. Intenta de nuevo.")
            } finally {
                _uiState.value = _uiState.value.copy(isProcessing = false)
            }
        }
    }

    fun ajustarCantidad(item: InventarioConVehiculo, delta: Double) {
        val vehiculoId = item.item.vehiculoId
        if (delta == 0.0) return
        procesando {
            repository.ajustarInventario(
                vehiculoId,
                item.item.codigoMaterial.trim(),
                item.item.descripcionMaterial.trim(),
                delta
            )
            _uiState.value = _uiState.value.copy(isProcessing = false)
            _mensajes.value = InventarioMensaje.Exito("Inventario actualizado")
        }
    }

    fun eliminarItem(item: InventarioConVehiculo) {
        procesando {
            repository.eliminarInventarioItem(item.item.id)
            _uiState.value = _uiState.value.copy(isProcessing = false)
            _mensajes.value = InventarioMensaje.Exito("Material eliminado del inventario")
        }
    }

    fun procesarCsv(uri: Uri) {
        val vehiculoId = _uiState.value.vehiculoSeleccionado
        if (vehiculoId == null) {
            val texto = getApplication<Application>().getString(R.string.inventario_error_seleccionar_camion)
            _mensajes.value = InventarioMensaje.Error(texto)
            return
        }
        procesando {
            val pares = leerCsv(uri)
            if (pares.isEmpty()) {
                _mensajes.value = InventarioMensaje.Error("El archivo está vacío")
                _uiState.value = _uiState.value.copy(isProcessing = false)
                return@procesando
            }
            repository.cargarInventarioDesdeCsv(vehiculoId, pares)
            _uiState.value = _uiState.value.copy(isProcessing = false)
            _mensajes.value = InventarioMensaje.Exito("Inventario reemplazado con la carga CSV")
        }
    }

    fun procesarPdf(uri: Uri) {
        val vehiculoId = _uiState.value.vehiculoSeleccionado
        if (vehiculoId == null) {
            val texto = getApplication<Application>().getString(R.string.inventario_error_seleccionar_camion)
            _mensajes.value = InventarioMensaje.Error(texto)
            return
        }
        procesando {
            try {
                val pares = leerPdf(uri)
                if (pares.isEmpty()) {
                    _mensajes.value = InventarioMensaje.Error(
                        getApplication<Application>().getString(R.string.inventario_pdf_error_vacio)
                    )
                    _uiState.value = _uiState.value.copy(isProcessing = false)
                    return@procesando
                }
                val codigos = pares.map { it.first }.toSet()
                val codigosExistentes = repository.obtenerCodigosMateriales(codigos)
                repository.cargarInventarioDesdeLista(vehiculoId, pares)
                val faltantes = codigos.minus(codigosExistentes)
                val mensaje = if (faltantes.isNotEmpty()) {
                    getApplication<Application>().getString(
                        R.string.inventario_pdf_exito_con_faltantes,
                        faltantes.size
                    )
                } else {
                    getApplication<Application>().getString(R.string.inventario_pdf_exito)
                }
                _uiState.value = _uiState.value.copy(isProcessing = false)
                _mensajes.value = InventarioMensaje.Exito(mensaje)
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(isProcessing = false)
                _mensajes.value = InventarioMensaje.Error(
                    getApplication<Application>().getString(R.string.inventario_pdf_error_lectura)
                )
            }
        }
    }

    private suspend fun leerCsv(uri: Uri): List<Pair<String, Double>> = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: return@withContext emptyList()
        BufferedReader(InputStreamReader(input)).useLines { lines ->
            lines.mapNotNull { row ->
                // Excel en español separa con ";" y usa coma decimal.
                val separador = if (';' in row) ';' else ','
                val parts = row.removePrefix("\uFEFF").split(separador)
                if (parts.size < 2) return@mapNotNull null
                val codigo = parts[0].trim().trim('"')
                val cantidad = parts[1].trim().trim('"').replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
                if (codigo.isEmpty()) return@mapNotNull null
                codigo to cantidad
            }.toList()
        }
    }

    private suspend fun leerPdf(uri: Uri): List<Pair<String, Double>> = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: return@withContext emptyList()
        PDFBoxResourceLoader.init(getApplication())
        input.use { stream ->
            val document = PDDocument.load(stream)
            document.use { pdf ->
                val stripper = PDFTextStripper().apply { sortByPosition = true }
                val text = stripper.getText(pdf)
                val acumulados = mutableMapOf<String, Double>()
                text.lineSequence().forEach { line ->
                    val columns = line.trim()
                        .split(Regex("\\s{2,}"))
                        .filter { it.isNotBlank() }
                    val (codigo, cantidad) = if (columns.size > 1) {
                        val codigoCol = columns.first().trim()
                        if (!codigoCol.matches(Regex("\\d{5,}"))) return@forEach
                        codigoCol to (buscarCantidad(columns.drop(1)) ?: return@forEach)
                    } else {
                        val fallback = parseLineaInventario(line) ?: return@forEach
                        fallback
                    }
                    val actual = acumulados[codigo] ?: 0.0
                    acumulados[codigo] = actual + cantidad
                }
                acumulados.toList()
            }
        }
    }

    private fun parseLineaInventario(line: String): Pair<String, Double>? {
        val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val codigoIndex = tokens.indexOfFirst { it.matches(Regex("\\d{5,}")) }
        if (codigoIndex < 0) return null
        val codigo = tokens[codigoIndex]
        val loteIndex = tokens.indexOfFirst {
            it.equals("ICE", ignoreCase = true) || it.startsWith("NOVA", ignoreCase = true)
        }
        val cantidad = if (loteIndex > codigoIndex) {
            buscarCantidad(tokens.subList(codigoIndex + 1, loteIndex).reversed())
        } else {
            buscarCantidad(tokens.drop(codigoIndex + 1))
        }
        return cantidad?.let { codigo to it }
    }

    private fun buscarCantidad(columns: List<String>): Double? {
        columns.forEach { col ->
            val normalized = col.trim().replace(",", ".")
            if (normalized.matches(Regex("\\d+(?:\\.\\d+)?")) && col.none { it.isLetter() || it == '/' }) {
                return normalized.toDoubleOrNull()
            }
        }
        return null
    }

    fun consumirMensaje() {
        _mensajes.value = null
    }

    private fun filtrarInventario(
        inventario: List<InventarioConVehiculo>,
        seleccionado: Int?
    ): List<InventarioConVehiculo> {
        return if (seleccionado == null) {
            inventario
        } else {
            inventario.filter { it.item.vehiculoId == seleccionado }
        }
    }
}
