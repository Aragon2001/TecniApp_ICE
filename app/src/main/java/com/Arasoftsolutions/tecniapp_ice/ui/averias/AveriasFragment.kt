package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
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
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaPuebloBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetAveriasFiltrosBinding
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.pedirRegistroEtmSiFalta
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.text.SimpleDateFormat
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.Instant
import java.util.Date
import java.util.Locale
import androidx.core.util.Pair
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado.*
import kotlin.math.abs
import androidx.core.view.isVisible

class AveriasFragment : Fragment() {

    companion object {
        const val ARG_INITIAL_ESTADO = "initial_estado"
    }

    private var _b: FragmentAveriasBinding? = null
    private val b get() = _b!!

    private val vm: AveriasViewModel by viewModels()
    private lateinit var adapter: AveriasAdapter
    private var filtrosSheet: BottomSheetDialog? = null
    private var filtrosSheetScope: CoroutineScope? = null
    private val dateFormatter = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
    private var notificationMenuItem: MenuItem? = null
    private var pendingDeepLinkCaseId: String? = null

    override fun onResume() {
        super.onResume()
        AveriasForegroundTracker.isAveriasVisible = true
        val deepLinkId = AveriaDeepLink.consume()
        if (!deepLinkId.isNullOrBlank()) {
            pendingDeepLinkCaseId = deepLinkId
        }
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
            showFiltrosAvanzadosSheet()
        }

        pedirRegistroEtmSiFalta { findNavController().popBackStack(R.id.nav_home, false) }
        // Proveer acción explícita para limpiar el filtro de fechas

        b.etBuscar.addTextChangedListener { text ->
            vm.setQuery(text?.toString().orEmpty())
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
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(vm.pueblos, vm.puebloSeleccionado, vm.agenciaSeleccionada, verTodosLosPueblos) { pueblos, elegido, agencia, todos -> { pintarPueblos(pueblos, elegido, agencia, todos); refreshFiltroResumenUI() } }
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

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.fechaFiltroState.collectLatest { _ -> refreshFiltroResumenUI() }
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

        // Dropdown Regiones
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.regiones.collectLatest { regiones ->
                    val nombres = regiones.map { it.nombreVisible }
                    b.actvRegion.setAdapter(
                        ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, nombres)
                    )
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.regionSeleccionada.collectLatest { region ->
                    if (b.actvRegion.text?.toString() != region.nombreVisible) {
                        b.actvRegion.setText(region.nombreVisible, false)
                    }
                }
            }
        }

        b.actvRegion.setOnItemClickListener { _, _, position, _ ->
            vm.setRegionIndex(position)
        }

        // Dropdown Agencias
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.agencias.collectLatest { agencias ->
                    val nombres = agencias.map { it.nombreVisible }
                    b.actvAgencia.setAdapter(
                        ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, nombres)
                    )
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.agenciaSeleccionada.collectLatest { agencia ->
                    if (b.actvAgencia.text?.toString() != agencia.nombreVisible) {
                        b.actvAgencia.setText(agencia.nombreVisible, false)
                    }
                }
            }
        }

        b.actvAgencia.setOnItemClickListener { _, _, position, _ ->
            vm.setAgenciaIndex(position)
        }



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
                        PdfGenerator.exportAveria(requireContext(), item)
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
                PdfGenerator.exportAveria(requireContext(), item)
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

    // ─── Estado local del filtro de fecha+hora (dentro del sheet) ───
    private var filtroDateStart: Long? = null   // UTC millis del DatePicker
    private var filtroDateEnd: Long? = null     // UTC millis del DatePicker
    private var filtroHoraInicio: LocalTime? = null
    private var filtroHoraFin: LocalTime? = null

    private fun showFiltrosAvanzadosSheet() {
        filtrosSheet?.let {
            if (!it.isShowing) it.show()
            return
        }

        // Sincronizar estado local con el filtro activo del ViewModel
        val rangoActual = vm.fechaFiltroState.value
        if (rangoActual != null) {
            val zone = ZoneId.systemDefault()
            filtroDateStart = rangoActual.inicioMillis
                .let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
            filtroDateEnd = (rangoActual.finExclusiveMillis - 1)
                .let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
            filtroHoraInicio = Instant.ofEpochMilli(rangoActual.inicioMillis).atZone(zone)
                .toLocalTime().let { if (it == LocalTime.MIDNIGHT) null else it }
            filtroHoraFin = Instant.ofEpochMilli(rangoActual.finExclusiveMillis - 1).atZone(zone)
                .toLocalTime().let { if (it == LocalTime.of(23, 59, 59)) null else it }
        }

        // Local sheet copies of hora state
        var filtroHoraInicioSheet: LocalTime? = filtroHoraInicio
        var filtroHoraFinSheet: LocalTime? = filtroHoraFin

        val sheetBinding = BottomsheetAveriasFiltrosBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply {
            setContentView(sheetBinding.root)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        filtrosSheetScope = scope
        filtrosSheet = dialog

        // ── Helpers para actualizar UI de fecha/hora en el sheet ──
        fun syncFechaBtn() {
            val startMs = filtroDateStart
            val endMs = filtroDateEnd
            if (startMs == null) {
                sheetBinding.btnFiltroFecha.text = getString(R.string.averias_filtro_fecha_todas)
                sheetBinding.btnFiltroClearFecha.visibility = View.GONE
            } else {
                val s = dateFormatter.format(Date(startMs))
                val e = dateFormatter.format(Date(endMs ?: startMs))
                sheetBinding.btnFiltroFecha.text = "$s → $e"
                sheetBinding.btnFiltroClearFecha.visibility = View.VISIBLE
            }
        }
        fun syncHoraBtn() {
            val fmt = "%02d:%02d"
            sheetBinding.btnFiltroHoraInicio.text = filtroHoraInicioSheet
                ?.let { getString(R.string.averias_hora_inicio_btn) + ": " + fmt.format(it.hour, it.minute) }
                ?: getString(R.string.averias_hora_inicio_btn)
            sheetBinding.btnFiltroHoraFin.text = filtroHoraFinSheet
                ?.let { getString(R.string.averias_hora_fin_btn) + ": " + fmt.format(it.hour, it.minute) }
                ?: getString(R.string.averias_hora_fin_btn)
        }
        syncFechaBtn()
        syncHoraBtn()

        // ── Botón Fecha ──
        sheetBinding.btnFiltroFecha.setOnClickListener {
            val builder = MaterialDatePicker.Builder.dateRangePicker()
                .setTitleText(getString(R.string.averias_filtrar_fecha))
            filtroDateStart?.let { s ->
                builder.setSelection(Pair(s, filtroDateEnd ?: s))
            }
            val picker = builder.build()
            picker.addOnPositiveButtonClickListener { sel ->
                filtroDateStart = sel.first
                filtroDateEnd = sel.second
                syncFechaBtn()
            }
            picker.show(parentFragmentManager, "fil_date")
        }
        sheetBinding.btnFiltroClearFecha.setOnClickListener {
            filtroDateStart = null
            filtroDateEnd = null
            filtroHoraInicio = null; filtroHoraFin = null
            filtroHoraInicioSheet = null; filtroHoraFinSheet = null
            syncFechaBtn()
            syncHoraBtn()
        }

        // ── Botón Hora Inicio ──
        sheetBinding.btnFiltroHoraInicio.setOnClickListener {
            val hora = filtroHoraInicioSheet ?: LocalTime.of(8, 0)
            TimePickerDialog(requireContext(), { _, h, m ->
                filtroHoraInicioSheet = LocalTime.of(h, m)
                filtroHoraInicio = filtroHoraInicioSheet
                syncHoraBtn()
            }, hora.hour, hora.minute, true).show()
        }

        // ── Botón Hora Final ──
        sheetBinding.btnFiltroHoraFin.setOnClickListener {
            val hora = filtroHoraFinSheet ?: LocalTime.of(18, 0)
            TimePickerDialog(requireContext(), { _, h, m ->
                filtroHoraFinSheet = LocalTime.of(h, m)
                filtroHoraFin = filtroHoraFinSheet
                syncHoraBtn()
            }, hora.hour, hora.minute, true).show()
        }

        // ── Pueblo ──
        scope.launch {
            combine(vm.pueblos, vm.puebloSeleccionado) { pueblos, elegido -> pueblos to elegido }.collectLatest { (pueblos, elegido) ->
                val nombres = listOf(getString(R.string.averias_filtro_pueblo_todos)) + pueblos.map { if (it.abiertas > 0) "${it.nombre} (${it.abiertas})" else it.nombre }
                sheetBinding.actvFiltroPueblo.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, nombres))
                sheetBinding.actvFiltroPueblo.setText(nombres[pueblos.indexOfFirst { it.codigo == elegido } + 1], false)
                sheetBinding.actvFiltroPueblo.setOnItemClickListener { _, _, pos, _ -> vm.setPueblo(pueblos.getOrNull(pos - 1)?.codigo) }
            }
        }

        // ── Agencia ──
        scope.launch {
            combine(vm.agencias, vm.agenciaSeleccionada) { a, b -> a to b }.collectLatest { (agencias, elegida) ->
                sheetBinding.actvFiltroAgencia.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, agencias.map { it.nombreVisible }))
                sheetBinding.actvFiltroAgencia.setText(elegida.nombreVisible, false)
            }
        }
        sheetBinding.actvFiltroAgencia.setOnItemClickListener { _, _, pos, _ -> vm.setAgenciaIndex(pos) }

        // ── Región ──
        val regiones = vm.regiones.value.map { it.nombreVisible }
        sheetBinding.actvFiltroRegion.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, regiones)
        )
        sheetBinding.actvFiltroRegion.setText(vm.regionSeleccionada.value.nombreVisible, false)
        sheetBinding.actvFiltroRegion.setOnItemClickListener { _, _, pos, _ -> vm.setRegionIndex(pos) }

        // ── Visibilidad por rol ──
        val rol = vm.usuarioActual.value?.rol?.trim()?.lowercase(Locale.getDefault()).orEmpty()
        sheetBinding.cardFiltroRegion.visibility =
            if (Rol.esAdministrador(rol)) View.VISIBLE else View.GONE

        // ── Limpiar todo ──
        // La región NO se limpia para técnicos/supervisores — no tienen control para
        // reseleccionarla y quedarían atrapados viendo "Todas las regiones".
        // Solo el administrador puede resetear la región.
        sheetBinding.btnFiltroLimpiarTodo.setOnClickListener {
            filtroDateStart = null; filtroDateEnd = null
            filtroHoraInicio = null; filtroHoraFin = null
            filtroHoraInicioSheet = null; filtroHoraFinSheet = null
            syncFechaBtn(); syncHoraBtn()
            vm.clearFechaFiltro()
            vm.clearHoraFiltro()

            val rolActual = vm.usuarioActual.value?.rol?.trim()?.lowercase(Locale.getDefault()).orEmpty()
            if (Rol.esAdministrador(rolActual)) {
                vm.setRegionIndex(0)
                sheetBinding.actvFiltroRegion.setText(regiones.firstOrNull().orEmpty(), false)
            }
            vm.volverASuAgencia()
        }

        // ── Aplicar ──
        sheetBinding.btnFiltroAplicar.setOnClickListener {
            applyFiltroFechaHora()
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            filtrosSheetScope?.cancel()
            filtrosSheetScope = null
            filtrosSheet = null
            refreshFiltroResumenUI()
        }

        dialog.show()
    }

    private fun applyFiltroFechaHora() {
        val startDateMs = filtroDateStart
        val horaInicio = filtroHoraInicio
        val horaFin = filtroHoraFin

        // Aplicar filtro de hora independientemente de la fecha
        if (horaInicio != null && horaFin != null) {
            vm.setHoraFiltro(horaInicio.hour, horaInicio.minute, horaFin.hour, horaFin.minute)
        } else {
            vm.clearHoraFiltro()
        }

        // Filtro de fecha (con o sin hora integrada)
        if (startDateMs == null) {
            // Si solo hay hora, limpiar fecha (la hora sola filtra por hora del día)
            if (horaInicio == null) vm.clearFechaFiltro()
            return
        }

        val zone = ZoneId.systemDefault()
        val startDate = Instant.ofEpochMilli(startDateMs).atZone(ZoneOffset.UTC).toLocalDate()
        val endDateMs = filtroDateEnd
        val endDate = endDateMs?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: startDate

        // Si hay hora integrada en fecha, usar precisos; si no, usar inicio/fin de día
        if (horaInicio != null || horaFin != null) {
            val inicioMs = (horaInicio ?: LocalTime.MIDNIGHT).let {
                startDate.atTime(it).atZone(zone).toInstant().toEpochMilli()
            }
            val finMs = (horaFin ?: LocalTime.of(23, 59, 59)).plusSeconds(1).let {
                endDate.atTime(it).atZone(zone).toInstant().toEpochMilli()
            }
            vm.setFechaFiltroPreciso(inicioMs, finMs)
        } else {
            vm.setFechaFiltroPreciso(
                startDate.atStartOfDay(zone).toInstant().toEpochMilli(),
                endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            )
        }
    }

    private fun refreshFiltroResumenUI() {
        val range = vm.fechaFiltroState.value
        val hayRegion = !vm.regionSeleccionada.value.id.isNullOrEmpty()
            && !vm.regionSeleccionada.value.nombreVisible.contains("todas", ignoreCase = true)
        // La agencia solo se dice cuando no es la propia: lo de cada día son sus pueblos.
        val agencia = vm.agenciaSeleccionada.value.nombreVisible
        val otraAgencia = normalizeAveriaText(agencia) != normalizeAveriaText(vm.agenciaPropia)
        val pueblo = vm.puebloSeleccionado.value

        val partes = buildList {
            if (range != null) {
                val s = dateFormatter.format(Date(range.inicioMillis))
                val e = dateFormatter.format(Date((range.finExclusiveMillis - 1).coerceAtLeast(range.inicioMillis)))
                add("$s → $e")
            }
            if (pueblo != null) vm.pueblos.value.firstOrNull { it.codigo == pueblo }?.let { add(it.nombre) }
            if (otraAgencia) add(agencia)
            if (hayRegion) add("${vm.regionSeleccionada.value.nombreVisible}")
        }

        val hayFiltros = partes.isNotEmpty()
        b.tvFiltroResumen.visibility = if (hayFiltros) View.VISIBLE else View.GONE
        b.tvFiltroResumen.text = partes.joinToString("  ·  ")
        actualizarBotoFiltroEstado(hayFiltros, partes.size)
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

    private fun pintarPueblos(pueblos: List<PuebloAverias>, elegido: String?, agencia: AgenciaUI, todos: Boolean) {
        b.rowPueblos.isVisible = pueblos.isNotEmpty()
        b.tvPueblos.text = if (agencia.id == null) getString(R.string.averias_pueblos_region) else getString(R.string.averias_pueblos_de, agencia.nombreVisible)
        b.listaPueblos.removeAllViews()
        val con = pueblos.filter { it.abiertas > 0 || it.codigo == elegido }
        fun boton(p: PuebloAverias, codigo: String?) {
            val activo = codigo == elegido
            val f = PiezaPuebloBinding.inflate(layoutInflater, b.listaPueblos, true)
            fun color(id: Int) = ContextCompat.getColor(requireContext(), id)
            f.root.setCardBackgroundColor(color(if (activo) R.color.primary else R.color.surface))
            f.root.isSelected = activo
            f.tvNombre.text = p.nombre
            f.tvCuenta.text = p.abiertas.toString()
            f.tvDetalle.text = p.detalle
            f.tvNombre.setTextColor(color(if (activo) R.color.on_primary else R.color.on_surface))
            f.tvCuenta.setTextColor(color(if (activo) R.color.on_primary else R.color.primary))
            f.tvDetalle.setTextColor(color(if (activo) R.color.on_primary else R.color.on_surface_variant))
            f.root.setOnClickListener { vm.setPueblo(codigo.takeIf { !activo }) }
        }
        boton(PuebloAverias("", getString(R.string.averias_pueblos_todos), pueblos.sumOf { it.pendientes }, pueblos.sumOf { it.asignadas }), null)
        (if (todos) pueblos else con).forEach { boton(it, it.codigo) }
        val sin = pueblos.size - con.size
        b.btnPueblosSin.isVisible = sin > 0
        b.btnPueblosSin.text = if (todos) getString(R.string.averias_pueblos_menos) else getString(R.string.averias_pueblos_sin, sin)
    }



    override fun onDestroyView() {
        filtrosSheet?.setOnDismissListener(null)
        filtrosSheet?.dismiss()
        filtrosSheet = null
        filtrosSheetScope?.cancel()
        filtrosSheetScope = null
        _b = null
        super.onDestroyView()
    }
}