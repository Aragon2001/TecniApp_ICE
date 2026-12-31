package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.speech.RecognizerIntent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.navigation.fragment.findNavController
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioItemEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetTramoBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.Cuadrilla
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.common.EvidenciaStore
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.ui.common.SelectorEvidencias
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.campoDeDialogo
import com.Arasoftsolutions.tecniapp_ice.ui.common.evidencias
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.pregunta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.CuadrosRed
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Posicion
import com.Arasoftsolutions.tecniapp_ice.ui.materiales.MaterialMetadataRules
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Registrar o corregir un trabajo de la planilla. Mismo orden, reglas y textos que `EditarLabor.tsx` en la web. */
class TramoSheet : HojaPlanilla(R.layout.sheet_tramo) {

    private val repo by lazy { JornadaRepository.getInstance(requireContext()) }
    private val dia by lazy { LocalDate.parse(requireArguments().getString(DIA)) }
    private var inicio = 0
    private var fin = 0
    private var cuadrilla: Cuadrilla? = null
    private var original: TramoEntity? = null
    private var parametros = ParametrosJornada()

    private val dictado = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val dicho = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@registerForActivityResult
        val campo = view?.let(SheetTramoBinding::bind)?.etDetalle ?: return@registerForActivityResult
        campo.setText(listOf(campo.texto(), dicho).filter { it.isNotBlank() }.joinToString(". "))
        campo.setSelection(campo.length())
    }

    private var contrato: Contrato? = null

    private val catalogo by lazy { CatalogoLabores.de(requireContext()) }
    private var trabajo: TrabajoLabor? = null
    /** Al cambiar de trabajo se conservan el material y las fotos ya puestas. */
    private var anterior: TrabajoLabor? = null
    /** La orden guardada, o de la que salió el trabajo, no se cambia sola hasta que se responda otra cosa. */
    private var ordenFija = false
    /** La persona busca o escribe la orden en vez de tomar la de su trabajo. */
    private var otraOrden = false
    /** Busca la labor por nombre en vez de responder paso a paso. */
    private var buscar = false
    private var listo = false
    private var bajando = false
    private var falloLista = false
    private var tipoElegido = ""
    private var falta: FaltaLabor? = null
    private var ordenes: List<OrdenSap> = emptyList()
    private var circuitos: Map<String, String> = emptyMap()
    private var inventario: List<InventarioItemEntity> = emptyList()
    private var previos: List<MaterialUso> = emptyList()
    private var propia = true
    private var esLabor = true
    private var poniendoOrden = false
    private var buscandoCircuito: Job? = null
    /** Una sola labor para todo lo que falta del día: las horas ya están puestas. */
    private val ratos: List<Intervalo> by lazy { requireArguments().getLongArray(RATOS)?.toList().orEmpty().chunked(2).map { Intervalo(it[0], it[1]) } }
    /** Lo que viene de otro módulo ya tiene su orden: la de la avería o la del circuito de la lámpara. Nula mientras se busca. */
    private var hallada: String? = ""
    private var equipo: SelectorTecnicos? = null
    private val b get() = SheetTramoBinding.bind(requireView())

    private val fotos = SelectorEvidencias(this) { uri, _ -> trabajo = trabajo?.let { it.copy(f = it.f + uri) }; pintarFotos() }
    private val permiso = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) ubicar() else avisar(getString(R.string.planilla_sin_ubicacion))
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetTramoBinding.bind(view)
        val equipo = SelectorTecnicos(b.chipsTecnicos, b.actTecnico).also { equipo = it }
        val esHoy = dia == JornadaRepository.hoy()

        fun pintarHoras() {
            if (ratos.isNotEmpty()) { listOf(b.tilInicio, b.tilFin, b.swEnCurso, b.bloqueHoras, b.bloqueTraslado).forEach { it.isVisible = false }; return }
            b.etInicio.setText(horaTexto(inicio))
            b.etFin.setText(horaTexto(fin))
            b.tilFin.isVisible = !b.swEnCurso.isChecked
            b.bloqueHoras.isVisible = !b.swEnCurso.isChecked
            val (a, z) = rango(dia, inicio, fin)
            val esto = Intervalo(a, z, original?.esAtencion == true, contrato, b.etTrasladoIr.texto().toIntOrNull() ?: 0, b.etTrasladoVolver.texto().toIntOrNull() ?: 0)
            // El traslado solo se reconoce en salidas que no tocan la jornada.
            b.bloqueTraslado.isVisible = contrato == Contrato.P08 && !b.swEnCurso.isChecked &&
                (esto.trasladoAntes + esto.trasladoDespues > 0 || CalculoJornada.reconocidos(listOf(esto.copy(trasladoAntes = 1)), parametros).isNotEmpty())
            b.tvHoras.text = CalculoJornada.clasificar(listOf(esto), parametros).resumen()
            b.tvHorasNota.isVisible = fin <= inicio
            b.tvHorasNota.setText(R.string.planilla_termina_otro_dia)
        }

        b.etInicio.setOnClickListener { elegirHora(inicio, getString(R.string.planilla_hora_inicio)) { inicio = it; pintarHoras() } }
        b.etFin.setOnClickListener { elegirHora(fin, getString(R.string.planilla_hora_fin)) { fin = it; pintarHoras() } }
        b.swEnCurso.setOnCheckedChangeListener { _, _ -> pintarHoras() }
        listOf(b.tilTrasladoIr, b.tilTrasladoVolver).forEach { til -> til.editText?.doAfterTextChanged { til.error = null; pintarHoras() } }
        b.tilDetalle.setEndIconOnClickListener { dictar() }
        b.tilLugar.setEndIconOnClickListener { if (Posicion.hayPermiso(requireContext())) ubicar() else permiso.launch(Posicion.PERMISOS) }
        b.btnFoto.setOnClickListener { fotos.abrir() }
        savedInstanceState?.let {
            trabajo = CatalogoLabores.leerTrabajo(it.getString(TRABAJO))
            anterior = CatalogoLabores.leerTrabajo(it.getString(ANTERIOR))
            ordenFija = it.getBoolean(FIJA)
            otraOrden = it.getBoolean(OTRA)
            buscar = it.getBoolean(BUSCAR)
            tipoElegido = it.getString(TIPO).orEmpty()
        }

        lanzar {
            val yo = repo.trabajador() ?: return@lanzar dismissAllowingStateLoss()
            parametros = repo.parametros()
            contrato = yo.contrato
            val id = requireArguments().getString(ID)
            val t = id?.let { buscado -> repo.tramos(yo.uid, dia, dia).firstOrNull { it.id == buscado } }
            original = t
            if (savedInstanceState != null) {
                inicio = savedInstanceState.getInt(INICIO)
                fin = savedInstanceState.getInt(FIN)
            } else if (t != null) {
                inicio = t.inicio.minutoDelDia()
                fin = t.fin?.minutoDelDia() ?: if (esHoy) ahoraMinuto() else inicio
            } else {
                inicio = requireArguments().getInt(INICIO).takeIf { it >= 0 } ?: parametros.entrada
                fin = requireArguments().getInt(FIN).takeIf { it >= 0 }
                    ?: if (esHoy) maxOf(ahoraMinuto(), inicio) else parametros.salidaDe(dia)
            }
            if (ratos.isNotEmpty()) {
                inicio = ratos[0].inicio.minutoDelDia(); fin = ratos[0].fin.minutoDelDia()
                b.tvTitulo.setText(R.string.planilla_completar_jornada)
                b.tvContexto.isVisible = true
                b.tvContexto.text = duracionTexto(ratos.sumOf { ((it.fin - it.inicio) / CalculoJornada.MINUTO).toInt() }) + ". " + ratos.joinToString(" · ") { "De ${it.inicio.hora()} a ${it.fin.hora()}" }
            }

            esLabor = t == null || t.tipo == TipoTramo.LABOR.name
            propia = t == null || t.id.startsWith("LA_${yo.uid}_")
            previos = CatalogoLabores.leerTrabajo(t?.trabajoJson)?.m.orEmpty()
            if (t != null) {
                b.tvTitulo.text = if (esLabor) getString(R.string.planilla_editar_labor) else t.labor
                b.tvContexto.isVisible = !esLabor
                b.tvContexto.setText(R.string.planilla_viene_de_modulo)
                if (savedInstanceState == null) {
                    b.actLabor.setText(t.labor, false)
                    b.etOrden.setText(t.ordenSap.orEmpty(), false)
                    b.etLugar.setText(t.lugar)
                    b.etDetalle.setText(t.detalle)
                    b.etTrasladoIr.setText(t.trasladoAntes?.toString())
                    b.etTrasladoVolver.setText(t.trasladoDespues?.toString())
                    b.swEnCurso.isChecked = t.fin == null && !requireArguments().getBoolean(TERMINAR)
                    trabajo = CatalogoLabores.leerTrabajo(t.trabajoJson)
                    ordenFija = !t.ordenSap.isNullOrBlank()
                    buscar = esLabor && trabajo == null
                }
                b.btnEliminar.isVisible = true
                b.btnEliminar.setOnClickListener { confirmarEliminar(it, t) }
            }
            b.swEnCurso.isVisible = ratos.isEmpty() && esHoy && (t == null || t.fin == null)
            // Lo que viene de otro módulo se corrige allá; aquí solo las horas y la orden.
            b.bloqueTecnicos.isVisible = esLabor
            b.bloqueCuadrilla.isVisible = esLabor && ratos.isEmpty()
            pintarHoras()

            val companeros = if (savedInstanceState == null) t?.participantesJson else savedInstanceState.getString(TECNICOS)
            TecnicosSerializer.fromJson(companeros).filterNot(yo::es).forEach(equipo::agregar)
            equipo.preparar(repo.tecnicos().filterNot(yo::es))
            val cuadrillas = repo.cuadrillas()
            cuadrilla = cuadrilla ?: cuadrillas.firstOrNull { it.texto == b.actCuadrilla.texto() }
            b.actCuadrilla.buscarEn(cuadrillas, { it.texto }) { cuadrilla = it }
            b.actCuadrilla.doAfterTextChanged { if (it?.toString() != cuadrilla?.texto) cuadrilla = null }
            inventario = repo.materialesDelVehiculo(t?.placa?.ifBlank { null } ?: yo.placa).filter { it.cantidadDisponible > 0 || previos.any { p -> p.codigo == it.codigoMaterial } }
            prepararLabor()
            leerLista()
            listo = true
            if (t != null && !esLabor && t.ordenSap.isNullOrBlank()) buscarOrden(t)
            pintarTrabajo()
            pintarMateriales()
            pintarFotos()
            if (ordenes.isEmpty()) bajarLista()

            b.btnGuardar.setOnClickListener { boton ->
                val labor = b.actLabor.texto()
                val enCurso = b.swEnCurso.isVisible && b.swEnCurso.isChecked
                val (desde, hasta) = rango(dia, inicio, fin)
                val ahora = System.currentTimeMillis()
                if (!b.tilLabor.exigir(!esLabor || trabajo != null || labor.isNotBlank(), R.string.planilla_falta_labor)) return@setOnClickListener
                // Mientras sigue en curso basta con saber qué se está haciendo.
                falta = trabajo?.let(catalogo::faltaEn)?.takeIf { !enCurso || it.campo == "a" || it.campo == "s" }
                if (!b.tilInicio.exigir(desde <= ahora, R.string.planilla_hora_futura)) return@setOnClickListener
                if (!b.tilFin.exigir(enCurso || fin != inicio, R.string.planilla_horas_iguales)) return@setOnClickListener
                if (!b.tilFin.exigir(enCurso || hasta <= ahora + 60_000, R.string.planilla_hora_futura)) return@setOnClickListener
                if (!b.tilCuadrilla.exigir(b.actCuadrilla.texto().isBlank() || cuadrilla != null, R.string.planilla_elige_cuadrilla)) return@setOnClickListener
                if (falta != null) { pintarTrabajo(); irAFalta(); return@setOnClickListener }
                if (!b.tilOrden.exigir(b.etOrden.texto().all(Char::isDigit), R.string.planilla_orden_invalida)) return@setOnClickListener
                if (!b.tilDetalle.exigir(enCurso || trabajo?.let(catalogo::pideDetalle) != true || b.etDetalle.texto().isNotBlank(), R.string.planilla_falta_detalle)) return@setOnClickListener
                val listo = trabajo?.let(catalogo::limpio)
                val nombre = listo?.let { catalogo.nombreDe(it.a, it.s) } ?: labor
                val ir = b.etTrasladoIr.texto().ifBlank { "0" }.toInt()
                val volver = b.etTrasladoVolver.texto().ifBlank { "0" }.toInt()
                listOf(b.tilTrasladoIr to ir, b.tilTrasladoVolver to volver).firstOrNull { it.second > parametros.trasladoMaximo }?.let { (til, _) ->
                    til.error = "Máximo ${parametros.trasladoMaximo} minutos."
                    return@setOnClickListener
                }
                guardarYCerrar(boton) {
                    val base = t ?: TramoEntity(
                        id = JornadaRepository.nuevoIdLabor(yo.uid), uid = yo.uid, dia = dia.toString(),
                        inicio = desde, fin = null, tipo = TipoTramo.LABOR.name, labor = nombre
                    )
                    val nuevo = base.copy(
                        inicio = desde, fin = if (enCurso) null else hasta, labor = if (esLabor) nombre else base.labor,
                        ordenSap = b.etOrden.texto().ifBlank { null }?.takeUnless { t != null && t.ordenSap.isNullOrBlank() && it == hallada }, detalle = b.etDetalle.texto().ifBlank { null },
                        lugar = if (!esLabor) base.lugar else b.etLugar.texto().takeIf { it.isNotBlank() && listo?.let(catalogo::deOficina) != true },
                        trabajoJson = if (esLabor) listo?.let(CatalogoLabores::escribir) else base.trabajoJson,
                        participantesJson = if (esLabor) TecnicosSerializer.toJson(listOf(yo.comoTecnico()) + equipo.lista)
                        else base.participantesJson,
                        trasladoAntes = ir.takeIf { it > 0 }, trasladoDespues = volver.takeIf { it > 0 }
                    ).let {
                        // Agregar solo el traslado o la orden no la desconecta del caso: seguirá recibiendo sus cambios.
                        val igual = t != null && !esLabor && it.copy(trasladoAntes = t.trasladoAntes, trasladoDespues = t.trasladoDespues, ordenSap = t.ordenSap) == t
                        if (igual) it else it.copy(editado = true)
                    }
                    if (ratos.isEmpty()) repo.guardarTramo(nuevo) else repo.completarJornada(nuevo, ratos)
                    cuadrilla?.let { c ->
                        repo.invitarCuadrilla(
                            TipoTramo.LABOR, nuevo.id, nuevo.labor, nuevo.lugar, c.placa, nuevo.inicio, nuevo.fin
                        )
                    }
                    if (enCurso) AvisoLaborEnCurso.mostrar(requireContext(), nuevo)
                    else if (t?.fin == null && t != null) AvisoLaborEnCurso.quitar(requireContext())
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(INICIO, inicio)
        outState.putInt(FIN, fin)
        outState.putString(TRABAJO, trabajo?.let(CatalogoLabores::escribir))
        outState.putString(ANTERIOR, anterior?.let(CatalogoLabores::escribir))
        outState.putBoolean(FIJA, ordenFija)
        outState.putBoolean(OTRA, otraOrden)
        outState.putBoolean(BUSCAR, buscar)
        outState.putString(TIPO, tipoElegido)
        outState.putString(TECNICOS, equipo?.lista?.ifEmpty { null }?.let(TecnicosSerializer::toJson))
    }

    // ─── Qué se hizo ────────────────────────────────────────────────────────

    private class Opcion(val texto: String, val nota: String, val alElegir: () -> Unit)

    /** Las órdenes que ya están en el teléfono. */
    private suspend fun leerLista() {
        val labores = repo.labores().sortedByDescending { it.ultimoUso }
        ordenes = OrdenesSap.lista(requireContext())
        circuitos = repo.circuitos()
        val opciones = catalogo.elegibles.map { l -> Opcion(l.texto, l.nota) { elegir(l.a, l.s) } } + labores.filterNot { it.id.startsWith("base_") }.map { l ->
            Opcion(l.nombre, (listOfNotNull(l.categoria.ifBlank { null }?.takeIf { it != "Orden SAP" }, l.ordenSap?.let { "Orden SAP $it" }) + l.circuito.orEmpty().split(",").filter(String::isNotEmpty).map(::nombreDeCircuito)).joinToString(" · ")) {
                val orden = l.ordenSap?.ifBlank { null }
                val o = ordenes.firstOrNull { it.orden == orden }
                if (o != null) desdeOrden(o) else { b.actLabor.setText(l.nombre, false); ponerOrden(orden); ordenFija = orden != null }
            }
        }
        b.actLabor.buscarEn(opciones, { listOf(it.texto, it.nota).filter(String::isNotBlank).joinToString(" · ") }) { it.alElegir() }
    }

    /** Sin órdenes en el teléfono se bajan aquí mismo, sin tener que salir y volver a entrar. */
    private fun bajarLista() {
        if (bajando) return
        bajando = true; falloLista = false
        pintarOrden()
        lanzar {
            val bien = try { repo.actualizarCatalogo(forzar = true); true } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            leerLista()
            bajando = false; falloLista = !bien && ordenes.isEmpty()
            pintarCircuito()
        }
    }

    private fun prepararLabor() {
        b.actLabor.doAfterTextChanged { b.tilLabor.error = null; if (listo && trabajo == null) verDatos() }
        // Vacío, al tocarlo se ven primero las de este trabajo.
        b.etOrden.setOnClickListener { if (b.etOrden.texto().isBlank()) b.etOrden.showDropDown() }
        b.etOrden.doAfterTextChanged { if (!poniendoOrden) otraOrden = true; notaDeOrden() }
        b.etDetalle.doAfterTextChanged { b.tilDetalle.error = null }
        b.etLugar.doAfterTextChanged { b.tilLugar.error = null; buscarCircuito() }
        b.actMaterial.buscarEn(inventario, { "${it.descripcionMaterial} · ${it.codigoMaterial}" }) { m ->
            b.actMaterial.setText("", false)
            val ya = trabajo?.m?.firstOrNull { it.codigo == m.codigoMaterial }
            pedirCantidad(ya ?: MaterialUso(m.codigoMaterial, m.descripcionMaterial, 1))
        }
    }

    /** Primero las de este trabajo; al escribir se buscan todas. */
    private fun prepararOrdenes(posibles: List<OrdenSap>) {
        val suyas = posibles.mapTo(HashSet()) { it.orden }
        b.etOrden.buscarEn(posibles + ordenes.filterNot { it.orden in suyas }, { o -> (listOf(o.nombre, "Orden ${o.orden}") + o.circuitos.map(::nombreDeCircuito)).joinToString(" · ") }) { o ->
            if (esLabor && trabajo == null) desdeOrden(o) else { otraOrden = true; ponerOrden(o.orden); notaDeOrden() }
        }
    }

    /** La orden ya dice qué trabajo es y en qué circuito. */
    private fun desdeOrden(o: OrdenSap) {
        b.actLabor.setText(o.nombre, false)
        ponerOrden(o.orden)
        ordenFija = true; otraOrden = false
        catalogo.trabajoDeOrden(o)?.let { conLoPuesto(it.a, it.s, it.ct) } ?: verDatos()
    }

    /** Cada respuesta borra las que dependían de ella. */
    private fun responder(cambio: () -> Unit) { ordenFija = false; otraOrden = false; falta = null; cambio(); pintarTrabajo() }
    private fun elegir(a: String, s: String?) { ordenFija = false; otraOrden = false; conLoPuesto(a, s, null) }
    private fun olvidar() { if (trabajo != null) anterior = trabajo; trabajo = null; b.actLabor.setText("", false); ponerOrden(null) }

    private fun conLoPuesto(a: String, s: String?, ct: String?) {
        val p = trabajo ?: anterior
        trabajo = TrabajoLabor(a, s, m = p?.m.orEmpty(), f = p?.f.orEmpty(), ct = ct ?: p?.ct, sc = p?.sc.takeIf { ct == null })
        falta = null
        pintarTrabajo(); pintarMateriales(); pintarFotos(); buscarCircuito()
    }

    private fun ponerOrden(orden: String?) {
        if (b.etOrden.texto() == orden.orEmpty()) return
        poniendoOrden = true
        b.etOrden.setText(orden.orEmpty(), false)
        poniendoOrden = false
    }

    private fun buscarOrden(t: TramoEntity) {
        hallada = null
        lanzar {
            val orden = OrdenesSap.enTramos(requireContext(), listOf(t)).first().ordenSap.orEmpty()
            hallada = orden
            if (orden.isNotEmpty() && !otraOrden && b.etOrden.texto().isBlank()) ponerOrden(orden)
            pintarOrden()
        }
    }

    private fun notaDeOrden() {
        val o = b.etOrden.texto()
        b.tilOrden.error = null
        b.tilOrden.helperText = ordenes.firstOrNull { it.orden == o }?.nombre
            ?: if (!esLabor && o.isBlank()) getString(R.string.planilla_orden_buscala, CatalogoLabores.sinOrden(original?.tipo.orEmpty()))
            else if (ordenes.isEmpty() && (bajando || falloLista)) getString(R.string.planilla_orden_escribir) else catalogo.ayudaDeOrden(trabajo, ordenes)
    }

    private fun pintarTrabajo() {
        val x = trabajo
        val a = x?.let { catalogo.actividadDe(it.a) }
        val proceso = a?.proceso ?: tipoElegido
        b.tilLabor.isVisible = esLabor && x == null && buscar
        b.cajaTrabajo.apply {
            removeAllViews()
            if (!esLabor) return@apply
            if (buscar && x == null) {
                boton(getString(R.string.planilla_paso_a_paso), R.drawable.ic_arrow_back) { buscar = false; tipoElegido = ""; responder(::olvidar) }
                return@apply
            }
            fun de(l: List<Actividad>) = l.map { Triple(it.id, it.nombre, "") }
            pregunta(getString(R.string.planilla_paso_tipo), catalogo.procesos.map { Triple(it.first, it.second, "") }, proceso, { tipoElegido = ""; buscar = false; responder(::olvidar) }) { tipoElegido = it; pintarTrabajo(); alInicio() }
            if (proceso.isEmpty()) { boton(getString(R.string.planilla_buscar_nombre), R.drawable.ic_search) { buscar = true; pintarTrabajo() }; return@apply }
            pregunta(getString(R.string.planilla_paso_actividad), de(catalogo.actividades.filter { it.proceso == proceso }), x?.a, { tipoElegido = proceso; buscar = false; responder(::olvidar) }) { elegir(it, null); alInicio() }
            if (a != null && a.modulo == null && a.subs.isNotEmpty())
                pregunta(getString(R.string.planilla_paso_sub), de(a.subs), x.s, { responder { trabajo = trabajo?.copy(s = null) } }) { s -> responder { trabajo = trabajo?.copy(s = s) }; alInicio() }
            a?.modulo?.let { m ->
                val averias = m == "averias"
                aviso("", getString(if (averias) R.string.planilla_va_en_averia else R.string.planilla_va_en_luminaria), TonoAviso.INFO)
                boton(getString(if (averias) R.string.planilla_ir_averias else R.string.planilla_ir_luminarias)) {
                    findNavController().navigate(if (averias) R.id.nav_averias else R.id.nav_luminarias)
                    dismissAllowingStateLoss()
                }
            }
        }
        verDatos()
        pintarCampos()
    }

    /** Lo demás aparece cuando ya se sabe qué trabajo es. */
    private fun verDatos() {
        val x = trabajo
        val aparte = x?.let { catalogo.actividadDe(it.a)?.modulo } != null
        val elegido = !esLabor || (x?.let(catalogo::trabajoElegido) ?: b.actLabor.texto().isNotBlank())
        b.bloqueDatos.isVisible = elegido && !aparte
        b.btnGuardar.isVisible = elegido && !aparte
        b.bloqueExtra.isVisible = x != null
        b.tilLugar.isVisible = esLabor && (x == null || !catalogo.deOficina(x))
    }

    /** La pregunta que sigue queda a la vista. */
    private fun alInicio() { (view as? androidx.core.widget.NestedScrollView)?.let { it.post { it.smoothScrollTo(0, 0) } } }

    private fun LinearLayout.rotulo(t: String) { texto(t, R.style.TextAppearance_Tecni_TitleSmall).setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, 0) }
    private fun ViewGroup.errorDe(campo: String) {
        falta?.takeIf { it.campo == campo }?.let { f -> texto(f.mensaje).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.error)); tag = FALTA } }
    }

    /** Los datos de ese trabajo y, aparte, el circuito y la orden, para no perder lo que se está escribiendo. */
    private fun pintarCampos() {
        val caja = b.cajaCampos
        caja.removeAllViews()
        pintarCircuito()
        val x = trabajo ?: return
        catalogo.camposDe(x).forEach { c ->
            val valor = x.d[c.id].orEmpty()
            fun poner(v: String) { trabajo = trabajo?.let { it.copy(d = it.d + (c.id to v)) }; if (falta?.campo == c.id) falta = null }
            val error = falta?.takeIf { it.campo == c.id }?.mensaje
            fun marcar(til: TextInputLayout) { if (error != null) { til.error = error; til.tag = FALTA } }
            when {
                c.opciones.isEmpty() -> marcar(caja.campo(c.nombre, valor, if (c.numero) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 120) { poner(it) })
                c.opciones.size > 7 -> marcar(caja.lista(c.nombre, listOf("" to getString(R.string.planilla_sin_indicar)) + c.opciones.map { it to it }, valor) { poner(it); pintarCampos() })
                else -> {
                    caja.rotulo(c.nombre)
                    caja.opcionesCortas(c.opciones.map { it to it }, valor) { poner(if (it == valor) "" else it); pintarCampos() }
                    caja.errorDe(c.id)
                }
            }
        }
    }

    private fun nombreDeCircuito(c: String) = listOfNotNull(c, circuitos[c]).joinToString(" ")

    private fun pintarCircuito() {
        val x = trabajo
        b.tilLugar.helperText = x?.ct?.let { c -> "Circuito ${nombreDeCircuito(c)}" + x.sc?.ifBlank { null }?.let { ", sección $it" }.orEmpty() }
        b.cajaCircuito.removeAllViews()
        if (x != null) {
            val suyos = catalogo.circuitosPara(x.a, x.s, ordenes)
            val todos = listOfNotNull(x.ct?.takeIf { it.isNotBlank() && it !in suyos }) + suyos
            if (suyos.size > 1) b.cajaCircuito.lista(getString(R.string.planilla_circuito), todos.map { it to nombreDeCircuito(it) }, x.ct) { c ->
                ordenFija = false; otraOrden = false; trabajo = trabajo?.copy(ct = c, sc = null); pintarCircuito()
            }
        }
        pintarOrden()
    }

    /** Con una sola orden se pone sola; con varias se elige; sin ninguna se busca o se escribe. */
    private fun pintarOrden() {
        val x = trabajo
        val posibles = if (original?.tipo == TipoTramo.LUMINARIA.name) catalogo.ordenesPara("Mantener_Alumbrado", null, null, ordenes) else x?.let { catalogo.ordenesPara(it.a, it.s, it.ct, ordenes) }.orEmpty()
        if (x != null && !ordenFija && !otraOrden) ponerOrden(catalogo.ordenQueQueda(b.etOrden.texto(), posibles))
        val puesta = b.etOrden.texto()
        val pideCircuito = x != null && catalogo.faltaCircuito(x, ordenes)
        val conocida = !esLabor && !otraOrden && puesta.isNotBlank()
        val buscando = !esLabor && !otraOrden && hallada == null
        val campo = if (conocida || buscando) false else x == null || otraOrden || if (puesta.isNotBlank()) posibles.none { it.orden == puesta } else !pideCircuito && posibles.isEmpty()
        b.tilOrden.isVisible = campo
        b.cajaOrden.apply {
            removeAllViews()
            if (ordenes.isEmpty() && bajando) aviso("", getString(R.string.planilla_bajando_ordenes), TonoAviso.INFO)
            else if (ordenes.isEmpty() && falloLista) {
                aviso("", getString(R.string.planilla_sin_bajar_ordenes))
                boton(getString(R.string.planilla_reintentar), R.drawable.ic_refresh) { bajarLista() }
            }
            if (campo) return@apply
            if (buscando) texto(getString(R.string.planilla_buscando_orden), tenue = true)
            else if (conocida) pregunta(getString(R.string.planilla_orden_sap), listOf(Triple(puesta, puesta, ordenes.firstOrNull { it.orden == puesta }?.nombre.orEmpty())), puesta, { otraOrden = true; ponerOrden(null); pintarOrden() }) {}
            else if (puesta.isBlank() && pideCircuito) texto(getString(R.string.planilla_elige_circuito), tenue = true)
            else pregunta(getString(R.string.planilla_orden_sap), posibles.map { Triple(it.orden, it.orden, it.nombre) }, puesta,
                if (posibles.size > 1) ({ ordenFija = false; ponerOrden(null); pintarOrden() }) else null) { ponerOrden(it); pintarOrden() }
        }
        b.cajaOtraOrden.apply {
            removeAllViews()
            if (x != null && (!campo || (otraOrden && posibles.isNotEmpty())))
                boton(getString(if (otraOrden) R.string.planilla_volver_ordenes else R.string.planilla_otra_orden)) { ordenFija = false; otraOrden = !otraOrden; pintarOrden() }
        }
        if (campo) prepararOrdenes(posibles)
        notaDeOrden()
    }

    /** El circuito sale de la localización, con la red del mapa del ICE. */
    private fun buscarCircuito() {
        buscandoCircuito?.cancel()
        val lugar = b.etLugar.texto()
        if (trabajo == null || lugar.count(Char::isDigit) < 10) return
        buscandoCircuito = lanzar {
            delay(500)
            val p = try { CuadrosRed.circuitoDe(requireContext(), lugar) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (p != null && p.circuito.isNotEmpty()) { trabajo = trabajo?.copy(ct = p.circuito, sc = p.seccion.ifBlank { null }); pintarCircuito() }
        }
    }

    private fun ubicar() {
        b.tilLugar.isEnabled = false
        lanzar {
            val u = Posicion.ahora(requireContext())
            val p = u?.let { try { CuadrosRed.posteCerca(requireContext(), Coordenada(it.lat, it.lng)) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
            b.tilLugar.isEnabled = true
            when {
                u == null -> avisar(getString(R.string.planilla_sin_ubicacion))
                p == null -> b.tilLugar.error = getString(R.string.planilla_sin_poste)
                else -> {
                    b.etLugar.setText(p.localizacion)
                    buscandoCircuito?.cancel()
                    trabajo = trabajo?.let { it.copy(ct = p.circuito.ifBlank { it.ct }, sc = p.seccion.ifBlank { null }) }
                    pintarCircuito()
                }
            }
        }
    }

    private fun irAFalta() {
        val v = view?.findViewWithTag<View>(FALTA) ?: return
        v.post { v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height)) }
    }

    // ─── Materiales y fotos ─────────────────────────────────────────────────

    private fun pintarMateriales() {
        val b = b
        b.chipsMateriales.removeAllViews()
        b.tilMaterial.isVisible = propia
        b.tilMaterial.isEnabled = inventario.isNotEmpty()
        b.tilMaterial.helperText = if (inventario.isEmpty()) getString(R.string.planilla_sin_inventario) else null
        trabajo?.m.orEmpty().forEach { m ->
            val sello = m.selloNumero?.ifBlank { null }?.let { " · " + getString(R.string.material_sello_detalle, it) }.orEmpty()
            b.chipsMateriales.addView(fichaQuitable(b.chipsMateriales, "${m.cantidad} × ${m.descripcion.ifBlank { m.codigo }}$sello") { ponerMaterial(m.copy(cantidad = 0)) }.apply {
                isCloseIconVisible = propia
                if (propia) setOnClickListener { pedirCantidad(m) }
            })
        }
    }

    private fun ponerMaterial(m: MaterialUso) {
        trabajo = trabajo?.let { x ->
            x.copy(m = if (m.cantidad <= 0) x.m.filterNot { it.codigo == m.codigo } else if (x.m.any { it.codigo == m.codigo }) x.m.map { if (it.codigo == m.codigo) m else it } else x.m + m)
        }
        pintarMateriales()
    }

    /** Lo que esta labor ya había descontado sigue contando como disponible para ella. */
    private fun pedirCantidad(m: MaterialUso) {
        val hay = (inventario.firstOrNull { it.codigoMaterial == m.codigo }?.cantidadDisponible ?: 0.0).toInt() + previos.filter { it.codigo == m.codigo }.sumOf { it.cantidad }
        val (vista, campo) = campoDeDialogo(getString(R.string.planilla_cantidad_de, hay), InputType.TYPE_CLASS_NUMBER, m.cantidad.toString())
        MaterialAlertDialogBuilder(requireContext()).setTitle(m.descripcion.ifBlank { m.codigo }).setView(vista)
            .setNegativeButton(R.string.planilla_volver, null)
            .setPositiveButton(R.string.planilla_agregar_material) { _, _ ->
                val n = campo.texto().toIntOrNull() ?: 0
                if (n !in 1..hay) avisar(getString(R.string.planilla_cantidad_invalida))
                else if (MaterialMetadataRules.requiresSealNumber(m.codigo, m.descripcion)) pedirSello(m.copy(cantidad = n))
                else ponerMaterial(m.copy(cantidad = n))
            }.show()
    }

    private fun pedirSello(m: MaterialUso) {
        val (vista, campo) = campoDeDialogo(getString(R.string.material_sello_numero_hint), InputType.TYPE_CLASS_TEXT, m.selloNumero.orEmpty())
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.material_sello_numero_title).setView(vista)
            .setNegativeButton(R.string.planilla_volver, null)
            .setPositiveButton(R.string.planilla_agregar_material) { _, _ ->
                val n = campo.texto()
                if (n.isBlank()) avisar(getString(R.string.material_sello_numero_error)) else ponerMaterial(m.copy(selloNumero = n))
            }.show()
    }

    private fun pintarFotos() {
        if (view == null) return
        b.fotos.evidencias(this, trabajo?.f.orEmpty()) { uri ->
            EvidenciaStore.olvidar(requireContext(), uri)
            trabajo = trabajo?.let { it.copy(f = it.f - uri) }
            pintarFotos()
        }
    }

    private fun confirmarEliminar(boton: View, t: TramoEntity) {
        val minutos = ((t.fin ?: t.inicio) - t.inicio) / CalculoJornada.MINUTO
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.planilla_eliminar)
            .setMessage(getString(R.string.planilla_eliminar_mensaje, t.labor, duracionTexto(minutos.toInt())))
            .setNegativeButton(R.string.planilla_conservar, null)
            .setPositiveButton(R.string.planilla_quitar_si) { _, _ ->
                guardarYCerrar(boton) {
                    repo.eliminarTramo(t)
                    if (t.fin == null) AvisoLaborEnCurso.quitar(requireContext())
                }
            }.show()
    }

    private fun dictar() {
        try {
            dictado.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CR")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.planilla_detalle))
            )
        } catch (_: ActivityNotFoundException) {
            avisar(getString(R.string.planilla_sin_dictado))
        }
    }

    companion object {
        private const val DIA = "dia"
        private const val ID = "id"
        private const val INICIO = "inicio"
        private const val FIN = "fin"
        private const val RATOS = "ratos"
        private const val TERMINAR = "terminar"
        private const val TRABAJO = "trabajo"
        private const val ANTERIOR = "anterior"
        private const val FIJA = "fija"
        private const val OTRA = "otra"
        private const val BUSCAR = "buscar"
        private const val TIPO = "tipo"
        private const val TECNICOS = "tecnicos"
        private const val FALTA = "falta"

        fun nueva(dia: LocalDate, inicio: Long?, fin: Long?) = TramoSheet().apply {
            arguments = bundleOf(DIA to dia.toString(), INICIO to (inicio?.minutoDelDia() ?: -1), FIN to (fin?.minutoDelDia() ?: -1))
        }

        /** Una labor para cada rato vacío del día. */
        fun completar(dia: LocalDate, ratos: List<Intervalo>) = TramoSheet().apply { arguments = bundleOf(DIA to dia.toString(), INICIO to -1, FIN to -1, RATOS to ratos.flatMap { listOf(it.inicio, it.fin) }.toLongArray()) }

        /** Para terminar una labor en curso a la que le faltan datos. */
        fun terminar(dia: LocalDate, id: String) = TramoSheet().apply { arguments = bundleOf(DIA to dia.toString(), ID to id, TERMINAR to true) }

        fun editar(dia: LocalDate, id: String) = TramoSheet().apply { arguments = bundleOf(DIA to dia.toString(), ID to id) }
    }
}
