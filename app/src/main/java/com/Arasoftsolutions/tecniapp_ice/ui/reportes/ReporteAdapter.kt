package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemReporteAvisoBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemReporteBarrasBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemReporteCifrasBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemReporteRenglonBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemReporteTituloBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemTramoBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.reportes.BarraHoras
import com.Arasoftsolutions.tecniapp_ice.reportes.Trabajo

/** Cada parte del reporte es una lista de estas filas. */
internal sealed interface FilaReporte {
    val clave: String

    data class Titulo(val texto: String, val detalle: String? = null) : FilaReporte { override val clave get() = "t_$texto" }
    data class Aviso(val texto: String) : FilaReporte { override val clave get() = "aviso" }
    data class Cifras(val datos: List<Pair<String, String>>) : FilaReporte { override val clave get() = "cifras" }
    data class Barras(val barras: List<BarraHoras>, val total: Horas) : FilaReporte { override val clave get() = "barras" }
    /** [avance] entre 0 y 100; nulo si la fila no se compara con otras. */
    data class Renglon(override val clave: String, val nombre: String, val valor: String, val detalle: String? = null, val avance: Int? = null) : FilaReporte
    data class DeTrabajo(
        val trabajo: Trabajo, val icono: Int, val inicio: String, val fin: String, val titulo: String,
        val detalle: String, val duracion: String, val avisos: String? = null
    ) : FilaReporte { override val clave get() = "w_${trabajo.id}" }
}

internal class ReporteAdapter(
    private val alCorregir: () -> Unit, private val alAbrir: (Trabajo) -> Unit
) : ListAdapter<FilaReporte, ReporteAdapter.Fila>(Diferencias) {

    class Fila(val b: ViewBinding) : RecyclerView.ViewHolder(b.root)

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is FilaReporte.Titulo -> 0
        is FilaReporte.Aviso -> 1
        is FilaReporte.Cifras -> 2
        is FilaReporte.Barras -> 3
        is FilaReporte.Renglon -> 4
        is FilaReporte.DeTrabajo -> 5
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Fila {
        val l = LayoutInflater.from(parent.context)
        return Fila(
            when (viewType) {
                0 -> ItemReporteTituloBinding.inflate(l, parent, false)
                1 -> ItemReporteAvisoBinding.inflate(l, parent, false)
                2 -> ItemReporteCifrasBinding.inflate(l, parent, false)
                3 -> ItemReporteBarrasBinding.inflate(l, parent, false)
                4 -> ItemReporteRenglonBinding.inflate(l, parent, false)
                else -> ItemTramoBinding.inflate(l, parent, false)
            }
        )
    }

    override fun onBindViewHolder(holder: Fila, position: Int) {
        val f = getItem(position)
        when (val b = holder.b) {
            is ItemReporteTituloBinding -> (f as FilaReporte.Titulo).let {
                b.tvTitulo.text = it.texto
                b.tvDetalle.poner(it.detalle)
            }
            is ItemReporteAvisoBinding -> {
                b.tvTexto.text = (f as FilaReporte.Aviso).texto
                b.root.setOnClickListener { alCorregir() }
            }
            is ItemReporteCifrasBinding -> {
                val vistas = listOf(b.valor1 to b.nombre1, b.valor2 to b.nombre2, b.valor3 to b.nombre3, b.valor4 to b.nombre4)
                (f as FilaReporte.Cifras).datos.zip(vistas).forEach { (dato, v) ->
                    v.first.text = dato.second
                    v.second.text = dato.first
                }
            }
            is ItemReporteBarrasBinding -> (f as FilaReporte.Barras).let {
                b.barras.mostrar(it.barras)
                b.tvOrdinarias.text = duracionTexto(it.total.ordinarias)
                b.tvExtras.text = duracionTexto(it.total.extras)
                b.tvFeriado.text = duracionTexto(it.total.feriado)
            }
            is ItemReporteRenglonBinding -> (f as FilaReporte.Renglon).let {
                b.tvNombre.text = it.nombre
                b.tvValor.text = it.valor
                b.tvDetalle.poner(it.detalle)
                b.barra.isVisible = it.avance != null
                b.barra.progress = it.avance ?: 0
            }
            is ItemTramoBinding -> (f as FilaReporte.DeTrabajo).let {
                b.tvInicio.text = it.inicio
                b.tvFin.text = it.fin
                b.ivTipo.setImageResource(it.icono)
                b.tvLabor.text = it.titulo
                b.tvDetalle.poner(it.detalle)
                b.tvDuracion.text = it.duracion
                b.tvAviso.poner(it.avisos)
                b.root.setOnClickListener { _ -> alAbrir(it.trabajo) }
            }
        }
    }

    private fun TextView.poner(texto: String?) {
        isVisible = !texto.isNullOrBlank()
        text = texto
    }

    private object Diferencias : DiffUtil.ItemCallback<FilaReporte>() {
        override fun areItemsTheSame(a: FilaReporte, b: FilaReporte) = a::class == b::class && a.clave == b.clave
        override fun areContentsTheSame(a: FilaReporte, b: FilaReporte) = a == b
    }
}
