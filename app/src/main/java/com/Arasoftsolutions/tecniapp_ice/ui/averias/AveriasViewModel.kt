package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.permisos
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.MaterialEntrega
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.Descargos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoRepository
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.channels.Channel
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.app.Application
import android.content.Context
import android.util.Log
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Senas
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AgenciaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioConVehiculo
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MaterialEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MedidorEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.RegionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.SubregionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.TecnicoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.Database.sync.FirebaseSyncManager
import com.Arasoftsolutions.tecniapp_ice.R
import com.google.firebase.auth.FirebaseAuth
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import java.text.Normalizer
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

enum class Estado {
    PENDIENTE, ASIGNADA, EN_ATENCION, RESUELTA, ANULADA;

    /** Icono del chip: el estado no depende solo del color. */
    @androidx.annotation.DrawableRes
    fun icono(): Int = when (this) {
        PENDIENTE -> R.drawable.ic_warning
        ASIGNADA -> R.drawable.ic_person
        EN_ATENCION -> R.drawable.ic_build
        RESUELTA -> R.drawable.ic_check
        ANULADA -> R.drawable.ic_close_sheet
    }

    @androidx.annotation.ColorRes
    fun fondo(): Int = when (this) {
        PENDIENTE -> R.color.state_danger
        ASIGNADA -> R.color.state_warning
        EN_ATENCION -> R.color.state_info
        RESUELTA -> R.color.state_success
        ANULADA -> R.color.state_neutral
    }

    @androidx.annotation.ColorRes
    fun sobreFondo(): Int = when (this) {
        PENDIENTE -> R.color.on_state_danger
        ASIGNADA -> R.color.on_state_warning
        EN_ATENCION -> R.color.on_state_info
        RESUELTA -> R.color.on_state_success
        ANULADA -> R.color.on_state_neutral
    }

    companion object {
        fun fromLabel(value: String): Estado {
            val normalized = value.lowercase(Locale.getDefault())
            return when {
                normalized.contains("anul") -> ANULADA
                normalized.contains("resuel") -> RESUELTA
                normalized.contains("en at") -> EN_ATENCION
                normalized.contains("asign") -> ASIGNADA
                else -> PENDIENTE
            }
        }
    }
}

data class RegionUI(val id: String?, val nombreVisible: String)
data class AgenciaUI(val id: String?, val nombreVisible: String)
data class AveriasUiState(val loading: Boolean = false, val items: List<AveriaUI> = emptyList())
data class VehiculoUI(val placa: String, val agencia: String)

sealed class MedidorLookupState {
    object Idle : MedidorLookupState()
    object Loading : MedidorLookupState()
    data class Success(val medidor: MedidorEntity) : MedidorLookupState()
    data class NotFound(val numero: String) : MedidorLookupState()
    data class Error(val message: String) : MedidorLookupState()
}

@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AveriasViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        private const val TAG = "AveriasVM"
        private const val PREFS_NAME = "app_preferences"
        private const val PREF_REGION_ID = "averias_pref_region_id"
        private const val PREF_REGION_NAME = "averias_pref_region_name"
    }

    private val db = AppDatabase.getInstance(app)
    private val repo = AveriasRepository(db)
    private val vehiculos = VehiculoRepository.getInstance(app)
    private val roomRepo = RoomRepository.getInstance(app)
    private val firebaseSync = FirebaseSyncManager(app)
    private val dataStore = DataStoreManager.getInstance(app)
    private val auth = FirebaseAuth.getInstance()
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val q = MutableStateFlow("")
    private val estado = MutableStateFlow<Estado?>(null)

    private val allRegionsLabel = app.getString(R.string.averias_filtro_region_todas)
    private val allAgenciesLabel = app.getString(R.string.averias_filtro_agencia_todas)

    private val _notificationsEnabled = MutableStateFlow(AveriaNotificationPreferences.areNotificationsEnabled(app))
    val notificationsEnabled: StateFlow<Boolean> = _notificationsEnabled.asStateFlow()
    /** Agencias de la subregión del usuario (catálogo completo) */
    private val _agenciasSubregion = MutableStateFlow<List<AgenciaUI>>(emptyList())
    val agenciasSubregion: StateFlow<List<AgenciaUI>> = _agenciasSubregion.asStateFlow()

    private val _regiones = MutableStateFlow(listOf(RegionUI(null, allRegionsLabel)))
    val regiones: StateFlow<List<RegionUI>> = _regiones.asStateFlow()
    private val _regionSeleccionada = MutableStateFlow(RegionUI(null, allRegionsLabel))
    val regionSeleccionada: StateFlow<RegionUI> = _regionSeleccionada.asStateFlow()
    private val _agencias = MutableStateFlow(listOf(AgenciaUI(null, allAgenciesLabel)))
    val agencias: StateFlow<List<AgenciaUI>> = _agencias.asStateFlow()
    private val _agenciaSeleccionada = MutableStateFlow(AgenciaUI(null, allAgenciesLabel))
    val agenciaSeleccionada: StateFlow<AgenciaUI> = _agenciaSeleccionada.asStateFlow()

    private val isLoading = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages = _messages.asSharedFlow()
    private val _shareRequests = MutableSharedFlow<AveriaUI>(extraBufferCapacity = 1)
    val shareRequests = _shareRequests.asSharedFlow()
    private val _usuario = MutableStateFlow<UserEntity?>(null)
    val usuarioActual: StateFlow<UserEntity?> = _usuario.asStateFlow()
    private val _vehiculos = MutableStateFlow<List<VehiculoUI>>(emptyList())
    val vehiculosDisponibles: StateFlow<List<VehiculoUI>> = _vehiculos.asStateFlow()
    private val _materiales = MutableStateFlow<List<MaterialEntity>>(emptyList())
    val materialesDisponibles: StateFlow<List<MaterialEntity>> = _materiales.asStateFlow()
    private val _tecnicos = MutableStateFlow<List<TecnicoEntity>>(emptyList())
    val tecnicosDisponibles: StateFlow<List<TecnicoEntity>> = _tecnicos.asStateFlow()
    private val _medidorEstado = MutableStateFlow<MedidorLookupState>(MedidorLookupState.Idle)
    val medidorEstado: StateFlow<MedidorLookupState> = _medidorEstado.asStateFlow()
    private val _addresses = MutableStateFlow<Map<String, String>>(emptyMap())
    private val pendingAddressLookups = mutableSetOf<String>()
    private val addressQueue = Channel<AveriaEntity>(Channel.UNLIMITED)
    private var cachedRegiones: List<RegionEntity> = emptyList()
    private var cachedSubregiones: List<SubregionesEntity> = emptyList()
    private var cachedAgencias: List<AgenciaEntity> = emptyList()
    private val regionKeywords = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private var pendingUser: UserEntity? = null
    private var usuarioObserverStarted = false
    private var pendingRegionId: String? = prefs.getString(PREF_REGION_ID, null)
    private var pendingRegionName: String? = prefs.getString(PREF_REGION_NAME, null)
    // Siempre abre en los pueblos de la agencia propia; otra se elige en Filtros.
    private var pendingAgencyId: String? = null
    private var pendingAgencyName: String? = null
    private var catalogosSyncAttempted = false
    private var tecnicosSyncAttempted = false
    private var filtersTouchedByUser = false
    private val drafts = mutableMapOf<String, AveriaDraft>()

    private val _filtros = MutableStateFlow(Filtros())
    val filtros: StateFlow<Filtros> = _filtros.asStateFlow()
    fun setFiltros(nuevos: Filtros) { _filtros.value = nuevos }
    fun setPueblo(codigo: String) = _filtros.update { it.copy(pueblo = codigo) }
    fun setTurno(turno: String) = _filtros.update { it.copy(turno = turno, pueblo = "") }
    /** Pueblo y turno son de la agencia elegida: al cambiarla ya no aplican. */
    private fun sinPueblo() = _filtros.update { it.copy(pueblo = "", turno = "") }

    /** Al cambiar las zonas, o cada cinco minutos por si cambió el turno, se vuelve a filtrar. */
    private val zonasAhora = combine(ZonasAtencion.zonas, cadaCincoMinutos()) { z, _ -> z }
    private val busqueda = q.debounce(250).map { it.trim() }.distinctUntilChanged()
    private val catalogoPueblos: Flow<Map<String, String>> = roomRepo.observarTodosLosPueblos().map { PueblosAverias.nombres(it) }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Buscar un texto recorre toda la región: lo que se busca puede ser de un pueblo de otro turno o de otra agencia. */
    private val filteredAverias: Flow<List<AveriaEntity>> =
        combine(combine(busqueda, estado, _filtros, ::Triple), combine(_regionSeleccionada, _agenciaSeleccionada, zonasAhora, ::Triple), catalogoPueblos, repo.observe(emptyList(), "", "", "")) { (texto, est, f), (region, agencia, zonas), pueblos, lista ->
            val yo = _usuario.value
            val zona = PueblosAverias.zonaDe(agencia.nombreVisible, zonas).takeIf { agencia.id != null }
            lista.filter { a ->
                matchesEstado(a, est) && matchesRegion(a, region) &&
                    (texto.isNotEmpty() || agencia.id == null || FiltrosAverias.delTurno(a.puebloEfectivo(), f.turno, zona) { matchesAgencia(a, agencia) }) &&
                    FiltrosAverias.pasa(a, f, yo?.uid.orEmpty(), yo?.placaVehiculo.orEmpty()) && FiltrosAverias.contiene(a, texto, pueblos)
            }.sortedWith(FiltrosAverias.orden(f.orden))
        }

    /** Averías abiertas en los pueblos de la agencia elegida, aunque alguno esté sin averías. */
    val pueblos: StateFlow<List<PuebloAverias>> =
        combine(repo.observeParaInicio(System.currentTimeMillis()), _agenciaSeleccionada, _filtros.map { it.turno }.distinctUntilChanged(), zonasAhora, catalogoPueblos) { lista, agencia, turno, zonas, nombres ->
            pueblosDe(lista, agencia, turno, zonas, nombres)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Si la agencia elegida atiende pueblos distintos de día y de noche. */
    val conTurnos: Flow<Boolean> = combine(_agenciaSeleccionada, ZonasAtencion.zonas) { a, z -> a.id != null && PueblosAverias.zonaDe(a.nombreVisible, z)?.pueblos.orEmpty().values.any { it != "A" } }

    private fun pueblosDe(lista: List<AveriaEntity>, agencia: AgenciaUI, turno: String, zonas: Map<String, Zona>, nombres: Map<String, String>): List<PuebloAverias> {
        val zona = PueblosAverias.zonaDe(agencia.nombreVisible, zonas).takeIf { agencia.id != null }
        val abiertas = lista.filter { matchesRegion(it, _regionSeleccionada.value) && (agencia.id == null || FiltrosAverias.delTurno(it.puebloEfectivo(), turno, zona) { matchesAgencia(it, agencia) }) }
        return PueblosAverias.porPueblo(abiertas.map { PueblosAverias.codigoDe(it) to it.estadoEnMapa() }, PueblosAverias.delTurno(zona, System.currentTimeMillis(), turno), nombres)
    }
    suspend fun pueblosDe(agencia: AgenciaUI, turno: String): List<PuebloAverias> = withContext(Dispatchers.Default) {
        pueblosDe(repo.observeParaInicio(System.currentTimeMillis()).first(), agencia, turno, ZonasAtencion.zonas.value, catalogoPueblos.first())
    }
    suspend fun circuitos(): List<String> = withContext(Dispatchers.Default) {
        repo.observe(emptyList(), "", "", "").first().filter { matchesRegion(it, _regionSeleccionada.value) }.map { it.deRed("c") }.filter { it.isNotEmpty() }.distinct().sorted()
    }

    val uiState: StateFlow<AveriasUiState> =
        combine(filteredAverias, _addresses, isLoading) { list, addresses, loading ->
            val items = list.map { entity ->
                queueAddressLookup(entity)
                entity.aUi(addresses[entity.caseId])
            }
            AveriasUiState(loading = loading, items = items)
        }
            // Filtrar y ordenar cientos de averías en el hilo principal congelaba la lista.
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AveriasUiState())

    init {
        AveriaNotifications.ensureChannel(app)
        observeCatalogos()
        observeUsuarioActual()
        viewModelScope.launch(Dispatchers.IO + ErrorReporter.handler) { procesarDirecciones() }
        viewModelScope.launch(ErrorReporter.handler) { loadUsuarioActual() }
        viewModelScope.launch(ErrorReporter.handler) { syncCatalogosGenerales() }
        viewModelScope.launch(ErrorReporter.handler) {
            dataStore.notificationsEnabled.collectLatest { enabled ->
                if (_notificationsEnabled.value != enabled) {
                    _notificationsEnabled.value = enabled
                }
                if (AveriaNotificationPreferences.areNotificationsEnabled(getApplication()) != enabled) {
                    AveriaNotificationPreferences.setNotificationsEnabled(getApplication(), enabled)
                }
            }
        }
        viewModelScope.launch(ErrorReporter.handler) {
            usuarioActual
                .filterNotNull()
                .flatMapLatest { user ->
                    val agencia = user.agencia?.takeIf { it.isNotBlank() }
                        ?: user.agenciaId?.takeIf { it.isNotBlank() }
                    if (agencia.isNullOrBlank()) flowOf(emptyList())
                    else roomRepo.observarVehiculos(agencia)
                }
                .collectLatest { vehiculos ->
                    val preferidoPlaca = _usuario.value?.placaVehiculo?.takeIf { !it.isNullOrBlank() }?.trim()
                    val preferidoAgencia = _usuario.value?.agencia?.trim().orEmpty()
                    val lista = buildList {
                        if (!preferidoPlaca.isNullOrBlank()) {
                            add(VehiculoUI(preferidoPlaca, preferidoAgencia))
                        }
                        vehiculos.forEach { entity ->
                            val placaTexto = entity.placa.toString()
                            add(VehiculoUI(placaTexto, entity.agencia))
                        }
                    }
                        .distinctBy { it.placa.uppercase(Locale.getDefault()) }
                    _vehiculos.value = lista
                }
        }
        viewModelScope.launch(ErrorReporter.handler) {
            roomRepo.observarMateriales().collectLatest { catalogo ->
                _materiales.value = catalogo
            }
        }
        viewModelScope.launch(ErrorReporter.handler) {
            roomRepo.observarTecnicos().collectLatest { lista ->
                if (lista.isEmpty()) {
                    if (!tecnicosSyncAttempted) {
                        tecnicosSyncAttempted = true
                        runCatching { roomRepo.syncTecnicos() }
                            .onFailure { Log.w(TAG, "No se pudieron sincronizar técnicos", it) }
                    }
                } else {
                    tecnicosSyncAttempted = false
                }
                _tecnicos.value = lista
            }
        }
    }

    private fun observeUsuarioActual() {
        if (usuarioObserverStarted) return
        val uid = auth.currentUser?.uid ?: return
        usuarioObserverStarted = true
        viewModelScope.launch(ErrorReporter.handler) {
            roomRepo.observarUsuario(uid).collectLatest { user ->
                _usuario.value = user
                if (user != null) {
                    pendingUser = user
                    refreshPendingSelection()
                    _agenciasSubregion.value = buildSubregionAgencias()
                    val regionItems = _regiones.value
                    if (regionItems.isNotEmpty()) {
                        applyPendingSelectionsIfPossible(regionItems)
                    }
                }
            }
        }
    }

    fun setQuery(value: String) = viewModelScope.launch(ErrorReporter.handler) { q.emit(value) }
    fun setEstado(value: Estado?) = viewModelScope.launch(ErrorReporter.handler) { estado.emit(value) }

    fun observarInventarioPorPlaca(placa: String?): Flow<List<InventarioConVehiculo>> {
        val texto = placa?.trim().orEmpty()
        if (texto.isBlank()) return flowOf(emptyList<InventarioConVehiculo>())
        val placaLong = VehiculoPlacaUtils.parsePlacaLong(texto)
            ?: VehiculoPlacaUtils.parsePlacaLong(texto.replace("ICE", "", ignoreCase = true))
            ?: return flowOf(emptyList<InventarioConVehiculo>())
        return roomRepo.observarVehiculoPorPlaca(placaLong)
            .flatMapLatest { vehiculo ->
                if (vehiculo == null) flowOf(emptyList<InventarioConVehiculo>())
                else roomRepo.observarInventarioPorVehiculo(vehiculo.id)
            }
    }

    fun observarUltimoKilometrajePorPlaca(placa: String?): Flow<Double?> {
        val texto = placa?.trim().orEmpty()
        if (texto.isBlank()) return flowOf<Double?>(null)
        val normalizado = if (VehiculoPlacaUtils.parsePlacaLong(texto) == null) {
            texto.replace("ICE", "", ignoreCase = true)
        } else {
            texto
        }
        return roomRepo.observarUltimoKilometraje(normalizado)
    }

    fun setRegionIndex(idx: Int) = viewModelScope.launch(ErrorReporter.handler) {
        filtersTouchedByUser = true
        val regiones = _regiones.value
        val selected = regiones.getOrNull(idx) ?: regiones.first()
        _regionSeleccionada.emit(selected)
        savePreferredRegion(selected)

        // Filtrar por subregión del usuario si no es admin
        val user = _usuario.value
        val isAdmin = user?.rol?.trim()?.lowercase(Locale.getDefault()) == "administrador"
        val subregionId = if (!isAdmin) user?.subregion?.takeIf { it.isNotBlank() } else null
        val nuevasAgencias = buildAgencias(selected.id, subregionId)
        _agencias.emit(nuevasAgencias)

        val agenciaActual = _agenciaSeleccionada.value
        val agenciaPorDefecto = nuevasAgencias.firstOrNull { opcion ->
            val actualId = agenciaActual.id?.takeIf { it.isNotBlank() }
            val actualNombre = agenciaActual.nombreVisible
            (actualId != null && opcion.id?.equals(actualId, ignoreCase = true) == true) ||
                    opcion.nombreVisible.equals(actualNombre, ignoreCase = true)
        } ?: selectPendingAgency(nuevasAgencias)
        _agenciaSeleccionada.emit(agenciaPorDefecto)
        sinPueblo()
        clearPendingAgencySelection()
    }

    fun setAgenciaIndex(idx: Int) = viewModelScope.launch(ErrorReporter.handler) {
        filtersTouchedByUser = true
        val agencias = _agencias.value
        val selected = agencias.getOrNull(idx) ?: agencias.first()
        _agenciaSeleccionada.emit(selected)
        sinPueblo()
        clearPendingAgencySelection()
    }

    /** La agencia del perfil dentro de las que se pueden elegir. */
    fun suAgencia(): AgenciaUI {
        val suya = normalizeAveriaText(agenciaPropia)
        return _agencias.value.let { todas -> todas.firstOrNull { suya.isNotEmpty() && normalizeAveriaText(it.nombreVisible) == suya } ?: todas.first() }
    }

    fun resetMedidorEstado() {
        _medidorEstado.value = MedidorLookupState.Idle
    }

    fun buscarMedidor(numero: String) {
        val trimmed = numero.trim()
        if (trimmed.isEmpty()) {
            _medidorEstado.value = MedidorLookupState.Idle
            return
        }
        viewModelScope.launch(ErrorReporter.handler) {
            _medidorEstado.value = MedidorLookupState.Loading
            try {
                val user = requireUsuario() ?: run {
                    _medidorEstado.value = MedidorLookupState.Error(
                        getApplication<Application>().getString(R.string.averia_error_usuario_no_autenticado)
                    )
                    return@launch
                }
                val subregionId = user.subregion?.takeIf { it.isNotBlank() }
                val subregionNombre = user.subregionNombre?.takeIf { it.isNotBlank() }
                val storageKey = subregionId ?: subregionNombre
                if (storageKey.isNullOrBlank()) {
                    _medidorEstado.value = MedidorLookupState.Error(
                        getApplication<Application>().getString(R.string.medidor_estado_sin_subregion)
                    )
                    return@launch
                }
                val medidor = withContext(Dispatchers.IO) {
                    roomRepo.buscarMedidorPorNumero(trimmed)
                        ?: firebaseSync.buscarMedidorEnFirebaseLigero(storageKey, subregionNombre, trimmed)?.also {
                            roomRepo.insertarMedidor(it)
                        }
                        // El catálogo es de una subregión; la red del ICE, de todas.
                        ?: ServicioRemoto.buscar(medidor = trimmed)?.comoMedidor(trimmed, storageKey)
                }
                if (medidor != null) {
                    _medidorEstado.value = MedidorLookupState.Success(medidor)
                } else {
                    _medidorEstado.value = MedidorLookupState.NotFound(trimmed)
                }
            } catch (t: Throwable) {
                _medidorEstado.value = MedidorLookupState.Error(
                    t.localizedMessage
                        ?: getApplication<Application>().getString(R.string.medidor_estado_error_generico)
                )
            }
        }
    }

    /** El servicio de un medidor y el nombre de su cliente, si el catálogo del teléfono lo tiene. */
    suspend fun servicioDeMedidor(numero: String): Pair<Red?, String> {
        val local = withContext(Dispatchers.IO) { roomRepo.buscarMedidorPorNumero(numero) }
        val red = try {
            ServicioRemoto.buscar(medidor = numero)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return (red ?: local?.localizacion?.let { Red(l = it.toString(), m = numero) }) to local?.cliente?.trim().orEmpty()
    }

    fun nombreTecnicoActual(): String? = _usuario.value?.let { nombreCompleto(it) }
    fun vehiculoPreferido(): String? = _usuario.value?.placaVehiculo

    suspend fun medidorExisteEnRoom(numero: String): Boolean =
        withContext(Dispatchers.IO) { repo.medidorExisteEnRoom(numero) }

    private fun matchesEstado(entity: AveriaEntity, estadoSeleccionado: Estado?): Boolean {
        if (estadoSeleccionado == null) return true
        val estadoEntity = if (entity.estadoClor.equals("RESUELTA", ignoreCase = true)) {
            Estado.RESUELTA
        } else {
            Estado.fromLabel(entity.estado)
        }
        return estadoEntity == estadoSeleccionado
    }

    private fun matchesRegion(entity: AveriaEntity, region: RegionUI): Boolean {
        val regionId = region.id ?: return true
        val haystack = listOfNotNull(entity.region, entity.nombreAgencia, entity.agencia)
            .joinToString(" ")
            .normalize()
        if (haystack.isBlank()) return false
        val keywords = regionKeywords.value[regionId].orEmpty()
        if (keywords.isEmpty()) return false
        return keywords.any { haystack.contains(it) }
    }

    private fun cadaCincoMinutos() = flow { while (true) { emit(Unit); delay(300_000L) } }

    private fun matchesAgencia(entity: AveriaEntity, agencia: AgenciaUI): Boolean {
        if (agencia.id == null) return true
        return shouldNotifyForAgency(entity, setOf(normalizeAveriaText(agencia.nombreVisible), normalizeAveriaText(agencia.id)).filter { it.isNotEmpty() }.toSet())
    }

    private suspend fun loadUsuarioActual() {
        val uid = auth.currentUser?.uid ?: return
        val local = roomRepo.obtenerUsuario(uid)
        val user = local ?: runCatching { roomRepo.upsertUserFromFirebase(uid) }.getOrNull()
        _usuario.emit(user)
        if (user != null) {
            pendingUser = user
            refreshPendingSelection()
            val regionItems = _regiones.value
            if (regionItems.isNotEmpty()) {
                applyPendingSelectionsIfPossible(regionItems)
            }
        }
    }

    private suspend fun requireUsuario(): UserEntity? {
        val current = _usuario.value
        if (current != null) return current
        loadUsuarioActual()
        val refreshed = _usuario.value
        if (refreshed == null) {
            _messages.emit(getApplication<Application>().getString(R.string.averia_error_usuario_no_autenticado))
        }
        return refreshed
    }

    fun getDraft(caseId: String): AveriaDraft? = drafts[caseId]

    fun saveDraft(caseId: String, draft: AveriaDraft) {
        if (draft.isEmpty()) {
            drafts.remove(caseId)
        } else {
            drafts[caseId] = draft
        }
    }

    fun clearDraft(caseId: String) {
        drafts.remove(caseId)
    }

    private fun nombreCompleto(user: UserEntity): String {
        val nombre = listOfNotNull(user.nombre, user.apellidosCompletos)
            .joinToString(" ")
            .trim()
        return nombre.ifBlank { user.email ?: user.uid }
    }

    /**
     * El formulario se abre con los datos del caso, así que lo que falta en él es porque la persona lo
     * quitó. Rellenarlo con lo anterior devolvía los materiales, las fotos y el medidor eliminados.
     */
    private fun resolveData(ui: AveriaUI, data: AveriaActionData, user: UserEntity?): AveriaActionData {
        val nombre = data.atendidoPorNombre?.takeIf { it.isNotBlank() }
            ?: user?.let { nombreCompleto(it) }
        val uid = data.atendidoPorUid ?: user?.uid
        val vehiculo = data.vehiculo?.takeIf { it.isNotBlank() }
            ?: user?.placaVehiculo?.takeIf { !it.isNullOrBlank() }
            ?: ui.vehiculo
        val observaciones = data.observaciones?.takeIf { it.isNotBlank() }
        val tecnicos = data.tecnicos.ifEmpty { ui.tecnicosAtendieron.filter { it.clave !in data.tecnicosQuitados } }
        val cliente = data.cliente ?: ui.cliente
        val tipo = data.tipoAfectacion
        // La ubicación del medidor no se escribe: si sigue siendo el mismo, se conserva la que tenía.
        val mismo = ui.takeIf { !data.numeroMedidor.isNullOrBlank() && data.numeroMedidor.equals(ui.numeroMedidor, ignoreCase = true) }
        val medidorCalle = data.medidorCalle?.takeIf { it.isNotBlank() } ?: mismo?.medidorCalle
        val medidorPueblo = data.medidorPueblo?.takeIf { it.isNotBlank() } ?: mismo?.medidorPueblo
        val medidorMetros = data.medidorMetros?.takeIf { it.isNotBlank() } ?: mismo?.medidorMetros
        val medidorPoste = data.medidorPoste?.takeIf { it.isNotBlank() } ?: mismo?.medidorPoste
        val horaInicio = data.horaInicioMillis
            ?: ui.horaAtencionInicio
            ?: ui.horaInicio
        val horaFinal = data.horaFinalMillis ?: ui.horaAtencionFinal ?: ui.horaFinal
        val horaLlegada = data.horaLlegadaMillis ?: ui.horaLlegada
        val kmInicio = data.kilometrajeInicio ?: ui.kilometrajeInicio
        val kmLlegada = data.kilometrajeLlegada ?: ui.kilometrajeLlegada
        val kmFinal = data.kilometrajeFinal ?: ui.kilometrajeFinal
        return data.copy(
            atendidoPorNombre = nombre,
            atendidoPorUid = uid,
            vehiculo = vehiculo,
            observaciones = observaciones,
            tecnicos = tecnicos,
            cliente = cliente,
            horaInicioMillis = horaInicio,
            horaFinalMillis = horaFinal,
            horaLlegadaMillis = horaLlegada,
            kilometrajeInicio = kmInicio,
            kilometrajeLlegada = kmLlegada,
            kilometrajeFinal = kmFinal,
            tipoAfectacion = tipo,
            medidorCalle = medidorCalle,
            medidorPueblo = medidorPueblo,
            medidorMetros = medidorMetros,
            medidorPoste = medidorPoste
        )
    }

    /** Registra la avería y devuelve su número. Queda en el teléfono aunque no haya señal y se envía después. */
    suspend fun registrar(d: DatosNuevaAveria, atender: Boolean): String {
        val user = checkNotNull(requireUsuario()) { getApplication<Application>().getString(R.string.averia_error_usuario_no_autenticado) }
        val region = resolveUserRegionLabel(user)?.takeIf { it.isNotBlank() } ?: error("Tu perfil no tiene región. Pide a tu jefatura que la complete.")
        val nueva = NuevaAveria.crear(d, user.uid, nombreCompleto(user), user.placaVehiculo, region, atender, System.currentTimeMillis())
        repo.registrar(nueva)
        enviar(nueva.caseId)
        return nueva.caseId
    }

    suspend fun existeNumero(numero: String): Boolean = repo.existeNumero(numero)

    suspend fun cambiarNumeroIce(caseId: String, numero: String) {
        repo.cambiarNumeroIce(caseId, numero)
        enviar(caseId)
    }

    private fun enviar(caseId: String) {
        viewModelScope.launch(ErrorReporter.handler) {
            repo.subir(caseId)
            AveriasSyncWorker.triggerNow(getApplication(), showSyncNotification = false)
        }
    }

    /** Vehículos con que se puede asignar en la subregión de quien asigna. */
    suspend fun vehiculosDeSubregion(): List<VehiculoUI> = withContext(Dispatchers.IO) {
        val sub = _usuario.value?.let { it.subregion?.trim()?.ifEmpty { null } ?: it.subregionNombre?.trim() }.orEmpty()
        val todos = db.vehiculoDao().getAll().filter { it.placaRaw.isNotBlank() || it.placa > 0 }
        todos.filter { sub.isEmpty() || it.subregion.isNullOrBlank() || normalizeAveriaText(it.subregion) == normalizeAveriaText(sub) }.ifEmpty { todos }
            .map { VehiculoUI(it.placaRaw.ifBlank { it.placa.toString() }, it.agencia) }.distinctBy { it.placa }
    }

    /** Con [integrantes] nulo solo usa lo que está en el teléfono. */
    suspend fun cuadrillas(vehiculos: List<VehiculoUI>, integrantes: List<Integrante>?): List<CuadrillaAverias> = withContext(Dispatchers.IO) {
        val casos = repo.observeParaInicio(System.currentTimeMillis()).first().map { it.vehiculoAsignado to it.estadoEnMapa() }
        val guardia = if (integrantes == null) emptySet() else JornadaRepository.getInstance(getApplication()).deGuardia(vehiculos.map { it.placa })
        CuadrillasAverias.armar(vehiculos, integrantes.orEmpty(), casos, guardia)
    }

    /** Código del pueblo → nombre. */
    val nombresPueblo: StateFlow<Map<String, String>> = catalogoPueblos.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun observarFalla(a: AveriaUI): Flow<List<AveriaEntity>> = repo.observarFalla(a)
    fun unir(cambios: Map<String, String?>, motivo: String, listo: String) {
        val u = _usuario.value ?: return
        val union = Union(listOfNotNull(u.nombre, u.apellidosCompletos).joinToString(" ").trim(), u.uid, System.currentTimeMillis(), motivo)
        viewModelScope.launch(ErrorReporter.handler) { repo.unir(cambios, union.json()); _messages.tryEmit(listo) }
    }

    fun atiende(): Boolean = Rol.atiende(_usuario.value?.rol)
    /** Su jefatura le dio solo consulta, o todavía no aprueba su cuenta. */
    fun soloVe(): Boolean = _usuario.value.let { it.esperaAprobacion || !it.permisos().atiende }
    fun fueraDeZona(a: AveriaUI): Boolean = _usuario.value.let { it != null && !ReglasDeCaso.esDeSuZona(a, agenciaPropia, isSupervisorRole(it)) }
    fun permisoPara(a: AveriaUI): String = ReglasZona.motivoDeEmergencia(agenciaPropia, a.agencia, a.pueblo, ZonasAtencion.zonas.value, System.currentTimeMillis())

    val placaPropia: String get() = _usuario.value?.placaVehiculo?.trim().orEmpty()
    val agenciaPropia: String get() = _usuario.value?.agencia?.trim().orEmpty()

    /** Un caso guardado en el teléfono, sin importar los filtros. */
    suspend fun buscarCaso(caseId: String): AveriaUI? = withContext(Dispatchers.IO) {
        AppDatabase.getInstance(getApplication<Application>()).averiaDao().getByCaseId(caseId)?.aUi() ?: runCatching { repo.traerCaso(caseId)?.aUi() }.getOrNull()
    }

    /** Una vez por sesión y por localización: si el técnico la corrige, cambian las señas. */
    private fun queueAddressLookup(entity: AveriaEntity) {
        if (!entity.registradaPorUid.isNullOrBlank() || entity.deRed("d").isNotEmpty()) return
        val nueva = synchronized(pendingAddressLookups) { pendingAddressLookups.add("${entity.caseId}|${entity.localizacionEfectiva()}") }
        if (nueva) addressQueue.trySend(entity)
    }

    /** De una en una y publicadas por bloques: así la lista no se reconstruye con cada resultado. */
    private suspend fun procesarDirecciones() {
        while (true) {
            val lote = mutableMapOf<String, String>()
            var siguiente: AveriaEntity? = addressQueue.receive()
            while (siguiente != null) {
                val a = siguiente
                Senas.de(getApplication(), a).ifEmpty { null }?.let { lote[a.caseId] = it }
                siguiente = if (lote.size < 25) addressQueue.tryReceive().getOrNull() else null
            }
            if (lote.isNotEmpty()) {
                _addresses.update { it + lote }
                runCatching { repo.persistDirecciones(lote) }
            }
        }
    }

    private suspend fun ensurePropietario(ui: AveriaUI): UserEntity? {
        val user = requireUsuario() ?: return null
        val placaUsuario = user.placaVehiculo?.trim()
        val placaAveria = ui.vehiculo?.trim()
        val pertenecePorVehiculo = VehiculoPlacaUtils.mismaPlaca(placaUsuario, placaAveria)
        val estado = Estado.fromLabel(ui.estado)
        val asignadoA = ui.ownerUidFor(estado)
        if (!asignadoA.isNullOrBlank() && asignadoA != user.uid && !pertenecePorVehiculo) {
            _messages.emit(getApplication<Application>().getString(R.string.averia_error_no_autorizado))
            return null
        }
        if (asignadoA.isNullOrBlank() && !placaAveria.isNullOrBlank() && !pertenecePorVehiculo) {
            _messages.emit(getApplication<Application>().getString(R.string.averia_error_no_autorizado))
            return null
        }
        return user
    }

    fun resolveUserRegionLabel(user: UserEntity?): String? {
        if (user == null) return null
        val regionNombre = user.regionNombre?.trim().takeIf { !it.isNullOrBlank() }
        val regionId = user.region?.trim().takeIf { !it.isNullOrBlank() }
        val subregionId = user.subregion?.trim().takeIf { !it.isNullOrBlank() }
        val regionFromId = regionId?.let { id ->
            cachedRegiones.firstOrNull { it.id.equals(id, ignoreCase = true) }?.nombre
        }
        val regionFromSubregion = subregionId
            ?.let { subId ->
                cachedSubregiones.firstOrNull { it.id.equals(subId, ignoreCase = true) }?.regionId
            }
            ?.let { regionFromSubId ->
                cachedRegiones.firstOrNull { it.id.equals(regionFromSubId, ignoreCase = true) }?.nombre
            }
        return regionNombre ?: regionFromId ?: regionFromSubregion ?: regionId
    }

    private fun normalizeRegionKey(value: String?): String? {
        val normalized = normalizeAveriaText(value)
        val compact = normalized.replace("[^a-z0-9]".toRegex(), "")
        return compact.takeIf { it.isNotBlank() }
    }

    private fun isSubregionMismatch(ui: AveriaUI): Boolean {
        val user = _usuario.value ?: return false
        val userRegionKeys = listOfNotNull(
            normalizeRegionKey(user.regionNombre),
            normalizeRegionKey(user.region),
            user.subregion
                ?.let { subId -> cachedSubregiones.firstOrNull { it.id.equals(subId, ignoreCase = true) }?.regionId }
                ?.let { regionId -> cachedRegiones.firstOrNull { it.id.equals(regionId, ignoreCase = true) }?.nombre }
                ?.let { normalizeRegionKey(it) }
        ).distinct()
        val averiaRegionKeys = listOfNotNull(
            normalizeRegionKey(ui.region),
            ui.zonaTag
                ?.let { zona ->
                    cachedSubregiones.firstOrNull {
                        it.id.equals(zona, ignoreCase = true) || it.nombre.equals(zona, ignoreCase = true)
                    }?.regionId
                }
                ?.let { regionId -> cachedRegiones.firstOrNull { it.id.equals(regionId, ignoreCase = true) }?.nombre }
                ?.let { normalizeRegionKey(it) }
        ).distinct()
        if (userRegionKeys.isNotEmpty() && averiaRegionKeys.isNotEmpty()) {
            val sameRegion = userRegionKeys.any { userKey ->
                averiaRegionKeys.any { averiaKey ->
                    averiaKey.contains(userKey) || userKey.contains(averiaKey)
                }
            }
            if (!sameRegion) return true
        }

        return false
    }

    fun isSubregionAllowed(ui: AveriaUI): Boolean = !isSubregionMismatch(ui)

    private suspend fun ensureSubregionAllowed(ui: AveriaUI): Boolean {
        if (isSubregionMismatch(ui)) {
            _messages.emit(getApplication<Application>().getString(R.string.averia_error_region_diferente))
            return false
        }
        return true
    }

    private fun isSupervisorRole(user: UserEntity): Boolean = Rol.esJefatura(user.rol)

    fun canAssignToCrew(): Boolean = _usuario.value?.let(::isSupervisorRole) == true

    fun assignToSelf(ui: AveriaUI) {
        onToggleAsignacion(ui)
    }

    fun assignToVehiculo(ui: AveriaUI, vehiculo: String) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            if (Estado.fromLabel(ui.estado) != Estado.PENDIENTE) return@launch
            val user = requireUsuario() ?: return@launch
            if (!isSupervisorRole(user)) {
                _messages.tryEmit(getApplication<Application>().getString(R.string.averia_error_no_autorizado))
                return@launch
            }
            val vehiculoLimpio = vehiculo.trim()
            val nombreCuadrilla = "Cuadrilla $vehiculoLimpio"
            repo.asignar(ui.id, "", nombreCuadrilla, vehiculoLimpio)
            _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_asignada_cuadrilla, vehiculo.trim()))
            AveriasSyncWorker.triggerNow(getApplication(), showSyncNotification = false)
        }
    }

    private val _datosIce = MutableStateFlow<String?>(null)
    /** De qué hora es lo que se consultó directamente al ICE. */
    val datosIce: StateFlow<String?> = _datosIce

    /** Sin conexión con el ICE la lista sigue igual: el servidor también la mantiene al día. */
    fun traerDelIce() {
        viewModelScope.launch(ErrorReporter.handler) {
            try {
                repo.traerDelIce()?.let { _datosIce.value = FuenteIce.texto(System.currentTimeMillis(), it.takeIf { ms -> ms > 0 }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "El ICE no respondió", e)
                _datosIce.value = "El servicio del ICE no responde. Se muestra lo último que recibió TecniApp."
            }
        }
    }

    fun syncNow() {
        traerDelIce()
        viewModelScope.launch(ErrorReporter.handler) {
            isLoading.emit(true)
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    repo.syncPendientesConFirebase()
                    runCatching { ZonasAtencion.actualizar() }
                    repo.pullFromFirebaseOnce().error?.let { throw it }
                }
                roomRepo.refreshUsuarioActual()
            }
            isLoading.emit(false)
            result.onFailure { error ->
                Log.e(TAG, "Error al refrescar averías manualmente", error)
                _messages.tryEmit(
                    error.localizedMessage
                        ?: getApplication<Application>().getString(R.string.averia_error_sync)
                )
            }
        }
    }

    fun onToggleAsignacion(ui: AveriaUI) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            when (Estado.fromLabel(ui.estado)) {
                Estado.PENDIENTE -> {
                    val user = requireUsuario() ?: return@launch
                    val nombreTecnico = nombreCompleto(user)
                    val vehiculo = user.placaVehiculo?.takeIf { !it.isNullOrBlank() }
                    repo.asignar(ui.id, user.uid, nombreTecnico, vehiculo)
                    _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_asignada))
                }
                Estado.ASIGNADA -> {
                    ensurePropietario(ui) ?: return@launch
                    repo.revertirAPendiente(ui.id)
                    _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_desasignada))
                }
                else -> return@launch
            }
        }
    }

    fun onAtender(ui: AveriaUI, data: AveriaActionData) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            val estado = Estado.fromLabel(ui.estado)
            if (estado != Estado.ASIGNADA && estado != Estado.PENDIENTE) return@launch
            val user = when (estado) {
                Estado.ASIGNADA -> ensurePropietario(ui)
                Estado.PENDIENTE -> requireUsuario()
                else -> null
            } ?: return@launch
            if (estado == Estado.PENDIENTE && ui.tecnicoUid.isNullOrBlank()) {
                val nombreTecnico = nombreCompleto(user)
                val vehiculo = user.placaVehiculo?.takeIf { !it.isNullOrBlank() }
                repo.asignar(ui.id, user.uid, nombreTecnico, vehiculo)
            }
            val resolved = resolveData(ui, data, user)
            repo.enAtencion(ui.id, resolved)
            vehiculos.lecturaDeCaso(resolved.vehiculo, resolved.kilometrajeFinal)
            _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_en_atencion))
            clearDraft(ui.id)
            AveriasSyncWorker.triggerNow(getApplication(), showSyncNotification = false)
        }
    }

    fun onCancelarAtencion(ui: AveriaUI) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            if (Estado.fromLabel(ui.estado) != Estado.EN_ATENCION) return@launch
            ensurePropietario(ui) ?: return@launch
            repo.revertirAPendiente(ui.id)
            clearDraft(ui.id)
            _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_cancelada))
        }
    }

    fun onRevertirAnulada(ui: AveriaUI) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            if (Estado.fromLabel(ui.estado) != Estado.ANULADA) return@launch
            val ownerUid = ui.ownerUidFor(Estado.ANULADA)
            if (!ownerUid.isNullOrBlank()) {
                ensurePropietario(ui) ?: return@launch
            }
            repo.revertirAPendiente(ui.id)
            _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_revertida))
        }
    }

    fun onRevertirResuelta(ui: AveriaUI) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            if (Estado.fromLabel(ui.estado) != Estado.RESUELTA) return@launch
            val user = requireUsuario() ?: return@launch
            if (!isSupervisorRole(user)) {
                _messages.tryEmit(getApplication<Application>().getString(R.string.averia_error_revertir_no_autorizado))
                return@launch
            }
            repo.revertirAPendiente(ui.id)
            clearDraft(ui.id)
            _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_revertida_resuelta))
            AveriasSyncWorker.triggerNow(getApplication(), showSyncNotification = false)
        }
    }

    fun onResolver(ui: AveriaUI, data: AveriaActionData, esActualizacion: Boolean = false, unidas: List<String> = emptyList()) {
        if (data.causa.isBlank()) {
            _messages.tryEmit(getApplication<Application>().getString(R.string.averia_error_causa_requerida))
            return
        }
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            val estadoActual = Estado.fromLabel(ui.estado)
            if (estadoActual != Estado.EN_ATENCION && estadoActual != Estado.RESUELTA) return@launch
            val user = ensurePropietario(ui) ?: return@launch
            val resolved = resolveData(ui, data, user)
            repo.cerrar(ui.id, resolved)
            JornadaRepository.getInstance(getApplication()).trabajador()?.let { yo ->
                Descargos.avisarGasto(getApplication(), yo, JornadaRepository.idTramo("AV", ui.id), ui.numero, ui.vehiculo to ui.materialesDetalle.map(::gastado), resolved.vehiculo to resolved.materiales.map(::gastado))
            }
            if (unidas.isNotEmpty()) repo.cerrarUnidas(unidas, ui.id)
            vehiculos.lecturaDeCaso(resolved.vehiculo, resolved.kilometrajeFinal)
            val address = _addresses.value[ui.id] ?: ui.direccion
            // Se lee como quedó guardada: así el documento lleva también el cambio de medidor recién hecho.
            buscarCaso(ui.id)?.let { _shareRequests.tryEmit(if (address.isNullOrBlank()) it else it.copy(direccion = address)) }
            val mensaje = if (esActualizacion) {
                getApplication<Application>().getString(R.string.averia_exito_cambios_actualizados)
            } else {
                getApplication<Application>().getString(R.string.averia_exito_resuelta)
            }
            _messages.tryEmit(mensaje)
            clearDraft(ui.id)
            AveriasSyncWorker.triggerNow(getApplication(), showSyncNotification = false)
        }
    }

    private fun gastado(m: MaterialUso) = MaterialEntrega(m.codigo, m.descripcion, m.cantidad.toDouble())

    fun onAnularPendiente(ui: AveriaUI) {
        viewModelScope.launch(ErrorReporter.handler) {
            if (!ensureSubregionAllowed(ui)) return@launch
            if (Estado.fromLabel(ui.estado) != Estado.PENDIENTE) return@launch
            ensurePropietario(ui) ?: return@launch
            runCatching { repo.anular(ui.id) }
                .onSuccess {
                    _messages.tryEmit(getApplication<Application>().getString(R.string.averia_exito_anulada))
                    AveriasSyncWorker.triggerNow(getApplication(), showSyncNotification = false)
                }
                .onFailure {
                    Log.e(TAG, "No se pudo anular la avería ${ui.id}", it)
                    _messages.tryEmit(getApplication<Application>().getString(R.string.averia_error_eliminar))
                }
        }
    }

    private fun buildAgencias(regionId: String?, subregionId: String? = null): List<AgenciaUI> {
        val filtered = cachedAgencias
            .filter { agency ->
                val matchesRegion = if (regionId.isNullOrBlank()) true else {
                    val agencyRegion = agency.regionId
                        ?: cachedSubregiones.firstOrNull { sub ->
                            sub.id.equals(agency.subregion, ignoreCase = true)
                        }?.regionId
                    agencyRegion.equals(regionId, ignoreCase = true)
                }
                val matchesSubregion = if (subregionId.isNullOrBlank()) true else
                    agency.subregion.equals(subregionId, ignoreCase = true)
                matchesRegion && matchesSubregion
            }
            .sortedBy { it.nombre }
            .distinctBy { agency ->
                agency.id.takeIf { !it.isNullOrBlank() }?.lowercase(Locale.getDefault())
                    ?: agency.nombre.lowercase(Locale.getDefault())
            }
            .map { agency ->
                val id = agency.id.takeIf { !it.isNullOrBlank() } ?: agency.nombre
                AgenciaUI(id, agency.nombre)
            }

        return listOf(AgenciaUI(null, allAgenciesLabel)) + filtered
    }

    /** Construye la lista de agencias de la subregión del usuario. Si no hay coincidencia
     *  exacta por subregión, hace fallback a filtro solo por región (datos sin campo subregion). */
    private fun buildSubregionAgencias(): List<AgenciaUI> {
        val user = _usuario.value ?: return emptyList()
        val subregionId = user.subregion?.takeIf { it.isNotBlank() }
        val regionId = user.region?.takeIf { it.isNotBlank() }
            ?: subregionId?.let { subId ->
                cachedSubregiones.firstOrNull { it.id.equals(subId, ignoreCase = true) }?.regionId
            }
        // Intento 1: filtro por región + subregión
        val withSub = buildAgencias(regionId, subregionId).drop(1)
        if (withSub.isNotEmpty()) return withSub
        // Intento 2: fallback solo por región (agencias sin campo subregion en RTDB)
        if (!regionId.isNullOrBlank()) return buildAgencias(regionId, null).drop(1)
        return emptyList()
    }

    private fun observeCatalogos() {
        viewModelScope.launch(ErrorReporter.handler) {
            roomRepo.observarCatalogosGenerales().collectLatest { (regiones, subregiones, agencias) ->
                cachedRegiones = regiones
                cachedSubregiones = subregiones
                cachedAgencias = agencias
                refreshPendingSelection()

                if (regiones.isEmpty() && subregiones.isEmpty() && agencias.isEmpty()) {
                    if (!catalogosSyncAttempted) {
                        catalogosSyncAttempted = true
                        syncCatalogosGenerales()
                    }
                    _regiones.emit(listOf(RegionUI(null, allRegionsLabel)))
                    _agencias.emit(listOf(AgenciaUI(null, allAgenciesLabel)))
                    return@collectLatest
                } else {
                    catalogosSyncAttempted = false
                }

                val regionItems = listOf(RegionUI(null, allRegionsLabel)) +
                    regiones.sortedBy { it.nombre }
                        .distinctBy { it.id }
                        .map { RegionUI(it.id, it.nombre) }
                _regiones.emit(regionItems)

                _agenciasSubregion.value = buildSubregionAgencias()

                val applied = applyPendingSelectionsIfPossible(regionItems)
                if (!applied) {
                    val selectedRegion = regionItems.firstOrNull { it.id == _regionSeleccionada.value.id }
                        ?: regionItems.first()
                    _regionSeleccionada.emit(selectedRegion)

                    // Si hay usuario, mostrar solo agencias de su subregión por defecto
                    val user = _usuario.value
                    val userSubregionId = user?.subregion?.takeIf { it.isNotBlank() }
                    val agenciasItems = buildAgencias(selectedRegion.id, userSubregionId)
                    _agencias.emit(agenciasItems)

                    val selectedAgency = agenciasItems.firstOrNull { it.id == _agenciaSeleccionada.value.id }
                        ?: agenciasItems.first()
                    _agenciaSeleccionada.emit(selectedAgency)
                }

                regionKeywords.value = computeRegionKeywords(regiones, subregiones, agencias)
            }
        }
    }

    private fun selectPendingAgency(options: List<AgenciaUI>): AgenciaUI {
        if (options.isEmpty()) return AgenciaUI(null, allAgenciesLabel)
        val pendingId = pendingAgencyId?.takeIf { it.isNotBlank() } ?: _usuario.value?.agenciaId?.takeIf { it.isNotBlank() }
        val pendingName = pendingAgencyName?.takeIf { it.isNotBlank() } ?: _usuario.value?.agencia?.trim()?.takeIf { it.isNotEmpty() }
        return options.firstOrNull { agency ->
            (pendingId != null && agency.id?.equals(pendingId, ignoreCase = true) == true) ||
                    (pendingName != null && agency.nombreVisible.equals(pendingName, ignoreCase = true))
        } ?: options.first()
    }

    private fun savePreferredRegion(region: RegionUI) {
        prefs.edit().apply {
            if (region.id.isNullOrBlank()) {
                remove(PREF_REGION_ID)
                remove(PREF_REGION_NAME)
            } else {
                putString(PREF_REGION_ID, region.id)
                putString(PREF_REGION_NAME, region.nombreVisible)
            }
        }.apply()
    }

    private fun clearPendingAgencySelection() {
        pendingAgencyId = null
        pendingAgencyName = null
    }

    private fun refreshPendingSelection() {
        if (filtersTouchedByUser) return

        if (pendingRegionId.isNullOrBlank()) {
            pendingRegionId = prefs.getString(PREF_REGION_ID, null)?.takeIf { it.isNotBlank() }
        }
        if (pendingRegionName.isNullOrBlank()) {
            pendingRegionName = prefs.getString(PREF_REGION_NAME, null)?.takeIf { it.isNotBlank() }
        }

        val hasPendingPreference = !pendingRegionId.isNullOrBlank() ||
            !pendingRegionName.isNullOrBlank() ||
            !pendingAgencyId.isNullOrBlank() ||
            !pendingAgencyName.isNullOrBlank()
        if (hasPendingPreference) return

        pendingUser?.let { user ->
            val regionIdFromUser = user.region?.takeIf { it.isNotBlank() }
                ?: user.subregion?.let { subId ->
                    cachedSubregiones.firstOrNull { it.id.equals(subId, ignoreCase = true) }?.regionId
                }
            if (!regionIdFromUser.isNullOrBlank()) {
                pendingRegionId = regionIdFromUser
                pendingRegionName = user.regionNombre?.takeIf { it.isNotBlank() }
                    ?: cachedRegiones.firstOrNull { it.id.equals(regionIdFromUser, ignoreCase = true) }?.nombre
            } else {
                val regionNameFromUser = user.regionNombre?.takeIf { it.isNotBlank() }
                if (!regionNameFromUser.isNullOrBlank()) {
                    pendingRegionName = regionNameFromUser
                }
            }

            val agencyIdFromUser = user.agenciaId?.takeIf { it.isNotBlank() }
            val agencyNameFromUser = user.agencia?.takeIf { it.isNotBlank() }
            if (!agencyIdFromUser.isNullOrBlank()) pendingAgencyId = agencyIdFromUser
            if (!agencyNameFromUser.isNullOrBlank()) pendingAgencyName = agencyNameFromUser
        }
    }

    private suspend fun applyPendingSelectionsIfPossible(regionItems: List<RegionUI>): Boolean {
        val regionId = pendingRegionId?.takeIf { it.isNotBlank() }
        val regionName = pendingRegionName?.takeIf { it.isNotBlank() }
        val targetRegion = when {
            regionId != null -> regionItems.firstOrNull { it.id?.equals(regionId, ignoreCase = true) == true }
            regionName != null -> regionItems.firstOrNull { it.nombreVisible.equals(regionName, ignoreCase = true) }
            else -> null
        } ?: return false

        _regionSeleccionada.emit(targetRegion)

        val agencias = buildAgencias(targetRegion.id)
        _agencias.emit(agencias)

        val agency = selectPendingAgency(agencias)
        _agenciaSeleccionada.emit(agency)

        savePreferredRegion(targetRegion)
        clearPendingSelections()
        return true
    }

    private fun clearPendingSelections() {
        pendingRegionId = null
        pendingRegionName = null
        pendingAgencyId = null
        pendingAgencyName = null
    }

    private suspend fun syncCatalogosGenerales() {
        runCatching { roomRepo.syncCatalogosGenerales() }
            .onFailure { Log.w(TAG, "No se pudieron sincronizar catálogos generales", it) }
    }

    private fun computeRegionKeywords(
        regiones: List<RegionEntity>,
        subregiones: List<SubregionesEntity>,
        agencias: List<AgenciaEntity>
    ): Map<String, List<String>> {
        if (regiones.isEmpty()) return emptyMap()
        val subregionesPorRegion = subregiones.groupBy { it.regionId }
        val agenciasPorRegion = agencias.groupBy { agency ->
            agency.regionId
                ?: subregiones.firstOrNull { it.id.equals(agency.subregion, ignoreCase = true) }
                    ?.regionId
        }
        return regiones.associate { region ->
            val keywords = mutableSetOf(region.nombre.normalize())
            subregionesPorRegion[region.id]?.forEach { keywords += it.nombre.normalize() }
            agenciasPorRegion[region.id]?.forEach { keywords += it.nombre.normalize() }
            region.id to keywords.toList()
        }
    }

    override fun onCleared() {
        super.onCleared()
    }
}

private fun String.normalize(): String {
    val normalized = Normalizer.normalize(this, Normalizer.Form.NFD)
    return normalized.replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
        .lowercase(Locale.getDefault())
}
