package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.AnimationUtils
import androidx.recyclerview.widget.RecyclerView
import com.Arasoftsolutions.tecniapp_ice.R

/** Las filas entran escalonadas solo la primera vez que llegan datos. */
fun RecyclerView.animarPrimeraCarga() {
    val origen = adapter ?: return
    layoutAnimation = AnimationUtils.loadLayoutAnimation(context, R.anim.lista_entrada)
    origen.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
            if (itemCount == 0) return
            scheduleLayoutAnimation()
            post { runCatching { origen.unregisterAdapterDataObserver(this) } }
        }
    })
}

/** Vibración corta al guardar: se nota con guantes y sin mirar la pantalla. */
fun View.vibrarAlGuardar() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.VIRTUAL_KEY
    )
}
