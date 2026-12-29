package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentMapaBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemSugerenciaMapaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDetalleBottomSheet
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CasoCompartido
import com.Arasoftsolutions.tecniapp_ice.ui.averias.DatosCompartidos
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado
import com.Arasoftsolutions.tecniapp_ice.ui.averias.FichaServicio
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Protecciones
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.averias.aUi
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.averias.localizacionEfectiva
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.conAnio
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.NuevaProgramacionFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** El mapa de todo: averías, localizaciones y la red del ICE poste a poste. Igual que `PaginaMapa.tsx` en la web. */
class MapaFragment : Fragment(R.layout.fragment_mapa), EventosMapa {
    private val vm: MapaViewModel by viewModels()
    private var _b: FragmentMapaBinding? = null
    private val b get() = _b!!
    private var motor: MotorMapa? = null
    private var listo = false
    private var calle: CalleView? = null
    private var posicion: Posicion? = null
    private var aqui: Ubicado? = null
    private var seguirPrimera = false
    private var sugiriendo: Job? = null
    private var sugeridas = emptyList<Sugerencia>()
    private var todosLosDatos = false
    private var grande = false
    private var alTenerPermiso: (() -> Unit)? = null

    private val pedirPermiso = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) alTenerPermiso?.invoke() else avisar(getString(R.string.map_picker_permission_denied))
        alTenerPermiso = null
    }
    private val alVolver = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                b.etBuscar.hasFocus() -> dejarDeBuscar()
                calle?.abierta == true -> cerrarCalle()
                else -> vm.elegir(null)
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _b = FragmentMapaBinding.bind(view)
        listo = false
        motor = MotorMapa(b.cajaMapa, viewLifecycleOwner, savedInstanceState, this)
        calle = CalleView(b.panel, viewLifecycleOwner) { p, rumbo -> motor?.mirada(p, rumbo) }
        posicion = Posicion(requireContext().applicationContext, { _b?.root }) { u ->
            aqui = u
            motor?.ubicacion(u)
            if (seguirPrimera) { seguirPrimera = false; motor?.ir(Coordenada(u.lat, u.lng), 17.0) }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, alVolver)
        if (resources.getBoolean(R.bool.dos_paneles)) {
            // Con espacio, las tarjetas van a un lado y no tapan el mapa; Street View se abre a la par.
            b.cuerpo.orientation = LinearLayout.HORIZONTAL
            listOf(b.zonaMapa, b.panel.root).forEach { v -> v.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; height = ViewGroup.LayoutParams.MATCH_PARENT } }
            listOf<View>(b.columnaBuscar, b.tarjeta).forEach { v -> v.updateLayoutParams<ViewGroup.LayoutParams> { width = (400 * resources.displayMetrics.density).toInt() } }
        }
        b.btnCapas.setOnClickListener { CapasSheet().show(childFragmentManager, "capas") }
        b.btnCercano.setOnClickListener { conPermiso { lanzar { vm.irAlMasCercano(Posicion.ahora(requireContext().applicationContext)?.also { aqui = it; motor?.ubicacion(it) }) } } }
        b.btnUbicacion.setOnClickListener {
            conPermiso {
                aqui?.let { motor?.ir(Coordenada(it.lat, it.lng), 17.0) } ?: run { seguirPrimera = true }
                posicion?.seguir()
            }
        }
        b.btnAcercar.setOnClickListener { motor?.acercar(1.0) }
        b.btnAlejar.setOnClickListener { motor?.acercar(-1.0) }
        b.btnCerrarFicha.setOnClickListener { vm.elegir(null) }
        b.btnAntes.setOnClickListener { vm.ficha.value.antes?.let(vm::elegirVecino) }
        b.btnDespues.setOnClickListener { vm.ficha.value.despues?.let(vm::elegirVecino) }
        b.panel.btnCerrarCalle.setOnClickListener { cerrarCalle() }
        b.panel.btnTamano.setOnClickListener { grande = !grande; acomodarCalle() }
        armarBuscador()
        armarAcciones()
        observar()
        if (savedInstanceState == null) arguments?.getString(LOCALIZACION)?.let { l ->
            fun t(k: String) = arguments?.getString(k).orEmpty()
            vm.abrirMedidor(l, t(MEDIDOR), t(NISE), t(DIRECCION))
            arguments?.clear()
        }
    }

    private fun lanzar(bloque: suspend CoroutineScope.() -> Unit) = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler, block = bloque)
    private fun avisar(t: String) { _b?.let { Snackbar.make(it.zonaMapa, t, Snackbar.LENGTH_LONG).show() } }
    private fun conPermiso(hacer: () -> Unit) {
        if (Posicion.hayPermiso(requireContext())) return hacer()
        alTenerPermiso = hacer
        pedirPermiso.launch(Posicion.PERMISOS)
    }

    // ─── El mapa ──

    override fun alListo(motor: MotorMapa) {
        listo = true
        if (Posicion.hayPermiso(requireContext())) posicion?.seguir()
        dibujarRed(vm.red.value)
        dibujarAverias()
        motor.datos("calles", vm.callesDibujadas.value)
        vm.vista.value.capas.forEach { (g, si) -> motor.mostrar(g, si) }
        dibujarElegido()
        pendientes.toList().also { pendientes.clear() }.forEach(::dar)
    }
    override fun alMover(l: Limites, zoom: Double) = vm.alMover(l, zoom)
    override fun alArrastrar() = dejarDeBuscar()
    override fun alTocarAveria(id: String) { dejarDeBuscar(); vm.elegirAveria(id) }
    override fun alTocarRed(datos: Map<String, String>, punto: Coordenada) { dejarDeBuscar(); vm.elegirDeLaRed(datos, punto) }
    override fun alTocarVacio(punto: Coordenada) { if (b.etBuscar.hasFocus()) dejarDeBuscar() else vm.tocarVacio(punto) }

    private fun observar() {
        lanzar {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.red.collect { dibujarRed(it); dibujarElegido(); if (vm.elegido.value != null) pintarFicha() } }
                launch { vm.callesDibujadas.collect { motor?.datos("calles", it) } }
                launch { combine(vm.averias, vm.vista) { _, _ -> }.collect { dibujarAverias(); pintarFicha() } }
                launch { vm.vista.collect { v -> v.capas.forEach { (g, si) -> motor?.mostrar(g, si) } } }
                launch { combine(vm.bajando, vm.ocupado) { n, o -> n > 0 || o }.collect { b.avance.isVisible = it } }
                launch {
                    var previo: Elegido? = null
                    combine(vm.elegido, vm.ficha, vm.enServicio) { e, _, _ -> e }.collect { e ->
                        if (e?.punto != previo?.punto || e?.localizacion != previo?.localizacion) { todosLosDatos = false; b.scrollFicha.scrollTo(0, 0); dibujarElegido() }
                        previo = e
                        pintarFicha()
                    }
                }
                launch { vm.pasos.collect(::dar) }
            }
        }
    }

    /** Lo que mueve la cámara espera a que el mapa esté dibujado. */
    private val pendientes = ArrayList<Paso>()
    private fun dar(p: Paso) {
        if (!listo && (p is Paso.Ir || p is Paso.Encuadrar)) { pendientes += p; return }
        when (p) {
            is Paso.Ir -> { vm.acomodado = true; motor?.ir(p.punto, p.zoom) }
            is Paso.Encuadrar -> { vm.acomodado = true; motor?.encuadrar(p.puntos, abajo = p.abajo) }
            is Paso.Aviso -> avisar(p.texto)
            is Paso.AbrirAveria -> abrirAveria(p.averia)
            is Paso.Clientes -> MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.mapa_clientes).setNegativeButton(android.R.string.cancel, null)
                .setItems(p.lista.map { "${it.cliente}\n${ReglasRotulo.codigo(it.localizacion.filter(Char::isDigit).padStart(12, '0'))} · medidor ${it.medidor.ifEmpty { "sin número" }}" }.toTypedArray()) { _, i -> vm.irAlCliente(p.lista[i]) }.show()
        }
    }

    private fun dibujarRed(r: RedALaVista) {
        val m = motor ?: return
        m.datos("lineas", r.primaria.lineas)
        m.datos("equipos", r.primaria.equipos)
        m.datos("secundaria", r.detalle.secundaria)
        m.datos("postes", r.detalle.postes)
        m.datos("trafos", r.detalle.trafos)
        m.datos("lamparas", r.detalle.lamparas)
        m.datos("medidores", RedMapa.repartirMedidores(r.medidores) { it.lat to it.lng }.map { (m, p) -> Figura(Coordenada(m.lat, m.lng), buildMap { put("que", "medidor"); put("l", m.localizacion); put("e", ReglasRotulo.codigo(m.localizacion)); if (p.isNotEmpty()) put("p", p) }) })
    }

    private fun dibujarAverias() {
        val visibles = vm.averias.value.filter { it.estado in vm.vista.value.estados }
        motor?.datos("averias", visibles.map { a ->
            val e = listOf(ReglasRotulo.codigo(a.entidad.localizacionEfectiva()), a.entidad.numero).filter { it.isNotEmpty() }.joinToString("\n")
            Figura(a.punto, mapOf("id" to a.entidad.caseId, "icono" to iconoDe(a.estado), "orden" to if (a.estado == Estado.RESUELTA) "5" else "1", "e" to e))
        })
        // Al abrir se ve el trabajo pendiente, no el país entero.
        if (listo && !vm.acomodado && visibles.isNotEmpty()) { vm.acomodado = true; motor?.encuadrar(visibles.map { it.punto }) }
    }
    private fun iconoDe(e: Estado) = when (e) { Estado.ASIGNADA -> "averia-asignada"; Estado.EN_ATENCION -> "averia-atencion"; Estado.RESUELTA -> "averia-resuelta"; else -> "averia-pendiente" }

    private fun dibujarElegido() {
        val e = vm.elegido.value
        val r = vm.red.value
        motor?.datos("elegido", when {
            e == null -> emptyList()
            e is Elegido.DeCalle && e.postes.isNotEmpty() -> e.postes.zipWithNext().map { (x, y) -> listOf(Coordenada(x.lat, x.lng), Coordenada(y.lat, y.lng)) }.filter { RedDeCalles.metros(it[0], it[1]) < 400 }.map { Figura(emptyMap(), it) }
            // Una línea resalta todo su sector: así se ve hasta dónde llega una falla.
            e is Elegido.DeRed && e.datos["que"] in setOf("primaria", "secundaria") -> (r.primaria.lineas + r.detalle.secundaria).filter { it["que"] == e.datos["que"] && it["ct"] == e.datos["ct"].orEmpty() && it["s"] == e.datos["s"].orEmpty() }.map { Figura(emptyMap(), it.puntos) }
            else -> listOf(Figura(e.punto, buildMap { put("pin", "1"); if (e is Elegido.DePoste || e is Elegido.DeMedidor) ReglasRotulo.codigo(e.localizacion).takeIf { it.isNotEmpty() }?.let { put("e", it) }; if (e is Elegido.DeCalle) put("e", "Calle ${e.calle.toInt()}") }))
        })
    }

    // ─── Buscar ──

    private fun armarBuscador() {
        b.etBuscar.setOnFocusChangeListener { _, si -> alVolver.isEnabled = si || vm.elegido.value != null; if (si) { if (calle?.abierta == true) cerrarCalle(); sugerir() } else cerrarSugerencias() }
        // Volver a tocar el campo las muestra otra vez, aunque no haya perdido el foco.
        b.etBuscar.setOnClickListener { sugerir() }
        b.etBuscar.doAfterTextChanged { b.btnBorrar.isVisible = !it.isNullOrEmpty(); sugerir() }
        b.btnBorrar.setOnClickListener { b.etBuscar.setText("") }
        b.etBuscar.setOnEditorActionListener { _, accion, _ -> (accion == EditorInfo.IME_ACTION_SEARCH).also { if (it) sugeridas.firstOrNull()?.let(::elegirSugerencia) } }
    }

    private fun sugerir() {
        if (!b.etBuscar.hasFocus()) return
        sugiriendo?.cancel()
        sugiriendo = lanzar {
            delay(120)
            if (!b.etBuscar.hasFocus()) return@lanzar
            val t = b.etBuscar.text.toString().trim()
            sugeridas = if (t.isEmpty()) vm.recientes() else vm.sugerir(t)
            b.sugerencias.removeAllViews()
            sugeridas.forEach { s ->
                val i = ItemSugerenciaMapaBinding.inflate(layoutInflater, b.sugerencias, true)
                i.icono.setImageResource(if (t.isEmpty()) R.drawable.ic_time else iconoDe(s.que))
                i.tvTitulo.text = s.titulo
                i.tvNota.text = s.nota
                i.root.setOnClickListener { elegirSugerencia(s) }
            }
            if (sugeridas.isEmpty() && t.isNotEmpty()) b.sugerencias.texto(getString(R.string.mapa_sin_sugerencias), tenue = true).apply { val p = resources.getDimensionPixelSize(R.dimen.espacio_fila); setPadding(p, p, p, p) }
            if (t.isEmpty() && sugeridas.isNotEmpty()) b.sugerencias.boton(getString(R.string.mapa_borrar_recientes)) { vm.olvidarRecientes(); dejarDeBuscar() }
            // Traer los medidores puede tardar: si mientras tanto dejó de buscar, no se muestra nada.
            b.cajaSugerencias.isVisible = b.etBuscar.hasFocus() && b.sugerencias.childCount > 0
        }
    }
    private fun cerrarSugerencias() { sugiriendo?.cancel(); b.cajaSugerencias.isVisible = false }
    private fun iconoDe(q: QueSugiere) = when (q) {
        QueSugiere.POSTE -> R.drawable.ic_poste
        QueSugiere.CALLE -> R.drawable.ic_location
        QueSugiere.PUEBLO -> R.drawable.map_24px
        QueSugiere.AVERIA -> R.drawable.ic_menu_averias
        QueSugiere.TRANSFORMADOR -> R.drawable.ic_notification_bolt
        QueSugiere.EQUIPO -> R.drawable.ic_menu_admin
        QueSugiere.MEDIDOR, QueSugiere.SERVICIO, QueSugiere.NISE -> R.drawable.ic_menu_medidor
        QueSugiere.CLIENTE -> R.drawable.ic_person
    }
    private fun elegirSugerencia(s: Sugerencia) { dejarDeBuscar(); vm.buscar(s) }
    private fun dejarDeBuscar() {
        if (!b.etBuscar.hasFocus()) return
        b.etBuscar.setText("")
        b.etBuscar.clearFocus()
        cerrarSugerencias()
        (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(b.etBuscar.windowToken, 0)
    }

    // ─── La tarjeta de lo elegido ──

    private fun averia(e: Elegido?) = (e as? Elegido.DeAveria)?.let { x -> vm.averias.value.firstOrNull { it.entidad.caseId == x.id } }
    private fun nombre(e: Elegido): String = when {
        ReglasRotulo.codigo(e.localizacion).isNotEmpty() -> ReglasRotulo.codigo(e.localizacion)
        e is Elegido.DeCalle -> "Calle ${e.pueblo}-${e.calle}"
        e is Elegido.DeAveria -> "Avería ${averia(e)?.entidad?.numero.orEmpty()}"
        else -> "Punto del mapa"
    }

    /** Con qué nombre sale la marca al abrirlo en Google Maps. Igual que `marca` en la web. */
    private fun marca(e: Elegido): String = when {
        e is Elegido.DeAveria -> "Avería #${averia(e)?.entidad?.numero.orEmpty()}"
        e is Elegido.DeMedidor && e.numero.isNotEmpty() -> "Medidor ${e.numero}"
        else -> nombre(e)
    }

    private fun pintarFicha() {
        val e = vm.elegido.value
        alVolver.isEnabled = e != null || b.etBuscar.hasFocus()
        b.tarjeta.isVisible = e != null && calle?.abierta != true
        b.zoom.isVisible = e == null && calle?.abierta != true
        if (e == null) { if (calle?.abierta == true) cerrarCalle(); return }
        val f = vm.ficha.value
        val r = vm.red.value
        val caso = averia(e)
        val figura = (e as? Elegido.DePoste)?.let { p -> r.detalle.postes.firstOrNull { p.l.isNotEmpty() && it["l"] == p.l } ?: r.detalle.postes.firstOrNull { RedDeCalles.metros(it.punto, p.punto) < 2 } }
        val ficha: RedMapa.Ficha = when (e) {
            is Elegido.DePoste -> figura?.let { RedMapa.fichaDe(it.datos) }.let { x -> RedMapa.Ficha(if (e.l.isEmpty()) x?.titulo ?: "Poste" else "Poste ${ReglasRotulo.codigo(e.l)}", Protecciones.conProteccion(x?.renglones.orEmpty(), f.protege)) }
            is Elegido.DeRed -> RedMapa.fichaDe(e.datos).let { x -> if (e.datos["que"] == "equipo") x else RedMapa.Ficha(x.titulo, Protecciones.conProteccion(x.renglones, f.protege)) }
            is Elegido.DeMedidor -> RedMapa.Ficha(if (e.numero.isEmpty()) "Medidor" else "Medidor ${e.numero}", listOf("Localización" to ReglasRotulo.codigo(e.l), "NISE" to e.nise) + f.medidor.servicio?.let { FichaServicio.datosDeRed(it.copy(m = "", s = ""), vm.circuitos) }.orEmpty())
            is Elegido.DeCalle -> {
                val n = e.postes.mapNotNull { it.codigo.drop(3).take(3).toIntOrNull() }
                fun cuenta(x: Int) = if (x == 0) "" else x.toString()
                RedMapa.Ficha("Calle ${e.pueblo}-${e.calle}", listOf("Postes" to if (n.isEmpty()) "" else "${n.size}, del ${n.min()} al ${n.max()}", "Transformadores" to cuenta(e.postes.sumOf { p -> p.equipos.count { it[0] == 'T' } }), "Lámparas" to cuenta(e.postes.sumOf { it.lamparas.size })))
            }
            is Elegido.DeAveria -> {
                val a = caso?.entidad ?: return vm.elegir(null)
                RedMapa.Ficha(caso.titulo, listOf("Avería" to a.numero, "Cliente" to a.cliente.orEmpty(), "Causa" to (a.causa?.ifBlank { null } ?: a.causaClor).orEmpty(), "Circuito" to Protecciones.conNombre(a.aUi().circuito, vm.circuitos), "Atiende" to (a.atendidoPorNombre?.ifBlank { null } ?: a.tecnicoAsignadoNombre).orEmpty()))
            }
            is Elegido.DePunto -> RedMapa.Ficha("Punto del mapa", listOf("Coordenadas" to String.format(java.util.Locale.US, "%.6f, %.6f", e.punto.lat, e.punto.lng)))
        }
        b.tvTitulo.text = ficha.titulo
        val lejos = aqui?.let { RedDeCalles.metros(Coordenada(it.lat, it.lng), e.punto) }?.takeIf { it < 100_000 }?.let { "a ${RedDeCalles.textoDistancia(it)} de ti" }
        b.tvSenas.text = listOfNotNull(caso?.entidad?.direccion?.ifBlank { null } ?: f.direccion, f.pueblo.takeIf { caso == null }, lejos).filter { it.isNotEmpty() }.joinToString(" · ")
        b.tvSenas.isVisible = b.tvSenas.text.isNotEmpty()
        b.btnAntes.isVisible = f.antes != null || f.despues != null
        b.btnDespues.isVisible = b.btnAntes.isVisible
        b.btnAntes.isEnabled = f.antes != null
        b.btnDespues.isEnabled = f.despues != null
        b.btnAntes.alpha = if (f.antes != null) 1f else 0.35f
        b.btnDespues.alpha = if (f.despues != null) 1f else 0.35f
        val c = b.contenidoFicha
        c.removeAllViews()
        if ((e as? Elegido.DePoste)?.exacto == false) c.aviso(getString(R.string.mapa_poste_no_exacto))
        caso?.let { a -> c.addView(chip(a.estado)) }
        val datos = ficha.renglones.filter { it.second.isNotBlank() }
        val medidor = e is Elegido.DeMedidor
        c.pares(if (todosLosDatos || medidor) datos else datos.take(4))
        if (datos.size > 4 && !medidor) c.fila(getString(if (todosLosDatos) R.string.mapa_ver_menos else R.string.mapa_ver_todo), "") { todosLosDatos = !todosLosDatos; pintarFicha() }
        if (e is Elegido.DeMedidor) c.pintarMedidor(e, f.medidor)
        figura?.let { RedMapa.enElPoste(it, r.detalle.trafos + r.detalle.lamparas + r.primaria.equipos) }?.takeIf { it.isNotEmpty() }?.let { l ->
            c.texto(getString(R.string.mapa_en_el_poste), R.style.TextAppearance_Tecni_BodySmall, tenue = true)
            l.forEach { c.texto(it, R.style.TextAppearance_Tecni_TitleSmall) }
        }
        if (e is Elegido.DePoste && e.l.length >= 10) c.pintarServicios(r.medidores.count { it.localizacion.take(10) == e.l.take(10) })
        if (e is Elegido.DeCalle && e.postes.isNotEmpty()) c.opcionesCortas(e.postes.take(200).map { p -> p to (p.codigo.drop(3).take(3).trimStart('0').ifEmpty { "0" } + p.codigo.drop(6).let { if (it.isEmpty() || it == "00") "" else "-$it" }) }, null, vm::elegirPosteDeCalle)
        val seccion = (e as? Elegido.DeRed)?.datos?.get("s") ?: figura?.get("s").orEmpty()
        if (e !is Elegido.DeAveria) vm.averias.value.filter { a ->
            val l = a.entidad.localizacionEfectiva().filter(Char::isDigit)
            a.estado != Estado.RESUELTA && when {
                e is Elegido.DeCalle -> l.startsWith(e.pueblo + e.calle)
                e.localizacion.length >= 10 -> l.take(10) == e.localizacion.take(10)
                else -> seccion.isNotEmpty() && a.entidad.aUi().seccion == seccion
            }
        }.take(4).takeIf { it.isNotEmpty() }?.let { l ->
            c.texto(if (e.localizacion.isNotEmpty() || e is Elegido.DeCalle) getString(R.string.mapa_averias_aqui) else getString(R.string.mapa_averias_sector, seccion), R.style.TextAppearance_Tecni_BodySmall, tenue = true)
            l.forEach { a -> c.fila(a.titulo, a.entidad.numero) { abrirAveria(a.entidad) } }
        }
        b.btnAbrir.isVisible = e is Elegido.DeAveria
        val puedeNueva = e !is Elegido.DeAveria && e !is Elegido.DeCalle
        b.filaNueva.isVisible = puedeNueva
        b.btnNueva.isVisible = vm.registraAverias
        // En una lámpara, en lugar de programar se reporta.
        val lampara = e is Elegido.DeRed && e.datos["que"] == "lampara"
        b.btnProgramar.setText(if (lampara) R.string.mapa_reportar_lampara else R.string.mapa_programar)
        b.btnProgramar.setIconResource(if (lampara) R.drawable.ic_menu_luminarias else R.drawable.ic_calendar)
        b.btnProgramar.isVisible = puedeNueva && if (lampara) vm.reportaLamparas else vm.esJefatura
    }

    private fun chip(e: Estado) = com.google.android.material.chip.Chip(requireContext()).apply {
        text = when (e) { Estado.PENDIENTE -> "Pendiente"; Estado.ASIGNADA -> "Asignada"; Estado.EN_ATENCION -> "En atención"; Estado.RESUELTA -> "Resuelta"; Estado.ANULADA -> "Anulada" }
        isClickable = false
        setChipIconResource(e.icono())
        chipIconTint = ContextCompat.getColorStateList(context, e.sobreFondo())
        chipBackgroundColor = ContextCompat.getColorStateList(context, e.fondo())
        chipStrokeWidth = 0f
        setTextColor(ContextCompat.getColor(context, e.sobreFondo()))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun ViewGroup.pintarMedidor(e: Elegido.DeMedidor, m: FichaMedidor) {
        val s = m.servicio
        if (m.pidiendo) texto("Buscando los demás datos…", tenue = true)
        if (m.sinServidor) texto("Sin conexión con el servidor: faltan los datos del servicio.", tenue = true)
        if (s?.g == true) aviso("Este cliente genera su propia electricidad.", "Puede haber tensión aunque la línea esté abierta.", TonoAviso.PELIGRO)
        if (s?.p == true) aviso("Servicio prioritario.", s.a.ifEmpty { "Alguien ahí depende de la electricidad." })
        if (e.nise.isNotEmpty()) m.cliente.let { quien ->
            if (quien != null) pares(listOf("Cliente" to quien.ifEmpty { "El ICE no tiene el nombre" }))
            else fila("Ver el nombre del cliente", "") {
                viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { if (!vm.pedirCliente(e.nise)) avisar("No se pudo consultar. Toca para repetir.") }
            }
        }
        if (m.alimentacion.isNotEmpty()) {
            texto("Poste y red que lo alimenta", R.style.TextAppearance_Tecni_TitleSmall)
            pares(m.alimentacion)
        }
        if (m.previas.isNotEmpty()) {
            texto("Averías anteriores (${m.previas.size})", R.style.TextAppearance_Tecni_TitleSmall)
            m.previas.take(6).forEach { a -> fila(a.causa?.ifBlank { null } ?: a.causaClor?.ifBlank { null } ?: "Sin causa", "${a.fechaInicioMillis.diaCr().conAnio()} · ${a.numero}") { abrirAveria(a) } }
        }
    }

    /** Los números los da el servidor, y solo al pedirlos. */
    private fun ViewGroup.pintarServicios(n: Int) {
        when (val s = vm.enServicio.value) {
            EnServicio.Sin -> fila(if (n > 0) resources.getQuantityString(R.plurals.mapa_ver_medidores, n, n) else getString(R.string.mapa_ver_medidores_sin), "") { vm.pedirServicios() }
            EnServicio.Pidiendo -> texto(getString(R.string.averia_medidor_busqueda), tenue = true)
            EnServicio.Mal -> fila(getString(R.string.mapa_medidores_mal), "") { vm.pedirServicios() }
            is EnServicio.Lista -> {
                texto(if (s.servicios.isEmpty()) getString(R.string.mapa_sin_medidores) else resources.getQuantityString(R.plurals.mapa_medidores, s.total, s.total), R.style.TextAppearance_Tecni_BodySmall, tenue = true)
                s.servicios.forEach { x -> fila(x.m.ifEmpty { "Sin número" }, "NISE ${x.nise}" + if (x.f.isEmpty()) "" else " · fase ${RedMapa.verFases(x.f)}") { vm.elegirServicio(x) } }
            }
        }
    }

    private fun armarAcciones() {
        fun con(hacer: (Elegido) -> Unit) = View.OnClickListener { vm.elegido.value?.let(hacer) }
        b.btnAbrir.setOnClickListener(con { averia(it)?.let { a -> abrirAveria(a.entidad) } })
        b.btnVerCalle.setOnClickListener(con(::verCalle))
        b.btnIr.setOnClickListener(con { AveriaMapLauncher.show(requireContext(), it.punto.lat, it.punto.lng, marca(it), conStreetView = false) })
        b.btnCopiar.setOnClickListener(con {
            (requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(nombre(it), vm.mensaje(it, nombre(it))))
            avisar(getString(R.string.mapa_copiado))
        })
        b.btnEnviar.setOnClickListener(con { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.mensaje(it, nombre(it))), null)) })
        b.btnNueva.setOnClickListener(con {
            val m = it as? Elegido.DeMedidor
            CasoCompartido.guardar(DatosCompartidos(medidor = m?.numero.orEmpty(), nise = m?.nise.orEmpty(), localizacion = it.localizacion, lat = it.punto.lat, lng = it.punto.lng))
            findNavController().navigate(R.id.nav_averias)
        })
        b.btnProgramar.setOnClickListener(con {
            if (it is Elegido.DeRed && it.datos["que"] == "lampara") {
                LuminariaDeepLink.nuevaEn = it.localizacion.filter(Char::isDigit).take(10)
                findNavController().navigate(R.id.nav_luminarias)
                return@con
            }
            findNavController().navigate(R.id.nuevaProgramacionFragment, bundleOf(NuevaProgramacionFragment.LOCALIZACION to it.localizacion, NuevaProgramacionFragment.LAT to it.punto.lat, NuevaProgramacionFragment.LNG to it.punto.lng))
        })
    }

    private fun abrirAveria(a: AveriaEntity) {
        if (childFragmentManager.findFragmentByTag("detalle") == null && !childFragmentManager.isStateSaved) AveriaDetalleBottomSheet.newInstance(a.aUi()).show(childFragmentManager, "detalle")
    }

    // ─── Street View a la par del mapa ──

    private fun verCalle(e: Elegido) {
        if (!VistaCalleActivity.contar(requireContext())) return VistaCalleActivity.abrirEnGoogleMaps(requireContext(), e.punto.lat, e.punto.lng)
        calle?.mostrar(e.punto, nombre(e), vm.ficha.value.direccion)
        grande = false
        acomodarCalle()
        pintarFicha()
        motor?.ir(e.punto, 18.0)
    }

    private fun acomodarCalle() {
        val abierta = calle?.abierta == true
        b.panel.root.isVisible = abierta
        b.zonaMapa.isVisible = !(abierta && grande)
        b.columnaBuscar.isVisible = !abierta || resources.getBoolean(R.bool.dos_paneles)
        b.panel.btnTamano.setImageResource(if (grande) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
    }

    private fun cerrarCalle() {
        calle?.cerrar()
        grande = false
        motor?.mirada(null, 0f)
        acomodarCalle()
        pintarFicha()
    }

    override fun onResume() { super.onResume(); if (listo && Posicion.hayPermiso(requireContext())) posicion?.seguir() }
    override fun onPause() { posicion?.parar(); super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); if (_b != null) motor?.guardar(outState) }
    @Deprecated("La avisa el sistema") override fun onLowMemory() { @Suppress("DEPRECATION") super.onLowMemory(); motor?.pocaMemoria() }
    override fun onDestroyView() {
        posicion?.parar()
        posicion = null
        motor = null
        calle = null
        listo = false
        _b = null
        super.onDestroyView()
    }

    companion object {
        private const val LOCALIZACION = "localizacion"
        private const val MEDIDOR = "medidor"
        private const val NISE = "nise"
        private const val DIRECCION = "direccion"

        /** Para abrir el mapa en un medidor. */
        fun deMedidor(localizacion: String, medidor: String, nise: String, direccion: String) = bundleOf(LOCALIZACION to localizacion, MEDIDOR to medidor, NISE to nise, DIRECCION to direccion)
    }
}
