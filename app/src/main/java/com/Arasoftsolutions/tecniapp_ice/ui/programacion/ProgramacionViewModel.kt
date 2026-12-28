package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class ProgramacionUiState(
    val rol: String = "TECNICO",
    val uid: String = "",
    val subregion: String = "",
    val agenciaTag: String = "",
    val vehiculoPropio: String = "",
    val vehiculoFiltro: String? = null,
    val estadoFiltro: String? = null,
    val items: List<ProgramacionEntity> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
    val creando: Boolean = false,
    val ordenCreada: Boolean = false
) {
    val isSupervisor get() = Rol.esJefatura(rol)
    val isAdmin get() = Rol.esAdministrador(rol)
    val isTecnico get() = !isSupervisor
}

class ProgramacionViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.getInstance(app)
    private val repository = ProgramacionRepository(db)
    private val usuarioDao = db.usuarioDao()
    private val vehiculoDao = db.vehiculoDao()
    private val auth = FirebaseAuth.getInstance()

    private val userState = MutableStateFlow(ProgramacionUiState())
    private val sourceItems = MutableStateFlow<List<ProgramacionEntity>>(emptyList())

    val uiState: StateFlow<ProgramacionUiState> = combine(userState, sourceItems) { state, raw ->
        val estado = state.estadoFiltro
        val vehiculo = state.vehiculoFiltro
        val filtered = raw.filter { item ->
            (estado.isNullOrBlank() || item.estado == estado) &&
                (vehiculo.isNullOrBlank() || item.vehiculoId == vehiculo)
        }
        state.copy(items = filtered, loading = false)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProgramacionUiState())

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            val uid = auth.currentUser?.uid.orEmpty()
            val user = usuarioDao.getByUid(uid)
            val rol = Rol.de(user?.rol).clave.uppercase()
            val subregion = user?.subregion.orEmpty()
            val agenciaTag = user?.agencia.orEmpty().ifBlank { subregion }
            // La placa del usuario ("829-227") puede no coincidir textualmente con el
            // vehiculoId de las programaciones (clave del nodo de vehículos): se resuelve
            // por placa normalizada contra el catálogo local.
            val placaUsuario = user?.placaVehiculo?.trim().orEmpty()
            val vehiculoPropio = resolverVehiculoId(placaUsuario)

            userState.value = userState.value.copy(
                rol = rol,
                uid = uid,
                subregion = subregion,
                agenciaTag = agenciaTag,
                vehiculoPropio = vehiculoPropio,
                vehiculoFiltro = if (rol == "TECNICO") vehiculoPropio.ifBlank { null } else null
            )

            user?.let { prepararSubregiones(it) }
            val flow = if (rol == "TECNICO" && vehiculoPropio.isNotBlank()) {
                repository.observeTodasOrdenesTecnico(agenciaTag, vehiculoPropio, uid)
            } else {
                repository.observeOrdenesSupervisor(agenciaTag)
            }
            flow.collect { sourceItems.value = it }
        }
    }

    fun sync() {
        viewModelScope.launch(ErrorReporter.handler) {
            val current = userState.value
            if (current.subregion.isBlank()) return@launch
            runCatching {
                repository.syncScoped(
                    current.subregion,
                    if (current.isTecnico) current.vehiculoPropio.ifBlank { null } else null
                )
            }.onFailure { t ->
                userState.value = userState.value.copy(
                    message = "No se pudo sincronizar: ${t.message ?: "error de conexión"}"
                )
            }
        }
    }

    /** Lo que ve la jefatura de su subregión; coordinación y administración pueden elegir otra. */
    private val _subregion = MutableStateFlow("")
    val subregion: StateFlow<String> = _subregion
    val subregiones = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    fun elegirSubregion(clave: String) { _subregion.value = clave }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val sugeridos: StateFlow<List<Sugerido>> = _subregion.flatMapLatest { if (it.isEmpty()) flowOf(emptyList()) else Sugeridos.observar(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private suspend fun prepararSubregiones(user: UserEntity) {
        if (!Rol.esJefatura(user.rol)) return
        _subregion.value = Rol.claveSubregion(user.lugar().subregion)
        if (Rol.de(user.rol) == com.Arasoftsolutions.tecniapp_ice.session.NombreRol.SUPERVISOR) return
        val repo = com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository.getInstance(getApplication())
        val suya = repo.observarRegiones().first().firstOrNull { ReglasZona.region(it.nombre) == ReglasZona.region(user.lugar().region) }
        subregiones.value = repo.observarSubregiones().first().filter { Rol.esAdministrador(user.rol) || (suya != null && ReglasZona.etiqueta(it.regionId) in listOf(suya.id, suya.nombre).map(ReglasZona::etiqueta)) }
            .map { Rol.claveSubregion(it.nombre) to it.nombre }.distinctBy { it.first }.sortedBy { it.second }
    }

    fun resolver(s: Sugerido, estado: String, motivo: String = "") {
        // Fuera del modelo: al crear la orden la pantalla se cierra enseguida.
        val app = getApplication<Application>()
        (app as com.Arasoftsolutions.tecniapp_ice.TecniApp).applicationScope.launch(ErrorReporter.handler) {
            val user = usuarioDao.getByUid(auth.currentUser?.uid.orEmpty()) ?: return@launch
            try {
                Sugeridos.resolver(s, estado, user.uid, listOfNotNull(user.nombre, user.apellidosCompletos).joinToString(" ").trim(), motivo)
                if (estado == "DESCARTADO") userState.value = userState.value.copy(message = "Trabajo descartado")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                ErrorReporter.registrar("trabajo sugerido", e)
                userState.value = userState.value.copy(message = "No se pudo guardar. Revisa la conexión e intenta de nuevo.")
            }
        }
    }

    fun setEstadoFilter(estado: String?) {
        userState.value = userState.value.copy(estadoFiltro = estado)
    }

    fun setVehiculoFilter(vehiculoId: String?) {
        userState.value = userState.value.copy(vehiculoFiltro = vehiculoId)
    }

    fun clearMessage() {
        userState.value = userState.value.copy(message = null, ordenCreada = false)
    }

    /** Devuelve el vehiculoId canónico del camión cuya placa (en cualquier formato) calce. */
    private suspend fun resolverVehiculoId(placa: String): String {
        if (placa.isBlank()) return ""
        val objetivo = ProgramacionCuadrilla.normalizarPlaca(placa)
        if (objetivo.isBlank()) return placa
        val vehiculo = vehiculoDao.buscarPorVehiculoId(placa)
            ?: vehiculoDao.getAll().firstOrNull { v ->
                ProgramacionCuadrilla.normalizarPlaca(v.vehiculoId) == objetivo ||
                    ProgramacionCuadrilla.normalizarPlaca(v.placaRaw) == objetivo ||
                    ProgramacionCuadrilla.normalizarPlaca(v.placa.takeIf { it != 0L }?.toString()) == objetivo
            }
        return vehiculo?.vehiculoId ?: placa
    }

    // ─── Supervisor ──────────────────────────────────────────────────────────

    fun crearOrden(input: NuevaOrdenInput) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (state.uid.isBlank()) {
                userState.value = userState.value.copy(message = "Sesión no cargada todavía, intente de nuevo.")
                return@launch
            }
            if (!state.isSupervisor) {
                userState.value = userState.value.copy(message = "No autorizado: solo supervisores/administradores crean órdenes (rol actual: ${state.rol}).")
                return@launch
            }
            val user = usuarioDao.getByUid(state.uid)
            if (user == null) {
                userState.value = userState.value.copy(message = "Usuario no encontrado en la base local. Sincronice e intente de nuevo.")
                return@launch
            }
            userState.value = userState.value.copy(creando = true)
            val result = crearOrdenInterna(input, user)
            result.exceptionOrNull()?.let {
                android.util.Log.e("ProgramacionVM", "crearOrden falló", it)
            }
            userState.value = userState.value.copy(
                creando = false,
                ordenCreada = result.isSuccess,
                message = if (result.isSuccess) "Orden creada"
                else "No se pudo crear: ${result.exceptionOrNull()?.message ?: "error desconocido"}"
            )
        }
    }

    /**
     * Construye y guarda una orden. Compartido entre la creación individual y la
     * importación masiva. `cuadrillaAsignada` queda como la placa del camión: la
     * cuadrilla se deriva de los usuarios con esa `placaVehiculo` (ver
     * [ProgramacionCuadrilla]).
     */
    private suspend fun crearOrdenInterna(input: NuevaOrdenInput, user: UserEntity): Result<Unit> {
        val vehiculo = vehiculoDao.buscarPorVehiculoId(input.vehiculoId)
            ?: return Result.failure(IllegalArgumentException("Camión no encontrado: ${input.vehiculoId}"))
        val locResult = LocalizacionUtils.validarYNormalizar(input.localizacionRaw)
        if (locResult.isFailure) {
            return Result.failure(
                locResult.exceptionOrNull() ?: IllegalArgumentException("Localización inválida")
            )
        }
        if (input.detalleTrabajo.isBlank() && input.actividad.isBlank()) {
            return Result.failure(IllegalArgumentException("El detalle del trabajo es obligatorio."))
        }
        val locNormalizada = locResult.getOrThrow()
        val now = System.currentTimeMillis()
        val placa = vehiculo.placaRaw.ifBlank { vehiculo.placa.toString() }
        val entity = ProgramacionEntity(
            programacionId = UUID.randomUUID().toString(),
            vehiculoId = input.vehiculoId,
            placa = placa,
            localizacion = locNormalizada,
            localizacionOriginal = input.localizacionRaw,
            localizacionNormalizada = locNormalizada,
            circuito = "",
            cuenta = input.cuenta.trim(),
            actividad = input.actividad.trim().ifBlank { input.detalleTrabajo },
            descripcion = input.detalleTrabajo.ifBlank { input.actividad },
            lat = input.lat,
            lng = input.lng,
            estado = ProgramacionRepository.ESTADO_PENDIENTE,
            observaciones = null,
            fechaAsignacion = now,
            fechaEjecucion = null,
            supervisorId = user.uid,
            supervisorNombre = listOfNotNull(user.nombre, user.apellidos).joinToString(" ").ifBlank { null },
            tecnicoId = input.vehiculoId,
            subregion = user.subregion.orEmpty(),
            agenciaTag = user.agencia.orEmpty().ifBlank { user.subregion.orEmpty() },
            cuadrillaAsignada = placa,
            fotosSupervisorJson = if (input.fotos.isNotEmpty())
                org.json.JSONArray(input.fotos).toString() else null,
            updatedAt = now
        )
        return repository.crearOrden(entity, input.fotos)
    }

    // ─── Importación masiva (Excel/CSV) ──────────────────────────────────────

    /**
     * Crea N programaciones desde un archivo XLSX o CSV, reusando la misma ruta de
     * creación que la orden individual (mismo patrón que la carga masiva de
     * luminarias en LuminariasViewModel.leerXlsxLuminarias).
     */
    fun importarMasivo(uri: Uri, vehiculoPorDefectoId: String?) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (!state.isSupervisor) {
                userState.value = userState.value.copy(message = "No autorizado")
                return@launch
            }
            val user = usuarioDao.getByUid(state.uid)
            if (user == null) {
                userState.value = userState.value.copy(message = "Usuario no encontrado en la base local. Sincronice e intente de nuevo.")
                return@launch
            }

            val filas = runCatching { leerArchivoMasivo(uri) }.getOrElse { t ->
                userState.value = userState.value.copy(
                    message = "No se pudo leer el archivo: ${t.message ?: "formato inválido"}"
                )
                return@launch
            }
            if (filas.isEmpty()) {
                userState.value = userState.value.copy(
                    message = "El archivo no contiene filas válidas (se requiere la columna localizacion)."
                )
                return@launch
            }

            // Índice de camiones por placa normalizada para resolver la columna "camion"
            val vehiculos = vehiculoDao.getAll()
            val porPlaca = mutableMapOf<String, String>()
            vehiculos.forEach { v ->
                listOf(v.vehiculoId, v.placaRaw, v.placa.takeIf { it != 0L }?.toString())
                    .forEach { key ->
                        val norm = ProgramacionCuadrilla.normalizarPlaca(key)
                        if (norm.isNotBlank()) porPlaca.putIfAbsent(norm, v.vehiculoId)
                    }
            }

            var creadas = 0
            val errores = mutableListOf<String>()
            filas.forEachIndexed { idx, fila ->
                val vehiculoId = fila.placaCamion
                    ?.let { porPlaca[ProgramacionCuadrilla.normalizarPlaca(it)] }
                    ?: vehiculoPorDefectoId
                if (vehiculoId.isNullOrBlank()) {
                    errores += "Fila ${idx + 1}: sin camión"
                    return@forEachIndexed
                }
                val result = crearOrdenInterna(
                    NuevaOrdenInput(
                        vehiculoId = vehiculoId,
                        localizacionRaw = fila.localizacion,
                        detalleTrabajo = fila.detalle.ifBlank { fila.actividad },
                        lat = fila.lat,
                        lng = fila.lng,
                        fotos = emptyList(),
                        cuenta = fila.cuenta,
                        actividad = fila.actividad
                    ),
                    user
                )
                if (result.isSuccess) creadas++
                else errores += "Fila ${idx + 1}: ${result.exceptionOrNull()?.message ?: "error"}"
            }

            val resumen = buildString {
                append("Importación: $creadas orden(es) creada(s)")
                if (errores.isNotEmpty()) {
                    append(", ${errores.size} con error. ")
                    append(errores.take(2).joinToString("; "))
                }
            }
            userState.value = userState.value.copy(message = resumen)
        }
    }

    private suspend fun leerArchivoMasivo(uri: Uri): List<FilaProgramacionMasiva> =
        withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            // XLSX es un ZIP: detecta por firma "PK" en los primeros bytes
            val esXlsx = resolver.openInputStream(uri)?.use { stream ->
                val magic = ByteArray(2)
                stream.read(magic) == 2 && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()
            } ?: throw IllegalStateException("No se pudo abrir el archivo")
            if (esXlsx) leerXlsxMasivo(uri) else leerCsvMasivo(uri)
        }

    private fun leerXlsxMasivo(uri: Uri): List<FilaProgramacionMasiva> {
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: return emptyList()
        input.use { stream ->
            org.apache.poi.xssf.usermodel.XSSFWorkbook(stream).use { wb ->
                val formatter = org.apache.poi.ss.usermodel.DataFormatter()
                val filas = mutableListOf<FilaProgramacionMasiva>()
                for (i in 0 until wb.numberOfSheets) {
                    val sheet = wb.getSheetAt(i)
                    val lastRow = sheet.lastRowNum
                    if (lastRow < 0) continue
                    var headerRowIndex = 0
                    while (headerRowIndex <= lastRow) {
                        val row = sheet.getRow(headerRowIndex)
                        val values = row?.let { extraerCeldas(it, formatter) }.orEmpty()
                        if (values.any { it.isNotBlank() }) break
                        headerRowIndex++
                    }
                    if (headerRowIndex > lastRow) continue
                    val header = sheet.getRow(headerRowIndex)
                        ?.let { extraerCeldas(it, formatter) }.orEmpty()
                        .map { normalizarEncabezado(it) }
                    if (header.none { it.contains("localizacion") }) continue
                    for (rowIndex in (headerRowIndex + 1)..lastRow) {
                        val row = sheet.getRow(rowIndex) ?: continue
                        val columns = extraerCeldas(row, formatter)
                        if (columns.all { it.isBlank() }) continue
                        parsearFilaMasiva(header, columns)?.let { filas += it }
                    }
                }
                return filas
            }
        }
    }

    private fun leerCsvMasivo(uri: Uri): List<FilaProgramacionMasiva> {
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: return emptyList()
        val lineas = input.bufferedReader(Charsets.UTF_8).use { it.readLines() }
            .filter { it.isNotBlank() }
        if (lineas.isEmpty()) return emptyList()
        val delimitador = if (lineas.first().count { it == ';' } > lineas.first().count { it == ',' }) ';' else ','
        val header = lineas.first().split(delimitador).map { normalizarEncabezado(it) }
        if (header.none { it.contains("localizacion") }) return emptyList()
        return lineas.drop(1).mapNotNull { linea ->
            val columns = linea.split(delimitador).map { it.trim().trim('"') }
            if (columns.all { it.isBlank() }) null else parsearFilaMasiva(header, columns)
        }
    }

    private fun parsearFilaMasiva(header: List<String>, columns: List<String>): FilaProgramacionMasiva? {
        fun columna(vararg nombres: String): String? {
            val idx = header.indexOfFirst { h -> nombres.any { h.contains(it) } }
            return if (idx >= 0) columns.getOrNull(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
        }
        val localizacion = columna("localizacion") ?: return null
        return FilaProgramacionMasiva(
            localizacion = localizacion,
            cuenta = columna("cuenta").orEmpty(),
            actividad = columna("actividad", "labor").orEmpty(),
            detalle = columna("detalle", "descripcion", "trabajo").orEmpty(),
            lat = columna("latitud", "lat")?.replace(',', '.')?.toDoubleOrNull(),
            lng = columna("longitud", "lng", "lon")?.replace(',', '.')?.toDoubleOrNull(),
            placaCamion = columna("camion", "placa", "vehiculo")
        )
    }

    private fun extraerCeldas(
        row: org.apache.poi.ss.usermodel.Row,
        formatter: org.apache.poi.ss.usermodel.DataFormatter
    ): List<String> {
        val lastCell = row.lastCellNum.toInt().takeIf { it >= 0 } ?: return emptyList()
        return (0 until lastCell).map { index ->
            formatter.formatCellValue(row.getCell(index)).trim()
        }
    }

    private fun normalizarEncabezado(value: String): String {
        val normalized = java.text.Normalizer.normalize(value.trim(), java.text.Normalizer.Form.NFD)
        return normalized.replace("\\p{M}+".toRegex(), "").lowercase()
    }

    fun cancelarOrden(id: String, motivo: String?) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (!state.isSupervisor) return@launch
            repository.cancelarOrden(id, state.uid, motivo)
                .onSuccess { userState.value = userState.value.copy(message = "Orden cancelada") }
                .onFailure { userState.value = userState.value.copy(message = it.message) }
        }
    }

    fun eliminarOrden(id: String, motivo: String?) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (!state.isSupervisor) return@launch
            repository.eliminarOrden(id, state.uid, motivo)
                .onSuccess { userState.value = userState.value.copy(message = "Orden eliminada") }
                .onFailure { userState.value = userState.value.copy(message = it.message) }
        }
    }

    fun restaurarOrden(id: String) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (!state.isAdmin) return@launch
            repository.restaurarOrden(id)
                .onSuccess { userState.value = userState.value.copy(message = "Orden restaurada") }
                .onFailure { userState.value = userState.value.copy(message = it.message) }
        }
    }

    // ─── Técnico ──────────────────────────────────────────────────────────────

    fun iniciarAtencion(id: String) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (!state.isTecnico) return@launch
            val user = usuarioDao.getByUid(state.uid) ?: return@launch
            val nombre = listOfNotNull(user.nombre, user.apellidos).joinToString(" ").ifBlank { user.uid }
            repository.iniciarAtencion(id, state.uid, nombre)
                .onSuccess { userState.value = userState.value.copy(message = "Atención iniciada") }
                .onFailure { userState.value = userState.value.copy(message = it.message) }
        }
    }

    fun finalizarAtencion(
        id: String,
        descripcion: String,
        fotosAtencion: List<String>,
        tecnicosParticipantes: List<TecnicoParticipante>,
        gastoMateriales: Boolean,
        materiales: List<MaterialGastado>
    ) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            if (!state.isTecnico) return@launch
            repository.finalizarAtencion(
                id, state.uid, descripcion, fotosAtencion,
                tecnicosParticipantes, gastoMateriales, materiales
            )
                .onSuccess { userState.value = userState.value.copy(message = "Orden finalizada") }
                .onFailure { userState.value = userState.value.copy(message = it.message) }
        }
    }

    fun reabrirOrden(id: String, motivo: String?) {
        viewModelScope.launch(ErrorReporter.handler) {
            val state = userState.value
            repository.reabrirOrden(id, state.uid, motivo)
                .onSuccess { userState.value = userState.value.copy(message = "Orden reabierta") }
                .onFailure { userState.value = userState.value.copy(message = it.message) }
        }
    }

    // Compatibilidad con código viejo
    fun crearProgramacion(input: NuevaProgramacionInput) {
        crearOrden(
            NuevaOrdenInput(
                vehiculoId = input.vehiculoId,
                localizacionRaw = input.localizacion,
                detalleTrabajo = "${input.actividad} ${input.descripcion.orEmpty()}".trim(),
                lat = input.lat,
                lng = input.lng,
                fotos = input.fotosAsignacion,
                cuenta = input.cuenta,
                actividad = input.actividad
            )
        )
    }

    fun actualizarEstado(item: ProgramacionEntity, nuevoEstado: String, observaciones: String?, fotosCierre: List<String>) {
        viewModelScope.launch(ErrorReporter.handler) {
            val result = repository.actualizarEstado(
                programacionId = item.programacionId,
                subregion = item.subregion,
                vehiculoId = item.vehiculoId,
                nuevoEstado = nuevoEstado,
                observaciones = observaciones,
                fotosCierre = fotosCierre
            )
            val state = userState.value
            userState.value = state.copy(
                message = if (result.isSuccess) "Estado actualizado"
                else result.exceptionOrNull()?.message ?: "No se pudo actualizar"
            )
        }
    }
}

data class NuevaOrdenInput(
    val vehiculoId: String,
    val localizacionRaw: String,
    val detalleTrabajo: String,
    val lat: Double? = null,
    val lng: Double? = null,
    val fotos: List<String> = emptyList(),
    val cuenta: String = "",
    val actividad: String = ""
)

data class FilaProgramacionMasiva(
    val localizacion: String,
    val cuenta: String = "",
    val actividad: String = "",
    val detalle: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val placaCamion: String? = null
)

data class NuevaProgramacionInput(
    val vehiculoId: String,
    val tecnicoId: String,
    val localizacion: String,
    val circuito: String,
    val cuenta: String,
    val actividad: String,
    val descripcion: String?,
    val lat: Double?,
    val lng: Double?,
    val fotosAsignacion: List<String>
)
