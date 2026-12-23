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
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentProgramacionBinding
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.obtenerEstadoEtmVehiculo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.showRegistroVehiculoPendienteDialog
import com.google.firebase.auth.FirebaseAuth
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ProgramacionFragment : Fragment() {
    private var _binding: FragmentProgramacionBinding? = null
    private val binding: FragmentProgramacionBinding
        get() = requireNotNull(_binding)

    private val viewModel: ProgramacionViewModel by viewModels()
    private val adapter = ProgramacionAdapter { item ->
        ProgramacionDetalleBottomSheet.newInstance(item.programacionId)
            .show(childFragmentManager, "programacionDetalle")
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentProgramacionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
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
            val repo = RoomRepository.getInstance(requireContext())
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            val estadoEtm = uid?.let { repo.obtenerEstadoEtmVehiculo(it) }
            if (estadoEtm != null && (estadoEtm.registroPendienteCierre != null || !estadoEtm.tieneRegistroHoy)) {
                showRegistroVehiculoPendienteDialog(
                    onRegistroGuardado = { },
                    onNoVehiculo = { findNavController().popBackStack(R.id.nav_home, false) }
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.swipeRefresh.isRefreshing = state.loading
                    binding.fabNueva.isVisible = state.isSupervisor
                    binding.layoutFiltroCamion.isVisible = state.isSupervisor
                    adapter.submitList(state.items)
                    binding.tvEmpty.isVisible = state.items.isEmpty() && !state.loading
                    if (state.message != null) {
                        Snackbar.make(binding.root, state.message, Snackbar.LENGTH_SHORT).show()
                        viewModel.clearMessage()
                    }
                }
            }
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
