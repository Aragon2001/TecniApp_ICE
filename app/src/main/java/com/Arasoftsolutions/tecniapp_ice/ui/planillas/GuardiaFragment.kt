package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentGuardiaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.formatos.FilaGuardia
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.formatos.Hojas
import com.Arasoftsolutions.tecniapp_ice.formatos.Oficiales
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaNotificationPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Disponibilidad: cuándo toca, qué se atendió y el formato con las horas. */
class GuardiaFragment : Fragment(R.layout.fragment_guardia) {

    /** Las órdenes SAP de lo que se ve. */
    private var buscando: Job? = null
    private val vm: PlanillasViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentGuardiaBinding.bind(view)
        b.btnGuardiaAnterior.setOnClickListener { vm.moverGuardia(-1) }
        b.btnGuardiaSiguiente.setOnClickListener { vm.moverGuardia(1) }
        b.btnConfigurarGuardia.setOnClickListener { GuardiaSheet().show(childFragmentManager, "guardia") }
        b.btnGuardiaPdf.setOnClickListener { bajar(it, excel = false) }
        b.btnGuardiaExcel.setOnClickListener { bajar(it, excel = true) }
        b.swSoloGuardia.isChecked = AveriaNotificationPreferences.soloEnGuardia(requireContext())
        b.swSoloGuardia.setOnCheckedChangeListener { _, activo ->
            AveriaNotificationPreferences.fijarSoloEnGuardia(requireContext(), activo)
        }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.guardia.collect { pintar(b, it) } }
                launch { vm.guardia.map { it.periodo }.filterNotNull().distinctUntilChanged().collect(vm::armarPeriodo) }
            }
        }
    }

    private fun pintar(b: FragmentGuardiaBinding, e: EstadoGuardia) {
        val ahora = System.currentTimeMillis()
        val periodo = e.periodo
        listOf(b.filaPeriodo, b.bloqueCifras, b.filaDescarga).forEach { it.isVisible = periodo != null }
        b.btnConfigurarGuardia.isEnabled = e.yo?.placa?.isNotBlank() == true
        b.swSoloGuardia.isEnabled = e.guardia != null
        if (e.guardia == null || periodo == null) {
            b.tvGuardiaEstado.setText(R.string.planilla_guardia_sin_configurar)
            b.tvGuardiaPeriodo.setText(R.string.planilla_guardia_configura)
            b.tvGuardiaNota.setText(
                if (e.yo?.placa.isNullOrBlank()) R.string.planilla_guardia_sin_vehiculo else R.string.planilla_guardia_explica
            )
            b.tvGuardiaVacia.isVisible = false
            b.listaGuardia.removeAllViews()
            return
        }
        val actual = e.guardia.periodo(ahora)
        val proxima = actual ?: e.guardia.actualOSiguiente(ahora)
        b.tvGuardiaEstado.setText(if (actual != null) R.string.planilla_en_guardia else R.string.planilla_proxima_guardia)
        b.tvGuardiaPeriodo.text = proxima.texto()
        b.tvGuardiaNota.text = getString(
            if (actual != null) R.string.planilla_guardia_hasta else R.string.planilla_guardia_desde,
            (if (actual != null) proxima.fin else proxima.inicio).let { "${it.diaCr().larga().lowercase(ES_CR)} a las ${it.hora()}" }
        )
        b.tvGuardiaVista.text = periodo.texto()
        b.btnGuardiaSiguiente.isEnabled = periodo.inicio < proxima.inicio
        b.tvAtenciones.text = e.atenciones.toString()
        b.tvHorasGuardia.text = duracionTexto(e.horas.fueraDeJornada)
        b.tvGOrdinarias.text = duracionTexto(e.horas.ordinarias)
        b.tvGExtras.text = duracionTexto(e.horas.extras)
        b.tvGFeriado.text = duracionTexto(e.horas.feriado)
        fun lista(l: List<TramoEntity>, listo: Boolean) {
            b.listaGuardia.removeAllViews()
            l.forEach { filaTramo(b.listaGuardia, it, e.parametros, ahora, mostrarDia = true, contrato = e.yo?.contrato, sinOrden = listo) }
        }
        lista(e.tramos, false)
        buscando?.cancel()
        buscando = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { lista(OrdenesSap.enTramos(requireContext(), e.tramos), true) }
        b.tvGuardiaVacia.isVisible = e.tramos.isEmpty()
        b.filaDescarga.isVisible = e.tramos.isNotEmpty()
    }

    /** El reporte de guardia y la hoja de horas extras, los dos formatos del ICE en un solo archivo. */
    private fun bajar(boton: View, excel: Boolean) {
        val e = vm.guardia.value
        val yo = e.yo ?: return
        val periodo = e.periodo ?: return
        val desde = periodo.inicio.diaCr()
        val hasta = periodo.fin.diaCr()
        descargarFormatos(boton, Documentos.nombre("Guardia", yo.nombre, periodo.texto()), excel) {
            val firmas = pedirFirmas(vm.repo, delEquipo = false)
            val persona = FilaGuardia(yo.persona(), e.guardia?.encargado == yo.uid, OrdenesSap.enTramos(requireContext(), e.tramos))
            val hoy = JornadaRepository.hoy()
            Hojas({ Oficiales.deGuardia(yo.nombreSubregion, desde, hasta, listOf(persona), e.parametros, hoy, firmas) }, { Formatos.deGuardia(yo.nombreSubregion, desde, hasta, listOf(persona), e.parametros, hoy, firmas) })
        }
    }
}

internal fun Intervalo.texto(): String = "${inicio.diaCr().corta()} al ${fin.diaCr().corta()}"
