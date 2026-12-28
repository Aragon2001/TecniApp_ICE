package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetDanoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetLecturaBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetServicioBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirFecha
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.larga
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo.Revision
import com.Arasoftsolutions.tecniapp_ice.vehiculo.FichaVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.TipoServicio
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoWorker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private fun FichaVehiculo.revisar(valor: Double) =
    CalculoVehiculo.revisar(valor, lectura, ultima?.en, ritmo, medida, System.currentTimeMillis())

/** Kilometraje u horas de hoy. Si el número no cuadra, pide confirmarlo en vez de guardarlo mal. */
class LecturaSheet : HojaPlanilla(R.layout.sheet_lectura) {
    private val vm: MiVehiculoViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetLecturaBinding.bind(view)
        val f = vm.ficha ?: return dismissAllowingStateLoss()
        val previa = arguments?.getString("id")?.let { id -> f.lecturas.firstOrNull { it.id == id } }
        if (previa != null) b.tvTitulo.setText(R.string.vehiculo_corregir_lectura)
        b.tvAnterior.text = if (previa != null) getString(R.string.vehiculo_lectura_del, CalculoVehiculo.diaDe(previa.en).conAnio()) else if (f.lectura > 0) getString(R.string.vehiculo_lectura_anterior, f.lectura.conUnidad(f.medida)) else getString(R.string.vehiculo_primera_lectura)
        b.tilLectura.suffixText = f.medida.unidad

        fun pintar() {
            val valor = b.etLectura.texto().aLectura()
            val r = if (previa != null) Revision.NORMAL else valor?.let { f.revisar(it) }
            b.cbConfirmar.isVisible = r == Revision.MENOR || r == Revision.SALTO
            b.tvAviso.isVisible = b.cbConfirmar.isVisible
            b.tvAviso.text = when (r) {
                Revision.MENOR -> getString(R.string.vehiculo_lectura_menor, f.lectura.conUnidad(f.medida))
                Revision.SALTO -> getString(R.string.vehiculo_lectura_salto, (valor!! - f.lectura).conUnidad(f.medida))
                else -> ""
            }
            b.cbConfirmar.setText(if (r == Revision.MENOR) R.string.vehiculo_anterior_mal else R.string.vehiculo_lectura_correcta)
            b.btnGuardar.isEnabled = valor != null && valor > 0 && (r == Revision.NORMAL || b.cbConfirmar.isChecked)
        }
        b.etLectura.doAfterTextChanged { b.cbConfirmar.isChecked = false; pintar() }
        b.cbConfirmar.setOnCheckedChangeListener { _, _ -> pintar() }
        b.btnGuardar.setOnClickListener { boton ->
            val valor = b.etLectura.texto().aLectura() ?: return@setOnClickListener
            guardarYCerrar(boton) {
                if (previa != null) vm.repo.corregirLectura(previa, valor) else vm.repo.guardarLectura(f.vehiculo.vehiculoId, valor)
                VehiculoWorker.ahora(requireContext())
            }
        }
        if (previa != null && savedInstanceState == null) b.etLectura.setText(previa.valor.toLong().toString())
        b.btnEliminar.isVisible = previa != null && f.lecturas.size > 1
        b.btnEliminar.setOnClickListener { boton ->
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.vehiculo_eliminar_lectura).setMessage(R.string.vehiculo_eliminar_detalle)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.vehiculo_eliminar) { _, _ -> guardarYCerrar(boton) { vm.repo.corregirLectura(previa!!, null); VehiculoWorker.ahora(requireContext()) } }.show()
        }
        pintar()
        if (savedInstanceState == null) b.etLectura.requestFocus()
    }

    companion object { fun corregir(id: String) = LecturaSheet().apply { arguments = bundleOf("id" to id) } }
}

/** Servicio realizado y cuándo toca el siguiente: por uso, por meses o por ambos. */
class ServicioSheet : HojaPlanilla(R.layout.sheet_servicio) {
    private val vm: MiVehiculoViewModel by viewModels({ requireParentFragment() })
    private var dia: LocalDate = JornadaRepository.hoy()
    private var tipo = TipoServicio.ACEITE

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetServicioBinding.bind(view)
        val f = vm.ficha ?: return dismissAllowingStateLoss()
        val anterior = arguments?.getString("id")?.let { id -> f.servicios.firstOrNull { it.id == id } }
        val u = f.medida
        tipo = (savedInstanceState ?: arguments)?.getString("tipo")?.let(TipoServicio::valueOf) ?: anterior?.tipo ?: tipo
        dia = savedInstanceState?.getString("dia")?.let(LocalDate::parse) ?: anterior?.dia ?: dia

        fun proximo(): Double? = b.etValor.texto().aLectura()?.let { v -> b.etCadaUso.texto().aLectura()?.takeIf { it > 0 }?.plus(v) }
        fun proximaFecha(): LocalDate? = b.etCadaMeses.texto().toLongOrNull()?.takeIf { it in 1..120 }?.let { dia.plusMonths(it) }

        fun pintar() {
            b.etDia.setText(dia.larga())
            val partes = listOfNotNull(
                proximo()?.let { getString(R.string.vehiculo_a_los, it.conUnidad(u)) },
                proximaFecha()?.let { getString(R.string.vehiculo_el, it.conAnio()) }
            )
            b.tvProximo.text = if (partes.isEmpty()) getString(R.string.vehiculo_sin_proximo) else getString(R.string.vehiculo_proximo, partes.joinToString(getString(R.string.vehiculo_o_antes)))
        }

        /** Propone el intervalo usado la última vez en este vehículo; si no hay, el habitual. */
        fun proponer() {
            val ultimo = anterior?.takeIf { it.tipo == tipo } ?: f.servicios.firstOrNull { it.tipo == tipo && (it.proximo != null || it.proximaFecha != null) }
            val uso = if (ultimo != null) ultimo.proximo?.minus(ultimo.valor ?: 0.0) else tipo.uso(u)
            val meses = if (ultimo != null) ultimo.proximaFecha?.let { ChronoUnit.MONTHS.between(ultimo.dia, it).toInt() } else tipo.meses
            b.etCadaUso.setText(uso?.takeIf { it > 0 }?.toLong()?.toString().orEmpty())
            b.etCadaMeses.setText(meses?.takeIf { it > 0 }?.toString().orEmpty())
        }

        b.tvTitulo.setText(if (anterior == null) R.string.vehiculo_registrar_servicio else R.string.vehiculo_editar_servicio)
        b.tilValor.hint = getString(R.string.vehiculo_lectura_en, u.unidad)
        b.tilCadaUso.hint = getString(R.string.vehiculo_cada_uso, u.unidad)
        b.grupoTipo.lista(getString(R.string.vehiculo_tipo_servicio), TipoServicio.entries.map { it to it.texto }, tipo) { tipo = it; proponer(); pintar() }
        if (savedInstanceState == null) {
            b.etValor.setText((anterior?.valor ?: f.lectura).takeIf { it > 0 }?.toLong()?.toString().orEmpty())
            b.etNotas.setText(anterior?.notas.orEmpty())
            proponer()
        }
        pintar()
        listOf(b.etValor, b.etCadaUso, b.etCadaMeses).forEach { it.doAfterTextChanged { b.tilValor.error = null; pintar() } }
        b.etDia.setOnClickListener { elegirFecha(dia, getString(R.string.vehiculo_dia_servicio)) { dia = it; pintar() } }

        b.btnGuardar.setOnClickListener { boton ->
            val valor = b.etValor.texto().aLectura()
            if (!b.tilValor.exigir(valor != null && valor > 0, R.string.vehiculo_falta_lectura)) return@setOnClickListener
            fun guardar() = guardarYCerrar(boton) {
                vm.repo.guardarServicio(f.vehiculo.vehiculoId, tipo, dia, valor, proximo(), proximaFecha(), b.etNotas.texto().ifBlank { null }, anterior)
                VehiculoWorker.ahora(requireContext())
            }
            // Un servicio de otro día puede llevar una lectura menor que la de hoy; uno de hoy, no.
            val r = f.revisar(valor!!)
            val dudoso = anterior == null && (r == Revision.SALTO || r == Revision.MENOR && dia == JornadaRepository.hoy())
            if (!dudoso) guardar() else MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.vehiculo_revisa_lectura)
                .setMessage(getString(R.string.vehiculo_revisa_detalle, valor.conUnidad(u), f.lectura.conUnidad(u)))
                .setNegativeButton(R.string.vehiculo_corregir, null)
                .setPositiveButton(R.string.vehiculo_esta_bien) { _, _ -> guardar() }
                .show()
        }
        b.btnEliminar.isVisible = anterior != null
        b.btnEliminar.setOnClickListener { boton ->
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.vehiculo_eliminar_titulo)
                .setMessage(R.string.vehiculo_eliminar_detalle)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.vehiculo_eliminar) { _, _ ->
                    guardarYCerrar(boton) {
                        vm.repo.eliminarServicio(anterior!!)
                        VehiculoWorker.ahora(requireContext())
                    }
                }.show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("dia", dia.toString())
        outState.putString("tipo", tipo.name)
    }

    companion object {
        fun para(tipo: TipoServicio) = ServicioSheet().apply { arguments = bundleOf("tipo" to tipo.name) }
        fun editar(id: String) = ServicioSheet().apply { arguments = bundleOf("id" to id) }
    }
}

/** Daño encontrado: queda a la vista de la jefatura hasta que alguien lo marque reparado. */
class DanoSheet : HojaPlanilla(R.layout.sheet_dano) {
    private val vm: MiVehiculoViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetDanoBinding.bind(view)
        val f = vm.ficha ?: return dismissAllowingStateLoss()
        val previo = arguments?.getString("id")?.let { id -> f.danos.firstOrNull { it.id == id } }
        if (previo != null) {
            b.tvTitulo.setText(R.string.vehiculo_corregir_dano)
            b.tvExplica.isVisible = false
            if (savedInstanceState == null) { b.etDano.setText(previo.detalle); b.swDetiene.isChecked = previo.detiene }
        }
        b.etDano.doAfterTextChanged { b.tilDano.error = null }
        b.btnGuardar.setOnClickListener { boton ->
            if (!b.tilDano.exigir(b.etDano.texto().length >= 4, R.string.vehiculo_falta_dano)) return@setOnClickListener
            guardarYCerrar(boton) {
                if (previo != null) vm.repo.corregirDano(previo, b.etDano.texto(), b.swDetiene.isChecked)
                else vm.repo.reportarDano(f.vehiculo.vehiculoId, b.etDano.texto(), b.swDetiene.isChecked)
                VehiculoWorker.ahora(requireContext())
            }
        }
    }

    companion object { fun corregir(id: String) = DanoSheet().apply { arguments = bundleOf("id" to id) } }
}
