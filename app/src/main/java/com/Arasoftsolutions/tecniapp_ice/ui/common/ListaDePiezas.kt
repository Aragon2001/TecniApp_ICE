package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

private object Arriba

/**
 * Lista larga cuyos renglones se arman con las piezas de `Piezas.kt`. [arriba] va antes del primero y es siempre la
 * misma vista: no se pierde lo que se está escribiendo en ella.
 */
class ListaDePiezas<T : Any>(private val arriba: LinearLayout, clave: (T) -> Any, private val pintar: LinearLayout.(T) -> Unit) : ListAdapter<Any, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Any>() {
    @Suppress("UNCHECKED_CAST")
    override fun areItemsTheSame(a: Any, b: Any) = if (a === Arriba || b === Arriba) a === b else clave(a as T) == clave(b as T)
    @SuppressLint("DiffUtilEquals")
    override fun areContentsTheSame(a: Any, b: Any) = a == b
}) {
    init { poner(emptyList()) }

    fun poner(filas: List<T>) = submitList(listOf<Any>(Arriba) + filas)

    override fun getItemViewType(position: Int) = if (position == 0) 0 else 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val vista = if (viewType == 0) arriba.also { (it.parent as? ViewGroup)?.removeView(it) } else LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL }
        vista.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return object : RecyclerView.ViewHolder(vista) {}.apply { if (viewType == 0) setIsRecyclable(false) }
    }
    @Suppress("UNCHECKED_CAST")
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (position > 0) (holder.itemView as LinearLayout).run { removeAllViews(); pintar(getItem(position) as T) }
    }
}
