package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.core.widget.addTextChangedListener
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.common.animarPrimeraCarga
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentAveriasBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaOpcionCortaBinding
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.google.android.material.button.MaterialButton
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.pedirRegistroEtmSiFalta
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado.*
import kotlin.math.abs
import androidx.core.view.isVisible

class AveriasFragment : Fragment() {

    companion object {
        private const val CADA_CUANTO_ICE_MS = 3 * 60_000L
        const val ARG_INITIAL_ESTADO = "initial_estado"
    }

    private var _b: FragmentAveriasBinding? = null
    private val b get() = _b!!

    private val vm: AveriasViewModel by viewModels()
    private lateinit var adapter: AveriasAdapter
    private var notificationMenuItem: MenuItem? = null
    private var pendingDeepLinkCaseId: String? = null

    override fun onResume() {
        super.onResume()
        AveriasForegroundTracker.isAveriasVisible = true
        val deepLinkId = AveriaDeepLink.consume()
        if (!deepLinkId.isNullOrBlank()) {
            pendingDeepLinkCaseId = deepLinkId
        }
        if (childFragmentManager.findFragmentByTag("nueva_averia") == null) CasoCompartido.tomar()?.let { NuevaAveriaSheet.con(it).show(childFragmentManager, "nueva_averia") }
    }

    override fun onPause() {
        AveriasForegroundTracker.isAveriasVisible = false
        super.onPause()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentAveriasBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.menu_averias, menu)
                notificationMenuItem = menu.findItem(R.id.action_notification_filters)
                updateNotificationIcon(vm.notificationsEnabled.value)
                // Refrescar icono de campana según preferencia almacenada
            }

            override fun onMenuItemSelected(item: MenuItem): Boolean {
                return when (item.itemId) {
                    R.id.action_notification_filters -> {
                        AlertasSheet.mostrar(childFragmentManager)
                        true
                    }

                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.STARTED)

        b.panelDetalle.isVisible = dosPaneles
        if (!dosPaneles) {
            // Al volver a vertical, el caso abierto en el panel pasa a su hoja; el borrador se conserva.
            (childFragmentManager.findFragmentById(R.id.panelDetalle) as? AveriaDetalleBottomSheet)?.let { panel ->
                val hoja = AveriaDetalleBottomSheet().apply { arguments = panel.arguments }
                childFragmentManager.beginTransaction().remove(panel).add(hoja, "detalle_averia").commit()
            }
        }

        b.fabFilters.setOnClickListener {
            b.appBarLayout.setExpanded(true, true)
        }

        b.appBarLayout.addOnOffsetChangedListener { appBarLayout, verticalOffset ->
            val isExpanded = abs(verticalOffset) < appBarLayout.totalScrollRange
            b.fabFilters.visibility = if (isExpanded) View.GONE else View.VISIBLE
        }

        b.fabNueva.setOnClickListener {
            if (childFragmentManager.findFragmentByTag("nueva_averia") == null) NuevaAveriaSheet().show(childFragmentManager, "nueva_averia")
        }
        childFragmentManager.setFragmentResultListener(NuevaAveriaSheet.RESULTADO, viewLifecycleOwner) { _, r ->
            Snackbar.make(b.root, R.string.averia_nueva_lista, Snackbar.LENGTH_SHORT).show()
            if (r.getBoolean(NuevaAveriaSheet.ATENDER)) viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                val caso = vm.buscarCaso(r.getString(NuevaAveriaSheet.CASO).orEmpty())
                if (caso != null && _b != null && !childFragmentManager.isStateSaved) showDetalle(caso)
            }
        }

        b.btnPueblos.setOnClickListener { abrirPueblos() }

        b.btnFiltrosAvanzados.setOnClickListener {
            if (childFragmentManager.findFragmentByTag("filtros") == null) FiltrosSheet().show(childFragmentManager, "filtros")
        }

        pedirRegistroEtmSiFalta { findNavController().popBackStack(R.id.nav_home, false) }
        // Proveer acción explícita para limpiar el filtro de fechas

        b.etBuscar.addTextChangedListener { text ->
            vm.setQuery(text?.toString().orEmpty())
            pintarPueblos(vm.pueblos.value, vm.filtros.value, hayTurnos)
        }

        // Recycler
        adapter = AveriasAdapter(
            onVerDetalle = { showDetalle(it) },
            onVerMapa = { openMap(it) },
            onAsignar = { handleAsignar(it) },
            onAtender = { handleAtender(it) },
            onResolver = { handleResolver(it) },
            onRevertir = { handleRevertir(it) }
        )
        adapter.fueraDeZona = vm::fueraDeZona

        b.recyclerViewAverias.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@AveriasFragment.adapter
            animarPrimeraCarga()
        }

        // Usuario actual — actualiza adapter y visibilidad de filtros por rol
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.usuarioActual.collectLatest { user ->
                    adapter.currentUserUid = user?.uid
                    adapter.currentUserRegion = vm.resolveUserRegionLabel(user)
                    adapter.currentUserVehiculo = user?.placaVehiculo
                    adapter.atiende = vm.atiende()
                    adapter.soloVe = vm.soloVe()
                    b.fabNueva.isVisible = !vm.soloVe()
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.nombresPueblo.collect { adapter.pueblos = it } }
                combine(vm.pueblos, vm.filtros, vm.agenciaSeleccionada, vm.conTurnos) { pueblos, f, agencia, turnos -> { pintarPueblos(pueblos, f, turnos); pintarFiltros(f, agencia) } }
                    .collectLatest { it() }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.notificationsEnabled.collectLatest { enabled ->
                    updateNotificationIcon(enabled)
                }
            }
        }
        // Escuchar cambios de preferencias de notificaciones para actualizar la UI

        // Con la lista abierta se le pregunta al ICE cada pocos minutos, además de cuando la persona la baja.
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.datosIce.collect { b.tvDatosIce.text = it; b.tvDatosIce.isVisible = it != null } }
                while (true) {
                    vm.traerDelIce()
                    delay(CADA_CUANTO_ICE_MS)
                }
            }
        }

        // Pull to refresh → Sync
        b.swipeRefresh.setOnRefreshListener {
            vm.syncNow()
        }

        // Toggles de estado coloridos
        data class ToggleDef(val btn: com.google.android.material.button.MaterialButton, val estado: Estado?)
        val toggles = listOf(
            ToggleDef(b.btnToggleTodos, null),
            ToggleDef(b.btnTogglePendiente, Estado.PENDIENTE),
            ToggleDef(b.btnToggleAsignada, Estado.ASIGNADA),
            ToggleDef(b.btnToggleEnAtencion, Estado.EN_ATENCION),
            ToggleDef(b.btnToggleResuelta, Estado.RESUELTA),
            ToggleDef(b.btnToggleAnulada, Estado.ANULADA),
        )

        var selectedEstado: Estado? = null

        fun applyToggleSelection(selected: Estado?) {
            selectedEstado = selected
            vm.setEstado(selected)
            toggles.forEach { def ->
                val isActive = def.estado == selected
                val fondo = when {
                    !isActive -> R.color.surface
                    def.estado == null -> R.color.primary
                    else -> def.estado.fondo()
                }
                val texto = when {
                    !isActive -> R.color.on_surface
                    def.estado == null -> R.color.on_primary
                    else -> def.estado.sobreFondo()
                }
                def.btn.isSelected = isActive
                def.btn.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), fondo))
                def.btn.setTextColor(ContextCompat.getColor(requireContext(), texto))
            }
        }

        toggles.forEach { def ->
            def.btn.setOnClickListener { applyToggleSelection(def.estado) }
        }
        applyToggleSelection(null) // default: Todos

        if (savedInstanceState == null) {
            val estadoInicial = arguments?.getString(ARG_INITIAL_ESTADO)
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Estado.valueOf(it) }.getOrNull() }
            if (estadoInicial != null) {
                applyToggleSelection(estadoInicial)
            }
        }
        arguments?.remove(ARG_INITIAL_ESTADO)

        // Observa estado UI y mensajes
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    vm.uiState.collectLatest { state ->
                        b.swipeRefresh.isRefreshing = state.loading
                        adapter.submitList(state.items)
                        b.tvVacio.visibility = if (state.items.isEmpty() && !state.loading) View.VISIBLE else View.GONE

                        val pendingId = pendingDeepLinkCaseId
                        if (!pendingId.isNullOrBlank() && (state.items.isNotEmpty() || !state.loading)) {
                            pendingDeepLinkCaseId = null
                            val index = state.items.indexOfFirst { it.id == pendingId }
                            if (index >= 0) {
                                b.recyclerViewAverias.scrollToPosition(index)
                                b.root.post { if (_b != null && !childFragmentManager.isStateSaved) showDetalle(state.items[index]) }
                            } else {
                                // Puede estar fuera del filtro, como un caso de otro mes abierto desde Reportes.
                                launch {
                                    val caso = vm.buscarCaso(pendingId)
                                    if (caso != null && _b != null && !childFragmentManager.isStateSaved) showDetalle(caso)
                                }
                            }
                        }
                    }
                }
                launch {
                    vm.messages.collectLatest { message ->
                        Snackbar.make(b.root, message, Snackbar.LENGTH_LONG).show()
                    }
                }
                launch {
                    vm.shareRequests.collectLatest { item ->
                        DocumentoAveria.ver(requireContext(), item, vm.nombresPueblo.value)
                    }
                }
            }
        }

        if (savedInstanceState == null) {
            vm.syncNow()
        }
    }
    private fun handleAtender(item: AveriaUI) {
        when (Estado.fromLabel(item.estado)) {
            ASIGNADA -> showDetalle(item)
            EN_ATENCION -> vm.onCancelarAtencion(item)
            else -> showDetalle(item)
        }
    }

    private fun handleAsignar(item: AveriaUI) {
        val estado = Estado.fromLabel(item.estado)
        if (estado != PENDIENTE || !vm.canAssignToCrew()) {
            vm.onToggleAsignacion(item)
            return
        }

        if (childFragmentManager.findFragmentByTag("asignar") == null) AsignarSheet.nueva(item.id).show(childFragmentManager, "asignar")
    }

    private fun handleResolver(item: AveriaUI) {
        when (Estado.fromLabel(item.estado)) {
            EN_ATENCION -> showDetalle(item)
            RESUELTA -> viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                DocumentoAveria.ver(requireContext(), item, vm.nombresPueblo.value)
            }
            else -> showDetalle(item)
        }
    }

    private fun handleRevertir(item: AveriaUI) {
        if (Estado.fromLabel(item.estado) != ANULADA) {
            showDetalle(item)
            return
        }
        vm.onRevertirAnulada(item)
    }

    private fun pintarFiltros(f: Filtros, agencia: AgenciaUI) {
        val region = vm.regionSeleccionada.value.takeIf { it.id != null }?.nombreVisible.orEmpty()
        val partes = FiltrosAverias.resumen(f, region, vm.agenciaPropia, agencia.nombreVisible, PueblosAverias.nombre(f.pueblo, vm.nombresPueblo.value))
        b.tvFiltroResumen.isVisible = partes.isNotEmpty()
        b.tvFiltroResumen.text = partes.joinToString("  ·  ")
        actualizarBotoFiltroEstado(partes.isNotEmpty(), partes.size)
    }

    private fun actualizarBotoFiltroEstado(activo: Boolean, count: Int) {
        val ctx = requireContext()
        if (activo) {
            b.btnFiltrosAvanzados.text = getString(R.string.averias_filtros_n_activos, count)
            b.btnFiltrosAvanzados.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.primary_container)
            )
            b.btnFiltrosAvanzados.setTextColor(
                ContextCompat.getColor(ctx, R.color.on_primary_container)
            )
            b.btnFiltrosAvanzados.iconTint = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.on_primary_container)
            )
        } else {
            b.btnFiltrosAvanzados.text = getString(R.string.averias_filtros_avanzados)
            b.btnFiltrosAvanzados.backgroundTintList = ColorStateList.valueOf(
                android.graphics.Color.TRANSPARENT
            )
            b.btnFiltrosAvanzados.setTextColor(
                ContextCompat.getColor(ctx, R.color.primary)
            )
            b.btnFiltrosAvanzados.iconTint = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.primary)
            )
        }
    }

    private fun updateNotificationIcon(enabled: Boolean) {
        val iconRes = if (enabled) R.drawable.ic_notification else R.drawable.ic_notification_off
        notificationMenuItem?.setIcon(iconRes)
        // Alternar iconografía de notificaciones habilitadas/deshabilitadas
    }

    private fun openMap(item: AveriaUI) {
        val lat = item.lat
        val lng = item.lng
        if (lat == 0.0 && lng == 0.0) {
            Snackbar.make(b.root, R.string.averia_error_sin_coordenadas, Snackbar.LENGTH_SHORT).show()
            return
        }
        AveriaMapLauncher.show(
            requireContext(),
            lat,
            lng,
            item.descripcion.takeIf { it.isNotBlank() } ?: item.id
        ) {
            Snackbar.make(b.root, R.string.averia_error_app_mapa, Snackbar.LENGTH_SHORT).show()
        }
    }

    private val dosPaneles get() = resources.getBoolean(R.bool.dos_paneles)

    private fun showDetalle(item: AveriaUI) {
        val detalle = AveriaDetalleBottomSheet.newInstance(item)
        if (dosPaneles) {
            childFragmentManager.beginTransaction().replace(R.id.panelDetalle, detalle).commit()
        } else {
            detalle.show(childFragmentManager, "detalle_averia")
        }
    }

    // ─── Pueblos que atiende la agencia ────────────────────────────────────────
    /** Vuelve a dibujar la lista completa mientras está abierta. */
    private var refrescarHoja: (() -> Unit)? = null
    private var hayTurnos = false

    /** Un solo renglón que se desliza: todos, el elegido y los que tienen averías. */
    private fun pintarPueblos(pueblos: List<PuebloAverias>, f: Filtros, conTurnos: Boolean) {
        hayTurnos = conTurnos
        val buscando = !b.etBuscar.text.isNullOrBlank()
        b.rowPueblos.isVisible = !buscando && (pueblos.isNotEmpty() || conTurnos)
        b.tvBuscando.isVisible = buscando
        b.tvBuscando.setText(if (Rol.esJefatura(vm.usuarioActual.value?.rol)) R.string.averias_buscando_region else R.string.averias_buscando_agencia)
        refrescarHoja?.invoke()
        if (buscando) return
        b.btnPueblos.text = if (f.turno == "T") getString(R.string.averias_pueblos_dia_noche) else FiltrosAverias.TURNOS.firstOrNull { it.first == f.turno && f.turno.isNotEmpty() }?.second ?: getString(R.string.averias_pueblos)
        b.btnPueblos.contentDescription = getString(R.string.averias_pueblos_abrir)
        b.listaPueblos.removeAllViews()
        val con = pueblos.filter { it.abiertas > 0 && it.codigo != f.pueblo }
        (listOf(todosLosPueblos(pueblos)) + pueblos.filter { it.codigo == f.pueblo } + con).forEach { p ->
            PiezaOpcionCortaBinding.inflate(layoutInflater, b.listaPueblos, true).root.apply {
                val activo = p.codigo == f.pueblo
                minHeight = (44 * resources.displayMetrics.density).toInt()
                (layoutParams as LinearLayout.LayoutParams).marginEnd = (8 * resources.displayMetrics.density).toInt()
                text = "${p.nombre}  ${p.abiertas}"
                contentDescription = "${p.nombre}: ${p.detalle}"
                isChecked = activo
                setOnClickListener { isChecked = activo; vm.setPueblo(if (activo) "" else p.codigo); b.scrollPueblos.smoothScrollTo(0, 0) }
            }
        }
    }
    private fun todosLosPueblos(l: List<PuebloAverias>) = PuebloAverias("", getString(R.string.averias_pueblos_todos), l.sumOf { it.pendientes }, l.sumOf { it.asignadas })

    /** La lista completa, con el turno y los pueblos sin averías. */
    private fun abrirPueblos() {
        val hoja = BottomSheetDialog(requireContext())
        val h = SheetFormularioBinding.inflate(layoutInflater)
        hoja.setContentView(h.root)
        hoja.behavior.skipCollapsed = true
        hoja.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        h.btnGuardar.isVisible = false
        h.btnCerrar.setOnClickListener { hoja.dismiss() }
        val agencia = vm.agenciaSeleccionada.value
        h.tvTitulo.text = if (agencia.id == null) getString(R.string.averias_pueblos_region) else getString(R.string.averias_pueblos_de, agencia.nombreVisible)
        fun pintar() {
            val f = vm.filtros.value
            val pueblos = vm.pueblos.value
            h.contenido.removeAllViews()
            if (hayTurnos) h.contenido.opcionesCortas(FiltrosAverias.TURNOS, f.turno) { vm.setTurno(it) }
            fun poner(p: PuebloAverias) = h.contenido.fila(p.nombre + if (p.codigo == f.pueblo) " (elegido)" else "", p.detalle) { vm.setPueblo(p.codigo); hoja.dismiss() }
            poner(todosLosPueblos(pueblos))
            pueblos.forEach(::poner)
        }
        pintar()
        refrescarHoja = ::pintar
        hoja.setOnDismissListener { refrescarHoja = null }
        hoja.show()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }
}