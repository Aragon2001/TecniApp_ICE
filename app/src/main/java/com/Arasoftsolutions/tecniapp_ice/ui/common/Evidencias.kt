package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/** Fotos y documentos en miniatura. Tocar una la abre dentro de la app; [alQuitar] nulo es solo para verlas. */
fun LinearLayout.evidencias(fragment: Fragment, uris: List<String>, alQuitar: ((String) -> Unit)? = null) {
    removeAllViews()
    fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    uris.forEachIndexed { i, uri ->
        val pdf = EvidenciaStore.esPdf(uri)
        val nombre = "${if (pdf) "Documento" else "Foto"} ${i + 1}"
        val imagen = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(if (pdf) R.drawable.ic_pdf else R.drawable.ic_camera)
            setPadding(dp(28), dp(28), dp(28), dp(28))
        }
        val caja = FrameLayout(context).apply { addView(imagen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
        alQuitar?.let { quitar ->
            caja.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonFilledTonalStyle).apply {
                setIconResource(R.drawable.ic_close_sheet)
                iconSize = dp(18)
                contentDescription = context.getString(R.string.planilla_quitar, nombre)
                setOnClickListener { EvidenciaStore.olvidar(context, uri); quitar(uri) }
            }, FrameLayout.LayoutParams(dp(44), dp(44), android.view.Gravity.TOP or android.view.Gravity.END))
        }
        val tarjeta = MaterialCardView(context).apply {
            radius = dp(12).toFloat()
            strokeWidth = 0
            contentDescription = "Ver ${nombre.lowercase()}"
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.state_info))
            addView(caja)
        }
        addView(tarjeta, LinearLayout.LayoutParams(dp(112), dp(112)).apply { marginEnd = dp(8) })
        val quien = fragment.viewLifecycleOwner.lifecycleScope
        if (!pdf) quien.launch(ErrorReporter.handler) {
            val f = EvidenciaStore.archivoDe(context, uri) ?: return@launch
            imagen.setPadding(0, 0, 0, 0)
            imagen.scaleType = ImageView.ScaleType.CENTER_CROP
            Glide.with(fragment).load(f).into(imagen)
        }
        tarjeta.setOnClickListener {
            quien.launch(ErrorReporter.handler) {
                val f = EvidenciaStore.archivoDe(context, uri)
                if (f != null) EvidenciaStore.ver(context, uri, f)
                else Snackbar.make(this@evidencias as View, "No se pudo abrir. Está en otro teléfono que aún no la ha subido, o no hay conexión.", Snackbar.LENGTH_LONG).show()
            }
        }
    }
}
