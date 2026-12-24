package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentMiVehiculoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemDanoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemServicioBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemVencimientoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.Arasoftsolutions.tecniapp_ice.ui.common.vibrarAlGuardar
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Dano
import com.Arasoftsolutions.tecniapp_ice.vehiculo.FichaVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Nivel
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Servicio
import com.Arasoftsolutions.tecniapp_ice.vehiculo.TipoServicio
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoWorker
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Vencimiento
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** Lectura vigente, qué servicio sigue y cuándo, daños abiertos e historial del vehículo asignado. */
class MiVehiculoFragment : Fragment(R.layout.fragment_mi_vehiculo) {

    private val vm: MiVehiculoViewModel by viewModels()
    private var historialCompleto = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentMiVehiculoBinding.bind(view)
        historialCompleto = savedInstanceState?.getBoolean("historial") ?: false
        b.refrescar.setOnRefreshListener { vm.actualizar(forzar = true) }
        b.btnLectura.setOnClickListener { abrir(LecturaSheet()) }
        b.btnServicio.setOnClickListener { abrir(ServicioSheet()) }
        b.btnDano.setOnClickListener { abrir(DanoSheet()) }
        b.btnVerHistorial.setOnClickListener {
            historialCompleto = true
            vm.ficha?.let { f -> pintarHistorial(b, f) }
        }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.actualizando.collect { b.refrescar.isRefreshing = it } }
                launch {
                    vm.estado.collect { e ->
                        b.cargando.isVisible = e is EstadoMiVehiculo.Cargando
                        b.sinVehiculo.isVisible = e is EstadoMiVehiculo.SinVehiculo
                        b.contenido.isVisible = e is EstadoMiVehiculo.Con
                        if (e is EstadoMiVehiculo.Con) pintar(b, e.ficha)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("historial", historialCompleto)
    }

    private fun abrir(hoja: HojaPlanilla) {
        if (childFragmentManager.findFragmentByTag("hoja") == null) hoja.show(childFragmentManager, "hoja")
    }

    private fun pintar(b: FragmentMiVehiculoBinding, f: FichaVehiculo) {
        b.tvPlaca.text = f.placa
        b.tvTipo.text = listOf(f.vehiculo.tipo, f.vehiculo.agencia).filter { it.isNotBlank() }.joinToString(" · ")
        b.tvLectura.text = if (f.lectura > 0) f.lectura.conUnidad(f.medida) else getString(R.string.vehiculo_sin_lectura)
        b.tvLecturaDetalle.text = listOfNotNull(
            f.ultima?.let { u -> getString(R.string.vehiculo_leido, haceDias(u.en)) + u.por?.let { ", $it" }.orEmpty() },
            f.ritmo?.let { getString(R.string.vehiculo_ritmo, it.conUnidad(f.medida)) }
        ).joinToString("\n").ifBlank { getString(R.string.vehiculo_sin_ritmo) }
        b.tvPendiente.isVisible = f.pendientes > 0

        val (texto, icono, fondo, letra) = resumen(f)
        b.filaEstado.backgroundTintList = ContextCompat.getColorStateList(requireContext(), fondo)
        b.tvEstado.text = texto
        b.tvEstado.setTextColor(color(letra))
        b.ivEstado.setImageResource(icono)
        b.ivEstado.setColorFilter(color(letra))

        b.tituloDanos.isVisible = f.danosAbiertos.isNotEmpty()
        b.listaDanos.removeAllViews()
        f.danosAbiertos.forEach { filaDano(b.listaDanos, it) }

        b.listaVencimientos.removeAllViews()
        f.vencimientos.forEach { filaVencimiento(b.listaVencimientos, it, f) }
        b.tvSinVencimientos.isVisible = f.vencimientos.isEmpty()
        pintarHistorial(b, f)
    }

    private data class Resumen(val texto: String, @DrawableRes val icono: Int, val fondo: Int, val letra: Int)

    private fun resumen(f: FichaVehiculo): Resumen {
        val primero = f.vencimientos.firstOrNull()
        return when {
            f.detenido -> Resumen(getString(R.string.vehiculo_estado_detenido), R.drawable.ic_warning, R.color.state_danger, R.color.on_state_danger)
            primero == null -> Resumen(getString(R.string.vehiculo_estado_sin_datos), R.drawable.ic_build, R.color.state_neutral, R.color.on_state_neutral)
            primero.nivel == Nivel.VENCIDO -> Resumen(getString(R.string.vehiculo_estado_vencido, primero.servicio.tipo.texto), R.drawable.ic_warning, R.color.state_danger, R.color.on_state_danger)
            primero.nivel == Nivel.PRONTO -> Resumen(getString(R.string.vehiculo_estado_pronto, primero.servicio.tipo.texto), R.drawable.ic_time, R.color.state_warning, R.color.on_state_warning)
            else -> Resumen(getString(R.string.vehiculo_estado_al_dia), R.drawable.ic_check, R.color.state_success, R.color.on_state_success)
        }
    }

    private fun filaVencimiento(padre: ViewGroup, v: Vencimiento, f: FichaVehiculo) {
        val i = ItemVencimientoBinding.inflate(LayoutInflater.from(padre.context), padre, true)
        val tono = when (v.nivel) {
            Nivel.VENCIDO -> R.color.accent_danger
            Nivel.PRONTO -> R.color.accent_warning
            Nivel.AL_DIA -> R.color.accent_success
        }
        i.ivTipo.setImageResource(v.servicio.tipo.icono)
        i.tvTipo.text = v.servicio.tipo.texto
        i.tvFalta.text = v.falta(requireContext(), f.medida)
        i.tvFalta.setTextColor(color(tono))
        i.tvCuando.text = v.cuando(requireContext(), f.medida)
        i.tvCuando.isVisible = i.tvCuando.text.isNotBlank()
        i.barra.progress = (v.avance * 100).toInt()
        i.barra.setIndicatorColor(color(tono))
        i.root.contentDescription = "${i.tvTipo.text}. ${i.tvFalta.text}. ${i.tvCuando.text}"
        i.root.setOnClickListener { abrir(ServicioSheet.para(v.servicio.tipo)) }
    }

    private fun filaDano(padre: ViewGroup, d: Dano) {
        val i = ItemDanoBinding.inflate(LayoutInflater.from(padre.context), padre, true)
        i.tvDetalle.text = d.detalle
        i.tvQuien.text = listOfNotNull(getString(R.string.vehiculo_no_usar).takeIf { d.detiene }, haceDias(d.en), d.por).joinToString(" · ")
        i.btnResolver.setOnClickListener { boton -> resolver(d, boton) }
    }

    private fun resolver(d: Dano, boton: View) {
        val (vista, campo) = campoDeDialogo(getString(R.string.vehiculo_que_se_reparo), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.vehiculo_dano_reparado)
            .setMessage(d.detalle)
            .setView(vista)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.planilla_guardar) { _, _ ->
                val contexto = requireContext().applicationContext
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                    vm.repo.resolverDano(d, campo.text.toString().trim())
                    boton.vibrarAlGuardar()
                    VehiculoWorker.ahora(contexto)
                }
            }.show()
    }

    private fun pintarHistorial(b: FragmentMiVehiculoBinding, f: FichaVehiculo) {
        val filas = (f.servicios.map { it.en to it } + f.danos.filter { it.resueltoEn != null }.map { it.en to it }).sortedByDescending { it.first }
        b.tvSinHistorial.isVisible = filas.isEmpty()
        b.btnVerHistorial.isVisible = !historialCompleto && filas.size > RECIENTES
        b.btnVerHistorial.text = getString(R.string.vehiculo_ver_todo, filas.size)
        b.listaHistorial.removeAllViews()
        (if (historialCompleto) filas else filas.take(RECIENTES)).forEach { (_, x) ->
            val i = ItemServicioBinding.inflate(LayoutInflater.from(requireContext()), b.listaHistorial, true)
            when (x) {
                is Servicio -> {
                    i.ivTipo.setImageResource(x.tipo.icono)
                    i.tvTipo.text = x.tipo.texto
                    i.tvFecha.text = x.dia.conAnio()
                    i.detalle(listOfNotNull(x.valor?.conUnidad(f.medida), x.por, x.notas))
                    i.root.setOnClickListener { abrir(ServicioSheet.editar(x.id)) }
                }
                is Dano -> {
                    i.ivTipo.setImageResource(R.drawable.ic_warning)
                    i.tvTipo.text = getString(R.string.vehiculo_dano_reparado)
                    i.tvFecha.text = x.dia.conAnio()
                    i.detalle(listOfNotNull(x.detalle, x.solucion, x.por))
                    i.root.isClickable = false
                }
            }
        }
    }

    private fun ItemServicioBinding.detalle(partes: List<String>) {
        tvDetalle.text = partes.filter { it.isNotBlank() }.joinToString(" · ")
        tvDetalle.isVisible = tvDetalle.text.isNotBlank()
    }

    private fun color(id: Int) = ContextCompat.getColor(requireContext(), id)

    private companion object {
        const val RECIENTES = 5
    }
}

@get:DrawableRes
internal val TipoServicio.icono: Int
    get() = when (this) {
        TipoServicio.ACEITE -> R.drawable.ic_gota
        TipoServicio.FILTROS -> R.drawable.ic_filter_list
        TipoServicio.FRENOS -> R.drawable.ic_freno
        TipoServicio.LLANTAS -> R.drawable.ic_llanta
        TipoServicio.BATERIA -> R.drawable.ic_bateria
        TipoServicio.GENERAL -> R.drawable.ic_car
        TipoServicio.TECNICA -> R.drawable.ic_check
        TipoServicio.OTRO -> R.drawable.ic_build
    }
