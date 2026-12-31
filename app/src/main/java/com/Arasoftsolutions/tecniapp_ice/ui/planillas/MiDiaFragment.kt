package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentMiDiaBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemSolicitudBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemTramoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.common.vibrarAlGuardar
import java.time.LocalDate
import java.time.format.TextStyle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MiDiaFragment : Fragment(R.layout.fragment_mi_dia) {

    private val vm: PlanillasViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentMiDiaBinding.bind(view)
        b.btnAnteriorDia.setOnClickListener { vm.moverDia(-1) }
        b.btnSiguienteDia.setOnClickListener { vm.moverDia(1) }
        b.tvFechaDia.setOnClickListener {
            elegirFecha(vm.miDia.value.dia, getString(R.string.planilla_elegir_dia)) { vm.irA(it) }
        }
        b.refrescarDia.setOnRefreshListener { vm.refrescar() }
        b.btnAgregarLabor.setOnClickListener { abrirNueva(null) }
        if (savedInstanceState == null) vm.refrescar()
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { combine(vm.miDia, vm.ordenes, ::Pair).collect { (e, ordenes) -> pintar(b, e, ordenes) } }
                launch { vm.sinActividad.collect { pintarSinActividad(b, it) } }
                launch { vm.sincronizando.collect { if (!it) b.refrescarDia.isRefreshing = false } }
            }
        }
    }

    private fun pintarSinActividad(b: FragmentMiDiaBinding, dias: List<LocalDate>) {
        b.listaAusencias.removeAllViews()
        if (dias.isEmpty()) return
        val uno = dias.size == 1
        b.listaAusencias.aviso(
            if (uno) getString(R.string.ausencia_un_dia, dias[0].larga().replaceFirstChar { it.lowercase() }) else getString(R.string.ausencia_varios_dias, dias.size),
            if (uno) getString(R.string.ausencia_indica) else getString(R.string.ausencia_del_al, dias.first().corta(), dias.last().corta())
        )
        b.listaAusencias.boton(getString(R.string.ausencia_indicar)) {
            if (childFragmentManager.findFragmentByTag("ausencia") == null) SinActividadSheet.nueva(dias).show(childFragmentManager, "ausencia")
        }
    }

    private fun pintar(b: FragmentMiDiaBinding, e: EstadoMiDia, ordenes: Map<String, String>) {
        val hoy = JornadaRepository.hoy()
        b.tvFechaDia.text = if (e.dia == hoy) getString(R.string.planilla_hoy, e.dia.corta()) else e.dia.larga()
        b.btnSiguienteDia.isEnabled = e.dia < hoy
        b.tvTotal.text = duracionTexto(e.horas.total)
        b.tvOrdinarias.text = duracionTexto(e.horas.ordinarias)
        b.tvExtras.text = duracionTexto(e.horas.extras)
        b.tvFeriado.text = duracionTexto(e.horas.feriado)
        b.tvEstado.pintarEstado(e.estado)

        val aviso = when {
            e.yo == null -> getString(R.string.planilla_sin_sesion)
            e.estado == EstadoPlanilla.DEVUELTA ->
                getString(R.string.planilla_devuelta_por, e.planilla?.revisadoPor.orEmpty(), e.planilla?.comentario.orEmpty())
            e.estado == EstadoPlanilla.APROBADA -> getString(R.string.planilla_aprobada_por, e.planilla?.revisadoPor.orEmpty())
            e.parametros.esFeriado(e.dia) -> getString(R.string.planilla_es_feriado)
            e.yo.cedula.isBlank() -> getString(R.string.planilla_sin_cedula)
            e.planilla?.pendiente == true -> getString(R.string.planilla_por_subir)
            else -> null
        }
        b.tvAvisoDia.isVisible = aviso != null
        b.tvAvisoDia.text = aviso

        val editable = e.yo != null && e.estado != EstadoPlanilla.APROBADA
        b.listaSolicitudes.removeAllViews()
        e.solicitudes.forEach { s ->
            val f = ItemSolicitudBinding.inflate(layoutInflater, b.listaSolicitudes, true)
            f.tvTituloSolicitud.text = getString(R.string.planilla_solicitud_titulo, s.placaOrigen)
            f.tvDatosSolicitud.text = listOfNotNull(s.titulo, s.lugar, "Desde las ${s.inicio.hora()}", s.origenNombre)
                .filter { it.isNotBlank() }.joinToString(" · ")
            f.btnCompletar.setOnClickListener { ColaboracionSheet.nueva(s.id).show(childFragmentManager, "colaboracion") }
        }

        pintarJornada(b, e, editable)
        b.listaTramos.removeAllViews()
        // Los huecos van intercalados en su lugar para que se vea qué falta por registrar.
        val filas: List<Pair<Long, Any>> =
            (e.tramos.map { it.inicio to it } + if (editable) e.huecos.map { it.inicio to it } else emptyList()).sortedBy { it.first }
        filas.forEach { (_, fila) ->
            when (fila) {
                is TramoEntity -> filaTramo(
                    b.listaTramos, if (fila.ordenSap.isNullOrBlank()) fila.copy(ordenSap = ordenes[fila.id]?.ifEmpty { null }) else fila, e.parametros, e.ahora, contrato = e.yo?.contrato, sinOrden = fila.id in ordenes,
                    aviso = getString(R.string.planilla_se_cruza).takeIf { e.seCruza(fila) },
                    alTocar = if (editable) ({ abrirTramo(fila.id) }) else null
                )
                is Intervalo -> filaHueco(b, fila)
            }
        }
        b.tvVacio.isVisible = filas.isEmpty() && e.solicitudes.isEmpty()

        val enCurso = e.laborEnCurso
        b.barraDia.isVisible = editable
        b.btnAccionDia.isEnabled = enCurso != null || (e.tramos.isNotEmpty() && e.falta == 0 && e.estado != EstadoPlanilla.ENVIADA)
        b.btnAccionDia.setText(
            when {
                enCurso != null -> R.string.planilla_finalizar_labor
                e.estado == EstadoPlanilla.ENVIADA -> R.string.planilla_ya_enviada
                else -> R.string.planilla_enviar
            }
        )
        b.btnAccionDia.setOnClickListener { v ->
            if (enCurso == null) {
                FirmaSheet.nueva(e.dia).show(childFragmentManager, "firma")
            } else if (CatalogoLabores.de(requireContext()).faltaAlTerminar(enCurso)) {
                TramoSheet.terminar(e.dia, enCurso.id).show(childFragmentManager, "tramo")
            } else {
                v.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                    vm.repo.guardarTramo(enCurso.copy(fin = maxOf(System.currentTimeMillis(), enCurso.inicio)))
                    AvisoLaborEnCurso.quitar(requireContext())
                    v.vibrarAlGuardar()
                }
            }
        }
    }

    /** Cuánto falta para las horas de ese día y cómo llenarlas de una vez. */
    private fun pintarJornada(b: FragmentMiDiaBinding, e: EstadoMiDia, editable: Boolean) {
        val caja = b.cajaJornada
        caja.removeAllViews()
        val jornada = e.parametros.jornada(e.dia)
        if (!editable || jornada == 0) return
        if (e.falta == 0) {
            if (e.estado != EstadoPlanilla.ENVIADA) caja.texto(getString(R.string.planilla_jornada_completa, duracionTexto(jornada)), tenue = true)
            return
        }
        caja.aviso(
            getString(R.string.planilla_jornada_falta, duracionTexto(e.falta)),
            getString(R.string.planilla_jornada_dia, e.dia.dayOfWeek.getDisplayName(TextStyle.FULL, ES_CR).replaceFirstChar { it.titlecase(ES_CR) }, horaTexto(e.parametros.entrada), horaTexto(e.parametros.salidaDe(e.dia)), duracionTexto(jornada))
        )
        if (e.huecos.isNotEmpty() && e.laborEnCurso == null) caja.boton(getString(R.string.planilla_completar_jornada)) {
            if (childFragmentManager.findFragmentByTag("tramo") == null) TramoSheet.completar(e.dia, e.huecos).show(childFragmentManager, "tramo")
        }
    }

    private fun filaHueco(b: FragmentMiDiaBinding, hueco: Intervalo) {
        val f = ItemTramoBinding.inflate(layoutInflater, b.listaTramos, true)
        f.root.setBackgroundResource(R.drawable.bg_hueco)
        f.tvInicio.text = hueco.inicio.hora()
        f.tvFin.text = hueco.fin.hora()
        f.ivTipo.setImageResource(R.drawable.ic_add)
        f.tvLabor.setText(R.string.planilla_sin_registrar)
        f.tvDetalle.setText(R.string.planilla_toca_completar)
        f.tvDuracion.text = duracionTexto(((hueco.fin - hueco.inicio) / CalculoJornada.MINUTO).toInt())
        f.root.setOnClickListener { abrirNueva(hueco) }
    }

    private fun abrirNueva(hueco: Intervalo?) {
        val e = vm.miDia.value
        // Lo natural es seguir donde terminó lo anterior.
        val inicio = hueco?.inicio ?: e.huecos.firstOrNull()?.inicio
            ?: e.tramos.mapNotNull { it.fin }.filter { it.mismoDia(e.dia) }.maxOrNull()
        TramoSheet.nueva(e.dia, inicio, hueco?.fin ?: e.huecos.firstOrNull()?.fin).show(childFragmentManager, "tramo")
    }

    private fun abrirTramo(id: String) = TramoSheet.editar(vm.miDia.value.dia, id).show(childFragmentManager, "tramo")
}
