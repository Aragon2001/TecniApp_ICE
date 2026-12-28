package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.widget.doAfterTextChanged
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetGuardiaBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.Guardia
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Rotación de la cuadrilla. Vale para todos los que usan el mismo vehículo. */
class GuardiaSheet : HojaPlanilla(R.layout.sheet_guardia) {

    private var primerDia: LocalDate = JornadaRepository.hoy().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private var relevo = 7 * 60

    private var encargadoPrevio: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetGuardiaBinding.bind(view)
        val repo = JornadaRepository.getInstance(requireContext())

        fun leer(): Guardia? {
            val cada = b.etCada.texto().toIntOrNull()?.takeIf { it in 1..52 } ?: return null
            val dias = b.etDias.texto().toIntOrNull()?.takeIf { it in 1..cada * 7 } ?: return null
            return Guardia(primerDia, cada, dias, relevo)
        }

        fun pintar() {
            b.etPrimerDia.setText(primerDia.larga())
            b.etRelevo.setText(horaTexto(relevo))
            val g = leer()
            b.btnGuardar.isEnabled = g != null
            b.tvProximas.text = if (g == null) getString(R.string.planilla_guardia_invalida) else {
                val primera = g.actualOSiguiente(System.currentTimeMillis())
                (0..2).joinToString("\n") { g.desplazar(primera, it).texto() }
            }
        }

        lanzar {
            val yo = repo.trabajador() ?: return@lanzar dismissAllowingStateLoss()
            b.tvPlacaGuardia.text = getString(R.string.planilla_guardia_para, yo.placa)
            if (savedInstanceState != null) {
                encargadoPrevio = savedInstanceState.getString("encargado")
                primerDia = LocalDate.parse(savedInstanceState.getString("dia"))
                relevo = savedInstanceState.getInt("relevo")
            } else {
                val g = repo.guardia(yo.placa) ?: Guardia(primerDia)
                primerDia = g.inicio
                relevo = g.relevo
                b.etCada.setText(g.cadaSemanas.toString())
                b.etDias.setText(g.dias.toString())
                b.swEncargado.isChecked = g.encargado == yo.uid
                encargadoPrevio = g.encargado
            }
            pintar()
            b.etPrimerDia.setOnClickListener {
                elegirFecha(primerDia, getString(R.string.planilla_guardia_primer_dia), permitirFuturo = true) { primerDia = it; pintar() }
            }
            b.etRelevo.setOnClickListener { elegirHora(relevo, getString(R.string.planilla_guardia_relevo)) { relevo = it; pintar() } }
            b.etCada.doAfterTextChanged { pintar() }
            b.etDias.doAfterTextChanged { pintar() }
            b.btnGuardar.setOnClickListener { boton ->
                // Quien no se marca deja a la persona encargada que ya estaba.
                val g = leer()?.copy(encargado = if (b.swEncargado.isChecked) yo.uid else encargadoPrevio.takeIf { it != yo.uid }) ?: return@setOnClickListener
                guardarYCerrar(boton) {
                    repo.guardarGuardia(yo.placa, g)
                    com.Arasoftsolutions.tecniapp_ice.jornada.JornadaWorker.ahora(requireContext())
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("encargado", encargadoPrevio)
        outState.putString("dia", primerDia.toString())
        outState.putInt("relevo", relevo)
    }
}
