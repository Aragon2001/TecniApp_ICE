package com.Arasoftsolutions.tecniapp_ice.ui.modal

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import androidx.fragment.app.DialogFragment
import com.Arasoftsolutions.tecniapp_ice.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView

/**
 * Diálogo de carga bloqueante con barra indeterminada (A15.1 / A15.2).
 *
 * Se usa para operaciones de duración desconocida donde no hay pasos que contar
 * (Cloud Functions, lecturas puntuales de RTDB, creación de cuenta). Para la
 * sincronización de catálogos, que sí reporta progreso, usar [SyncDialogFragment].
 *
 * No es cancelable: mientras está visible el usuario no puede reintentar la misma
 * operación tocando el botón otra vez.
 */
class LoadingDialogFragment : DialogFragment() {

    private var tvMessage: MaterialTextView? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        isCancelable = false
        val view = LayoutInflater.from(requireContext())
            .inflate(R.layout.dialog_loading, null, false)
        tvMessage = view.findViewById<MaterialTextView>(R.id.tvLoadingMessage).apply {
            text = arguments?.getString(ARG_MESSAGE).orEmpty()
        }
        return MaterialAlertDialogBuilder(requireContext())
            .setView(view)
            .setCancelable(false)
            .create()
    }

    override fun onDestroyView() {
        tvMessage = null
        super.onDestroyView()
    }

    /** Cambia el mensaje sin recrear el diálogo (p. ej. "Cargando catálogos…" → "Creando tu cuenta…"). */
    fun setMessage(message: String) {
        arguments = (arguments ?: Bundle()).apply { putString(ARG_MESSAGE, message) }
        tvMessage?.text = message
    }

    companion object {
        const val TAG = "loading_dialog"
        private const val ARG_MESSAGE = "message"

        fun newInstance(message: String): LoadingDialogFragment =
            LoadingDialogFragment().apply {
                arguments = Bundle().apply { putString(ARG_MESSAGE, message) }
            }
    }
}
