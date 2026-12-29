package com.Arasoftsolutions.tecniapp_ice.ui.home

import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaReparacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.network.NetworkHealth
import com.Arasoftsolutions.tecniapp_ice.network.NetworkHealthMonitor
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionCuadrilla
import com.Arasoftsolutions.tecniapp_ice.ui.averias.PuebloAverias
import com.Arasoftsolutions.tecniapp_ice.ui.averias.PueblosAverias
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ZonasAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.averias.agenciaQueVe
import com.Arasoftsolutions.tecniapp_ice.ui.averias.estadoEnMapa
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado
import com.Arasoftsolutions.tecniapp_ice.ui.averias.shouldNotifyForAgency
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.TipoVehiculo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.inferirTipoVehiculo
import com.Arasoftsolutions.tecniapp_ice.ui.averias.pendientePara
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroEtm
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.obtenerEstadoEtmVehiculo
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = RoomRepository.getInstance(app)
    private val database = AppDatabase.getInstance(app)
    private val averiasRepository = AveriasRepository(database)
    private val dataStore = DataStoreManager.getInstance(app)
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private val networkMonitor = NetworkHealthMonitor.getInstance(app)

    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val _subregion = MutableStateFlow<String?>(null)
    fun setSubregion(id: String) { _subregion.value = id }

    private val _usuario = MutableStateFlow<UserEntity?>(null)
    val usuario: StateFlow<UserEntity?> = _usuario.asStateFlow()
    private var usuarioObserverStarted = false

    data class DashboardStats(
        val averiasAsignadas: Int = 0,
        val averiasResueltasHoy: Int = 0,
        val luminariasPendientes: Int = 0,
        val vehiculoValorEtm: Double? = null,
        val usaKilometraje: Boolean = true,
        val registroEtmPendiente: Boolean = false,
        val lastSyncMillis: Long? = null
    )

    /** Estado de salud de la red en tiempo real. */
    val networkHealth: StateFlow<NetworkHealth> = networkMonitor.health
        .stateIn(viewModelScope, sharing, networkMonitor.health.value)

    private val averias: StateFlow<List<AveriaEntity>> =
        // Solo las abiertas y las de hoy: observar la tabla completa cargaba en memoria todo el
        // historial, con sus evidencias, en cada cambio.
        averiasRepository.observeParaInicio(
            LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        )
            .stateIn(viewModelScope, sharing, emptyList())

    private val usuarioUid: StateFlow<String?> =
        usuario
            .map { it?.uid }
            .stateIn(viewModelScope, sharing, null)

    val averiasAsignadasCount: StateFlow<Int> =
        combine(averias, usuario) { lista, user ->
            if (user == null) 0 else lista.count { it.pendientePara(user) }
        }.stateIn(viewModelScope, sharing, 0)

    /** El caso que toca ahora: el que está en atención o, si no hay, el asignado más antiguo. */
    val siguiente: StateFlow<AveriaEntity?> =
        combine(averias, usuario) { lista, user ->
            if (user == null) null
            else lista.filter { it.pendientePara(user) }.minWithOrNull(
                compareBy({ Estado.fromLabel(it.estado) != Estado.EN_ATENCION }, { it.fechaInicioMillis })
            )
        }.stateIn(viewModelScope, sharing, null)

    val nombresPueblo: StateFlow<Map<String, String>> = repo.observarTodosLosPueblos().map { PueblosAverias.nombres(it) }.stateIn(viewModelScope, sharing, emptyMap())

    val averiasResueltasHoyCount: StateFlow<Int> =
        combine(averias, usuarioUid) { lista, uid ->
            if (uid.isNullOrBlank()) 0
            else {
                val hoy = LocalDate.now()
                lista.count { averia ->
                    averia.atendidoPorUid.equals(uid, ignoreCase = true) &&
                        averia.atencionHoraFinalMillis?.let { millis ->
                            Instant.ofEpochMilli(millis)
                                .atZone(ZoneId.systemDefault())
                                .toLocalDate() == hoy
                        } == true
                }
            }
        }.stateIn(viewModelScope, sharing, 0)

    /** Los cinco pueblos que ve con más averías abiertas. */
    val averiasPorPueblo: StateFlow<List<PuebloAverias>> =
        combine(averias, usuario, repo.observarTodosLosPueblos(), ZonasAtencion.zonas) { lista, user, catalogo, _ ->
            PueblosAverias.porPueblo(lista.filter { enInicio(it, user) }.map { PueblosAverias.codigoDe(it) to it.estadoEnMapa() }, emptyList(), PueblosAverias.nombres(catalogo)).take(5)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, sharing, emptyList())

    /**
     * Lo que ve en Inicio: lo asignado a esa persona o a su camión y, si es técnico, solo los pueblos de su zona en ese turno.
     * Supervisión ve además las que no son de ninguna zona, para asignarlas. Igual que `enInicio` en la web.
     */
    private fun enInicio(a: AveriaEntity, user: UserEntity?): Boolean {
        if (user != null && a.pendientePara(user)) return true
        val suya = agenciaQueVe(user)
        if (Rol.de(user?.rol) != NombreRol.TECNICO) return shouldNotifyForAgency(a, suya)
        return ZonasAtencion.deSuZona(a, user?.agencia?.ifBlank { null } ?: user?.agenciaId) ?: shouldNotifyForAgency(a, suya)
    }

    private val _sinActividad = MutableStateFlow<java.time.LocalDate?>(null)
    /** El último día de trabajo, si no quedó nada registrado. */
    val sinActividad: StateFlow<java.time.LocalDate?> = _sinActividad
    fun revisarSinActividad() {
        viewModelScope.launch(ErrorReporter.handler) { _sinActividad.value = JornadaRepository.getInstance(getApplication()).diasSinActividad(soloUltimo = true)?.firstOrNull() }
    }

    /** Solicitudes de otras cuadrillas que faltan por completar. */
    val solicitudesPorResponder: StateFlow<Int> =
        usuario.map { ProgramacionCuadrilla.normalizarPlaca(it?.placaVehiculo) }.distinctUntilChanged()
            .flatMapLatest { placa -> if (placa.isBlank()) flowOf(emptyList()) else JornadaRepository.getInstance(getApplication()).observarSolicitudes(placa) }
            .map { it.size }.stateIn(viewModelScope, sharing, 0)

    private val placaVehiculo: StateFlow<String?> =
        usuario
            .map { it?.placaVehiculo?.takeIf { placa -> placa.isNotBlank() } }
            .stateIn(viewModelScope, sharing, null)

    private val vehiculoAsignado: StateFlow<com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity?> =
        placaVehiculo
            .flatMapLatest { placa ->
                val placaLong = VehiculoPlacaUtils.parsePlacaLong(placa)
                if (placaLong == null) flowOf(null)
                else repo.observarVehiculoPorPlaca(placaLong)
            }
            .stateIn(viewModelScope, sharing, null)

    val registroEtmPendiente: StateFlow<Boolean> =
        usuario
            .flatMapLatest { user ->
                flow {
                    val uid = user?.uid
                    if (!RegistroEtm.activo || uid.isNullOrBlank()) {
                        emit(false)
                    } else {
                        val estadoEtm = repo.obtenerEstadoEtmVehiculo(uid)
                        emit(
                            estadoEtm.vehiculo == null ||
                                estadoEtm.registroPendienteCierre != null ||
                                !estadoEtm.tieneRegistroHoy
                        )
                    }
                }
            }
            .stateIn(viewModelScope, sharing, false)

    val tipoVehiculo: StateFlow<TipoVehiculo> =
        placaVehiculo
            .flatMapLatest { placa ->
                flow {
                    val placaLong = VehiculoPlacaUtils.parsePlacaLong(placa)
                    val tipo = placaLong?.let { repo.obtenerVehiculoPorPlaca(it)?.tipo }
                    emit(inferirTipoVehiculo(tipo))
                }
            }
            .stateIn(viewModelScope, sharing, TipoVehiculo.LIVIANO)

    val valorEtmActual: StateFlow<Double?> =
        combine(vehiculoAsignado, tipoVehiculo) { vehiculo, tipo ->
            if (vehiculo == null) return@combine null
            if (tipo.usaKilometraje) vehiculo.kmActual else vehiculo.orimetroActual
        }.stateIn(viewModelScope, sharing, null)

    val lastManualSync: StateFlow<Long?> =
        dataStore.lastManualSyncMillis
            .stateIn(viewModelScope, sharing, null)

    private val reparacionesLuminarias: StateFlow<List<LuminariaReparacionEntity>> =
        repo.observarReparaciones()
            .stateIn(viewModelScope, sharing, emptyList())

    private val vehiculoUsuarioId: StateFlow<Int?> =
        usuario
            .flatMapLatest { user ->
                flow {
                    val placa = user?.placaVehiculo?.trim().orEmpty()
                    val placaLong = VehiculoPlacaUtils.parsePlacaLong(placa)
                    val vehiculoId = placaLong?.let { repo.obtenerVehiculoPorPlaca(it)?.id }
                    emit(vehiculoId)
                }
            }
            .stateIn(viewModelScope, sharing, null)

    val luminariasPendientesCount: StateFlow<Int> =
        combine(reparacionesLuminarias, usuario, vehiculoUsuarioId) { reparaciones, user, vehiculoId ->
            val visibles = if (Rol.esJefatura(user?.rol)) reparaciones
            else reparaciones.filter { it.vehiculoId == 0 || it.vehiculoId == vehiculoId }
            visibles.count { LuminariaEstado.fromRaw(it.estado) == LuminariaEstado.PENDIENTE }
        }.stateIn(viewModelScope, sharing, 0)

    // Combina todas las métricas en un único objeto para observación eficiente
    private data class PartialStats(
        val asignadas: Int,
        val resueltas: Int,
        val luminarias: Int,
        val etm: Double?
    )

    val dashboardStats: StateFlow<DashboardStats> = combine(
        combine(
            averiasAsignadasCount,
            averiasResueltasHoyCount,
            luminariasPendientesCount,
            valorEtmActual
        ) { asignadas, resueltas, luminarias, etm ->
            PartialStats(asignadas, resueltas, luminarias, etm)
        },
        combine(tipoVehiculo, registroEtmPendiente, lastManualSync) { t, r, l -> Triple(t, r, l) }
    ) { partial, triple ->
        val (tipo, reg, sync) = triple
        DashboardStats(
            averiasAsignadas = partial.asignadas,
            averiasResueltasHoy = partial.resueltas,
            luminariasPendientes = partial.luminarias,
            vehiculoValorEtm = partial.etm,
            usaKilometraje = tipo.usaKilometraje,
            registroEtmPendiente = reg,
            lastSyncMillis = sync
        )
    }.stateIn(viewModelScope, sharing, DashboardStats())

    fun loadUsuarioActual() {
        if (usuarioObserverStarted) return
        val uid = auth.currentUser?.uid ?: return
        usuarioObserverStarted = true
        viewModelScope.launch(ErrorReporter.handler) {
            launch {
                repo.observarUsuario(uid).collect { user ->
                    _usuario.value = user
                    user?.subregion?.takeIf { it.isNotBlank() }?.let { setSubregion(it) }
                }
            }
            repo.refreshUsuarioActual()
        }
    }
}
