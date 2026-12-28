package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.ui.common.animarPrimeraCarga
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentProgramacionBinding
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.pedirRegistroEtmSiFalta
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CatalogoTrabajo
import com.Arasoftsolutions.tecniapp_ice.ui.common.ListaDePiezas
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.corta
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.hora
import kotlinx.coroutines.flow.combine
import android.text.InputType
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ProgramacionFragment : Fragment() {
    private var _binding: FragmentProgramacionBinding? = null
    private val binding: FragmentProgramacionBinding
        get() = requireNotNull(_binding)

    private val viewModel: ProgramacionViewModel by viewModels()
    private lateinit var adapter: ListaDePiezas<ProgramacionEntity>
    private var todos = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentProgramacionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        fun caja() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val arriba = caja()
        val pedidos = caja()
        arriba.addView(pedidos)
        adapter = ListaDePiezas(arriba, { it.programacionId }) { item ->
            FilaOrden.pintar(this, item) { ProgramacionDetalleBottomSheet.newInstance(it.programacionId).show(childFragmentManager, "programacionDetalle") }
        }
        binding.rvProgramaciones.layoutManager = LinearLayoutManager(requireContext())
        binding.rvProgramaciones.adapter = adapter
        binding.rvProgramaciones.animarPrimeraCarga()

        val estados = listOf(
            "TODOS",
            ProgramacionRepository.ESTADO_PENDIENTE,
            ProgramacionRepository.ESTADO_EN_ATENCION,
            ProgramacionRepository.ESTADO_ATENDIDA,
            ProgramacionRepository.ESTADO_REABIERTA,
            ProgramacionRepository.ESTADO_CANCELADA
        )
        val estadoLabels = listOf("Todos", "Pendiente", "En atención", "Atendida", "Reabierta", "Cancelada")
        binding.spinnerEstado.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, estadoLabels)
        binding.spinnerEstado.setSelection(0)
        binding.spinnerEstado.setOnItemSelectedListener(SimpleItemSelectedListener { pos ->
            viewModel.setEstadoFilter(estados.getOrNull(pos)?.takeUnless { it == "TODOS" })
        })

        // Filtro por camión (solo supervisor/admin; el técnico ya viene filtrado a su camión)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val vehiculos = AppDatabase.getInstance(requireContext()).vehiculoDao().getAll()
            val labels = listOf("Todos") + vehiculos.map { it.placaRaw.ifBlank { it.placa.toString() } }
            binding.spinnerCamion.adapter =
                ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels)
            binding.spinnerCamion.setOnItemSelectedListener(SimpleItemSelectedListener { pos ->
                viewModel.setVehiculoFilter(if (pos == 0) null else vehiculos.getOrNull(pos - 1)?.vehiculoId)
            })
        }

        binding.swipeRefresh.setOnRefreshListener { viewModel.sync() }
        binding.fabNueva.setOnClickListener {
            findNavController().navigate(R.id.action_nav_programacion_to_nuevaProgramacionFragment)
        }

        consumirDeepLink()

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.sugeridos, viewModel.subregiones, viewModel.subregion) { l, s, e -> Triple(l, s, e) }.collect { (l, s, e) -> pintarPedidos(pedidos, l, s, e) }
            }
        }

        pedirRegistroEtmSiFalta { findNavController().popBackStack(R.id.nav_home, false) }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.swipeRefresh.isRefreshing = state.loading
                    binding.fabNueva.isVisible = state.isSupervisor
                    binding.layoutFiltroCamion.isVisible = state.isSupervisor
                    adapter.poner(state.items)
                    binding.tvEmpty.isVisible = state.items.isEmpty() && !state.loading
                    if (state.message != null) {
                        Snackbar.make(binding.root, state.message, Snackbar.LENGTH_SHORT).show()
                        viewModel.clearMessage()
                    }
                }
            }
        }
    }

    /** Lo que pidieron los técnicos al cerrar sus averías: poda, postes por cambiar… Igual que `Sugeridos` en `Ordenes.tsx`. */
    private fun pintarPedidos(c: LinearLayout, l: List<Sugerido>, subregiones: List<Pair<String, String>>, subregion: String) {
        c.removeAllViews()
        if (l.isEmpty() && subregiones.size < 2) return
        if (l.isNotEmpty()) c.texto("Trabajos que piden los técnicos (${l.size})", R.style.TextAppearance_Tecni_TitleLarge)
        if (subregiones.size > 1) c.lista("Subregión", subregiones, subregion) { viewModel.elegirSubregion(it) }
        val catalogo = CatalogoTrabajo.de(requireContext())
        (if (todos) l else l.take(3)).forEach { s ->
            val nombre = catalogo.nombreDeTrabajo(s.tipo)
            c.tarjeta(ReglasRotulo.codigo(s.localizacion).ifEmpty { s.direccion.ifEmpty { "Sin localización" } }) {
                texto(nombre, R.style.TextAppearance_Tecni_TitleSmall)
                if (s.detalle.isNotEmpty() && s.detalle != nombre) texto(s.detalle)
                texto(listOf(s.direccion, if (s.circuito.isEmpty()) "" else "Circuito ${s.circuito}").filter { it.isNotEmpty() }.joinToString(" · "), tenue = true)
                texto("${s.por}, ${s.en.diaCr().corta()}, ${s.en.hora()}. Avería ${s.numero}", tenue = true)
                boton("Programar", R.drawable.ic_calendar, TipoBoton.PRINCIPAL) { findNavController().navigate(R.id.action_nav_programacion_to_nuevaProgramacionFragment, bundleOf(NuevaProgramacionFragment.PEDIDO to s)) }
                if (s.lat != null && s.lng != null) boton("Cómo llegar", R.drawable.ic_location) { AveriaMapLauncher.show(requireActivity(), s.lat, s.lng, nombre) }
                boton("Descartar") { descartar(s) }
            }
        }
        if (l.size > 3) c.boton(if (todos) "Ver menos" else "Ver los ${l.size}") { todos = !todos; pintarPedidos(c, l, subregiones, subregion) }
    }

    private fun descartar(s: Sugerido) {
        var motivo = ""
        val caja = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; val m = (24 * resources.displayMetrics.density).toInt(); setPadding(m, 0, m, 0) }
        val campo = caja.campo("Motivo", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 200) { motivo = it }
        val dialogo = MaterialAlertDialogBuilder(requireContext()).setTitle("Descartar el trabajo").setView(caja).setNegativeButton("Volver", null).setPositiveButton("Descartar", null).show()
        dialogo.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            if (motivo.isBlank()) campo.error = "Escribe el motivo." else { viewModel.resolver(s, "DESCARTADO", motivo); dialogo.dismiss() }
        }
    }

    /**
     * Abre el detalle de una programación llegada por notificación (ProgramacionDeepLink).
     * Si aún no está en Room, dispara sync y reintenta unos segundos.
     */
    private fun consumirDeepLink() {
        val pendingId = ProgramacionDeepLink.consume() ?: return
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val dao = AppDatabase.getInstance(requireContext()).programacionDao()
            var item = dao.getById(pendingId)
            if (item == null) {
                viewModel.sync()
                var intentos = 0
                while (item == null && intentos < 5) {
                    delay(1_000)
                    item = dao.getById(pendingId)
                    intentos++
                }
            }
            if (item != null && isAdded) {
                ProgramacionDetalleBottomSheet.newInstance(pendingId)
                    .show(childFragmentManager, "programacionDetalle")
            } else if (isAdded) {
                Snackbar.make(binding.root, "La programación aún no se ha sincronizado.", Snackbar.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
