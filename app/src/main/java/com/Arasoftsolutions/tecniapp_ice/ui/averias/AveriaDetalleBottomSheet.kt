package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.Permisos
import com.Arasoftsolutions.tecniapp_ice.reportes.InformePdf
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.Arasoftsolutions.tecniapp_ice.ui.common.persona
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.ColaboracionesDeCaso
import com.Arasoftsolutions.tecniapp_ice.ui.common.vibrarAlGuardar
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.ui.common.SelectorEvidencias
import com.Arasoftsolutions.tecniapp_ice.ui.common.evidencias
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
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
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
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
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.MapaFragment
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetAveriaDetalleBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetMedidorMaterialBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.Arasoftsolutions.tecniapp_ice.jornada.HorasDeCaso
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.google.android.material.textfield.TextInputLayout
import com.Arasoftsolutions.tecniapp_ice.ui.admin.MapCoordinatePickerBottomSheet.Companion.TAG
import com.Arasoftsolutions.tecniapp_ice.ui.materiales.MaterialMetadataRules
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.core.view.isInvisible
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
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
    /** El medidor que tenía el servicio antes de instalar otro; se corrige si el reporte venía con uno equivocado. */
    private var medidorDelServicio = ""
    /** Se piden solo si faltan o si la persona toca Corregir. */
    private var pideMedidor = false
    private var pideLugar = false
    private var pideTipo = false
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
    private var diaSalida: Long? = null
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
    private lateinit var trabajo: TrabajoAveriaView
    private lateinit var falla: MismaFallaView
    /** La parte abierta del caso (`btnParte…`). */
    private var parte = View.NO_ID
    /** Resolver también las averías unidas a esta. */
    private var cerrarUnidas = true
    /** Localización y dirección: las completa la red si la avería llegó sin ellas. */
    private var lugar = ""
    private var direccion = ""
    private var nombresPueblo: Map<String, String> = emptyMap()

    private val selectorEvidencias = SelectorEvidencias(this, conPdf = false) { uri, fuente ->
        evidencias.add(EvidenciaFoto(uri, fuente))
        renderEvidencias()
        refreshResolvedEditionState()
    }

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
        if (!::item.isInitialized) {
            item = extractItem()
        }
        // Inhabilitar cancelación por gestos o back del BottomSheet de detalle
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
        val draft = borrador()
        tipoSeleccionado = draft?.tipoAfectacion ?: item.tipoAfectacion
        clienteSeleccionado = draft?.cliente ?: item.cliente
        medidorDelServicio = item.cambio?.medidorAnterior ?: (draft?.numeroMedidor?.trim()?.ifEmpty { null } ?: item.numeroMedidor?.trim()?.ifEmpty { null } ?: item.red.m)
        evidencias.clear()
        evidencias.addAll(draft?.evidencias ?: item.evidencias)

        trabajo = TrabajoAveriaView(b.contenedorCausa, b.contenedorProteccion, b.contenedorDanos, b.contenedorReporte, ::fusiblesDelCamion, ::conFusibles, { b.etCausa.setText(it) }) { b.tilCausa.error = null; refreshResolvedEditionState() }
        trabajo.poner(
            draft?.causaTipo ?: item.causaTipo, draft?.proteccion ?: item.proteccion, if (draft != null) draft.danos else item.danos,
            if (draft != null) draft.reporte else item.reporte, enviado = item.reporte != null
        )
        falla = MismaFallaView(this, vm, b.contenedorFalla, { vm.isSubregionAllowed(item) && !vm.fueraDeZona(item) && !vm.soloVe() }, ::abrirOtra, ::verPoste, ::pintarUnidas)
        falla.mostrar(item)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { vm.nombresPueblo.collectLatest { nombresPueblo = it; b.tvLugar.text = Lugar.titulo(item.copy(localizacion = lugar), it) } }

        b.btnCerrar.setOnClickListener { dismissAllowingStateLoss() }
        b.grupoPartes.addOnButtonCheckedListener { _, id, si -> if (si && id != parte) { parte = id; mostrarPartes() } }
        b.btnAgregarEvidencia.setOnClickListener { selectorEvidencias.abrir() }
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
            openTimePicker(b.etHoraInicio) { h, m ->
                b.etHoraInicio.setText(String.format(Locale.getDefault(), "%02d:%02d", h, m))
            }
        }
        listOf(b.etHoraLlegada, b.etHoraRestablecido, b.etHoraFin).forEach { campo ->
            campo.setOnClickListener { if (finalInputsEnabled) openTimePicker(campo) { h, m -> campo.setText("%02d:%02d".format(Locale.ROOT, h, m)) } }
        }
        listOf(b.etHoraInicio, b.etHoraLlegada, b.etHoraRestablecido, b.etHoraFin).forEach { campo ->
            fun puede() = if (campo == b.etHoraInicio) horaInicioEditable else finalInputsEnabled
            campo.inputType = InputType.TYPE_NULL
            campo.keyListener = null
            campo.showSoftInputOnFocus = false
            campo.setOnFocusChangeListener { v, conFoco -> if (conFoco && puede()) v.performClick() }
            campo.setOnLongClickListener { if (puede()) { campo.setText(""); true } else false }
        }
        // Al marcar la hora, el kilometraje que casi siempre se repite queda puesto y se puede corregir.
        listOf(b.btnAhora1 to b.etHoraInicio, b.btnAhora2 to b.etHoraLlegada, b.btnAhora3 to b.etHoraRestablecido, b.btnAhora4 to b.etHoraFin).forEach { (boton, campo) ->
            boton.setOnClickListener {
                if (campo == b.etHoraInicio) diaSalida = System.currentTimeMillis()
                campo.setText(horaFormatter.format(Date()))
                if (campo == b.etHoraRestablecido && b.etKmRestablecido.text.isNullOrBlank()) b.etKmRestablecido.setText(b.etKmLlegada.text)
            }
        }
        listOf(b.etHoraInicio, b.etHoraLlegada, b.etHoraRestablecido, b.etHoraFin, b.etKmInicio, b.etKmLlegada, b.etKmRestablecido).forEach { it.doAfterTextChanged { pintarRecorrido() } }

        bindHeader(estadoInicial)
        bindInputs()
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
                        val prefill = borrador()?.vehiculo ?: item.vehiculo ?: vm.vehiculoPreferido()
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
            val datos = datosValidos(Guardado.NADA) ?: return@setOnClickListener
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
        b.cardHorarios.isVisible = muestraInicio(estadoActual) && hayVehiculo
        b.etHoraInicio.isEnabled = horaInicioEditable && hayVehiculo
        b.etKmInicio.isEnabled = horaInicioEditable && hayVehiculo
    }

    /** Al corregir una resuelta también se ven las horas y los kilómetros. */
    private fun muestraInicio(estado: Estado) = when (estado) {
        Estado.PENDIENTE, Estado.ASIGNADA, Estado.EN_ATENCION -> true
        Estado.RESUELTA -> true
        Estado.ANULADA -> false
    }

    /** Los momentos ya anotados se ven llenos; el kilometraje sugiere el anterior. */
    private fun pintarRecorrido() {
        if (_b == null) return
        val horas = listOf(b.etHoraInicio, b.etHoraLlegada, b.etHoraRestablecido, b.etHoraFin)
        val kms = listOf(b.tilKmInicio, b.tilKmLlegada, b.tilKmRestablecido, b.tilKmFinal)
        val puntos = listOf(b.punto1, b.punto2, b.punto3, b.punto4)
        val hilos = listOf(b.hilo1, b.hilo2, b.hilo3, b.hilo4)
        // El día de una hora que no es de hoy, para que se note antes de guardar.
        val ahora = System.currentTimeMillis()
        val reales = ReglasDeCaso.horas(FormularioCaso(horas[0].text.toString(), horas[1].text.toString(), horas[2].text.toString(), horas[3].text.toString(), diaSalida = diaSalida), horasPrevias(), ahora)
        listOf(b.tilHoraInicio to reales.inicio, b.tilHoraLlegada to reales.llegada, b.tilHoraRestablecido to reales.restablecido, b.tilHoraFinal to reales.fin)
            .forEach { (til, ms) -> til.helperText = ms?.let { HorasDeCaso.nota(it, ahora, ZONA_CR) }?.ifEmpty { null } }
        horas.forEachIndexed { i, h ->
            val lleno = !h.text.isNullOrBlank()
            puntos[i].isActivated = lleno
            hilos[i].setBackgroundColor(ContextCompat.getColor(requireContext(), if (lleno) R.color.primary else R.color.outline))
            if (i > 0) {
                val anterior = (i - 1 downTo 0).firstNotNullOfOrNull { kms[it].editText?.text?.toString()?.ifBlank { null } }
                kms[i].helperText = if (finalInputsEnabled && kms[i].editText?.text.isNullOrBlank() && anterior != null) "Va en $anterior" else null
            }
        }
    }

    /** Antes de atender todo va seguido; después, una parte a la vez. El peligro se ve en todas. */
    private fun mostrarPartes() {
        val hay = estadoActual == Estado.EN_ATENCION || estadoActual == Estado.RESUELTA
        if (!hay) parte = View.NO_ID else if (parte == View.NO_ID) parte = if (estadoActual == Estado.EN_ATENCION) R.id.btnParteAtencion else R.id.btnParteCaso
        b.grupoPartes.isVisible = hay
        if (hay) b.grupoPartes.check(parte)
        mapOf(R.id.btnParteCaso to b.parteCaso, R.id.btnParteAtencion to b.parteAtencion, R.id.btnParteTrabajo to b.parteTrabajo, R.id.btnParteCuadrilla to b.parteCuadrilla)
            .forEach { (id, caja) -> caja.isVisible = !hay || id == parte }
        b.avisoGenera.isVisible = hay && item.red.g && parte != R.id.btnParteCaso
        if (b.avisoGenera.isVisible && b.avisoGenera.childCount == 0) b.avisoGenera.aviso("Este cliente genera su propia electricidad.", "Puede haber tensión aunque la línea esté abierta.", TonoAviso.PELIGRO)
    }

    private fun pintarUnidas() {
        if (_b == null) return
        b.contenedorUnidas.removeAllViews()
        val unidas = falla.unidasAbiertas
        b.contenedorUnidas.isVisible = estadoActual == Estado.EN_ATENCION && inputsEditable && unidas.isNotEmpty()
        if (!b.contenedorUnidas.isVisible) return
        b.contenedorUnidas.tarjeta {
            addView(com.google.android.material.materialswitch.MaterialSwitch(context).apply {
                text = if (unidas.size == 1) "Resolver también la avería unida" else "Resolver también las ${unidas.size} averías unidas"
                minHeight = (56 * resources.displayMetrics.density).toInt()
                isChecked = cerrarUnidas
                setOnCheckedChangeListener { _, si -> cerrarUnidas = si }
            })
            texto("Quedan con estas horas y esta causa: ${unidas.joinToString(", ") { it.numero }}.", tenue = true)
        }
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

        ponerLugar(item.localizacion.orEmpty(), item.direccion.orEmpty())

        bindRegistrada()
        fichaServicio.mostrar(item)
        bindIce()
        buscarOrden()
        bindCambioDeMedidor()
    }

    private fun ponerLugar(localizacion: String, direccion: String) {
        lugar = localizacion
        this.direccion = direccion
        b.tvLugar.text = Lugar.titulo(item.copy(localizacion = localizacion, direccion = direccion), nombresPueblo)
        pintarDatos()
    }

    private var ordenSap = ""

    /** Se consulta al abrir: la de una avería nueva sale en cuanto está en la lista de SAP. */
    private fun buscarOrden() {
        val numero = item.numero
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            ordenSap = OrdenesSap.de(requireContext(), listOf(numero))[numero]?.ifEmpty { OrdenesSap.SIN_ORDEN } ?: return@launch
            pintarDatos()
        }
    }

    /** Siempre los mismos datos y en el mismo orden que la web. */
    private fun pintarDatos() {
        if (_b == null) return
        val formato = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        val medidor = b.etMedidor.text?.toString()?.trim().orEmpty().ifEmpty { item.numeroMedidor?.trim()?.ifEmpty { null } ?: item.red.m }
        b.contenedorDatos.removeAllViews()
        b.contenedorDatos.pares(listOf(
            "Localización" to Lugar.localizacion(item.copy(localizacion = lugar)).ifEmpty { "—" }, "Dirección" to direccion, "Medidor" to medidor, "NISE" to item.nise,
            "Orden SAP" to ordenSap, "Agencia" to item.agencia, "Región" to item.region, "Clientes afectados" to item.clientes, "Afectación" to if (tipoSeleccionado == TipoAfectacion.CLIENTE) "Un cliente" else "Un sector",
            "Se reportó" to formato.format(item.fechaMillis), "Se restableció" to item.restablecido(requireContext()) { formato.format(it) }
        ))
    }

    private fun verPoste(localizacion: String) {
        findNavController().navigate(R.id.averiasMapFragment, MapaFragment.deMedidor(localizacion, "", "", ""))
        dismiss()
    }
    private val fichaServicio by lazy { FichaServicioView(this, b.contenedorFicha, b.contenedorCliente, ::ponerLugar, ::completarConLaRed, ::abrirOtra) }

    /** Lo que ya se sabe del servicio entra solo al formulario. */
    private fun completarConLaRed(red: Red) {
        if (_b == null || estadoActual == Estado.RESUELTA || !inputsEditable) return
        val medidor = red.m.trim()
        if (medidor.isNotEmpty() && medidorDelServicio.isEmpty()) {
            medidorDelServicio = medidor
            if (b.etMedidor.text.isNullOrBlank()) { lastMedidorLookup = medidor; b.etMedidor.setText(medidor); pideMedidor = false }
        }
        val lugar = red.l.filter(Char::isDigit)
        if (lugar.isNotEmpty() && b.etLocalizacion.text.isNullOrBlank()) { b.etLocalizacion.setText(lugar.padStart(12, '0')); pideLugar = false }
        pintarServicio()
    }

    /** El documento que se manda al centro de operación para que corrijan el medidor en el sistema del ICE. */
    private fun bindCambioDeMedidor() {
        b.contenedorCambio.removeAllViews()
        val c = item.cambio ?: return
        b.contenedorCambio.tarjeta("Cambio de medidor") {
            pares(listOf("Retirado" to c.medidorAnterior, "Lectura" to (c.lecturaAnterior ?: "No visible"), "Instalado" to c.medidorInstalado, "Lectura inicial" to c.lecturaNueva))
            boton("Enviar al centro de operación", R.drawable.ic_share_location24) { boton ->
                boton.isEnabled = false
                val app = requireContext().applicationContext
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                    try {
                        val i = DocumentoMedidor.armar(item, c)
                        val archivo = withContext(Dispatchers.IO) { Documentos.crear(app, "${i.nombreArchivo}.pdf") { InformePdf(app, i).escribir(it) } }
                        context?.let { Documentos.ver(it, archivo) }
                    } catch (e: java.io.IOException) {
                        Snackbar.make(b.root, "No se pudo crear el documento. Revisa el espacio del teléfono.", Snackbar.LENGTH_LONG).show()
                    } finally {
                        boton.isEnabled = true
                    }
                }
            }
        }
    }

    private fun lugarCompleto() = b.etLocalizacion.text?.toString()?.trim().orEmpty().let { it.length in 9..12 && it.all(Char::isDigit) }

    /** Medidor y localización conocidos se muestran; los campos salen solo cuando hacen falta. */
    private fun pintarServicio() {
        if (_b == null) return
        val visible = estadoActual == Estado.EN_ATENCION
        val esCliente = tipoSeleccionado == TipoAfectacion.CLIENTE
        val medidor = b.etMedidor.text?.toString()?.trim().orEmpty()
        if (medidor.isEmpty()) pideMedidor = true
        if (!lugarCompleto()) pideLugar = true
        b.cardTipoAfectacion.isVisible = visible && pideTipo
        b.cardMedidorInput.isVisible = visible && esCliente && pideMedidor
        b.cardLocalizacionInput.isVisible = if (visible) pideLugar else estadoActual == Estado.RESUELTA
        val sabeMedidor = esCliente && !pideMedidor
        b.cardServicio.isVisible = visible
        b.contenedorServicio.apply {
            removeAllViews()
            if (!b.cardServicio.isVisible) return@apply
            texto("Servicio", R.style.TextAppearance_Tecni_TitleSmall)
            pares(listOfNotNull(
                "Afectación" to if (esCliente) "Un cliente" else "Un sector",
                ("Medidor" to medidor).takeIf { sabeMedidor },
                ("Medidor retirado" to medidorDelServicio).takeIf { sabeMedidor && medidorInstalado() == medidor && medidorDelServicio != medidor },
                ("Localización" to ReglasRotulo.codigo(b.etLocalizacion.text.toString()).ifEmpty { b.etLocalizacion.text.toString() }).takeIf { !pideLugar }
            ))
            if (pideLugar && lugar.isEmpty() && item.cerca != null) texto(Lugar.localizacion(item.copy(localizacion = "")), tenue = true)
            if (inputsEditable && !(pideTipo && pideLugar)) boton("Corregir", R.drawable.ic_edit) {
                pideTipo = true
                pideMedidor = esCliente
                pideLugar = true
                pintarServicio()
                (if (esCliente) b.etMedidor else b.etLocalizacion).requestFocus()
            }
        }
    }

    private fun medidorInstalado(): String? = materialesSeleccionados.values.firstNotNullOfOrNull { it.medidorInstalado?.numero?.trim()?.ifEmpty { null } }

    /** Abre otra avería desde la ficha: la anterior aquí, o la que comparte la falla. */
    private fun abrirOtra(caso: String) {
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val otra = com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase.getInstance(app).averiaDao().getByCaseId(caso)?.aUi() ?: return@launch
            val hoja = newInstance(otra)
            // En el panel de la tableta se reemplaza; en el teléfono se abre encima y al cerrarla se vuelve a esta.
            if (showsDialog) hoja.show(parentFragmentManager, "detalle_averia_$caso")
            else parentFragmentManager.beginTransaction().replace(id, hoja).commit()
        }
    }

    /** Lo que el ICE escribe en Aranda sobre el caso. */
    private fun bindIce() {
        val formato = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        b.contenedorIce.removeAllViews()
        val datos = listOf("Estado" to item.estadoIce, "Salida del vehículo" to item.salidaIce?.let(formato::format), "Causa" to item.causaClor, "Observaciones" to item.observacionesClor)
        if (datos.any { !it.second.isNullOrBlank() }) b.contenedorIce.tarjeta("Lo que dice el ICE") { pares(datos) }
        val anoto = listOf(item.causa, item.observaciones).filter { it.isNotBlank() }
        if ((estadoActual == Estado.PENDIENTE || estadoActual == Estado.ASIGNADA || estadoActual == Estado.ANULADA) && anoto.isNotEmpty()) b.contenedorIce.tarjeta("Lo que anotó el técnico") { texto(anoto.joinToString("\n")) }
        b.tilCausa.helperText = item.causaClor?.takeIf { it.isNotBlank() }?.let { "El ICE anotó: $it" }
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

    private fun bindInputs() {
        val draft = borrador()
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
        diaSalida = draft?.diaSalida
        // En un caso nuevo la salida es ahora; la escrita hace rato ya no sirve.
        b.etHoraInicio.setText(if (esNuevaAtencion) draft?.takeIf { System.currentTimeMillis() - it.en < BORRADOR_MS }?.horaInicio ?: horaFormatter.format(Date()) else draft?.horaInicio ?: formatHora(item.horaAtencionInicio))
        // Si el ICE ya dio la hora en que volvió, se propone.
        val vuelve = item.restablecidoMillis ?: item.cierreIce?.takeIf { it > (item.horaAtencionInicio ?: Long.MAX_VALUE) }
        b.etHoraRestablecido.setText(draft?.restablecido ?: formatHora(vuelve))
        b.etKmRestablecido.setText(draft?.kmRestablecido ?: item.kilometrajeRestablecido?.let(::formatKilometraje).orEmpty())
        b.etHoraFin.setText(draft?.horaFinal ?: formatHora(item.horaAtencionFinal))
        b.etKmLlegada.setText(draft?.kmLlegada ?: item.kilometrajeLlegada?.let(::formatKilometraje).orEmpty())
        b.etKmInicio.setText(draft?.kmInicio ?: item.kilometrajeInicio?.let(::formatKilometraje).orEmpty())
        b.etKmFinal.setText(draft?.kmFinal ?: item.kilometrajeFinal?.let(::formatKilometraje).orEmpty())
        val medidor = draft?.numeroMedidor ?: item.numeroMedidor?.trim()?.ifEmpty { null } ?: item.red.m
        // Ya se conoce: no hace falta buscarlo otra vez.
        lastMedidorLookup = medidor.ifBlank { null }
        b.etMedidor.setText(medidor)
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
                // Lo conocido se conserva: el medidor solo se guarda si la afectación es de un cliente.
                medidorLookupJob?.cancel()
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
                renderMedidorInfo(null)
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
                        // Era otro medidor: su localización reemplaza a la del reporte.
                        medidorDelServicio = lastMedidorLookup.orEmpty()
                        pideMedidor = false
                        state.medidor.localizacion?.toString()?.takeIf { it.isNotBlank() }?.let { loc ->
                            b.etLocalizacion.setText(loc.padStart(12, '0'))
                            pideLugar = false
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
                        medidorDelServicio = state.numero
                        pideLugar = true
                        b.tilLocalizacion.helperText = getString(R.string.averia_confirma_localizacion)
                        pintarServicio()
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
            b.etHoraRestablecido,
            b.etKmRestablecido,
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
        val current = collectFormData(Guardado.NADA)?.normalizedForDiff() ?: run {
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
        val clienteTexto = when {
            medidor?.cliente?.isNotBlank() == true -> medidor.cliente!!.trim()
            clienteSeleccionado?.isNotBlank() == true -> clienteSeleccionado!!.trim()
            item.cliente?.isNotBlank() == true -> item.cliente!!.trim()
            else -> ""
        }
        fichaServicio.nombre = clienteTexto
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
        b.tvMedidorDetalle.apply {
            text = detalleParts.joinToString(" • ")
            isVisible = esCliente && detalleParts.isNotEmpty()
        }

        pintarDatos()
        pintarServicio()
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

    val ajena = !pertenece && (estado == Estado.PENDIENTE || estado == Estado.ASIGNADA) && vm.fueraDeZona(item)
    val soloVe = vm.soloVe()
    pintarAvisos(clorResuelta, ajena, soloVe && estado != Estado.RESUELTA)

    val puedeEditarInicio = !soloVe && !ajena && !regionMismatch && !clorResuelta && !asignadaAOtro &&
        (
            estado == Estado.PENDIENTE ||
                estado == Estado.ASIGNADA ||
                (estado == Estado.EN_ATENCION && pertenece) ||
                (estado == Estado.RESUELTA && pertenece && habilitarEdicionResuelta)
            )

    val puedeEditarCompleto = !soloVe && !regionMismatch && !clorResuelta &&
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
        regionMismatch = regionMismatch || ajena || (soloVe && estado != Estado.RESUELTA)
    )
    if (soloVe) listOf(b.btnEditar, b.btnRevertirPendiente, b.btnEliminar).forEach { it.isVisible = false }
}

private fun pintarAvisos(clor: Boolean, ajena: Boolean, soloVe: Boolean) {
    b.contenedorAvisos.removeAllViews()
    if (clor) b.contenedorAvisos.aviso("El CLOR ya registró este caso como resuelto; no se puede modificar.", tono = TonoAviso.INFO)
    if (soloVe) b.contenedorAvisos.aviso(if (vm.usuarioActual.value.esperaAprobacion) Permisos.POR_CONFIRMAR else Permisos.SOLO_CONSULTA, tono = TonoAviso.INFO)
    else if (ajena) b.contenedorAvisos.aviso(ReglasDeCaso.FUERA_DE_ZONA)
    val permiso = item.emergencia.ifEmpty { vm.permisoPara(item) }
    if (permiso.isNotEmpty()) b.contenedorAvisos.aviso("Permiso de emergencia:", permiso, TonoAviso.INFO)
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
    b.actvVehiculo.isEnabled = puedeSeleccionarVehiculo

    // Técnicos y materiales: visible en EN_ATENCION/RESUELTA, pero editables no cuando resuelta sin edición
    b.tvSeccionTecnicos.isVisible = false
    b.cardTecnicos.isVisible = showCompleto
    b.cardMateriales.isVisible = showCompleto && !esResuelta
    b.cardEvidencias.isVisible = showCompleto
    b.tvSeccionRegistro.isVisible = false
    // Ocultar tipo afectación y medidor cuando está resuelta
    estadoActual = estado
    pintarServicio()
    b.cardCausa.isVisible = showCompleto
    b.cardObservaciones.isVisible = showCompleto && puedeEditarCompleto
    b.tilCausa.isVisible = puedeEditarCompleto
    // Con las partes a la vista, su nombre ya hace de título.
    b.tvSeccionHorarios.isVisible = showInicio && !showCompleto
    b.tvSeccionHorarios.text = "Salida"
    mostrarPartes()
    listOf(b.paso2, b.paso3, b.paso4).forEach { it.isVisible = showCompleto }
    b.hilo1.isInvisible = !showCompleto
    b.btnAhora1.isVisible = puedeEditarInicio
    listOf(b.btnAhora2, b.btnAhora3, b.btnAhora4).forEach { it.isVisible = puedeEditarCompleto }
    trabajo.pintar(showCompleto, puedeEditarCompleto, b.etCausa.text?.toString()?.trim().orEmpty(), b.etObs.text?.toString()?.trim().orEmpty())
    pintarRecorrido()
    pintarUnidas()

    b.toggleTipoAfectacion.isVisible = showCompleto && !esResuelta
    b.toggleTipoAfectacion.isEnabled = puedeEditarCompleto
    b.btnTipoCliente.isEnabled = puedeEditarCompleto
    b.btnTipoSector.isEnabled = puedeEditarCompleto
    // Ocultar búsqueda de técnico y material cuando resuelta (sin edición)
    b.tilTecnicoBuscar.isVisible = showCompleto && (!esResuelta || enEdicionResuelta)
    b.tilMaterialBuscar.isVisible = showCompleto && !esResuelta
    b.tilMedidor.isVisible = showCompleto && !esResuelta && tipoSeleccionado == TipoAfectacion.CLIENTE
    b.tilLocalizacion.isVisible = showCompleto
    b.tilObs.isVisible = showCompleto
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
    b.tilHoraRestablecido.setEnabledDeep(puedeEditarCompleto)
    b.tilKmRestablecido.setEnabledDeep(puedeEditarCompleto)

    b.tilHoraInicio.setEnabledDeep(puedeEditarInicio)
    b.tilKmInicio.setEnabledDeep(puedeEditarInicio)

    b.actvTecnico.isEnabled = puedeEditarCompleto
    b.actvMaterial.isEnabled = puedeEditarCompleto
    b.chipGroupTecnicos.isEnabled = puedeEditarCompleto
    b.btnInvitarCuadrilla.isVisible = showCompleto && puedeEditarCompleto
    b.chipGroupMateriales.isEnabled = puedeEditarCompleto
    b.btnAgregarEvidencia.isEnabled = puedeEditarCompleto
    val quita = b.btnAgregarEvidencia.isEnabled && b.btnAgregarEvidencia.isVisible
    if (b.containerEvidencias.tag != quita) { b.containerEvidencias.tag = quita; renderEvidencias() }

    // Horas y km: panel completo oculto si no hay vehículo seleccionado
    val hayVehiculo = !vehiculoSeleccionado.isNullOrBlank()
    b.cardHorarios.isVisible = showInicio && hayVehiculo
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

    // Coordinación ve y asigna, pero no atiende.
    val atiende = vm.atiende()

    // Regla global: CLOR resuelta = solo lectura (solo exportar + cerrar)
    if (clorResuelta) {
        b.btnExportar.isVisible = false
        b.btnExportar.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { DocumentoAveria.ver(requireContext(), item, nombresPueblo) }
        }
        return
    }

    // Asignada a otro: bottomsheet sin acciones
    if (asignadaAOtro) return

    when (estado) {
        Estado.PENDIENTE -> {
            // BottomSheet: Atender + Anular (NO asignar)
            b.btnAtender.isVisible = atiende
            b.btnAtender.text = getString(R.string.averia_iniciar_atencion)
            b.btnAtender.setOnClickListener {
                val data = datosValidos(Guardado.INICIAR) ?: return@setOnClickListener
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
            b.btnAtender.isVisible = atiende
            b.btnAtender.text = getString(R.string.averia_iniciar_atencion)
            b.btnAtender.isEnabled = pertenece
            b.btnAtender.setOnClickListener {
                if (!pertenece) return@setOnClickListener
                val data = datosValidos(Guardado.INICIAR) ?: return@setOnClickListener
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
                val data = datosValidos(Guardado.RESOLVER) ?: return@setOnClickListener
                vm.onResolver(item, data, unidas = if (cerrarUnidas) falla.unidasAbiertas.map { it.id } else emptyList())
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
                parte = R.id.btnParteAtencion
                snapshotEdicionResuelta = collectFormData(Guardado.NADA)?.normalizedForDiff()
                tieneCambiosEdicionResuelta = false
                renderState()
            }

            b.btnResolver.isVisible = pertenece && habilitarEdicionResuelta
            b.btnResolver.text = getString(R.string.averia_guardar_resolucion)
            b.btnResolver.isEnabled = pertenece && habilitarEdicionResuelta && tieneCambiosEdicionResuelta
            b.btnResolver.setOnClickListener {
                if (!pertenece || !habilitarEdicionResuelta) return@setOnClickListener
                val data = datosValidos(Guardado.RESOLVER) ?: return@setOnClickListener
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
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { DocumentoAveria.ver(requireContext(), item, nombresPueblo) }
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

    /** Abre en la hora que ya tiene el campo; vacío, en la de ahora. */
    private fun openTimePicker(campo: TextInputEditText, onPick: (Int, Int) -> Unit) {
        val cal = Calendar.getInstance()
        val (hora, minuto) = campo.text?.split(':')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: listOf(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        TimePickerDialog(requireContext(), { _, h, m -> onPick(h, m) },
            hora, minuto, true
        ).show()
    }

    /** Con lo que este caso ya había descontado de ese camión. */
    private fun fusiblesDelCamion(): List<MaterialUso> {
        val ya = if (VehiculoPlacaUtils.mismaPlaca(item.vehiculo, vehiculoSeleccionado)) item.materialesDetalle.groupBy { it.codigo }.mapValues { (_, l) -> l.sumOf { it.cantidad } } else emptyMap()
        val hay = inventarioPorCodigo.values.map { MaterialUso(it.codigoMaterial, it.descripcionMaterial, it.cantidadDisponible.toInt() + (ya[it.codigoMaterial] ?: 0)) }
        return (hay + item.materialesDetalle.filter { it.codigo in ya && it.codigo !in inventarioPorCodigo }).filter { CatalogoTrabajo.esFusible(it.descripcion) }.sortedBy { it.descripcion }
    }

    private fun conFusibles(antes: List<Dano>, ahora: List<Dano>) {
        val l = CatalogoTrabajo.materialesConFusibles(materialesSeleccionados.values.toList(), antes, ahora) { c -> inventarioPorCodigo[c]?.descripcionMaterial ?: c }
        materialesSeleccionados.clear()
        l.forEach { materialesSeleccionados[it.codigo] = it }
        renderMateriales()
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
        medidorLookupJob?.cancel()
        lastMedidorLookup = numeroNuevo
        b.etMedidor.setText(numeroNuevo)
        // Cambia el número; el cliente y la localización del servicio son los mismos.
        pideMedidor = false
        pintarServicio()
    }

    private fun scrollToDetalleMedidor() {
        irAParte(R.id.btnParteAtencion)
        b.tilMedidor.doOnPreDraw { campo ->
            campo.requestRectangleOnScreen(android.graphics.Rect(0, 0, campo.width, campo.height))
            _b?.etMedidor?.requestFocus()
        }
        b.root.invalidate()
    }

    private fun irAParte(id: Int) {
        if (b.grupoPartes.isVisible) b.grupoPartes.check(id)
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
        if (!numeroPrefill.isNullOrBlank()) {
            binding.etNumero.setText(numeroPrefill)
            binding.etNumero.setSelection(binding.etNumero.text?.length ?: 0)
        }
        // Mostrar medidor anterior (read-only)
        val medidorAnteriorNumero = medidorDelServicio.ifBlank { getString(R.string.averia_medidor_sin_datos) }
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
        tecnicosSeleccionados.toList().forEach { (key, tecnico) ->
            val quitar = {
                tecnicosSeleccionados.remove(key)
                tecnicosQuitados += key
                renderTecnicos()
                refreshResolvedEditionState()
            }
            b.chipGroupTecnicos.persona(tecnico.nombre.ifBlank { tecnico.cedula.orEmpty() }, tecnico.cedula.takeIf { tecnico.nombre.isNotBlank() }, quitar.takeIf { editable })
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

    /** Lo escrito sin guardar en el estado actual del caso. */
    private fun borrador(): AveriaDraft? = vm.getDraft(item.id)?.takeIf { it.estado == item.estado }

    /** En un caso nuevo no cuentan las de una atención anterior. */
    private fun horasPrevias() = if (estadoActual == Estado.PENDIENTE || estadoActual == Estado.ASIGNADA) HorasCaso() else HorasCaso(item.horaAtencionInicio?.takeIf { it > 0 }, item.horaLlegada, item.restablecidoMillis, item.horaAtencionFinal)

    private fun formatHora(millis: Long?): String =
        millis?.takeIf { it > 0 }?.let { horaFormatter.format(it) } ?: ""

    /** Lo escrito, o null llevando la vista al primer campo con error: podía quedar fuera de pantalla. */
    private fun datosValidos(contexto: Guardado): AveriaActionData? {
        collectFormData(contexto)?.let { return it }
        campos().entries.firstOrNull { it.value.error != null }?.let { (cual, campo) ->
            irAParte(if (cual == CampoCaso.CAUSA || cual == CampoCaso.OBSERVACIONES) R.id.btnParteTrabajo else R.id.btnParteAtencion)
            campo.doOnPreDraw { campo.requestRectangleOnScreen(android.graphics.Rect(0, 0, campo.width, campo.height)) }
            Snackbar.make(b.root, campo.error.toString(), Snackbar.LENGTH_LONG).show()
        }
        return null
    }

    private fun campos() = linkedMapOf(
        CampoCaso.VEHICULO to b.tilVehiculo, CampoCaso.INICIO to b.tilHoraInicio, CampoCaso.KM_INICIO to b.tilKmInicio, CampoCaso.LLEGADA to b.tilHoraLlegada, CampoCaso.KM_LLEGADA to b.tilKmLlegada,
        CampoCaso.RESTABLECIDO to b.tilHoraRestablecido, CampoCaso.KM_RESTABLECIDO to b.tilKmRestablecido, CampoCaso.FIN to b.tilHoraFinal, CampoCaso.KM_FINAL to b.tilKmFinal,
        CampoCaso.LOCALIZACION to b.tilLocalizacion, CampoCaso.CAUSA to b.tilCausa, CampoCaso.OBSERVACIONES to b.tilObs
    )

    private fun collectFormData(contexto: Guardado = Guardado.NADA): AveriaActionData? {
        val causa = b.etCausa.text?.toString()?.trim().orEmpty()
        val obs = b.etObs.text?.toString()?.trim()
        val vehiculo = b.actvVehiculo.text?.toString()?.trim()?.takeIf { it.isNotBlank() && vehiculosOpciones.contains(it) }
            ?: vehiculoSeleccionado?.takeIf { it.isNotBlank() }
        val atendido = vm.nombreTecnicoActual()
        val uid = vm.usuarioActual.value?.uid ?: item.tecnicoUid

        fun t(e: TextInputEditText) = e.text?.toString()?.trim().orEmpty()
        val escrito = FormularioCaso(
            t(b.etHoraInicio), t(b.etHoraLlegada), t(b.etHoraRestablecido), t(b.etHoraFin), t(b.etKmInicio), t(b.etKmLlegada), t(b.etKmRestablecido), t(b.etKmFinal),
            vehiculo.orEmpty(), causa, trabajo.causaTipo, obs.orEmpty(), t(b.etLocalizacion), diaSalida
        )
        campos().values.forEach { it.error = null }
        val h = when (val r = ReglasDeCaso.revisar(escrito, contexto, horasPrevias(), ultimoKmRegistrado)) {
            is Revision.Mal -> {
                if (r.campo == CampoCaso.LOCALIZACION) { pideLugar = true; pintarServicio() }
                campos().getValue(r.campo).error = r.mensaje
                return null
            }
            is Revision.Bien -> r.horas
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
        return AveriaActionData(
            // Sin detalle escrito, la causa es la elegida.
            causa = causa.ifEmpty { CatalogoTrabajo.de(requireContext()).nombreDeCausa(trabajo.causaTipo) },
            observaciones = obs,
            vehiculo = vehiculo,
            materiales = materiales,
            atendidoPorUid = uid,
            atendidoPorNombre = atendido,
            horaLlegadaMillis = h.llegada,
            horaInicioMillis = h.inicio,
            horaFinalMillis = h.fin,
            kilometrajeLlegada = h.kmLlegada,
            kilometrajeInicio = h.kmInicio,
            kilometrajeFinal = h.kmFinal,
            cliente = cliente,
            localizacion = localizacionTexto,
            tecnicos = tecnicos,
            tipoAfectacion = tipo,
            numeroMedidor = numeroMedidor,
            medidorAnterior = medidorDelServicio.ifBlank { null },
            medidorCalle = medidorCalle,
            medidorPueblo = medidorPueblo,
            medidorMetros = medidorMetros,
            medidorPoste = medidorPoste,
            evidencias = evidencias.toList(),
            tecnicosQuitados = tecnicosQuitados.toSet(),
            restablecidoMillis = h.restablecido,
            kilometrajeRestablecido = h.kmRestablecido,
            causaTipo = trabajo.causaTipo,
            proteccion = trabajo.proteccion,
            danos = trabajo.danos,
            reporte = trabajo.reporte?.let { it.copy(detalle = it.detalle.trim()) }
        )
    }

    private fun renderEvidencias(): Unit = b.containerEvidencias.evidencias(this, evidencias.map { it.uri }, if (!b.btnAgregarEvidencia.isEnabled || !b.btnAgregarEvidencia.isVisible) null else { uri ->
        evidencias.removeAll { it.uri == uri }
        renderEvidencias()
        refreshResolvedEditionState()
    })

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
            tecnicosQuitados = tecnicosQuitados.toSet(),
            restablecido = b.etHoraRestablecido.readText(),
            kmRestablecido = b.etKmRestablecido.readText(),
            causaTipo = trabajo.causaTipo.ifEmpty { null },
            proteccion = trabajo.proteccion.ifEmpty { null },
            danos = trabajo.danos,
            reporte = trabajo.reporte,
            estado = item.estado,
            en = System.currentTimeMillis(),
            diaSalida = diaSalida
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
        bindInputs()
        renderState()
    }

    override fun onDestroyView() {
        if (persistDraftOnDestroy && (horaInicioEditable || finalInputsEnabled)) {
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
        private const val BORRADOR_MS = 15 * 60_000L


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
