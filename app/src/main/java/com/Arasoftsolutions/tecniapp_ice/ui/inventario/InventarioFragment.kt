package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import com.Arasoftsolutions.tecniapp_ice.ui.common.animarPrimeraCarga
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioConVehiculo
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentInventarioBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.casilla
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import java.text.DecimalFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

class InventarioFragment : Fragment() {

    private var _binding: FragmentInventarioBinding? = null
    private val binding get() = _binding!!

    private val viewModel: InventarioViewModel by viewModels()
    private lateinit var adapter: InventarioAdapter
    private var vehiculosAdapter: ArrayAdapter<String>? = null
    private var fabExpanded = false

    private val csvLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { viewModel.procesarCsv(it) }
    }

    private val pdfLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { viewModel.procesarPdf(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentInventarioBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = InventarioAdapter(
            showActions = true,
            onIncrease = { viewModel.ajustarCantidad(it, 1.0) },
            onDecrease = { viewModel.ajustarCantidad(it, -1.0) },
            onDelete = { mostrarConfirmacionEliminar(it) },
            onEntregar = {
                if (childFragmentManager.findFragmentByTag("entrega") == null) EntregaSheet.nueva(it.item.vehiculoId, it.item.codigoMaterial).show(childFragmentManager, "entrega")
            }
        )
        binding.listInventario.layoutManager = LinearLayoutManager(requireContext())
        binding.listInventario.adapter = adapter
        binding.listInventario.animarPrimeraCarga()
        if (abrirDescargo) { verDescargo = true; abrirDescargo = false }
        verDescargo = savedInstanceState?.getBoolean("descargo") ?: verDescargo
        setupListeners()
        pintarPestanas()
        observarEstado()
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.descargo.collect(::pintarDescargo) }
        }
    }

    private fun setupListeners() {
        binding.btnFabMain.setOnClickListener { toggleFab() }
        binding.btnFabCsv.setOnClickListener {
            collapseFab()
            csvLauncher.launch("text/csv")
        }
        binding.btnFabPdf.setOnClickListener {
            collapseFab()
            pdfLauncher.launch("application/pdf")
        }
    }

    private fun toggleFab() {
        fabExpanded = !fabExpanded
        binding.layoutFabMiniGroup.isVisible = fabExpanded
        binding.btnFabMain.setImageResource(
            if (fabExpanded) R.drawable.ic_close_sheet else R.drawable.ic_add
        )
    }

    private fun collapseFab() {
        fabExpanded = false
        binding.layoutFabMiniGroup.isVisible = false
        binding.btnFabMain.setImageResource(R.drawable.ic_add)
    }

    private fun observarEstado() {
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.progressInventario.isVisible = state.isProcessing
                    val labels = mutableListOf(getString(R.string.inventario_filtro_todos))
                    labels.addAll(state.vehiculos.map { "${it.placa} - ${it.tipo}" })
                    if (vehiculosAdapter == null) {
                        vehiculosAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, labels)
                        binding.spVehiculos.setAdapter(vehiculosAdapter)
                    } else {
                        vehiculosAdapter?.clear()
                        vehiculosAdapter?.addAll(labels)
                    }
                    val seleccion = state.vehiculoSeleccionado?.let { id ->
                        state.vehiculos.indexOfFirst { it.id == id }
                    } ?: -1
                    val index = if (seleccion >= 0) seleccion + 1 else 0
                    if (index in labels.indices) {
                        binding.spVehiculos.setText(labels[index], false)
                    }
                    binding.spVehiculos.setOnItemClickListener { _, _, position, _ ->
                        if (position == 0) {
                            viewModel.seleccionarVehiculo(null)
                        } else {
                            state.vehiculos.getOrNull(position - 1)?.id?.let { viewModel.seleccionarVehiculo(it) }
                        }
                    }

                    adapter.puedeEntregar = state.puedeEntregar
                    pintarEntregas(state)
                    adapter.submitList(state.inventario)
                    binding.tvInventarioVacio.isVisible = state.inventario.isEmpty()
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.mensajes.collect { mensaje ->
                    mensaje?.let {
                        val texto = when (it) {
                            is InventarioMensaje.Exito -> it.texto
                            is InventarioMensaje.Error -> it.texto
                        }
                        Toast.makeText(requireContext(), texto, Toast.LENGTH_SHORT).show()
                        viewModel.consumirMensaje()
                    }
                }
            }
        }
    }

    private var verDescargo = false
    /** Trabajos que la persona desmarcó. */
    private val fuera = mutableSetOf<String>()

    private fun pintarPestanas() {
        val b = _binding ?: return
        b.pestanas.removeAllViews()
        b.pestanas.opcionesCortas(listOf(false to getString(R.string.inventario_en_camion), true to getString(R.string.descargo_pendiente)), verDescargo) { verDescargo = it; collapseFab(); pintarPestanas() }
        listOf(b.contenedorEntregas, b.contenedorInventario, b.layoutFabGroup).forEach { it.isVisible = !verDescargo }
        b.contenedorDescargo.isVisible = verDescargo
    }

    /** Lo que otra cuadrilla gastó de este camión, arriba en las dos partes. */
    private fun pintarFirmas(e: DescargoUiState) {
        val caja = binding.contenedorFirmas
        caja.removeAllViews()
        val uid = viewModel.uiState.value.uid
        e.firmas.filter { it.estado == EstadoGasto.POR_APROBAR }.forEach { f ->
            caja.tarjeta(if (f.uid == uid) "Gastaste material de este camión" else "${f.nombre} gastó material de este camión") {
                texto("${Formatos.arandaCorto(f.referencia)}, ${fechaHora(f.en)}", tenue = true)
                materiales(f.materiales)
                if (f.uid == uid || !e.firma) texto("Falta que lo apruebe quien está a cargo del camión.", tenue = true)
                else {
                    boton("Aprobar", R.drawable.ic_check, TipoBoton.PRINCIPAL) { it.isEnabled = false; viewModel.responderGasto(f, true) }
                    boton("Rechazar") { rechazar(f) }
                }
            }
        }
        e.firmas.filter { it.estado == EstadoGasto.RECHAZADO && it.uid == uid }.forEach { caja.aviso("Rechazaron el material de ${Formatos.arandaCorto(it.referencia)}: ${it.nota}.", "Corrige el camión o el material en el caso.", TonoAviso.PELIGRO) }
    }

    private fun rechazar(f: FirmaDeGasto) {
        val (caja, campo) = campoDeDialogo("Por qué", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        MaterialAlertDialogBuilder(requireContext()).setTitle("Rechazar gasto").setMessage("${f.nombre} recibirá un aviso para corregir el caso.").setView(caja)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Rechazar") { _, _ -> campo.text?.toString()?.trim().orEmpty().let { if (it.isNotEmpty()) viewModel.responderGasto(f, false, it) else Toast.makeText(requireContext(), "Escribe por qué.", Toast.LENGTH_SHORT).show() } }
            .show()
    }

    private fun pintarDescargo(e: DescargoUiState) {
        pintarFirmas(e)
        val caja = binding.contenedorDescargo
        caja.removeAllViews()
        if (e.placa.isEmpty()) { caja.texto(getString(R.string.descargo_elige), tenue = true); return }
        val elegidos = e.porDescargar.filter { it.listo && it.gasto.trabajo !in fuera }.map { it.gasto }
        if (e.puede && elegidos.isNotEmpty()) caja.tarjeta("Total elegido") {
            materiales(ReglasDescargo.sumar(elegidos))
            boton(getString(R.string.descargo_solicitar), R.drawable.ic_check, TipoBoton.PRINCIPAL) {
                if (childFragmentManager.findFragmentByTag("descargo") == null) SolicitarDescargoSheet.nueva(elegidos.map { it.trabajo }).show(childFragmentManager, "descargo")
            }
        }
        caja.texto("Gastado sin descargar", R.style.TextAppearance_Tecni_TitleMedium)
        if (e.porDescargar.isEmpty()) caja.texto(if (e.listo) "Todo está descargado. Aquí aparece el material que se gasta en averías, luminarias, órdenes y colaboraciones." else "Buscando lo gastado…", tenue = true)
        e.porDescargar.forEach { p ->
            val g = p.gasto
            caja.tarjeta(g.titulo.takeUnless { e.puede && p.listo }) {
                if (e.puede && p.listo) casilla(g.titulo, g.trabajo !in fuera) { si -> if (si) fuera -= g.trabajo else fuera += g.trabajo; binding.contenedorDescargo.post { if (_binding != null) pintarDescargo(viewModel.descargo.value) } }
                texto(listOf(g.lugar.takeIf { it != g.referencia }.orEmpty(), fechaHora(g.cuando)).filter { it.isNotBlank() }.joinToString(), tenue = true)
                if (!p.listo) aviso(if (p.firma?.estado == EstadoGasto.RECHAZADO) "Rechazado: ${p.firma.nota}" else "Lo gastó ${p.firma?.nombre}. Falta aprobarlo.")
                materiales(g.materiales)
            }
        }
        if (e.solicitudes.isNotEmpty()) caja.texto("Solicitudes", R.style.TextAppearance_Tecni_TitleMedium)
        e.solicitudes.forEach { d ->
            caja.fila("${if (d.gastos.size == 1) "Un trabajo" else "${d.gastos.size} trabajos"}, ${fechaHora(d.creada)}", "${d.estado.texto}. ${d.nombre}") {
                if (childFragmentManager.findFragmentByTag("descargo") == null) DescargoSheet.de(d.id).show(childFragmentManager, "descargo")
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("descargo", verDescargo)
    }

    private var entregasPintadas: Triple<EntregasDeCamion?, Boolean, Boolean>? = null
    private var verCerradas = false

    /** Lo que espera aprobación, primero; lo ya respondido se abre al tocarlo. */
    private fun pintarEntregas(state: InventarioUiState) {
        val ahora = Triple(state.entregas, state.puedeEntregar, state.isProcessing)
        if (entregasPintadas == ahora) return
        entregasPintadas = ahora
        val caja = binding.contenedorEntregas
        caja.removeAllViews()
        val e = state.entregas ?: return
        val numero = DecimalFormat("#,##0.##")
        val hora = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
        fun fecha(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZONA_CR).format(hora)
        fun LinearLayout.materiales(x: Entrega) = x.materiales.forEach { texto("${numero.format(it.cantidad)}  ${it.descripcion.ifBlank { it.codigo }}", R.style.TextAppearance_Tecni_BodyLarge) }
        e.recibir.forEach { x ->
            caja.tarjeta("El camión ${x.placaDe} te entrega material") {
                texto("${x.origenNombre}, ${fecha(x.creada)}", tenue = true)
                materiales(x)
                if (!state.puedeEntregar) return@tarjeta
                if (x.origenUid != state.uid) boton("Aprobar", R.drawable.ic_check, TipoBoton.PRINCIPAL) { viewModel.responder(x, "APROBAR", "Material cargado a tu inventario") }.isEnabled = !state.isProcessing
                boton("Rechazar") { viewModel.responder(x, "RECHAZAR", "Entrega rechazada") }.isEnabled = !state.isProcessing
            }
        }
        e.enviadas.forEach { x ->
            caja.tarjeta("Entrega al camión ${x.placaA}") {
                texto("${x.estado.texto}. El material sigue en tu inventario.", tenue = true)
                materiales(x)
                if (state.puedeEntregar) boton("Cancelar entrega") { viewModel.responder(x, "CANCELAR", "Entrega cancelada") }.isEnabled = !state.isProcessing
            }
        }
        if (e.cerradas.isEmpty()) return
        caja.tarjeta {
            boton(if (verCerradas) "Ocultar entregas anteriores" else "Entregas anteriores") { verCerradas = !verCerradas; entregasPintadas = null; pintarEntregas(viewModel.uiState.value) }
            if (verCerradas) e.cerradas.forEach { x ->
                val mia = x.cuadrillaDe == Entregas.cuadrilla(state.vehiculos.firstOrNull { it.id == state.vehiculoSeleccionado }?.placaRaw)
                texto("${if (mia) "Al camión ${x.placaA}" else "Del camión ${x.placaDe}"}: ${x.estado.texto}${if (x.respondioNombre.isBlank()) "" else " por ${x.respondioNombre}"}", R.style.TextAppearance_Tecni_BodyLarge)
                texto("${x.materiales.joinToString { "${numero.format(it.cantidad)} ${it.descripcion}" }}. ${fecha(x.updatedAt)}", tenue = true)
            }
        }
    }

    private fun mostrarConfirmacionEliminar(item: InventarioConVehiculo) {
        val descripcion = item.item.descripcionMaterial.ifBlank { item.item.codigoMaterial }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.inventario_confirmar_eliminar_titulo))
            .setMessage(getString(R.string.inventario_confirmar_eliminar_mensaje, descripcion))
            .setPositiveButton(R.string.inventario_confirmar_eliminar_si) { _, _ ->
                viewModel.eliminarItem(item)
            }
            .setNegativeButton(R.string.inventario_confirmar_eliminar_no, null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        entregasPintadas = null
        _binding = null
    }

    companion object {
        /** Lo pide un aviso de material por aprobar o descargar. */
        var abrirDescargo = false
    }
}
