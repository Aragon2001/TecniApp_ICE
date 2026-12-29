package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.Ausencias
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.casilla
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import java.time.LocalDate

/** Por qué no hay nada en esos días: el motivo, o registrar lo que sí se hizo. Mismos textos que `SinActividad` en `Planilla.tsx` de la web. */
class SinActividadSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: PlanillasViewModel by viewModels({ requireParentFragment().requireParentFragment() })
    private var motivo: String? = null
    private val elegidos = sortedSetOf<LocalDate>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFormularioBinding.bind(view)
        val dias = arguments?.getStringArray(DIAS).orEmpty().map(LocalDate::parse)
        motivo = savedInstanceState?.getString("motivo")
        elegidos.clear()
        elegidos += savedInstanceState?.getStringArray("elegidos")?.map(LocalDate::parse) ?: dias
        b.tvTitulo.setText(R.string.ausencia_titulo)
        b.btnCerrar.setOnClickListener { dismiss() }
        b.btnGuardar.setText(R.string.ausencia_guardar)
        b.btnGuardar.isEnabled = elegidos.isNotEmpty()
        val campo = b.contenido.lista(getString(R.string.ausencia_que_paso), Ausencias.motivos(CatalogoLabores.de(requireContext())), motivo) { motivo = it }
        b.contenido.tarjeta(getString(R.string.ausencia_dias)) {
            dias.forEach { d ->
                casilla(d.larga(), d in elegidos) { si -> if (si) elegidos += d else elegidos -= d; b.btnGuardar.isEnabled = elegidos.isNotEmpty() }
                boton(getString(R.string.ausencia_si_trabaje, d.corta()), tipo = TipoBoton.NORMAL) { vm.irA(d); dismiss() }
            }
        }
        val pendientes = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        b.contenido.addView(pendientes)
        b.contenido.texto(getString(R.string.ausencia_nota), tenue = true)
        lanzar {
            val l = vm.repo.sinHacer()
            if (l.isNotEmpty()) pendientes.tarjeta(getString(R.string.ausencia_sin_hacer, l.size)) {
                l.take(8).forEach { x ->
                    fila(x.titulo, x.nota) {
                        dismiss()
                        x.averia?.let { AveriaDeepLink.pendingCaseId = it }
                        (activity as? ActivityMain)?.abrirSeccion(if (x.averia != null) R.id.nav_averias else R.id.nav_programacion)
                    }
                }
            }
        }
        b.btnGuardar.setOnClickListener { v ->
            val m = motivo
            if (campo.exigir(m != null, R.string.ausencia_falta) && m != null) guardarYCerrar(v) { vm.registrarAusencia(elegidos.toList(), m) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("motivo", motivo)
        outState.putStringArray("elegidos", elegidos.map { it.toString() }.toTypedArray())
    }

    companion object {
        private const val DIAS = "dias"
        fun nueva(dias: List<LocalDate>) = SinActividadSheet().apply { arguments = bundleOf(DIAS to dias.map { it.toString() }.toTypedArray()) }
    }
}
