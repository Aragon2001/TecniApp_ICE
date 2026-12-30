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
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentEquipoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemEquipoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.formatos.FilaGuardia
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.formatos.Hojas
import com.Arasoftsolutions.tecniapp_ice.formatos.Oficiales
import com.Arasoftsolutions.tecniapp_ice.formatos.PersonaDeHoras
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaEquipo
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import com.google.firebase.auth.FirebaseAuth
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Jefatura: qué hizo cada quien, qué falta por revisar y la exportación del período. */
class EquipoFragment : Fragment(R.layout.fragment_equipo) {

    private val vm: PlanillasViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentEquipoBinding.bind(view)
        b.btnAnteriorEquipo.setOnClickListener { vm.cargarEquipo(vm.equipo.value.dia.minusDays(1)) }
        b.btnSiguienteEquipo.setOnClickListener { vm.cargarEquipo(vm.equipo.value.dia.plusDays(1)) }
        b.tvFechaEquipo.setOnClickListener {
            elegirFecha(vm.equipo.value.dia, getString(R.string.planilla_elegir_dia)) { vm.cargarEquipo(it) }
        }
        b.refrescarEquipo.setOnRefreshListener { vm.cargarEquipo() }
        b.btnParametros.setOnClickListener { ParametrosSheet().show(childFragmentManager, "parametros") }
        b.btnExportarEquipo.setOnClickListener { elegirPeriodo(b, ::exportar) }
        b.btnFormatosEquipo.setOnClickListener { elegirPeriodo(b, ::elegirFormato) }
        childFragmentManager.setFragmentResultListener(RevisionSheet.REVISADA, viewLifecycleOwner) { _, _ -> vm.cargarEquipo() }
        if (savedInstanceState == null) vm.cargarEquipo()
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(vm.equipo, vm.repo.observarParametros(), ::Pair).collect { (e, p) -> pintar(b, e, p) }
            }
        }
    }

    private fun pintar(b: FragmentEquipoBinding, e: EstadoEquipo, p: com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada) {
        val hoy = JornadaRepository.hoy()
        val ahora = System.currentTimeMillis()
        b.refrescarEquipo.isRefreshing = e.cargando
        b.tvFechaEquipo.text = if (e.dia == hoy) getString(R.string.planilla_hoy, e.dia.corta()) else e.dia.larga()
        b.btnSiguienteEquipo.isEnabled = e.dia < hoy
        val horas = e.planillas.associateWith { q -> CalculoJornada.clasificar(q.tramos.map { it.intervalo(ahora, q.contrato) }, p) }
        val enviadas = e.planillas.filter { it.estado == EstadoPlanilla.ENVIADA && it.uid != FirebaseAuth.getInstance().currentUser?.uid }
        b.tvPersonas.text = e.planillas.size.toString()
        b.tvPorRevisar.text = enviadas.size.toString()
        b.tvExtrasEquipo.text = duracionTexto(horas.values.sumOf { it.fueraDeJornada })
        b.tvEquipoVacio.isVisible = e.planillas.isEmpty() && !e.cargando
        b.tvEquipoVacio.setText(if (e.sinConexion) R.string.planilla_equipo_sin_red else R.string.planilla_equipo_vacio)
        b.listaEquipo.removeAllViews()
        // Primero lo que espera una decisión.
        e.planillas.sortedBy { listOf(EstadoPlanilla.ENVIADA, EstadoPlanilla.DEVUELTA, EstadoPlanilla.ABIERTA, EstadoPlanilla.APROBADA).indexOf(it.estado) }
            .forEach { q -> filaPersona(b, q, horas.getValue(q), p, ahora) }
        b.btnAprobarTodas.isVisible = enviadas.size > 1
        b.btnAprobarTodas.text = getString(R.string.planilla_aprobar_todas, enviadas.size)
        b.btnAprobarTodas.setOnClickListener { confirmarTodas(b, enviadas) }
    }

    private fun filaPersona(b: FragmentEquipoBinding, q: PlanillaEquipo, h: Horas, p: com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada, ahora: Long) {
        val f = ItemEquipoBinding.inflate(layoutInflater, b.listaEquipo, true)
        f.tvNombre.text = q.nombre
        f.tvDatos.text = listOf(q.placa, h.resumen()).filter { it.isNotBlank() }.joinToString(" · ")
        f.tvEstado.pintarEstado(q.estado)
        val sinRegistrar = CalculoJornada.huecos(q.dia, q.tramos.map { it.intervalo(ahora, q.contrato) }, p, ahora)
            .sumOf { (it.fin - it.inicio) / CalculoJornada.MINUTO }.toInt()
        f.tvAlerta.isVisible = sinRegistrar > 0
        f.tvAlerta.text = getString(R.string.planilla_sin_registrar_tiempo, duracionTexto(sinRegistrar))
        f.root.setOnClickListener { RevisionSheet.nueva(q).show(childFragmentManager, "revision") }
    }

    private fun confirmarTodas(b: FragmentEquipoBinding, enviadas: List<PlanillaEquipo>) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.planilla_aprobar_todas, enviadas.size))
            .setMessage(enviadas.joinToString("\n") { it.nombre })
            .setNegativeButton(R.string.planilla_volver, null)
            .setPositiveButton(R.string.planilla_aprobar) { _, _ ->
                b.btnAprobarTodas.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                    try {
                        vm.repo.revisar(enviadas, EstadoPlanilla.APROBADA, null)
                        vm.cargarEquipo()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        Snackbar.make(b.root, R.string.planilla_error_guardar, Snackbar.LENGTH_LONG).show()
                    } finally {
                        b.btnAprobarTodas.isEnabled = true
                    }
                }
            }.show()
    }

    private fun elegirPeriodo(b: FragmentEquipoBinding, hacer: (FragmentEquipoBinding, LocalDate, LocalDate) -> Unit) {
        val selector = MaterialDatePicker.Builder.dateRangePicker().setTitleText(R.string.planilla_exportar_equipo).build()
        selector.addOnPositiveButtonClickListener { rango ->
            fun dia(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
            val desde = dia(rango.first)
            val hasta = dia(rango.second)
            if (ChronoUnit.DAYS.between(desde, hasta) > MAX_DIAS) {
                Snackbar.make(b.root, getString(R.string.planilla_periodo_largo, MAX_DIAS), Snackbar.LENGTH_LONG).show()
                return@addOnPositiveButtonClickListener
            }
            hacer(b, desde, hasta)
        }
        selector.show(childFragmentManager, "periodo")
    }

    private fun exportar(b: FragmentEquipoBinding, desde: LocalDate, hasta: LocalDate) = descargarPlanilla(b.btnExportarEquipo, excel = true) {
        val p = vm.repo.parametros()
        porPersona(desde, hasta).map { dias ->
            val u = dias.last()
            DocumentoPlanilla(
                getString(R.string.planilla_doc_diaria), "${desde.corta()} al ${hasta.corta()}", u.nombre, u.cedula, u.placa, u.agencia, OrdenesSap.enTramos(requireContext(), dias.flatMap { it.tramos }), p,
                // Un período se da por aprobado solo si todos sus días lo están.
                estado = dias.map { it.estado }.distinct().singleOrNull() ?: EstadoPlanilla.ABIERTA,
                contrato = u.contrato, puesto = u.puesto, centroGestor = u.centroGestor
            )
        }
    }

    private suspend fun porPersona(desde: LocalDate, hasta: LocalDate) = vm.repo.equipo(desde, hasta).groupBy { it.uid }.values.sortedBy { it.last().nombre }

    /** Horas extras o guardia de todo el equipo, en el formato oficial. */
    private fun elegirFormato(b: FragmentEquipoBinding, desde: LocalDate, hasta: LocalDate) {
        val opciones = listOf("Horas extras en PDF" to (false to false), "Horas extras en Excel" to (false to true), "Guardia y horas extras en PDF" to (true to false), "Guardia y horas extras en Excel" to (true to true))
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.planilla_formatos_equipo).setNegativeButton(android.R.string.cancel, null)
            .setItems(opciones.map { it.first }.toTypedArray()) { _, i ->
                val (guardia, excel) = opciones[i].second
                descargarFormatos(b.btnFormatosEquipo, Documentos.nombre(if (guardia) "Guardia" else "Horas extras", "${desde.corta()} al ${hasta.corta()}"), excel) { formatos(guardia, desde, hasta) }
            }.show()
    }

    private suspend fun formatos(guardia: Boolean, desde: LocalDate, hasta: LocalDate): Hojas {
        val firmas = pedirFirmas(vm.repo, delEquipo = true)
        val p = vm.repo.parametros()
        val hoy = JornadaRepository.hoy()
        val personas = porPersona(desde, hasta).map { dias -> dias.last().let { PersonaDeHoras(it.nombre, it.cedula, it.puesto, it.centroGestor, it.agencia, it.contrato) } to dias }
        if (!guardia) {
            val l = personas.map { (q, dias) -> q to OrdenesSap.enTramos(requireContext(), dias.flatMap { it.tramos }) }
            return Hojas({ l.map { (q, t) -> Oficiales.horasExtras(q, desde, hasta, t, p, hoy, firmas).conNombre(q.nombre) } }, { l.map { (q, t) -> Formatos.horasExtras(q, desde, hasta, t, p, hoy, firmas).conNombre(q.nombre) } })
        }
        val encargados = vm.repo.encargados(personas.map { it.second.last().placa }.distinct())
        val subregion = vm.repo.trabajador()?.nombreSubregion.orEmpty()
        val filas = personas.map { (q, dias) -> FilaGuardia(q, encargados[dias.last().placa] == dias.last().uid, OrdenesSap.enTramos(requireContext(), dias.flatMap { it.tramos }.filter { it.esAtencion })) }
        return Hojas({ Oficiales.deGuardia(subregion, desde, hasta, filas, p, hoy, firmas) }, { Formatos.deGuardia(subregion, desde, hasta, filas, p, hoy, firmas) })
    }

    private companion object {
        const val MAX_DIAS = 31
    }
}
