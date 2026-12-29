package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.permisos
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ClienteHallado
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado
import com.Arasoftsolutions.tecniapp_ice.ui.averias.FichaServicio
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Proteccion
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Protecciones
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Reconectador
import com.Arasoftsolutions.tecniapp_ice.ui.averias.PueblosAverias
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Red
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ServicioRemoto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.aUi
import com.Arasoftsolutions.tecniapp_ice.ui.averias.agenciaQueVe
import com.Arasoftsolutions.tecniapp_ice.ui.averias.estadoEnMapa
import com.Arasoftsolutions.tecniapp_ice.ui.averias.localizacionEfectiva
import com.Arasoftsolutions.tecniapp_ice.ui.averias.shouldNotifyForAgency
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Poste
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PuntoMedidor
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Senas
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Tramo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.firebase.auth.FirebaseAuth
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Lo que la persona tiene elegido en el mapa. */
sealed interface Elegido {
    val punto: Coordenada
    data class DePoste(val l: String, override val punto: Coordenada, val exacto: Boolean = true) : Elegido
    data class DeMedidor(val l: String, override val punto: Coordenada, val numero: String = "", val nise: String = "", val direccion: String = "") : Elegido
    data class DeRed(val datos: Map<String, String>, override val punto: Coordenada) : Elegido
    data class DeCalle(val pueblo: String, val calle: String, val postes: List<Poste>, override val punto: Coordenada) : Elegido
    data class DeAveria(val id: String, override val punto: Coordenada) : Elegido
    data class DePunto(override val punto: Coordenada) : Elegido

    val localizacion: String get() = when (this) { is DePoste -> l; is DeMedidor -> l; is DeRed -> datos["l"].orEmpty(); else -> "" }
}

/** Lo que la pantalla hace una sola vez. */
sealed interface Paso {
    data class Ir(val punto: Coordenada, val zoom: Double) : Paso
    data class Encuadrar(val puntos: List<Coordenada>, val abajo: Int) : Paso
    data class Aviso(val texto: String) : Paso
    data class Clientes(val lista: List<ClienteHallado>) : Paso
    data class AbrirAveria(val averia: AveriaEntity) : Paso
}

/** Cambia al llegar red nueva; [version] fuerza el aviso aunque las listas pesen mucho para compararse. */
class RedALaVista(val version: Int = 0, val primaria: RedPrimaria = RedPrimaria(), val detalle: RedDetalle = RedDetalle(), val medidores: List<PuntoMedidor> = emptyList())
class AveriaEnMapa(val entidad: AveriaEntity, val estado: Estado, val titulo: String) { val punto = Coordenada(entidad.lat!!, entidad.lng!!) }
data class VistaMapa(val capas: Map<String, Boolean>, val estados: Set<Estado>)
data class FichaMapa(val direccion: String = "", val pueblo: String = "", val antes: Poste? = null, val despues: Poste? = null, val medidor: FichaMedidor = FichaMedidor(), val protege: Proteccion? = null)
/** Todo lo del medidor elegido: lo que da el servidor, el poste que lo alimenta y sus averías anteriores. */
data class FichaMedidor(val servicio: Red? = null, val pidiendo: Boolean = false, val sinServidor: Boolean = false, val alimentacion: List<Pair<String, String>> = emptyList(), val previas: List<AveriaEntity> = emptyList(), val cliente: String? = null)
sealed interface EnServicio {
    data object Sin : EnServicio
    data object Pidiendo : EnServicio
    data object Mal : EnServicio
    data class Lista(val servicios: List<Red>, val total: Int) : EnServicio
}

/** El mapa de todo. Mismo comportamiento que `PaginaMapa.tsx` en la web. */
class MapaViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = RoomRepository.getInstance(app)
    private val db = AppDatabase.getInstance(app)
    private val averiasRepo = AveriasRepository(db)
    private val uid = FirebaseAuth.getInstance().currentUser?.uid
    private val prefs = app.getSharedPreferences("mapa", Context.MODE_PRIVATE)

    private val _elegido = MutableStateFlow<Elegido?>(null)
    val elegido: StateFlow<Elegido?> = _elegido
    private val _ficha = MutableStateFlow(FichaMapa())
    val ficha: StateFlow<FichaMapa> = _ficha
    private val _enServicio = MutableStateFlow<EnServicio>(EnServicio.Sin)
    val enServicio: StateFlow<EnServicio> = _enServicio
    private val _red = MutableStateFlow(RedALaVista())
    val red: StateFlow<RedALaVista> = _red
    private val _calles = MutableStateFlow<List<Figura>>(emptyList())
    val callesDibujadas: StateFlow<List<Figura>> = _calles
    private val _averias = MutableStateFlow<List<AveriaEnMapa>>(emptyList())
    /** Todas las del turno, sin aplicar los estados elegidos. */
    val averias: StateFlow<List<AveriaEnMapa>> = _averias
    private val _vista = MutableStateFlow(leerVista())
    val vista: StateFlow<VistaMapa> = _vista
    private val _bajando = MutableStateFlow(0)
    val bajando: StateFlow<Int> = _bajando
    private val _ocupado = MutableStateFlow(false)
    val ocupado: StateFlow<Boolean> = _ocupado
    private val _usuario = MutableStateFlow<UserEntity?>(null)
    val registraAverias get() = _usuario.value.permisos().atiende && !_usuario.value.esperaAprobacion
    val esJefatura get() = Rol.esJefatura(_usuario.value?.rol)
    val reportaLamparas get() = esJefatura || _usuario.value.permisos().luminarias
    private val _pasos = Channel<Paso>(Channel.BUFFERED)
    val pasos = _pasos.receiveAsFlow()

    var pueblos: Map<String, String> = emptyMap(); private set
    private var calles: List<LocalizacionesEntity> = emptyList()
    private var todas: List<AveriaEntity> = emptyList()
    @Volatile private var donde = DondeBuscar()
    private var camara: Pair<Limites, Double>? = null
    /** La cámara ya se acomodó una vez: al volver a la pantalla queda donde estaba. */
    var acomodado = false

    init {
        viewModelScope.launch(ErrorReporter.handler) { circuitos = JornadaRepository.getInstance(app).circuitos() }
        viewModelScope.launch(ErrorReporter.handler) {
            combine(repo.observarTodosLosPueblos(), db.localizacionDao().observarTodas()) { p, c -> p to c }.collectLatest { (p, c) ->
                withContext(Dispatchers.Default) { pueblos = PueblosAverias.nombres(p); calles = c.filter { it.latitud != 0.0 && it.longitud != 0.0 } }
                rearmarBusqueda()
                camara?.let { dibujarCalles(it.first, it.second) }
            }
        }
        viewModelScope.launch(ErrorReporter.handler) {
            val u = uid?.let { repo.obtenerUsuario(it) }
            _usuario.value = u
            launch { bajarCalles(u) }
            val suya = agenciaQueVe(u)
            val corte = System.currentTimeMillis() - DOS_DIAS
            averiasRepo.observeParaInicio(corte).collectLatest { l ->
                todas = l
                _averias.value = withContext(Dispatchers.Default) {
                    l.filter { a -> (a.lat ?: 0.0) in 5.0..12.0 && (a.lng ?: 0.0) in -88.0..-82.0 && enElMapa(a, u, suya, corte) }.map { AveriaEnMapa(it, it.estadoEnMapa(), Lugar.titulo(it.aUi(), pueblos)) }
                }
                rearmarBusqueda()
            }
        }
    }

    private fun enElMapa(a: AveriaEntity, u: UserEntity?, suya: Set<String>, corte: Long): Boolean {
        val pasa = when (a.estadoEnMapa()) {
            Estado.ANULADA -> false
            // Cuenta cuándo se cerró, no cuándo empezó.
            Estado.RESUELTA -> (listOfNotNull(a.horaFinalMillis, a.atencionHoraFinalMillis, a.lastUpdated.takeIf { it > 0 }).maxOrNull() ?: a.fechaInicioMillis) >= corte
            else -> true
        }
        if (!pasa) return false
        // Las propias se ven siempre, aunque sean de otra agencia.
        if ((uid != null && a.tecnicoAsignadoUid == uid) || VehiculoPlacaUtils.mismaPlaca(a.vehiculoAsignado, u?.placaVehiculo)) return true
        return shouldNotifyForAgency(a, suya)
    }

    private suspend fun bajarCalles(u: UserEntity?) {
        val subregion = SubregionNormalizer.canonicalIdOrSelf(u?.subregion?.trim()?.ifEmpty { null } ?: u?.subregionNombre)?.ifBlank { null } ?: return
        try { repo.actualizarPueblosYCalles(subregion) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (calles.isEmpty()) ErrorReporter.registrar("mapa: calles", e) }
    }

    // ─── Qué mostrar ──

    private fun leerVista(): VistaMapa {
        val apagadas = prefs.getStringSet("sin_capas", null) ?: setOf("medidores")
        val estados = prefs.getStringSet("estados", null)?.mapNotNull { n -> Estado.entries.firstOrNull { it.name == n } }?.toSet() ?: setOf(Estado.PENDIENTE, Estado.ASIGNADA, Estado.EN_ATENCION)
        return VistaMapa(CAPAS.associateWith { it !in apagadas }, estados)
    }

    fun ver(v: VistaMapa) {
        _vista.value = v
        prefs.edit().putStringSet("sin_capas", v.capas.filterValues { !it }.keys.toSet()).putStringSet("estados", v.estados.map { it.name }.toSet()).apply()
        camara?.let { alMover(it.first, it.second) }
    }

    // ─── La red de lo que se ve ──

    private val claves = HashMap<Nivel, String>()
    private var medidoresJob: Job? = null
    private var callesJob: Job? = null

    fun alMover(l: Limites, zoom: Double) {
        camara = l to zoom
        for (n in Nivel.entries) traer(n, l, zoom)
        traerMedidores()
        dibujarCalles(l, zoom)
    }

    private fun traer(n: Nivel, l: Limites, zoom: Double) {
        if (zoom < n.desde) return
        val c = RedMapa.cuadrosEn(l, n)
        val k = c.sorted().joinToString()
        if (c.isEmpty() || claves[n] == k) return
        claves[n] = k
        viewModelScope.launch(ErrorReporter.handler) {
            _bajando.update { it + 1 }
            try {
                val app = getApplication<Application>()
                if (n == Nivel.LINEAS) {
                    val p = CuadrosRed.primaria(app, c)
                    if (claves[n] == k) _red.update { RedALaVista(it.version + 1, p, it.detalle, it.medidores) }
                } else {
                    val d = CuadrosRed.detalle(app, c)
                    if (claves[n] == k) { _red.update { RedALaVista(it.version + 1, it.primaria, d, it.medidores) }; traerMedidores() }
                }
            } finally { _bajando.update { it - 1 } }
        }
    }

    private fun traerMedidores() {
        val (l, zoom) = camara ?: return
        if (_vista.value.capas["medidores"] != true || zoom < RedMapa.ZOOM_DE_MEDIDORES) return
        medidoresJob?.cancel()
        medidoresJob = viewModelScope.launch(ErrorReporter.handler) {
            val cerca = _red.value.detalle.postes.filter { it["l"].isNotEmpty() && l.tiene(it.punto, RedMapa.MARGEN_DE_MEDIDORES) }.map { it["l"].take(4) }.distinct()
                .flatMap { PostesRed.medidoresDe(getApplication(), it) }.filter { l.tiene(Coordenada(it.lat, it.lng), RedMapa.MARGEN_DE_MEDIDORES) }
            _red.update { RedALaVista(it.version + 1, it.primaria, it.detalle, cerca) }
        }
    }

    private fun dibujarCalles(l: Limites, zoom: Double) {
        callesJob?.cancel()
        callesJob = viewModelScope.launch(ErrorReporter.handler) {
            _calles.value = if (_vista.value.capas["calles"] != true || zoom < 13) emptyList() else withContext(Dispatchers.Default) {
                val ver = calles.filter { l.tiene(Coordenada(it.latitud, it.longitud), 0.01) }.take(4000)
                fun color(c: Int) = COLORES[RedDeCalles.indiceDeColor(c, COLORES.size)]
                RedDeCalles.trazos(ver.map(::tramo)).map { Figura(mapOf("color" to color(it.calle)), it.puntos) } +
                    ver.distinctBy { it.pueblo to it.calle }.map { Figura(Coordenada(it.latitud, it.longitud), mapOf("color" to color(it.calle), "e" to "Calle ${it.calle}")) }
            }
        }
    }

    private fun tramo(e: LocalizacionesEntity) = Tramo(e.id, e.pueblo, e.calle, e.delPoste, Coordenada(e.latitud, e.longitud))
    private fun codigo(e: LocalizacionesEntity) = "%04d%03d%03d00".format(Locale.ROOT, e.pueblo, e.calle, e.delPoste)
    private fun calleCercana(p: Coordenada): Pair<LocalizacionesEntity, Double>? = calles.asSequence().filter { kotlin.math.abs(it.latitud - p.lat) < 0.05 && kotlin.math.abs(it.longitud - p.lng) < 0.05 }
        .map { it to RedDeCalles.metros(p, Coordenada(it.latitud, it.longitud)) }.minByOrNull { it.second }

    // ─── Elegir ──

    private var fichaJob: Job? = null
    private var medidorJob: Job? = null

    fun elegir(e: Elegido?, zoom: Double? = null) {
        _elegido.value = e
        _ficha.value = FichaMapa()
        _enServicio.value = EnServicio.Sin
        fichaJob?.cancel()
        medidorJob?.cancel()
        if (e == null) return
        if (zoom != null) dar(Paso.Ir(e.punto, zoom))
        fichaJob = viewModelScope.launch(ErrorReporter.handler) {
            val l = e.localizacion
            val direccion = when (e) {
                is Elegido.DeMedidor -> e.direccion
                is Elegido.DeCalle -> withContext(Dispatchers.Default) { Senas.porLocalizacion("${e.pueblo}${e.calle}001", calles) }
                else -> ""
            }.ifEmpty { withContext(Dispatchers.Default) { Senas.porLocalizacion(l, calles).ifEmpty { cercanas(e.punto).let { Senas.porPunto(e.punto.lat, e.punto.lng, it) } } } }
            val pueblo = pueblos[if (e is Elegido.DeCalle) e.pueblo else l.take(4)].orEmpty()
            _ficha.update { it.copy(direccion = direccion, pueblo = pueblo) }
            if (e is Elegido.DePoste && l.length >= 10) {
                val c = PostesRed.delPueblo(getApplication(), l.take(4)).filter { it.codigo.take(3) == l.substring(4, 7) }.sortedBy { it.codigo.padEnd(8, '0') }
                val i = c.indexOfFirst { it.codigo.padEnd(8, '0') == l.drop(4).padEnd(8, '0') }
                if (i >= 0) _ficha.update { it.copy(antes = c.getOrNull(i - 1), despues = c.getOrNull(i + 1)) }
            }
        }
        // Lo que protege a la línea o al poste elegido: el primer equipo antes de la subestación.
        val deRed = when (e) {
            is Elegido.DeRed -> e.datos.takeIf { it["que"] != "equipo" }
            is Elegido.DePoste -> _red.value.detalle.postes.firstOrNull { e.l.isNotEmpty() && it["l"] == e.l }?.datos
            else -> null
        }
        if (!deRed?.get("s").isNullOrBlank()) viewModelScope.launch(ErrorReporter.handler) {
            val p = Protecciones.de(getApplication(), deRed!!["ct"].orEmpty()).recloser(deRed["s"].orEmpty())
            if (_elegido.value == e) _ficha.update { it.copy(protege = p) }
        }
        if (e is Elegido.DeMedidor) medidorJob = viewModelScope.launch(ErrorReporter.handler) {
            val ficha = { cambio: (FichaMedidor) -> FichaMedidor -> _ficha.update { it.copy(medidor = cambio(it.medidor)) } }
            fun previas(nise: String) = todas.filter { Estado.fromLabel(it.estado) == Estado.RESUELTA && ((nise.isNotEmpty() && it.nise == nise) || doce(it.localizacionEfectiva()).take(10) == e.l.take(10)) }.sortedByDescending { it.fechaInicioMillis }
            ficha { it.copy(pidiendo = true, previas = previas(e.nise)) }
            val poste = FichaServicio.datosDelPoste(PostesRed.delPueblo(getApplication(), e.l.take(4)), e.l)?.filas.orEmpty()
            ficha { it.copy(alimentacion = poste) }
            // Sin señal queda lo del poste y la localización, que ya están en el teléfono.
            val r = remoto { ServicioRemoto.en(e.l) }
            val s = r?.servicios?.let { l -> l.firstOrNull { e.nise.isNotEmpty() && it.nise == e.nise } ?: l.firstOrNull { doce(it.l) == e.l } }
            ficha { it.copy(servicio = s, pidiendo = false, sinServidor = r == null, previas = previas(s?.nise ?: e.nise)) }
            if (s == null) return@launch
            _elegido.update { x -> if (x is Elegido.DeMedidor && x.l == e.l) x.copy(numero = s.m.ifEmpty { x.numero }, nise = s.nise.ifEmpty { x.nise }, direccion = s.d.ifEmpty { x.direccion }) else x }
            val red = listOf("Sector de la red" to s.s, Protecciones.fila(getApplication(), s.c, s.s)).filter { it.second.isNotEmpty() }
            ficha { it.copy(alimentacion = red + poste) }
        }
    }

    private fun cercanas(p: Coordenada) = calles.filter { kotlin.math.abs(it.latitud - p.lat) < 0.02 && kotlin.math.abs(it.longitud - p.lng) < 0.02 }
    private suspend fun <T> remoto(pedir: suspend () -> T): T? = try { pedir() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    fun elegirAveria(id: String) { _averias.value.firstOrNull { it.entidad.caseId == id }?.let { elegir(Elegido.DeAveria(id, it.punto)) } }
    fun elegirDeLaRed(d: Map<String, String>, p: Coordenada) = elegir(when (d["que"]) { "poste" -> Elegido.DePoste(d["l"].orEmpty(), p); "medidor" -> Elegido.DeMedidor(d["l"].orEmpty(), p); else -> Elegido.DeRed(d, p) })
    fun elegirVecino(p: Poste) { (_elegido.value as? Elegido.DePoste)?.let { elegir(dePoste(it.l.take(4), p), 18.0) } }
    fun elegirPosteDeCalle(p: Poste) { (_elegido.value as? Elegido.DeCalle)?.let { elegir(dePoste(it.pueblo, p), 18.0) } }
    private fun dePoste(pueblo: String, p: Poste, exacto: Boolean = true) = Elegido.DePoste(pueblo + p.codigo.take(6) + p.codigo.drop(6).ifEmpty { "00" }, Coordenada(p.lat, p.lng), exacto)

    fun tocarVacio(p: Coordenada) {
        if (_elegido.value != null) return elegir(null)
        val zoom = camara?.second ?: 0.0
        // Donde no hay red cargada, la calle registrada más cercana.
        val c = if (_red.value.detalle.postes.isEmpty() && zoom >= 13) calleCercana(p)?.takeIf { it.second < 150 }?.first else null
        if (c != null) elegir(Elegido.DePoste(codigo(c), Coordenada(c.latitud, c.longitud))) else if (zoom >= 15) elegir(Elegido.DePunto(p))
    }

    /** El nombre del cliente solo se pide al tocarlo. Devuelve si se pudo consultar. */
    suspend fun pedirCliente(nise: String): Boolean {
        val quien = remoto { ServicioRemoto.clienteDe(nise) } ?: return false
        if ((_elegido.value as? Elegido.DeMedidor)?.nise == nise) _ficha.update { it.copy(medidor = it.medidor.copy(cliente = quien)) }
        return true
    }

    /** Cómo se llama cada circuito. */
    var circuitos: Map<String, String> = emptyMap()
        private set

    fun pedirServicios() {
        val l = (_elegido.value as? Elegido.DePoste)?.l?.takeIf { it.length >= 10 } ?: return
        if (_enServicio.value == EnServicio.Pidiendo) return
        _enServicio.value = EnServicio.Pidiendo
        viewModelScope.launch(ErrorReporter.handler) {
            val r = remoto { ServicioRemoto.en(l.take(10)) }
            if ((_elegido.value as? Elegido.DePoste)?.l == l) _enServicio.value = r?.let { EnServicio.Lista(it.servicios, it.total) } ?: EnServicio.Mal
        }
    }

    fun elegirServicio(s: Red) = lanzar { irAlServicio(s, "") }

    // ─── Buscar ──

    private fun doce(l: String) = l.filter(Char::isDigit).let { if (it.isEmpty()) "" else it.padStart(12, '0') }
    private suspend fun rearmarBusqueda() {
        val (p, c, t) = Triple(pueblos, calles, todas)
        donde = withContext(Dispatchers.Default) {
            DondeBuscar(p, c.map { CalleDe(it.pueblo, it.calle, it.direccion) }, t.map { a ->
                AveriaDe(a.caseId, a.numero, Lugar.titulo(a.aUi(), p), listOf(a.numero, a.caseId, a.localizacionEfectiva(), a.direccion, a.cliente, a.nise, a.numeroMedidor).joinToString(" ") { it.orEmpty() })
            })
        }
    }

    /** Los reconectadores de los circuitos de la región, para buscarlos por nombre; se bajan una vez. */
    private var equipos: List<Reconectador>? = null
    private suspend fun reconectadores(): List<Reconectador> = equipos ?: coroutineScope {
        val c = circuitos.keys.toList()
        Protecciones.reconectadores(c.zip(c.map { async { Protecciones.de(getApplication(), it) } }.awaitAll()).toMap()).also { if (c.isNotEmpty()) equipos = it }
    }

    suspend fun sugerir(texto: String): List<Sugerencia> = withContext(Dispatchers.Default) {
        val q = camara?.first?.centro?.let(::calleCercana)?.takeIf { it.second < 5000 }?.first
        val pueblo = BuscarMapa.puebloEscrito(texto, donde.pueblos.keys)
        val medidores = if (pueblo.isEmpty()) null else PostesRed.medidoresDe(getApplication(), pueblo).map { it.localizacion }.ifEmpty { null }
        BuscarMapa.sugerir(texto, donde.let { DondeBuscar(it.pueblos, it.calles, it.averias, q?.pueblo?.toString()?.padStart(4, '0').orEmpty(), medidores, reconectadores()) })
    }

    fun recientes(): List<Sugerencia> = runCatching {
        val l = JSONArray(prefs.getString("recientes", "[]"))
        (0 until l.length()).map { l.getJSONArray(it) }.map { Sugerencia(QueSugiere.valueOf(it.getString(0)), it.getString(1), it.getString(2), it.getString(3)) }
    }.getOrDefault(emptyList())

    fun olvidarRecientes() = prefs.edit().remove("recientes").apply()

    private fun recordar(s: Sugerencia) {
        // El nombre de un cliente no se deja escrito en el teléfono.
        if (s.que == QueSugiere.CLIENTE) return
        val l = (listOf(s) + recientes().filterNot { it.que == s.que && it.valor == s.valor }).take(6)
        prefs.edit().putString("recientes", JSONArray(l.map { JSONArray(listOf(it.que.name, it.valor, it.titulo, it.nota)) }).toString()).apply()
    }

    fun buscar(s: Sugerencia) {
        recordar(s)
        lanzar {
            when (s.que) {
                QueSugiere.AVERIA -> todas.firstOrNull { it.caseId == s.valor }?.let { a ->
                    val m = _averias.value.firstOrNull { it.entidad.caseId == s.valor }
                    if (m != null) elegir(Elegido.DeAveria(a.caseId, m.punto), 17.0) else dar(Paso.AbrirAveria(a))
                } ?: avisar("Esa avería ya no está en el teléfono.")
                QueSugiere.POSTE -> if (!irAlPoste(s.valor)) avisar("Esa localización no está en el mapa del ICE. Revisa el pueblo y la calle.")
                QueSugiere.CALLE -> irALaCalle(s.valor)
                QueSugiere.PUEBLO -> {
                    val t = PostesRed.delPueblo(getApplication(), s.valor).map { Coordenada(it.lat, it.lng) }.ifEmpty { calles.filter { it.pueblo == s.valor.toInt() }.map { Coordenada(it.latitud, it.longitud) } }
                    if (t.isEmpty()) avisar("Ese pueblo no tiene coordenadas registradas.") else { elegir(null); dar(Paso.Encuadrar(t, 96)) }
                }
                QueSugiere.TRANSFORMADOR -> {
                    val p = CuadrosRed.transformador(getApplication(), s.valor)
                    if (p == null) avisar("Ese transformador no está en el mapa del ICE.") else {
                        val d = CuadrosRed.detalle(getApplication(), RedMapa.cuadrosEn(alrededor(p, 5.0), Nivel.DETALLE))
                        val f = d.trafos.firstOrNull { t -> t["n"].split('+').any { it.filter(Char::isDigit) == s.valor } }
                        elegir(Elegido.DeRed(f?.datos ?: mapOf("que" to "transformador", "n" to s.valor), p), 18.0)
                    }
                }
                QueSugiere.EQUIPO -> {
                    val (lat, lng) = s.valor.split(',').map { it.toDouble() }
                    val p = Coordenada(lat, lng)
                    val f = CuadrosRed.primaria(getApplication(), RedMapa.cuadrosEn(alrededor(p, 5.0), Nivel.LINEAS)).equipos
                        .filter { it["k"] == "R" }.minByOrNull { RedDeCalles.metros(it.punto, p) }?.takeIf { RedDeCalles.metros(it.punto, p) < 30 }
                    elegir(Elegido.DeRed(f?.datos ?: mapOf("que" to "equipo", "k" to "R", "n" to s.titulo.substringAfter(' ')), p), 17.5)
                }
                QueSugiere.SERVICIO -> irAlServicio(Red(l = s.valor), "")
                QueSugiere.MEDIDOR -> irAlServicio(ServicioRemoto.buscar(medidor = s.valor), "Ese medidor no está en el mapa del ICE.")
                QueSugiere.NISE -> irAlServicio(ServicioRemoto.buscar(nise = s.valor), "Ese NISE no está en el mapa del ICE.")
                QueSugiere.CLIENTE -> ServicioRemoto.buscarCliente(s.valor).lista.let { if (it.isEmpty()) avisar("No hay clientes con ese nombre.") else dar(Paso.Clientes(it)) }
            }
        }
    }

    fun irAlCliente(c: ClienteHallado) = lanzar { irAlServicio(Red(l = c.localizacion, m = c.medidor, nise = c.nise), "Ese cliente no tiene localización.") }

    /** «Ver en el mapa» desde un medidor. */
    fun abrirMedidor(l: String, medidor: String, nise: String, direccion: String) { acomodado = true; lanzar { irAlServicio(Red(l = l, m = medidor, nise = nise, d = direccion), "") } }

    /** Un poste por su localización: el exacto o, si no existe, el más cercano de la calle. */
    private suspend fun irAlPoste(l: String): Boolean {
        PostesRed.posteDe(PostesRed.delPueblo(getApplication(), l.take(4)), l)?.let { h -> elegir(dePoste(l.take(4), h.poste, h.exacto), 18.0); return true }
        // Sin red cargada en ese pueblo queda el catálogo de calles.
        val n = l.drop(7).take(3).toIntOrNull() ?: 0
        val t = calles.filter { it.pueblo == l.take(4).toInt() && it.calle == l.substring(4, 7).toInt() }
        val c = t.firstOrNull { n in it.delPoste..it.alPoste } ?: t.firstOrNull() ?: return false
        elegir(Elegido.DePoste(l, Coordenada(c.latitud, c.longitud), false), 17.0)
        return true
    }

    private suspend fun irALaCalle(codigo: String) {
        val pueblo = codigo.take(4)
        val calle = codigo.drop(4).take(3)
        val suyos = PostesRed.delPueblo(getApplication(), pueblo).filter { it.codigo.take(3) == calle }.sortedBy { it.codigo }
        val t = suyos.map { Coordenada(it.lat, it.lng) }.ifEmpty { calles.filter { it.pueblo == pueblo.toInt() && it.calle == calle.toInt() }.map { Coordenada(it.latitud, it.longitud) } }
        if (t.isEmpty()) return avisar("Esa calle no tiene coordenadas registradas.")
        elegir(Elegido.DeCalle(pueblo, calle, suyos, t[0]))
        dar(Paso.Encuadrar(t, 320))
    }

    private suspend fun irAlServicio(s: Red?, no: String) {
        val l = doce(s?.l.orEmpty())
        if (s == null || l.isEmpty()) return avisar(no)
        val m = PostesRed.medidoresDe(getApplication(), l.take(4)).firstOrNull { it.localizacion == l }?.let { Coordenada(it.lat, it.lng) }
            ?: PostesRed.de(getApplication(), l)?.poste?.let { Coordenada(it.lat, it.lng) }
        if (m != null) elegir(Elegido.DeMedidor(l, m, s.m, s.nise, s.d), 19.0)
        else if (!irAlPoste(l)) avisar("Ese servicio no tiene coordenadas en el mapa del ICE.")
    }

    private fun alrededor(p: Coordenada, m: Double) = Limites(p.lat - m / 111_000, p.lng - m / 109_000, p.lat + m / 111_000, p.lng + m / 109_000)

    /** El poste más cercano a la persona; sin red cargada, la localización registrada más cercana. */
    fun irAlMasCercano(u: Ubicado?) = lanzar {
        if (u == null) return@lanzar avisar(getApplication<Application>().getString(R.string.localizacion_toast_sin_ubicacion_mapa))
        val aqui = Coordenada(u.lat, u.lng)
        val p = CuadrosRed.detalle(getApplication(), RedMapa.cuadrosEn(alrededor(aqui, 300.0), Nivel.DETALLE)).postes.filter { it["l"].isNotEmpty() }.map { it to RedDeCalles.metros(aqui, it.punto) }.minByOrNull { it.second }
        if (p != null) {
            elegir(Elegido.DePoste(p.first["l"], p.first.punto), 18.5)
            return@lanzar avisar("El poste más cercano está a ${RedDeCalles.textoDistancia(p.second)}.")
        }
        val c = calleCercana(aqui)?.takeIf { it.second <= 5000 }
        if (c == null) { dar(Paso.Ir(aqui, 17.0)); return@lanzar avisar(getApplication<Application>().getString(R.string.localizacion_sin_cercanas)) }
        elegir(Elegido.DePoste(codigo(c.first), Coordenada(c.first.latitud, c.first.longitud)), 17.0)
        avisar("La localización más cercana está a ${RedDeCalles.textoDistancia(c.second)}.")
    }

    private fun dar(p: Paso) { _pasos.trySend(p) }
    private fun avisar(t: String) { if (t.isNotEmpty()) dar(Paso.Aviso(t)) }
    private fun lanzar(bloque: suspend () -> Unit) {
        viewModelScope.launch(ErrorReporter.handler) {
            _ocupado.value = true
            try { bloque() } catch (e: CancellationException) { throw e } catch (_: Exception) { avisar("No se pudo consultar. Revisa la conexión e intenta de nuevo.") } finally { _ocupado.value = false }
        }
    }

    /** Lo que se copia o se envía. Mismo texto que `mensajeDe` en la web. */
    fun mensaje(e: Elegido, nombre: String): String {
        val f = _ficha.value
        val p = e.punto
        val punto = String.format(Locale.US, "%.6f,%.6f", p.lat, p.lng)
        val enlace = "https://maps.google.com/?q=$punto"
        val l = e.localizacion
        if (l.length < 10) return listOf(nombre, f.direccion, punto.replace(",", ", "), enlace).filter { it.isNotEmpty() }.joinToString("\n")
        val m = e as? Elegido.DeMedidor
        return listOfNotNull("LOCALIZACIÓN ICE", "━━━━━━━━━━━━━━━━━━", "Pueblo: ${f.pueblo}", "Calle: ${f.direccion}", "Poste: ${l.substring(7, 10)}", "Código: ${ReglasRotulo.codigo(l)}",
            m?.numero?.ifEmpty { null }?.let { "Medidor: $it" }, m?.nise?.ifEmpty { null }?.let { "NISE: $it" }, "", "Coordenadas:", "   ${punto.replace(",", " , ")}", "", "Google Maps:", enlace).joinToString("\n")
    }

    companion object {
        private const val DOS_DIAS = 2 * 86_400_000L
        val CAPAS = listOf("primaria", "secundaria", "postes", "trafos", "protecciones", "alumbrado", "medidores", "calles")
        /** Los de `calle_1`…`calle_8`: el estilo del mapa los necesita escritos. */
        private val COLORES = listOf("#005DAA", "#B3261E", "#1C6B34", "#8A3FFC", "#C2410C", "#007A87", "#A21C6B", "#5B6B00")
    }
}
