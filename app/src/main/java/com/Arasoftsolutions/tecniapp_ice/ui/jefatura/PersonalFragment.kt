package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import kotlinx.coroutines.CancellationException
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentListaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.ui.common.ListaDePiezas
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import kotlinx.coroutines.launch

/** Personal a cargo. Mismo contenido y textos que `Empleados.tsx` en la web. */
class PersonalFragment : Fragment(R.layout.fragment_lista) {
    private val vm: PersonalViewModel by viewModels()
    /** Una persona o, sin [uid], un vehículo. */
    private data class Fila(val clave: String, val titulo: String, val detalle: String, val uid: String?)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentListaBinding.bind(view)
        fun caja() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val arriba = caja()
        val filtros = caja()
        val estado = caja()
        val inicial = vm.estado.value
        arriba.campo("Nombre, cédula o vehículo", inicial.busca, InputType.TYPE_CLASS_TEXT, 60) { q -> vm.filtrar { copy(busca = q) } }
        val solicitudes = caja()
        arriba.addView(solicitudes, 0)
        arriba.addView(filtros)
        arriba.addView(estado)
        val filas = ListaDePiezas<Fila>(arriba, { it.clave }) { x ->
            fila(x.titulo, x.detalle) {
                if (x.uid == null) (activity as? ActivityMain)?.abrirSeccion(R.id.nav_admin)
                else if (childFragmentManager.findFragmentByTag("persona") == null) PersonaSheet.de(x.uid).show(childFragmentManager, "persona")
            }
        }
        b.lista.adapter = filas
        b.lista.itemAnimator = null
        b.btnAccion.setText(R.string.personal_agregar)
        b.btnAccion.setIconResource(R.drawable.ic_add)
        b.btnAccion.setOnClickListener { if (childFragmentManager.findFragmentByTag("editar") == null) EditarPersonaSheet().show(childFragmentManager, "editar") }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.estado.collect { e ->
                    b.progreso.isInvisible = !e.cargando
                    b.btnAccion.isVisible = e.yo != null
                    if (solicitudes.tag != e.solicitudes) { solicitudes.tag = e.solicitudes; pintarSolicitudes(solicitudes, e.solicitudes) }
                    val (activos, suspendidos) = e.cuantos
                    val conMios = e.personas.any { it["supervisor_uid"] == e.yo?.uid }
                    val revisar = e.porRevisar + e.camionesVistos.size
                    val muestra = listOf(activos, suspendidos, revisar, conMios, e.rol, e.ver, e.mios)
                    if (filtros.tag != muestra) {
                        filtros.tag = muestra
                        filtros.removeAllViews()
                        filtros.lista("Mostrar", listOf(EstadoPersonal.ACTIVOS to "Activos ($activos)", EstadoPersonal.SUSPENDIDOS to "Suspendidos ($suspendidos)", EstadoPersonal.REVISAR to "Por revisar ($revisar)"), e.ver) { v -> vm.filtrar { copy(ver = v) } }
                        filtros.lista("Rol", listOf("" to "Todos") + NombreRol.values().map { it.clave to it.texto }, e.rol) { v -> vm.filtrar { copy(rol = v) } }
                        if (conMios) filtros.lista("Personal", listOf(false to "Todo el de mi zona", true to "Solo mi personal a cargo"), e.mios) { v -> vm.filtrar { copy(mios = v) } }
                    }
                    val aRevisar = e.ver == EstadoPersonal.REVISAR
                    val visibles = e.visibles.map { p ->
                        val datos = listOf(p["agencia"], p["placaVehiculo"].ifEmpty { "Sin vehículo" }, if (p.sinCuenta) "Sin cuenta" else p.rol.texto.takeIf { p.rol != NombreRol.TECNICO }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
                        Fila(p.uid, p.nombre, if (aRevisar) "$datos\n${e.motivos[p.uid].orEmpty().joinToString(". ")}" else datos, p.uid)
                    } + if (aRevisar) e.camionesVistos.map { v -> Fila("v${v.placa}", "Vehículo ${v.placa}", listOf(v.agencia, v.motivos.joinToString(". ")).filter { it.isNotEmpty() }.joinToString("\n"), null) } else emptyList()
                    estado.removeAllViews()
                    e.error?.let { estado.aviso("No se pudo cargar el personal.", it, TonoAviso.PELIGRO).setOnClickListener { vm.recargar() } }
                    if (!e.cargando && e.error == null && visibles.isEmpty()) estado.texto(getString(if (e.ver == EstadoPersonal.REVISAR) R.string.personal_todo_bien else R.string.personal_nadie), tenue = true)
                    filas.poner(visibles)
                }
            }
        }
    }

    /** Cuentas nuevas y cambios de lugar por resolver. */
    private fun pintarSolicitudes(caja: LinearLayout, lista: List<Solicitud>) {
        caja.removeAllViews()
        if (lista.isEmpty()) return
        caja.tarjeta("Solicitudes por resolver (${lista.size})") {
            lista.forEach { s ->
                texto(s.nombre, R.style.TextAppearance_Tecni_TitleMedium)
                texto(if (s.cuentaNueva) "Cuenta nueva. Cédula ${s.cedula}." else "Ahora: ${s.antes.texto}.", tenue = true)
                texto("${if (s.cuentaNueva) "Quedaría en" else "Pasaría a"} ${s.queda.texto}.")
                if (s.motivo.isNotEmpty() && !s.cuentaNueva) texto("Motivo: ${s.motivo}", tenue = true)
                boton("Aprobar", tipo = TipoBoton.PRINCIPAL) { resolver(it, s, true) }
                boton("No aprobar") { b ->
                    val (vista, campo) = campoDeDialogo("Motivo", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
                    MaterialAlertDialogBuilder(requireContext()).setTitle("No aprobar").setMessage("${s.nombre} recibirá el motivo.").setView(vista)
                        .setNegativeButton(android.R.string.cancel, null).setPositiveButton("No aprobar") { _, _ -> resolver(b, s, false, campo.text?.toString()?.trim().orEmpty()) }.show()
                }
            }
        }
    }

    private fun resolver(boton: View, s: Solicitud, aprobar: Boolean, nota: String = "") {
        boton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val mensaje = try {
                check(aprobar || nota.isNotEmpty()) { "Escribe por qué no se aprueba." }
                vm.resolver(s, aprobar, nota)
                if (aprobar) "Cambio aprobado" else "Solicitud respondida"
            } catch (e: CancellationException) { throw e } catch (e: Exception) { (e as? IllegalStateException)?.message ?: "No se pudo completar. Revisa la conexión." }
            boton.isEnabled = true
            view?.let { Snackbar.make(it, mensaje, Snackbar.LENGTH_LONG).show() }
        }
    }
}
