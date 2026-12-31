package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import com.Arasoftsolutions.tecniapp_ice.ui.common.persona
import android.view.View
import android.widget.LinearLayout
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Filter
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemTramoBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicoAtencion
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val ES_CR = Locale("es", "CR")
private val fechaLarga = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES_CR)
private val fechaCorta = DateTimeFormatter.ofPattern("d MMM", ES_CR)

internal fun LocalDate.larga(): String = format(fechaLarga).replaceFirstChar { it.titlecase(ES_CR) }
internal fun LocalDate.corta(): String = format(fechaCorta).replace(".", "")
internal fun Long.hora(): String = horaTexto(minutoDelDia())

internal fun Horas.resumen(): String = listOfNotNull(
    ordinarias.takeIf { it > 0 }?.let { "${duracionTexto(it)} ordinarias" },
    extras.takeIf { it > 0 }?.let { "${duracionTexto(it)} extras" },
    feriado.takeIf { it > 0 }?.let { "${duracionTexto(it)} de feriado o descanso" }
).joinToString(" y ").ifBlank { "0 min" }

@get:DrawableRes
internal val TipoTramo?.icono: Int
    get() = when (this) {
        TipoTramo.AVERIA -> R.drawable.ic_menu_averias
        TipoTramo.LUMINARIA -> R.drawable.ic_menu_luminarias
        TipoTramo.PROGRAMACION -> R.drawable.ic_menu_programacion
        TipoTramo.COLABORACION -> R.drawable.ic_car
        else -> R.drawable.ic_build
    }

@get:DrawableRes
internal val TramoEntity.icono: Int get() = TipoTramo.values().firstOrNull { it.name == tipo }.icono

internal fun TextView.pintarEstado(estado: EstadoPlanilla) {
    val (texto, fondo, letra) = when (estado) {
        EstadoPlanilla.ABIERTA -> Triple(R.string.planilla_estado_abierta, R.color.state_neutral, R.color.on_state_neutral)
        EstadoPlanilla.ENVIADA -> Triple(R.string.planilla_estado_enviada, R.color.state_info, R.color.on_state_info)
        EstadoPlanilla.APROBADA -> Triple(R.string.planilla_estado_aprobada, R.color.state_success, R.color.on_state_success)
        EstadoPlanilla.DEVUELTA -> Triple(R.string.planilla_estado_devuelta, R.color.state_warning, R.color.on_state_warning)
    }
    setText(texto)
    tinte(fondo)
    setTextColor(ContextCompat.getColor(context, letra))
}

private fun TextView.tinte(@ColorRes color: Int) {
    backgroundTintList = ContextCompat.getColorStateList(context, color)
}

/** Fila de la línea de tiempo; la usan la planilla propia, la guardia y la revisión. */
internal fun filaTramo(
    padre: ViewGroup, t: TramoEntity, p: ParametrosJornada, ahora: Long,
    mostrarDia: Boolean = false, aviso: String? = null, contrato: Contrato? = null, sinOrden: Boolean = false, alTocar: (() -> Unit)? = null
) {
    val b = ItemTramoBinding.inflate(LayoutInflater.from(padre.context), padre, true)
    val intervalo = t.intervalo(ahora, contrato)
    b.tvInicio.text = t.inicio.hora()
    b.tvFin.text = t.fin?.hora() ?: padre.context.getString(R.string.planilla_en_curso)
    b.ivTipo.setImageResource(t.icono)
    b.tvLabor.text = t.labor
    b.tvDetalle.text = listOfNotNull(
        t.dia.takeIf { mostrarDia }?.let { LocalDate.parse(it).corta() },
        t.referencia?.takeIf { t.esAtencion }?.let { "Caso $it" },
        t.ordenSap?.let { "Orden SAP $it" },
        t.lugar,
        t.detalleCompleto
    ).filter { it.isNotBlank() }.joinToString(" · ")
    b.tvDetalle.isVisible = b.tvDetalle.text.isNotBlank()
    val minutos = ((intervalo.fin - intervalo.inicio) / CalculoJornada.MINUTO).toInt()
    b.tvDuracion.text = duracionTexto(minutos)
    val avisos = listOfNotNull(aviso, padre.context.getString(R.string.planilla_falta_hora).takeIf { minutos == 0 && t.fin != null }, CatalogoLabores.sinOrden(t.tipo).takeIf { sinOrden && t.faltaOrden })
    b.tvAviso.isVisible = avisos.isNotEmpty()
    b.tvAviso.text = avisos.joinToString("\n")
    val h = CalculoJornada.clasificar(listOf(intervalo), p)
    b.root.contentDescription = "${t.labor}, de ${b.tvInicio.text} a ${b.tvFin.text}, ${h.resumen()}. ${b.tvDetalle.text}. ${b.tvAviso.text}"
    if (alTocar == null) b.root.foreground = null else b.root.setOnClickListener { alTocar() }
}

internal fun Fragment.elegirHora(inicial: Int, titulo: CharSequence, alElegir: (Int) -> Unit) {
    if (childFragmentManager.findFragmentByTag("hora") != null) return
    val selector = MaterialTimePicker.Builder().setTimeFormat(TimeFormat.CLOCK_24H)
        .setHour(inicial / 60 % 24).setMinute(inicial % 60).setTitleText(titulo).build()
    selector.addOnPositiveButtonClickListener { alElegir(selector.hour * 60 + selector.minute) }
    selector.show(childFragmentManager, "hora")
}

internal fun Fragment.elegirFecha(inicial: LocalDate, titulo: CharSequence, permitirFuturo: Boolean = false, alElegir: (LocalDate) -> Unit) {
    if (childFragmentManager.findFragmentByTag("fecha") != null) return
    val selector = MaterialDatePicker.Builder.datePicker().setTitleText(titulo)
        .setSelection(inicial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        .apply {
            if (!permitirFuturo) setCalendarConstraints(CalendarConstraints.Builder().setValidator(DateValidatorPointBackward.now()).build())
        }.build()
    // El selector trabaja en UTC a medianoche.
    selector.addOnPositiveButtonClickListener { alElegir(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
    selector.show(childFragmentManager, "fecha")
}

/** Un final menor o igual al inicio pertenece al día siguiente: hay turnos que cruzan la medianoche. */
internal fun rango(dia: LocalDate, inicio: Int, fin: Int): Pair<Long, Long> =
    dia.aMillis(inicio) to (if (fin <= inicio) dia.plusDays(1) else dia).aMillis(fin)

internal fun ahoraMinuto(): Int = Instant.now().atZone(ZONA_CR).let { it.hour * 60 + it.minute }
internal fun Long.mismoDia(dia: LocalDate) = diaCr() == dia

private val tildes = Regex("\\p{Mn}+")
internal fun String.paraBuscar(): String = tildes.replace(Normalizer.normalize(lowercase(ES_CR), Normalizer.Form.NFD), "")

/** Lista desplegable que encuentra todas las palabras escritas, en cualquier orden y sin tildes. */
internal class AdaptadorBusqueda<T>(context: Context, private val todos: List<T>, private val texto: (T) -> String) :
    ArrayAdapter<String>(context, android.R.layout.simple_list_item_1) {

    private val indice = todos.map { texto(it).paraBuscar() }
    private var visibles: List<T> = todos.take(MAXIMO)

    override fun getCount() = visibles.size
    override fun getItem(position: Int): String = texto(visibles[position])
    fun elegido(position: Int): T = visibles[position]

    override fun getFilter() = object : Filter() {
        override fun performFiltering(consulta: CharSequence?): FilterResults {
            val palabras = consulta?.toString().orEmpty().paraBuscar().split(' ').filter { it.isNotBlank() }
            val lista = todos.indices.asSequence().filter { i -> palabras.all { it in indice[i] } }.take(MAXIMO).map { todos[it] }.toList()
            return FilterResults().apply { values = lista; count = lista.size }
        }

        @Suppress("UNCHECKED_CAST")
        override fun publishResults(consulta: CharSequence?, r: FilterResults) {
            visibles = r.values as List<T>
            notifyDataSetChanged()
        }
    }

    private companion object {
        const val MAXIMO = 60
    }
}

internal fun <T> AutoCompleteTextView.buscarEn(lista: List<T>, texto: (T) -> String, alElegir: (T) -> Unit) {
    val adaptador = AdaptadorBusqueda(context, lista, texto)
    threshold = 1
    setAdapter(adaptador)
    setOnItemClickListener { _, _, posicion, _ -> alElegir(adaptador.elegido(posicion)) }
}

/** Personas elegidas, una debajo de otra, que se pueden quitar. */
internal class SelectorTecnicos(private val grupo: LinearLayout, private val campo: AutoCompleteTextView) {
    private val elegidos = LinkedHashMap<String, TecnicoAtencion>()
    val lista: List<TecnicoAtencion> get() = elegidos.values.toList()

    fun preparar(catalogo: List<TecnicoAtencion>) = campo.buscarEn(catalogo, { "${it.nombre} · ${it.cedula.orEmpty()}" }) {
        campo.setText("", false)
        agregar(it)
    }

    fun agregar(t: TecnicoAtencion) {
        val clave = t.cedula?.trim()?.ifBlank { null } ?: t.uid ?: t.nombre.paraBuscar()
        if (clave.isBlank() || elegidos.containsKey(clave)) return
        elegidos[clave] = t
        var fila: View? = null
        fila = grupo.persona(t.nombre, t.cedula) { elegidos.remove(clave); grupo.removeView(fila) }
    }
}

internal fun fichaQuitable(grupo: ChipGroup, texto: String, alQuitar: () -> Unit) =
    Chip(grupo.context).apply {
        text = texto
        isCloseIconVisible = true
        closeIconContentDescription = context.getString(R.string.planilla_quitar, texto)
        setOnCloseIconClickListener {
            grupo.removeView(this)
            alQuitar()
        }
    }
