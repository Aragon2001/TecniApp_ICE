package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetTramoBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.Cuadrilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate

/** Registrar o corregir un rato de trabajo. El orden es: horas, labor, detalle y con quién. */
class TramoSheet : HojaPlanilla(R.layout.sheet_tramo) {

    private val repo by lazy { JornadaRepository.getInstance(requireContext()) }
    private val dia by lazy { LocalDate.parse(requireArguments().getString(DIA)) }
    private var inicio = 0
    private var fin = 0
    private var ordenElegida: Pair<String, String?>? = null
    private var cuadrilla: Cuadrilla? = null
    private var original: TramoEntity? = null
    private var parametros = ParametrosJornada()

    private val dictado = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val dicho = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@registerForActivityResult
        val campo = view?.let(SheetTramoBinding::bind)?.etDetalle ?: return@registerForActivityResult
        campo.setText(listOf(campo.texto(), dicho).filter { it.isNotBlank() }.joinToString(". "))
        campo.setSelection(campo.length())
    }

    private var contrato: Contrato? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetTramoBinding.bind(view)
        val equipo = SelectorTecnicos(b.chipsTecnicos, b.actTecnico)
        val esHoy = dia == JornadaRepository.hoy()

        fun pintarHoras() {
            b.etInicio.setText(horaTexto(inicio))
            b.etFin.setText(horaTexto(fin))
            b.tilFin.isVisible = !b.swEnCurso.isChecked
            b.bloqueHoras.isVisible = !b.swEnCurso.isChecked
            val (a, z) = rango(dia, inicio, fin)
            val esto = Intervalo(a, z, original?.esAtencion == true, contrato, b.etTrasladoIr.texto().toIntOrNull() ?: 0, b.etTrasladoVolver.texto().toIntOrNull() ?: 0)
            // El traslado solo se reconoce en salidas que no tocan la jornada.
            b.bloqueTraslado.isVisible = contrato == Contrato.P08 && !b.swEnCurso.isChecked &&
                (esto.trasladoAntes + esto.trasladoDespues > 0 || CalculoJornada.reconocidos(listOf(esto.copy(trasladoAntes = 1)), parametros).isNotEmpty())
            b.tvHoras.text = CalculoJornada.clasificar(listOf(esto), parametros).resumen()
            b.tvHorasNota.isVisible = fin <= inicio
            b.tvHorasNota.setText(R.string.planilla_termina_otro_dia)
        }

        b.etInicio.setOnClickListener { elegirHora(inicio, getString(R.string.planilla_hora_inicio)) { inicio = it; pintarHoras() } }
        b.etFin.setOnClickListener { elegirHora(fin, getString(R.string.planilla_hora_fin)) { fin = it; pintarHoras() } }
        b.swEnCurso.setOnCheckedChangeListener { _, _ -> pintarHoras() }
        b.actLabor.doAfterTextChanged { b.tilLabor.error = null }
        listOf(b.tilTrasladoIr, b.tilTrasladoVolver).forEach { til -> til.editText?.doAfterTextChanged { til.error = null; pintarHoras() } }
        b.tilDetalle.setEndIconOnClickListener { dictar() }

        lanzar {
            val yo = repo.trabajador() ?: return@lanzar dismissAllowingStateLoss()
            parametros = repo.parametros()
            contrato = yo.contrato
            val id = requireArguments().getString(ID)
            val t = id?.let { buscado -> repo.tramos(yo.uid, dia, dia).firstOrNull { it.id == buscado } }
            original = t
            if (savedInstanceState != null) {
                inicio = savedInstanceState.getInt(INICIO)
                fin = savedInstanceState.getInt(FIN)
            } else if (t != null) {
                inicio = t.inicio.minutoDelDia()
                fin = t.fin?.minutoDelDia() ?: if (esHoy) ahoraMinuto() else inicio
            } else {
                inicio = requireArguments().getInt(INICIO).takeIf { it >= 0 } ?: parametros.entrada
                fin = requireArguments().getInt(FIN).takeIf { it >= 0 }
                    ?: if (esHoy) maxOf(ahoraMinuto(), inicio) else parametros.salida
            }

            val esLabor = t == null || t.tipo == TipoTramo.LABOR.name
            if (t != null) {
                b.tvTitulo.text = if (esLabor) getString(R.string.planilla_editar_labor) else t.labor
                b.tvContexto.isVisible = !esLabor
                b.tvContexto.setText(R.string.planilla_viene_de_modulo)
                if (savedInstanceState == null) {
                    b.actLabor.setText(t.labor, false)
                    b.etOrden.setText(t.ordenSap)
                    b.etLugar.setText(t.lugar)
                    b.etDetalle.setText(t.detalle)
                    b.etTrasladoIr.setText(t.trasladoAntes?.toString())
                    b.etTrasladoVolver.setText(t.trasladoDespues?.toString())
                    b.swEnCurso.isChecked = t.fin == null
                }
                b.btnEliminar.isVisible = true
                b.btnEliminar.setOnClickListener { confirmarEliminar(it, t) }
            }
            b.swEnCurso.isVisible = esHoy && (t == null || t.fin == null)
            // Lo que viene de otro módulo se corrige allá; aquí solo las horas y la orden.
            b.tilLabor.isVisible = esLabor
            b.tilLugar.isVisible = esLabor
            b.bloqueTecnicos.isVisible = esLabor
            b.bloqueCuadrilla.isVisible = esLabor
            pintarHoras()

            val previos = TecnicosSerializer.fromJson(t?.participantesJson)
            previos.filterNot(yo::es).forEach(equipo::agregar)
            equipo.preparar(repo.tecnicos().filterNot(yo::es))
            b.actCuadrilla.buscarEn(repo.cuadrillas(), { it.texto }) { cuadrilla = it }
            b.actCuadrilla.doAfterTextChanged { if (it?.toString() != cuadrilla?.texto) cuadrilla = null }
            b.actLabor.buscarEn(
                repo.labores().sortedByDescending { it.ultimoUso },
                { listOfNotNull(it.nombre, it.ordenSap).joinToString(" · ") }
            ) { l ->
                b.actLabor.setText(l.nombre, false)
                b.etOrden.setText(l.ordenSap)
                ordenElegida = l.nombre to l.ordenSap
            }

            b.btnGuardar.setOnClickListener { boton ->
                val labor = b.actLabor.texto()
                val enCurso = b.swEnCurso.isVisible && b.swEnCurso.isChecked
                val (desde, hasta) = rango(dia, inicio, fin)
                val ahora = System.currentTimeMillis()
                if (!b.tilLabor.exigir(!esLabor || labor.isNotBlank(), R.string.planilla_falta_labor)) return@setOnClickListener
                if (!b.tilInicio.exigir(desde <= ahora, R.string.planilla_hora_futura)) return@setOnClickListener
                if (!b.tilFin.exigir(enCurso || fin != inicio, R.string.planilla_horas_iguales)) return@setOnClickListener
                if (!b.tilFin.exigir(enCurso || hasta <= ahora + 60_000, R.string.planilla_hora_futura)) return@setOnClickListener
                if (!b.tilCuadrilla.exigir(b.actCuadrilla.texto().isBlank() || cuadrilla != null, R.string.planilla_elige_cuadrilla)) return@setOnClickListener
                val ir = b.etTrasladoIr.texto().ifBlank { "0" }.toInt()
                val volver = b.etTrasladoVolver.texto().ifBlank { "0" }.toInt()
                listOf(b.tilTrasladoIr to ir, b.tilTrasladoVolver to volver).firstOrNull { it.second > parametros.trasladoMaximo }?.let { (til, _) ->
                    til.error = "Máximo ${parametros.trasladoMaximo} minutos."
                    return@setOnClickListener
                }
                guardarYCerrar(boton) {
                    val base = t ?: TramoEntity(
                        id = JornadaRepository.nuevoIdLabor(yo.uid), uid = yo.uid, dia = dia.toString(),
                        inicio = desde, fin = null, tipo = TipoTramo.LABOR.name, labor = labor
                    )
                    val nuevo = base.copy(
                        inicio = desde, fin = if (enCurso) null else hasta, labor = if (esLabor) labor else base.labor,
                        ordenSap = b.etOrden.texto().ifBlank { null }, detalle = b.etDetalle.texto().ifBlank { null },
                        lugar = if (esLabor) b.etLugar.texto().ifBlank { null } else base.lugar,
                        participantesJson = if (esLabor) TecnicosSerializer.toJson(listOf(yo.comoTecnico()) + equipo.lista)
                        else base.participantesJson,
                        trasladoAntes = ir.takeIf { it > 0 }, trasladoDespues = volver.takeIf { it > 0 }
                    ).let {
                        // Agregar solo el traslado no la desconecta del caso: seguirá recibiendo sus cambios.
                        val igual = t != null && !esLabor && it.copy(trasladoAntes = t.trasladoAntes, trasladoDespues = t.trasladoDespues) == t
                        if (igual) it else it.copy(editado = true)
                    }
                    repo.guardarTramo(nuevo)
                    cuadrilla?.let { c ->
                        repo.invitarCuadrilla(
                            TipoTramo.LABOR, nuevo.id, nuevo.labor, nuevo.lugar, c.placa, nuevo.inicio, nuevo.fin
                        )
                    }
                    if (enCurso) AvisoLaborEnCurso.mostrar(requireContext(), nuevo)
                    else if (t?.fin == null && t != null) AvisoLaborEnCurso.quitar(requireContext())
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(INICIO, inicio)
        outState.putInt(FIN, fin)
    }

    private fun confirmarEliminar(boton: View, t: TramoEntity) {
        val minutos = ((t.fin ?: t.inicio) - t.inicio) / CalculoJornada.MINUTO
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.planilla_eliminar)
            .setMessage(getString(R.string.planilla_eliminar_mensaje, t.labor, duracionTexto(minutos.toInt())))
            .setNegativeButton(R.string.planilla_conservar, null)
            .setPositiveButton(R.string.planilla_quitar_si) { _, _ ->
                guardarYCerrar(boton) {
                    repo.eliminarTramo(t)
                    if (t.fin == null) AvisoLaborEnCurso.quitar(requireContext())
                }
            }.show()
    }

    private fun dictar() {
        try {
            dictado.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CR")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.planilla_detalle))
            )
        } catch (_: ActivityNotFoundException) {
            avisar(getString(R.string.planilla_sin_dictado))
        }
    }

    companion object {
        private const val DIA = "dia"
        private const val ID = "id"
        private const val INICIO = "inicio"
        private const val FIN = "fin"

        fun nueva(dia: LocalDate, inicio: Long?, fin: Long?) = TramoSheet().apply {
            arguments = bundleOf(DIA to dia.toString(), INICIO to (inicio?.minutoDelDia() ?: -1), FIN to (fin?.minutoDelDia() ?: -1))
        }

        fun editar(dia: LocalDate, id: String) = TramoSheet().apply { arguments = bundleOf(DIA to dia.toString(), ID to id) }
    }
}
