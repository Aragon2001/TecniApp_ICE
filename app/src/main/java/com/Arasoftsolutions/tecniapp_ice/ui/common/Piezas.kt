package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.content.res.ColorStateList
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import com.Arasoftsolutions.tecniapp_ice.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout

/*
 * Piezas de fichas y formularios que se arman según los datos, con los estilos de la app. No guardan su propio
 * estado: quien las usa conserva los valores y vuelve a pintarlas.
 */

private fun <V : View> ViewGroup.pieza(layout: Int): V {
    @Suppress("UNCHECKED_CAST")
    val v = LayoutInflater.from(context).inflate(layout, this, false) as V
    // Las piezas se repiten: un id fijo haría que Android mezclara lo escrito en dos campos.
    v.id = View.generateViewId()
    addView(v)
    return v
}

private fun View.dp(n: Int) = (n * resources.displayMetrics.density).toInt()

fun ViewGroup.tarjeta(titulo: String? = null, armar: LinearLayout.() -> Unit): View = pieza<ViewGroup>(R.layout.pieza_tarjeta).also { v ->
    v.findViewById<TextView>(R.id.tvTitulo).apply { text = titulo; isVisible = !titulo.isNullOrEmpty() }
    v.findViewById<LinearLayout>(R.id.contenido).armar()
}

enum class TonoAviso(val fondo: Int, val sobre: Int) {
    ALERTA(R.color.state_warning, R.color.on_state_warning), PELIGRO(R.color.state_danger, R.color.on_state_danger), INFO(R.color.state_info, R.color.on_state_info)
}

fun ViewGroup.aviso(fuerte: String, texto: String = "", tono: TonoAviso = TonoAviso.ALERTA): View = pieza<LinearLayout>(R.layout.pieza_aviso).apply {
    val sobre = ContextCompat.getColor(context, tono.sobre)
    backgroundTintList = ContextCompat.getColorStateList(context, tono.fondo)
    findViewById<ImageView>(R.id.ivAviso).imageTintList = ColorStateList.valueOf(sobre)
    findViewById<TextView>(R.id.tvAviso).apply {
        setTextColor(sobre)
        text = SpannableStringBuilder().append(fuerte, StyleSpan(android.graphics.Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append(if (texto.isEmpty()) "" else " $texto")
    }
}

fun ViewGroup.texto(t: String, estilo: Int = R.style.TextAppearance_Tecni_BodyMedium, tenue: Boolean = false): TextView = TextView(context).also { v ->
    TextViewCompat.setTextAppearance(v, estilo)
    v.setTextColor(ContextCompat.getColor(context, if (tenue) R.color.on_surface_variant else R.color.on_surface))
    v.text = t
    addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
}

/** Datos en dos columnas; los que no caben ocupan todo el ancho. Omite los vacíos. */
fun ViewGroup.pares(datos: List<Pair<String, String?>>) {
    var fila: LinearLayout? = null
    datos.forEach { (nombre, valor) ->
        if (valor.isNullOrBlank()) return@forEach
        val largo = valor.length > 22
        if (largo || fila == null) fila = LinearLayout(context).also { addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        val destino = fila!!
        destino.isBaselineAligned = false
        destino.pieza<LinearLayout>(R.layout.pieza_par).apply {
            findViewById<TextView>(R.id.tvNombre).text = nombre
            findViewById<TextView>(R.id.tvValor).text = valor
        }
        if (largo || destino.childCount == 2) fila = null
    }
    // Una fila con un solo dato corto conserva la media columna.
    fila?.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
}

/** Parte que se abre y se cierra. Cerrada dice qué trae, como `Grupo` en la web. */
fun ViewGroup.grupo(titulo: String, resumen: String, abierto: Boolean, alAlternar: (Boolean) -> Unit = {}, armar: LinearLayout.() -> Unit): View = pieza<LinearLayout>(R.layout.pieza_grupo).apply {
    val cuerpo = findViewById<LinearLayout>(R.id.cuerpoGrupo)
    val cabeza = findViewById<View>(R.id.cabezaGrupo)
    fun ver(si: Boolean) {
        cuerpo.isVisible = si
        findViewById<TextView>(R.id.tvResumen).apply { text = resumen; isVisible = !si && resumen.isNotBlank() }
        findViewById<ImageView>(R.id.ivGrupo).setImageResource(if (si) R.drawable.ic_expand_less else R.drawable.ic_expand_more)
        androidx.core.view.ViewCompat.setStateDescription(cabeza, context.getString(if (si) R.string.grupo_abierto else R.string.grupo_cerrado))
    }
    findViewById<TextView>(R.id.tvGrupo).text = titulo
    cuerpo.armar()
    ver(abierto)
    cabeza.setOnClickListener { val si = !cuerpo.isVisible; ver(si); alAlternar(si) }
}

/** Renglón que abre algo: título, detalle y flecha. */
fun ViewGroup.fila(titulo: String, detalle: String, alTocar: () -> Unit): View = pieza<LinearLayout>(R.layout.pieza_fila).apply {
    findViewById<TextView>(R.id.tvTitulo).text = titulo
    findViewById<TextView>(R.id.tvDetalle).apply { text = detalle; isVisible = detalle.isNotBlank() }
    setOnClickListener { alTocar() }
}

/**
 * Una pregunta del cuestionario: las opciones en renglones y, al responder, un solo renglón que se toca para
 * cambiarla. Cada opción: valor, nombre y nota. Igual que `Pregunta` en la web.
 */
fun ViewGroup.pregunta(titulo: String, opciones: List<Triple<String, String, String>>, elegida: String?, alCambiar: (() -> Unit)?, alElegir: (String) -> Unit) {
    val o = opciones.firstOrNull { it.first == elegida }
    if (o == null) {
        texto(titulo, R.style.TextAppearance_Tecni_TitleSmall).apply { setPadding(0, dp(12), 0, 0); androidx.core.view.ViewCompat.setAccessibilityHeading(this, true) }
        opciones.forEach { (valor, nombre, nota) -> fila(nombre, nota) { alElegir(valor) } }
        return
    }
    pieza<LinearLayout>(R.layout.pieza_respuesta).apply {
        findViewById<TextView>(R.id.tvPregunta).text = titulo
        findViewById<TextView>(R.id.tvRespuesta).text = o.second
        findViewById<TextView>(R.id.tvNota).apply { text = o.third; isVisible = o.third.isNotBlank() }
        findViewById<View>(R.id.tvCambiar).isVisible = alCambiar != null
        if (alCambiar != null) { contentDescription = context.getString(R.string.planilla_cambiar_de, titulo, o.second); setOnClickListener { alCambiar() } }
    }
}

enum class TipoBoton(val layout: Int) { PRINCIPAL(R.layout.pieza_boton_principal), NORMAL(R.layout.pieza_boton), PELIGRO(R.layout.pieza_boton_peligro) }

fun ViewGroup.boton(texto: String, @DrawableRes icono: Int? = null, tipo: TipoBoton = TipoBoton.NORMAL, alTocar: (MaterialButton) -> Unit): MaterialButton =
    pieza<MaterialButton>(tipo.layout).apply {
        text = texto
        icono?.let(::setIconResource)
        setOnClickListener { alTocar(this) }
    }

fun ViewGroup.campo(titulo: String, valor: String, tipo: Int = InputType.TYPE_CLASS_TEXT, maximo: Int = 0, nota: String? = null, alCambiar: (String) -> Unit): TextInputLayout =
    pieza<TextInputLayout>(R.layout.pieza_campo).apply {
        hint = titulo
        helperText = nota
        editText!!.apply {
            id = View.generateViewId()
            inputType = tipo
            if (tipo and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) minLines = 2
            if (maximo > 0) filters = arrayOf(android.text.InputFilter.LengthFilter(maximo))
            setText(valor)
            doAfterTextChanged { error = null; alCambiar(it?.toString().orEmpty()) }
        }
    }

/** Campo que no se escribe: al tocarlo se elige el valor en otra parte. */
fun ViewGroup.campoElegir(titulo: String, valor: String, alTocar: (EditText) -> Unit): TextInputLayout = campo(titulo, valor, InputType.TYPE_NULL) {}.apply {
    editText!!.apply {
        isFocusable = false
        setOnClickListener { alTocar(this) }
    }
}

fun <T> ViewGroup.lista(titulo: String, opciones: List<Pair<T, String>>, elegida: T?, alElegir: (T) -> Unit): TextInputLayout = pieza<TextInputLayout>(R.layout.pieza_lista).apply {
    hint = titulo
    startIconDrawable = null
    (editText as MaterialAutoCompleteTextView).apply {
        id = View.generateViewId()
        setAdapter(ArrayAdapter(context, android.R.layout.simple_list_item_1, opciones.map { it.second }))
        setText(opciones.firstOrNull { it.first == elegida }?.second.orEmpty(), false)
        setOnItemClickListener { _, _, i, _ -> error = null; alElegir(opciones[i].first) }
    }
}

/** Opciones que se excluyen, una debajo de otra. */
fun <T> ViewGroup.opciones(lista: List<Pair<T, String>>, elegida: T, alElegir: (T) -> Unit) = lista.forEach { (valor, titulo) ->
    pieza<MaterialButton>(R.layout.pieza_opcion).apply {
        text = titulo
        isChecked = valor == elegida
        if (isChecked) setIconResource(R.drawable.ic_check)
        minimumHeight = dp(56)
        setOnClickListener { alElegir(valor) }
    }
}

/** Opciones cortas en renglones; tocar la elegida la avisa otra vez, para poder quitarla. */
fun <T> ViewGroup.opcionesCortas(lista: List<Pair<T, String>>, elegida: T?, alElegir: (T) -> Unit) {
    val caja = com.google.android.material.chip.ChipGroup(context).apply { chipSpacingHorizontal = dp(8); chipSpacingVertical = dp(8) }
    addView(caja, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6); bottomMargin = dp(6) })
    lista.forEach { (valor, titulo) ->
        caja.pieza<MaterialButton>(R.layout.pieza_opcion_corta).apply {
            text = titulo
            isChecked = valor == elegida
            setOnClickListener { isChecked = valor == elegida; alElegir(valor) }
        }
    }
}

/** Opciones cortas de las que se pueden elegir varias. */
fun <T> ViewGroup.opcionesVarias(lista: List<Pair<T, String>>, elegidas: Set<T>, alCambiar: (Set<T>) -> Unit) {
    var actuales = elegidas
    val caja = com.google.android.material.chip.ChipGroup(context).apply { chipSpacingHorizontal = dp(8); chipSpacingVertical = dp(8) }
    addView(caja, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6); bottomMargin = dp(6) })
    lista.forEach { (valor, titulo) ->
        caja.pieza<MaterialButton>(R.layout.pieza_opcion_corta).apply {
            text = titulo
            isChecked = valor in actuales
            setOnClickListener { actuales = if (isChecked) actuales + valor else actuales - valor; alCambiar(actuales) }
        }
    }
}

fun ViewGroup.casilla(titulo: String, valor: Boolean, alCambiar: (Boolean) -> Unit): View = com.google.android.material.checkbox.MaterialCheckBox(context).also { c ->
    TextViewCompat.setTextAppearance(c, R.style.TextAppearance_Tecni_BodyLarge)
    c.text = titulo
    c.minHeight = dp(48)
    c.isChecked = valor
    c.setOnCheckedChangeListener { _, si -> alCambiar(si) }
    addView(c, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}

fun ViewGroup.buscador(titulo: String, valor: String): Pair<TextInputLayout, MaterialAutoCompleteTextView> = pieza<TextInputLayout>(R.layout.pieza_buscador).let { til ->
    til.hint = titulo
    til to (til.editText as MaterialAutoCompleteTextView).apply { id = View.generateViewId(); setText(valor, false) }
}

/** Primera letra del nombre y del primer apellido. En una persona con cuatro palabras, el apellido es la tercera. */
fun inicialesDe(nombre: String): String = nombre.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { p ->
    listOfNotNull(p.firstOrNull(), if (p.size > 3) p[2] else p.getOrNull(1)).joinToString("") { it.take(1).uppercase() }
}

/** Una persona agregada. Mismo aspecto que `Persona` en `ui/Formularios.tsx` de la web. */
fun ViewGroup.persona(nombre: String, nota: String? = null, alQuitar: (() -> Unit)? = null): View = pieza<LinearLayout>(R.layout.pieza_persona).apply {
    findViewById<TextView>(R.id.tvIniciales).text = inicialesDe(nombre)
    findViewById<TextView>(R.id.tvPersona).text = nombre
    findViewById<TextView>(R.id.tvNota).apply { text = nota; visibility = if (nota.isNullOrBlank()) View.GONE else View.VISIBLE }
    findViewById<MaterialButton>(R.id.btnQuitar).apply {
        visibility = if (alQuitar == null) View.GONE else View.VISIBLE
        contentDescription = context.getString(R.string.planilla_quitar, nombre)
        setOnClickListener { alQuitar?.invoke() }
    }
}
