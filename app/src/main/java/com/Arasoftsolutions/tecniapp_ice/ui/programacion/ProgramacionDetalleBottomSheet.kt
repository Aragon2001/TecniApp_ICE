package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.Arasoftsolutions.tecniapp_ice.R
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioItemEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetProgramacionDetalleBinding
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialAdapter
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSeleccionado
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

class ProgramacionDetalleBottomSheet : BottomSheetDialogFragment() {
    private var _binding: BottomsheetProgramacionDetalleBinding? = null
    private val binding get() = requireNotNull(_binding)

    // Estado de atención del técnico
    private var vehiculoLocal: VehiculoEntity? = null
    private var inventario: List<InventarioItemEntity> = emptyList()
    private var unidadesPorCodigo: Map<String, String> = emptyMap()
    private val materialesSeleccionados = linkedMapOf<String, LuminariaMaterialSeleccionado>()
    private lateinit var materialesAdapter: LuminariaMaterialAdapter
    private var miembrosCuadrilla: List<MiembroCuadrilla> = emptyList()
    private val tecnicosSeleccionados = linkedMapOf<String, TecnicoParticipante>()
    private val evidencias = mutableListOf<EvidenciaProgramacion>()

    private val evidenciasPicker = ProgramacionEvidenciasPicker(this) { evidencia ->
        if (evidencias.none { it.uri == evidencia.uri }) {
            evidencias.add(evidencia)
            renderEvidencias()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = BottomsheetProgramacionDetalleBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val programacionId = arguments?.getString(ARG_ID).orEmpty()
        if (programacionId.isBlank()) return

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val db = AppDatabase.getInstance(requireContext())
            val repo = ProgramacionRepository(db)
            val item = db.programacionDao().getById(programacionId) ?: return@launch
            val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            val currentUser = db.usuarioDao().getByUid(currentUid)
            val rawRol = currentUser?.rol.orEmpty()
            val isSupervisor = rawRol.contains("super", ignoreCase = true) || rawRol.contains("admin", ignoreCase = true)
            val isTecnicoPrincipal = currentUid == item.tecnicoPrincipalUid || currentUid == item.tecnicoId
            val tieneVehiculo = !currentUser?.placaVehiculo.isNullOrBlank()

            renderHeader(item)
            configurarBotones(item, isSupervisor, isTecnicoPrincipal, tieneVehiculo, repo)

            val puedeAtender = !isSupervisor && item.estado in listOf(
                ProgramacionRepository.ESTADO_PENDIENTE,
                ProgramacionRepository.ESTADO_EN_ATENCION,
                ProgramacionRepository.ESTADO_REABIERTA
            )
            if (puedeAtender) {
                cargarInventarioCamion(db, item)
                cargarCuadrilla(item)
            }
        }
    }

    private fun renderHeader(item: ProgramacionEntity) {
        val titulo = item.actividad.ifBlank { item.descripcion.orEmpty() }
        binding.tvTitulo.text = titulo.ifBlank { "Sin título" }

        val locDisplay = if (item.localizacionNormalizada.isNotBlank())
            LocalizacionUtils.formatearParaMostrar(item.localizacionNormalizada)
        else item.localizacion
        binding.tvDetalle.text = buildString {
            append("Localización: $locDisplay")
            if (item.cuenta.isNotBlank()) append("\nCuenta: ${item.cuenta}")
            if (!item.descripcion.isNullOrBlank()) append("\n${item.descripcion}")
            if (!item.descripcionAtencion.isNullOrBlank()) append("\nAtención: ${item.descripcionAtencion}")
        }

        binding.tvVehiculo.text = "Camión: ${item.placa.ifBlank { item.vehiculoId }}"

        val estadoLabel = when (item.estado) {
            ProgramacionRepository.ESTADO_PENDIENTE -> "Pendiente"
            ProgramacionRepository.ESTADO_EN_ATENCION -> "En atención"
            ProgramacionRepository.ESTADO_ATENDIDA -> "Atendida"
            ProgramacionRepository.ESTADO_REABIERTA -> "Reabierta"
            ProgramacionRepository.ESTADO_CANCELADA -> "Cancelada"
            ProgramacionRepository.ESTADO_ELIMINADA -> "Eliminada"
            else -> item.estado
        }
        binding.chipEstado.text = estadoLabel
        val (fondo, texto) = when (item.estado) {
            ProgramacionRepository.ESTADO_PENDIENTE,
            ProgramacionRepository.ESTADO_REABIERTA -> R.color.state_warning to R.color.on_state_warning
            ProgramacionRepository.ESTADO_EN_ATENCION -> R.color.state_info to R.color.on_state_info
            ProgramacionRepository.ESTADO_ATENDIDA -> R.color.state_success to R.color.on_state_success
            else -> R.color.state_danger to R.color.on_state_danger
        }
        binding.chipEstado.setChipBackgroundColorResource(fondo)
        binding.chipEstado.setTextColor(ContextCompat.getColor(requireContext(), texto))
    }

    private fun configurarBotones(
        item: ProgramacionEntity,
        isSupervisor: Boolean,
        isTecnicoPrincipal: Boolean,
        tieneVehiculo: Boolean,
        repo: ProgramacionRepository
    ) {
        val esAtendible = item.estado in listOf(
            ProgramacionRepository.ESTADO_PENDIENTE,
            ProgramacionRepository.ESTADO_EN_ATENCION,
            ProgramacionRepository.ESTADO_REABIERTA
        )

        // ─── Botones técnico ─────────────────────────────────────────────────
        binding.layoutBotonesTecnico.isVisible = !isSupervisor

        binding.btnIniciar.isEnabled = !isSupervisor && tieneVehiculo && esAtendible &&
            item.estado in listOf(ProgramacionRepository.ESTADO_PENDIENTE, ProgramacionRepository.ESTADO_REABIERTA)

        binding.btnFinalizar.isEnabled = !isSupervisor && isTecnicoPrincipal &&
            item.estado in listOf(ProgramacionRepository.ESTADO_EN_ATENCION, ProgramacionRepository.ESTADO_REABIERTA)

        binding.btnReabrir.isEnabled = !isSupervisor && isTecnicoPrincipal &&
            item.estado == ProgramacionRepository.ESTADO_ATENDIDA

        // Solo se ofrecen las acciones que el estado permite.
        listOf(binding.btnIniciar, binding.btnFinalizar, binding.btnReabrir).forEach { it.isVisible = it.isEnabled }
        binding.tilMotivoReapertura.isVisible = binding.btnReabrir.isEnabled

        // Mostrar sección de atención solo si el técnico puede interactuar
        val puedeAtender = !isSupervisor && esAtendible
        binding.layoutDescripcionAtencion.isVisible = puedeAtender
        binding.checkGastoMateriales.isVisible = puedeAtender
        binding.layoutMateriales.isVisible = false
        binding.layoutEvidenciasAtencion.isVisible = puedeAtender
        binding.layoutTecnicos.isVisible = puedeAtender

        binding.checkGastoMateriales.setOnCheckedChangeListener { _, checked ->
            binding.layoutMateriales.isVisible = checked
        }

        // ─── Sección de atención (materiales / técnicos / evidencias) ────────
        materialesAdapter = LuminariaMaterialAdapter { material ->
            materialesSeleccionados.remove(material.codigo)
            materialesAdapter.submitList(materialesSeleccionados.values.toList())
        }
        binding.listMaterialesProgramacion.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = materialesAdapter
            setHasFixedSize(false)
            isNestedScrollingEnabled = false
        }

        binding.btnAgregarEvidenciaAtencion.setOnClickListener { evidenciasPicker.abrirSelector() }
        binding.btnSeleccionarTecnicos.setOnClickListener { mostrarSelectorTecnicos() }

        // ─── Botones supervisor ───────────────────────────────────────────────
        binding.layoutBotonesSupervisor.isVisible = isSupervisor &&
            item.estado !in listOf(ProgramacionRepository.ESTADO_CANCELADA, ProgramacionRepository.ESTADO_ELIMINADA)
        binding.tilMotivoCancelacion.isVisible = isSupervisor
        binding.tilMotivoEliminacion.isVisible = isSupervisor

        // ─── Acciones técnico ─────────────────────────────────────────────────
        binding.btnIniciar.setOnClickListener {
            val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                val db = AppDatabase.getInstance(requireContext())
                val user = db.usuarioDao().getByUid(currentUid)
                val nombre = listOfNotNull(user?.nombre, user?.apellidos).joinToString(" ").ifBlank { currentUid }
                repo.iniciarAtencion(item.programacionId, currentUid, nombre)
                    .onSuccess { dismissAllowingStateLoss() }
                    .onFailure { mostrarError(it.message) }
            }
        }

        binding.btnFinalizar.setOnClickListener {
            val descripcion = binding.etDescripcionAtencion.text?.toString().orEmpty()
            if (descripcion.isBlank()) {
                mostrarError("La descripción de atención es obligatoria.")
                return@setOnClickListener
            }
            val gastoMateriales = binding.checkGastoMateriales.isChecked
            val materiales = materialesSeleccionados.values.map { seleccion ->
                MaterialGastado(
                    codigo = seleccion.codigo,
                    nombre = seleccion.descripcion,
                    cantidad = seleccion.cantidad.toInt(),
                    unidad = unidadesPorCodigo[seleccion.codigo].orEmpty().ifBlank { "UND" }
                )
            }
            if (gastoMateriales && materiales.isEmpty()) {
                mostrarError("Debe agregar al menos un material del inventario.")
                return@setOnClickListener
            }

            val fotos = evidencias.map { it.uri }
            val tecnicos = tecnicosSeleccionados.values.toList()

            val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                repo.finalizarAtencion(item.programacionId, currentUid, descripcion, fotos, tecnicos, gastoMateriales, materiales)
                    .onSuccess {
                        descontarInventario(if (gastoMateriales) materiales else emptyList())
                        dismissAllowingStateLoss()
                    }
                    .onFailure { mostrarError(it.message) }
            }
        }

        binding.btnReabrir.setOnClickListener {
            val motivo = binding.etMotivoReapertura.text?.toString()
            val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                repo.reabrirOrden(item.programacionId, currentUid, motivo)
                    .onSuccess { dismissAllowingStateLoss() }
                    .onFailure { mostrarError(it.message) }
            }
        }

        // ─── Acciones supervisor ──────────────────────────────────────────────
        binding.btnCancelar.setOnClickListener {
            val motivo = binding.etMotivoCancelacion.text?.toString()
            val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                repo.cancelarOrden(item.programacionId, currentUid, motivo)
                    .onSuccess { dismissAllowingStateLoss() }
                    .onFailure { mostrarError(it.message) }
            }
        }

        binding.btnEliminar.setOnClickListener {
            val motivo = binding.etMotivoEliminacion.text?.toString()
            val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                repo.eliminarOrden(item.programacionId, currentUid, motivo)
                    .onSuccess { dismissAllowingStateLoss() }
                    .onFailure { mostrarError(it.message) }
            }
        }
    }

    // ─── Inventario del camión ────────────────────────────────────────────────

    /**
     * Resuelve el camión de la programación contra Room (mismas llaves alternas que
     * usa el resto de la app: vehiculoId, placa numérica, placa normalizada) y carga
     * su inventario para el selector de materiales.
     */
    private suspend fun cargarInventarioCamion(db: AppDatabase, item: ProgramacionEntity) {
        val dao = db.vehiculoDao()
        val porVehiculoId = dao.buscarPorVehiculoId(item.vehiculoId)
        val porPlacaLong = item.placa.filter { it.isDigit() }.toLongOrNull()?.let { dao.buscarPorPlaca(it) }
        val porPlacaNormalizada = if (porVehiculoId == null && porPlacaLong == null) {
            val objetivo = ProgramacionCuadrilla.normalizarPlaca(item.placa.ifBlank { item.vehiculoId })
            dao.getAll().firstOrNull { v ->
                objetivo.isNotBlank() && (
                    ProgramacionCuadrilla.normalizarPlaca(v.placaRaw) == objetivo ||
                        ProgramacionCuadrilla.normalizarPlaca(v.vehiculoId) == objetivo
                    )
            }
        } else null

        vehiculoLocal = porVehiculoId ?: porPlacaLong ?: porPlacaNormalizada
        val vehiculo = vehiculoLocal
        if (vehiculo == null) {
            binding.tilMaterialProgramacion.helperText = "No se encontró el camión en el inventario local."
            binding.actvMaterialProgramacion.isEnabled = false
            return
        }

        inventario = db.inventarioDao().obtenerPorVehiculo(vehiculo.id)
        unidadesPorCodigo = inventario.associate { itemInv ->
            itemInv.codigoMaterial to
                (db.materialDao().obtenerPorCodigo(itemInv.codigoMaterial)?.unidad.orEmpty())
        }
        if (inventario.isEmpty()) {
            binding.tilMaterialProgramacion.helperText = "El camión no tiene inventario cargado."
            binding.actvMaterialProgramacion.isEnabled = false
            return
        }

        val labels = inventario.map { itemInv ->
            "${itemInv.codigoMaterial} - ${itemInv.descripcionMaterial} (disp: ${formatCantidad(itemInv.cantidadDisponible)})"
        }
        val adapterInventario = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, labels)
        binding.actvMaterialProgramacion.setAdapter(adapterInventario)
        binding.actvMaterialProgramacion.setOnItemClickListener { _, _, position, _ ->
            val seleccion = adapterInventario.getItem(position).orEmpty()
            val codigo = seleccion.substringBefore(" - ").trim()
            val itemInv = inventario.firstOrNull { it.codigoMaterial == codigo } ?: return@setOnItemClickListener
            mostrarDialogoCantidad(itemInv)
            binding.actvMaterialProgramacion.setText("", false)
        }
    }

    private fun mostrarDialogoCantidad(itemInv: InventarioItemEntity) {
        val yaSeleccionada = materialesSeleccionados[itemInv.codigoMaterial]?.cantidad ?: 0.0
        val disponibleRestante = itemInv.cantidadDisponible - yaSeleccionada
        if (disponibleRestante <= 0) {
            mostrarError("No queda disponible de ${itemInv.descripcionMaterial}.")
            return
        }
        val (vista, input) = campoDeDialogo("Cantidad", InputType.TYPE_CLASS_NUMBER)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(itemInv.descripcionMaterial)
            .setMessage("Cantidad a usar (disponible: ${formatCantidad(disponibleRestante)})")
            .setView(vista)
            .setPositiveButton("Agregar") { _, _ ->
                val cantidad = input.text?.toString()?.toIntOrNull() ?: 0
                if (cantidad <= 0) {
                    mostrarError("Cantidad inválida.")
                    return@setPositiveButton
                }
                if (cantidad > disponibleRestante) {
                    mostrarError("Solo hay ${formatCantidad(disponibleRestante)} disponible(s).")
                    return@setPositiveButton
                }
                val existente = materialesSeleccionados[itemInv.codigoMaterial]
                materialesSeleccionados[itemInv.codigoMaterial] = LuminariaMaterialSeleccionado(
                    codigo = itemInv.codigoMaterial,
                    descripcion = itemInv.descripcionMaterial,
                    cantidad = (existente?.cantidad ?: 0.0) + cantidad
                )
                materialesAdapter.submitList(materialesSeleccionados.values.toList())
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Descuento real del inventario al finalizar, como hace registrarReparacionLuminaria. */
    private suspend fun descontarInventario(materiales: List<MaterialGastado>) {
        val vehiculo = vehiculoLocal ?: return
        if (materiales.isEmpty()) return
        val repo = RoomRepository.getInstance(requireContext().applicationContext)
        materiales.forEach { material ->
            repo.ajustarInventario(vehiculo.id, material.codigo, material.nombre, -material.cantidad.toDouble())
        }
    }

    // ─── Cuadrilla ────────────────────────────────────────────────────────────

    private suspend fun cargarCuadrilla(item: ProgramacionEntity) {
        val placa = item.cuadrillaAsignada?.takeIf { it.isNotBlank() }
            ?: item.placa.ifBlank { item.vehiculoId }
        miembrosCuadrilla = runCatching { ProgramacionCuadrilla.obtenerMiembros(placa) }
            .getOrElse { emptyList() }
        if (miembrosCuadrilla.isEmpty()) {
            binding.btnSeleccionarTecnicos.isEnabled = false
            binding.btnSeleccionarTecnicos.text = "Cuadrilla no disponible"
        }
    }

    private fun mostrarSelectorTecnicos() {
        if (miembrosCuadrilla.isEmpty()) return
        val nombres = miembrosCuadrilla.map { it.nombre }.toTypedArray()
        val marcados = miembrosCuadrilla.map { tecnicosSeleccionados.containsKey(it.uid) }.toBooleanArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Técnicos de la cuadrilla")
            .setMultiChoiceItems(nombres, marcados) { _, which, checked ->
                val miembro = miembrosCuadrilla[which]
                if (checked) {
                    tecnicosSeleccionados[miembro.uid] = TecnicoParticipante(miembro.uid, miembro.nombre)
                } else {
                    tecnicosSeleccionados.remove(miembro.uid)
                }
            }
            .setPositiveButton("Aceptar") { _, _ -> renderTecnicos() }
            .show()
    }

    private fun renderTecnicos() {
        binding.chipsTecnicos.removeAllViews()
        tecnicosSeleccionados.values.forEach { tecnico ->
            val chip = Chip(requireContext()).apply {
                text = tecnico.nombre
                isCloseIconVisible = true
                setOnCloseIconClickListener {
                    tecnicosSeleccionados.remove(tecnico.uid)
                    renderTecnicos()
                }
            }
            binding.chipsTecnicos.addView(chip)
        }
    }

    // ─── Evidencias ───────────────────────────────────────────────────────────

    private fun renderEvidencias() {
        ProgramacionEvidenciasUi.render(
            fragment = this,
            container = binding.containerEvidenciasAtencion,
            evidencias = evidencias,
            editable = true
        ) { evidencia ->
            evidencias.remove(evidencia)
            renderEvidencias()
        }
    }

    private fun formatCantidad(valor: Double): String =
        if (valor % 1.0 == 0.0) valor.toInt().toString() else valor.toString()

    private fun mostrarError(msg: String?) {
        val root = view ?: return
        Snackbar.make(root, msg ?: "Error", Snackbar.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_ID = "arg_programacion_id"

        fun newInstance(programacionId: String): ProgramacionDetalleBottomSheet =
            ProgramacionDetalleBottomSheet().apply {
                arguments = Bundle().apply { putString(ARG_ID, programacionId) }
            }
    }
}
