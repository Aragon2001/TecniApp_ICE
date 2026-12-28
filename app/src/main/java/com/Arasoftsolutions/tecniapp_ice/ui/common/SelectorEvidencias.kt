package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/** Agrega una foto o un PDF. Se crea junto con el fragmento: Android exige registrar antes lo que se va a abrir. */
class SelectorEvidencias(private val fragment: Fragment, private val conPdf: Boolean = true, private val alAgregar: (uri: String, fuente: String) -> Unit) {
    private var camara: Uri? = null

    init {
        // Conserva la foto en curso si Android cierra la app con la cámara abierta.
        fragment.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                val registro = fragment.savedStateRegistry
                camara = registro.consumeRestoredStateForKey(CLAVE)?.getString(CLAVE)?.let(Uri::parse)
                registro.registerSavedStateProvider(CLAVE) { Bundle().apply { putString(CLAVE, camara?.toString()) } }
            }
        })
    }

    private val tomar = fragment.registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) camara?.let { guardar(it, "camara") }
        camara = null
    }
    private val galeria = fragment.registerForActivityResult(ActivityResultContracts.GetContent()) { it?.let { u -> guardar(u, "galeria") } }

    private fun guardar(origen: Uri, fuente: String) {
        val contexto = fragment.requireContext().applicationContext
        fragment.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            try { alAgregar(EvidenciaStore.guardar(contexto, origen), fuente) } catch (e: IllegalStateException) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                avisar(e.message.orEmpty())
            }
        }
    }

    fun abrir() {
        val opciones = listOf("Tomar foto", "Elegir de la galería") + if (conPdf) listOf("Adjuntar un PDF") else emptyList()
        MaterialAlertDialogBuilder(fragment.requireContext()).setTitle("Agregar evidencia").setItems(opciones.toTypedArray()) { _, i ->
            runCatching {
                when (i) {
                    0 -> tomar.launch(EvidenciaStore.paraCamara(fragment.requireContext()).also { camara = it })
                    1 -> galeria.launch("image/*")
                    else -> galeria.launch("application/pdf")
                }
            }.onFailure { avisar(if (i == 0) "No se pudo abrir la cámara." else "No se pudo abrir la lista de archivos.") }
        }.show()
    }

    private fun avisar(texto: String) { fragment.view?.let { Snackbar.make(it, texto, Snackbar.LENGTH_LONG).show() } }

    private companion object { const val CLAVE = "evidencia_camara" }
}
