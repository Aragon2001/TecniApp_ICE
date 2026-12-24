package com.Arasoftsolutions.tecniapp_ice.ui.localizacion

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.R
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

/** Entrada del selector de pueblos; `toString` es lo que se muestra y por lo que se busca. */
data class OpcionPueblo(val id: Int, val nombre: String) {
    override fun toString() = "$id - $nombre"
}

/** Entrada del selector de calles. Una calle puede tener varios tramos de postes. */
data class OpcionCalle(val entidad: LocalizacionesEntity, private val conPostes: Boolean) {
    override fun toString() = buildString {
        append(entidad.calle)
        entidad.direccion.trim().takeIf { it.isNotEmpty() }?.let { append(" - ").append(it) }
        if (conPostes) {
            append(" · postes ").append(entidad.delPoste)
            if (entidad.alPoste > entidad.delPoste) append(" a ").append(entidad.alPoste)
        }
    }

    companion object {
        /** Ordena y añade los postes solo donde la calle y la dirección se repiten. */
        fun desde(calles: List<LocalizacionesEntity>): List<OpcionCalle> {
            val repetidas = calles.groupingBy { it.calle to it.direccion.trim() }.eachCount()
            return calles
                .distinctBy { listOf(it.calle, it.direccion.trim(), it.delPoste, it.alPoste) }
                .sortedWith(compareBy({ it.calle }, { it.delPoste }))
                .map { OpcionCalle(it, conPostes = (repetidas[it.calle to it.direccion.trim()] ?: 0) > 1) }
        }
    }
}

class LocalizacionViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = RoomRepository.getInstance(app)
    private val auth = FirebaseAuth.getInstance()

    private val _pueblos = MutableLiveData<List<OpcionPueblo>>(emptyList())
    val pueblos: LiveData<List<OpcionPueblo>> = _pueblos

    private val _calles = MutableLiveData<List<OpcionCalle>>(emptyList())
    val calles: LiveData<List<OpcionCalle>> = _calles

    private val _estado = MutableLiveData<Estado>()
    val estado: LiveData<Estado> = _estado

    private val _localizacion = MutableLiveData<Localizacion?>()
    val localizacion: LiveData<Localizacion?> = _localizacion

    private val _marcadoresCalles = MutableLiveData<List<MarcadorCalle>>(emptyList())
    val marcadoresCalles: LiveData<List<MarcadorCalle>> = _marcadoresCalles

    private val _streetViewState = MutableLiveData(StreetViewState.CLOSED)
    val streetViewState: LiveData<StreetViewState> = _streetViewState

    enum class StreetViewState {
        CLOSED,
        FULLSCREEN,
        MINIMIZED,
        LOADING,
        UNAVAILABLE
    }

    fun actualizarStreetViewEstado(estado: StreetViewState) {
        _streetViewState.value = estado
    }

    var puebloElegido: OpcionPueblo? = null
        private set
    var calleElegida: OpcionCalle? = null
        private set

    private var subregionActual: String? = null
    private var contextoJob: Job? = null
    private var callesJob: Job? = null

    fun prepararDatos() {
        if (contextoJob?.isActive == true) return
        contextoJob = viewModelScope.launch(ErrorReporter.handler) {
            _estado.value = Estado.Cargando
            val subregion = obtenerSubregion() ?: return@launch
            subregionActual = subregion
            var descargado = false
            repository.observarPueblos(subregion).collectLatest { lista ->
                if (lista.isEmpty() && !descargado) {
                    descargado = true
                    // La inserción vuelve a emitir la lista ya con datos.
                    if (descargarCalles(subregion) && repository.contarPueblos(subregion) > 0) return@collectLatest
                }
                _pueblos.value = lista.sortedBy { it.id }.map { OpcionPueblo(it.id, it.nombre) }
                when {
                    lista.isNotEmpty() -> if (callesJob?.isActive != true) _estado.value = Estado.Exito
                    _estado.value !is Estado.Error -> error(R.string.localizacion_estado_sin_pueblos)
                }
            }
        }
    }

    /** Botón "Reintentar" del aviso de error. */
    fun reintentar() {
        val pueblo = puebloElegido
        if (_pueblos.value.isNullOrEmpty() || pueblo == null) {
            contextoJob?.cancel()
            contextoJob = null
            prepararDatos()
        } else {
            elegirPueblo(pueblo)
        }
    }

    private suspend fun obtenerSubregion(): String? {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            error(R.string.medidor_estado_requiere_sesion)
            return null
        }
        val usuario = try {
            repository.obtenerUsuario(uid) ?: repository.upsertUserFromFirebase(uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("localizaciones: usuario", e)
            error(R.string.localizacion_estado_sync_error)
            return null
        }
        val subregion = SubregionNormalizer.canonicalIdOrSelf(
            usuario?.subregion?.trim()?.ifEmpty { null } ?: usuario?.subregionNombre
        )
        if (subregion.isNullOrBlank()) error(R.string.localizacion_estado_sin_subregion)
        return subregion?.ifBlank { null }
    }

    fun elegirPueblo(pueblo: OpcionPueblo) {
        puebloElegido = pueblo
        calleElegida = null
        _localizacion.value = null
        _calles.value = emptyList()
        _marcadoresCalles.value = emptyList()
        callesJob?.cancel()
        callesJob = viewModelScope.launch(ErrorReporter.handler) {
            _estado.value = Estado.Cargando
            var calles = repository.obtenerCallesPorPueblo(pueblo.id)
            if (calles.isEmpty()) {
                val subregion = subregionActual ?: return@launch error(R.string.localizacion_estado_sin_subregion)
                if (!descargarCalles(subregion, faltante = true)) return@launch
                calles = repository.obtenerCallesPorPueblo(pueblo.id)
            }
            _calles.value = OpcionCalle.desde(calles)
            _marcadoresCalles.value = marcadores(calles)
            when {
                calles.isEmpty() -> error(R.string.localizacion_estado_sin_calles)
                _marcadoresCalles.value.isNullOrEmpty() ->
                    error(R.string.localizacion_estado_calles_sin_coordenadas)
                else -> _estado.value = Estado.Exito
            }
        }
    }

    fun elegirCalle(calle: OpcionCalle) {
        calleElegida = calle
        val entidad = calle.entidad
        _localizacion.value = Localizacion(
            direccion = entidad.direccion.trim(),
            latitud = entidad.latitud,
            longitud = entidad.longitud,
            delPoste = entidad.delPoste,
            alPoste = entidad.alPoste,
            calleValor = entidad.calle
        )
    }

    /** `false` si falló la red; el error ya queda publicado. */
    private suspend fun descargarCalles(subregion: String, faltante: Boolean = false): Boolean = try {
        repository.actualizarPueblosYCalles(subregion, faltante)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ErrorReporter.registrar("localizaciones: descarga", e)
        error(R.string.localizacion_estado_sync_error)
        false
    }

    private fun error(mensaje: Int) {
        _estado.value = Estado.Error(getApplication<Application>().getString(mensaje))
    }

    private fun marcadores(calles: List<LocalizacionesEntity>): List<MarcadorCalle> = calles
        .filter { it.latitud != 0.0 && it.longitud != 0.0 }
        .map { calle ->
            val codigo = "%04d-%03d-%03d-00".format(Locale.ROOT, calle.pueblo, calle.calle, calle.delPoste)
            val postes = if (calle.alPoste > calle.delPoste) {
                "Postes ${calle.delPoste} a ${calle.alPoste}"
            } else {
                "Poste ${calle.delPoste}"
            }
            MarcadorCalle(calle.id, calle.latitud, calle.longitud, calle.delPoste, "$codigo\n$postes")
        }

    data class Localizacion(
        val direccion: String,
        val latitud: Double,
        val longitud: Double,
        val delPoste: Int,
        val alPoste: Int,
        val calleValor: Int,
    )

    data class MarcadorCalle(
        val id: Int,
        val latitud: Double,
        val longitud: Double,
        val delPoste: Int,
        val snippet: String,
    )

    sealed class Estado {
        object Cargando : Estado()
        object Exito : Estado()
        data class Error(val mensaje: String) : Estado()
    }
}
