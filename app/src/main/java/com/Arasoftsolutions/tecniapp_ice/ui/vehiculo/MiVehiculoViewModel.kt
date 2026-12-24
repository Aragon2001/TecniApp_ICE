package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.vehiculo.FichaVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface EstadoMiVehiculo {
    data object Cargando : EstadoMiVehiculo
    data object SinVehiculo : EstadoMiVehiculo
    data class Con(val ficha: FichaVehiculo) : EstadoMiVehiculo
}

class MiVehiculoViewModel(app: Application) : AndroidViewModel(app) {

    val repo = VehiculoRepository.getInstance(app)

    val estado = repo.observarPropio()
        .map { f -> if (f == null) EstadoMiVehiculo.SinVehiculo else EstadoMiVehiculo.Con(f) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoMiVehiculo.Cargando)

    val ficha: FichaVehiculo? get() = (estado.value as? EstadoMiVehiculo.Con)?.ficha

    private val _actualizando = MutableStateFlow(false)
    val actualizando = _actualizando.asStateFlow()

    init { actualizar(forzar = false) }

    /** Sin red se queda con lo guardado; lo pendiente sube después. */
    fun actualizar(forzar: Boolean) {
        if (_actualizando.value) return
        viewModelScope.launch(ErrorReporter.handler) {
            _actualizando.value = forzar
            try {
                if (forzar) repo.sincronizar() else repo.sincronizarSiHaceFalta()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                _actualizando.value = false
            }
        }
    }
}
