package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.annotation.LayoutRes
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.common.vibrarAlGuardar
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Formularios de planilla: se abren completos y guardan una sola vez aunque se toque dos veces. */
abstract class HojaPlanilla(@param:LayoutRes private val layout: Int) : BottomSheetDialogFragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(layout, container, false)

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    protected fun lanzar(bloque: suspend () -> Unit) =
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { bloque() }

    /** Ejecuta [accion] y cierra; si falla, explica por qué y deja el formulario como estaba. */
    protected fun guardarYCerrar(boton: View, accion: suspend () -> Unit) {
        boton.isEnabled = false
        lanzar {
            try {
                accion()
                boton.vibrarAlGuardar()
                dismissAllowingStateLoss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                boton.isEnabled = true
                avisar(
                    if (e is IllegalStateException || e is IllegalArgumentException) e.message.orEmpty()
                    else getString(com.Arasoftsolutions.tecniapp_ice.R.string.planilla_error_guardar)
                )
                if (e !is IllegalStateException && e !is IllegalArgumentException) ErrorReporter.registrar("planilla", e)
            }
        }
    }

    protected fun avisar(texto: String) {
        // Sobre el contenedor del diálogo: dentro del formulario quedaría fuera de la vista.
        val ancla = dialog?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet) ?: view ?: return
        Snackbar.make(ancla, texto, Snackbar.LENGTH_LONG).show()
    }

    protected fun EditText.texto(): String = text?.toString()?.trim().orEmpty()

    protected fun TextInputLayout.exigir(condicion: Boolean, mensaje: Int): Boolean {
        error = if (condicion) null else getString(mensaje)
        if (!condicion) requestChildFocus(this, this)
        return condicion
    }
}
