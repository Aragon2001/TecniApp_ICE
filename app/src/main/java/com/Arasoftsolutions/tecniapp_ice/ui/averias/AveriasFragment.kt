package com.Arasoftsolutions.tecniapp_ice.ui.averias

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
import android.widget.Space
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
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaPuebloBinding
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
        private const val POCOS_PUEBLOS = 8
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

        b.btnPueblosSin.setOnClickListener { verTodosLosPueblos.value = !verTodosLosPueblos.value }

        b.btnFiltrosAvanzados.setOnClickListener {
            if (childFragmentManager.findFragmentByTag("filtros") == null) FiltrosSheet().show(childFragmentManager, "filtros")
        }

        pedirRegistroEtmSiFalta { findNavController().popBackStack(R.id.nav_home, false) }
        // Proveer acción explícita para limpiar el filtro de fechas

        b.etBuscar.addTextChangedListener { text ->
            vm.setQuery(text?.toString().orEmpty())
            pintarPueblos(vm.pueblos.value, vm.filtros.value, vm.agenciaSeleccionada.value, b.turnos.childCount > 0, verTodosLosPueblos.value)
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
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.nombresPueblo.collect { adapter.pueblos = it } }
                combine(vm.pueblos, vm.filtros, vm.agenciaSeleccionada, vm.conTurnos, verTodosLosPueblos) { pueblos, f, agencia, turnos, todos -> { pintarPueblos(pueblos, f, agencia, turnos, todos); pintarFiltros(f, agencia) } }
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
    private val verTodosLosPueblos = MutableStateFlow(false)

    private fun pintarPueblos(pueblos: List<PuebloAverias>, f: Filtros, agencia: AgenciaUI, conTurnos: Boolean, todos: Boolean) {
        val ctx = requireContext()
        fun color(id: Int) = ContextCompat.getColor(ctx, id)
        val buscando = !b.etBuscar.text.isNullOrBlank()
        b.rowPueblos.isVisible = !buscando && (pueblos.isNotEmpty() || conTurnos)
        b.tvBuscando.isVisible = buscando
        b.tvBuscando.setText(if (Rol.esJefatura(vm.usuarioActual.value?.rol)) R.string.averias_buscando_region else R.string.averias_buscando_agencia)
        if (buscando) return
        b.tvPueblos.text = if (agencia.id == null) getString(R.string.averias_pueblos_region) else getString(R.string.averias_pueblos_de, agencia.nombreVisible)

        b.turnos.isVisible = conTurnos
        b.turnos.removeAllViews()
        if (conTurnos) FiltrosAverias.TURNOS.forEach { (codigo, nombre) ->
            PiezaOpcionCortaBinding.inflate(layoutInflater, b.turnos, true).root.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(0, paddingTop, 0, paddingBottom)
                text = nombre
                isChecked = codigo == f.turno
                setOnClickListener { isChecked = codigo == f.turno; vm.setTurno(codigo) }
            }
        }

        // Dos columnas, para que el nombre se lea completo aunque ocupe dos renglones.
        val columnas = if (!dosPaneles && resources.configuration.screenWidthDp >= 600) 3 else 2
        val con = pueblos.filter { it.abiertas > 0 || it.codigo == f.pueblo }
        val botones = listOf(PuebloAverias("", getString(R.string.averias_pueblos_todos), pueblos.sumOf { it.pendientes }, pueblos.sumOf { it.asignadas })) + con
        b.listaPueblos.removeAllViews()
        botones.chunked(columnas).forEach { enFila ->
            val fila = LinearLayout(ctx).also { b.listaPueblos.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
            enFila.forEach { p ->
                val activo = p.codigo == f.pueblo
                val v = PiezaPuebloBinding.inflate(layoutInflater, fila, true)
                v.root.setCardBackgroundColor(color(if (activo) R.color.primary else R.color.surface))
                v.root.isSelected = activo
                v.tvNombre.text = p.nombre
                v.tvCuenta.text = p.abiertas.toString()
                v.tvDetalle.text = p.detalle
                v.tvNombre.setTextColor(color(if (activo) R.color.on_primary else R.color.on_surface))
                v.tvCuenta.setTextColor(color(if (activo) R.color.on_primary else R.color.primary))
                v.tvDetalle.setTextColor(color(if (activo) R.color.on_primary else R.color.on_surface_variant))
                v.root.setOnClickListener { vm.setPueblo(if (activo) "" else p.codigo) }
            }
            repeat(columnas - enFila.size) { fila.addView(Space(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginEnd = (8 * resources.displayMetrics.density).toInt() }) }
        }

        val sin = pueblos - con.toSet()
        val ver = todos || sin.size <= POCOS_PUEBLOS
        b.pueblosSin.removeAllViews()
        b.pueblosSin.isVisible = sin.isNotEmpty() && ver
        if (ver) sin.forEach { p -> b.pueblosSin.addView((layoutInflater.inflate(R.layout.pieza_opcion_corta, b.pueblosSin, false) as MaterialButton).apply { id = View.generateViewId(); isCheckable = false; text = p.nombre; setOnClickListener { vm.setPueblo(p.codigo) } }) }
        b.tvPueblosSin.isVisible = sin.isNotEmpty() && ver
        b.btnPueblosSin.isVisible = sin.size > POCOS_PUEBLOS
        b.btnPueblosSin.text = if (todos) getString(R.string.averias_pueblos_menos) else getString(R.string.averias_pueblos_sin, sin.size)
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }
}