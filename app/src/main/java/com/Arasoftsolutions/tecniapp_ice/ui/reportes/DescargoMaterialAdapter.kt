package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import androidx.core.content.ContextCompat
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemDescargoMaterialBinding

import java.util.Locale

class DescargoMaterialAdapter :
    ListAdapter<DescargoMaterialItem, DescargoMaterialAdapter.ViewHolder>(DiffCallback) {

    object DiffCallback : DiffUtil.ItemCallback<DescargoMaterialItem>() {
        override fun areItemsTheSame(a: DescargoMaterialItem, b: DescargoMaterialItem) =
            a.origenId == b.origenId && a.material == b.material && a.origenTipo == b.origenTipo

        override fun areContentsTheSame(a: DescargoMaterialItem, b: DescargoMaterialItem) = a == b
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDescargoMaterialBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(private val b: ItemDescargoMaterialBinding) :
        RecyclerView.ViewHolder(b.root) {

        fun bind(item: DescargoMaterialItem) {
            val ctx = b.root.context

            when (item.origenTipo) {
                DescargoOrigen.LUMINARIA -> mostrarOrigen(
                    R.drawable.ic_menu_luminarias, R.color.state_warning, R.color.on_state_warning,
                    ctx.getString(R.string.descargo_id_luminaria, item.origenId)
                )
                DescargoOrigen.AVERIA -> mostrarOrigen(
                    R.drawable.ic_summary_case, R.color.state_danger, R.color.on_state_danger,
                    ctx.getString(R.string.descargo_id_averia, item.origenId)
                )
                DescargoOrigen.PROGRAMACION -> mostrarOrigen(
                    R.drawable.ic_calendar, R.color.state_info, R.color.on_state_info,
                    ctx.getString(R.string.descargo_id_programacion, item.origenId)
                )
            }

            b.tvMaterialNombre.text = item.material

            val localDisplay = buildString {
                if (item.localizacion.isNotBlank()) append(item.localizacion)
                if (item.pueblo.isNotBlank() && item.pueblo != "-" && item.pueblo != item.localizacion) {
                    if (isNotEmpty()) append(" · ")
                    append(item.pueblo)
                }
            }.ifBlank { "-" }
            b.tvLocalizacion.text = localDisplay

            b.tvCantidad.text = if (item.cantidad % 1.0 == 0.0) {
                item.cantidad.toInt().toString()
            } else {
                String.format(Locale.getDefault(), "%.1f", item.cantidad)
            }

            b.tvTecnico.text = item.tecnico.ifBlank { "-" }
            b.tvFecha.text = item.fechaAtencion.ifBlank { "-" }

            val obs = item.observaciones.trim()
            b.tvObservaciones.isVisible = obs.isNotBlank()
            b.tvObservaciones.text = obs
        }

        private fun mostrarOrigen(icono: Int, fondo: Int, tinta: Int, texto: String) {
            val ctx = b.root.context
            b.ivIconOrigen.setImageResource(icono)
            b.ivIconOrigen.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, tinta))
            b.fondoOrigen.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, fondo))
            b.tvOrigenId.text = texto
        }
    }
}
