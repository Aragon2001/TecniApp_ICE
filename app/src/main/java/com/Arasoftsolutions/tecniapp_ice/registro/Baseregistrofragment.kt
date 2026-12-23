package com.Arasoftsolutions.tecniapp_ice.registro

import android.animation.ObjectAnimator
import android.view.animation.DecelerateInterpolator
import android.widget.ProgressBar
import androidx.fragment.app.Fragment
import com.Arasoftsolutions.tecniapp_ice.ui.modal.LoadingDialogFragment

/**
 * Clase base para todos los pasos del registro.
 *
 * Centraliza:
 *  - animateProgress(): anima la barra de progreso al valor destino.
 *  - isFragmentAlive(): guarda de ciclo de vida para callbacks asíncronos.
 *  - showLoading()/hideLoading(): diálogo de carga con barra indeterminada.
 */
abstract class BaseRegistroFragment : Fragment() {

    private var loadingDialog: LoadingDialogFragment? = null

    /**
     * Anima la ProgressBar desde su valor actual hasta [targetProgress] en 400 ms.
     * Llamar desde onResume() de cada paso.
     *
     * Ojo: esta barra indica *en qué paso del wizard* está el usuario (25/50/75/100%),
     * no si hay una operación de red en curso. Para eso está showLoading().
     */
    protected fun animateProgress(bar: ProgressBar, targetProgress: Int) {
        ObjectAnimator.ofInt(bar, "progress", bar.progress, targetProgress).apply {
            duration = 400L
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    /**
     * FIX: guarda de ciclo de vida.
     * Usar al inicio de cualquier callback asíncrono (addOnSuccessListener,
     * addOnFailureListener, coroutine) antes de acceder a la UI o a
     * requireContext()/requireActivity().
     *
     * Ejemplo:
     *   .addOnSuccessListener {
     *       if (!isFragmentAlive()) return@addOnSuccessListener
     *       Toast.makeText(requireContext(), "OK", Toast.LENGTH_SHORT).show()
     *   }
     */
    protected fun isFragmentAlive(): Boolean = isAdded && !isDetached && context != null

    /**
     * Muestra el diálogo de carga bloqueante, o actualiza su mensaje si ya está visible.
     * Seguro de llamar desde cualquier callback: no hace nada si el fragmento ya murió.
     */
    protected fun showLoading(message: String) {
        if (!isFragmentAlive()) return
        val fm = childFragmentManager
        if (fm.isStateSaved) return

        val existing = loadingDialog
            ?: fm.findFragmentByTag(LoadingDialogFragment.TAG) as? LoadingDialogFragment
        if (existing != null) {
            loadingDialog = existing
            existing.setMessage(message)
            return
        }
        loadingDialog = LoadingDialogFragment.newInstance(message).also {
            it.show(fm, LoadingDialogFragment.TAG)
        }
    }

    /** Cierra el diálogo de carga si está visible. Idempotente. */
    protected fun hideLoading() {
        val dialog = loadingDialog ?: runCatching {
            childFragmentManager.findFragmentByTag(LoadingDialogFragment.TAG) as? LoadingDialogFragment
        }.getOrNull()
        loadingDialog = null
        runCatching { dialog?.dismissAllowingStateLoss() }
    }

    override fun onDestroyView() {
        hideLoading()
        super.onDestroyView()
    }
}
