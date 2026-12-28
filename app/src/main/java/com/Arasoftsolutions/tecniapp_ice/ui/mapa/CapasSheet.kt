package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado
import com.Arasoftsolutions.tecniapp_ice.ui.common.casilla
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesVarias
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla

/** Qué se dibuja en el mapa. Lo elegido se recuerda en el teléfono. Igual que `Capas.tsx` en la web. */
class CapasSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: MapaViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFormularioBinding.bind(view)
        b.tvTitulo.setText(R.string.mapa_capas)
        b.btnCerrar.setOnClickListener { dismiss() }
        b.btnGuardar.isVisible = false
        val cuentas = vm.averias.value.groupingBy { it.estado }.eachCount()
        b.contenido.tarjeta("Averías") {
            opcionesVarias(ESTADOS.map { (e, t) -> e to "$t ${cuentas[e] ?: 0}" }, vm.vista.value.estados) { vm.ver(vm.vista.value.copy(estados = it)) }
        }
        b.contenido.tarjeta("Red eléctrica") {
            CAPAS.forEach { (k, t) -> casilla(t, vm.vista.value.capas[k] == true) { si -> vm.ver(vm.vista.value.copy(capas = vm.vista.value.capas + (k to si))) } }
        }
        b.contenido.tarjeta("Colores de las fases") { texto(getString(R.string.mapa_fases)) }
    }

    private companion object {
        val ESTADOS = listOf(Estado.PENDIENTE to "Pendiente", Estado.ASIGNADA to "Asignada", Estado.EN_ATENCION to "En atención", Estado.RESUELTA to "Resuelta")
        val CAPAS = listOf("primaria" to "Red primaria", "secundaria" to "Red secundaria", "postes" to "Postes", "trafos" to "Transformadores", "protecciones" to "Protecciones", "alumbrado" to "Alumbrado público", "medidores" to "Medidores, muy cerca", "calles" to "Calles")
    }
}
