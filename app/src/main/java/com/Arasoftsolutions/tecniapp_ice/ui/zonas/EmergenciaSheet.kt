package com.Arasoftsolutions.tecniapp_ice.ui.zonas

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Emergencia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.casilla
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.persona
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.buscarEn

/** Para una catástrofe: la agencia atiende por un tiempo otros pueblos o lo de otras agencias. Igual que `Emergencia` en `Zonas.tsx`. */
class EmergenciaSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: ZonasViewModel by viewModels({ requireParentFragment() })
    private var motivo = ""
    private var horas = 12
    private val agencias = linkedSetOf<String>()
    private val pueblos = linkedMapOf<String, String>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFormularioBinding.bind(view)
        val e = vm.estado.value
        b.tvTitulo.text = "Permiso de emergencia para ${e.agencia}"
        b.btnCerrar.setOnClickListener { dismiss() }
        b.btnGuardar.text = "Abrir permiso"
        val c = b.contenido
        val campoMotivo = c.campo("Motivo", motivo, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 200) { motivo = it }
        c.lista("Duración", DURACIONES, horas) { horas = it }
        val otras = e.agencias.filter { it != e.agencia }
        if (otras.isNotEmpty()) c.tarjeta("Todo lo de estas agencias") { otras.forEach { o -> casilla(o, o in agencias) { si -> if (si) agencias += o else agencias -= o } } }
        c.tarjeta("O solo estos pueblos") {
            val (_, campo) = buscador("Agregar un pueblo", "")
            val elegidos = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(elegidos)
            fun pintar() {
                elegidos.removeAllViews()
                pueblos.forEach { (codigo, nombre) -> elegidos.persona(nombre, codigo) { pueblos.remove(codigo); pintar() } }
            }
            campo.buscarEn(e.pueblos.sortedBy { ReglasZona.etiqueta(it.visible) }, { "${it.visible} · ${it.codigo}" }) { pueblos[it.codigo] = it.visible; campo.setText("", false); pintar() }
            pintar()
        }
        b.btnGuardar.setOnClickListener {
            if (motivo.isBlank()) { campoMotivo.error = "Escribe el motivo: queda registrado."; b.scroll.smoothScrollTo(0, 0); return@setOnClickListener }
            if (agencias.isEmpty() && pueblos.isEmpty()) return@setOnClickListener avisar("Elige una agencia o un pueblo.")
            val desde = System.currentTimeMillis()
            guardarYCerrar(it) { vm.emergencia(Emergencia(desde, desde + horas * 3_600_000L, motivo.trim(), pueblos.keys.toSet(), agencias.map(ReglasZona::etiqueta).toSet())) }
        }
    }

    private companion object { val DURACIONES = listOf(4 to "4 horas", 8 to "8 horas", 12 to "12 horas", 24 to "1 día", 48 to "2 días", 72 to "3 días") }
}
