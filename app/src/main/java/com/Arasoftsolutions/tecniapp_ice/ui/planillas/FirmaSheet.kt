package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFirmaBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import java.time.LocalDate

class FirmaSheet : HojaPlanilla(R.layout.sheet_firma) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFirmaBinding.bind(view)
        val repo = JornadaRepository.getInstance(requireContext())
        val dia = LocalDate.parse(requireArguments().getString("dia"))
        b.firma.alCambiar = { b.btnGuardar.isEnabled = b.firma.firma != null }
        b.btnGuardar.isEnabled = false
        savedInstanceState?.getString("firma")?.let { b.firma.firma = it; b.btnGuardar.isEnabled = true }
        b.btnLimpiar.setOnClickListener { b.firma.limpiar() }
        b.btnGuardar.setOnClickListener { boton ->
            val firma = b.firma.firma ?: return@setOnClickListener
            guardarYCerrar(boton) { repo.enviarPlanilla(dia, firma) }
        }
        lanzar {
            val yo = repo.trabajador() ?: return@lanzar
            val p = repo.parametros()
            val ahora = System.currentTimeMillis()
            val intervalos = repo.tramos(yo.uid, dia, dia).map { it.intervalo(ahora, yo.contrato) }
            val sinRegistrar = CalculoJornada.huecos(dia, intervalos, p, ahora).sumOf { (it.fin - it.inicio) / CalculoJornada.MINUTO }
            b.tvResumen.text = listOfNotNull(
                "${dia.larga()}: ${CalculoJornada.clasificar(intervalos, p).resumen()}.",
                sinRegistrar.takeIf { it > 0 }?.let { getString(R.string.planilla_quedan_huecos, duracionTexto(it.toInt())) }
            ).joinToString(" ")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("firma", view?.let(SheetFirmaBinding::bind)?.firma?.firma)
    }

    companion object {
        fun nueva(dia: LocalDate) = FirmaSheet().apply { arguments = bundleOf("dia" to dia.toString()) }
    }
}
