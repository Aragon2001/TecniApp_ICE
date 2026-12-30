package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.formatos.Hojas
import com.Arasoftsolutions.tecniapp_ice.formatos.Oficiales
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoElegir
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.opciones
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Las horas de un período y la hoja de tiempo extraordinario del ICE. La misma pantalla que «Mis horas» en la web. */
class MisHorasFragment : Fragment() {

    private val vm: PlanillasViewModel by viewModels({ requireParentFragment() })

    override fun onCreateView(inflater: LayoutInflater, padre: ViewGroup?, estado: Bundle?): View = NestedScrollView(inflater.context).apply {
        id = View.generateViewId()
        clipToPadding = false
        val margen = (16 * resources.displayMetrics.density).toInt()
        setPadding(margen, 0, margen, margen * 2)
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL })
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val caja = (view as ViewGroup).getChildAt(0) as LinearLayout
        vm.misHoras.value.let { vm.verHoras(it.desde, it.hasta) }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.misHoras.collect { pintar(caja, it) } }
        }
    }

    private fun pintar(caja: LinearLayout, e: EstadoHoras) {
        caja.removeAllViews()
        caja.tarjeta("Período") {
            opciones(quincenas(JornadaRepository.hoy()).map { it to "${it.first.corta()} al ${it.second.corta()}" }, e.desde to e.hasta) { vm.verHoras(it.first, it.second) }
            campoElegir("Desde", e.desde.larga()) { elegirFecha(e.desde, "Desde") { vm.verHoras(it, maxOf(it, e.hasta)) } }
            campoElegir("Hasta", e.hasta.larga()) { elegirFecha(e.hasta, "Hasta") { vm.verHoras(minOf(it, e.desde), it) } }
        }
        caja.tarjeta("Total: ${duracionTexto(e.total.total)}") {
            pares(
                listOf(
                    "Ordinarias" to duracionTexto(e.total.ordinarias), "Extras" to duracionTexto(e.total.extras),
                    "Feriado o descanso" to duracionTexto(e.total.feriado), "Días" to e.dias.size.toString()
                )
            )
        }
        val yo = e.yo ?: return
        val periodo = "${e.desde.corta()} al ${e.hasta.corta()}"
        if (e.tramos.isNotEmpty()) {
            caja.tarjeta("Hoja de horas extras") {
                texto(yo.contrato?.let { "Formato del ICE, planilla ${it.codigo}." } ?: "Formato del ICE. Pide a tu jefatura que indique si eres planilla 01 u 08.", tenue = true)
                fun hoja(excel: Boolean) = { v: View ->
                    descargarFormatos(v, Documentos.nombre("Horas extras", yo.nombre, periodo), excel) {
                        val firmas = pedirFirmas(vm.repo, delEquipo = false)
                        val tramos = OrdenesSap.enTramos(requireContext(), e.tramos)
                        val hoy = JornadaRepository.hoy()
                        Hojas({ listOf(Oficiales.horasExtras(yo.persona(), e.desde, e.hasta, tramos, e.parametros, hoy, firmas)) }, { listOf(Formatos.horasExtras(yo.persona(), e.desde, e.hasta, tramos, e.parametros, hoy, firmas)) })
                    }
                }
                boton("Ver en PDF", R.drawable.ic_pdf, TipoBoton.PRINCIPAL, hoja(false))
                boton("Ver en Excel", R.drawable.ic_excel, alTocar = hoja(true))
            }
            caja.tarjeta("Planilla de trabajo") {
                fun planilla(excel: Boolean) = { v: View ->
                    descargarPlanilla(v, excel) { listOf(DocumentoPlanilla.de(yo, getString(R.string.planilla_doc_diaria), periodo, OrdenesSap.enTramos(requireContext(), e.tramos), e.parametros)) }
                }
                boton("Ver en PDF", R.drawable.ic_pdf, alTocar = planilla(false))
                boton("Ver en Excel", R.drawable.ic_excel, alTocar = planilla(true))
            }
        }
        caja.tarjeta("Días") {
            if (e.dias.isEmpty()) texto("Sin planillas en estas fechas.", tenue = true)
            val ahora = System.currentTimeMillis()
            e.dias.forEach { (dia, tramos) ->
                val fecha = LocalDate.parse(dia)
                val estado = EstadoPlanilla.values().firstOrNull { it.name == e.estados[dia] } ?: EstadoPlanilla.ABIERTA
                val horas = CalculoJornada.clasificar(tramos.map { it.intervalo(ahora, yo.contrato) }, e.parametros)
                fila(fecha.larga(), listOf(horas.resumen(), if (tramos.size == 1) "1 labor" else "${tramos.size} labores", estado.name.lowercase()).joinToString(" · ")) {
                    vm.irA(fecha)
                    (parentFragment as? PlanillasHomeFragment)?.verDia()
                }
            }
        }
    }

    companion object {
        /** La quincena en curso y las dos anteriores. */
        fun quincenas(hoy: LocalDate): List<Pair<LocalDate, LocalDate>> = generateSequence(inicioDeQuincena(hoy) to hoy) { (desde, _) ->
            desde.minusDays(1).let { inicioDeQuincena(it) to it }
        }.take(3).toList()

        private fun inicioDeQuincena(d: LocalDate) = d.withDayOfMonth(if (d.dayOfMonth > 15) 16 else 1)
    }
}
