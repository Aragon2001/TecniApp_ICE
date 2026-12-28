package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.app.TimePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.util.Pair
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoElegir
import com.Arasoftsolutions.tecniapp_ice.ui.common.casilla
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.google.android.material.datepicker.MaterialDatePicker
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Todos los filtros de la lista; se aplican juntos. El mismo contenido que `FiltrosAvanzados` en la web. */
class FiltrosSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: AveriasViewModel by viewModels({ requireParentFragment() })
    private lateinit var b: SheetFormularioBinding
    private lateinit var f: Filtros
    private lateinit var agencia: AgenciaUI
    private var pueblos = emptyList<PuebloAverias>()
    private var circuitos = emptyList<String>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b = SheetFormularioBinding.bind(view)
        f = vm.filtros.value
        agencia = vm.agenciaSeleccionada.value
        b.tvTitulo.text = "Filtros"
        b.btnCerrar.setOnClickListener { dismiss() }
        b.btnGuardar.text = "Aplicar filtros"
        b.btnGuardar.setOnClickListener {
            if (agencia != vm.agenciaSeleccionada.value) vm.setAgenciaIndex(vm.agencias.value.indexOf(agencia).coerceAtLeast(0))
            vm.setFiltros(f)
            dismiss()
        }
        pintar()
        recargar()
    }

    private fun recargar() = lanzar { pueblos = vm.pueblosDe(agencia, f.turno); circuitos = vm.circuitos(); pintar() }
    private fun pon(nuevo: Filtros) { f = nuevo; pintar() }

    private fun pintar() {
        val c = b.contenido
        c.removeAllViews()
        c.tarjeta("Dónde") {
            if (Rol.esAdministrador(vm.usuarioActual.value?.rol)) lista("Región", vm.regiones.value.map { it to it.nombreVisible }, vm.regionSeleccionada.value) { r ->
                lanzar { vm.setRegionIndex(vm.regiones.value.indexOf(r)).join(); agencia = vm.agenciaSeleccionada.value; f = f.copy(pueblo = "", turno = ""); recargar() }
            }
            lista("Agencia", vm.agencias.value.map { it to it.nombreVisible }, agencia) { agencia = it; f = f.copy(pueblo = "", turno = ""); recargar() }
            lista("Pueblo", listOf("" to getString(R.string.averias_filtro_pueblo_todos)) + pueblos.map { it.codigo to if (it.abiertas > 0) "${it.nombre} (${it.abiertas})" else it.nombre }, f.pueblo) { f = f.copy(pueblo = it) }
            if (circuitos.isNotEmpty()) lista("Circuito", listOf("" to "Todos los circuitos") + circuitos.map { it to it }, f.circuito) { f = f.copy(circuito = it) }
        }
        fun grupo(titulo: String, opciones: List<kotlin.Pair<String, String>>, valor: String, alElegir: (String) -> Unit) = c.tarjeta(titulo) { opcionesCortas(opciones, valor) { alElegir(if (it == valor) "" else it) } }
        grupo("De quién", FiltrosAverias.QUIEN, f.quien) { pon(f.copy(quien = it)) }
        grupo("Afectación", FiltrosAverias.TIPO, f.tipo) { pon(f.copy(tipo = it)) }
        c.tarjeta("Fecha y hora") {
            campoElegir("Días", FiltrosAverias.fechas(f).ifEmpty { getString(R.string.averias_filtro_fecha_todas) }) { pedirFechas() }
            val fila = LinearLayout(context).also { addView(it, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
            fun hora(titulo: String, valor: Int?, propuesta: Int, alElegir: (Int) -> Unit) = fila.campoElegir(titulo, valor?.let(::horaTexto).orEmpty()) {
                val h = valor ?: propuesta
                TimePickerDialog(requireContext(), { _, x, y -> alElegir(x * 60 + y) }, h / 60, h % 60, true).show()
            }
            val desde = hora("Hora inicio", f.horaInicio, 480) { pon(f.copy(horaInicio = it)) }
            val hasta = hora("Hora final", f.horaFin, 1080) { pon(f.copy(horaFin = it)) }
            listOf(desde, hasta).forEachIndexed { i, v -> (v.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f; if (i == 0) marginEnd = (12 * resources.displayMetrics.density).toInt() } }
            if (f.desde != null || f.horaInicio != null || f.horaFin != null) boton(getString(R.string.averias_filtro_fecha_limpiar)) { pon(f.copy(desde = null, hasta = null, horaInicio = null, horaFin = null)) }
        }
        c.tarjeta("Solo las que son") {
            SoloAverias.values().forEach { s -> casilla(s.texto, s in f.solo) { si -> f = f.copy(solo = if (si) f.solo + s else f.solo - s) } }
        }
        c.tarjeta { lista("Ordenar por", OrdenAverias.values().map { it to it.texto }, f.orden) { f = f.copy(orden = it) } }
        c.boton("Limpiar todo") { f = Filtros(); agencia = vm.suAgencia(); recargar() }
    }

    private fun pedirFechas() {
        fun ms(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun dia(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        val selector = MaterialDatePicker.Builder.dateRangePicker().setTitleText(R.string.averias_filtrar_fecha)
        f.desde?.let { selector.setSelection(Pair(ms(it), ms(f.hasta ?: it))) }
        selector.build().apply { addOnPositiveButtonClickListener { s -> if (view != null && s.first != null) pon(f.copy(desde = dia(s.first), hasta = dia(s.second ?: s.first))) } }.show(childFragmentManager, "fechas")
    }
}
