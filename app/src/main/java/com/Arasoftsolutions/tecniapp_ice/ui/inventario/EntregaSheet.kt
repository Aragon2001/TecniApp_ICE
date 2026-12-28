package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioItemEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetEntregaBinding
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import java.text.DecimalFormat
import java.util.UUID
import kotlinx.coroutines.flow.first

/** «Entregar a otro camión», igual que `Entregar` en `Inventario.tsx` de la web. */
class EntregaSheet : HojaPlanilla(R.layout.sheet_entrega) {

    private val vm: InventarioViewModel by viewModels({ requireParentFragment() })
    private val formato = DecimalFormat("#,##0.##")
    private var id = ""
    private var camion: Int? = null
    private val cantidades = linkedMapOf<String, String>()
    private var hay = emptyList<InventarioItemEntity>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetEntregaBinding.bind(view)
        val de = requireArguments().getInt("de")
        id = savedInstanceState?.getString("id") ?: UUID.randomUUID().toString()
        camion = savedInstanceState?.getInt("camion")?.takeIf { it != 0 }
        val codigos = savedInstanceState?.getStringArray("codigos") ?: arrayOf(requireArguments().getString("codigo").orEmpty())
        val valores = savedInstanceState?.getStringArray("valores") ?: arrayOf("1")
        codigos.zip(valores).forEach { (c, v) -> cantidades[c] = v }
        b.btnCerrar.setOnClickListener { dismiss() }
        lanzar {
            val estado = vm.uiState.first { it.vehiculos.isNotEmpty() }
            hay = estado.inventarioCompleto.map { it.item }.filter { it.vehiculoId == de && it.cantidadDisponible > 0 }
            val otros = estado.vehiculos.filter { it.id != de }.map { it.id to listOf(it.placaRaw?.ifBlank { null } ?: it.placa.toString(), it.agencia).filter(String::isNotBlank).joinToString(", ") }
            b.contenido.lista(getString(R.string.entrega_camion), otros, camion) { camion = it }
            val materiales = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            b.contenido.addView(materiales, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            val (_, buscar) = b.contenido.buscador(getString(R.string.entrega_otro_material), "")
            fun opciones() = hay.filter { it.codigoMaterial !in cantidades }
            fun nombre(m: InventarioItemEntity) = "${m.descripcionMaterial.ifBlank { m.codigoMaterial }} · ${m.codigoMaterial}"
            fun pintar() {
                materiales.removeAllViews()
                cantidades.keys.toList().forEach { codigo ->
                    val m = hay.firstOrNull { it.codigoMaterial == codigo }
                    val titulo = m?.descripcionMaterial?.ifBlank { null } ?: codigo
                    materiales.campo(titulo, cantidades[codigo].orEmpty(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, 9, getString(R.string.entrega_hay, formato.format(m?.cantidadDisponible ?: 0.0))) { cantidades[codigo] = it }.apply {
                        tag = codigo
                        if (cantidades.size > 1) {
                            endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CUSTOM
                            setEndIconDrawable(R.drawable.ic_close_sheet)
                            endIconContentDescription = getString(R.string.planilla_quitar, titulo)
                            setEndIconOnClickListener { cantidades.remove(codigo); pintar() }
                        }
                    }
                }
                buscar.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, opciones().map(::nombre)))
            }
            buscar.setOnItemClickListener { p, _, i, _ ->
                opciones().firstOrNull { nombre(it) == p.getItemAtPosition(i) }?.let { cantidades[it.codigoMaterial] = "1" }
                buscar.setText("", false)
                pintar()
            }
            pintar()
            b.contenido.texto(getString(R.string.entrega_nota), tenue = true)
            b.contenido.boton(getString(R.string.entrega_enviar), tipo = TipoBoton.PRINCIPAL) { boton ->
                val a = camion ?: return@boton avisar(getString(R.string.entrega_falta_camion))
                val lista = cantidades.map { (codigo, texto) ->
                    val m = hay.firstOrNull { it.codigoMaterial == codigo }
                    val cantidad = texto.replace(',', '.').toDoubleOrNull() ?: 0.0
                    val error = if (cantidad <= 0) getString(R.string.entrega_cantidad) else if (cantidad > (m?.cantidadDisponible ?: 0.0)) getString(R.string.entrega_solo_hay, formato.format(m?.cantidadDisponible ?: 0.0)) else null
                    materiales.findViewWithTag<com.google.android.material.textfield.TextInputLayout>(codigo)?.error = error
                    if (error != null) return@boton
                    MaterialEntrega(codigo, m?.descripcionMaterial.orEmpty(), cantidad)
                }
                guardarYCerrar(boton) { vm.entregar(id, de, a, lista) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("id", id)
        outState.putInt("camion", camion ?: 0)
        outState.putStringArray("codigos", cantidades.keys.toTypedArray())
        outState.putStringArray("valores", cantidades.values.toTypedArray())
    }

    companion object {
        fun nueva(de: Int, codigo: String) = EntregaSheet().apply { arguments = bundleOf("de" to de, "codigo" to codigo) }
    }
}
