package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentPlanillasHomeBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Día que otra pantalla pidió abrir. */
object PlanillaDeepLink {
    @Volatile
    var dia: LocalDate? = null

    internal fun consumir(): LocalDate? = dia.also { dia = null }
}

/** Planilla propia, guardias y, para la jefatura, la del equipo. */
class PlanillasHomeFragment : Fragment(R.layout.fragment_planillas_home) {

    private val vm: PlanillasViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentPlanillasHomeBinding.bind(view)
        b.grupoSecciones.addOnButtonCheckedListener { _, id, marcado -> if (marcado) mostrar(id) }
        PlanillaDeepLink.consumir()?.let(vm::irA)
        if (childFragmentManager.findFragmentById(R.id.contenedorPlanillas) == null) b.grupoSecciones.check(R.id.btnMiDia)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.trabajador.collect { b.btnEquipo.isVisible = it?.esSupervisor == true }
            }
        }
    }

    /** Un aviso tocado con esta pantalla ya abierta no la vuelve a crear. */
    override fun onResume() {
        super.onResume()
        PlanillaDeepLink.consumir()?.let(vm::irA)
    }

    private fun mostrar(id: Int) {
        val etiqueta = id.toString()
        if (childFragmentManager.findFragmentByTag(etiqueta) != null) return
        childFragmentManager.commit {
            setReorderingAllowed(true)
            replace(
                R.id.contenedorPlanillas,
                when (id) {
                    R.id.btnGuardia -> GuardiaFragment()
                    R.id.btnEquipo -> EquipoFragment()
                    else -> MiDiaFragment()
                },
                etiqueta
            )
        }
    }
}
