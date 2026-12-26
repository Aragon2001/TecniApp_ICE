package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import kotlinx.coroutines.CancellationException
import androidx.core.view.isVisible
import android.widget.Button
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.DialogInvitarCuadrillaBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemColaboracionBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.ColaboracionEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.Cuadrilla
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoColaboracion
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialesSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** Cuadrillas que colaboraron en un caso: sirve en averías, luminarias o cualquier otro trabajo. */
class ColaboracionesDeCaso(
    private val pantalla: Fragment,
    private val tipo: TipoTramo,
    private val referencia: String
) {
    private val repo = JornadaRepository.getInstance(pantalla.requireContext())

    fun mostrarEn(contenedor: ViewGroup) {
        val dueno = pantalla.viewLifecycleOwner
        dueno.lifecycleScope.launch(ErrorReporter.handler) {
            dueno.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repo.observarColaboraciones(referencia).collect { lista ->
                    contenedor.removeAllViews()
                    lista.forEach { c ->
                        val f = ItemColaboracionBinding.inflate(LayoutInflater.from(contenedor.context), contenedor, true)
                        f.tvCuadrilla.text = pantalla.getString(R.string.planilla_cuadrilla_placa, c.placaDestino)
                        f.tvCuadrillaDatos.text = datos(c)
                        f.btnCancelar.isVisible = c.estado == EstadoColaboracion.PENDIENTE.name
                        f.btnCancelar.setOnClickListener { boton ->
                            boton.isEnabled = false
                            dueno.lifecycleScope.launch(ErrorReporter.handler) { repo.cancelarColaboracion(c.id) }
                        }
                    }
                }
            }
        }
    }

    private fun datos(c: ColaboracionEntity): String = when (c.estado) {
        EstadoColaboracion.PENDIENTE.name -> pantalla.getString(if (c.pendiente) R.string.planilla_colab_por_enviar else R.string.planilla_colab_esperando)
        EstadoColaboracion.RECHAZADA.name -> pantalla.getString(R.string.planilla_colab_rechazada)
        else -> listOfNotNull(
            c.respInicio?.let { a -> c.respFin?.let { z -> "${a.hora()} a ${z.hora()}" } },
            TecnicosSerializer.fromJson(c.respTecnicosJson).joinToString { it.nombre },
            c.respKmInicio?.let { a -> c.respKmFin?.let { z -> "%.0f km".format(ES_CR, z - a) } },
            MaterialesSerializer.fromJson(c.respMaterialesJson).joinToString { "${it.cantidad} × ${it.descripcion}" }.ifEmpty { pantalla.getString(R.string.planilla_colab_sin_materiales) },
            c.respDetalle
        ).filter { it.isNotBlank() }.joinToString("\n")
    }

    /** [inicio] y [fin] son las horas del trabajo; sin hora inicial todavía no hay nada que compartir. */
    fun invitar(titulo: String, lugar: String?, inicio: Long?, fin: Long?) {
        if (inicio == null) {
            avisar(pantalla.getString(R.string.planilla_colab_sin_inicio))
            return
        }
        pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val cuadrillas = repo.cuadrillas()
            val b = DialogInvitarCuadrillaBinding.inflate(pantalla.layoutInflater)
            var elegida: Cuadrilla? = null
            b.actCuadrilla.buscarEn(cuadrillas, { it.texto }) { elegida = it }
            val dialogo = MaterialAlertDialogBuilder(pantalla.requireContext())
                .setTitle(R.string.planilla_otra_cuadrilla)
                .setView(b.root)
                .setNegativeButton(R.string.planilla_volver, null)
                .setPositiveButton(R.string.planilla_enviar_solicitud, null)
                .show()
            // A mano para que un dato incompleto no cierre el diálogo.
            dialogo.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val c = elegida?.takeIf { it.texto == b.actCuadrilla.text.toString() }
                if (c == null) {
                    b.tilCuadrilla.error = pantalla.getString(R.string.planilla_elige_cuadrilla)
                    return@setOnClickListener
                }
                val enviar = it as Button
                fun ocupado(si: Boolean) {
                    enviar.isEnabled = !si
                    enviar.setText(if (si) R.string.planilla_enviando else R.string.planilla_enviar_solicitud)
                    b.actCuadrilla.isEnabled = !si
                }
                ocupado(true)
                pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                    try {
                        val resultado = repo.invitarCuadrilla(tipo, referencia, titulo, lugar, c.placa, inicio, fin)
                        dialogo.dismiss()
                        avisar(resultado)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ErrorReporter.registrar("solicitud", e)
                        ocupado(false)
                        b.tilCuadrilla.error = if (e is IllegalStateException || e is IllegalArgumentException) e.message else pantalla.getString(R.string.planilla_colab_fallo)
                    }
                }
            }
        }
    }

    private fun avisar(texto: String) {
        MaterialAlertDialogBuilder(pantalla.requireContext()).setMessage(texto).setPositiveButton(android.R.string.ok, null).show()
    }
}
