package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicoAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoElegir
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opciones
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PosteHallado
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.materiales.MaterialMetadataRules
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.CuadrosRed
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.OrdenSap
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.SelectorTecnicos
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.buscarEn
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirFecha
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirHora
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.larga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.fichaQuitable
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Lo escrito en la hoja; se conserva al girar el teléfono. */
internal class BorradorLuminaria : ViewModel() {
    var listo = false
    var accion = AccionLuminaria.VER
    lateinit var l: Luminaria
    var localizacion = ""; var cantidad = "1"; var falla: String? = null; var cliente = ""; var contacto = ""; var observaciones = ""
    var vehiculo = 0; var resultado = Resultado.REPARADA; var motivo = ""; var ejecutor = ""; var inicio: Int? = null; var fin: Int? = null
    var dia: LocalDate = JornadaRepository.hoy()
    var materiales = emptyList<LuminariaMaterialUso>(); var companeros = emptyList<TecnicoAtencion>()
    var cambio = false; var tipo = ""; var potencia = ""; var numero = ""; var quitada = ""; var cuantas = "1"; var habia = emptyList<String>()

    fun abrir(de: Luminaria, que: AccionLuminaria, yo: QuienLuminaria) {
        listo = true
        l = de; accion = que
        localizacion = de.localizacion.filter(Char::isDigit); cantidad = "${de.cantidad.coerceAtLeast(1)}"; falla = de.falla
        cliente = de.cliente.orEmpty(); contacto = de.contacto.orEmpty(); observaciones = de.observaciones.orEmpty(); vehiculo = de.vehiculoId; materiales = de.materiales()
        // Al crear, el técnico elige; la jefatura solo reporta.
        resultado = if (de.funcionaba) Resultado.FUNCIONABA else if (que == AccionLuminaria.CREAR && yo.esJefatura) Resultado.PENDIENTE else Resultado.REPARADA
        motivo = ""; ejecutor = if (que == AccionLuminaria.CORREGIR) de.ejecutorNombre else yo.nombre
        dia = (de.horaInicio ?: de.fechaReparacion)?.takeIf { que == AccionLuminaria.CORREGIR }?.diaCr() ?: JornadaRepository.hoy()
        inicio = de.horaInicio?.let(::minuto); fin = minuto(de.fechaReparacion ?: System.currentTimeMillis())
        cambio = de.instalada != null; tipo = de.instalada?.codigo?.take(1).orEmpty(); potencia = de.instalada?.codigo?.drop(1).orEmpty(); numero = de.instalada?.numero.orEmpty(); quitada = ""; cuantas = "1"; habia = emptyList()
        companeros = TecnicosSerializer.fromJson(de.tecnicosJson).filter { if (!it.cedula.isNullOrBlank()) it.cedula != de.ejecutorCedula else it.nombre != de.ejecutorNombre }
    }

    private fun minuto(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZONA).let { it.hour * 60 + it.minute }

    companion object {
        val ZONA: ZoneId = ZoneId.of("America/Costa_Rica")
    }
}

/** Ver, crear, atender y corregir una luminaria. Mismo contenido y orden que `HojaLuminaria` en la web. */
class LuminariaSheet : HojaPlanilla(R.layout.sheet_formulario) {

    private val vm: LuminariasViewModel by viewModels({ requireParentFragment() })
    private val d: BorradorLuminaria by viewModels()
    private val campos = mutableMapOf<CampoLuminaria, TextInputLayout>()
    private var selector: SelectorTecnicos? = null
    private var busqueda: Job? = null
    private lateinit var b: SheetFormularioBinding
    private lateinit var cajaPoste: LinearLayout
    private var tvOrden: TextView? = null
    private lateinit var cajaOtra: LinearLayout
    private lateinit var cajaVisita: LinearLayout
    private var cajaLampara: LinearLayout? = null
    private val e get() = vm.estado.value
    private val creando get() = d.accion == AccionLuminaria.CREAR
    private val visita get() = d.accion == AccionLuminaria.ATENDER || d.accion == AccionLuminaria.CORREGIR || (creando && !e.yo.esJefatura)
    private val cierra get() = visita && d.resultado != Resultado.PENDIENTE
    private val otra get() = if (creando) ReglasLuminaria.pendienteEn(e.lista, d.localizacion) else null

    override fun onStart() {
        super.onStart()
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)?.let {
            it.layoutParams = it.layoutParams.apply { height = (resources.displayMetrics.heightPixels * 0.92f).toInt() }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b = SheetFormularioBinding.bind(view)
        b.btnCerrar.setOnClickListener { dismiss() }
        b.btnGuardar.setOnClickListener { guardar() }
        if (d.listo) return pintar()
        val pedida = recibida
        if (pedida == null) return dismissAllowingStateLoss() // El sistema cerró la app: el borrador ya no existe.
        recibida = null
        lanzar {
            withTimeoutOrNull(3_000) { vm.estado.first { !it.cargando } }
            d.abrir(pedida.first, pedida.second, e.yo)
            pintar()
        }
    }

    override fun onDestroyView() {
        selector?.let { d.companeros = it.lista }
        selector = null
        campos.clear()
        tvOrden = null
        super.onDestroyView()
    }

    private fun pasar(accion: AccionLuminaria, l: Luminaria = d.l) {
        selector = null
        d.abrir(l, accion, e.yo)
        pintar()
        b.scroll.scrollTo(0, 0)
    }

    private fun columna(en: ViewGroup) = LinearLayout(requireContext()).also {
        it.orientation = LinearLayout.VERTICAL
        en.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun pintar() {
        val l = d.l
        val c = b.contenido
        c.removeAllViews()
        campos.clear()
        b.tvTitulo.text = d.accion.titulo
        b.btnGuardar.text = d.accion.boton
        if (!creando) c.tarjeta(TextoLuminaria.lamparas(l)) { resumen(l) }
        ReglasLuminaria.reparadaAntes(l.copy(localizacion = d.localizacion), e.lista)?.let { a ->
            val con = a.materiales().joinToString(", ") { it.descripcion }
            c.aviso("Ya se reparó este poste.", "El ${TextoLuminaria.fecha(a.fechaReparacion!!)}, ${a.ejecutorNombre.ifBlank { "sin ejecutor" }}${if (con.isEmpty()) "" else ", con $con"}.")
        }
        ReglasLuminaria.mismaCalle(l, e.lista).takeIf { it > 0 }?.let { c.aviso("$it lámparas malas en esta calle.", "Revisa la alimentación o la fotocelda antes de cambiar bombillos.") }
        cajaPoste = columna(c)
        ReglasLuminaria.deLaCalle(l.copy(localizacion = d.localizacion), e.lista).takeIf { it.isNotEmpty() }?.let { otras ->
            c.tarjeta(if (otras.size == 1) "Otro reporte en esta calle" else "Otros ${otras.size} reportes en esta calle") {
                otras.take(12).forEach { x -> fila("Poste ${ReglasLuminaria.poste(x.localizacion).drop(7)}", "${TextoLuminaria.lamparas(x)} · ${TextoLuminaria.hace(x).lowercase()}") { pasar(AccionLuminaria.VER, x) } }
            }
        }
        if (d.accion != AccionLuminaria.VER) c.tarjeta(if (d.accion == AccionLuminaria.ATENDER) "Lo que se encontró" else "Reporte") { reporte() }
        cajaVisita = columna(c)
        pintarVisita()
        if (d.accion == AccionLuminaria.VER) {
            if (l.materiales().isNotEmpty()) c.tarjeta("Materiales usados") { texto(TextoLuminaria.materiales(l)) }
            acciones(c)
        }
        buscarPoste(0)
    }

    private fun LinearLayout.resumen(l: Luminaria) {
        texto(TextoLuminaria.poste(e, l.localizacion), R.style.TextAppearance_Tecni_BodyLarge)
        pares(buildList {
            add("Reportada" to TextoLuminaria.fechaHora(l.fechaRegistro)); add("Reportó" to l.creadoPor); add("Cliente" to l.cliente); add("Camión" to e.placa(l.vehiculoId))
            if (l.reparada) { add("Atendida" to TextoLuminaria.fechaHora(l.fechaReparacion)); add("Atendió" to l.ejecutorNombre) }
            add("Luminaria instalada" to l.instalada?.let(ReglasLuminaria::verInstalada)); add("Corregida por" to l.corregidoPor); add("Observaciones" to l.observaciones)
        })
        tvOrden = texto(getString(R.string.planilla_buscando_orden))
        l.motivo?.takeIf { it.isNotBlank() }?.let { aviso("$it.", listOf(l.motivoPor.orEmpty(), TextoLuminaria.fechaHora(l.motivoEn)).filter { x -> x.isNotEmpty() }.joinToString(", ")) }
        val numeros = ReglasLuminaria.contactos(l.contacto)
        fun llamar(n: String) = startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$n")))
        if (numeros.isNotEmpty()) boton("Llamar al contacto", R.drawable.ic_phone) {
            if (numeros.size == 1) llamar(numeros[0])
            else MaterialAlertDialogBuilder(requireContext()).setTitle("Elige un número").setItems(numeros.toTypedArray()) { _, i -> llamar(numeros[i]) }.show()
        }
    }

    private fun LinearLayout.reporte() {
        campos[CampoLuminaria.LOCALIZACION] = campo("Localización", d.localizacion, InputType.TYPE_CLASS_NUMBER, 12, "Pueblo, calle y poste: 10 dígitos") {
            d.localizacion = it
            pintarOtra()
            buscarPoste(600)
        }
        cajaOtra = columna(this)
        pintarOtra()
        campos[CampoLuminaria.CANTIDAD] = campo("Lámparas malas", d.cantidad, InputType.TYPE_CLASS_NUMBER, 2) { d.cantidad = it }
        lista("Falla", listOf<Pair<String?, String>>(null to "Sin indicar") + Falla.entries.map { it.name to it.texto }, d.falla) { d.falla = it }
        if (creando || e.yo.esJefatura) {
            campo("Cliente que reportó", d.cliente, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, 80) { d.cliente = it }
            campo("Teléfono de contacto", d.contacto, InputType.TYPE_CLASS_PHONE, 60, "Varios, separados por coma") { d.contacto = it }
        }
        if (e.yo.esJefatura && d.accion != AccionLuminaria.CORREGIR)
            lista("Camión", listOf(0 to "Sin asignar: la ve toda la agencia") + e.vehiculos.map { it.id to e.placa(it.id) }, d.vehiculo) { d.vehiculo = it }
        campo("Observaciones", d.observaciones, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 500) { d.observaciones = it }
    }

    private fun pintarOtra() {
        cajaOtra.removeAllViews()
        val o = otra ?: return
        cajaOtra.aviso("Este poste ya está reportado desde el ${TextoLuminaria.fecha(o.fechaRegistro)}.", if (cierra) "Al guardar se cierra ese reporte." else "")
        if (!cierra) cajaOtra.boton("Ver ese reporte") { pasar(AccionLuminaria.VER, o) }
    }

    private fun pintarVisita() {
        selector?.let { d.companeros = it.lista }
        selector = null
        cajaVisita.removeAllViews()
        cajaLampara = null
        if (!visita) return
        cajaVisita.tarjeta("Resultado") {
            opciones(Resultado.entries.filter { d.accion != AccionLuminaria.CORREGIR || it != Resultado.PENDIENTE }.map { it to if (creando && it == Resultado.PENDIENTE) "Queda pendiente" else it.texto }, d.resultado) {
                d.resultado = it
                pintarVisita()
                if (creando) pintarOtra()
            }
            if (!cierra && !creando) campos[CampoLuminaria.MOTIVO] = lista("Por qué queda pendiente", ReglasLuminaria.MOTIVOS.map { it to it }, d.motivo) { d.motivo = it }
            if (cierra) atencion()
        }
        if (!cierra || d.resultado != Resultado.REPARADA) return
        cajaLampara = columna(cajaVisita)
        pintarLampara()
        cajaVisita.tarjeta("Materiales usados") { materiales() }
    }

    private fun pintarLampara(falta: Boolean = false) {
        val caja = cajaLampara ?: return
        caja.removeAllViews()
        caja.tarjeta("Luminaria instalada") {
            fun titulo(t: String) = texto(t, R.style.TextAppearance_Tecni_TitleSmall)
            opcionesCortas(listOf(false to "Se reparó la misma", true to "Se puso otra"), d.cambio) { d.cambio = it; pintarLampara() }
            if (!d.cambio) return@tarjeta
            val distintas = d.habia.distinct()
            if (distintas.size > 1) { titulo("Cuál se quitó"); opcionesCortas(distintas.map { it to PostesRed.verLampara(it) }, d.quitada.ifEmpty { distintas[0] }) { d.quitada = it; pintarLampara() } }
            titulo("Tipo")
            opcionesCortas(ReglasLuminaria.TIPOS_DE_LAMPARA.map { it.first to it.second }, d.tipo) { d.tipo = it; d.potencia = ReglasLuminaria.potenciasDe(it).singleOrNull().orEmpty(); pintarLampara() }
            if (d.tipo.isNotEmpty()) { titulo("Potencia"); opcionesCortas(ReglasLuminaria.potenciasDe(d.tipo).map { it to PostesRed.verLampara("L$it").removePrefix("LED de ") }, d.potencia) { d.potencia = it; pintarLampara() } }
            if (falta) aviso("Indica el tipo y la potencia de la nueva.")
            campo("Número de la luminaria nueva", d.numero, InputType.TYPE_CLASS_NUMBER, 9, "El de su código de barras") { d.numero = it }
            if ((d.cantidad.toIntOrNull() ?: 1) > 1) campo("Cuántas se cambiaron", d.cuantas, InputType.TYPE_CLASS_NUMBER, 2) { d.cuantas = it }
        }
    }

    private fun LinearLayout.atencion() {
        val (tilEjecutor, ejecutor) = buscador("Quién la atendió", d.ejecutor)
        ejecutor.buscarEn(e.tecnicos, { it.nombre }) { ejecutor.setText(it.nombre, false) }
        ejecutor.doAfterTextChanged { tilEjecutor.error = null; d.ejecutor = it?.toString().orEmpty() }
        campos[CampoLuminaria.EJECUTOR] = tilEjecutor
        fun hora(campo: CampoLuminaria, titulo: String, valor: () -> Int?, poner: (Int) -> Unit) {
            campos[campo] = campoElegir(titulo, valor()?.let(::horaTexto).orEmpty()) { et -> elegirHora(valor() ?: d.fin ?: 0, titulo) { poner(it); et.setText(horaTexto(it)) } }
        }
        campos[CampoLuminaria.DIA] = campoElegir("Día en que se hizo", d.dia.larga()) { et -> elegirFecha(d.dia, "Día en que se hizo") { d.dia = it; et.setText(it.larga()); campos[CampoLuminaria.DIA]?.error = null } }
        hora(CampoLuminaria.INICIO, "Hora de inicio", { d.inicio }) { d.inicio = it }
        hora(CampoLuminaria.FIN, "Hora final", { d.fin }) { d.fin = it }
        val (_, companero) = buscador("Quién más participó", "")
        val grupo = LinearLayout(context).also { it.orientation = LinearLayout.VERTICAL; addView(it, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        selector = SelectorTecnicos(grupo, companero).apply { preparar(e.tecnicos); d.companeros.forEach(::agregar) }
    }

    private fun LinearLayout.materiales() {
        val (til, campo) = buscador("Buscar material usado", "")
        til.helperText = "Selecciona un material para agregarlo"
        val grupo = ChipGroup(context).also { addView(it) }
        fun pintarLista() {
            grupo.removeAllViews()
            d.materiales.forEach { m ->
                grupo.addView(fichaQuitable(grupo, LuminariaMaterialSerializer.toSummary(listOf(m))) { d.materiales = d.materiales.filter { it.codigo != m.codigo } }.apply { setOnClickListener { pedirCantidad(m, ::pintarLista) } })
            }
        }
        campo.buscarEn(e.materiales, { "${it.descripcion} · ${it.codigo}" }) { m ->
            campo.setText("", false)
            pedirCantidad(d.materiales.firstOrNull { it.codigo == m.codigo } ?: LuminariaMaterialUso(m.codigo, m.descripcion, 1.0), ::pintarLista)
        }
        pintarLista()
    }

    /** En medios: el cable y la cinta no siempre se gastan enteros. Cero lo quita. */
    private fun pedirCantidad(m: LuminariaMaterialUso, hecho: () -> Unit) {
        val vista = layoutInflater.inflate(R.layout.dialog_material_cantidad, null)
        val til = vista.findViewById<TextInputLayout>(R.id.tilCantidad)
        val campo = til.editText!!
        fun ver(n: Double) = if (n % 1.0 == 0.0) n.toInt().toString() else n.toString()
        campo.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        campo.setText(ver(m.cantidad))
        vista.findViewById<TextView>(R.id.tvMaterialDisponible).isVisible = false
        vista.findViewById<View>(R.id.cardWarningMaterial).isVisible = false
        fun leido() = campo.text.toString().replace(',', '.').toDoubleOrNull()
        fun mover(n: Double) = campo.setText(ver(((leido() ?: 0.0) + n).coerceAtLeast(0.0)))
        vista.findViewById<MaterialButton>(R.id.btnMaterialMenos).setOnClickListener { mover(-0.5) }
        vista.findViewById<MaterialButton>(R.id.btnMaterialMas).setOnClickListener { mover(0.5) }
        val dialogo = MaterialAlertDialogBuilder(requireContext()).setTitle(m.descripcion.ifBlank { m.codigo }).setView(vista).setNegativeButton(android.R.string.cancel, null).show()
        fun poner(n: Double, sello: String?) {
            val nuevo = m.copy(cantidad = n, selloNumero = sello)
            d.materiales = when {
                n <= 0 -> d.materiales.filter { it.codigo != m.codigo }
                d.materiales.any { it.codigo == m.codigo } -> d.materiales.map { if (it.codigo == m.codigo) nuevo else it }
                else -> d.materiales + nuevo
            }
            hecho()
        }
        vista.findViewById<MaterialButton>(R.id.btnConfirmarMaterial).setOnClickListener {
            val n = leido()
            if (n == null) { til.error = getString(R.string.averia_material_cantidad_error); return@setOnClickListener }
            dialogo.dismiss()
            if (n > 0 && MaterialMetadataRules.requiresSealNumber(m.codigo, m.descripcion)) {
                val (caja, sello) = campoDeDialogo(getString(R.string.material_sello_numero_hint), InputType.TYPE_CLASS_TEXT, m.selloNumero.orEmpty())
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.material_sello_numero_title).setView(caja).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ -> poner(n, sello.text.toString().trim().ifEmpty { null }) }.show()
            } else poner(n, m.selloNumero)
        }
    }

    private fun buscarPoste(espera: Long) {
        busqueda?.cancel()
        busqueda = lanzar {
            delay(espera)
            val c = requireContext().applicationContext
            val l = ReglasLuminaria.localizacion(d.localizacion)
            pintarPoste(PostesRed.de(c, l), cuentaEn(c, l))
        }
    }

    /** La cuenta SAP sale del circuito del poste; no se escribe en la luminaria. */
    private suspend fun cuentaEn(c: android.content.Context, l: String): OrdenSap? {
        if (l.filter(Char::isDigit).length < 10) return null
        val ct = runCatching { CuadrosRed.circuitoDe(c, l)?.circuito }.getOrNull().orEmpty()
        if (ct.isEmpty()) return null
        return CatalogoLabores.de(c).cuentaDeAlumbrado(ct, OrdenesSap.lista(c))
    }

    private fun pintarPoste(h: PosteHallado?, cuenta: OrdenSap? = null) {
        cajaPoste.removeAllViews()
        tvOrden?.text = cuenta?.let { "Orden SAP: ${it.orden} · ${it.nombre}" } ?: CatalogoLabores.sinOrden(TipoTramo.LUMINARIA.name)
        val lamparas = h?.takeIf { it.exacto }?.poste?.lamparas.orEmpty()
        if (d.habia != lamparas) { d.habia = lamparas; pintarLampara() }
        if (h == null) return
        cajaPoste.tarjeta(if (h.exacto) "En este poste" else "Cerca, en el poste ${h.poste.codigo.substring(3, 6)}") {
            texto(PostesRed.verLamparas(h.poste.lamparas).ifEmpty { "El mapa del ICE no registra lámparas aquí." } + if (h.numero.isEmpty()) "" else ", n.° ${h.numero}")
            if (h.poste.equipos.isNotEmpty()) texto(h.poste.equipos.joinToString(" · ", transform = PostesRed::verEquipo), tenue = true)
            if (creando && cuenta != null) texto("Orden SAP: ${cuenta.orden} · ${cuenta.nombre}", tenue = true)
            boton("Cómo llegar", R.drawable.ic_navegar_maps) { AveriaMapLauncher.show(context, h.poste.lat, h.poste.lng, "Poste ${ReglasLuminaria.verPoste(d.localizacion)}") }.iconTint = null
        }
    }

    private fun acciones(c: LinearLayout) {
        val l = d.l
        val p = ReglasLuminaria.permisos(l, e.yo)
        if (p.atiende) c.boton("Atender", R.drawable.ic_check, TipoBoton.PRINCIPAL) { pasar(AccionLuminaria.ATENDER) }
        if (p.editaReporte) c.boton("Editar reporte", R.drawable.ic_edit) { pasar(AccionLuminaria.REPORTE) }
        if (p.corrige) {
            c.boton("Corregir", R.drawable.ic_edit) { pasar(AccionLuminaria.CORREGIR) }
            c.boton("Devolver a pendiente", R.drawable.ic_refresh) { devolver(l) }
        }
        if (p.elimina) c.boton("Eliminar reporte", R.drawable.ic_delete, TipoBoton.PELIGRO) { boton ->
            MaterialAlertDialogBuilder(requireContext()).setTitle("Eliminar reporte").setMessage("El reporte se borra para todos y no se puede recuperar.").setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Eliminar") { _, _ -> guardarYCerrar(boton) { vm.eliminar(l) } }.show()
        }
    }

    private fun devolver(l: Luminaria) {
        val (caja, campo) = campoDeDialogo("Por qué se devuelve", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val dialogo = MaterialAlertDialogBuilder(requireContext()).setTitle("Devolver a pendiente").setMessage("Se borran las horas y los técnicos, y el material vuelve al camión.").setView(caja)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton("Devolver", null).show()
        dialogo.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { boton ->
            val motivo = campo.text.toString().trim()
            if (motivo.isEmpty()) { (campo.parent.parent as? TextInputLayout)?.error = "Escribe el motivo."; return@setOnClickListener }
            dialogo.dismiss()
            guardarYCerrar(boton) {
                val vuelve = l.copy(estado = "PENDIENTE", resultado = null, horaInicio = null, fechaReparacion = null, materialesJson = null, instaladaJson = null, tecnicosJson = null, ejecutorNombre = "", ejecutorCedula = null, motivo = motivo, motivoPor = e.yo.nombre, motivoEn = System.currentTimeMillis())
                vm.guardar(listOf(vuelve), l)
                if (l.instalada != null) vm.anotarLampara(vuelve, "", 1)
            }
        }
    }

    private fun guardar() {
        if (!d.listo || d.accion == AccionLuminaria.VER) return dismiss()
        val ahora = System.currentTimeMillis()
        val yo = e.yo
        val l = d.l
        val v = ReglasLuminaria.validar(DatosLuminaria(d.localizacion, d.cantidad, d.ejecutor, d.inicio, d.fin, d.motivo, d.resultado, d.dia), visita && !(creando && d.resultado == Resultado.PENDIENTE), ahora, BorradorLuminaria.ZONA)
        campos.forEach { (campo, til) -> til.error = v.errores[campo] }
        if (v.errores.isNotEmpty()) {
            v.errores.keys.firstNotNullOfOrNull { campos[it] }?.let { til -> til.post { til.requestRectangleOnScreen(android.graphics.Rect(0, 0, til.width, til.height), false) } }
            return avisar("Revisa los campos marcados.")
        }
        val cambia = cierra && d.resultado == Resultado.REPARADA && d.cambio
        if (cambia && d.potencia.isEmpty()) { pintarLampara(true); return avisar("Revisa los campos marcados.") }
        val previa = otra
        if (previa != null && !cierra) return avisar("Ese poste ya tiene un reporte pendiente.")
        selector?.let { d.companeros = it.lista }
        fun suyo(n: String) = ReglasLuminaria.normalizar(d.ejecutor) == ReglasLuminaria.normalizar(n)
        val cedula = e.tecnicos.firstOrNull { suyo(it.nombre) }?.cedula ?: if (suyo(yo.nombre)) yo.cedula else if (suyo(l.ejecutorNombre)) l.ejecutorCedula.orEmpty() else ""
        val persona = TecnicoAtencion(uid = e.uid.takeIf { suyo(yo.nombre) && it.isNotEmpty() }, cedula = cedula.ifBlank { null }, nombre = d.ejecutor.trim())
        // Si el poste ya estaba reportado, se cierra ese reporte en vez de crear otro.
        val de = previa ?: l
        fun dato(escrito: String, anterior: String?) = escrito.trim().ifEmpty { anterior?.ifBlank { null } }
        var queda = de.copy(localizacion = ReglasLuminaria.localizacion(d.localizacion), cantidad = d.cantidad.toInt(), falla = d.falla, observaciones = dato(d.observaciones, previa?.observaciones))
        if (creando || yo.esJefatura) queda = queda.copy(cliente = dato(d.cliente, previa?.cliente), contacto = dato(d.contacto, previa?.contacto))
        queda = if (cierra) queda.copy(
            estado = "REPARADA", resultado = d.resultado.name, motivo = null, motivoPor = null, motivoEn = null, horaInicio = v.inicio, fechaReparacion = v.fin,
            materialesJson = LuminariaMaterialSerializer.toJson(if (d.resultado == Resultado.FUNCIONABA) emptyList() else d.materiales), ejecutorNombre = persona.nombre, ejecutorCedula = persona.cedula,
            instaladaJson = ReglasLuminaria.instaladaJson(if (cambia) LamparaInstalada(d.tipo + d.potencia, d.numero.trim()) else null),
            tecnicosJson = TecnicosSerializer.toJson(listOf(persona) + d.companeros.filter { if (!it.cedula.isNullOrBlank()) it.cedula != persona.cedula else it.nombre != persona.nombre }),
            // El material sale del camión que la reparó, aunque el reporte fuera de otro.
            vehiculoId = if (d.accion == AccionLuminaria.CORREGIR) l.vehiculoId else yo.vehiculo ?: de.vehiculoId,
            corregidoPor = if (d.accion == AccionLuminaria.CORREGIR && !ReglasLuminaria.permisos(l, yo.copy(esJefatura = false)).corrige) yo.nombre else l.corregidoPor
        ) else queda.copy(vehiculoId = if (yo.esJefatura) d.vehiculo else de.vehiculoId).let { if (d.accion == AccionLuminaria.ATENDER) it.copy(motivo = d.motivo.trim(), motivoPor = yo.nombre, motivoEn = ahora) else it }
        val cuantas = (d.cuantas.toIntOrNull() ?: 1).coerceIn(1, queda.cantidad)
        guardarYCerrar(b.btnGuardar) {
            vm.guardar(listOf(queda), de.takeUnless { creando && previa == null })
            // La lámpara nueva pasa a ser la del poste en el mapa y en los próximos reportes.
            if (cambia || l.instalada != null) vm.anotarLampara(queda, d.quitada.ifEmpty { d.habia.firstOrNull().orEmpty() }, cuantas)
        }
    }

    companion object {
        private var recibida: Pair<Luminaria, AccionLuminaria>? = null
        fun nueva(l: Luminaria, accion: AccionLuminaria) = LuminariaSheet().also { recibida = l to accion }
    }
}
