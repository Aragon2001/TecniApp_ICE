package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.ColaboracionEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Guardia
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaDiaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaEquipo
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.Trabajador
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

data class EstadoMiDia(
    val yo: Trabajador? = null,
    val dia: LocalDate = JornadaRepository.hoy(),
    val tramos: List<TramoEntity> = emptyList(),
    val planilla: PlanillaDiaEntity? = null,
    val solicitudes: List<ColaboracionEntity> = emptyList(),
    val parametros: ParametrosJornada = ParametrosJornada(),
    val ahora: Long = System.currentTimeMillis()
) {
    val horas: Horas = CalculoJornada.clasificar(tramos.map { it.intervalo(ahora, yo?.contrato) }, parametros)
    val huecos: List<Intervalo> = CalculoJornada.huecos(dia, tramos.map { it.intervalo(ahora, yo?.contrato) }, parametros, ahora)
    /** Lo que falta para completar la jornada: con algo pendiente no se envía. */
    val falta: Int = CalculoJornada.porRegistrar(dia, tramos.map { it.intervalo(ahora, yo?.contrato) }, parametros)
    val estado: EstadoPlanilla =
        EstadoPlanilla.values().firstOrNull { it.name == planilla?.estado } ?: EstadoPlanilla.ABIERTA
    val laborEnCurso: TramoEntity? = tramos.lastOrNull { it.fin == null && it.tipo == TipoTramo.LABOR.name }

    fun seCruza(t: TramoEntity): Boolean {
        val a = t.intervalo(ahora)
        return tramos.any { o -> o.id != t.id && o.intervalo(ahora).let { it.inicio < a.fin && it.fin > a.inicio } }
    }
}

data class EstadoHoras(
    val yo: Trabajador? = null,
    val desde: LocalDate = JornadaRepository.hoy().minusDays(14),
    val hasta: LocalDate = JornadaRepository.hoy(),
    val tramos: List<TramoEntity> = emptyList(),
    val estados: Map<String, String> = emptyMap(),
    val parametros: ParametrosJornada = ParametrosJornada()
) {
    private val porDia = CalculoJornada.porDia(tramos.map { it.intervalo(System.currentTimeMillis(), yo?.contrato) }, parametros)
    val total: Horas = porDia.values.fold(Horas()) { t, h -> t + h }
    /** Del más reciente al más viejo. */
    val dias: List<Pair<String, List<TramoEntity>>> = tramos.groupBy { it.dia }.toList().sortedByDescending { it.first }
}

data class EstadoGuardia(
    val yo: Trabajador? = null,
    val guardia: Guardia? = null,
    val periodo: Intervalo? = null,
    val tramos: List<TramoEntity> = emptyList(),
    val horas: Horas = Horas(),
    val parametros: ParametrosJornada = ParametrosJornada()
) {
    val atenciones: Int get() = tramos.size
}

data class EstadoEquipo(
    val dia: LocalDate = JornadaRepository.hoy(),
    val cargando: Boolean = false,
    val sinConexion: Boolean = false,
    val planillas: List<PlanillaEquipo> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class PlanillasViewModel(app: Application) : AndroidViewModel(app) {

    val repo = JornadaRepository.getInstance(app)
    val trabajador: StateFlow<Trabajador?> =
        repo.observarTrabajador().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val parametros = repo.observarParametros()

    /** Mantiene al día el tiempo de lo que sigue en curso. */
    private val minutero: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000)
        }
    }

    // ─── Mi día ───

    private val dia = MutableStateFlow(JornadaRepository.hoy())
    private val _sincronizando = MutableStateFlow(false)
    val sincronizando: StateFlow<Boolean> = _sincronizando

    val miDia: StateFlow<EstadoMiDia> = combine(trabajador, dia, ::Pair).flatMapLatest { (yo, fecha) ->
        if (yo == null) return@flatMapLatest flowOf(EstadoMiDia(dia = fecha))
        combine(
            repo.observarTramos(yo.uid, fecha, fecha), repo.observarPlanilla(yo.uid, fecha),
            repo.observarSolicitudes(yo.placa), parametros, minutero
        ) { tramos, planilla, solicitudes, p, ahora -> EstadoMiDia(yo, fecha, tramos, planilla, solicitudes, p, ahora) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoMiDia())

    /** La orden SAP de cada trabajo del día; vacía si no hay. Lo que no está aquí todavía se busca. */
    val ordenes: StateFlow<Map<String, String>> = miDia.map { it.tramos }.distinctUntilChanged()
        .mapLatest { l -> OrdenesSap.enTramos(app, l).associate { it.id to it.ordenSap.orEmpty() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _sinActividad = MutableStateFlow<List<LocalDate>>(emptyList())
    /** Días de trabajo sin nada registrado, del más viejo al más reciente. */
    val sinActividad: StateFlow<List<LocalDate>> = _sinActividad

    fun revisarSinActividad() {
        viewModelScope.launch(ErrorReporter.handler) { _sinActividad.value = repo.diasSinActividad().orEmpty() }
    }

    suspend fun registrarAusencia(dias: List<LocalDate>, motivo: String) {
        repo.registrarAusencia(dias, motivo)
        revisarSinActividad()
    }

    fun irA(fecha: LocalDate) {
        dia.value = minOf(fecha, JornadaRepository.hoy())
        refrescar()
    }

    fun moverDia(dias: Long) = irA(dia.value.plusDays(dias))

    fun refrescar() {
        val fecha = dia.value
        viewModelScope.launch(ErrorReporter.handler) {
            // Primero lo que ya está en el teléfono; la red puede tardar o no estar.
            repo.armarDia(fecha)
            _sincronizando.value = true
            try {
                // Aparte: si algo de la planilla falla, las órdenes igual se bajan.
                val planilla = runCatching { repo.sincronizar(listOf(fecha)) }
                repo.actualizarCatalogo()
                planilla.getOrThrow()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sin red se sigue trabajando con lo local; quedó registrado en el repositorio.
            } finally {
                _sincronizando.value = false
                revisarSinActividad()
            }
        }
    }

    // ─── Mis horas ───

    private val rango = MutableStateFlow(JornadaRepository.hoy().minusDays(14) to JornadaRepository.hoy())

    val misHoras: StateFlow<EstadoHoras> = combine(trabajador, rango, ::Pair).flatMapLatest { (yo, r) ->
        val (desde, hasta) = r
        if (yo == null) return@flatMapLatest flowOf(EstadoHoras(desde = desde, hasta = hasta))
        combine(repo.observarTramos(yo.uid, desde, hasta), repo.observarPlanillas(yo.uid, desde, hasta), parametros) { tramos, planillas, p ->
            EstadoHoras(yo, desde, hasta, tramos, planillas.associate { it.dia to it.estado }, p)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoHoras())

    fun verHoras(desde: LocalDate, hasta: LocalDate) {
        val hoy = JornadaRepository.hoy()
        rango.value = minOf(desde, hoy) to minOf(hasta, hoy)
        armarPeriodo(Intervalo(rango.value.first.aMillis(), rango.value.second.aMillis()))
    }

    // ─── Guardia ───

    private val vueltas = MutableStateFlow(0)

    val guardia: StateFlow<EstadoGuardia> = combine(trabajador, vueltas, ::Pair).flatMapLatest { (yo, n) ->
        if (yo == null) return@flatMapLatest flowOf(EstadoGuardia())
        repo.observarGuardia(yo.placa).flatMapLatest { g ->
            if (g == null) return@flatMapLatest flowOf(EstadoGuardia(yo))
            val periodo = g.desplazar(g.actualOSiguiente(System.currentTimeMillis()), n)
            combine(repo.observarTramos(yo.uid, periodo.inicio.diaCr(), periodo.fin.diaCr()), parametros) { todos, p ->
                val tramos = todos.filter { it.esAtencion && it.inicio >= periodo.inicio && it.inicio < periodo.fin }
                val ahora = System.currentTimeMillis()
                EstadoGuardia(yo, g, periodo, tramos, CalculoJornada.clasificar(tramos.map { it.intervalo(ahora, yo.contrato) }, p), p)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoGuardia())

    fun moverGuardia(n: Int) {
        vueltas.value += n
    }

    /** Arma los días del período visto, por si no se abrió la planilla en alguno. */
    fun armarPeriodo(periodo: Intervalo) {
        viewModelScope.launch(ErrorReporter.handler) {
            var d = periodo.inicio.diaCr()
            val hasta = minOf(periodo.fin.diaCr(), JornadaRepository.hoy())
            while (d <= hasta) {
                repo.armarDia(d)
                d = d.plusDays(1)
            }
        }
    }

    // ─── Equipo ───

    private val _equipo = MutableStateFlow(EstadoEquipo())
    val equipo: StateFlow<EstadoEquipo> = _equipo
    private var cargaEquipo: Job? = null

    fun cargarEquipo(fecha: LocalDate = _equipo.value.dia) {
        cargaEquipo?.cancel()
        _equipo.value = EstadoEquipo(minOf(fecha, JornadaRepository.hoy()), cargando = true)
        cargaEquipo = viewModelScope.launch(ErrorReporter.handler) {
            val f = _equipo.value.dia
            _equipo.value = try {
                EstadoEquipo(f, planillas = repo.equipo(f, f))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                EstadoEquipo(f, sinConexion = true)
            }
        }
    }
}

/** Averías, propias o en colaboración: lo que cuenta en una guardia. */
val TramoEntity.esAtencion: Boolean
    get() = tipo == TipoTramo.AVERIA.name || tipo == TipoTramo.COLABORACION.name
