package com.Arasoftsolutions.tecniapp_ice.User

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.SubregionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.MiSolicitud
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.PersonalRemoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class UserViewModel(private val repository: RoomRepository) : ViewModel() {
    private val _user = MutableStateFlow<UserEntity?>(null)
    val user: StateFlow<UserEntity?> = _user.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _solicitud = MutableStateFlow<MiSolicitud?>(null)
    val solicitud: StateFlow<MiSolicitud?> = _solicitud.asStateFlow()
    val subregions: StateFlow<List<SubregionesEntity>> = repository.observarSubregiones().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    private var iniciado = false

    fun loadUser(uid: String) {
        if (iniciado) return
        iniciado = true
        viewModelScope.launch(ErrorReporter.handler) {
            _loading.value = repository.obtenerUsuario(uid) == null
            try {
                repository.upsertUserFromFirebase(uid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_loading.value) _error.value = e.localizedMessage ?: "No se pudo cargar el perfil"
            }
            _loading.value = false
        }
        viewModelScope.launch(ErrorReporter.handler) { repository.observarUsuario(uid).collect { it?.let { u -> _user.value = u } } }
        recargarSolicitud(uid)
    }

    fun recargarSolicitud(uid: String) {
        viewModelScope.launch(ErrorReporter.handler) {
            // Sin señal no se muestra; el lugar actual sí sale de lo guardado.
            runCatching { PersonalRemoto.miSolicitud(uid) }.onSuccess { _solicitud.value = it }.onFailure { if (it is CancellationException) throw it }
        }
    }

    /** Envía el cambio. Devuelve `PENDIENTE`, `APROBADA` o `IGUAL`. */
    suspend fun solicitar(uid: String, datos: Map<String, String>, motivo: String): String {
        val r = PersonalRemoto.solicitar(datos, motivo)
        if (r == "APROBADA") repository.upsertUserFromFirebase(uid)
        recargarSolicitud(uid)
        return r
    }

    suspend fun guardarLocal(u: UserEntity) = repository.saveUser(u)

    fun clearError() { _error.value = null }

    class Factory(private val repository: RoomRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = UserViewModel(repository) as T
    }
}
