package com.Arasoftsolutions.tecniapp_ice.ui.zonas

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentZonasBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemZonaPuebloBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Zona
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ZonasAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoElegir
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirHora
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [agencias]: cuántos servicios tiene ahí cada agencia. */
data class PuebloRed(val codigo: String, val nombre: String, val agencias: Map<String, Int> = emptyMap()) {
    val principal: String? get() = agencias.maxByOrNull { it.value }?.key
}
data class EstadoZonas(
    val cargando: Boolean = true, val agencia: String = "", val agencias: List<String> = emptyList(), val zona: Zona = Zona(""), val previa: Zona? = null,
    val pueblos: List<PuebloRed> = emptyList(), val busca: String = "", val guardando: Boolean = false, val mensaje: String? = null, val nombres: Map<String, String> = emptyMap()
) {
    val propia: String get() = ReglasZona.etiqueta(agencia)
    val suyos: List<PuebloRed> get() = pueblos.filter { it.principal == propia }
    val visibles: List<PuebloRed> get() = ReglasZona.etiqueta(busca).let { q -> if (q.isEmpty()) pueblos else pueblos.filter { q in it.codigo || q in ReglasZona.etiqueta(it.nombre) } }
}

class ZonasViewModel(app: Application) : AndroidViewModel(app) {
    private val _estado = MutableStateFlow(EstadoZonas())
    val estado: StateFlow<EstadoZonas> = _estado
    private var base: List<PuebloRed> = emptyList()
    private var usuario: UserEntity? = null

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            val repo = RoomRepository.getInstance(app)
            usuario = FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) }
            val region = ReglasZona.region(usuario?.region)
            val suya = usuario?.agencia?.trim().orEmpty()
            val regiones = repo.observarRegiones().first().filter { ReglasZona.region(it.nombre) == region }.map { ReglasZona.etiqueta(it.id) }
            val catalogo = repo.observarAgenciasCatalogo().first()
            val deRegion = catalogo.filter { a -> a.regionId.isNullOrBlank() || ReglasZona.etiqueta(a.regionId) in regiones || ReglasZona.region(a.regionId) == region }.map { it.nombre }
            val red = leer("pueblos/${ReglasZona.etiqueta(region)}")
            try { ZonasAtencion.actualizar() } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("zonas", e) }
            val m = red.associateByTo(LinkedHashMap()) { it.codigo }
            repo.observarTodosLosPueblos().first().forEach { p ->
                val c = p.id.toString().padStart(4, '0')
                m[c] = PuebloRed(c, p.nombre.ifBlank { m[c]?.nombre.orEmpty() }, m[c]?.agencias.orEmpty())
            }
            base = m.values.toList()
            _estado.update { it.copy(agencias = (deRegion + suya).filter { a -> a.isNotBlank() }.distinct().sorted(), nombres = catalogo.associate { a -> ReglasZona.etiqueta(a.nombre) to a.nombre }) }
            elegir(suya)
        }
    }

    private suspend fun leer(ruta: String): List<PuebloRed> = try {
        FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/").getReference(ruta).get().awaitRtdb(20_000L).children.map { n ->
            PuebloRed(n.key.orEmpty(), n.child("nombre").value?.toString().orEmpty(), n.child("agencias").children.associate { it.key.orEmpty() to ((it.value as? Number)?.toInt() ?: 0) })
        }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("pueblos", e); emptyList() }

    fun elegir(agencia: String) {
        val clave = ReglasZona.etiqueta(agencia)
        val previa = ZonasAtencion.zonas.value[clave]
        val elegidos = previa?.pueblos.orEmpty()
        val faltan = elegidos.keys.filter { c -> base.none { it.codigo == c } }.map { PuebloRed(it, "") }
        // Arriba lo elegido al abrir y donde la agencia tiene más clientes; no se reordena mientras se elige.
        val orden = (base + faltan).sortedWith(compareByDescending<PuebloRed> { it.codigo in elegidos }.thenByDescending { it.agencias[clave] ?: 0 }.thenBy { it.codigo })
        _estado.update { it.copy(cargando = false, agencia = agencia, zona = previa ?: Zona(agencia), previa = previa, pueblos = orden, busca = "") }
    }

    fun buscar(q: String) = _estado.update { it.copy(busca = q) }
    fun horas(dia: Int, noche: Int) = _estado.update { it.copy(zona = it.zona.copy(diaDesde = dia, nocheDesde = noche)) }
    fun poner(codigo: String, turno: String) = _estado.update { it.copy(zona = it.zona.copy(pueblos = if (turno.isEmpty()) it.zona.pueblos - codigo else it.zona.pueblos + (codigo to turno))) }
    fun agregarSuyos() = _estado.update { e -> e.copy(zona = e.zona.copy(pueblos = e.suyos.associate { it.codigo to "A" } + e.zona.pueblos)) }
    fun mensajeVisto() = _estado.update { it.copy(mensaje = null) }

    fun guardar() {
        val e = _estado.value
        val uid = usuario?.uid ?: return
        if (e.guardando || e.agencia.isBlank()) return
        _estado.update { it.copy(guardando = true) }
        viewModelScope.launch(ErrorReporter.handler) {
            val mensaje = try {
                ZonasAtencion.guardar(e.zona.copy(nombre = e.agencia), uid)
                "Zona de ${e.agencia} guardada"
            } catch (x: CancellationException) { throw x } catch (x: Exception) { ErrorReporter.registrar("guardar zona", x)
                if (x.message.orEmpty().contains("permission", true)) "El servidor no reconoce tu cuenta como jefatura. Los permisos se actualizan cada noche a las 2:00 a. m."
                else "No se pudo guardar. Revisa la conexión e intenta de nuevo."
            }
            _estado.update { it.copy(guardando = false, mensaje = mensaje) }
        }
    }
}

/** Pueblos que atiende cada agencia de día y de noche. Igual que `Zonas.tsx` en la web. */
class ZonasFragment : Fragment(R.layout.fragment_zonas) {
    private val vm: ZonasViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentZonasBinding.bind(view)
        val filas = Pueblos(::pintarCabecera) { c, t -> vm.poner(c, t) }
        b.lista.adapter = filas
        b.lista.itemAnimator = null
        b.btnGuardar.setOnClickListener { vm.guardar() }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.estado.collect { e ->
                    filas.submitList(listOf(cabecera(e)) + if (e.agencia.isBlank()) emptyList() else e.visibles.map { fila(it, e) })
                    val n = e.zona.pueblos.size
                    b.btnGuardar.isEnabled = !e.cargando && !e.guardando && e.agencia.isNotBlank() && e.zona.diaDesde != e.zona.nocheDesde
                    b.btnGuardar.text = if (e.guardando) "Guardando…" else "Guardar zona ($n ${if (n == 1) "pueblo" else "pueblos"})"
                    e.mensaje?.let { vm.mensajeVisto(); Snackbar.make(b.root, it, Snackbar.LENGTH_LONG).setAnchorView(b.btnGuardar).show() }
                }
            }
        }
    }

    private fun fila(p: PuebloRed, e: EstadoZonas): Fila {
        val tambien = ZonasAtencion.zonas.value.filter { (k, z) -> k != e.propia && z.pueblos[p.codigo] != null }.values.joinToString(", ") { z ->
            "${z.nombre} (${when (z.pueblos[p.codigo]) { "D" -> "día"; "N" -> "noche"; else -> "siempre" }})"
        }
        val del = p.principal?.takeIf { it != e.propia }?.let { "Del ICE: ${e.nombres[it] ?: it.replace('_', ' ')}" }
        return Fila(p.codigo, p.codigo + if (p.nombre.isBlank()) "" else " · ${p.nombre}", listOfNotNull(del, tambien.takeIf { it.isNotEmpty() }?.let { "También: $it" }).joinToString(" · "), e.zona.pueblos[p.codigo].orEmpty())
    }

    /** Agencia, horas y búsqueda. Solo se rehace cuando cambia algo que muestra, para no perder lo que se escribe. */
    private fun cabecera(e: EstadoZonas) = Fila(
        "", listOf(e.cargando, e.agencia, e.agencias, e.previa, e.zona.diaDesde, e.zona.nocheDesde, e.zona.pueblos.isEmpty(), e.suyos.count { it.codigo !in e.zona.pueblos } > 0).toString(), "", ""
    )

    private fun pintarCabecera(c: LinearLayout) {
        val e = vm.estado.value
        c.removeAllViews()
        c.texto(getString(R.string.zonas_detalle), tenue = true)
        if (e.cargando) { c.texto("Cargando los pueblos…"); return }
        c.lista("Agencia", e.agencias.map { it to it }, e.agencia) { vm.elegir(it) }
        if (e.agencia.isBlank()) return
        if (e.zona.pueblos.isEmpty()) c.aviso("Sin pueblos elegidos,", "${e.agencia} ve las averías que el ICE le asigna, como hasta ahora.", TonoAviso.INFO)
        c.campoElegir("El día empieza", horaTexto(e.zona.diaDesde)) { elegirHora(e.zona.diaDesde, "El día empieza") { h -> vm.horas(h, e.zona.nocheDesde) } }
        c.campoElegir("La noche empieza", horaTexto(e.zona.nocheDesde)) { elegirHora(e.zona.nocheDesde, "La noche empieza") { h -> vm.horas(e.zona.diaDesde, h) } }
            .error = if (e.zona.diaDesde == e.zona.nocheDesde) "Deben ser distintas." else null
        if (e.suyos.any { it.codigo !in e.zona.pueblos }) c.boton("Agregar los suyos (${e.suyos.size})", R.drawable.ic_add) { vm.agregarSuyos() }
        c.campo("Buscar pueblo", e.busca, InputType.TYPE_CLASS_TEXT, 40) { vm.buscar(it) }
    }

    private data class Fila(val codigo: String, val titulo: String, val nota: String, val turno: String)

    /** La primera fila, sin código, es la cabecera. */
    private class Pueblos(val pintarCabecera: (LinearLayout) -> Unit, val alPoner: (String, String) -> Unit) : ListAdapter<Fila, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Fila>() {
        override fun areItemsTheSame(a: Fila, b: Fila) = a.codigo == b.codigo
        override fun areContentsTheSame(a: Fila, b: Fila) = a == b
    }) {
        class Caja(val b: ItemZonaPuebloBinding) : RecyclerView.ViewHolder(b.root)
        override fun getItemViewType(position: Int) = if (position == 0) R.layout.item_zona_cabecera else R.layout.item_zona_pueblo
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = LayoutInflater.from(parent.context).let {
            if (viewType == R.layout.item_zona_pueblo) Caja(ItemZonaPuebloBinding.inflate(it, parent, false)) else object : RecyclerView.ViewHolder(it.inflate(viewType, parent, false)) {}
        }
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder !is Caja) return pintarCabecera(holder.itemView as LinearLayout)
            val f = getItem(position)
            val b = holder.b
            b.tvPueblo.text = f.titulo
            b.tvNota.text = f.nota
            b.tvNota.isVisible = f.nota.isNotEmpty()
            b.grupoTurno.contentDescription = "Pueblo ${f.codigo}"
            b.grupoTurno.clearOnButtonCheckedListeners()
            b.grupoTurno.check(when (f.turno) { "D" -> R.id.btnDia; "N" -> R.id.btnNoche; "A" -> R.id.btnSiempre; else -> R.id.btnNo })
            b.grupoTurno.addOnButtonCheckedListener { _, id, si -> if (si) alPoner(f.codigo, when (id) { R.id.btnDia -> "D"; R.id.btnNoche -> "N"; R.id.btnSiempre -> "A"; else -> "" }) }
        }
    }
}
