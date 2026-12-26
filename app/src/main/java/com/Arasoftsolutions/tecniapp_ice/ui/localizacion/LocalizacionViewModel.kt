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
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ServicioRemoto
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

    private val _postes = MutableLiveData<List<Poste>>(emptyList())
    /** Postes del pueblo elegido, según el mapa del ICE. */
    val postes: LiveData<List<Poste>> = _postes

    private val _medidores = MutableLiveData<List<PuntoMedidor>>(emptyList())
    /** Medidores del pueblo elegido, según el mapa del ICE. */
    val medidores: LiveData<List<PuntoMedidor>> = _medidores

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

    /** [calleId] deja elegida esa calle en cuanto cargue el pueblo. */
    fun elegirPueblo(pueblo: OpcionPueblo, calleId: Int? = null) {
        puebloElegido = pueblo
        calleElegida = null
        _localizacion.value = null
        _calles.value = emptyList()
        _marcadoresCalles.value = emptyList()
        _postes.value = emptyList()
        _medidores.value = emptyList()
        callesJob?.cancel()
        callesJob = viewModelScope.launch(ErrorReporter.handler) {
            _estado.value = Estado.Cargando
            var calles = repository.obtenerCallesPorPueblo(pueblo.id)
            if (calles.isEmpty()) {
                val subregion = subregionActual ?: return@launch error(R.string.localizacion_estado_sin_subregion)
                if (!descargarCalles(subregion, faltante = true)) return@launch
                calles = repository.obtenerCallesPorPueblo(pueblo.id)
            }
            if (calles.isNotEmpty()) publicar(calles)
            calleId?.let { id -> calles.firstOrNull { it.id == id } }?.let(::elegirEntidad)
            // Los postes pueden tardar: primero lo que ya está en el teléfono.
            val red = PostesRed.delPueblo(getApplication(), clave(pueblo.id))
            _postes.value = red
            val faltan = PostesRed.callesQueFaltan(red, pueblo.id, calles.mapTo(HashSet()) { it.calle })
            if (faltan.isNotEmpty() || calles.isEmpty()) {
                calles = calles + faltan
                publicar(calles)
            }
            when {
                calles.isEmpty() -> error(R.string.localizacion_estado_sin_calles)
                _marcadoresCalles.value.isNullOrEmpty() ->
                    error(R.string.localizacion_estado_calles_sin_coordenadas)
                else -> _estado.value = Estado.Exito
            }
        }
    }

    private fun publicar(calles: List<LocalizacionesEntity>) {
        _calles.value = OpcionCalle.desde(calles)
        _marcadoresCalles.value = marcadores(calles)
        if (calles.isNotEmpty()) _estado.value = Estado.Exito
    }

    private fun elegirEntidad(entidad: LocalizacionesEntity) =
        elegirCalle(_calles.value.orEmpty().firstOrNull { it.entidad.id == entidad.id } ?: OpcionCalle(entidad, conPostes = true))

    fun elegirPorId(id: Int) {
        _calles.value.orEmpty().firstOrNull { it.entidad.id == id }?.let { return elegirCalle(it) }
        viewModelScope.launch(ErrorReporter.handler) { repository.obtenerLocalizacionPorId(id.toLong())?.let(::elegirEntidad) }
    }

    /** Elige la localización registrada más cercana a un punto. [alTerminar] recibe la distancia, o `null` si no hay. */
    fun elegirCercana(lat: Double, lng: Double, alcance: Double, alTerminar: (Double?) -> Unit) {
        viewModelScope.launch(ErrorReporter.handler) {
            val punto = Coordenada(lat, lng)
            val pueblos = _pueblos.value.orEmpty().associateBy { it.id }
            var cercana: Pair<Tramo, Double>? = null
            for (grados in listOf(0.005, 0.05)) {
                val zona = repository.obtenerLocalizacionesCerca(lat, lng, grados).filter { it.pueblo in pueblos }
                cercana = RedDeCalles.masCercano(zona.map(::tramo), punto)
                if (cercana != null) break
            }
            val (tramo, metros) = cercana?.takeIf { it.second <= alcance } ?: return@launch alTerminar(null)
            if (puebloElegido?.id == tramo.pueblo && !_calles.value.isNullOrEmpty()) {
                repository.obtenerLocalizacionPorId(tramo.id.toLong())?.let(::elegirEntidad)
            } else {
                elegirPueblo(pueblos.getValue(tramo.pueblo), tramo.id)
            }
            alTerminar(metros)
        }
    }

    /** Tramos con ubicación del pueblo elegido. */
    fun tramos(): List<Tramo> = _marcadoresCalles.value.orEmpty().map { it.tramo }

    private fun tramo(e: LocalizacionesEntity) = Tramo(e.id, e.pueblo, e.calle, e.delPoste, Coordenada(e.latitud, e.longitud))

    fun elegirCalle(calle: OpcionCalle) {
        calleElegida = calle
        cargarMedidores()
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

    /** Un poste tocado en el mapa: elige su calle y pone el punto en él. */
    fun elegirPosteDelMapa(p: Poste) {
        val calle = p.codigo.take(3).toIntOrNull() ?: return
        val n = p.codigo.drop(3).take(3).toIntOrNull() ?: return
        val opciones = _calles.value.orEmpty().filter { it.entidad.calle == calle }
        val opcion = opciones.firstOrNull { n in it.entidad.delPoste..it.entidad.alPoste } ?: opciones.firstOrNull() ?: return
        elegirCalle(opcion)
        _localizacion.value = _localizacion.value?.copy(latitud = p.lat, longitud = p.lng, delPoste = n, alPoste = n)
    }

    private var medidoresJob: Job? = null
    private fun cargarMedidores() {
        val pueblo = puebloElegido ?: return
        if (!_medidores.value.isNullOrEmpty() || medidoresJob?.isActive == true) return
        medidoresJob = viewModelScope.launch(ErrorReporter.handler) {
            val l = PostesRed.medidoresDe(getApplication(), clave(pueblo.id))
            if (puebloElegido == pueblo) _medidores.value = l
        }
    }

    /** Llega desde la consulta de medidores: elige su pueblo y su calle, y pone el punto en el medidor. */
    fun abrirMedidor(localizacion: String, numero: String, nise: String, direccion: String) {
        val l = localizacion.filter(Char::isDigit).padStart(12, '0')
        val id = l.take(4).toIntOrNull()?.takeIf { l.length == 12 } ?: return
        viewModelScope.launch(ErrorReporter.handler) {
            if (subregionActual == null) subregionActual = obtenerSubregion()
            val nombre = repository.obtenerPuebloPorId(id)?.nombre.orEmpty()
            elegirPueblo(OpcionPueblo(id, nombre))
            callesJob?.join()
            val punto = PostesRed.medidoresDe(getApplication(), l.take(4)).firstOrNull { it.localizacion == l }
            val poste = PostesRed.de(getApplication(), l)?.poste
            ponerMedidor(l, punto?.let { Coordenada(it.lat, it.lng) } ?: poste?.let { Coordenada(it.lat, it.lng) }, numero, nise, direccion)
        }
    }

    /** Un medidor tocado en el mapa. Su número y su NISE se piden al servidor. */
    fun elegirMedidorDelMapa(p: PuntoMedidor) {
        ponerMedidor(p.localizacion, Coordenada(p.lat, p.lng), "", "", "")
        viewModelScope.launch(ErrorReporter.handler) {
            val r = try {
                ServicioRemoto.en(p.localizacion).servicios.firstOrNull { it.l.filter(Char::isDigit).padStart(12, '0') == p.localizacion }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // Sin señal queda la localización, que ya está en pantalla.
            } ?: return@launch
            val actual = _localizacion.value ?: return@launch
            if (actual.medidor == p.localizacion) _localizacion.value = actual.copy(numeroMedidor = r.m, nise = r.nise)
        }
    }

    private fun ponerMedidor(l: String, punto: Coordenada?, numero: String, nise: String, direccion: String) {
        val calle = l.substring(4, 7).toInt()
        val poste = l.substring(7, 10).toInt()
        val opciones = _calles.value.orEmpty().filter { it.entidad.calle == calle }
        elegirCalle(opciones.firstOrNull { poste in it.entidad.delPoste..it.entidad.alPoste } ?: opciones.firstOrNull()
            ?: OpcionCalle(LocalizacionesEntity(id = 0, calle = calle, pueblo = l.take(4).toInt(), delPoste = poste, alPoste = poste), conPostes = false))
        val base = _localizacion.value ?: return
        _localizacion.value = base.copy(
            direccion = base.direccion.ifBlank { direccion }, latitud = punto?.lat ?: base.latitud, longitud = punto?.lng ?: base.longitud,
            delPoste = poste, alPoste = poste, medidor = l, numeroMedidor = numero, nise = nise
        )
    }

    private fun clave(pueblo: Int) = pueblo.toString().padStart(4, '0')

    /** Con el número exacto, el punto pasa del tramo al poste. [alTerminar] recibe la nota que se muestra, o vacío. */
    fun elegirPoste(numero: String, alTerminar: (String) -> Unit) {
        val calle = calleElegida ?: return
        val n = numero.toIntOrNull() ?: return alTerminar("")
        viewModelScope.launch(ErrorReporter.handler) {
            val codigo = "%s%03d%03d".format(Locale.ROOT, clave(calle.entidad.pueblo), calle.entidad.calle, n)
            val h = PostesRed.de(getApplication(), codigo)
            if (calleElegida != calle) return@launch
            if (h?.exacto == true) _localizacion.value = _localizacion.value?.copy(latitud = h.poste.lat, longitud = h.poste.lng, delPoste = n, alPoste = n)
            alTerminar(if (h == null) "Ese poste no está en el mapa del ICE." else if (h.exacto) "" else "No está en el mapa del ICE. El más cercano es el ${h.poste.codigo.substring(3, 6).toInt()}.")
        }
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
            MarcadorCalle(tramo(calle), "$codigo\n$postes")
        }

    data class Localizacion(
        val direccion: String,
        val latitud: Double,
        val longitud: Double,
        val delPoste: Int,
        val alPoste: Int,
        val calleValor: Int,
        /** Los 12 dígitos cuando el punto es un medidor y no un poste. */
        val medidor: String = "",
        val numeroMedidor: String = "",
        val nise: String = "",
    )

    data class MarcadorCalle(
        val tramo: Tramo,
        val snippet: String,
    )

    sealed class Estado {
        object Cargando : Estado()
        object Exito : Estado()
        data class Error(val mensaje: String) : Estado()
    }
}
