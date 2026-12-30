package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.formatos.Diseno
import com.Arasoftsolutions.tecniapp_ice.formatos.FormatoExcel
import com.Arasoftsolutions.tecniapp_ice.formatos.FormatoPdf
import com.Arasoftsolutions.tecniapp_ice.formatos.Hojas
import com.Arasoftsolutions.tecniapp_ice.formatos.OficialExcel
import com.Arasoftsolutions.tecniapp_ice.formatos.OficialPdf
import com.Arasoftsolutions.tecniapp_ice.formatos.Plantillas
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

/** Un archivo por generar. */
internal class Descarga(val nombre: String, val tipo: String, val escribir: (OutputStream) -> Unit)

internal fun descargaDePlanillas(app: Context, lista: List<DocumentoPlanilla>, excel: Boolean): Descarga {
    val base = if (lista.size == 1) lista[0].nombreArchivo else Documentos.nombre("Planillas del equipo", lista[0].periodo)
    return if (excel) Descarga("$base.xlsx", DescargaPlanilla.EXCEL) { PlanillaExcel.escribir(lista, it) }
    else Descarga("$base.pdf", DescargaPlanilla.PDF) { PlanillaPdf.escribir(app, lista, it) }
}

/** Los formatos oficiales, en PDF o en Excel, con el diseño que eligió la persona: la hoja del ICE tal cual o la de TecniApp. */
internal fun Fragment.descargarFormatos(boton: View, nombre: String, excel: Boolean, formatos: suspend () -> Hojas) {
    val app = requireContext().applicationContext
    descargar(boton) {
        val h = formatos()
        val oficial = Diseno.de(app) == Diseno.ICE
        if (h.vacia) null
        else if (excel) Descarga("$nombre.xlsx", DescargaPlanilla.EXCEL) { if (oficial) OficialExcel.escribir(Plantillas.leer(app), h.ice(), it) else FormatoExcel.escribir(h.tecniapp(), it) }
        else Descarga("$nombre.pdf", DescargaPlanilla.PDF) { if (oficial) OficialPdf(app).escribir(h.ice(), it) else FormatoPdf(app).escribir(h.tecniapp(), it) }
    }
}

internal fun Fragment.descargarPlanilla(boton: View, excel: Boolean, documentos: suspend () -> List<DocumentoPlanilla>) {
    val app = requireContext().applicationContext
    descargar(boton) { documentos().takeIf { it.isNotEmpty() }?.let { descargaDePlanillas(app, it, excel) } }
}

/** Genera el archivo y lo muestra; desde ahí se descarga, se comparte o se envía. Nulo: no hay nada que exportar. */
internal fun Fragment.descargar(boton: View, alGuardar: suspend (Descarga, Uri) -> Unit = { _, _ -> }, preparar: suspend () -> Descarga?) {
    val app = requireContext().applicationContext
    boton.isEnabled = false
    viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
        try {
            val d = preparar()
            if (d == null) {
                MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.planilla_nada_que_exportar)
                    .setPositiveButton(android.R.string.ok, null).show()
                return@launch
            }
            val archivo = withContext(Dispatchers.IO) { Documentos.crear(app, d.nombre, d.escribir) }
            alGuardar(d, Documentos.uri(app, archivo))
            context?.let { Documentos.ver(it, archivo) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("exportar", e)
            MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.planilla_error_exportar)
                .setPositiveButton(android.R.string.ok, null).show()
        } finally {
            boton.isEnabled = true
        }
    }
}

/** Sin una app que lo abra, ofrece compartirlo. */
internal fun Fragment.abrirArchivo(uri: Uri, tipo: String) = try {
    Documentos.deUri(requireContext(), uri)?.let { Documentos.ver(requireContext(), it) } ?: startActivity(DescargaPlanilla.abrir(uri, tipo))
} catch (_: ActivityNotFoundException) {
    startActivity(DescargaPlanilla.compartir(uri, tipo))
}
