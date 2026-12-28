package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import android.content.res.ColorStateList
import androidx.core.content.ContextCompat
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemProgramacionBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Un renglón de la agenda, para `ListaDePiezas`. */
object FilaOrden {
    private val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "CR"))

    fun pintar(caja: ViewGroup, item: ProgramacionEntity, onClick: (ProgramacionEntity) -> Unit) {
        val b = ItemProgramacionBinding.inflate(LayoutInflater.from(caja.context), caja, true)
        val titulo = item.actividad.ifBlank { item.descripcion.orEmpty() }
        b.tvActividad.text = titulo

        val locDisplay = if (item.localizacionNormalizada.isNotBlank())
            LocalizacionUtils.formatearParaMostrar(item.localizacionNormalizada)
        else item.localizacion
        b.tvLocalizacion.text = locDisplay

        b.tvVehiculo.text = "Camión: ${item.placa.ifBlank { item.vehiculoId }}"
        b.tvFecha.text = df.format(Date(item.fechaAsignacion))

        val estadoLabel = when (item.estado) {
            ProgramacionRepository.ESTADO_PENDIENTE -> "Pendiente"
            ProgramacionRepository.ESTADO_EN_ATENCION -> "En atención"
            ProgramacionRepository.ESTADO_ATENDIDA -> "Atendida"
            ProgramacionRepository.ESTADO_REABIERTA -> "Reabierta"
            ProgramacionRepository.ESTADO_CANCELADA -> "Cancelada"
            ProgramacionRepository.ESTADO_ELIMINADA -> "Eliminada"
            else -> item.estado.replace("_", " ")
        }
        b.chipEstado.text = estadoLabel

        val (fondo, texto) = when (item.estado) {
            ProgramacionRepository.ESTADO_PENDIENTE,
            ProgramacionRepository.ESTADO_REABIERTA -> R.color.state_warning to R.color.on_state_warning
            ProgramacionRepository.ESTADO_EN_ATENCION -> R.color.state_info to R.color.on_state_info
            ProgramacionRepository.ESTADO_CANCELADA,
            ProgramacionRepository.ESTADO_ELIMINADA -> R.color.state_danger to R.color.on_state_danger
            else -> R.color.state_success to R.color.on_state_success
        }
        val ctx = b.root.context
        b.chipEstado.chipBackgroundColor =
            ColorStateList.valueOf(ContextCompat.getColor(ctx, fondo))
        b.chipEstado.setTextColor(ContextCompat.getColor(ctx, texto))

        b.ivMap.isVisible = item.lat != null && item.lng != null
        b.ivPhoto.isVisible = !item.fotosSupervisorJson.isNullOrBlank() || !item.fotosAtencionJson.isNullOrBlank()
        b.ivMateriales.isVisible = item.gastoMateriales

        b.root.setOnClickListener { onClick(item) }
    }
}
