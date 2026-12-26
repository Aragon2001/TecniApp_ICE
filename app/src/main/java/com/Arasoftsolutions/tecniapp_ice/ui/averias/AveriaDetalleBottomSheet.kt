package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.jornada.HorasDeCaso
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.ColaboracionesDeCaso
import com.Arasoftsolutions.tecniapp_ice.ui.common.vibrarAlGuardar
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.ui.common.EvidenciaStore
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import com.bumptech.glide.Glide
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.LinearLayout
import android.widget.ImageView
import android.net.Uri
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.KeyEvent
import android.widget.ArrayAdapter
import android.widget.Filter
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioConVehiculo
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioItemEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MaterialEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MedidorEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.TecnicoEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetAveriaDetalleBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetMedidorMaterialBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.Arasoftsolutions.tecniapp_ice.ui.admin.MapCoordinatePickerBottomSheet.Companion.TAG
import com.Arasoftsolutions.tecniapp_ice.ui.materiales.MaterialMetadataRules
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
class AveriaDetalleBottomSheet : BottomSheetDialogFragment() {

    private var _b: BottomsheetAveriaDetalleBinding? = null
    private val b get() = _b!!
    private val vm: AveriasViewModel by viewModels({ requireParentFragment() })


    private lateinit var item: AveriaUI
    private var tipoSeleccionado: TipoAfectacion = TipoAfectacion.SECTOR
    private var medidorSeleccionado: MedidorEntity? = null
    private var clienteSeleccionado: String? = null
    private var suppressTipoListener = false
    private var materialesCatalogo: List<MaterialEntity> = emptyList()
    private var inventarioPorCodigo: Map<String, InventarioItemEntity> = emptyMap()
    private val materialesSeleccionados = linkedMapOf<String, MaterialUso>()
    private var tecnicosCatalogo: List<TecnicoEntity> = emptyList()
    private val tecnicosSeleccionados = linkedMapOf<String, TecnicoAtencion>()
    private val tecnicosQuitados = mutableSetOf<String>()
    private val horaFormatter = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { isLenient = false }
    private var inputsEditable = true
    private var finalInputsEnabled = false
    private var horaInicioEditable = false
    private var estadoActual: Estado = Estado.PENDIENTE
    private var habilitarEdicionResuelta = false
    private var snapshotEdicionResuelta: AveriaActionData? = null
    private var tieneCambiosEdicionResuelta = false
    private var persistDraftOnDestroy = true
    private var medidorLookupJob: Job? = null
    private var lastMedidorLookup: String? = null
    private var inventarioJob: Job? = null
    private var kilometrajeJob: Job? = null
    private var ultimoKmRegistrado: Double? = null
    private var vehiculosAdapter: ArrayAdapter<String>? = null
    private var vehiculosOpciones: List<String> = emptyList()
    private var vehiculoSeleccionado: String? = null
    private var tecnicosAdapter: TecnicoAdapter? = null
    private var materialAdapter: MaterialAdapter? = null
    private val evidencias = mutableListOf<EvidenciaFoto>()
    private var pendingCameraUri: Uri? = null

    private val galeriaLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        val contexto = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            addEvidencia(EvidenciaStore.copiar(contexto, uri, "evidencia_${item.id}"), "galeria")
        }
    }

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (!ok) return@registerForActivityResult
        pendingCameraUri?.let { addEvidencia(it, "camara") }
        pendingCameraUri = null
    }

    private enum class ValidationContext { NONE, INICIAR, RESOLVER }

    private inner class TecnicoAdapter(
        items: List<TecnicoEntity>
    ) : ArrayAdapter<TecnicoEntity>(requireContext(), android.R.layout.simple_dropdown_item_1line, items.toMutableList()) {
        private var base = items.toMutableList()
        private var filtrados = items.toMutableList()

        override fun getCount(): Int = filtrados.size
        override fun getItem(position: Int): TecnicoEntity? = filtrados.getOrNull(position)
        fun getObject(position: Int): TecnicoEntity = filtrados[position]

        fun updateData(nuevos: List<TecnicoEntity>) {
            base = nuevos.toMutableList()
            filtrados = nuevos.toMutableList()
            clear()
            addAll(filtrados)
            notifyDataSetChanged()
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = super.getView(position, convertView, parent)
            (view as TextView).text =
                "${filtrados[position].cedula} - ${filtrados[position].nombre}"
            return view
        }

        override fun getFilter(): Filter {
            return object : Filter() {
                override fun performFiltering(prefix: CharSequence?): FilterResults {
                    val query = prefix?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()
                    filtrados = if (query.isBlank()) {
                        base.toMutableList()
                    } else {
                        base.filter { t ->
                            val texto = "${t.cedula} ${t.nombre}".lowercase(Locale.getDefault())
                            query.split("\\s+".toRegex()).all { texto.contains(it) }
                        }.toMutableList()
                    }
                    return FilterResults().apply {
                        values = filtrados
                        count = filtrados.size
                    }
                }

                override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                    filtrados = when (val value = results?.values) {
                        is Collection<*> -> value.filterIsInstance<TecnicoEntity>().toMutableList()
                        is Array<*> -> value.filterIsInstance<TecnicoEntity>().toMutableList()
                        else -> base.toMutableList()
                    }
                    notifyDataSetChanged()
                }

                override fun convertResultToString(resultValue: Any?): CharSequence {
                    val tecnico = resultValue as? TecnicoEntity
                    return if (tecnico != null) "${tecnico.cedula} - ${tecnico.nombre}" else ""
                }
            }
        }
    }

    private inner class MaterialAdapter(
        items: List<MaterialEntity>
    ) : ArrayAdapter<MaterialEntity>(requireContext(), android.R.layout.simple_dropdown_item_1line, items.toMutableList()) {
        private var base = items.toMutableList()
        private var filtrados = items.toMutableList()

        override fun getCount(): Int = filtrados.size
        override fun getItem(position: Int): MaterialEntity? = filtrados.getOrNull(position)
        fun getObject(position: Int): MaterialEntity = filtrados[position]

        fun updateData(nuevos: List<MaterialEntity>) {
            base = nuevos.toMutableList()
            filtrados = nuevos.toMutableList()
            clear()
            addAll(filtrados)
            notifyDataSetChanged()
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = super.getView(position, convertView, parent)
            (view as TextView).text =
                "${filtrados[position].codigo} - ${filtrados[position].descripcion}"
            return view
        }

        override fun getFilter(): Filter {
            return object : Filter() {
                override fun performFiltering(prefix: CharSequence?): FilterResults {
                    val query = prefix?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()
                    filtrados = if (query.isBlank()) {
                        base.toMutableList()
                    } else {
                        base.filter { m ->
                            val texto = "${m.codigo} ${m.descripcion}".lowercase(Locale.getDefault())
                            query.split("\\s+".toRegex()).all { texto.contains(it) }
                        }.toMutableList()
                    }
                    return FilterResults().apply {
                        values = filtrados
                        count = filtrados.size
                    }
                }

                override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                    filtrados = when (val value = results?.values) {
                        is Collection<*> -> value.filterIsInstance<MaterialEntity>().toMutableList()
                        is Array<*> -> value.filterIsInstance<MaterialEntity>().toMutableList()
                        else -> base.toMutableList()
                    }
                    notifyDataSetChanged()
                }

                override fun convertResultToString(resultValue: Any?): CharSequence {
                    val mat = resultValue as? MaterialEntity
                    return if (mat != null) "${mat.codigo} - ${mat.descripcion}" else ""
                }
            }
        }
    }

    private fun parseLecturas(raw: String?): Pair<String?, String?> {
        if (raw.isNullOrBlank()) return null to null
        val parts = raw.split("|", limit = 2)
        val nueva = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val anterior = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return nueva to anterior
    }

    private fun buildLecturaPayload(nueva: String, anterior: String?): String {
        return if (anterior.isNullOrBlank()) nueva else "$nueva|$anterior"
        // Empaquetar lectura nueva y anterior en formato compacto
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isCancelable = false
        // Android puede cerrar la app mientras la cámara está abierta; sin esto la foto se perdía.
        pendingCameraUri = savedInstanceState?.getString(STATE_CAMERA_URI)?.let(Uri::parse)
        if (!::item.isInitialized) {
            item = extractItem()
        }
        // Inhabilitar cancelación por gestos o back del BottomSheet de detalle
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CAMERA_URI, pendingCameraUri?.toString())
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        dialog.setCanceledOnTouchOutside(false)
        dialog.behavior.isDraggable = false
        dialog.behavior.isHideable = false
        dialog.setOnKeyListener { _, keyCode, _ ->
            keyCode == KeyEvent.KEYCODE_BACK
        }
        dialog.setOnShowListener {
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            // Forzar el estado expandido para mostrar controles completos sin gestos
        }
        // Forzar cierre únicamente mediante el botón de la esquina
        return dialog
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = BottomsheetAveriaDetalleBinding.inflate(inflater, container, false)
        return b.root
    }


    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (!::item.isInitialized) {
            dismissAllowingStateLoss()
            return
        }
        val bloqueadaPorClor = item.estadoClor.equals("RESUELTA", true)

        val estadoInicial = if (bloqueadaPorClor) {
            Estado.RESUELTA
        } else {
            Estado.fromLabel(item.estado)
        }

        estadoActual = estadoInicial
        vm.resetMedidorEstado()
        val draft = vm.getDraft(item.id)
        tipoSeleccionado = draft?.tipoAfectacion ?: item.tipoAfectacion
        clienteSeleccionado = draft?.cliente ?: item.cliente
        evidencias.clear()
        evidencias.addAll(draft?.evidencias ?: item.evidencias)

        b.btnCerrar.setOnClickListener { dismissAllowingStateLoss() }
        b.btnAgregarEvidencia.setOnClickListener { abrirSelectorEvidencia() }
        renderEvidencias()
        setupResolvedEditChangeListeners()
        // Cerrar hoja únicamente mediante botón explícito

        b.etHoraInicio.setOnClickListener {
            if (!horaInicioEditable) return@setOnClickListener
            if (vehiculoSeleccionado.isNullOrBlank()) {
                b.tilVehiculo.error = getString(R.string.averia_error_vehiculo_requerido)
                Snackbar.make(b.root, R.string.averia_error_vehiculo_requerido, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            openTimePicker { h, m ->
                b.etHoraInicio.setText(String.format(Locale.getDefault(), "%02d:%02d", h, m))
            }
        }
        b.etHoraLlegada.setOnClickListener {
            if (!finalInputsEnabled) return@setOnClickListener
            openTimePicker { h, m ->
                b.etHoraLlegada.setText(String.format(Locale.getDefault(), "%02d:%02d", h, m))
            }
        }
        b.etHoraFin.setOnClickListener {
            if (!finalInputsEnabled) return@setOnClickListener
            openTimePicker { h, m ->
                b.etHoraFin.setText(String.format(Locale.getDefault(), "%02d:%02d", h, m))
            }
        }

        listOf(b.etHoraLlegada, b.etHoraInicio, b.etHoraFin).forEach { editText ->
            editText.inputType = InputType.TYPE_NULL
            editText.keyListener = null
            editText.showSoftInputOnFocus = false
            editText.setOnFocusChangeListener { view, hasFocus ->
                val canOpen = if (editText == b.etHoraInicio) horaInicioEditable else finalInputsEnabled
                if (hasFocus && canOpen) {
                    view.performClick()
                }
            }
        }
        b.etHoraLlegada.setOnLongClickListener {
            if (!finalInputsEnabled) return@setOnLongClickListener false
            b.etHoraLlegada.setText("")
            true
        }
        b.etHoraInicio.setOnLongClickListener {
            if (!horaInicioEditable) return@setOnLongClickListener false
            b.etHoraInicio.setText("")
            true
        }
        b.etHoraFin.setOnLongClickListener {
            if (!finalInputsEnabled) return@setOnLongClickListener false
            b.etHoraFin.setText("")
            true
        }

        bindHeader(estadoInicial)
        bindResumenes()
        bindInputs()
        if ((estadoInicial == Estado.ASIGNADA || estadoInicial == Estado.PENDIENTE) && b.etHoraInicio.text.isNullOrBlank()) {
            b.etHoraInicio.setText(horaFormatter.format(Date()))
        }
        setupTipoAfectacion()
        setupMedidorBusqueda()

        materialesSeleccionados.clear()
        val materialesIniciales = draft?.materiales ?: item.materialesDetalle
        materialesIniciales.forEach { materialesSeleccionados[it.codigo] = it }
        renderMateriales()

        tecnicosSeleccionados.clear()
        tecnicosQuitados.clear()
        tecnicosQuitados += draft?.tecnicosQuitados.orEmpty()
        // Quien se sumó al caso después de guardar el borrador también aparece.
        val tecnicosIniciales = item.tecnicosAtendieron + draft?.tecnicos.orEmpty()
        (tecnicosIniciales as List<*>).forEach { rawTecnico ->
            val tecnico = rawTecnico as? TecnicoAtencion ?: return@forEach
            val cedula = tecnico.cedula?.trim().orEmpty()
            val nombre = tecnico.nombre.trim()
            val key = cedula.takeIf { it.isNotBlank() } ?: nombre
            if (key.isNotBlank() && key !in tecnicosQuitados) {
                tecnicosSeleccionados[key] = tecnico.copy(nombre = nombre)
            }
        }
        renderTecnicos()

        // Vehículos asociados a la agencia del usuario
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                vm.vehiculosDisponibles.collectLatest { lista ->
                    val opcionesBase = lista.mapNotNull { v ->
                        v.placa.trim().takeIf { it.isNotEmpty() }
                    }.distinct()
                    vehiculosOpciones = opcionesBase
                    val adapter = vehiculosAdapter ?: ArrayAdapter(
                        requireContext(),
                        android.R.layout.simple_dropdown_item_1line,
                        mutableListOf<String>()
                    ).also {
                        vehiculosAdapter = it
                        b.actvVehiculo.setAdapter(it)
                        b.actvVehiculo.threshold = 0
                    }
                    adapter.clear()
                    adapter.addAll(opcionesBase)
                    adapter.notifyDataSetChanged()
                    // Pre-fill if not yet set
                    if (b.actvVehiculo.text.isNullOrBlank()) {
                        val prefill = vm.getDraft(item.id)?.vehiculo ?: item.vehiculo ?: vm.vehiculoPreferido()
                        opcionesBase.firstOrNull { VehiculoPlacaUtils.mismaPlaca(it, prefill) }?.let {
                            b.actvVehiculo.setText(it, false)
                            usarVehiculo(it)
                        }
                    }
                }
            }
        }

        setupMaterialesInventario()

// Técnicos con búsqueda libre y selección precisa
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            vm.tecnicosDisponibles.collectLatest { lista ->
                tecnicosCatalogo = lista
                val adapterTec = tecnicosAdapter ?: TecnicoAdapter(lista).also {
                    tecnicosAdapter = it
                    b.actvTecnico.setAdapter(it)
                }
                adapterTec.updateData(lista)
                b.actvTecnico.threshold = 1

                b.actvTecnico.setOnItemClickListener { _, _, position, _ ->
                    val tecnico = adapterTec.getObject(position)
                    agregarTecnico(tecnico)
                    b.actvTecnico.setText("", false)
                }
            }
        }


        // Asegurar teclado y foco en autocompletes
        b.actvMaterial.inputType = InputType.TYPE_CLASS_TEXT
        b.actvMaterial.isFocusable = true
        b.actvMaterial.isFocusableInTouchMode = true
        b.actvTecnico.inputType = InputType.TYPE_CLASS_TEXT
        b.actvTecnico.isFocusable = true
        b.actvTecnico.isFocusableInTouchMode = true


        val colaboraciones = ColaboracionesDeCaso(this, TipoTramo.AVERIA, item.id)
        colaboraciones.mostrarEn(b.listaColaboraciones)
        b.btnInvitarCuadrilla.setOnClickListener {
            val datos = datosValidos(ValidationContext.NONE) ?: return@setOnClickListener
            colaboraciones.invitar(
                titulo = getString(R.string.planilla_colab_averia, item.numero),
                lugar = datos.localizacion?.ifBlank { null } ?: item.direccion ?: item.agencia,
                inicio = datos.horaInicioMillis ?: item.horaAtencionInicio?.takeIf { it > 0 },
                fin = datos.horaFinalMillis ?: item.horaAtencionFinal?.takeIf { it > 0 }
            )
        }

        renderState()

    }

    private fun setupMaterialesInventario() {
        val adapterMat = MaterialAdapter(emptyList()).also { materialAdapter = it }
        b.actvMaterial.setAdapter(adapterMat)
        b.actvMaterial.threshold = 1
        b.actvMaterial.setOnItemClickListener { _, _, position, _ ->
            val material = adapterMat.getObject(position)
            b.actvMaterial.setText("", false)
            manejarSeleccionMaterial(material)
        }

        b.actvVehiculo.setOnItemClickListener { _, _, position, _ ->
            // El kilometraje propuesto era del vehículo anterior.
            if (estadoActual != Estado.EN_ATENCION && estadoActual != Estado.RESUELTA) b.etKmInicio.setText("")
            usarVehiculo(vehiculosOpciones.getOrNull(position))
            refreshResolvedEditionState()
        }
        // Campo no editable: click abre dropdown directamente
        b.actvVehiculo.setOnClickListener {
            if (b.actvVehiculo.isEnabled) b.actvVehiculo.showDropDown()
        }
        b.tilVehiculo.setEndIconOnClickListener {
            if (b.actvVehiculo.isEnabled) b.actvVehiculo.showDropDown()
        }

        // bindInputs ya eligió: borrador, vehículo del caso o el de la persona.
        usarVehiculo(vehiculoSeleccionado ?: item.vehiculo?.takeIf { it.isNotBlank() })
    }

    private fun actualizarInventario(placa: String?) {
        inventarioJob?.cancel()
        inventarioJob = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            vm.observarInventarioPorPlaca(placa).collectLatest { lista: List<InventarioConVehiculo> ->
                val items = lista.map { it.item }
                    .filter { it.cantidadDisponible > 0 }
                    .sortedBy { it.descripcionMaterial.ifBlank { it.codigoMaterial } }
                inventarioPorCodigo = items.associateBy { it.codigoMaterial }
                materialesCatalogo = items.map {
                    MaterialEntity(
                        codigo = it.codigoMaterial,
                        descripcion = it.descripcionMaterial
                    )
                }
                materialAdapter?.updateData(materialesCatalogo)
            }
        }
    }

    /** Todo lo que depende del vehículo cambia junto: inventario, kilometraje y horarios. */
    private fun usarVehiculo(placa: String?) {
        vehiculoSeleccionado = placa
        b.tilVehiculo.error = null
        actualizarInventario(placa)
        startKilometrajeObserver(placa)
        updateHorariosVisibility()
    }

    private fun updateHorariosVisibility() {
        if (_b == null) return
        val hayVehiculo = !vehiculoSeleccionado.isNullOrBlank()
        val showInicio = muestraInicio(estadoActual)
        val showHorarios = showInicio && hayVehiculo
        b.tvSeccionHorarios.isVisible = showHorarios
        b.cardHorarios.isVisible = showHorarios
        b.etHoraInicio.isEnabled = horaInicioEditable && hayVehiculo
        b.etKmInicio.isEnabled = horaInicioEditable && hayVehiculo
    }

    /** Al corregir una resuelta también se ven las horas y los kilómetros. */
    private fun muestraInicio(estado: Estado) = when (estado) {
        Estado.PENDIENTE, Estado.ASIGNADA, Estado.EN_ATENCION -> true
        Estado.RESUELTA -> habilitarEdicionResuelta
        Estado.ANULADA -> false
    }

    private fun startKilometrajeObserver(placa: String?) {
        kilometrajeJob?.cancel()
        kilometrajeJob = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            vm.observarUltimoKilometrajePorPlaca(placa).collectLatest { ultimo: Double? ->
                ultimoKmRegistrado = ultimo
                if (ultimo != null && b.etKmInicio.text.isNullOrBlank()) {
                    val texto = formatKilometraje(ultimo)
                    b.etKmInicio.setText(texto)
                    b.etKmInicio.setSelection(texto.length)
                }
            }
        }
    }

    private fun formatKilometraje(value: Double): String {
        return if (value % 1.0 == 0.0) {
            value.toInt().toString()
        } else {
            value.toString()
        }
    }

    private fun bindHeader(estado: Estado) {
        b.tvCaso.text = getString(R.string.averia_caso_format, item.numero)
        val bloqueadaPorClor = item.estadoClor.equals("RESUELTA", true)
        b.chipEstado.text = if (bloqueadaPorClor) "Resuelta (CLOR)" else item.estado

        val sobreFondo = ContextCompat.getColor(requireContext(), estado.sobreFondo())
        b.chipEstado.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(requireContext(), estado.fondo()))
        b.chipEstado.setTextColor(sobreFondo)
        b.lineaProgreso.isVisible = estado != Estado.ANULADA
        if (estado != Estado.ANULADA) b.lineaProgreso.irA(estado.ordinal)

        val emptyValue = getString(R.string.averia_pdf_empty_value)
        b.tvNise.text = item.nise.ifBlank { emptyValue }
        b.tvRegion.text = item.region.ifBlank { emptyValue }
        b.tvAgencia.text = item.agencia.ifBlank { emptyValue }

        val tipoTexto = when (item.tipoAfectacion) {
            TipoAfectacion.CLIENTE -> getString(R.string.averia_tipo_cliente)
            TipoAfectacion.SECTOR -> getString(R.string.averia_tipo_sector)
        }
        b.tvTipoAfectacion.text = tipoTexto
        val medidorNumero = item.numeroMedidor?.takeIf { it.isNotBlank() }
        b.tvMedidorActual.text = medidorNumero ?: getString(R.string.averia_medidor_sin_datos)
        val detalleParts = buildList {
            item.medidorPueblo?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_pueblo, it))
            }
            item.medidorCalle?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_calle, it))
            }
            item.medidorPoste?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_poste, it))
            }
            item.medidorMetros?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_metros, it))
            }
        }
        b.tvMedidorResumen.apply {
            text = detalleParts.joinToString(" • ")
            isVisible = detalleParts.isNotEmpty()
        }

        val cliente = item.cliente?.takeIf { it.isNotBlank() } ?: emptyValue
        b.tvCliente.apply {
            isVisible = true
            text = cliente
        }

        val hasCoords = item.lat != 0.0 && item.lng != 0.0
        b.cardMapaDireccion.isVisible = hasCoords
        if (hasCoords) {
            val mapUrl = AveriaStaticMapProvider.buildUrl(
                requireContext(),
                item.lat,
                item.lng,
                item.descripcion.takeIf { it.isNotBlank() } ?: item.id
            )
            mapUrl?.let { AveriaStaticMapProvider.loadInto(requireContext(), b.ivMapaPreview, it) }
        }
        b.btnDetalleVerMapa.apply {
            isVisible = hasCoords
            setOnClickListener {
                AveriaMapLauncher.show(
                    requireContext(),
                    item.lat,
                    item.lng,
                    item.descripcion.takeIf { it.isNotBlank() } ?: item.id
                ) {
                    Snackbar.make(b.root, R.string.averia_error_app_mapa, Snackbar.LENGTH_SHORT).show()
                }
            }
        }

        // Localización siempre visible en card principal
        b.tvLocalizacionLabel.isVisible = true
        b.tvLocalizacionPrincipal.isVisible = true
        ponerLugar(item.localizacion.orEmpty(), item.direccion.orEmpty())

        val fechaEvento = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(item.fechaMillis)
        b.tvFechaDetalle.text = fechaEvento
        b.tvRestablecido.text = item.restablecido(requireContext()) { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(it) }
        bindRegistrada()
        fichaServicio.mostrar(item)
        bindIce()
    }

    private fun ponerLugar(localizacion: String, direccion: String) {
        b.tvLocalizacionPrincipal.text = ReglasRotulo.codigo(localizacion).ifEmpty { localizacion.ifBlank { "—" } }
        b.tvDireccionLabel.isVisible = direccion.isNotBlank()
        b.tvDireccionGps.isVisible = direccion.isNotBlank()
        b.tvDireccionGps.text = direccion
    }

    private val fichaServicio by lazy { FichaServicioView(this, b.contenedorFicha, ::ponerLugar) }

    /** Lo que el ICE escribe en Aranda sobre el avance del caso. */
    private fun bindIce() {
        val formato = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        b.contenedorIce.removeAllViews()
        val datos = listOf("Estado en el ICE" to item.estadoIce, "Salida del vehículo" to item.salidaIce?.let(formato::format))
        if (datos.any { !it.second.isNullOrBlank() }) b.contenedorIce.tarjeta { pares(datos) }
    }

    /** Quién la registró y el número oficial, que puede llegar después. */
    private fun bindRegistrada() {
        val vacio = getString(R.string.averia_pdf_empty_value)
        b.cardRegistrada.isVisible = item.manual
        b.tvRegistradaPor.text = item.registradaPor?.ifBlank { null } ?: vacio
        b.tvNumeroIce.text = item.numeroIce?.ifBlank { null } ?: vacio
        b.btnNumeroIce.isVisible = !item.estadoClor.equals("RESUELTA", true)
        b.btnNumeroIce.setText(if (item.numeroIce.isNullOrBlank()) R.string.averia_numero_agregar else R.string.averia_numero_corregir)
        b.btnNumeroIce.setOnClickListener { pedirNumeroIce() }
    }

    private fun pedirNumeroIce() {
        val (vista, campo) = campoDeDialogo(getString(R.string.averia_numero_ice), InputType.TYPE_CLASS_TEXT, item.numeroIce.orEmpty())
        val dialogo = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.averia_numero_ice).setMessage(R.string.averia_numero_conserva).setView(vista)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.planilla_guardar, null).show()
        dialogo.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val numero = campo.text.toString().trim()
            val til = campo.parent.parent as? com.google.android.material.textfield.TextInputLayout
            NuevaAveria.revisarNumeroIce(numero)?.let { til?.error = it; return@setOnClickListener }
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                try {
                    vm.cambiarNumeroIce(item.id, numero)
                } catch (e: IllegalStateException) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    til?.error = e.message
                    return@launch
                }
                item = item.copy(numeroIce = numero, descripcion = "Avería #${numero.ifEmpty { item.id }}")
                b.tvCaso.text = getString(R.string.averia_caso_format, item.numero)
                bindRegistrada()
                dialogo.dismiss()
                Snackbar.make(b.root, R.string.averia_numero_guardado, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun bindResumenes() {
        val emptyValue = getString(R.string.averia_pdf_empty_value)
        val causaDisplay = item.causa
        val obsDisplay = item.observaciones

        b.tvCausaActual.text = causaDisplay.ifBlank { emptyValue }
        b.tvObservacionesActuales.text = obsDisplay.ifBlank { emptyValue }
        b.cardCausaClor.isVisible = true
        b.cardObservacionesClor.isVisible = true
        b.tvSeccionClor.isVisible = true
        b.tvCausaClor.text = item.causaClor?.ifBlank { emptyValue } ?: emptyValue
        b.tvObservacionesClor.text = item.observacionesClor?.ifBlank { emptyValue } ?: emptyValue

        val localizacion = item.localizacion?.takeIf { it.isNotBlank() } ?: emptyValue
        val detalleParts = buildList {
            item.medidorPueblo?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_pueblo, it))
            }
            item.medidorCalle?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_calle, it))
            }
            item.medidorPoste?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_poste, it))
            }
            item.medidorMetros?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_metros, it))
            }
        }
    }

    private fun bindInputs() {
        val draft = vm.getDraft(item.id)
        val vehiculo = draft?.vehiculo ?: item.vehiculo ?: vm.vehiculoPreferido()
        b.etLocalizacion.setText(draft?.localizacion ?: item.localizacion.orEmpty())

        // causa/obs start blank when first attending; show saved values when in atención or resuelta
        val esNuevaAtencion = estadoActual == Estado.PENDIENTE || estadoActual == Estado.ASIGNADA
        if (esNuevaAtencion && draft == null) {
            b.etCausa.setText("")
            b.etObs.setText("")
        } else {
            b.etCausa.setText(draft?.causa ?: item.causa)
            b.etObs.setText(draft?.observaciones ?: item.observaciones)
        }

        if (!vehiculo.isNullOrBlank() && b.actvVehiculo.text.isNullOrBlank()) {
            vehiculoSeleccionado = vehiculo.trim()
            b.actvVehiculo.setText(vehiculo.trim(), false)
        }
        b.etHoraLlegada.setText(draft?.horaLlegada ?: formatHora(item.horaLlegada))
        b.etHoraInicio.setText(draft?.horaInicio ?: formatHora(item.horaAtencionInicio))
        b.etHoraFin.setText(draft?.horaFinal ?: formatHora(item.horaAtencionFinal))
        b.etKmLlegada.setText(draft?.kmLlegada ?: item.kilometrajeLlegada?.let(::formatKilometraje).orEmpty())
        b.etKmInicio.setText(draft?.kmInicio ?: item.kilometrajeInicio?.let(::formatKilometraje).orEmpty())
        b.etKmFinal.setText(draft?.kmFinal ?: item.kilometrajeFinal?.let(::formatKilometraje).orEmpty())
        b.etMedidor.setText(draft?.numeroMedidor ?: item.numeroMedidor.orEmpty())
        b.tilCausa.error = null
        b.etCausa.doAfterTextChanged { b.tilCausa.error = null }
    }

    private fun setupTipoAfectacion() {
        suppressTipoListener = true
        b.toggleTipoAfectacion.check(
            if (tipoSeleccionado == TipoAfectacion.CLIENTE) b.btnTipoCliente.id else b.btnTipoSector.id
        )
        suppressTipoListener = false
        b.toggleTipoAfectacion.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressTipoListener) return@addOnButtonCheckedListener
            tipoSeleccionado = if (checkedId == b.btnTipoCliente.id) {
                TipoAfectacion.CLIENTE
            } else {
                TipoAfectacion.SECTOR
            }
            if (tipoSeleccionado == TipoAfectacion.SECTOR) {
                medidorSeleccionado = null
                clienteSeleccionado = item.cliente
                vm.resetMedidorEstado()
                b.etMedidor.setText("")
                b.etLocalizacion.setText("")
            }
            refreshResolvedEditionState()
            updateTipoSection()
            renderState()
        }
        updateTipoSection()
        renderState()
    }

    private fun setupMedidorBusqueda() {
        b.tilMedidor.setEndIconOnClickListener {
            if (!inputsEditable) return@setEndIconOnClickListener
            if (tipoSeleccionado != TipoAfectacion.CLIENTE) {
                b.tilMedidor.error = getString(R.string.averia_medidor_error_tipo)
                return@setEndIconOnClickListener
            }
            val numero = b.etMedidor.text?.toString()?.trim().orEmpty()
            if (numero.isEmpty()) {
                b.tilMedidor.error = getString(R.string.averia_medidor_error_requerido)
                return@setEndIconOnClickListener
            }
            b.tilMedidor.error = null
            b.tilMedidor.helperText = null
            lastMedidorLookup = numero
            vm.buscarMedidor(numero)
            // Validar estado del medidor antes de lanzar la búsqueda
        }
        b.etMedidor.doAfterTextChanged {
            if (it.isNullOrBlank()) {
                medidorLookupJob?.cancel()
                lastMedidorLookup = null
                medidorSeleccionado = null
                clienteSeleccionado = item.cliente
                b.tilMedidor.error = null
                b.tilMedidor.helperText = null
                if (tipoSeleccionado == TipoAfectacion.CLIENTE) {
                    b.etLocalizacion.setText("")
                    renderMedidorInfo(null)
                }
                return@doAfterTextChanged
            }
            if (!inputsEditable || tipoSeleccionado != TipoAfectacion.CLIENTE) return@doAfterTextChanged
            val numero = it.toString().trim()
            if (numero.isBlank() || numero == lastMedidorLookup) return@doAfterTextChanged
            medidorLookupJob?.cancel()
            medidorLookupJob = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                delay(600)
                val current = b.etMedidor.text?.toString()?.trim().orEmpty()
                if (current.isBlank() || current != numero) return@launch
                if (!inputsEditable || tipoSeleccionado != TipoAfectacion.CLIENTE) return@launch
                lastMedidorLookup = current
                b.tilMedidor.error = null
                b.tilMedidor.helperText = null
                vm.buscarMedidor(current)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            vm.medidorEstado.collectLatest { state ->
                when (state) {
                    MedidorLookupState.Idle -> {
                        b.tilMedidor.isEndIconVisible = inputsEditable && tipoSeleccionado == TipoAfectacion.CLIENTE
                        if (tipoSeleccionado == TipoAfectacion.CLIENTE) {
                            b.tilMedidor.error = null
                            b.tilMedidor.helperText = null
                        }
                    }
                    MedidorLookupState.Loading -> {
                        b.tilMedidor.isEndIconVisible = false
                        b.tilMedidor.error = null
                        b.tilMedidor.helperText = getString(R.string.averia_medidor_busqueda)
                    }
                    is MedidorLookupState.Success -> {
                        medidorSeleccionado = state.medidor
                        clienteSeleccionado = state.medidor.cliente?.trim().takeIf { !it.isNullOrBlank() }
                            ?: clienteSeleccionado
                        b.tilMedidor.isEndIconVisible = inputsEditable && tipoSeleccionado == TipoAfectacion.CLIENTE
                        b.tilMedidor.error = null
                        b.tilMedidor.helperText = getString(
                            R.string.averia_medidor_encontrado,
                            state.medidor.medidorNumber
                        )
                        b.btnLimpiarMedidor.isVisible = inputsEditable
                        lastMedidorLookup = state.medidor.medidorNumber.trim()
                        val numero = state.medidor.medidorNumber.takeIf { it.isNotBlank() }
                        if (!numero.isNullOrBlank()) {
                            b.etMedidor.setText(numero)
                            b.etMedidor.setSelection(numero.length)
                        }
                        state.medidor.localizacion?.toString()?.takeIf { it.isNotBlank() }?.let { loc ->
                            if (b.etLocalizacion.text.isNullOrBlank()) {
                                b.etLocalizacion.setText(loc)
                            }
                        }
                        if (tipoSeleccionado != TipoAfectacion.CLIENTE) {
                            suppressTipoListener = true
                            b.toggleTipoAfectacion.check(b.btnTipoCliente.id)
                            suppressTipoListener = false
                            tipoSeleccionado = TipoAfectacion.CLIENTE
                        }
                        renderMedidorInfo(state.medidor)
                        updateTipoSection()
                    }
                    is MedidorLookupState.NotFound -> {
                        medidorSeleccionado = null
                        b.tilMedidor.isEndIconVisible = inputsEditable && tipoSeleccionado == TipoAfectacion.CLIENTE
                        b.tilMedidor.helperText = null
                        b.tilMedidor.error = getString(R.string.averia_medidor_no_encontrado, state.numero)
                    }
                    is MedidorLookupState.Error -> {
                        b.tilMedidor.isEndIconVisible = inputsEditable && tipoSeleccionado == TipoAfectacion.CLIENTE
                        b.tilMedidor.helperText = null
                        b.tilMedidor.error = state.message.ifBlank {
                            getString(R.string.medidor_estado_error_generico)
                        }
                    }
                }
            }
        }

        b.btnLimpiarMedidor.setOnClickListener {
            limpiarMedidor()
        }

        renderMedidorInfo(if (tipoSeleccionado == TipoAfectacion.CLIENTE) medidorSeleccionado else null)
    }

    private fun limpiarMedidor() {
        medidorLookupJob?.cancel()
        lastMedidorLookup = null
        medidorSeleccionado = null
        clienteSeleccionado = item.cliente
        b.etMedidor.setText("")
        b.etLocalizacion.setText("")
        b.tilMedidor.error = null
        b.tilMedidor.helperText = null
        b.btnLimpiarMedidor.isVisible = false
        vm.resetMedidorEstado()
        renderMedidorInfo(null)
    }

    private fun setupResolvedEditChangeListeners() {
        val trackedTextFields = listOf(
            b.etLocalizacion,
            b.etCausa,
            b.etObs,
            b.etHoraLlegada,
            b.etHoraInicio,
            b.etHoraFin,
            b.etKmLlegada,
            b.etKmInicio,
            b.etKmFinal,
            b.etMedidor
        )
        trackedTextFields.forEach { input ->
            input.doAfterTextChanged { refreshResolvedEditionState() }
        }
        b.actvVehiculo.doAfterTextChanged { refreshResolvedEditionState() }
    }

    private fun refreshResolvedEditionState() {
        if (_b == null) return
        val isResolvedEditing = estadoActual == Estado.RESUELTA && habilitarEdicionResuelta
        if (!isResolvedEditing) {
            tieneCambiosEdicionResuelta = false
            snapshotEdicionResuelta = null
            return
        }
        val current = collectFormData(ValidationContext.NONE)?.normalizedForDiff() ?: run {
            tieneCambiosEdicionResuelta = false
            b.btnResolver.isEnabled = false
            return
        }
        val base = snapshotEdicionResuelta ?: run {
            snapshotEdicionResuelta = current
            current
        }
        tieneCambiosEdicionResuelta = current != base
        b.btnResolver.isEnabled = tieneCambiosEdicionResuelta
    }

    private fun AveriaActionData.normalizedForDiff(): AveriaActionData {
        return copy(
            materiales = materiales.sortedBy { it.codigo },
            tecnicos = tecnicos.sortedWith(compareBy(TecnicoAtencion::cedula, TecnicoAtencion::nombre)),
            evidencias = evidencias.sortedBy { it.uri },
            tecnicosQuitados = emptySet()
        )
    }

    private fun updateTipoSection() {
        if (_b == null) return
        suppressTipoListener = true
        b.toggleTipoAfectacion.check(
            if (tipoSeleccionado == TipoAfectacion.CLIENTE) b.btnTipoCliente.id else b.btnTipoSector.id
        )
        suppressTipoListener = false
        val esCliente = tipoSeleccionado == TipoAfectacion.CLIENTE
        b.cardMedidorInput.isVisible = esCliente
        b.tilMedidor.isVisible = esCliente
        b.tilMedidor.isEndIconVisible = esCliente && b.tilMedidor.isEnabled
        if (!esCliente) {
            b.tilMedidor.error = null
            b.tilMedidor.helperText = null
        }
        renderMedidorInfo(if (esCliente) medidorSeleccionado else null)
    }

    private fun renderMedidorInfo(medidor: MedidorEntity?) {
        if (_b == null) return
        val esCliente = tipoSeleccionado == TipoAfectacion.CLIENTE
        val emptyValue = getString(R.string.averia_pdf_empty_value)
        val tipoLabel = when (tipoSeleccionado) {
            TipoAfectacion.CLIENTE -> getString(R.string.averia_tipo_cliente)
            TipoAfectacion.SECTOR -> getString(R.string.averia_tipo_sector)
        }
        b.tvTipoAfectacion.text = tipoLabel
        val clienteTexto = when {
            medidor?.cliente?.isNotBlank() == true -> medidor.cliente!!.trim()
            clienteSeleccionado?.isNotBlank() == true -> clienteSeleccionado!!.trim()
            item.cliente?.isNotBlank() == true -> item.cliente!!.trim()
            else -> emptyValue
        }
        b.tvCliente.text = clienteTexto.ifBlank { emptyValue }
        b.tvMedidorCliente.apply {
            text = clienteTexto.ifBlank { emptyValue }
            isVisible = esCliente && clienteTexto.isNotBlank()
        }
        val localizacionTexto = medidor?.localizacion?.toString()?.takeIf { it.isNotBlank() }
            ?: b.etLocalizacion.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: item.localizacion?.takeIf { it.isNotBlank() }
        b.tvMedidorLocalizacion.apply {
            text = localizacionTexto ?: emptyValue
            isVisible = esCliente && !localizacionTexto.isNullOrBlank()
        }
        val detalleParts = buildList {
            val pueblo = medidor?.pueblo?.takeIf { it.isNotBlank() } ?: item.medidorPueblo
            if (!pueblo.isNullOrBlank()) add(getString(R.string.averia_medidor_pueblo, pueblo))
            val calle = medidor?.calle?.takeIf { it.isNotBlank() } ?: item.medidorCalle
            if (!calle.isNullOrBlank()) add(getString(R.string.averia_medidor_calle, calle))
            val poste = medidor?.poste?.takeIf { it.isNotBlank() } ?: item.medidorPoste
            if (!poste.isNullOrBlank()) add(getString(R.string.averia_medidor_poste, poste))
            val metros = medidor?.metros?.takeIf { it.isNotBlank() } ?: item.medidorMetros
            if (!metros.isNullOrBlank()) add(getString(R.string.averia_medidor_metros, metros))
        }
        val numero = medidor?.medidorNumber?.takeIf { it.isNotBlank() } ?: item.numeroMedidor
        b.tvMedidorActual.text = numero?.takeIf { it.isNotBlank() }
            ?: getString(R.string.averia_medidor_sin_datos)
        b.tvMedidorResumen.isVisible = false
        b.tvMedidorDetalle.apply {
            text = detalleParts.joinToString(" • ")
            isVisible = esCliente && detalleParts.isNotEmpty()
        }

        // Ocultar medidor y cliente en card principal cuando afectación es SECTOR
        b.layoutMedidorCardPrincipal.isVisible = esCliente
        b.layoutClienteCardPrincipal.isVisible = esCliente
    }

private fun renderState() {
    val uid = vm.usuarioActual.value?.uid
    val clorResuelta = item.estadoClor.equals("RESUELTA", true)
    val regionMismatch = !vm.isSubregionAllowed(item)

    val estado = if (clorResuelta) Estado.RESUELTA else Estado.fromLabel(item.estado)
    estadoActual = estado

    val ownerUid = item.ownerUidFor(estado)
    val placaUsuario = vm.usuarioActual.value?.placaVehiculo?.trim()
    val placaAveria = item.vehiculo?.trim().orEmpty()
    val pertenecePorVehiculo =
                placaAveria.isNotBlank() && VehiculoPlacaUtils.mismaPlaca(placaUsuario, placaAveria)
    val tieneAsignacion = !ownerUid.isNullOrBlank() || placaAveria.isNotBlank()
    val pertenece = (uid != null && ownerUid == uid) || pertenecePorVehiculo
    val asignadaAOtro =
        if (!ownerUid.isNullOrBlank()) {
            tieneAsignacion && (uid == null || (ownerUid != uid && !pertenecePorVehiculo))
        } else {
            placaAveria.isNotBlank() && !pertenecePorVehiculo
        }

    if (estado != Estado.RESUELTA) habilitarEdicionResuelta = false

    val puedeEditarInicio = !regionMismatch && !clorResuelta && !asignadaAOtro &&
        (
            estado == Estado.PENDIENTE ||
                estado == Estado.ASIGNADA ||
                (estado == Estado.EN_ATENCION && pertenece) ||
                (estado == Estado.RESUELTA && pertenece && habilitarEdicionResuelta)
            )

    val puedeEditarCompleto = !regionMismatch && !clorResuelta &&
        (estado == Estado.EN_ATENCION || (estado == Estado.RESUELTA && habilitarEdicionResuelta)) && pertenece && !asignadaAOtro

    applyInputStateForRules(
        estado = estado,
        puedeEditarInicio = puedeEditarInicio,
        puedeEditarCompleto = puedeEditarCompleto
    )

    configureButtonsForRules(
        estado = estado,
        pertenece = pertenece,
        asignadaAOtro = asignadaAOtro,
        clorResuelta = clorResuelta,
        regionMismatch = regionMismatch
    )
}

private fun applyInputStateForRules(
    estado: Estado,
    puedeEditarInicio: Boolean,
    puedeEditarCompleto: Boolean
) {
    val showInicio = muestraInicio(estado)
    val showCompleto = estado == Estado.EN_ATENCION || estado == Estado.RESUELTA
    val esResuelta = estado == Estado.RESUELTA
    val enEdicionResuelta = esResuelta && habilitarEdicionResuelta

    inputsEditable = puedeEditarCompleto
    finalInputsEnabled = puedeEditarCompleto
    horaInicioEditable = puedeEditarInicio

    // Vehículo: card visible (excepto ANULADA), selector deshabilitado fuera de PENDIENTE/ASIGNADA
    val puedeSeleccionarVehiculo = puedeEditarInicio && (estado == Estado.PENDIENTE || estado == Estado.ASIGNADA)
    b.cardVehiculo.isVisible = estado != Estado.ANULADA
    b.tilVehiculo.isVisible = estado != Estado.ANULADA
    b.tvVehiculoAsignado.isVisible = false
    b.actvVehiculo.isEnabled = puedeSeleccionarVehiculo

    // Técnicos y materiales: visible en EN_ATENCION/RESUELTA, pero editables no cuando resuelta sin edición
    b.tvSeccionTecnicos.isVisible = showCompleto
    b.cardTecnicos.isVisible = showCompleto
    b.cardMateriales.isVisible = showCompleto && !esResuelta
    b.cardEvidencias.isVisible = showCompleto
    b.tvSeccionRegistro.isVisible = showCompleto
    // Ocultar tipo afectación y medidor cuando está resuelta
    b.cardTipoAfectacion.isVisible = showCompleto && !esResuelta
    b.cardMedidorInput.isVisible = showCompleto && !esResuelta && tipoSeleccionado == TipoAfectacion.CLIENTE
    b.cardLocalizacionInput.isVisible = showCompleto
    b.cardDetallesAtencion.isVisible = showCompleto
    b.tvHorarioInicioLabel.isVisible = showInicio
    b.rowHorarioInicio.isVisible = showInicio
    b.tvHorarioLlegadaLabel.isVisible = showCompleto
    b.rowHorarioLlegada.isVisible = showCompleto
    b.tvHorarioFinalLabel.isVisible = showCompleto
    b.rowHorarioFinal.isVisible = showCompleto

    b.toggleTipoAfectacion.isVisible = showCompleto && !esResuelta
    b.toggleTipoAfectacion.isEnabled = puedeEditarCompleto
    b.btnTipoCliente.isEnabled = puedeEditarCompleto
    b.btnTipoSector.isEnabled = puedeEditarCompleto
    // Ocultar búsqueda de técnico y material cuando resuelta (sin edición)
    b.tilTecnicoBuscar.isVisible = showCompleto && (!esResuelta || enEdicionResuelta)
    b.tilMaterialBuscar.isVisible = showCompleto && !esResuelta
    b.tilMedidor.isVisible = showCompleto && !esResuelta && tipoSeleccionado == TipoAfectacion.CLIENTE
    b.tilLocalizacion.isVisible = showCompleto
    b.tilCausa.isVisible = showCompleto
    b.tilObs.isVisible = showCompleto
    b.tilHoraLlegada.isVisible = showCompleto
    b.tilHoraFinal.isVisible = showCompleto
    b.tilKmLlegada.isVisible = showCompleto
    b.tilKmFinal.isVisible = showCompleto

    b.tilHoraInicio.isVisible = showInicio
    b.tilKmInicio.isVisible = showInicio

    // Botón agregar evidencia: ocultar cuando resuelta sin edición habilitada
    b.btnAgregarEvidencia.isVisible = !esResuelta || enEdicionResuelta
    b.btnLimpiarMedidor.isVisible = inputsEditable && medidorSeleccionado != null

    fun TextInputLayout.setEnabledDeep(enabled: Boolean) {
        isEnabled = enabled
        editText?.isEnabled = enabled
        editText?.isFocusable = enabled
        editText?.isFocusableInTouchMode = enabled
    }

    b.tilTecnicoBuscar.setEnabledDeep(puedeEditarCompleto)
    b.tilMaterialBuscar.setEnabledDeep(puedeEditarCompleto)
    b.tilMedidor.setEnabledDeep(puedeEditarCompleto && tipoSeleccionado == TipoAfectacion.CLIENTE)
    b.tilLocalizacion.setEnabledDeep(puedeEditarCompleto)
    b.tilCausa.setEnabledDeep(puedeEditarCompleto)
    b.tilObs.setEnabledDeep(puedeEditarCompleto)
    b.tilHoraLlegada.setEnabledDeep(puedeEditarCompleto)
    b.tilHoraFinal.setEnabledDeep(puedeEditarCompleto)
    b.tilKmLlegada.setEnabledDeep(puedeEditarCompleto)
    b.tilKmFinal.setEnabledDeep(puedeEditarCompleto)

    b.tilHoraInicio.setEnabledDeep(puedeEditarInicio)
    b.tilKmInicio.setEnabledDeep(puedeEditarInicio)

    b.actvTecnico.isEnabled = puedeEditarCompleto
    b.actvMaterial.isEnabled = puedeEditarCompleto
    b.chipGroupTecnicos.isEnabled = puedeEditarCompleto
    b.btnInvitarCuadrilla.isVisible = showCompleto && puedeEditarCompleto
    b.chipGroupMateriales.isEnabled = puedeEditarCompleto
    b.btnAgregarEvidencia.isEnabled = puedeEditarCompleto

    // Horas y km: panel completo oculto si no hay vehículo seleccionado
    val hayVehiculo = !vehiculoSeleccionado.isNullOrBlank()
    val showHorarios = showInicio && hayVehiculo
    b.tvSeccionHorarios.isVisible = showHorarios
    b.cardHorarios.isVisible = showHorarios
    b.etHoraInicio.isEnabled = puedeEditarInicio && hayVehiculo
    b.etKmInicio.isEnabled = puedeEditarInicio && hayVehiculo

    renderTecnicos()
    renderMateriales()
}

private fun configureButtonsForRules(
    estado: Estado,
    pertenece: Boolean,
    asignadaAOtro: Boolean,
    clorResuelta: Boolean,
    regionMismatch: Boolean
) {
    // Reset
    b.btnAsignar.isVisible = false
    b.btnAtender.isVisible = false
    b.btnResolver.isVisible = false
    b.btnAnular.isVisible = false
    b.btnEditar.isVisible = false
    b.btnExportar.isVisible = false
    b.btnEliminar.isVisible = false
    b.btnRevertirPendiente.isVisible = false

    if (regionMismatch) return

    // Regla global: CLOR resuelta = solo lectura (solo exportar + cerrar)
    if (clorResuelta) {
        b.btnExportar.isVisible = false
        b.btnExportar.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { PdfGenerator.exportAveria(requireContext(), item) }
        }
        return
    }

    // Asignada a otro: bottomsheet sin acciones
    if (asignadaAOtro) return

    when (estado) {
        Estado.PENDIENTE -> {
            // BottomSheet: Atender + Anular (NO asignar)
            b.btnAtender.isVisible = true
            b.btnAtender.text = getString(R.string.averia_iniciar_atencion)
            b.btnAtender.setOnClickListener {
                val data = datosValidos(ValidationContext.INICIAR) ?: return@setOnClickListener
                vm.onAtender(item, data)
                b.root.vibrarAlGuardar()
                applyAtencionLocal(data)
            }

            b.btnAnular.isVisible = true
            b.btnAnular.setOnClickListener {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.averia_anular_confirm_title)
                    .setMessage(R.string.averia_anular_confirm_message)
                    .setPositiveButton(R.string.averia_anular_confirm_positive) { _, _ ->
                        vm.onAnularPendiente(item)
                        dismissAllowingStateLoss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        Estado.ASIGNADA -> {
            // BottomSheet: sin edición, solo Atender + Eliminar asignación (si pertenece)
            b.btnAtender.isVisible = true
            b.btnAtender.text = getString(R.string.averia_iniciar_atencion)
            b.btnAtender.isEnabled = pertenece
            b.btnAtender.setOnClickListener {
                if (!pertenece) return@setOnClickListener
                val data = datosValidos(ValidationContext.INICIAR) ?: return@setOnClickListener
                vm.onAtender(item, data)
                b.root.vibrarAlGuardar()
                applyAtencionLocal(data)
            }

            b.btnAsignar.isVisible = true
            b.btnAsignar.text = getString(R.string.averia_eliminar_asignacion)
            b.btnAsignar.isEnabled = pertenece
            b.btnAsignar.setOnClickListener {
                if (!pertenece) return@setOnClickListener
                vm.onToggleAsignacion(item)
                dismissAllowingStateLoss()
            }
        }

        Estado.EN_ATENCION -> {
            // Resolver (guardar) solo si pertenece
            b.btnResolver.isVisible = true
            b.btnResolver.text = getString(R.string.averia_guardar_resolucion)
            b.btnResolver.isEnabled = pertenece
            b.btnResolver.setOnClickListener {
                if (!pertenece) return@setOnClickListener
                val data = datosValidos(ValidationContext.RESOLVER) ?: return@setOnClickListener
                vm.onResolver(item, data)
                b.root.vibrarAlGuardar()
                persistDraftOnDestroy = false
                dismissAllowingStateLoss()
            }
        }

        Estado.RESUELTA -> {
            // Resuelta por app y propia: mostrar botón Editar para habilitar cambios.
            b.btnEditar.isVisible = pertenece && !habilitarEdicionResuelta
            b.btnEditar.isEnabled = pertenece
            b.btnEditar.setOnClickListener {
                if (!pertenece) return@setOnClickListener
                habilitarEdicionResuelta = true
                snapshotEdicionResuelta = collectFormData(ValidationContext.NONE)?.normalizedForDiff()
                tieneCambiosEdicionResuelta = false
                renderState()
            }

            b.btnResolver.isVisible = pertenece && habilitarEdicionResuelta
            b.btnResolver.text = getString(R.string.averia_guardar_resolucion)
            b.btnResolver.isEnabled = pertenece && habilitarEdicionResuelta && tieneCambiosEdicionResuelta
            b.btnResolver.setOnClickListener {
                if (!pertenece || !habilitarEdicionResuelta) return@setOnClickListener
                val data = datosValidos(ValidationContext.RESOLVER) ?: return@setOnClickListener
                vm.onResolver(item, data, esActualizacion = true)
                b.root.vibrarAlGuardar()
                habilitarEdicionResuelta = false
                snapshotEdicionResuelta = null
                tieneCambiosEdicionResuelta = false
                persistDraftOnDestroy = false
                dismissAllowingStateLoss()
            }

            b.btnExportar.isVisible = pertenece
            b.btnExportar.isEnabled = pertenece
            b.btnExportar.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { PdfGenerator.exportAveria(requireContext(), item) }
            }

            // Revertir a pendiente: solo supervisor/admin
            val esSupervisor = vm.canAssignToCrew()
            b.btnRevertirPendiente.isVisible = esSupervisor
            b.btnRevertirPendiente.setOnClickListener {
                if (!esSupervisor) return@setOnClickListener
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.averia_revertir_resuelta)
                    .setMessage("¿Deseas revertir esta avería al estado Pendiente?")
                    .setPositiveButton(R.string.averia_medidor_confirm_positive) { _, _ ->
                        vm.onRevertirResuelta(item)
                        dismissAllowingStateLoss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        Estado.ANULADA -> {
            b.btnAsignar.isVisible = true
            b.btnAsignar.text = getString(R.string.averia_revertir_pendiente)
            b.btnAsignar.isEnabled = pertenece
            b.btnAsignar.setOnClickListener {
                if (!pertenece) return@setOnClickListener
                vm.onRevertirAnulada(item)
                dismissAllowingStateLoss()
            }
        }
    }
}

    private fun openTimePicker(onPick: (Int, Int) -> Unit) {
        val cal = Calendar.getInstance()
        TimePickerDialog(requireContext(), { _, h, m -> onPick(h, m) },
            cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true
        ).show()
    }

    private fun manejarSeleccionMaterial(material: MaterialEntity) {
        val existente = materialesSeleccionados[material.codigo]
        if (esMaterialMedidor(material) || existente?.medidorInstalado != null) {
            solicitarMedidorMaterial(material, existente)
        } else {
            val cantidadActual = existente?.cantidad?.takeIf { it > 0 } ?: 1
            mostrarDialogoCantidadMaterial(material, cantidadActual, existente?.selloNumero) { cantidadSeleccionada, selloNumero ->
                actualizarMaterial(material, cantidadSeleccionada, selloNumero = selloNumero)
            }
        }
    }

    private fun validarDisponibilidadMaterial(material: MaterialEntity, cantidad: Int): Boolean {
        val disponible = inventarioPorCodigo[material.codigo]?.cantidadDisponible ?: 0.0
        if (cantidad.toDouble() > disponible) {
            mostrarAlertaMaterialInsuficiente(disponible, cantidad)
            return false
        }
        return true
    }

    private fun mostrarAlertaMaterialInsuficiente(existencia: Double, solicitado: Int) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.averia_material_existencia_titulo)
            .setMessage(
                getString(
                    R.string.averia_material_existencia_mensaje,
                    formatKilometraje(existencia), solicitado.toString()))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun solicitarMedidorMaterial(
        material: MaterialEntity,
        existente: MaterialUso?
    ) {
        if (tipoSeleccionado != TipoAfectacion.CLIENTE && inputsEditable) {
            suppressTipoListener = true
            b.toggleTipoAfectacion.check(b.btnTipoCliente.id)
            suppressTipoListener = false
            tipoSeleccionado = TipoAfectacion.CLIENTE
            updateTipoSection()
        }
        b.tilMedidor.error = null
        val cantidadInicial = existente?.cantidad?.takeIf { it > 0 } ?: 1
        val metadataInicial = existente?.medidorInstalado
        mostrarDialogoMedidor(material, cantidadInicial, metadataInicial) { cantidad, metadata ->
            actualizarMaterial(material, cantidad, metadata)
            if (cantidad > 0 && metadata != null) {
                sincronizarMedidorDesdeMaterial(metadata)
            }
        }
    }

    private fun sincronizarMedidorDesdeMaterial(metadata: MedidorInstalacion) {
        val numeroNuevo = metadata.numero?.trim().orEmpty()
        if (numeroNuevo.isBlank()) {
            b.tilMedidor.error = getString(R.string.averia_medidor_error_requerido)
            scrollToDetalleMedidor()
            return
        }
        b.tilMedidor.error = null
        b.etMedidor.setText(numeroNuevo)
        b.etMedidor.setSelection(numeroNuevo.length)
        lastMedidorLookup = numeroNuevo
        medidorSeleccionado = null
        scrollToDetalleMedidor()
    }

    private fun scrollToDetalleMedidor() {
        b.root.post {
            val b = _b ?: return@post
            b.root.smoothScrollTo(0, b.tilMedidor.top)
            b.etMedidor.requestFocus()
        }
    }

    private fun actualizarMaterial(
        material: MaterialEntity,
        cantidad: Int,
        metadata: MedidorInstalacion? = null,
        selloNumero: String? = null
    ) {
        val clave = material.codigo
        val cantidadNormalizada = cantidad.coerceAtLeast(0)
        if (cantidadNormalizada == 0) {
            if (materialesSeleccionados.remove(clave) != null) {
                renderMateriales()
                refreshResolvedEditionState()
            }
            return
        }
        val anterior = materialesSeleccionados[clave]
        val meta = metadata ?: anterior?.medidorInstalado
        val sello = selloNumero ?: anterior?.selloNumero
        val actualizado = MaterialUso(clave, material.descripcion, cantidadNormalizada, meta, sello)
        materialesSeleccionados[clave] = actualizado
        renderMateriales()
        refreshResolvedEditionState()
    }

    private fun mostrarDialogoCantidadMaterial(
        material: MaterialEntity,
        cantidadInicial: Int,
        selloInicial: String?,
        onCantidadSeleccionada: (Int, String?) -> Unit
    ) {
        val view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_material_cantidad, null)
        val tilCantidad = view.findViewById<TextInputLayout>(R.id.tilCantidad)
        val etCantidad = view.findViewById<TextInputEditText>(R.id.etCantidad)
        val btnMenos = view.findViewById<MaterialButton>(R.id.btnMaterialMenos)
        val btnMas = view.findViewById<MaterialButton>(R.id.btnMaterialMas)
        val btnConfirmar = view.findViewById<MaterialButton>(R.id.btnConfirmarMaterial)
        val tvDisponible = view.findViewById<TextView>(R.id.tvMaterialDisponible)
        val cardWarning = view.findViewById<MaterialCardView>(R.id.cardWarningMaterial)
        val requiereSello = MaterialMetadataRules.requiresSealNumber(material.codigo, material.descripcion)
        var selloNumero = selloInicial?.trim().orEmpty()
        val disponible = inventarioPorCodigo[material.codigo]?.cantidadDisponible ?: 0.0
        tvDisponible.text = getString(R.string.averia_material_disponible_label, formatKilometraje(disponible))
        cardWarning.isVisible = false
        if (cantidadInicial > 0) {
            etCantidad.setText(cantidadInicial.toString())
            etCantidad.setSelection(etCantidad.text?.length ?: 0)
        }

        fun ajustar(delta: Int) {
            val actual = etCantidad.text?.toString()?.trim()?.toIntOrNull() ?: 0
            val nuevo = (actual + delta).coerceAtLeast(0)
            etCantidad.setText(nuevo.toString())
            etCantidad.setSelection(etCantidad.text?.length ?: 0)
        }

        val descripcion = material.descripcion.ifBlank { material.codigo }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle( descripcion)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        btnMenos.setOnClickListener { ajustar(-1) }
        btnMas.setOnClickListener { ajustar(1) }
        btnConfirmar.setOnClickListener {
            tilCantidad.error = null
            val cantidadTexto = etCantidad.text?.toString()?.trim()
            val cantidadSeleccionada = cantidadTexto?.toIntOrNull()
            if (cantidadSeleccionada == null || cantidadSeleccionada < 0) {
                tilCantidad.error = getString(R.string.averia_material_cantidad_error)
                return@setOnClickListener
            }
            if (!validarDisponibilidadMaterial(material, cantidadSeleccionada)) {
                return@setOnClickListener
            }
            if (cantidadSeleccionada > 0 && requiereSello) {
                dialog.dismiss()
                solicitarNumeroSello(selloNumero) { numeroSello ->
                    selloNumero = numeroSello
                    onCantidadSeleccionada(cantidadSeleccionada, numeroSello)
                }
                return@setOnClickListener
            }
            onCantidadSeleccionada(cantidadSeleccionada, null)
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun solicitarNumeroSello(
        numeroInicial: String?,
        onConfirm: (String) -> Unit
    ) {
        val view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_material_cantidad, null)
        val tilCantidad = view.findViewById<TextInputLayout>(R.id.tilCantidad)
        val etCantidad = view.findViewById<TextInputEditText>(R.id.etCantidad)
        val btnMenos = view.findViewById<MaterialButton>(R.id.btnMaterialMenos)
        val btnMas = view.findViewById<MaterialButton>(R.id.btnMaterialMas)
        val btnConfirmar = view.findViewById<MaterialButton>(R.id.btnConfirmarMaterial)
        val tvDisponible = view.findViewById<TextView>(R.id.tvMaterialDisponible)
        val cardWarning = view.findViewById<MaterialCardView>(R.id.cardWarningMaterial)
        val tvTitulo = view.findViewById<TextView>(R.id.tvMaterialCantidadTitulo)
        val tvSubtitulo = view.findViewById<TextView>(R.id.tvMaterialCantidadSubtitulo)

        tilCantidad.hint = getString(R.string.material_sello_numero_hint)
        etCantidad.inputType = android.text.InputType.TYPE_CLASS_TEXT
        etCantidad.setText(numeroInicial.orEmpty())
        etCantidad.setSelection(etCantidad.text?.length ?: 0)
        btnMenos.isVisible = false
        btnMas.isVisible = false
        btnConfirmar.text = getString(android.R.string.ok)
        tvTitulo.isVisible = false
        tvSubtitulo.text = getString(R.string.material_sello_subtitle)
        tvDisponible.isVisible = false
        cardWarning.isVisible = false

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.material_sello_numero_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        btnConfirmar.setOnClickListener {
            tilCantidad.error = null
            val numero = etCantidad.text?.toString()?.trim().orEmpty()
            if (numero.isBlank()) {
                tilCantidad.error = getString(R.string.material_sello_numero_error)
                return@setOnClickListener
            }
            onConfirm(numero)
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun mostrarDialogoMedidor(
        material: MaterialEntity,
        cantidadInicial: Int,
        metadataInicial: MedidorInstalacion?,
        onResultado: (Int, MedidorInstalacion?) -> Unit
    ) {
        val dialog = BottomSheetDialog(requireContext())
        val binding = BottomsheetMedidorMaterialBinding.inflate(layoutInflater)
        dialog.setContentView(binding.root)
        dialog.setCanceledOnTouchOutside(false)
        val descripcion = material.descripcion.ifBlank { material.codigo }
        binding.tvTitulo.text = getString(R.string.averia_medidor_dialog_title, descripcion)
        if (cantidadInicial > 0) {
            binding.etCantidad.setText(cantidadInicial.toString())
            binding.etCantidad.setSelection(binding.etCantidad.text?.length ?: 0)
        }
        val numeroPrefill = metadataInicial?.numero
            ?: medidorSeleccionado?.medidorNumber?.trim()
            ?: b.etMedidor.text?.toString()?.trim().orEmpty().ifBlank { item.numeroMedidor?.trim() }
        if (!numeroPrefill.isNullOrBlank()) {
            binding.etNumero.setText(numeroPrefill)
            binding.etNumero.setSelection(binding.etNumero.text?.length ?: 0)
        }
        // Mostrar medidor anterior (read-only)
        val medidorAnteriorNumero = item.numeroMedidor?.trim().orEmpty().ifBlank { getString(R.string.averia_medidor_sin_datos) }
        binding.tvMedidorAnteriorValor.text = medidorAnteriorNumero

        val (lecturaNueva, lecturaAnterior) = parseLecturas(metadataInicial?.lectura)
        binding.etLecturaNueva.setText(lecturaNueva)
        binding.etLecturaAnterior.setText(lecturaAnterior)

        fun updateLecturasEnabled() {
            val lecturaAnteriorNoVisible = binding.switchLecturaAnteriorNoVisible.isChecked
            binding.tilLecturaAnterior.isEnabled = !lecturaAnteriorNoVisible
            binding.cardLecturaAnterior.isVisible = !lecturaAnteriorNoVisible
            if (lecturaAnteriorNoVisible) {
                binding.tilLecturaAnterior.error = null
                binding.etLecturaAnterior.setText("")
            }
        }

        binding.switchLecturaAnteriorNoVisible.setOnCheckedChangeListener { _, _ ->
            binding.tilLecturaAnterior.error = null
            updateLecturasEnabled()
        }
        updateLecturasEnabled()

        fun buildMetadata(cantidad: Int): Pair<Int, MedidorInstalacion?>? {
            binding.tilCantidad.error = null
            binding.tilNumero.error = null
            binding.tilLecturaNueva.error = null
            binding.tilLecturaAnterior.error = null

            if (cantidad < 0) {
                binding.tilCantidad.error = getString(R.string.averia_material_cantidad_error)
                return null
            }
            if (cantidad == 0) {
                return 0 to null
            }
            if (!validarDisponibilidadMaterial(material, cantidad)) {
                return null
            }

            val numero = binding.etNumero.text?.toString()?.trim().orEmpty()
            val lecturaNuevaTexto = binding.etLecturaNueva.text?.toString()?.trim().orEmpty()
            val lecturaAnteriorTexto = binding.etLecturaAnterior.text?.toString()?.trim().orEmpty()
            val lecturaAnteriorNoVisible = binding.switchLecturaAnteriorNoVisible.isChecked

            if (numero.isBlank()) {
                binding.tilNumero.error = getString(R.string.averia_medidor_error_numero)
                return null
            }
            // No puede ser igual al medidor anterior
            if (item.numeroMedidor?.trim()?.equals(numero, ignoreCase = true) == true) {
                binding.tilNumero.error = getString(R.string.averia_medidor_igual_anterior)
                return null
            }
            if (lecturaNuevaTexto.isBlank()) {
                binding.tilLecturaNueva.error = getString(R.string.averia_medidor_error_lectura)
                return null
            }
            if (lecturaAnteriorTexto.isBlank() && !lecturaAnteriorNoVisible) {
                binding.tilLecturaAnterior.error = getString(R.string.averia_medidor_error_lectura_anterior)
                return null
            }
            val payload = buildLecturaPayload(lecturaNuevaTexto, if (lecturaAnteriorNoVisible) null else lecturaAnteriorTexto)
            val metadata = MedidorInstalacion(numero, payload)
            return cantidad to metadata
        }

        binding.btnGuardar.setOnClickListener {
            val cantidad = binding.etCantidad.text?.toString()?.trim()?.toIntOrNull()
            if (cantidad == null) {
                binding.tilCantidad.error = getString(R.string.averia_material_cantidad_error)
                return@setOnClickListener
            }
            val resultado = buildMetadata(cantidad) ?: return@setOnClickListener
            val (cantidadFinal, metadataFinal) = resultado

            // Removal — no existence check needed
            if (cantidadFinal == 0) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.averia_medidor_confirm_title)
                    .setMessage(getString(R.string.averia_medidor_confirm_eliminar))
                    .setPositiveButton(R.string.averia_medidor_confirm_positive) { _, _ ->
                        onResultado(cantidadFinal, metadataFinal)
                        dialog.dismiss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                return@setOnClickListener
            }

            val numeroNuevo = metadataFinal?.numero.orEmpty()
            binding.btnGuardar.isEnabled = false

            // Async check: new meter must not already exist in Room catalog
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                val yaExiste = runCatching { vm.medidorExisteEnRoom(numeroNuevo) }.getOrDefault(false)

                if (!isAdded || _b == null || !dialog.isShowing) {
                    binding.btnGuardar.isEnabled = true
                    return@launch
                }
                binding.btnGuardar.isEnabled = true

                if (yaExiste) {
                    binding.tilNumero.error = getString(R.string.averia_medidor_nuevo_existe)
                    return@launch
                }

                binding.tilNumero.error = null
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.averia_medidor_confirm_title)
                    .setMessage(getString(R.string.averia_medidor_confirm_guardar, numeroNuevo))
                    .setPositiveButton(R.string.averia_medidor_confirm_positive) { _, _ ->
                        onResultado(cantidadFinal, metadataFinal)
                        dialog.dismiss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        binding.btnCancelar.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.averia_medidor_confirm_cancelar_title)
                .setMessage(R.string.averia_medidor_confirm_cancelar_message)
                .setPositiveButton(R.string.averia_medidor_confirm_cancelar_positive) { _, _ ->
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.ok, null)
                .show()
        }

        dialog.show()
    }

    private fun esMaterialMedidor(material: MaterialEntity): Boolean {
        val texto = "${material.codigo} ${material.descripcion}".lowercase(Locale.getDefault())
         return texto.contains("medidor")
    }

    private fun medidorDetalle(metadata: MedidorInstalacion?, selloNumero: String?): String? {
        val partes = buildList {
            selloNumero?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.material_sello_detalle, it))
            }
            metadata?.numero?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.averia_medidor_detalle_numero, it))
            }
            metadata?.let { info ->
                val (lecturaNueva, lecturaAnterior) = parseLecturas(info.lectura)
                lecturaNueva?.let { add(getString(R.string.averia_medidor_detalle_lectura, it)) }
                lecturaAnterior?.let { add(getString(R.string.averia_medidor_detalle_lectura_anterior, it)) }
            }
        }
        return partes.takeIf { it.isNotEmpty() }?.joinToString(" • ")
    }

    private fun agregarTecnico(t: TecnicoEntity) {
        val key = if (t.cedula.isNotBlank()) t.cedula else t.nombre
        if (key.isBlank()) return
        tecnicosQuitados.remove(key)
        tecnicosSeleccionados[key] = TecnicoAtencion(cedula = t.cedula, nombre = t.nombre, fuente = "app")
        renderTecnicos()
        refreshResolvedEditionState()
    }

    private fun buildTecnicosResumenTitulo(): String {
        val vehiculo = item.vehiculo?.takeIf { it.isNotBlank() } ?: getString(R.string.averia_pdf_empty_value)
        val atendio = item.atendidoPor.takeIf { it.isNotBlank() }
            ?: item.resolvedAtendidoDisplay(getString(R.string.averia_pdf_empty_value))
        return "Asignado a: $atendio\nVehículo: $vehiculo\nEquipo que atendió"
    }

    private fun renderTecnicos() {
        if (_b == null) return
        b.chipGroupTecnicos.removeAllViews()
        val showEquipoSection = estadoActual == Estado.EN_ATENCION ||
            estadoActual == Estado.RESUELTA ||
            estadoActual == Estado.ANULADA ||
            tecnicosSeleccionados.isNotEmpty()
        if (!showEquipoSection) {
            b.chipGroupTecnicos.isVisible = false
            b.tvTecnicosTitulo.isVisible = false
            return
        }
        b.tvTecnicosTitulo.text = buildTecnicosResumenTitulo()
        val editable = inputsEditable
        tecnicosSeleccionados.forEach { (key, tecnico) ->
            val chip = Chip(requireContext()).apply {
                text = tecnico.nombre.ifBlank { tecnico.cedula }
                isCloseIconVisible = editable
                isEnabled = editable
                if (editable) {
                    setOnCloseIconClickListener {
                        tecnicosSeleccionados.remove(key)
                        tecnicosQuitados += key
                        renderTecnicos()
                        refreshResolvedEditionState()
                    }
                } else {
                    setOnCloseIconClickListener(null)
                }
            }
            b.chipGroupTecnicos.addView(chip)
        }
        val tieneTecnicos = tecnicosSeleccionados.isNotEmpty()
        val hasPrincipal = item.atendidoPor.isNotBlank() || !item.atendidoPorUid.isNullOrBlank()
        Log.i(TAG, "[AVERIA_UI][TECNICOS_RENDER] totalEquipo=${tecnicosSeleccionados.size} hasPrincipal=$hasPrincipal")
        b.chipGroupTecnicos.isVisible = tieneTecnicos
        b.tvTecnicosTitulo.isVisible = true
    }

    private fun renderMateriales() {
        if (_b == null) return
        val materiales = materialesSeleccionados.values.filter { it.cantidad > 0 }
        val canShowSection = estadoActual != Estado.PENDIENTE && estadoActual != Estado.ANULADA
        b.tvMateriales.isVisible = canShowSection && (inputsEditable || materiales.isNotEmpty())
        b.chipGroupMateriales.removeAllViews()
        val editable = inputsEditable
        materiales.forEach { uso ->
            val chip = Chip(requireContext()).apply {
                val base = uso.descripcion.ifBlank { uso.codigo }
                val detalle = medidorDetalle(uso.medidorInstalado, uso.selloNumero)
                val nombre = if (detalle != null) "$base • $detalle" else base
                text = getString(
                    R.string.averia_chip_material_format,
                    nombre,
                    uso.cantidad
                )
                isCloseIconVisible = editable
                isEnabled = editable
                if (editable) {
                    setOnCloseIconClickListener {
                        materialesSeleccionados.remove(uso.codigo)
                        renderMateriales()
                    }
                    setOnClickListener {
                        val materialBase = materialesCatalogo.firstOrNull { it.codigo == uso.codigo }
                            ?: MaterialEntity(codigo = uso.codigo, descripcion = uso.descripcion)
                        if (uso.medidorInstalado != null || esMaterialMedidor(materialBase)) {
                            mostrarDialogoMedidor(materialBase, uso.cantidad, uso.medidorInstalado) { cantidadActualizada, metadata ->
                                actualizarMaterial(materialBase, cantidadActualizada, metadata)
                                if (cantidadActualizada > 0 && metadata != null) {
                                    sincronizarMedidorDesdeMaterial(metadata)
                                }
                            }
                        } else {
                            mostrarDialogoCantidadMaterial(materialBase, uso.cantidad, uso.selloNumero) { cantidadActualizada, selloNumero ->
                                actualizarMaterial(materialBase, cantidadActualizada, selloNumero = selloNumero)
                            }
                        }
                    }
                } else {
                    setOnCloseIconClickListener(null)
                    setOnClickListener(null)
                }
            }
            b.chipGroupMateriales.addView(chip)
        }
        b.chipGroupMateriales.isVisible = canShowSection && materiales.isNotEmpty()
    }

    private fun formatHora(millis: Long?): String =
        millis?.takeIf { it > 0 }?.let { horaFormatter.format(it) } ?: ""

    /** Minuto del día escrito en el campo. */
    private fun parseHora(texto: String?, onError: (String) -> Unit): Int? {
        if (texto.isNullOrBlank()) return null
        return try {
            val hora = Calendar.getInstance().apply { time = requireNotNull(horaFormatter.parse(texto)) }
            hora.get(Calendar.HOUR_OF_DAY) * 60 + hora.get(Calendar.MINUTE)
        } catch (ex: ParseException) {
            onError(getString(R.string.averia_error_hora_formato))
            null
        }
    }

    /** Lo escrito, o null llevando la vista al primer campo con error: podía quedar fuera de pantalla. */
    private fun datosValidos(contexto: ValidationContext): AveriaActionData? {
        collectFormData(contexto)?.let { return it }
        listOf(
            b.tilVehiculo, b.tilLocalizacion, b.tilCausa, b.tilObs, b.tilHoraInicio, b.tilKmInicio,
            b.tilHoraLlegada, b.tilKmLlegada, b.tilHoraFinal, b.tilKmFinal
        ).firstOrNull { it.error != null }?.let { campo ->
            campo.post { campo.requestRectangleOnScreen(android.graphics.Rect(0, 0, campo.width, campo.height)) }
            Snackbar.make(b.root, campo.error.toString(), Snackbar.LENGTH_LONG).show()
        }
        return null
    }

    private fun collectFormData(contexto: ValidationContext = ValidationContext.NONE): AveriaActionData? {
        val causa = b.etCausa.text?.toString()?.trim().orEmpty()
        val obs = b.etObs.text?.toString()?.trim()
        val vehiculo = b.actvVehiculo.text?.toString()?.trim()?.takeIf { it.isNotBlank() && vehiculosOpciones.contains(it) }
            ?: vehiculoSeleccionado?.takeIf { it.isNotBlank() }
        val atendido = vm.nombreTecnicoActual()
        val uid = vm.usuarioActual.value?.uid ?: item.tecnicoUid

        b.tilCausa.error = null
        b.tilHoraLlegada.error = null
        b.tilHoraInicio.error = null
        b.tilHoraFinal.error = null
        b.tilKmInicio.error = null
        b.tilKmLlegada.error = null
        b.tilKmFinal.error = null
        b.tilVehiculo.error = null
        b.tilObs.error = null
        b.tilLocalizacion.error = null

        val horaLlegadaTexto = b.etHoraLlegada.text?.toString()?.trim()
        val horaInicioTexto = b.etHoraInicio.text?.toString()?.trim()
        val horaFinalTexto = b.etHoraFin.text?.toString()?.trim()
        val minutoLlegada = parseHora(horaLlegadaTexto) { error -> b.tilHoraLlegada.error = error }
        val minutoInicio = parseHora(horaInicioTexto) { error -> b.tilHoraInicio.error = error }
        val minutoFinal = parseHora(horaFinalTexto) { error -> b.tilHoraFinal.error = error }

        if (!horaLlegadaTexto.isNullOrBlank() && minutoLlegada == null) return null
        if (!horaInicioTexto.isNullOrBlank() && minutoInicio == null) return null
        if (!horaFinalTexto.isNullOrBlank() && minutoFinal == null) return null

        val ahora = System.currentTimeMillis()
        val zona = java.time.ZoneId.systemDefault()
        val previo = item.horaAtencionInicio?.takeIf { it > 0 }
        val horaInicio = minutoInicio?.let { HorasDeCaso.inicio(it, previo, ahora, zona) }
        val desde = horaInicio ?: previo ?: ahora
        val horaLlegada = minutoLlegada?.let { HorasDeCaso.posterior(it, desde, ahora, zona) }
        val horaFinal = minutoFinal?.let { HorasDeCaso.posterior(it, desde, ahora, zona) }
        if (minutoFinal != null && (horaFinal == null || horaFinal == horaInicio)) {
            b.tilHoraFinal.error = getString(R.string.averia_error_hora_final_menor)
            return null
        }
        if (minutoLlegada != null && (horaLlegada == null || (horaFinal != null && horaLlegada > horaFinal))) {
            b.tilHoraLlegada.error = getString(R.string.averia_error_hora_llegada_menor)
            return null
        }

        if ((contexto == ValidationContext.INICIAR || contexto == ValidationContext.RESOLVER) && horaInicioTexto.isNullOrBlank()) {
            b.tilHoraInicio.error = getString(R.string.averia_error_hora_inicio_requerida)
            return null
        }
        if (contexto == ValidationContext.RESOLVER && horaFinalTexto.isNullOrBlank()) {
            b.tilHoraFinal.error = getString(R.string.averia_error_hora_fin_requerida)
            return null
        }

        val kmLlegadaTexto = b.etKmLlegada.text?.toString()?.trim()
        val kmInicioTexto = b.etKmInicio.text?.toString()?.trim()
        val kmFinalTexto = b.etKmFinal.text?.toString()?.trim()
        val kmLlegada = parseKilometraje(kmLlegadaTexto)
        val kmInicio = parseKilometraje(kmInicioTexto)
        val kmFinal = parseKilometraje(kmFinalTexto)
        if (!kmLlegadaTexto.isNullOrBlank() && kmLlegada == null) {
            b.tilKmLlegada.error = getString(R.string.averia_error_km_invalido)
            return null
        }
        if (!kmInicioTexto.isNullOrBlank() && kmInicio == null) {
            b.tilKmInicio.error = getString(R.string.averia_error_km_invalido)
            return null
        }
        if (!kmFinalTexto.isNullOrBlank() && kmFinal == null) {
            b.tilKmFinal.error = getString(R.string.averia_error_km_invalido)
            return null
        }
        if (kmInicio != null && kmFinal != null && kmFinal < kmInicio) {
            b.tilKmFinal.error = getString(R.string.averia_error_km_final_menor)
            return null
        }
        if (kmLlegada != null && kmInicio != null && kmLlegada < kmInicio) {
            b.tilKmLlegada.error = getString(R.string.averia_error_km_llegada_menor)
            return null
        }
        // Solo al iniciar: después el vehículo sigue rodando y la última lectura siempre es mayor.
        if (contexto == ValidationContext.INICIAR && kmInicio != null && ultimoKmRegistrado != null && kmInicio < ultimoKmRegistrado!!) {
            b.tilKmInicio.error = getString(
                R.string.averia_error_km_inicio_menor_ultimo,
                formatKilometraje(ultimoKmRegistrado!!)
            )
            return null
        }

        if ((contexto == ValidationContext.INICIAR || contexto == ValidationContext.RESOLVER) && kmInicioTexto.isNullOrBlank()) {
            b.tilKmInicio.error = getString(R.string.averia_error_km_inicio_requerido)
            return null
        }
        if (contexto == ValidationContext.RESOLVER && kmFinalTexto.isNullOrBlank()) {
            b.tilKmFinal.error = getString(R.string.averia_error_km_final_requerido)
            return null
        }

        if (contexto != ValidationContext.NONE && vehiculo.isNullOrBlank()) {
            b.tilVehiculo.error = getString(R.string.averia_error_vehiculo_requerido)
            return null
        }

        if (contexto == ValidationContext.RESOLVER && causa.isBlank()) {
            b.tilCausa.error = getString(R.string.averia_error_causa_requerida)
            return null
        }

        if (contexto == ValidationContext.RESOLVER && obs.isNullOrBlank()) {
            b.tilObs.error = getString(R.string.averia_error_observaciones_requeridas)
            return null
        }

        val materiales = materialesSeleccionados.values.filter { it.cantidad > 0 }
        val tecnicos = tecnicosSeleccionados.values.toList()
        val tipo = tipoSeleccionado
        val numeroMedidor = if (tipo == TipoAfectacion.CLIENTE) {
            val input = b.etMedidor.text?.toString()?.trim()
            when {
                !input.isNullOrBlank() -> input
                medidorSeleccionado?.medidorNumber?.isNotBlank() == true -> medidorSeleccionado!!.medidorNumber.trim()
                else -> null
            }
        } else null
        val medidorCalle = if (tipo == TipoAfectacion.CLIENTE) medidorSeleccionado?.calle?.trim() else null
        val medidorPueblo = if (tipo == TipoAfectacion.CLIENTE) medidorSeleccionado?.pueblo?.trim() else null
        val medidorMetros = if (tipo == TipoAfectacion.CLIENTE) medidorSeleccionado?.metros?.trim() else null
        val medidorPoste = if (tipo == TipoAfectacion.CLIENTE) medidorSeleccionado?.poste?.trim() else null
        val localizacionTexto = b.etLocalizacion.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val cliente = clienteSeleccionado ?: item.cliente
        if (contexto == ValidationContext.RESOLVER) {
            if (localizacionTexto.isNullOrBlank()) {
                b.tilLocalizacion.error = getString(R.string.averia_error_localizacion_requerida)
                return null
            }
            if (!localizacionTexto.all { it.isDigit() } || localizacionTexto.length < 9 || localizacionTexto.length > 12) {
                b.tilLocalizacion.error = getString(R.string.averia_error_localizacion_digitos)
                return null
            }
        }

        return AveriaActionData(
            causa = causa,
            observaciones = obs,
            vehiculo = vehiculo,
            materiales = materiales,
            atendidoPorUid = uid,
            atendidoPorNombre = atendido,
            horaLlegadaMillis = horaLlegada,
            horaInicioMillis = horaInicio,
            horaFinalMillis = horaFinal,
            kilometrajeLlegada = kmLlegada,
            kilometrajeInicio = kmInicio,
            kilometrajeFinal = kmFinal,
            cliente = cliente,
            localizacion = localizacionTexto,
            tecnicos = tecnicos,
            tipoAfectacion = tipo,
            numeroMedidor = numeroMedidor,
            medidorCalle = medidorCalle,
            medidorPueblo = medidorPueblo,
            medidorMetros = medidorMetros,
            medidorPoste = medidorPoste,
            evidencias = evidencias.toList(),
            tecnicosQuitados = tecnicosQuitados.toSet()
        )
    }

    private fun parseKilometraje(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw
            .trim()
            .replace(" ", "")
            .replace(",", ".")
        return normalized.toDoubleOrNull()
    }

    private fun abrirSelectorEvidencia() {
        val opciones = arrayOf(
            getString(R.string.averia_evidencia_tomar_foto),
            getString(R.string.averia_evidencia_elegir_galeria)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.averia_evidencia_titulo_origen)
            .setItems(opciones) { _, which ->
                if (which == 0) abrirCamara() else abrirGaleria()
            }
            .show()
    }

    private fun abrirGaleria() {
        runCatching { galeriaLauncher.launch("image/*") }
            .onFailure {
                Snackbar.make(b.root, R.string.averia_evidencia_error_galeria, Snackbar.LENGTH_SHORT).show()
            }
    }

    private fun abrirCamara() {
        val uri = EvidenciaStore.nueva(requireContext(), "evidencia_${item.id}")
        pendingCameraUri = uri
        runCatching { cameraLauncher.launch(uri) }
            .onFailure {
                pendingCameraUri = null
                Snackbar.make(b.root, R.string.averia_evidencia_error_camara, Snackbar.LENGTH_SHORT).show()
            }
    }

    private fun addEvidencia(uri: Uri, fuente: String) {
        val texto = uri.toString()
        if (evidencias.any { it.uri == texto }) return
        evidencias.add(EvidenciaFoto(texto, fuente))
        renderEvidencias()
        refreshResolvedEditionState()
    }

    private fun renderEvidencias() {
        val container = b.containerEvidencias
        container.removeAllViews()
        evidencias.forEachIndexed { index, evidencia ->
            val card = MaterialCardView(requireContext()).apply {
                radius = 20f
                layoutParams = LinearLayout.LayoutParams(
                    (96 * resources.displayMetrics.density).toInt(),
                    (96 * resources.displayMetrics.density).toInt()
                ).apply { rightMargin = (8 * resources.displayMetrics.density).toInt() }
            }
            val image = ImageView(requireContext()).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                contentDescription = "Evidencia ${index + 1}"
            }
            Glide.with(this).load(Uri.parse(evidencia.uri)).into(image)
            card.addView(image)
            card.setOnClickListener { onEvidenciaClick(evidencia) }
            card.setOnLongClickListener {
                if (!b.btnAgregarEvidencia.isEnabled) return@setOnLongClickListener false
                evidencias.remove(evidencia)
                renderEvidencias()
                refreshResolvedEditionState()
                true
            }
            container.addView(card)
        }
    }

    private fun onEvidenciaClick(evidencia: EvidenciaFoto) {
        if (!b.btnAgregarEvidencia.isEnabled) {
            abrirVistaEvidencia(evidencia)
            return
        }
        val opciones = arrayOf(
            getString(R.string.averia_evidencia_opcion_ver),
            getString(R.string.averia_evidencia_opcion_eliminar)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.averia_evidencia_opciones_titulo)
            .setItems(opciones) { _, which ->
                when (which) {
                    0 -> abrirVistaEvidencia(evidencia)
                    1 -> {
                        evidencias.remove(evidencia)
                        renderEvidencias()
                        refreshResolvedEditionState()
                    }
                }
            }
            .show()
    }

    private fun abrirVistaEvidencia(evidencia: EvidenciaFoto) {
        val uri = Uri.parse(evidencia.uri)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
    }

    private fun buildDraft(): AveriaDraft {
        fun TextInputEditText.readText(): String? =
            text?.toString()?.trim()?.takeIf { it.isNotBlank() }

        val materiales = materialesSeleccionados.values.filter {
            it.cantidad > 0 && it.medidorInstalado == null
        }
        val tecnicos = tecnicosSeleccionados.values.toList()
        return AveriaDraft(
            localizacion = b.etLocalizacion.readText(),
            causa = b.etCausa.readText(),
            observaciones = b.etObs.readText(),
            vehiculo = (b.actvVehiculo.text?.toString()?.trim()?.takeIf { it.isNotBlank() && vehiculosOpciones.contains(it) } ?: vehiculoSeleccionado)?.takeIf { it.isNotBlank() },
            horaLlegada = b.etHoraLlegada.readText(),
            horaInicio = b.etHoraInicio.readText(),
            horaFinal = b.etHoraFin.readText(),
            kmLlegada = b.etKmLlegada.readText(),
            kmInicio = b.etKmInicio.readText(),
            kmFinal = b.etKmFinal.readText(),
            tipoAfectacion = tipoSeleccionado,
            numeroMedidor = b.etMedidor.readText(),
            cliente = clienteSeleccionado,
            materiales = materiales,
            tecnicos = tecnicos,
            evidencias = evidencias.toList(),
            tecnicosQuitados = tecnicosQuitados.toSet()
        )
    }

    private fun applyAtencionLocal(data: AveriaActionData) {
        val uid = data.atendidoPorUid ?: vm.usuarioActual.value?.uid ?: item.tecnicoUid
        val nombre = data.atendidoPorNombre ?: item.tecnico
        item = item.copy(
            estado = "En atención",
            tecnicoUid = uid,
            tecnico = nombre,
            atendidoPorUid = uid,
            atendidoPor = nombre,
            vehiculo = data.vehiculo ?: item.vehiculo,
            horaAtencionInicio = data.horaInicioMillis ?: item.horaAtencionInicio,
            horaLlegada = data.horaLlegadaMillis ?: item.horaLlegada,
            kilometrajeInicio = data.kilometrajeInicio ?: item.kilometrajeInicio,
            kilometrajeLlegada = data.kilometrajeLlegada ?: item.kilometrajeLlegada,
            evidencias = data.evidencias
        )
        bindHeader(Estado.EN_ATENCION)
        bindResumenes()
        bindInputs()
        renderState()
    }

    override fun onDestroyView() {
        if (persistDraftOnDestroy) {
            vm.saveDraft(item.id, buildDraft())
        } else {
            vm.clearDraft(item.id)
        }
        medidorLookupJob?.cancel()
        vm.resetMedidorEstado()
        _b = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_AVERIA = "arg_averia"

        private const val STATE_CAMERA_URI = "camera_uri"

        fun newInstance(item: AveriaUI): AveriaDetalleBottomSheet {
            val bs = AveriaDetalleBottomSheet()
            bs.arguments = Bundle().apply {
                putSerializable(ARG_AVERIA, item)
            }
            bs.item = item
            return bs
        }
    }

    private fun extractItem(): AveriaUI {
        val args = arguments
            ?: throw IllegalStateException("AveriaDetalleBottomSheet requires arguments.")
        val value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            args.getSerializable(ARG_AVERIA, AveriaUI::class.java)
        } else {
            @Suppress("DEPRECATION")
            args.getSerializable(ARG_AVERIA) as? AveriaUI
        }
        return value ?: throw IllegalStateException("AveriaDetalleBottomSheet requires AveriaUI.")
    }
}
