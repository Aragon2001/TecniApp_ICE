package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Filter
import java.text.Normalizer
import java.util.Locale

/**
 * Lista de un desplegable con búsqueda por cualquier parte del texto, sin distinguir tildes ni
 * mayúsculas. El filtro de [ArrayAdapter] solo compara el inicio de cada palabra.
 */
class BuscadorAdapter<T : Any>(context: Context, private val todos: List<T>) :
    ArrayAdapter<T>(context, android.R.layout.simple_dropdown_item_1line, todos.toMutableList()) {

    private val textos = todos.map { normalizar(it.toString()) }

    private val filtro = object : Filter() {
        override fun performFiltering(consulta: CharSequence?): FilterResults {
            val palabras = normalizar(consulta?.toString().orEmpty()).split(' ').filter { it.isNotEmpty() }
            val encontrados = todos.filterIndexed { i, _ -> palabras.all { it in textos[i] } }
            return FilterResults().apply {
                values = encontrados
                count = encontrados.size
            }
        }

        override fun publishResults(consulta: CharSequence?, resultado: FilterResults) {
            setNotifyOnChange(false)
            clear()
            @Suppress("UNCHECKED_CAST")
            addAll(resultado.values as? List<T> ?: todos)
            notifyDataSetChanged()
        }
    }

    override fun getFilter(): Filter = filtro

    private companion object {
        val TILDES = Regex("\\p{Mn}+")
        fun normalizar(texto: String) =
            TILDES.replace(Normalizer.normalize(texto, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)
    }
}
