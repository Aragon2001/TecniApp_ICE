package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AgenciaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.RegionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.SubregionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.FirebaseSyncManager
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaEquipo
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.paraBuscar
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Catalogos(val regiones: List<RegionEntity> = emptyList(), val subregiones: List<SubregionesEntity> = emptyList(), val agencias: List<AgenciaEntity> = emptyList())
data class EstadoPersonal(
    val cargando: Boolean = true, val error: String? = null, val yo: UserEntity? = null, val personas: List<Persona> = emptyList(), val catalogos: Catalogos = Catalogos(),
    val busca: String = "", val rol: String = "", val ver: String = ACTIVOS, val mios: Boolean = false,
    val motivos: Map<String, List<String>> = emptyMap(), val camiones: List<Camion> = emptyList(),
    val solicitudes: List<Solicitud> = emptyList()
) {
    private val filtradas: List<Persona> get() = busca.paraBuscar().split(' ').filter { it.isNotBlank() }.let { palabras ->
        personas.filter { p ->
            (rol.isEmpty() || p.rol.clave == rol) && (!mios || p["supervisor_uid"] == yo?.uid) &&
                "${p.nombre} ${p["cedula"]} ${p["placaVehiculo"]} ${p["agencia"]} ${p["email"]}".paraBuscar().let { t -> palabras.all { it in t } }
        }
    }
    val visibles get() = filtradas.filter { if (ver == REVISAR) it.uid in motivos else it.activo == (ver == ACTIVOS) }
    val porRevisar get() = filtradas.count { it.uid in motivos }
    val camionesVistos get() = if (rol.isNotEmpty() || mios) emptyList() else busca.paraBuscar().let { q -> camiones.filter { q in "${it.placa} ${it.agencia}".paraBuscar() } }
    val cuantos get() = filtradas.partition { it.activo }.let { it.first.size to it.second.size }
    fun administra(p: Persona) = yo != null && p.uid != yo.uid && Rol.administra(yo.lugar(), p.lugar)

    companion object { const val ACTIVOS = "activos"; const val SUSPENDIDOS = "suspendidos"; const val REVISAR = "revisar" }
}

class PersonalViewModel(app: Application) : AndroidViewModel(app) {
    private val _estado = MutableStateFlow(EstadoPersonal())
    val estado: StateFlow<EstadoPersonal> = _estado

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            val repo = RoomRepository.getInstance(app)
            val yo = FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) }
            _estado.update { it.copy(yo = yo, catalogos = Catalogos(repo.observarRegiones().first(), repo.observarSubregiones().first(), repo.observarAgenciasCatalogo().first())) }
            cargar()
        }
    }

    fun filtrar(cambio: EstadoPersonal.() -> EstadoPersonal) = _estado.update { it.cambio() }

    fun recargar() { viewModelScope.launch(ErrorReporter.handler) { cargar() } }

    private suspend fun cargar() {
        val yo = _estado.value.yo ?: return _estado.update { it.copy(cargando = false) }
        _estado.update { it.copy(cargando = true, error = null) }
        try {
            val l = PersonalRemoto.lista(yo)
            val porResolver = runCatching { PersonalRemoto.solicitudes(yo) }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
            val sub = yo.lugar().subregion.orEmpty()
            // Sin la flota se revisa solo a las personas.
            val flota = runCatching { vehiculos(sub).map { Camion(it.first, it.second) } }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
            _estado.update { it.copy(cargando = false, personas = l, solicitudes = porResolver, motivos = Asignaciones.personas(l, flota, Rol.claveSubregion(sub)), camiones = if (l.isEmpty()) emptyList() else Asignaciones.camiones(flota, l)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("personal", e)
            _estado.update { it.copy(cargando = false, error = e.message?.takeIf { _ -> e is IllegalStateException } ?: "Revisa la conexión e intenta de nuevo.") }
        }
    }

    fun persona(uid: String) = _estado.value.personas.firstOrNull { it.uid == uid }

    /** Placas de esa subregión; la del teléfono puede ser otra. */
    suspend fun vehiculos(subregion: String): List<Pair<String, String>> {
        val canonica = SubregionNormalizer.canonicalIdOrSelf(subregion) ?: return emptyList()
        val mia = Rol.claveSubregion(_estado.value.yo?.lugar()?.subregion) == Rol.claveSubregion(subregion)
        val locales = if (mia) RoomRepository.getInstance(getApplication()).observarVehiculosCatalogo().first() else emptyList()
        return locales.ifEmpty { FirebaseSyncManager(getApplication()).obtenerVehiculosPorSubregion(canonica) }.map { it.placaRaw to it.agencia }.distinctBy { it.first }.sortedBy { it.first }
    }

    /** Casos que tiene en curso y los que resolvió desde [desde], según lo que hay en el teléfono. */
    suspend fun casos(p: Persona, desde: Long): Pair<List<AveriaEntity>, Int> {
        val todas = AppDatabase.getInstance(getApplication()).averiaDao().observeParaInicio(desde).first()
        val suyas = todas.filter { a ->
            a.tecnicoAsignadoUid == p.uid || (p["placaVehiculo"].isNotEmpty() && VehiculoPlacaUtils.mismaPlaca(a.vehiculoAsignado, p["placaVehiculo"]))
        }
        return suyas.filter { it.estado.startsWith("Asignada", true) || it.estado.startsWith("En atenc", true) } to
            suyas.count { it.estado.startsWith("Resuelta", true) && it.fechaInicioMillis >= desde }
    }

    suspend fun planillas(p: Persona): Pair<List<PlanillaEquipo>, ParametrosJornada> = JornadaRepository.getInstance(getApplication()).let { repo ->
        val hoy = JornadaRepository.hoy()
        repo.dePersona(Rol.claveSubregion(p.subregion), p.uid, hoy.minusDays(30), hoy) to repo.parametros()
    }

    suspend fun cambiar(accion: String, uid: String) { PersonalRemoto.administrar(mapOf("accion" to accion, "uid" to uid)); cargar() }
    suspend fun resolver(s: Solicitud, aprobar: Boolean, nota: String = "") { PersonalRemoto.resolver(s.uid, aprobar, nota); cargar() }
    suspend fun quitarAsignacion(cedula: String) { PersonalRemoto.administrar(mapOf("accion" to "desasignar", "datos" to mapOf("cedula" to cedula))); cargar() }

    /** Sin correo no se crea cuenta: queda su agencia y camión, y los recibe al registrarse con esa cédula. */
    suspend fun guardar(uid: String?, d: Map<String, String>, sinCuenta: Boolean): Map<*, *> = PersonalRemoto.administrar(
        if (sinCuenta) mapOf("accion" to "asignar", "datos" to d - "email" + ("nombre" to listOf("nombre", "primer_apellido", "segundo_apellido").map { d[it].orEmpty().trim() }.filter { it.isNotEmpty() }.joinToString(" ")))
        else if (uid != null) mapOf("accion" to "editar", "uid" to uid, "datos" to d - "email") else mapOf("accion" to "crear", "email" to d["email"].orEmpty().trim(), "nombre" to d["nombre"].orEmpty().trim(), "datos" to d - "email")
    ).also { cargar() }
}
