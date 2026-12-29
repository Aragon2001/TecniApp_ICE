package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.permisos
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.MaterialEntrega
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.Descargos
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MaterialEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicoAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.LamparasCambiadas
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [camion]: nulo para toda la agencia. */
data class FiltroLuminarias(val busca: String = "", val camion: Int? = null, val antiguas: Boolean = false, val reparadas: Boolean = false, val ruta: Map<Long, Parada>? = null)

data class EstadoLuminarias(
    val cargando: Boolean = true, val agencia: String = "", val uid: String = "", val yo: QuienLuminaria = QuienLuminaria("", "", false, null),
    val vehiculos: List<VehiculosEntity> = emptyList(), val todos: List<VehiculosEntity> = emptyList(), val pueblos: Map<Int, String> = emptyMap(),
    val tecnicos: List<TecnicoAtencion> = emptyList(), val materiales: List<MaterialEntity> = emptyList(), val lista: List<Luminaria> = emptyList(), val filtro: FiltroLuminarias = FiltroLuminarias()
) {
    fun placa(vehiculo: Int): String = todos.firstOrNull { it.id == vehiculo }?.let { it.placaRaw.ifBlank { it.placa.toString() } }.orEmpty()
    fun pueblo(localizacion: String): String = ReglasLuminaria.localizacion(localizacion).take(4).toIntOrNull()?.let { pueblos[it] }.orEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
class LuminariasViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = RoomRepository.getInstance(app)
    private val filtro = MutableStateFlow(FiltroLuminarias())
    private val _estado = MutableStateFlow(EstadoLuminarias())
    val estado: StateFlow<EstadoLuminarias> = _estado
    private var camionElegido = false

    init {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        viewModelScope.launch(ErrorReporter.handler) {
            val personas = combine(uid?.let(repo::observarUsuario) ?: flowOf(null), repo.observarVehiculosCatalogo()) { u, v -> u to v }
            val catalogos = combine(repo.observarTecnicos(), repo.observarMateriales(), repo.observarTodosLosPueblos()) { t, m, p ->
                Triple(t.map { TecnicoAtencion(cedula = it.cedula, nombre = it.nombre) }, m, p.associate { it.id to it.nombre })
            }
            combine(personas, catalogos, repo.observarReparaciones(), filtro) { (usuario, vehiculos), (tecnicos, materiales, pueblos), todas, f ->
                val agencia = usuario?.agencia?.trim().orEmpty()
                val mio = usuario?.placaVehiculo?.let { p -> vehiculos.firstOrNull { VehiculoPlacaUtils.mismaPlaca(it.placaRaw.ifBlank { it.placa.toString() }, p) } }
                val yo = QuienLuminaria(
                    listOfNotNull(usuario?.nombre?.trim(), usuario?.apellidosCompletos?.trim()).filter { it.isNotEmpty() }.joinToString(" "),
                    usuario?.cedula?.trim().orEmpty(), Rol.esJefatura(usuario?.rol), mio?.id, usuario.permisos().luminarias && !usuario.esperaAprobacion
                )
                // El técnico empieza por su camión y puede ver toda la agencia.
                if (!camionElegido && usuario != null) {
                    camionElegido = true
                    if (!yo.esJefatura && yo.vehiculo != null) filtro.value = f.copy(camion = yo.vehiculo)
                }
                val clave = ReglasLuminaria.normalizar(agencia)
                val deAgencia = vehiculos.filter { ReglasLuminaria.normalizar(it.agencia) == clave }
                val ids = deAgencia.mapTo(HashSet()) { it.id }
                // Las guardadas por versiones anteriores no traen la agencia: se reconocen por el camión.
                val suyas = todas.filter { clave.isEmpty() || (if (it.agencia.isBlank()) it.vehiculoId in ids || vehiculos.none { v -> v.id == it.vehiculoId } else ReglasLuminaria.normalizar(it.agencia) == clave) }
                EstadoLuminarias(false, agencia, uid.orEmpty(), yo, deAgencia.sortedBy { it.placa }, vehiculos, pueblos, tecnicos, materiales, suyas.map(ReglasLuminaria::leida), f)
            }.collect { _estado.value = it }
        }
    }

    fun filtrar(cambio: (FiltroLuminarias) -> FiltroLuminarias) = filtro.update(cambio)

    fun nueva(): Luminaria = System.currentTimeMillis().let { ahora ->
        val e = estado.value
        Luminaria(id = RoomRepository.nuevoIdLuminaria(ahora), vehiculoId = if (e.yo.esJefatura) 0 else e.yo.vehiculo ?: 0, localizacion = "", estado = "PENDIENTE", fechaRegistro = ahora, fechaCarga = ahora, cantidad = 1, creadoPor = e.yo.nombre, creadoPorUid = e.uid)
    }

    /** Ordena lo pendiente para recorrer menos camino. Devuelve cuántas se pudieron ubicar. */
    suspend fun armarRuta(desde: Coordenada): Int {
        val e = estado.value
        val pendientes = ReglasLuminaria.filtrar(e.lista, e.filtro.busca, e.filtro.camion, false).first
        val puntos = pendientes.mapNotNull { l -> PostesRed.de(getApplication(), ReglasLuminaria.localizacion(l.localizacion))?.poste?.let { l.id to Coordenada(it.lat, it.lng) } }
        val orden = withContext(Dispatchers.Default) { ReglasLuminaria.ordenarRuta(desde, puntos) }
        var antes = desde
        val ruta = orden.mapIndexed { i, (id, p) -> (id to Parada(i, RedDeCalles.metros(antes, p), p)).also { antes = p } }.toMap()
        if (ruta.isNotEmpty()) filtrar { it.copy(ruta = ruta) }
        return ruta.size
    }

    suspend fun anotarLampara(l: Luminaria, quitada: String, cuantas: Int) = LamparasCambiadas.anotar(getApplication(), ReglasLuminaria.localizacion(l.localizacion), l.id, l.instalada, quitada, cuantas)

    suspend fun guardar(lista: List<Luminaria>, antes: Luminaria? = null) {
        repo.guardarLuminarias(estado.value.agencia, lista, antes)
        val l = lista.singleOrNull()?.takeIf { it.reparada } ?: return
        val yo = JornadaRepository.getInstance(getApplication()).trabajador() ?: return
        suspend fun placa(id: Int?) = id?.takeIf { it != 0 }?.let { repo.placaDeVehiculo(it) }
        fun gastado(x: Luminaria?) = LuminariaMaterialSerializer.fromJson(x?.materialesJson).map { MaterialEntrega(it.codigo, it.descripcion, it.cantidad.toDouble()) }
        Descargos.avisarGasto(getApplication(), yo, "LU_${l.id}", l.localizacion, placa(antes?.vehiculoId) to gastado(antes), placa(l.vehiculoId) to gastado(l))
    }
    suspend fun eliminar(l: Luminaria) = repo.eliminarLuminaria(estado.value.agencia, l)
}
