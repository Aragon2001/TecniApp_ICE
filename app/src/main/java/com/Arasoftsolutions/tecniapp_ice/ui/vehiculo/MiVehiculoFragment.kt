package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.formatos.Emisor
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentMiVehiculoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemDanoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemServicioBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemVencimientoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.reportes.InformeExcel
import com.Arasoftsolutions.tecniapp_ice.reportes.InformePdf
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.ES_CR
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.Barra
import com.Arasoftsolutions.tecniapp_ice.ui.tablero.BarrasView
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.Descarga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DescargaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.descargar
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.EnFlota
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Medida
import com.Arasoftsolutions.tecniapp_ice.vehiculo.informeDeVehiculo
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Lectura vigente, qué servicio sigue y cuándo, daños, uso e historial. La jefatura ve además la flota completa. */
class MiVehiculoFragment : Fragment(R.layout.fragment_mi_vehiculo) {

    private val vm: MiVehiculoViewModel by viewModels()
    private var historialCompleto = false
    private var todasLasLecturas = false
    private var filtro = FiltroFlota.TODOS
    private var buscado = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentMiVehiculoBinding.bind(view)
        historialCompleto = savedInstanceState?.getBoolean("historial") ?: false
        b.refrescar.setOnRefreshListener { vm.actualizar(forzar = true) }
        b.btnLectura.setOnClickListener { abrir(LecturaSheet()) }
        b.btnServicio.setOnClickListener { abrir(ServicioSheet()) }
        b.btnDano.setOnClickListener { abrir(DanoSheet()) }
        b.btnExportar.setOnClickListener { exportar(it) }
        b.buscarFlota.campo(getString(R.string.vehiculo_buscar), buscado) { buscado = it.trim(); pintarFlota(b, vm.flota.value) }
        val partes = mapOf(R.id.btnParteSigue to b.parteSigue, R.id.btnParteUso to b.parteUso, R.id.btnParteHistorial to b.parteHistorial)
        b.grupoPartes.addOnButtonCheckedListener { _, id, si -> partes.getValue(id).isVisible = si }
        partes.values.forEach { it.isVisible = false }
        b.grupoPartes.check(R.id.btnParteSigue)
        b.btnVerHistorial.setOnClickListener {
            historialCompleto = true
            vm.ficha?.let { f -> pintarHistorial(b, f) }
        }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.actualizando.collect { b.refrescar.isRefreshing = it } }
                launch { combine(vm.flota, vm.elegido, vm.esJefatura) { l, id, jefe -> Triple(l, id, jefe) }.collect { (l, id, jefe) -> pintarSelector(b, l.orEmpty(), id, jefe) } }
                launch {
                    vm.estado.collect { e ->
                        b.cargando.isVisible = e is EstadoMiVehiculo.Cargando || (e is EstadoMiVehiculo.Flota && e.vehiculos == null)
                        b.sinVehiculo.isVisible = e is EstadoMiVehiculo.SinVehiculo
                        b.contenido.isVisible = e is EstadoMiVehiculo.Con
                        if (e is EstadoMiVehiculo.Con) pintar(b, e.ficha)
                        b.flota.isVisible = e is EstadoMiVehiculo.Flota && e.vehiculos != null
                        if (e is EstadoMiVehiculo.Flota) pintarFlota(b, e.vehiculos)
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

    private fun pintarSelector(b: FragmentMiVehiculoBinding, l: List<EnFlota>, id: String, jefe: Boolean) {
        b.selector.removeAllViews()
        b.selector.isVisible = jefe
        if (jefe) b.selector.lista(
            getString(R.string.menu_vehiculo_corto),
            listOf("" to getString(R.string.vehiculo_mio), MiVehiculoViewModel.FLOTA to getString(R.string.vehiculo_flota)) + l.sortedBy { it.placa }.map { it.id to "${it.placa}, ${it.agencia}" }, id
        ) { vm.elegir(it) }
    }

    private fun pintarFlota(b: FragmentMiVehiculoBinding, l: List<EnFlota>?) {
        b.filtrosFlota.removeAllViews()
        b.listaFlota.removeAllViews()
        if (l == null) return
        b.filtrosFlota.opcionesCortas(FiltroFlota.entries.map { f -> f to "${f.texto} (${l.count(f.cumple)})" }, filtro) { filtro = it; pintarFlota(b, vm.flota.value) }
        val van = l.filter { filtro.cumple(it) && "${it.placa} ${it.tipo} ${it.agencia}".contains(buscado, ignoreCase = true) }
        if (van.isEmpty()) b.listaFlota.texto(getString(R.string.vehiculo_flota_vacia), tenue = true)
        van.forEach { v ->
            val s = v.siguiente
            val estado = when {
                v.detenido -> getString(R.string.vehiculo_estado_detenido)
                s == null -> getString(R.string.vehiculo_estado_sin_datos)
                s.nivel == Nivel.VENCIDO -> getString(R.string.vehiculo_estado_vencido, s.servicio.tipo.texto)
                s.nivel == Nivel.PRONTO -> getString(R.string.vehiculo_estado_pronto, s.servicio.tipo.texto)
                else -> getString(R.string.vehiculo_estado_al_dia)
            }
            val danos = if (v.danos > 0) (if (v.danos == 1) "1 daño" else "${v.danos} daños") + " sin reparar" else null
            val falta = s?.takeIf { it.nivel != Nivel.AL_DIA }?.falta(requireContext(), v.medida)
            b.listaFlota.fila("${v.placa}, ${v.agencia}", listOfNotNull(v.tipo.ifBlank { null }, v.lectura.takeIf { it > 0 }?.conUnidad(v.medida), estado, danos, falta).joinToString(" · ")) { vm.elegir(v.id) }
        }
    }

    private fun exportar(boton: View) {
        val f = vm.ficha ?: return
        val app = requireContext().applicationContext
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.vehiculo_exportar).setItems(arrayOf("PDF", "Excel")) { _, i ->
            descargar(boton) {
                val informe = informeDeVehiculo(f)
                if (i == 0) Descarga("${informe.nombreArchivo}.pdf", DescargaPlanilla.PDF) { InformePdf(app, informe).escribir(it) }
                else Descarga("${informe.nombreArchivo}.xlsx", DescargaPlanilla.EXCEL) { InformeExcel.escribir(informe, it, Emisor.de(app)) }
            }
        }.show()
    }

    private fun pintarUso(b: FragmentMiVehiculoBinding, f: FichaVehiculo) {
        b.uso.removeAllViews()
        val uso = CalculoVehiculo.usoPorMes(f.lecturas, System.currentTimeMillis())
        b.uso.isVisible = uso.isNotEmpty()
        if (uso.isEmpty()) return
        b.uso.texto(getString(R.string.vehiculo_uso_mes), R.style.TextAppearance_Tecni_TitleLarge)
        b.uso.texto(getString(R.string.vehiculo_uso_explica, if (f.medida == Medida.KILOMETROS) "kilómetros" else "horas"), tenue = true)
        b.uso.addView(BarrasView(requireContext(), uso.map { (mes, n) -> Barra(mes.format(MES).replaceFirstChar { it.titlecase(ES_CR) }, n, n.miles()) }), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun pintarLecturas(b: FragmentMiVehiculoBinding, f: FichaVehiculo) {
        b.lecturas.removeAllViews()
        val sueltas = f.lecturas.filter { it.id != null }
        b.lecturas.isVisible = sueltas.isNotEmpty()
        b.tvSinLecturas.isVisible = sueltas.isEmpty()
        if (sueltas.isEmpty()) return
        b.lecturas.texto(getString(R.string.vehiculo_lecturas), R.style.TextAppearance_Tecni_TitleLarge)
        (if (todasLasLecturas) sueltas else sueltas.take(RECIENTES)).forEach { l ->
            b.lecturas.fila(l.valor.conUnidad(f.medida), listOfNotNull(CalculoVehiculo.diaDe(l.en).conAnio(), l.por).joinToString(" · ")) { abrir(LecturaSheet.corregir(l.id!!)) }
        }
        if (!todasLasLecturas && sueltas.size > RECIENTES) b.lecturas.boton(getString(R.string.vehiculo_ver_lecturas, sueltas.size)) { todasLasLecturas = true; pintarLecturas(b, f) }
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
        pintarUso(b, f)
        pintarLecturas(b, f)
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
                    i.root.setOnClickListener { abrir(DanoSheet.corregir(x.id)) }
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
        val MES: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("MMMM", ES_CR)
    }
}

private enum class FiltroFlota(val texto: String, val cumple: (EnFlota) -> Boolean) {
    TODOS("Todos", { true }),
    DETENIDOS("No usar", { it.detenido }),
    DANOS("Con daños", { it.danos > 0 }),
    VENCIDOS("Vencidos", { it.siguiente?.nivel == Nivel.VENCIDO }),
    PRONTO("Toca pronto", { it.siguiente?.nivel == Nivel.PRONTO })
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
