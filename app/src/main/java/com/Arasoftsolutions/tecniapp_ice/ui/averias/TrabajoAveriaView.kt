package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.text.InputType
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.view.isVisible
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** La causa, los daños y el reporte a la jefatura dentro del caso. Mismos textos y orden que `Trabajo.tsx` en la web. */
internal class TrabajoAveriaView(
    private val arribaCausa: LinearLayout, private val abajoCausa: LinearLayout, private val cajaDanos: LinearLayout, private val cajaReporte: LinearLayout,
    /** Los del camión y cuántos quedan. */
    private val fusibles: () -> List<MaterialUso>, private val alCambiarFusibles: (antes: List<Dano>, ahora: List<Dano>) -> Unit,
    /** El animal elegido se escribe en el detalle de la causa. */
    private val alEscribirCausa: (String) -> Unit, private val alCambiar: () -> Unit
) {
    private val c = CatalogoTrabajo.de(arribaCausa.context)
    var causaTipo = ""; private set
    var proteccion = ""; private set
    var danos: List<Dano> = emptyList(); private set
    var reporte: ReporteSupervisor? = null; private set
    private var enviado = false
    private var editable = false
    private var causa = ""
    private var observaciones = ""

    fun poner(causaTipo: String, proteccion: String, danos: List<Dano>, reporte: ReporteSupervisor?, enviado: Boolean) {
        this.causaTipo = causaTipo; this.proteccion = proteccion; this.danos = danos; this.reporte = reporte; this.enviado = enviado
    }

    fun pintar(visible: Boolean, editable: Boolean, causa: String, observaciones: String) {
        this.editable = editable; this.causa = causa; this.observaciones = observaciones
        listOf(cajaDanos, cajaReporte).forEach { it.isVisible = visible; if (!visible) it.removeAllViews() }
        if (visible) { pintarCausa(); pintarDanos(); pintarReporte() }
    }

    private fun cambio(pintar: () -> Unit) { pintar(); alCambiar() }

    private fun pintarCausa() {
        arribaCausa.removeAllViews(); abajoCausa.removeAllViews()
        if (!editable) {
            arribaCausa.pares(listOf("Causa" to listOf(c.nombreDeCausa(causaTipo), causa).filter { it.isNotBlank() }.distinct().joinToString(". ").ifEmpty { "—" }, "Protección que operó" to c.nombreDeProteccion(proteccion), "Observaciones" to observaciones))
            return
        }
        val comunes = c.causas.take(COMUNES)
        val otras = c.causas.drop(COMUNES)
        fun elegir(v: String) { causaTipo = v; cambio { pintarCausa(); pintarReporte() } }
        arribaCausa.opcionesCortas(comunes.map { it.id to it.nombre }, causaTipo) { elegir(if (it == causaTipo) "" else it) }
        arribaCausa.lista("Otra causa", otras.map { it.id to it.nombre }, causaTipo.takeIf { id -> otras.any { it.id == id } }, ::elegir)
        if (causaTipo == "FAUNA") arribaCausa.lista("Animal", c.fauna.map { it to it }, causa.takeIf { it in c.fauna }) { causa = it; alEscribirCausa(it) }
        abajoCausa.lista("Protección que operó", listOf("" to "Sin indicar") + c.protecciones.map { it.id to it.nombre }, proteccion) { proteccion = it; alCambiar() }
    }

    private fun pintarDanos() {
        cajaDanos.removeAllViews()
        if (!editable && danos.isEmpty()) return
        cajaDanos.tarjeta("Daños y equipo cambiado") {
            danos.forEachIndexed { i, d ->
                texto(c.nombre(d), R.style.TextAppearance_Tecni_TitleSmall)
                pares(c.filas(d).filter { it.first != "Qué se hizo" })
                if (editable) boton("Corregir", R.drawable.ic_edit) { editar(i) }.contentDescription = "Corregir ${c.nombre(d)}"
            }
            if (!editable) return@tarjeta
            if (danos.isEmpty()) texto("Poste, transformador, fusible, línea u otro equipo. Va en la hoja que recibe el centro de operación.", tenue = true)
            boton(if (danos.isEmpty()) "Agregar un daño" else "Agregar otro daño", R.drawable.ic_add) { editar(danos.size) }
        }
    }

    private fun editar(i: Int) {
        val contexto = cajaDanos.context
        val inicial = danos.getOrNull(i)
        val b = SheetFormularioBinding.inflate(LayoutInflater.from(contexto))
        val hoja = BottomSheetDialog(contexto).apply {
            setContentView(b.root)
            behavior.skipCollapsed = true
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
        var d = inicial ?: Dano("")
        var falta = ""
        // Lo que piden los demás fusibles del caso ya no está disponible para este.
        val otros = CatalogoTrabajo.fusiblesDe(danos.filterIndexed { k, _ -> k != i })
        val camion = fusibles().map { it.copy(cantidad = it.cantidad - (otros[it.codigo] ?: 0)) }
        fun piden() = CatalogoTrabajo.fusiblesDe(listOf(d)).values.firstOrNull() ?: 0
        fun elegido() = camion.firstOrNull { it.codigo == d.datos["codigo"] }
        fun guardar(nuevo: Dano?) {
            val antes = danos
            danos = if (i >= danos.size) danos + listOfNotNull(nuevo) else danos.flatMapIndexed { k, x -> if (k == i) listOfNotNull(nuevo) else listOf(x) }
            hoja.dismiss()
            alCambiarFusibles(antes, danos)
            cambio(::pintarDanos)
        }
        fun pintar() {
            b.tvTitulo.text = if (inicial != null) "Corregir el daño" else c.tipoDe(d)?.nombre ?: "¿Qué se dañó?"
            b.btnGuardar.isVisible = d.tipo.isNotEmpty()
            b.contenido.removeAllViews()
            if (d.tipo.isEmpty()) {
                c.danos.forEach { t -> b.contenido.boton(t.nombre) { d = Dano(t.id); pintar(); b.scroll.scrollTo(0, 0) } }
                return
            }
            c.camposDe(d).forEach { x ->
                val valor = d.datos[x.id].orEmpty()
                val error = "Este dato hace falta.".takeIf { falta == x.id }
                fun pon(v: String) { d = d.copy(datos = d.datos + (x.id to v)); if (falta == x.id) falta = "" }
                when {
                    // Lo que lleva el camión; sin fusibles en el inventario se elige el amperaje, como siempre.
                    x.id == "instalado" && d.tipo == "FUSIBLE" && camion.isNotEmpty() && d.datos["codigo"] != CatalogoTrabajo.AJENO -> b.contenido.lista(
                        x.nombre, camion.filter { it.cantidad > 0 || it.codigo == d.datos["codigo"] }.map { it.codigo to "${CatalogoTrabajo.nombreDeFusible(it.descripcion)} (hay ${it.cantidad})" } + (CatalogoTrabajo.AJENO to "Otro, no salió del camión"), d.datos["codigo"]
                    ) { v ->
                        d = d.copy(datos = d.datos + mapOf("codigo" to v, "instalado" to camion.firstOrNull { it.codigo == v }?.let { CatalogoTrabajo.nombreDeFusible(it.descripcion) }.orEmpty())); falta = ""; pintar()
                    }.apply {
                        piden().takeIf { it > 0 }?.let { n -> helperText = "Se ${if (n == 1) "descuenta 1" else "descuentan $n"} del camión. No hace falta agregarlo en materiales." }
                        this.error = if (falta == "codigo") "En el camión solo hay ${elegido()?.cantidad ?: 0}." else error
                    }
                    x.opciones.isEmpty() -> b.contenido.campo(x.nombre, valor, if (x.numero) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 60, alCambiar = ::pon).error = error
                    x.opciones.size > EN_BOTONES -> b.contenido.lista(x.nombre, (if (valor.isEmpty() || valor in x.opciones) x.opciones else listOf(valor) + x.opciones).map { it to it }, valor) { pon(it); if (x.id == "fase" && d.tipo == "FUSIBLE") pintar() }.error = error
                    else -> {
                        b.contenido.texto(x.nombre + if (x.exige) "" else " (opcional)", R.style.TextAppearance_Tecni_TitleSmall)
                        b.contenido.opcionesCortas(x.opciones.map { it to it }, valor) { pon(if (it == valor) "" else it); pintar() }
                        error?.let { b.contenido.texto(it).setTextColor(androidx.core.content.ContextCompat.getColor(contexto, R.color.error)) }
                    }
                }
            }
            if (inicial != null) b.contenido.boton("Quitar", R.drawable.ic_delete, TipoBoton.PELIGRO) { guardar(null) } else b.contenido.boton("Elegir otro") { d = Dano(""); pintar() }
        }
        b.btnCerrar.setOnClickListener { hoja.dismiss() }
        b.btnGuardar.setText(R.string.planilla_guardar)
        b.btnGuardar.setOnClickListener { val f = c.faltaEn(d); if (elegido()?.let { piden() > it.cantidad } == true) { falta = "codigo"; pintar() } else if (f == null) guardar(c.limpio(d)) else { falta = f.id; pintar() } }
        pintar()
        hoja.show()
    }

    private fun pintarReporte() {
        cajaReporte.removeAllViews()
        val r = reporte
        if (!editable) {
            if (r != null) cajaReporte.tarjeta("Reporte a la jefatura") { texto(listOf(c.nombreDeTrabajo(r.tipo), r.detalle).filter { it.isNotBlank() }.joinToString(". ")) }
            return
        }
        cajaReporte.tarjeta("Reporte a la jefatura") {
            if (r == null) {
                val propuesto = c.trabajoPara(causaTipo)
                texto(if (propuesto.isEmpty()) "Si la línea necesita otro trabajo, tu jefatura lo recibe para programarlo." else "Esta causa se repite si no se corrige la línea.", tenue = true)
                boton(if (propuesto.isEmpty()) "Enviar reporte a la jefatura" else "Pedir ${c.nombreDeTrabajo(propuesto).lowercase()}", R.drawable.ic_person) {
                    reporte = ReporteSupervisor(propuesto.ifEmpty { "OTRO" }); cambio(::pintarReporte)
                }
                return@tarjeta
            }
            opcionesCortas(c.trabajos.map { it.id to it.nombre }, r.tipo) { reporte = reporte?.copy(tipo = it); cambio(::pintarReporte) }
            campo("Qué hay que hacer", r.detalle, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 400) { reporte = reporte?.copy(detalle = it); alCambiar() }
            texto(if (enviado) "Ya se envió. Si lo cambias, se actualiza." else "Se envía al guardar, con el lugar y el número de avería.", tenue = true)
            if (!enviado) boton("No enviar reporte") { reporte = null; cambio(::pintarReporte) }
        }
    }

    private companion object {
        const val COMUNES = 6
        const val EN_BOTONES = 7
    }
}
