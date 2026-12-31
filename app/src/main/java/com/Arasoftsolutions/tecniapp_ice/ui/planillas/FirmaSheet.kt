package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFirmaBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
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
            val tramos = repo.tramos(yo.uid, dia, dia)
            val intervalos = tramos.map { it.intervalo(ahora, yo.contrato) }
            val horas = "${dia.larga()}: ${CalculoJornada.clasificar(intervalos, p).resumen()}."
            b.tvResumen.text = horas
            val sinOrden = OrdenesSap.enTramos(requireContext(), tramos).count { it.faltaOrden }
            if (sinOrden > 0) b.tvResumen.text = "$horas ${resources.getQuantityString(R.plurals.planilla_firmar_sin_orden, sinOrden, sinOrden)}"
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
