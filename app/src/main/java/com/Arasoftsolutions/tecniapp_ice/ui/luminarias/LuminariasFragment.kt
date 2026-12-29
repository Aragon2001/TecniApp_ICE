package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentLuminariasBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Posicion
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.descargar
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Reportes y reparaciones de alumbrado. Mismas reglas, textos y orden que `Luminarias.tsx` en la web. */
class LuminariasFragment : Fragment(R.layout.fragment_luminarias) {

    private val vm: LuminariasViewModel by viewModels()
    private val elegirArchivo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { cargar(it) } }
    private val permiso = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.any { it }) pedirRuta() else avisar("Sin tu ubicación no se puede ordenar la ruta.") }
    private var camiones: List<Pair<Int?, String>> = emptyList()
    private var ordenPintado = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentLuminariasBinding.bind(view)
        camiones = emptyList()
        val adaptador = LuminariaAdapter(::abrir)
        b.lista.adapter = adaptador
        b.lista.itemAnimator = null
        b.etBuscar.doAfterTextChanged { t -> vm.filtrar { it.copy(busca = t?.toString().orEmpty()) } }
        b.grupoEstado.addOnButtonCheckedListener { _, id, si -> if (si) vm.filtrar { it.copy(reparadas = id == R.id.btnReparadas) } }
        b.btnAcciones.contentDescription = getString(R.string.luminarias_acciones)
        b.btnAcciones.setOnClickListener { acciones(it) }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.estado.collect { pintar(b, adaptador, it) } }
        }
    }

    override fun onResume() {
        super.onResume()
        LuminariaDeepLink.consumirNueva()?.let { l ->
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                // El técnico espera a sus datos para que el reporte quede en su camión.
                withTimeoutOrNull(5_000) { vm.estado.first { it.yo.esJefatura || it.yo.vehiculo != null } }
                abrir(vm.nueva().copy(localizacion = l), AccionLuminaria.CREAR)
            }
            return
        }
        val id = LuminariaDeepLink.consume() ?: return
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            // Al llegar desde otra pantalla la lista todavía no ha cargado.
            val l = withTimeoutOrNull(5_000) { vm.estado.first { e -> e.lista.any { it.id == id } } }?.lista?.firstOrNull { it.id == id } ?: return@launch
            abrir(l, AccionLuminaria.VER)
        }
    }

    private fun pintar(b: FragmentLuminariasBinding, adaptador: LuminariaAdapter, e: EstadoLuminarias) {
        val f = e.filtro
        val (pendientes, reparadas) = ReglasLuminaria.filtrar(e.lista, f.busca, f.camion, f.antiguas)
        b.btnPendientes.text = "Pendientes (${pendientes.size})"
        b.btnReparadas.text = "Reparadas (${reparadas.size})"
        pintarCamiones(b, e)
        val visibles = if (f.reparadas) reparadas else f.ruta?.let { r -> pendientes.sortedBy { r[it.id]?.orden ?: Int.MAX_VALUE } } ?: pendientes
        val lamparas = pendientes.sumOf { it.cantidad }
        b.filaOrden.isVisible = visibles.isNotEmpty()
        b.tvResumen.text = if (f.reparadas) "Se muestran las del último año." else "$lamparas ${if (lamparas == 1) "lámpara" else "lámparas"} en ${pendientes.size} ${if (pendientes.size == 1) "poste" else "postes"}"
        b.orden.isVisible = !f.reparadas
        val orden = if (f.ruta != null) CERCA else if (f.antiguas) VIEJAS else CALLE
        if (orden != ordenPintado || b.orden.childCount == 0) {
            ordenPintado = orden
            b.orden.removeAllViews()
            b.orden.opcionesCortas(listOf(CALLE to "Por calle", CERCA to "Ruta desde aquí", VIEJAS to "Más viejas"), orden) { if (it == CERCA) pedirRuta() else vm.filtrar { x -> x.copy(antiguas = it == VIEJAS, ruta = null) } }
        }
        val enRuta = if (f.reparadas) emptyList() else visibles.mapNotNull { l -> f.ruta?.get(l.id)?.punto }
        b.btnRuta.isVisible = enRuta.isNotEmpty()
        b.btnRuta.setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ReglasLuminaria.enlaceDeRuta(enRuta)))) }
        if (enRuta.isNotEmpty()) b.tvResumen.append(if (enRuta.size == visibles.size) ". En el orden en que se recorre menos camino." else ". ${visibles.size - enRuta.size} sin ubicación en el mapa, al final.")
        if (enRuta.size > 10) b.tvResumen.append(" Google Maps recibe las primeras 10 paradas.")
        adaptador.submitList(visibles.take(MAXIMO).map { TextoLuminaria.fila(e, it) })
        b.tvVacio.isVisible = !e.cargando && visibles.isEmpty()
        b.tvVacio.text = when {
            f.reparadas -> "Aún no hay luminarias reparadas"
            f.camion != null && f.camion == e.yo.vehiculo -> "No hay luminarias pendientes\nMira en «Toda la agencia» si hay otras por atender."
            else -> "No hay luminarias pendientes"
        }
        b.btnAcciones.isVisible = e.yo.esJefatura || (e.yo.vehiculo != null && e.yo.puede)
    }

    private fun pedirRuta() {
        val c = requireContext()
        if (!Posicion.hayPermiso(c)) return permiso.launch(Posicion.PERMISOS)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            avisar("Armando la ruta…")
            val u = Posicion.ahora(c.applicationContext)
            if (u == null) avisar("No se pudo obtener tu ubicación. Revisa que esté encendida.")
            else if (vm.armarRuta(Coordenada(u.lat, u.lng)) == 0) avisar("Estas localizaciones no están en el mapa del ICE.")
        }
    }

    private fun pintarCamiones(b: FragmentLuminariasBinding, e: EstadoLuminarias) {
        val lista = buildList {
            e.yo.vehiculo?.let { add(it to "Mi camión") }
            add(null to "Toda la agencia")
            if (e.yo.esJefatura) e.vehiculos.filter { it.id != e.yo.vehiculo }.forEach { add(it.id to e.placa(it.id)) }
        }
        if (lista != camiones) {
            camiones = lista
            b.camiones.removeAllViews()
            lista.forEach { (id, texto) ->
                val boton = LayoutInflater.from(requireContext()).inflate(R.layout.pieza_opcion_corta, b.camiones, false) as MaterialButton
                boton.text = texto
                boton.tag = id
                boton.setOnClickListener { vm.filtrar { it.copy(camion = id) } }
                b.camiones.addView(boton)
            }
        }
        for (i in 0 until b.camiones.childCount) (b.camiones.getChildAt(i) as MaterialButton).let { it.isChecked = it.tag == e.filtro.camion }
    }

    private fun abrir(l: Luminaria, accion: AccionLuminaria) {
        if (childFragmentManager.isStateSaved || childFragmentManager.findFragmentByTag(HOJA) != null) return
        LuminariaSheet.nueva(l, accion).show(childFragmentManager, HOJA)
    }

    /** Formulario para probarlo sin sesión. */
    @androidx.annotation.VisibleForTesting
    internal fun mostrar(l: Luminaria, accion: AccionLuminaria) = abrir(l, accion)

    private fun acciones(ancla: View) {
        val e = vm.estado.value
        if (!e.yo.esJefatura) return abrir(vm.nueva(), AccionLuminaria.CREAR)
        val app = requireContext().applicationContext
        val opciones = listOf<Pair<String, () -> Unit>>(
            "Nueva luminaria" to { abrir(vm.nueva(), AccionLuminaria.CREAR) },
            "Cargar machote" to { elegirArchivo.launch(arrayOf("application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/*")) },
            "Descargar machote" to { descargar(ancla) { ArchivosLuminarias.machote(e) } },
            "Reporte en Excel" to { descargar(ancla) { withContext(Dispatchers.Default) { ArchivosLuminarias.reporte(app, e, true) } } },
            "Reporte en PDF" to { descargar(ancla) { withContext(Dispatchers.Default) { ArchivosLuminarias.reporte(app, e, false) } } }
        )
        PopupMenu(requireContext(), ancla).apply {
            opciones.forEachIndexed { i, o -> menu.add(0, i, i, o.first) }
            setOnMenuItemClickListener { opciones[it.itemId].second(); true }
        }.show()
    }

    private fun cargar(uri: android.net.Uri) {
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val e = withTimeoutOrNull(5_000) { vm.estado.first { !it.cargando } } ?: return@launch
            val app = requireContext().applicationContext
            val r = try {
                withContext(Dispatchers.IO) {
                    ReglasLuminaria.revisarMachote(ArchivosLuminarias.leer(app, uri), e.lista) { p -> e.vehiculos.firstOrNull { VehiculoPlacaUtils.mismaPlaca(e.placa(it.id), p) }?.id }
                }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                ErrorReporter.registrar("machote de luminarias", x)
                return@launch avisar("No se pudo leer el archivo.")
            }
            if (r.nuevas.isEmpty() && r.completadas.isEmpty() && r.errores.isEmpty()) return@launch avisar(if (r.repetidas > 0) "Todas esas luminarias ya estaban cargadas." else "El archivo no tiene luminarias.")
            revisar(r)
        }
    }

    /** Nada se guarda hasta que la persona ve qué trae el archivo. */
    private fun revisar(r: RevisionMachote) {
        val resumen = buildString {
            append("Nuevas: ${r.nuevas.size} (${r.nuevas.sumOf { it.cantidad }} lámparas)\n")
            append("Ya pendientes, se completan: ${r.completadas.size}\nRepetidas, no se cargan: ${r.repetidas}\nSin camión: ${r.nuevas.count { it.vehiculo == 0 }}")
            if (r.errores.isNotEmpty()) append("\n\n${if (r.errores.size == 1) "Una fila tiene un error y no se cargará" else "${r.errores.size} filas tienen errores y no se cargarán"}:\n" + r.errores.take(50).joinToString("\n"))
        }
        val hay = r.nuevas.isNotEmpty() || r.completadas.isNotEmpty()
        MaterialAlertDialogBuilder(requireContext()).setTitle("Revisar antes de cargar").setMessage(resumen).setNegativeButton(android.R.string.cancel, null)
            .apply { if (hay) setPositiveButton("Cargar") { _, _ -> guardar(r) } }.show()
    }

    private fun guardar(r: RevisionMachote) {
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val base = vm.nueva()
            vm.guardar(r.nuevas.mapIndexed { i, x ->
                base.copy(id = base.id + i, localizacion = x.localizacion, cantidad = x.cantidad, falla = x.falla, cliente = x.cliente.ifBlank { null }, contacto = x.contacto.ifBlank { null }, observaciones = x.observaciones.ifBlank { null }, vehiculoId = x.vehiculo)
            } + r.completadas)
            avisar(listOfNotNull("${r.nuevas.size} nuevas".takeIf { r.nuevas.isNotEmpty() }, "${r.completadas.size} completadas".takeIf { r.completadas.isNotEmpty() }).joinToString(" y "))
        }
    }

    private fun avisar(texto: String) {
        view?.let { Snackbar.make(it, texto, Snackbar.LENGTH_LONG).show() }
    }

    private companion object {
        const val HOJA = "luminaria"
        const val MAXIMO = 300
        const val CALLE = "calle"
        const val CERCA = "cerca"
        const val VIEJAS = "viejas"
    }
}
