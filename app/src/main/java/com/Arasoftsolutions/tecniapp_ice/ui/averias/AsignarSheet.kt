package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaCuadrillaBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetAsignarBinding
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Job

/** Hoja «Asignar avería» de la jefatura, igual que `HojaAsignar` en la web. */
class AsignarSheet : HojaPlanilla(R.layout.sheet_asignar) {

    private val vm: AveriasViewModel by viewModels({ requireParentFragment() })
    private var todas = false
    private var carga: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetAsignarBinding.bind(view)
        todas = savedInstanceState?.getBoolean("todas") ?: false
        b.btnCerrar.setOnClickListener { dismiss() }
        b.btnOtras.setOnClickListener { todas = true; pintar(b) }
        lanzar {
            val a = vm.buscarCaso(requireArguments().getString("caso").orEmpty()) ?: return@lanzar dismissAllowingStateLoss()
            b.tvCaso.text = listOf("#${a.numero}", a.agencia).filter { it.isNotBlank() }.joinToString(" · ")
            b.tvYo.text = listOf(vm.nombreTecnicoActual().orEmpty(), vm.placaPropia).filter { it.isNotBlank() }.joinToString(" · ")
            b.btnAMi.setOnClickListener { vm.assignToSelf(a); dismissAllowingStateLoss() }
            elegir = { placa -> vm.assignToVehiculo(a, placa); dismissAllowingStateLoss() }
            pintar(b)
        }
    }

    private var elegir: (String) -> Unit = {}

    private fun pintar(b: SheetAsignarBinding) {
        carga?.cancel()
        carga = lanzar {
            val agencia = vm.agenciaPropia
            val (propias, otras) = CuadrillasAverias.repartir(vm.vehiculosDeSubregion(), agencia) { it.agencia }
            b.tvCuadrillas.text = if (agencia.isBlank()) getString(R.string.averia_cuadrillas) else getString(R.string.averia_cuadrillas_de, agencia)
            b.btnOtras.isVisible = !todas && otras.isNotEmpty()
            b.btnOtras.text = getString(R.string.averia_cuadrillas_ver_otras, otras.size)
            val vehiculos = if (todas) propias + otras else propias
            // Primero lo que ya está en el teléfono; los integrantes y la guardia llegan de la red.
            lista(b, vm.cuadrillas(vehiculos, null), agencia, buscando = true)
            lista(b, vm.cuadrillas(vehiculos, CuadrillasAverias.integrantes(vehiculos.map { it.agencia })), agencia, buscando = false)
        }
    }

    private fun lista(b: SheetAsignarBinding, cuadrillas: List<CuadrillaAverias>, agencia: String, buscando: Boolean) {
        val (propias, otras) = CuadrillasAverias.repartir(cuadrillas, agencia) { it.agencia }
        b.listaCuadrillas.removeAllViews()
        if (propias.isEmpty()) b.listaCuadrillas.texto(getString(R.string.averia_cuadrillas_ninguna), tenue = true)
        propias.forEach { fila(b.listaCuadrillas, it, buscando) }
        if (otras.isNotEmpty()) {
            b.listaCuadrillas.texto(getString(R.string.averia_cuadrillas_otras), R.style.TextAppearance_Tecni_TitleMedium).setPadding(0, resources.getDimensionPixelSize(R.dimen.espacio_seccion), 0, 0)
            otras.forEach { fila(b.listaCuadrillas, it, buscando) }
        }
    }

    private fun fila(lista: ViewGroup, c: CuadrillaAverias, buscando: Boolean) {
        val f = PiezaCuadrillaBinding.inflate(LayoutInflater.from(lista.context), lista, true)
        f.tvPlaca.text = c.placa
        f.tvGuardia.isVisible = c.guardia
        f.tvIntegrantes.text = c.integrantes.joinToString().ifEmpty { getString(if (buscando) R.string.averia_cuadrilla_buscando else R.string.averia_cuadrilla_sin_gente) }
        f.tvAgencia.isVisible = todas
        f.tvAgencia.text = c.agencia
        f.tvCarga.text = c.carga
        f.tvCarga.setTextColor(if (c.enCurso == 0) requireContext().getColor(R.color.on_state_success) else MaterialColors.getColor(f.root, com.google.android.material.R.attr.colorOnSurfaceVariant))
        f.root.setOnClickListener { it.isEnabled = false; elegir(c.placa) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("todas", todas)
    }

    companion object {
        fun nueva(caso: String) = AsignarSheet().apply { arguments = bundleOf("caso" to caso) }
    }
}
