package com.Arasoftsolutions.tecniapp_ice.ui.zonas

import android.app.Application
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AgenciaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.RegionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentListaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Emergencia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Zona
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ZonasAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.common.ListaDePiezas
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoElegir
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.buscarEn
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.corta
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirHora
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.hora
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** [agencias]: cuántos servicios tiene ahí cada agencia. */
data class PuebloRed(val codigo: String, val nombre: String, val agencias: Map<String, Int> = emptyMap()) {
    val principal: String? get() = agencias.maxByOrNull { it.value }?.key
    val visible: String get() = nombre.ifBlank { "Pueblo $codigo" }
}
data class EstadoZonas(
    val cargando: Boolean = true, val agencia: String = "", val agencias: List<String> = emptyList(), val zona: Zona = Zona(""),
    val pueblos: List<PuebloRed> = emptyList(), val guardando: Int = 0, val mensaje: String? = null, val regiones: List<String> = emptyList(), val region: String = ""
) {
    private val propia: String get() = ReglasZona.etiqueta(agencia)
    /** Los que atiende, por nombre. */
    val atiende: List<PuebloRed> get() = pueblos.associateBy { it.codigo }.let { m -> zona.pueblos.keys.map { m[it] ?: PuebloRed(it, "") } }.sortedBy { ReglasZona.etiqueta(it.visible) }
    val suyos: List<PuebloRed> get() = pueblos.filter { it.principal == propia && it.codigo !in zona.pueblos }
}

class ZonasViewModel(app: Application) : AndroidViewModel(app) {
    private val _estado = MutableStateFlow(EstadoZonas())
    val estado: StateFlow<EstadoZonas> = _estado
    private val repo = RoomRepository.getInstance(app)
    private val turno = Mutex()
    private var usuario: UserEntity? = null
    private var regiones: List<RegionEntity> = emptyList()
    private var catalogo: List<AgenciaEntity> = emptyList()

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            usuario = FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) }
            regiones = repo.observarRegiones().first()
            catalogo = repo.observarAgenciasCatalogo().first()
            try { ZonasAtencion.actualizar() } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("zonas", e) }
            val mia = ReglasZona.region(usuario?.lugar()?.region)
            // Solo administración configura agencias de otras regiones.
            if (Rol.esAdministrador(usuario?.rol)) _estado.update { it.copy(regiones = (regiones.map { r -> ReglasZona.region(r.nombre) } + mia).filter { r -> r.isNotEmpty() }.distinct().sorted()) }
            cargarRegion(mia)
        }
    }

    fun elegirRegion(region: String) { viewModelScope.launch(ErrorReporter.handler) { cargarRegion(region) } }

    private suspend fun cargarRegion(region: String) {
        _estado.update { it.copy(cargando = true, region = region) }
        val claves = regiones.filter { ReglasZona.region(it.nombre) == region }.map { ReglasZona.etiqueta(it.id) }
        val suya = usuario?.agencia?.trim().orEmpty().takeIf { ReglasZona.region(usuario?.lugar()?.region) == region }.orEmpty()
        val nombres = (catalogo.filter { a -> a.regionId.isNullOrBlank() || ReglasZona.etiqueta(a.regionId) in claves || ReglasZona.region(a.regionId) == region }.map { it.nombre } + suya)
            .filter { it.isNotBlank() }.distinct().sorted()
        val m = leer("pueblos/${ReglasZona.etiqueta(region)}").associateByTo(LinkedHashMap()) { it.codigo }
        repo.observarTodosLosPueblos().first().forEach { p ->
            val c = p.id.toString().padStart(4, '0')
            m[c] = PuebloRed(c, p.nombre.ifBlank { m[c]?.nombre.orEmpty() }, m[c]?.agencias.orEmpty())
        }
        _estado.update { it.copy(agencias = nombres, pueblos = m.values.toList()) }
        elegir(suya.ifEmpty { nombres.firstOrNull().orEmpty() })
    }

    private suspend fun leer(ruta: String): List<PuebloRed> = try {
        FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/").getReference(ruta).get().awaitRtdb(20_000L).children.map { n ->
            PuebloRed(n.key.orEmpty(), n.child("nombre").value?.toString().orEmpty(), n.child("agencias").children.associate { it.key.orEmpty() to ((it.value as? Number)?.toInt() ?: 0) })
        }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("pueblos", e); emptyList() }

    fun elegir(agencia: String) = _estado.update { it.copy(cargando = false, agencia = agencia, zona = guardada(agencia)) }
    private fun guardada(agencia: String) = ZonasAtencion.zonas.value[ReglasZona.etiqueta(agencia)] ?: Zona(agencia)

    fun horas(dia: Int, noche: Int) { if (dia == noche) _estado.update { it.copy(mensaje = "El día y la noche no pueden empezar a la misma hora.") } else guardar { copy(diaDesde = dia, nocheDesde = noche) } }
    fun poner(codigo: String, turno: String) = guardar { copy(pueblos = if (turno.isEmpty()) pueblos - codigo else pueblos + (codigo to turno)) }
    fun agregarSuyos() = _estado.value.suyos.associate { it.codigo to "A" }.let { nuevos -> guardar { copy(pueblos = nuevos + pueblos) } }
    /** Abre o termina el permiso de emergencia. Lanza la excepción: la hoja que lo pide muestra por qué no se pudo. */
    suspend fun emergencia(e: Emergencia?) {
        val yo = usuario ?: return
        val agencia = _estado.value.agencia
        turno.withLock { ZonasAtencion.guardarEmergencia(agencia, e, yo.uid, listOfNotNull(yo.nombre, yo.apellidosCompletos).joinToString(" ").trim()) }
        _estado.update { if (it.agencia == agencia) it.copy(zona = it.zona.copy(emergencia = guardada(agencia).emergencia), mensaje = if (e == null) "Permiso terminado" else "Permiso de emergencia abierto") else it }
    }
    fun terminarEmergencia() { viewModelScope.launch(ErrorReporter.handler) {
        try { emergencia(null) } catch (x: CancellationException) { throw x } catch (x: Exception) { ErrorReporter.registrar("emergencia", x); _estado.update { it.copy(mensaje = "No se pudo guardar. Revisa la conexión e intenta de nuevo.") } }
    } }
    fun mensajeVisto() = _estado.update { it.copy(mensaje = null) }

    /** Cada cambio se guarda solo, uno detrás de otro. Si el servidor no lo acepta, se vuelve a lo que tenía. */
    private fun guardar(cambio: Zona.() -> Zona) {
        val e = _estado.value
        val yo = usuario ?: return
        if (e.agencia.isBlank()) return
        val z = e.zona.cambio().copy(nombre = e.agencia)
        if (z == e.zona) return
        _estado.update { it.copy(zona = z, guardando = it.guardando + 1) }
        viewModelScope.launch(ErrorReporter.handler) {
            var falla: String? = null
            try {
                turno.withLock { ZonasAtencion.guardar(z, yo.uid, listOfNotNull(yo.nombre, yo.apellidosCompletos).joinToString(" ").trim()) }
            } catch (x: CancellationException) { throw x } catch (x: Exception) {
                ErrorReporter.registrar("guardar zona", x)
                falla = if (x.message.orEmpty().contains("permission", true)) "El servidor no reconoce tu cuenta como jefatura. Los permisos se actualizan cada noche a las 2:00 a. m."
                else "No se pudo guardar. Revisa la conexión e intenta de nuevo."
            }
            _estado.update { s ->
                val quedan = s.guardando - 1
                val misma = s.agencia == e.agencia
                s.copy(guardando = quedan, mensaje = falla ?: s.mensaje, zona = if (misma && (falla != null || quedan == 0)) guardada(e.agencia) else s.zona)
            }
        }
    }
}

/** Pueblos que atiende cada agencia. Cada cambio se guarda solo y vale para toda la agencia. Igual que `Zonas.tsx` en la web. */
class ZonasFragment : Fragment(R.layout.fragment_lista) {
    private val vm: ZonasViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentListaBinding.bind(view)
        fun caja() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val arriba = caja()
        val agencia = caja()
        val emergencia = caja()
        val resumen = caja()
        val agregar = caja()
        val horario = caja()
        arriba.texto(getString(R.string.zonas_detalle), tenue = true)
        listOf(agencia, emergencia, resumen, agregar, horario).forEach(arriba::addView)
        val filas = ListaDePiezas<Pair<PuebloRed, String>>(arriba, { it.first.codigo }) { (p, t) -> fila(p.visible, "${turnoTexto(t)} · ${p.codigo}") { cambiar(p, t) } }
        b.lista.adapter = filas
        b.lista.itemAnimator = null
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.estado.collect { e ->
                    b.progreso.isInvisible = !e.cargando && e.guardando == 0
                    agencia.siCambia(listOf(e.regiones, e.region, e.agencias, e.agencia)) {
                        if (e.regiones.size > 1) lista("Región", e.regiones.map { it to it }, e.region) { vm.elegirRegion(it) }
                        if (e.agencias.isNotEmpty()) lista("Agencia", e.agencias.map { it to it }, e.agencia) { vm.elegir(it) }
                    }
                    val hay = !e.cargando && e.agencia.isNotBlank()
                    val n = e.zona.pueblos.size
                    val permiso = ReglasZona.enEmergencia(e.zona, System.currentTimeMillis())
                    emergencia.siCambia(listOf(hay, e.agencia, permiso, e.pueblos.size)) {
                        if (!hay) return@siCambia
                        if (permiso != null) {
                            val cubre = e.agencias.filter { ReglasZona.etiqueta(it) in permiso.agencias } + permiso.pueblos.map { c -> e.pueblos.firstOrNull { it.codigo == c }?.visible ?: "Pueblo $c" }
                            aviso("Permiso de emergencia abierto.", "${permiso.motivo}. ${e.agencia} atiende también ${cubre.joinToString(", ")}, hasta el ${permiso.hasta.diaCr().corta()}, ${permiso.hasta.hora()}." + if (permiso.por.isEmpty()) "" else " Lo abrió ${permiso.por}.")
                            boton("Terminar ahora") {
                                MaterialAlertDialogBuilder(requireContext()).setTitle("Terminar el permiso").setMessage("${e.agencia} vuelve a ver solo sus pueblos. Lo que ya está en atención se puede terminar.")
                                    .setNegativeButton("Volver", null).setPositiveButton("Terminar") { _, _ -> vm.terminarEmergencia() }.show()
                            }
                        } else tarjeta("Emergencia o catástrofe") {
                            texto("Permite atender por unas horas averías de otra zona.", tenue = true)
                            boton("Abrir permiso") { if (childFragmentManager.findFragmentByTag("emergencia") == null) EmergenciaSheet().show(childFragmentManager, "emergencia") }
                        }
                    }
                    resumen.siCambia(listOf(hay, e.agencia, n, e.guardando > 0, e.zona.actualizada)) {
                        if (!hay) return@siCambia
                        texto(if (n == 0) "${e.agencia} atiende lo que le asigna el ICE" else "${e.agencia} atiende ${if (n == 1) "un pueblo" else "$n pueblos"}", R.style.TextAppearance_Tecni_TitleLarge)
                        texto(
                            if (e.guardando > 0) "Guardando…" else if (e.zona.actualizada == 0L) "Sin cambios todavía"
                            else "Guardado el ${e.zona.actualizada.diaCr().corta()}, ${e.zona.actualizada.hora()}" + if (e.zona.por.isEmpty()) "" else ", por ${e.zona.por}", tenue = true
                        )
                    }
                    agregar.siCambia(listOf(hay, e.agencia, e.zona.pueblos.keys, e.pueblos.size)) {
                        if (!hay) return@siCambia
                        val (_, campo) = buscador("Agregar un pueblo", "")
                        campo.buscarEn(e.pueblos.filter { it.codigo !in e.zona.pueblos }.sortedBy { ReglasZona.etiqueta(it.visible) }, { "${it.visible} · ${it.codigo}" }) { vm.poner(it.codigo, "A") }
                        val faltan = e.suyos.size
                        if (faltan > 0) boton(if (n > 0) "Agregar los $faltan que faltan de ${e.agencia}" else "Agregar los $faltan pueblos de ${e.agencia}", R.drawable.ic_add) { vm.agregarSuyos() }
                    }
                    // El horario solo cuenta si algún pueblo se atiende de día o de noche.
                    val conTurno = e.zona.pueblos.values.any { it != "A" }
                    horario.siCambia(listOf(conTurno, e.zona.diaDesde, e.zona.nocheDesde)) {
                        if (!conTurno) return@siCambia
                        campoElegir("El día empieza", horaTexto(e.zona.diaDesde)) { elegirHora(e.zona.diaDesde, "El día empieza") { h -> vm.horas(h, vm.estado.value.zona.nocheDesde) } }
                        campoElegir("La noche empieza", horaTexto(e.zona.nocheDesde)) { elegirHora(e.zona.nocheDesde, "La noche empieza") { h -> vm.horas(vm.estado.value.zona.diaDesde, h) } }
                    }
                    horario.isVisible = conTurno
                    filas.poner(if (hay) e.atiende.map { it to e.zona.pueblos[it.codigo].orEmpty() } else emptyList())
                    e.mensaje?.let { vm.mensajeVisto(); Snackbar.make(b.root, it, Snackbar.LENGTH_LONG).show() }
                }
            }
        }
    }

    private fun turnoTexto(t: String) = when (t) { "D" -> "Solo de día"; "N" -> "Solo de noche"; else -> "Siempre" }

    private fun cambiar(p: PuebloRed, actual: String) {
        val turnos = listOf("A", "D", "N")
        MaterialAlertDialogBuilder(requireContext()).setTitle(p.visible)
            .setSingleChoiceItems(turnos.map(::turnoTexto).toTypedArray(), turnos.indexOf(actual)) { dialogo, i -> vm.poner(p.codigo, turnos[i]); dialogo.dismiss() }
            .setNeutralButton("Quitar pueblo") { _, _ -> vm.poner(p.codigo, "") }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Se rehace solo cuando cambia algo que muestra, para no perder lo que se escribe. */
    private fun LinearLayout.siCambia(muestra: Any, pintar: LinearLayout.() -> Unit) {
        if (tag == muestra) return
        tag = muestra
        removeAllViews()
        pintar()
    }
}
