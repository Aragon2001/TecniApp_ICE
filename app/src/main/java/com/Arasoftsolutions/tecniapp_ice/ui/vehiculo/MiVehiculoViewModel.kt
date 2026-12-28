package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.vehiculo.EnFlota
import com.Arasoftsolutions.tecniapp_ice.vehiculo.FichaVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface EstadoMiVehiculo {
    data object Cargando : EstadoMiVehiculo
    data object SinVehiculo : EstadoMiVehiculo
    /** La jefatura ve la flota; nulo mientras baja. */
    data class Flota(val vehiculos: List<EnFlota>?) : EstadoMiVehiculo
    data class Con(val ficha: FichaVehiculo) : EstadoMiVehiculo
}

class MiVehiculoViewModel(app: Application, private val guardado: SavedStateHandle) : AndroidViewModel(app) {

    val repo = VehiculoRepository.getInstance(app)

    private val yo = JornadaRepository.getInstance(app).observarTrabajador()
    val esJefatura = yo.map { it?.esSupervisor == true }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Vacío: el propio. [FLOTA]: todos. */
    val elegido = MutableStateFlow(guardado["elegido"] ?: "")
    private val _flota = MutableStateFlow<List<EnFlota>?>(null)
    val flota = _flota.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val estado = combine(elegido, esJefatura) { e, jefe -> e to jefe }.distinctUntilChanged().flatMapLatest { (id, jefe) ->
        val suFlota = _flota.map { EstadoMiVehiculo.Flota(it) }
        when (id) {
            FLOTA -> suFlota
            "" -> repo.observarPropio().flatMapLatest { f -> if (f != null) flowOf(EstadoMiVehiculo.Con(f)) else if (jefe) suFlota else flowOf(EstadoMiVehiculo.SinVehiculo) }
            else -> repo.observar(id).flatMapLatest { f -> if (f == null) suFlota else flowOf(EstadoMiVehiculo.Con(f)) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoMiVehiculo.Cargando)

    val ficha: FichaVehiculo? get() = (estado.value as? EstadoMiVehiculo.Con)?.ficha

    private val _actualizando = MutableStateFlow(false)
    val actualizando = _actualizando.asStateFlow()

    init {
        actualizar(forzar = false)
        viewModelScope.launch(ErrorReporter.handler) { esJefatura.first { it }; bajarFlota() }
    }

    fun elegir(id: String) {
        guardado["elegido"] = id
        elegido.value = id
        if (id.isNotEmpty()) actualizar(forzar = true)
    }

    /** Sin red queda la última que se vio. */
    private suspend fun bajarFlota() = try {
        _flota.value = repo.flota()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        _flota.value = _flota.value ?: emptyList()
    }

    /** Sin red se queda con lo guardado; lo pendiente sube después. */
    fun actualizar(forzar: Boolean) {
        if (_actualizando.value) return
        viewModelScope.launch(ErrorReporter.handler) {
            _actualizando.value = forzar
            try {
                if (forzar) repo.sincronizar(elegido.value.takeIf { it.isNotEmpty() && it != FLOTA }) else repo.sincronizarSiHaceFalta()
                if (forzar && esJefatura.value) bajarFlota()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                _actualizando.value = false
            }
        }
    }

    companion object { const val FLOTA = "*" }
}
