package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemLuminariaBinding
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import java.text.SimpleDateFormat
import java.util.Locale

internal data class FilaLuminaria(val l: Luminaria, val poste: String, val placa: String, val nota: String, val accion: AccionLuminaria?, val tramo: String = "")

internal object TextoLuminaria {
    private val fecha = SimpleDateFormat("dd/MM/yyyy", Locale.ROOT)
    private val fechaHora = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT)
    fun fecha(ms: Long): String = synchronized(fecha) { fecha.format(ms) }
    fun fechaHora(ms: Long?): String = ms?.let { synchronized(fechaHora) { fechaHora.format(it) } }.orEmpty()
    fun lamparas(l: Luminaria): String = (if (l.cantidad < 1) "Sin contar" else "${l.cantidad} ${if (l.cantidad == 1) "lámpara" else "lámparas"}") + ReglasLuminaria.nombreFalla(l.falla).let { if (it.isEmpty()) "" else " · $it" }
    fun hace(l: Luminaria): String = when (val d = ReglasLuminaria.dias(l.fechaRegistro)) { 0 -> "Hoy"; 1 -> "Hace 1 día"; else -> "Hace $d días" }
    fun estado(l: Luminaria): String = if (!l.reparada) "Pendiente" else if (l.funcionaba) "Funcionaba" else "Reparada"
    fun poste(e: EstadoLuminarias, localizacion: String): String =
        listOf(ReglasLuminaria.verPoste(localizacion).ifBlank { "Sin localización" }, e.pueblo(localizacion)).filter { it.isNotEmpty() }.joinToString(" · ")
    fun materiales(l: Luminaria): String = LuminariaMaterialSerializer.toSummary(l.materiales())

    fun fila(e: EstadoLuminarias, l: Luminaria): FilaLuminaria {
        val p = ReglasLuminaria.permisos(l, e.yo)
        val calle = ReglasLuminaria.mismaCalle(l, e.lista)
        val nota = when {
            l.reparada -> ""
            !l.motivo.isNullOrBlank() -> l.motivo
            calle > 0 -> "$calle lámparas malas en esta calle"
            ReglasLuminaria.reparadaAntes(l, e.lista) != null -> "Ya se había reparado hace poco"
            else -> ""
        }
        val accion = if (p.atiende) AccionLuminaria.ATENDER else if (p.editaReporte) AccionLuminaria.REPORTE else if (p.corrige) AccionLuminaria.CORREGIR else null
        val tramo = e.filtro.ruta?.get(l.id)?.takeIf { !l.reparada }?.let { "Parada ${it.orden + 1}, a ${RedDeCalles.textoDistancia(it.metros)} ${if (it.orden == 0) "de ti" else "de la anterior"}" } ?: l.instalada?.let { "Se instaló: ${ReglasLuminaria.verInstalada(it)}" }.orEmpty()
        return FilaLuminaria(l, poste(e, l.localizacion), e.placa(l.vehiculoId), nota, accion, tramo)
    }
}

internal class LuminariaAdapter(private val abrir: (Luminaria, AccionLuminaria) -> Unit) : ListAdapter<FilaLuminaria, LuminariaAdapter.Fila>(Diferencias) {
    class Fila(val b: ItemLuminariaBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Fila(ItemLuminariaBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Fila, position: Int) {
        val f = getItem(position)
        val l = f.l
        val b = holder.b
        val c = b.root.context
        val sobre = ContextCompat.getColor(c, if (l.reparada) R.color.on_state_success else R.color.on_state_danger)
        b.tvEstado.text = TextoLuminaria.estado(l)
        b.tvEstado.setTextColor(sobre)
        b.tvEstado.backgroundTintList = ContextCompat.getColorStateList(c, if (l.reparada) R.color.state_success else R.color.state_danger)
        val lado = (20 * c.resources.displayMetrics.density).toInt()
        b.tvEstado.setCompoundDrawablesRelative(ContextCompat.getDrawable(c, if (l.reparada) R.drawable.ic_check else R.drawable.ic_menu_luminarias)?.mutate()?.apply { setBounds(0, 0, lado, lado); setTintList(ColorStateList.valueOf(sobre)) }, null, null, null)
        b.tvCuando.text = if (l.reparada) TextoLuminaria.fecha(l.fechaReparacion ?: l.fechaRegistro) else TextoLuminaria.hace(l)
        b.tvLamparas.text = TextoLuminaria.lamparas(l)
        b.tvPoste.text = f.poste
        val n = l.materiales().size
        b.tvDetalle.text = (if (l.reparada) listOf(l.ejecutorNombre, f.placa, if (n == 0) "Sin materiales" else if (n == 1) "1 material" else "$n materiales")
        else listOf(if (f.placa.isEmpty()) "Sin camión" else "Camión ${f.placa}", l.cliente.orEmpty())).filter { it.isNotBlank() }.joinToString(" · ")
        b.tvTramo.isVisible = f.tramo.isNotEmpty()
        b.tvTramo.text = f.tramo
        b.tvNota.isVisible = f.nota.isNotEmpty()
        b.tvNota.text = f.nota
        b.btnAccion.isVisible = f.accion != null
        f.accion?.let { a ->
            b.btnAccion.text = when (a) { AccionLuminaria.ATENDER -> "Atender"; AccionLuminaria.REPORTE -> "Editar reporte"; else -> "Corregir" }
            b.btnAccion.setIconResource(if (a == AccionLuminaria.ATENDER) R.drawable.ic_check else R.drawable.ic_edit)
            b.btnAccion.setOnClickListener { abrir(l, a) }
        }
        b.root.setOnClickListener { abrir(l, AccionLuminaria.VER) }
    }

    private object Diferencias : DiffUtil.ItemCallback<FilaLuminaria>() {
        override fun areItemsTheSame(a: FilaLuminaria, b: FilaLuminaria) = a.l.id == b.l.id
        override fun areContentsTheSame(a: FilaLuminaria, b: FilaLuminaria) = a == b
    }
}
