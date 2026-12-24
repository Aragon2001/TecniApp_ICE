package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.text.InputType
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioItemEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetColaboracionBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoColaboracion
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Formulario que recibe la cuadrilla invitada para completar su parte de un trabajo compartido. */
class ColaboracionSheet : HojaPlanilla(R.layout.sheet_colaboracion) {

    private var inicio = 0
    private var fin = 0
    private val materiales = LinkedHashMap<String, MaterialUso>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetColaboracionBinding.bind(view)
        val repo = JornadaRepository.getInstance(requireContext())
        val equipo = SelectorTecnicos(b.chipsTecnicos, b.actTecnico)
        lanzar {
            val yo = repo.trabajador() ?: return@lanzar dismissAllowingStateLoss()
            val c = repo.colaboracion(requireArguments().getString("id").orEmpty())
            if (c == null || c.estado != EstadoColaboracion.PENDIENTE.name) return@lanzar dismissAllowingStateLoss()
            val p: ParametrosJornada = repo.parametros()
            val dia = c.inicio.diaCr()
            inicio = savedInstanceState?.getInt("inicio") ?: c.inicio.minutoDelDia()
            fin = savedInstanceState?.getInt("fin") ?: c.fin?.minutoDelDia() ?: ahoraMinuto()

            fun pintarHoras() {
                b.etInicio.setText(horaTexto(inicio))
                b.etFin.setText(horaTexto(fin))
                val (a, z) = rango(dia, inicio, fin)
                b.tvHoras.text = CalculoJornada.clasificar(listOf(Intervalo(a, z, true)), p).resumen()
            }
            b.tvCaso.text = listOfNotNull(c.titulo, c.lugar).filter { it.isNotBlank() }.joinToString(" · ")
            b.tvCasoDatos.text = getString(
                R.string.planilla_colab_origen, c.placaOrigen, c.origenNombre, dia.larga(),
                c.inicio.hora(), c.fin?.hora() ?: getString(R.string.planilla_en_curso)
            )
            b.bloqueKm.isVisible = c.pideKm
            b.bloqueMateriales.isVisible = c.pideMateriales
            b.etInicio.setOnClickListener { elegirHora(inicio, getString(R.string.planilla_hora_inicio)) { inicio = it; pintarHoras() } }
            b.etFin.setOnClickListener { elegirHora(fin, getString(R.string.planilla_hora_fin)) { fin = it; pintarHoras() } }
            pintarHoras()

            equipo.agregar(yo.comoTecnico())
            equipo.preparar(repo.tecnicos())
            val inventario = if (c.pideMateriales) repo.materialesDelVehiculo(yo.placa).filter { it.cantidadDisponible > 0 } else emptyList()
            b.tilMaterial.isEnabled = inventario.isNotEmpty()
            if (inventario.isEmpty()) b.tilMaterial.helperText = getString(R.string.planilla_sin_inventario)
            b.actMaterial.buscarEn(inventario, { "${it.descripcionMaterial} · ${it.codigoMaterial}" }) {
                b.actMaterial.setText("", false)
                pedirCantidad(b, it)
            }

            b.btnGuardar.setOnClickListener { boton ->
                val (desde, hasta) = rango(dia, inicio, fin)
                val kmInicio = b.etKmInicio.texto().toDoubleOrNull()
                val kmFin = b.etKmFin.texto().toDoubleOrNull()
                if (!b.tilFin.exigir(fin != inicio, R.string.planilla_horas_iguales)) return@setOnClickListener
                if (!b.tilFin.exigir(hasta <= System.currentTimeMillis() + 60_000, R.string.planilla_hora_futura)) return@setOnClickListener
                if (!b.tilKmInicio.exigir(!c.pideKm || kmInicio != null, R.string.planilla_falta_km)) return@setOnClickListener
                if (!b.tilKmFin.exigir(!c.pideKm || (kmFin != null && kmFin >= (kmInicio ?: 0.0)), R.string.planilla_km_menor)) return@setOnClickListener
                if (!b.tilTecnico.exigir(equipo.lista.isNotEmpty(), R.string.planilla_falta_tecnico)) return@setOnClickListener
                guardarYCerrar(boton) {
                    repo.responderColaboracion(c.id, desde, hasta, kmInicio, kmFin, equipo.lista, materiales.values.toList(), b.etDetalle.texto())
                }
            }
            b.btnRechazar.setOnClickListener { boton ->
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.planilla_colab_rechazar)
                    .setMessage(getString(R.string.planilla_colab_rechazar_mensaje, c.placaOrigen))
                    .setNegativeButton(R.string.planilla_volver, null)
                    .setPositiveButton(R.string.planilla_no_participamos) { _, _ -> guardarYCerrar(boton) { repo.rechazarColaboracion(c.id) } }
                    .show()
            }
        }
    }

    private fun pedirCantidad(b: SheetColaboracionBinding, m: InventarioItemEntity) {
        val (vista, campo) = campoDeDialogo(
            getString(R.string.planilla_cantidad_de, m.cantidadDisponible.toInt()), InputType.TYPE_CLASS_NUMBER, "1"
        )
        MaterialAlertDialogBuilder(requireContext()).setTitle(m.descripcionMaterial).setView(vista)
            .setNegativeButton(R.string.planilla_volver, null)
            .setPositiveButton(R.string.planilla_agregar_material) { _, _ ->
                val cantidad = campo.texto().toIntOrNull() ?: 0
                if (cantidad !in 1..m.cantidadDisponible.toInt()) {
                    avisar(getString(R.string.planilla_cantidad_invalida))
                    return@setPositiveButton
                }
                if (materiales.containsKey(m.codigoMaterial)) return@setPositiveButton
                materiales[m.codigoMaterial] = MaterialUso(m.codigoMaterial, m.descripcionMaterial, cantidad)
                b.chipsMateriales.addView(fichaQuitable(b.chipsMateriales, "$cantidad × ${m.descripcionMaterial}") { materiales.remove(m.codigoMaterial) })
            }.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("inicio", inicio)
        outState.putInt("fin", fin)
    }

    companion object {
        fun nueva(id: String) = ColaboracionSheet().apply { arguments = bundleOf("id" to id) }
    }
}
