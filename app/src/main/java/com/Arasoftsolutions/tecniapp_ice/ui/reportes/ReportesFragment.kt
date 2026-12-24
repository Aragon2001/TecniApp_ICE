package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.core.util.Pair as Rango
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentReportesBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.reportes.Conteo
import com.Arasoftsolutions.tecniapp_ice.reportes.Informes
import com.Arasoftsolutions.tecniapp_ice.reportes.Reporte
import com.Arasoftsolutions.tecniapp_ice.reportes.TipoPeriodo
import com.Arasoftsolutions.tecniapp_ice.reportes.Trabajo
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.PlanillaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.corta
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.hora
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.icono
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.larga
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionDeepLink
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.launch

/** Resumen, trabajos, materiales y datos por corregir de un período. Lee solo del teléfono. */
class ReportesFragment : Fragment(R.layout.fragment_reportes) {

    private val vm: ReportesViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentReportesBinding.bind(view)
        val partes = mapOf(
            R.id.btnResumen to ParteReporte.RESUMEN, R.id.btnTrabajos to ParteReporte.TRABAJOS,
            R.id.btnMateriales to ParteReporte.MATERIALES, R.id.btnCorregir to ParteReporte.CORREGIR
        )
        val adaptador = ReporteAdapter({ b.grupoPartes.check(R.id.btnCorregir) }, ::abrir)
        b.lista.adapter = adaptador
        b.lista.itemAnimator = null
        b.btnAnterior.setOnClickListener { vm.mover(-1) }
        b.btnSiguiente.setOnClickListener { vm.mover(1) }
        b.btnPeriodo.setOnClickListener { elegirPeriodo() }
        b.grupoPartes.addOnButtonCheckedListener { _, id, marcado -> if (marcado) partes[id]?.let(vm::ver) }
        b.btnInforme.setOnClickListener {
            if (childFragmentManager.findFragmentByTag("informe") == null) InformeSheet().show(childFragmentManager, "informe")
        }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var parte: ParteReporte? = null
                vm.estado.collect { e ->
                    val p = e.periodo
                    b.tvTipoPeriodo.setText(TIPOS.getValue(p.tipo))
                    b.tvFechas.text = if (p.desde == p.hasta) p.desde.larga() else Informes.periodo(p.desde, p.hasta)
                    b.btnSiguiente.isEnabled = p.hayPosterior
                    b.btnSiguiente.alpha = if (p.hayPosterior) 1f else 0.3f
                    b.btnInforme.isEnabled = e.reporte != null
                    b.cargando.isVisible = e.cargando && e.reporte == null
                    val filas = when {
                        e.reporte != null -> requireContext().filas(e.reporte, e.parte)
                        e.cargando -> emptyList()
                        else -> listOf(FilaReporte.Titulo(getString(R.string.reportes_sin_sesion)))
                    }
                    val cambio = parte != e.parte
                    parte = e.parte
                    adaptador.submitList(filas) { if (cambio && view.isAttachedToWindow) b.lista.scrollToPosition(0) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.cargar()
    }

    private fun elegirPeriodo() {
        val tipos = TIPOS.keys.toList()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.reportes_periodo)
            .setSingleChoiceItems(tipos.map { getString(TIPOS.getValue(it)) }.toTypedArray(), tipos.indexOf(vm.estado.value.periodo.tipo)) { d, i ->
                d.dismiss()
                if (tipos[i] == TipoPeriodo.FECHAS) elegirFechas() else vm.elegir(tipos[i])
            }
            .show()
    }

    private fun elegirFechas() {
        fun LocalDate.utc() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun Long.dia() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
        val p = vm.estado.value.periodo
        MaterialDatePicker.Builder.dateRangePicker()
            .setTitleText(R.string.reportes_fechas)
            .setSelection(Rango(p.desde.utc(), p.hasta.utc()))
            .setCalendarConstraints(CalendarConstraints.Builder().setValidator(DateValidatorPointBackward.now()).build())
            .build()
            .apply { addOnPositiveButtonClickListener { r -> vm.entre(r.first.dia(), r.second.dia()) } }
            .show(childFragmentManager, "fechas")
    }

    /** Cada dato se corrige en su propio registro, para que quede bien en todas partes. */
    private fun abrir(t: Trabajo) {
        val destino = when (t.tipo) {
            TipoTramo.AVERIA -> R.id.nav_averias.also { AveriaDeepLink.pendingCaseId = t.referencia }
            TipoTramo.LUMINARIA -> R.id.nav_luminarias.also { LuminariaDeepLink.pendingLuminariaId = t.id.removePrefix("LU_").toLongOrNull() }
            TipoTramo.PROGRAMACION -> R.id.nav_programacion.also { ProgramacionDeepLink.pendingProgramacionId = t.referencia }
            TipoTramo.COLABORACION, TipoTramo.LABOR -> R.id.nav_planillas.also { PlanillaDeepLink.dia = t.inicio.diaCr() }
        }
        findNavController().navigate(destino)
    }

    companion object {
        private val TIPOS = linkedMapOf(
            TipoPeriodo.DIA to R.string.reportes_dia, TipoPeriodo.SEMANA to R.string.reportes_semana, TipoPeriodo.MES to R.string.reportes_mes,
            TipoPeriodo.ANIO to R.string.reportes_anio, TipoPeriodo.FECHAS to R.string.reportes_fechas
        )
    }
}

internal fun Context.filas(r: Reporte, parte: ParteReporte): List<FilaReporte> = when (parte) {
    ParteReporte.RESUMEN -> resumen(r)
    ParteReporte.TRABAJOS -> trabajos(r)
    ParteReporte.MATERIALES -> materiales(r)
    ParteReporte.CORREGIR -> porCorregir(r)
}

private fun Context.resumen(r: Reporte): List<FilaReporte> = buildList {
    val s = r.resumen
    fun titulo(id: Int, detalle: String? = null) = add(FilaReporte.Titulo(getString(id), detalle))
    fun renglon(id: Int, valor: String) = add(FilaReporte.Renglon("r_$id", getString(id), valor))
    fun conteos(id: Int, lista: List<Conteo>) {
        if (lista.isEmpty()) return
        titulo(id)
        lista.take(6).forEach { add(FilaReporte.Renglon("c_${id}_${it.nombre}", it.nombre, "${it.cantidad}", avance = it.cantidad * 100 / lista[0].cantidad)) }
    }

    if (r.reparos.isNotEmpty()) add(FilaReporte.Aviso(resources.getQuantityString(R.plurals.reportes_aviso, r.reparos.size, r.reparos.size)))
    if (r.trabajos.isEmpty()) titulo(R.string.reportes_vacio, getString(R.string.reportes_vacio_detalle))
    else {
        fun minutos(n: Int?) = n?.let(::duracionTexto) ?: getString(R.string.reportes_sin_datos)
        add(
            FilaReporte.Cifras(
                listOf(
                    getString(R.string.reportes_horas_trabajadas) to duracionTexto(s.horas.total),
                    getString(R.string.reportes_terminados) to "${s.terminados.values.sum()}",
                    getString(R.string.reportes_en_llegar) to minutos(s.minutosEnLlegar),
                    getString(R.string.reportes_por_averia) to minutos(s.minutosPorAveria)
                )
            )
        )
        titulo(R.string.reportes_horas)
        add(FilaReporte.Barras(s.barras, s.horas))
        titulo(R.string.reportes_trabajo_terminado, s.enCurso.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.reportes_sin_hora_final, it, it) })
        listOf(
            TipoTramo.AVERIA to R.string.reportes_averias, TipoTramo.LUMINARIA to R.string.reportes_luminarias, TipoTramo.PROGRAMACION to R.string.reportes_ordenes,
            TipoTramo.COLABORACION to R.string.reportes_colaboraciones, TipoTramo.LABOR to R.string.reportes_labores
        ).forEach { (t, id) -> s.terminados[t]?.let { renglon(id, "$it") } }
        titulo(R.string.reportes_alcance)
        renglon(R.string.reportes_clientes, "${s.clientes}")
        renglon(R.string.reportes_kilometros, Informes.cantidad(Math.round(s.kilometros).toDouble()))
        renglon(R.string.reportes_materiales_distintos, "${r.materiales.size}")
        conteos(R.string.reportes_causas, s.causas)
        conteos(R.string.reportes_repetidos, s.repetidos)
    }
    val p = r.pendientes
    titulo(R.string.reportes_por_atender, getString(R.string.reportes_por_atender_detalle))
    val porAtender = listOf(R.string.reportes_averias to p.averias, R.string.reportes_luminarias to p.luminarias, R.string.reportes_ordenes to p.ordenes)
    if (porAtender.all { it.second == 0 }) add(FilaReporte.Renglon("nada", getString(R.string.reportes_nada_por_atender), ""))
    else porAtender.forEach { (id, n) -> add(FilaReporte.Renglon("p_$id", getString(id), "$n")) }
}

private fun Context.trabajos(r: Reporte): List<FilaReporte> =
    if (r.trabajos.isEmpty()) listOf(FilaReporte.Titulo(getString(R.string.reportes_vacio), getString(R.string.reportes_vacio_detalle)))
    else buildList {
        r.trabajos.sortedByDescending { it.inicio }.groupBy { it.inicio.diaCr() }.forEach { (dia, lista) ->
            add(FilaReporte.Titulo(dia.larga()))
            lista.forEach { add(fila(it, listOf(it.lugar, it.detalle, it.tecnicos))) }
        }
    }

private fun Context.porCorregir(r: Reporte): List<FilaReporte> =
    if (r.reparos.isEmpty()) listOf(FilaReporte.Titulo(getString(R.string.reportes_todo_bien), getString(R.string.reportes_todo_bien_detalle)))
    else listOf(FilaReporte.Titulo(getString(R.string.reportes_corregir), getString(R.string.reportes_corregir_detalle))) +
        r.reparos.map { fila(it.trabajo, listOf(it.trabajo.inicio.diaCr().corta(), it.trabajo.lugar), it.motivos.joinToString("\n")) }

private fun Context.fila(t: Trabajo, detalle: List<String?>, avisos: String? = null) = FilaReporte.DeTrabajo(
    t, t.tipo.icono, t.inicio.hora(), t.fin?.hora() ?: "", t.titulo, detalle.filter { !it.isNullOrBlank() }.joinToString(" · "),
    if (t.terminado) duracionTexto(t.minutos) else getString(R.string.reportes_sin_cerrar), avisos
)

private fun Context.materiales(r: Reporte): List<FilaReporte> =
    if (r.materiales.isEmpty()) listOf(FilaReporte.Titulo(getString(R.string.reportes_material_vacio)))
    else listOf(FilaReporte.Titulo(getString(R.string.reportes_material_usado), getString(R.string.reportes_material_detalle))) + r.materiales.map { m ->
        val datos = listOfNotNull(
            m.codigo.ifBlank { null }, resources.getQuantityString(R.plurals.reportes_en_trabajos, m.trabajos, m.trabajos),
            m.existencia?.let { getString(R.string.reportes_quedan, Informes.cantidad(it)) }
        )
        FilaReporte.Renglon("m_${m.codigo}_${m.nombre}", m.nombre, Informes.cantidad(m.cantidad), datos.joinToString(" · "))
    }
