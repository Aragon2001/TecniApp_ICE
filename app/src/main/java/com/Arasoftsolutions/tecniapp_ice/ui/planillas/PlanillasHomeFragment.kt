package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import com.google.firebase.auth.FirebaseAuth
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.session.permisos
import kotlinx.coroutines.delay
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaWorker
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoColaboracion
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

    /** Solicitud de otra cuadrilla cuyo formulario se abre de una vez. */
    @Volatile
    var solicitud: String? = null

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
                launch { vm.trabajador.collect { b.btnEquipo.isVisible = it?.esSupervisor == true } }
                FirebaseAuth.getInstance().currentUser?.uid?.let { uid ->
                    RoomRepository.getInstance(requireContext().applicationContext).observarUsuario(uid).collect { u ->
                        b.btnGuardia.isVisible = u.permisos().guardias
                        if (!u.permisos().guardias && b.grupoSecciones.checkedButtonId == R.id.btnGuardia) b.grupoSecciones.check(R.id.btnMiDia)
                    }
                }
            }
        }
    }

    /** Un aviso tocado con esta pantalla ya abierta no la vuelve a crear. */
    override fun onResume() {
        super.onResume()
        PlanillaDeepLink.consumir()?.let(vm::irA)
        PlanillaDeepLink.solicitud?.let { id -> PlanillaDeepLink.solicitud = null; abrirSolicitud(id) }
    }

    /** El aviso puede llegar antes que la solicitud: se espera a que baje. */
    private fun abrirSolicitud(id: String) = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
        val repo = JornadaRepository.getInstance(requireContext())
        JornadaWorker.ahora(requireContext())
        repeat(20) {
            val c = repo.colaboracion(id)
            if (c != null) {
                if (c.estado == EstadoColaboracion.PENDIENTE.name && !childFragmentManager.isStateSaved && childFragmentManager.findFragmentByTag("colaboracion") == null)
                    ColaboracionSheet.nueva(id).show(childFragmentManager, "colaboracion")
                return@launch
            }
            delay(700L)
        }
    }

    fun verDia() {
        view?.let(FragmentPlanillasHomeBinding::bind)?.grupoSecciones?.check(R.id.btnMiDia)
    }

    private fun mostrar(id: Int) {
        val etiqueta = id.toString()
        if (childFragmentManager.findFragmentByTag(etiqueta) != null) return
        childFragmentManager.commit {
            setReorderingAllowed(true)
            replace(
                R.id.contenedorPlanillas,
                when (id) {
                    R.id.btnMisHoras -> MisHorasFragment()
                    R.id.btnGuardia -> GuardiaFragment()
                    R.id.btnEquipo -> EquipoFragment()
                    else -> MiDiaFragment()
                },
                etiqueta
            )
        }
    }
}
