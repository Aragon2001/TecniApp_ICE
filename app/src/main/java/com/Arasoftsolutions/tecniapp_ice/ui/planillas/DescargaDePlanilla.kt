package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.ActivityNotFoundException
import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Genera el archivo, lo deja en Descargas y pregunta si abrirlo o compartirlo. */
internal fun Fragment.descargarPlanilla(boton: View, excel: Boolean, documentos: suspend () -> List<DocumentoPlanilla>) {
    val app = requireContext().applicationContext
    boton.isEnabled = false
    viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
        try {
            val lista = documentos()
            if (lista.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.planilla_nada_que_exportar)
                    .setPositiveButton(android.R.string.ok, null).show()
                return@launch
            }
            val tipo = if (excel) DescargaPlanilla.EXCEL else DescargaPlanilla.PDF
            val base = if (lista.size == 1) lista[0].nombreArchivo else "planillas_equipo_${lista[0].periodo.paraBuscar().replace(' ', '_')}"
            val nombre = base + if (excel) ".xlsx" else ".pdf"
            val uri = withContext(Dispatchers.IO) {
                DescargaPlanilla.guardar(app, nombre, tipo) { salida ->
                    if (excel) PlanillaExcel.escribir(lista, salida) else PlanillaPdf.escribir(app, lista, salida)
                }
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.planilla_guardado_titulo)
                .setMessage(getString(R.string.planilla_guardado_en, nombre))
                .setNegativeButton(R.string.planilla_compartir) { _, _ -> startActivity(DescargaPlanilla.compartir(uri, tipo)) }
                .setPositiveButton(R.string.planilla_abrir) { _, _ ->
                    try {
                        startActivity(DescargaPlanilla.abrir(uri, tipo))
                    } catch (_: ActivityNotFoundException) {
                        startActivity(DescargaPlanilla.compartir(uri, tipo))
                    }
                }.show()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("exportar planilla", e)
            MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.planilla_error_exportar)
                .setPositiveButton(android.R.string.ok, null).show()
        } finally {
            boton.isEnabled = true
        }
    }
}
