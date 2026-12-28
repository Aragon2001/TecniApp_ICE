package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.Context
import android.util.AttributeSet
import androidx.core.widget.NestedScrollView

/** Crece con lo que lleva dentro, hasta un tercio de la pantalla: el mapa siempre se sigue viendo. */
class ScrollCorto @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : NestedScrollView(context, attrs) {
    override fun onMeasure(ancho: Int, alto: Int) {
        val tope = resources.displayMetrics.heightPixels / 3
        val hay = if (MeasureSpec.getMode(alto) == MeasureSpec.UNSPECIFIED) tope else minOf(tope, MeasureSpec.getSize(alto))
        super.onMeasure(ancho, MeasureSpec.makeMeasureSpec(hay, MeasureSpec.AT_MOST))
    }
}
