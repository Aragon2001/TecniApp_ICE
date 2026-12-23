package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.DefaultLifecycleObserver
import android.os.Bundle
import com.Arasoftsolutions.tecniapp_ice.ui.common.EvidenciaStore
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.Arasoftsolutions.tecniapp_ice.R
import com.bumptech.glide.Glide
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

data class EvidenciaProgramacion(val uri: String, val esPdf: Boolean)

/**
 * Selector de evidencia foto/PDF reutilizable para programaciones (creación del
 * supervisor y atención del técnico). Mismo patrón que las evidencias de averías
 * (AveriaDetalleBottomSheet): cámara vía FileProvider + galería, más documentos PDF
 * vía OpenDocument.
 *
 * IMPORTANTE: debe instanciarse como field initializer del Fragment (antes de onCreate),
 * porque registra ActivityResultLaunchers.
 */
class ProgramacionEvidenciasPicker(
    private val fragment: Fragment,
    private val onAgregada: (EvidenciaProgramacion) -> Unit
) {
    private var pendingCameraUri: Uri? = null

    init {
        // Conserva la foto en curso si Android cierra la app con la cámara abierta.
        fragment.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                val registro = fragment.savedStateRegistry
                pendingCameraUri = registro.consumeRestoredStateForKey(STATE_KEY)
                    ?.getString(STATE_KEY)?.let(Uri::parse)
                registro.registerSavedStateProvider(STATE_KEY) {
                    Bundle().apply { putString(STATE_KEY, pendingCameraUri?.toString()) }
                }
            }
        })
    }

    private val camaraLauncher: ActivityResultLauncher<Uri> =
        fragment.registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            if (ok) pendingCameraUri?.let { onAgregada(EvidenciaProgramacion(it.toString(), esPdf = false)) }
            pendingCameraUri = null
        }

    private val galeriaLauncher: ActivityResultLauncher<String> =
        fragment.registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri ?: return@registerForActivityResult
            val contexto = fragment.requireContext().applicationContext
            fragment.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                val copia = EvidenciaStore.copiar(contexto, uri, "programacion")
                onAgregada(EvidenciaProgramacion(copia.toString(), esPdf = false))
            }
        }

    private val documentoLauncher: ActivityResultLauncher<Array<String>> =
        fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@registerForActivityResult
            val resolver = fragment.requireContext().contentResolver
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val esPdf = resolver.getType(uri) == "application/pdf" ||
                uri.toString().endsWith(".pdf", ignoreCase = true)
            onAgregada(EvidenciaProgramacion(uri.toString(), esPdf))
        }

    fun abrirSelector() {
        val opciones = arrayOf("Tomar foto", "Elegir de galería", "Adjuntar foto o PDF")
        MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle("Agregar evidencia")
            .setItems(opciones) { _, which ->
                when (which) {
                    0 -> abrirCamara()
                    1 -> abrirGaleria()
                    2 -> abrirDocumento()
                }
            }
            .show()
    }

    private fun abrirCamara() {
        val context = fragment.requireContext()
        val uri = EvidenciaStore.nueva(context, "programacion")
        pendingCameraUri = uri
        runCatching { camaraLauncher.launch(uri) }
            .onFailure {
                pendingCameraUri = null
                fragment.view?.let { v -> Snackbar.make(v, "No se pudo abrir la cámara", Snackbar.LENGTH_SHORT).show() }
            }
    }

    private fun abrirGaleria() {
        runCatching { galeriaLauncher.launch("image/*") }
            .onFailure {
                fragment.view?.let { v -> Snackbar.make(v, "No se pudo abrir la galería", Snackbar.LENGTH_SHORT).show() }
            }
    }

    private fun abrirDocumento() {
        runCatching { documentoLauncher.launch(arrayOf("image/*", "application/pdf")) }
            .onFailure {
                fragment.view?.let { v -> Snackbar.make(v, "No se pudo abrir el selector de archivos", Snackbar.LENGTH_SHORT).show() }
            }
    }
}

private const val STATE_KEY = "evidencia_camera_uri"

/** Render de miniaturas de evidencia (mismo patrón visual que averías). */
object ProgramacionEvidenciasUi {

    fun render(
        fragment: Fragment,
        container: LinearLayout,
        evidencias: List<EvidenciaProgramacion>,
        editable: Boolean,
        onRemove: (EvidenciaProgramacion) -> Unit
    ) {
        container.removeAllViews()
        val density = container.resources.displayMetrics.density
        evidencias.forEachIndexed { index, evidencia ->
            val card = MaterialCardView(container.context).apply {
                radius = 20f
                layoutParams = LinearLayout.LayoutParams(
                    (96 * density).toInt(),
                    (96 * density).toInt()
                ).apply { rightMargin = (8 * density).toInt() }
            }
            val image = ImageView(container.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                contentDescription = "Evidencia ${index + 1}"
            }
            if (evidencia.esPdf) {
                image.scaleType = ImageView.ScaleType.CENTER_INSIDE
                image.setImageResource(R.drawable.ic_pdf)
            } else {
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                Glide.with(fragment).load(Uri.parse(evidencia.uri)).into(image)
            }
            card.addView(image)
            card.setOnClickListener {
                if (!editable) {
                    abrirVista(fragment, evidencia)
                    return@setOnClickListener
                }
                val opciones = arrayOf("Ver", "Eliminar")
                MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle("Evidencia")
                    .setItems(opciones) { _, which ->
                        when (which) {
                            0 -> abrirVista(fragment, evidencia)
                            1 -> onRemove(evidencia)
                        }
                    }
                    .show()
            }
            container.addView(card)
        }
    }

    private fun abrirVista(fragment: Fragment, evidencia: EvidenciaProgramacion) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(evidencia.uri), if (evidencia.esPdf) "application/pdf" else "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { fragment.startActivity(intent) }
    }
}
