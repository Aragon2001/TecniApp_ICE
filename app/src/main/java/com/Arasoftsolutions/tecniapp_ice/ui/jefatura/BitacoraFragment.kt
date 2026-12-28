package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.SubregionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentListaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.ListaDePiezas
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoElegir
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirFecha
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.hora
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.larga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.paraBuscar
import com.google.firebase.auth.FirebaseAuth
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [lugares]: subregiones que puede consultar; con una sola no se pregunta. */
data class EstadoBitacora(
    val cargando: Boolean = true, val error: Boolean = false, val dia: LocalDate = JornadaRepository.hoy(), val busca: String = "", val anotaciones: List<Anotacion> = emptyList(),
    val lugares: List<Pair<String, String>> = emptyList(), val lugar: Pair<String, String>? = null
) {
    val visibles get() = busca.paraBuscar().trim().let { q -> if (q.isEmpty()) anotaciones else anotaciones.filter { q in "${it.quien} ${it.sobre} ${it.texto}".paraBuscar() } }
}

class BitacoraViewModel(app: Application) : AndroidViewModel(app) {
    private val _estado = MutableStateFlow(EstadoBitacora())
    val estado: StateFlow<EstadoBitacora> = _estado
    private var carga: Job? = null

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            val repo = RoomRepository.getInstance(app)
            val yo = FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) } ?: return@launch _estado.update { it.copy(cargando = false) }
            val mio = yo.lugar()
            val regiones = repo.observarRegiones().first()
            fun region(s: SubregionesEntity) = regiones.firstOrNull { ReglasZona.etiqueta(it.id) == ReglasZona.etiqueta(s.regionId) || ReglasZona.etiqueta(it.nombre) == ReglasZona.etiqueta(s.regionId) }?.nombre ?: mio.region.orEmpty()
            val otras = if (!Rol.esAdministrador(yo.rol) && !Rol.esCoordinador(yo.rol)) emptyList() else repo.observarSubregiones().first().map { region(it) to it.nombre }
                .filter { Rol.esAdministrador(yo.rol) || ReglasZona.region(it.first) == ReglasZona.region(mio.region) }
            val propio = otras.firstOrNull { Rol.claveSubregion(it.second) == Rol.claveSubregion(mio.subregion) } ?: (mio.region.orEmpty() to mio.subregion.orEmpty())
            _estado.update { it.copy(lugares = (listOf(propio) + otras).distinct(), lugar = propio) }
            cargar()
        }
    }

    fun buscar(q: String) = _estado.update { it.copy(busca = q) }
    fun dia(d: LocalDate) { _estado.update { it.copy(dia = d) }; cargar() }
    fun lugar(l: Pair<String, String>) { _estado.update { it.copy(lugar = l) }; cargar() }

    private fun cargar() {
        val e = _estado.value
        val l = e.lugar ?: return
        carga?.cancel()
        _estado.update { it.copy(cargando = true, error = false, anotaciones = emptyList()) }
        carga = viewModelScope.launch(ErrorReporter.handler) {
            try {
                val lista = PersonalRemoto.bitacora(l.first, l.second, e.dia.toString())
                _estado.update { it.copy(cargando = false, anotaciones = lista) }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                ErrorReporter.registrar("bitácora", x)
                _estado.update { it.copy(cargando = false, error = true) }
            }
        }
    }
}

/** Quién hizo qué y cuándo. La escribe el servidor: aquí solo se consulta. Igual que `Bitacora.tsx` en la web. */
class BitacoraFragment : Fragment(R.layout.fragment_lista) {
    private val vm: BitacoraViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentListaBinding.bind(view)
        fun caja() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val arriba = caja()
        val filtros = caja()
        val estado = caja()
        arriba.texto(getString(R.string.bitacora_detalle), tenue = true)
        arriba.addView(filtros)
        arriba.campo("Persona, vehículo o caso", vm.estado.value.busca, InputType.TYPE_CLASS_TEXT, 60) { vm.buscar(it) }
        arriba.addView(estado)
        val filas = ListaDePiezas<Anotacion>(arriba, { it.id }) { a ->
            tarjeta(a.sobre) {
                texto(a.texto)
                a.cambios.forEach { (campo, antes, ahora) -> texto("$campo: ${antes.ifEmpty { "vacío" }} → ${ahora.ifEmpty { "vacío" }}") }
                texto("Por ${a.quien} · ${a.ts.hora()}", tenue = true)
            }
        }
        b.lista.adapter = filas
        b.lista.itemAnimator = null
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.estado.collect { e ->
                    b.progreso.isInvisible = !e.cargando
                    val muestra = listOf(e.dia, e.lugar, e.lugares.size)
                    if (filtros.tag != muestra) {
                        filtros.tag = muestra
                        filtros.removeAllViews()
                        if (e.lugares.size > 1) filtros.lista("Subregión", e.lugares.map { it to it.second }, e.lugar) { vm.lugar(it) }
                        filtros.campoElegir("Día", e.dia.larga()) { elegirFecha(e.dia, "Día") { vm.dia(it) } }
                    }
                    estado.removeAllViews()
                    if (e.error) estado.aviso("No se pudo cargar la bitácora.", "Revisa la conexión e intenta de nuevo.", TonoAviso.PELIGRO)
                    else if (!e.cargando && e.visibles.isEmpty()) estado.texto(getString(if (e.busca.isBlank()) R.string.bitacora_vacia else R.string.bitacora_sin_resultados), tenue = true)
                    filas.poner(e.visibles)
                }
            }
        }
    }
}
