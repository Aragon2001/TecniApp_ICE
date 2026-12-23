package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaReparacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemLuminariaReparacionBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LuminariaActionMode {
    /** Técnico: botón check para atender luminaria pendiente */
    ATTEND,
    /** Supervisor/Admin en pendiente, o Técnico en reparada: botón lápiz */
    EDIT,
    /** Solo lectura: sin botón de acción */
    VIEW
}

class LuminariaReparacionAdapter(
    private var actionMode: LuminariaActionMode,
    private var showDelete: Boolean,
    private val onEdit: (LuminariaReparacionEntity) -> Unit,
    private val onDelete: (LuminariaReparacionEntity) -> Unit,
    private val onSelect: ((LuminariaReparacionEntity) -> Unit)? = null
) : ListAdapter<LuminariaReparacionEntity, LuminariaReparacionAdapter.ReparacionViewHolder>(DiffCallback) {

    private var pueblosById: Map<Int, String> = emptyMap()
    private var vehiculosById: Map<Int, VehiculosEntity> = emptyMap()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReparacionViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val binding = ItemLuminariaReparacionBinding.inflate(inflater, parent, false)
        return ReparacionViewHolder(binding, onEdit, onDelete, onSelect)
    }

    override fun onBindViewHolder(holder: ReparacionViewHolder, position: Int) {
        holder.bind(getItem(position), actionMode, showDelete, pueblosById, vehiculosById)
    }

    fun updatePermissions(actionMode: LuminariaActionMode, showDelete: Boolean) {
        if (this.actionMode == actionMode && this.showDelete == showDelete) return
        this.actionMode = actionMode
        this.showDelete = showDelete
        notifyDataSetChanged()
    }

    fun updateCatalogs(pueblosById: Map<Int, String>, vehiculosById: Map<Int, VehiculosEntity>) {
        if (this.pueblosById == pueblosById && this.vehiculosById == vehiculosById) return
        this.pueblosById = pueblosById
        this.vehiculosById = vehiculosById
        notifyDataSetChanged()
    }

    class ReparacionViewHolder(
        private val binding: ItemLuminariaReparacionBinding,
        private val onEdit: (LuminariaReparacionEntity) -> Unit,
        private val onDelete: (LuminariaReparacionEntity) -> Unit,
        private val onSelect: ((LuminariaReparacionEntity) -> Unit)?
    ) : RecyclerView.ViewHolder(binding.root) {

        private val localizacionRegex = Regex("^\\d{12}$")

        private fun formatCantidad(cantidad: Double): String =
            if (cantidad % 1.0 == 0.0) cantidad.toInt().toString() else cantidad.toString()

        private fun formatLocalizacion(valor: String): String {
            val trimmed = valor.trim()
            if (trimmed.isBlank()) return "-"
            if (localizacionRegex.matches(trimmed)) return trimmed
            val digits = trimmed.filter(Char::isDigit)
            if (digits.isBlank()) return "-"
            return digits.take(12)
        }

        private fun obtenerPuebloCodigo(localizacion: String): String? {
            val digits = localizacion.filter(Char::isDigit)
            if (digits.length < 4) return null
            return digits.take(4)
        }

        private fun formatFecha(timestamp: Long): String =
            SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp))

        fun bind(
            item: LuminariaReparacionEntity,
            actionMode: LuminariaActionMode,
            showDelete: Boolean,
            pueblosById: Map<Int, String>,
            vehiculosById: Map<Int, VehiculosEntity>
        ) {
            val ctx = binding.root.context
            val estado = LuminariaEstado.fromRaw(item.estado)
            val isPendiente = estado == LuminariaEstado.PENDIENTE
            val estadoTexto = if (isPendiente) "Pendiente" else "Reparada"

            val localizacionFormateada = formatLocalizacion(item.localizacion)
            val puebloCodigo = obtenerPuebloCodigo(localizacionFormateada)
            val puebloId = puebloCodigo?.toIntOrNull()
            val puebloNombre = puebloId?.let { pueblosById[it] }?.takeIf { it.isNotBlank() }
            val puebloLabel = when {
                puebloCodigo != null && puebloNombre != null -> "$puebloCodigo - $puebloNombre"
                puebloCodigo != null -> puebloCodigo
                else -> "-"
            }
            val vehiculoPlaca = vehiculosById[item.vehiculoId]?.placa?.toString().orEmpty().ifBlank { "-" }
            val materiales = LuminariaMaterialSerializer.fromJson(item.materialesJson)
            val resumenMateriales = if (materiales.isEmpty()) "Sin materiales"
            else materiales.joinToString("\n") { "• ${it.descripcion} (x${formatCantidad(it.cantidad)})" }

            // ─── Colores por estado ──────────────────────────────────────────
            val statusColor = ContextCompat.getColor(
                ctx, if (isPendiente) R.color.chip_pendiente else R.color.chip_resuelta
            )
            val iconBgAttr = if (isPendiente)
                com.google.android.material.R.attr.colorErrorContainer
            else
                com.google.android.material.R.attr.colorTertiaryContainer
            val tvIconBg = android.util.TypedValue()
            ctx.theme.resolveAttribute(iconBgAttr, tvIconBg, true)
            val iconBgColor = tvIconBg.data
            val iconTint = android.content.res.ColorStateList.valueOf(statusColor)

            binding.viewStatusStrip.setBackgroundColor(statusColor)
            binding.cardEstadoLuminaria.setCardBackgroundColor(
                ContextCompat.getColor(ctx, if (isPendiente) R.color.state_danger else R.color.state_success)
            )
            binding.tvReparacionEstado.setTextColor(statusColor)
            binding.cardIconLuminaria.setCardBackgroundColor(iconBgColor)
            binding.ivIconLuminaria.imageTintList = iconTint

            // ─── Textos ──────────────────────────────────────────────────────
            binding.tvReparacionTitulo.text = "Localización $localizacionFormateada"
            binding.tvReparacionEstado.text = estadoTexto
            binding.tvReparacionPueblo.text = "Pueblo: $puebloLabel"

            if (isPendiente) {
                val cliente = item.cliente?.trim().orEmpty().ifBlank { "Sin datos" }
                val contacto = item.contacto?.trim().orEmpty().ifBlank { "Sin datos" }
                binding.tvReparacionDetalle.text = buildString {
                    append("Camión: $vehiculoPlaca")
                    append("\nCliente: $cliente")
                }
                binding.tvReparacionExtra.text = buildString {
                    append("Reporte: ${formatFecha(item.fechaRegistro)}")
                    append("\nContacto: $contacto")
                }
            } else {
                val ejecutor = item.ejecutorNombre.trim().ifBlank { "Sin datos" }
                binding.tvReparacionDetalle.text = "Materiales:\n$resumenMateriales"
                binding.tvReparacionExtra.text = buildString {
                    append("Vehículo: $vehiculoPlaca")
                    append("\nEjecutor: $ejecutor")
                    append("\nFecha: ${formatFecha(item.fechaReparacion ?: item.fechaRegistro)}")
                }
            }

            // ─── Botón de acción principal ───────────────────────────────────
            when (actionMode) {
                LuminariaActionMode.ATTEND -> {
                    binding.cardBtnEditar.isVisible = true
                    binding.btnEditarReparacion.setImageResource(R.drawable.ic_check)
                    binding.btnEditarReparacion.contentDescription = "Atender luminaria"
                    binding.btnEditarReparacion.imageTintList =
                        android.content.res.ColorStateList.valueOf(
                            ContextCompat.getColor(ctx, R.color.chip_resuelta)
                        )
                    val tvDoneBg = android.util.TypedValue()
                    ctx.theme.resolveAttribute(
                        com.google.android.material.R.attr.colorTertiaryContainer, tvDoneBg, true
                    )
                    binding.cardBtnEditar.setCardBackgroundColor(tvDoneBg.data)
                }
                LuminariaActionMode.EDIT -> {
                    binding.cardBtnEditar.isVisible = true
                    binding.btnEditarReparacion.setImageResource(R.drawable.ic_edit)
                    binding.btnEditarReparacion.contentDescription = "Editar"
                    val tvOnContainer = android.util.TypedValue()
                    ctx.theme.resolveAttribute(
                        com.google.android.material.R.attr.colorOnPrimaryContainer, tvOnContainer, true
                    )
                    binding.btnEditarReparacion.imageTintList =
                        android.content.res.ColorStateList.valueOf(tvOnContainer.data)
                    val tvContainer = android.util.TypedValue()
                    ctx.theme.resolveAttribute(
                        com.google.android.material.R.attr.colorPrimaryContainer, tvContainer, true
                    )
                    binding.cardBtnEditar.setCardBackgroundColor(tvContainer.data)
                }
                LuminariaActionMode.VIEW -> {
                    binding.cardBtnEditar.isVisible = false
                }
            }

            binding.cardBtnEliminar.isVisible = showDelete
            binding.btnEditarReparacion.setOnClickListener { onEdit(item) }
            binding.btnEliminarReparacion.setOnClickListener { onDelete(item) }
            binding.root.setOnClickListener { onSelect?.invoke(item) }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<LuminariaReparacionEntity>() {
            override fun areItemsTheSame(
                oldItem: LuminariaReparacionEntity,
                newItem: LuminariaReparacionEntity
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: LuminariaReparacionEntity,
                newItem: LuminariaReparacionEntity
            ): Boolean = oldItem == newItem
        }
    }
}
