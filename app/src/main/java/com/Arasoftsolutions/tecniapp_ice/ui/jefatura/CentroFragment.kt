package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import android.app.Application
import android.content.DialogInterface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isInvisible
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.entities.TecnicoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentCentroBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.grupo
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.fechaHora
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.buscarEn
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ParteCentro(val titulo: String) { RESUMEN("Resumen"), TERRITORIO("Territorio"), SAP("SAP") }

/** Una región, subregión o agencia. [clave]: la de la base. [region]: el id de la suya. */
data class LugarCentro(val clave: String, val id: String, val nombre: String, val region: String = "", val subregion: String = "")

data class EstadoCentro(
    val permitido: Boolean = true, val cargando: Boolean = true, val error: Boolean = false, val parte: ParteCentro = ParteCentro.RESUMEN, val miRegion: String = "",
    val regiones: List<LugarCentro> = emptyList(), val subregiones: List<LugarCentro> = emptyList(), val agencias: List<LugarCentro> = emptyList(),
    /** `nivel/lugar` y el nombre de quien está a cargo. */ val jefes: Map<String, String> = emptyMap(),
    /** Centro, almacén y centro gestor de cada subregión. */ val sap: Map<String, Map<String, String>> = emptyMap(),
    val personas: Int = 0, val solicitudes: Int = 0,
    /** Desde cuándo no responde el servicio de averías del ICE. */ val iceCaidoDesde: Long? = null
) {
    fun subregionesDe(r: LugarCentro) = subregiones.filter { it.region.isEmpty() || mismo(it.region, r.id) || mismo(it.region, r.nombre) }
    fun agenciasDe(r: LugarCentro) = agencias.filter { it.region.isEmpty() || mismo(it.region, r.id) || ReglasZona.region(it.region) == ReglasZona.region(r.nombre) }
    fun jefe(nivel: String, lugar: String) = jefes.entries.firstOrNull { mismo(it.key, "$nivel/$lugar") }?.value
    fun mismaSub(s: LugarCentro, v: String) = v.isNotEmpty() && listOf(s.id, s.nombre).any { Rol.claveSubregion(it) == Rol.claveSubregion(v) }
    private fun mismo(a: String, b: String) = ReglasZona.etiqueta(a) == ReglasZona.etiqueta(b)
}

class CentroViewModel(app: Application) : AndroidViewModel(app) {
    private val _estado = MutableStateFlow(EstadoCentro())
    val estado: StateFlow<EstadoCentro> = _estado
    private val repo = RoomRepository.getInstance(app)

    init { recargar() }

    fun parte(p: ParteCentro) = _estado.update { it.copy(parte = p) }
    fun recargar() { viewModelScope.launch(ErrorReporter.handler) { cargar() } }

    private suspend fun cargar() {
        val yo = FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) }
        if (Rol.de(yo?.rol) != NombreRol.ADMINISTRADOR) return _estado.update { it.copy(permitido = false, cargando = false) }
        _estado.update { it.copy(cargando = true, error = false, miRegion = ReglasZona.region(yo?.region)) }
        try {
            val base = FirebaseDatabase.getInstance("https://tecniapp-ice-datosgenerales.firebaseio.com").reference
            suspend fun leer(nodo: String) = base.child(nodo).get().awaitRtdb(20_000L)
            fun DataSnapshot.t(vararg k: String) = k.firstNotNullOfOrNull { child(it).value?.toString()?.trim()?.ifEmpty { null } }.orEmpty()
            fun lugares(s: DataSnapshot) = s.children.map { n -> LugarCentro(n.key.orEmpty(), n.t("id").ifEmpty { n.key.orEmpty() }, n.t("nombre"), n.t("region_id", "regionId", "region"), n.t("subregion", "subregion_id", "subregionId")) }.filter { it.nombre.isNotEmpty() }.sortedBy { it.nombre }
            val regiones = lugares(leer("regiones"))
            val subregiones = lugares(leer("subregiones"))
            val agencias = lugares(leer("agencias"))
            val jefes = leer("jefaturas").children.flatMap { nivel -> nivel.children.map { "${nivel.key}/${it.key}" to it.t("nombre") } }.filter { it.second.isNotEmpty() }.toMap()
            val sap = leer("cuentasSap").children.associate { s -> s.key.orEmpty() to CUENTAS.associate { (k, _) -> k to s.t(k) } }
            _estado.update { it.copy(cargando = false, regiones = regiones, subregiones = subregiones, agencias = agencias, jefes = jefes, sap = sap) }
            // El resumen se completa después: no detiene lo demás.
            runCatching { FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS).getReference("fuenteIce").get().awaitRtdb(10_000L) }
                .onFailure { if (it is CancellationException) throw it }
                .onSuccess { s -> _estado.update { it.copy(iceCaidoDesde = (s.child("desde").value as? Number)?.toLong()?.takeIf { s.child("ok").value == false }) } }
            if (yo != null) runCatching { PersonalRemoto.lista(yo).size to PersonalRemoto.solicitudes(yo).size }
                .onFailure { if (it is CancellationException) throw it }
                .onSuccess { (p, s) -> _estado.update { it.copy(personas = p, solicitudes = s) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("centro operativo", e)
            _estado.update { it.copy(cargando = false, error = true) }
        }
    }

    suspend fun personal(): List<TecnicoEntity> = repo.observarTecnicos().first()

    /** Lo hace el servidor, que comprueba el rol y lo deja en la bitácora. */
    suspend fun configurar(que: String, datos: Map<String, Any?>) {
        PersonalRemoto.administrar(mapOf("accion" to "configurar", "que" to que) + datos)
        cargar()
        if (que == "agencia" || que == "subregion") viewModelScope.launch(ErrorReporter.handler) { repo.syncCatalogosGenerales() }
    }

    companion object { val CUENTAS = listOf("centro" to "Centro", "almacen" to "Almacén", "centroGestor" to "Centro gestor") }
}

/** Centro operativo: lo que administra la empresa. Mismo contenido que `supervision/Centro.tsx` en la web. */
class CentroFragment : Fragment(R.layout.fragment_centro) {
    private val vm: CentroViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentCentroBinding.bind(view)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.estado.collect { e -> b.progreso.isInvisible = !e.cargando; pintar(b.contenido, e) } }
        }
    }

    private fun pintar(c: LinearLayout, e: EstadoCentro) {
        c.removeAllViews()
        if (!e.permitido) { c.aviso("Solo administración puede ver esta parte.", tono = TonoAviso.INFO); return }
        c.opcionesCortas(ParteCentro.entries.map { it to it.titulo }, e.parte) { vm.parte(it) }
        if (e.error) c.aviso("No se pudieron cargar los datos.", "Revisa la conexión y toca para repetir.", TonoAviso.PELIGRO).setOnClickListener { vm.recargar() }
        when (e.parte) {
            ParteCentro.RESUMEN -> resumen(c, e)
            ParteCentro.TERRITORIO -> territorio(c, e)
            ParteCentro.SAP -> sap(c, e)
        }
    }

    private fun resumen(c: LinearLayout, e: EstadoCentro) {
        fun LinearLayout.ir(titulo: String, nota: String, destino: Int) = fila(titulo, nota) { (activity as? ActivityMain)?.abrirSeccion(destino) }
        val porResolver = when (e.solicitudes) { 0 -> ""; 1 -> "\n1 solicitud por resolver"; else -> "\n${e.solicitudes} solicitudes por resolver" }
        e.iceCaidoDesde?.let { c.aviso("El servicio de averías del ICE no responde.", "Desde el ${fechaHora(it)}. Las averías nuevas no están entrando.", TonoAviso.PELIGRO) }
        c.tarjeta("Personal") {
            ir("Empleados", (if (e.personas > 0) "${e.personas} personas" else "Cuentas, roles y permisos") + porResolver, R.id.nav_personal)
            ir("Planillas y guardias", "Revisar, aprobar, turnos y reglas de jornada", R.id.nav_planillas)
        }
        c.tarjeta("Flota y materiales") {
            ir("Vehículos y calles", "Agregar vehículos y catálogos", R.id.nav_admin)
            ir("Inventario", "Lo que hay en cada camión", R.id.nav_inventario)
        }
        c.tarjeta("Operación") {
            ir("Tablero", "Interrupciones, cumplimiento y rendimiento", R.id.nav_tablero)
            ir("Zonas de atención", "Qué pueblos atiende cada agencia", R.id.nav_zonas)
            ir("Órdenes de trabajo", "Programación de las cuadrillas", R.id.nav_programacion)
        }
        c.tarjeta("Control") {
            ir("Bitácora", "Quién cambió qué y cuándo", R.id.nav_bitacora)
            if (e.agencias.isNotEmpty()) texto("${e.agencias.size} agencias, ${e.subregiones.size} subregiones y ${e.regiones.size} regiones.", tenue = true)
        }
    }

    private fun territorio(c: LinearLayout, e: EstadoCentro) {
        c.texto("Estos nombres salen en la hoja de cada avería. Vale el del lugar más cercano: la agencia y, si no tiene, su subregión.", tenue = true)
        c.boton("Agregar agencia", R.drawable.ic_add) { editarLugar(e, "agencia", null) }
        c.boton("Agregar subregión", R.drawable.ic_add) { editarLugar(e, "subregion", null) }
        e.regiones.forEach { r ->
            val subs = e.subregionesDe(r)
            val suyas = e.agenciasDe(r)
            c.grupo(limpio(r.nombre), "${subs.size} subregiones y ${suyas.size} agencias", ReglasZona.region(r.nombre) == e.miRegion) {
                fun lugar(nivel: String, clave: String, nombre: String, nota: String, editar: (() -> Unit)? = null) {
                    val jefe = "${cargo(nivel)}: ${e.jefe(nivel, clave) ?: "sin asignar"}"
                    fila(nombre, "$nota\n$jefe") {
                        if (editar == null) elegirJefe(nivel, clave, nombre)
                        else MaterialAlertDialogBuilder(requireContext()).setTitle(nombre).setItems(arrayOf("Cambiar la supervisión", "Editar la agencia")) { _, i -> if (i == 0) elegirJefe(nivel, clave, nombre) else editar() }.show()
                    }
                }
                lugar("regiones", ReglasZona.etiqueta(ReglasZona.region(r.nombre)), limpio(r.nombre), "Región")
                subs.forEach { lugar("subregiones", ReglasZona.etiqueta(it.id), limpio(it.nombre), "Subregión") }
                suyas.forEach { a ->
                    val sub = e.subregiones.firstOrNull { e.mismaSub(it, a.subregion) }
                    lugar("agencias", ReglasZona.etiqueta(a.nombre), a.nombre, if (a.subregion.isEmpty()) "Agencia sin subregión" else "Agencia de ${limpio(sub?.nombre ?: a.subregion)}") { editarLugar(e, "agencia", a.copy(region = r.id, subregion = sub?.id.orEmpty())) }
                }
            }
        }
    }

    private fun sap(c: LinearLayout, e: EstadoCentro) {
        c.tarjeta("Cuentas de SAP") {
            texto("El centro gestor se propone al agregar personal; el centro y el almacén acompañan cada descargo.", tenue = true)
            e.subregiones.forEach { s ->
                val x = e.sap.entries.firstOrNull { ReglasZona.etiqueta(it.key) == ReglasZona.etiqueta(Rol.claveSubregion(s.nombre)) }?.value.orEmpty()
                val van = CentroViewModel.CUENTAS.mapNotNull { (k, t) -> x[k]?.ifEmpty { null }?.let { "$t $it" } }
                fila(s.nombre, van.joinToString(" · ").ifEmpty { "Sin configurar" }) { editarSap(s, x) }
            }
        }
        c.tarjeta("Integraciones") {
            texto("Averías del ICE (Aranda)", R.style.TextAppearance_Tecni_TitleSmall)
            texto("Automática: el servidor la consulta cada minuto.", tenue = true)
            texto("SAP", R.style.TextAppearance_Tecni_TitleSmall)
            texto("Por archivo: las órdenes se cargan desde Reglas de jornada, con el listado que se saca de SAP. Los descargos se registran en SAP a mano.", tenue = true)
        }
    }

    private fun elegirJefe(nivel: String, lugar: String, titulo: String) {
        var elegida: TecnicoEntity? = null
        fun datos(p: TecnicoEntity?) = mapOf("nivel" to nivel, "lugar" to lugar, "titulo" to titulo, "cedula" to p?.cedula, "nombre" to p?.nombre)
        dialogo("${cargo(nivel)} de $titulo", { if (elegida == null) error("Elige a la persona de la lista."); vm.configurar("jefatura", datos(elegida)) }, "Dejar sin asignar" to { vm.configurar("jefatura", datos(null)) }) {
            val (caja, campo) = buscador("Persona", "")
            caja.helperText = "Sale en las hojas de avería. El permiso para entrar como jefatura se da en Personal."
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                campo.buscarEn(vm.personal(), { "${it.nombre} · ${it.cedula}" }) { p -> elegida = p; campo.setText(p.nombre, false) }
            }
        }
    }

    private fun editarLugar(e: EstadoCentro, que: String, previo: LugarCentro?) {
        var d = previo ?: LugarCentro("", "", "")
        dialogo(previo?.nombre ?: if (que == "agencia") "Agregar agencia" else "Agregar subregión", {
            if (d.nombre.isBlank()) error("Falta el nombre.")
            if (d.region.isEmpty()) error("Elige la región.")
            vm.configurar(que, mapOf("clave" to d.clave, "nombre" to d.nombre.trim(), "region" to d.region, "subregion" to d.subregion))
        }) {
            if (previo != null) texto("El nombre y la región no se cambian: el personal y los vehículos están guardados con ellos.", tenue = true)
            else campo("Nombre", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, 80) { d = d.copy(nombre = it) }
            val abajo = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            fun subregiones() {
                abajo.removeAllViews()
                val r = e.regiones.firstOrNull { it.id == d.region } ?: return
                if (que == "agencia") abajo.lista("Subregión", listOf("" to "Sin indicar") + e.subregionesDe(r).map { it.id to it.nombre }, d.subregion) { d = d.copy(subregion = it) }
            }
            if (previo == null) lista("Región", e.regiones.map { it.id to it.nombre }, null) { d = d.copy(region = it, subregion = ""); subregiones() }
            addView(abajo)
            subregiones()
        }
    }

    private fun editarSap(s: LugarCentro, previo: Map<String, String>) {
        val d = previo.toMutableMap()
        dialogo("SAP de ${s.nombre}", { vm.configurar("sap", d + ("subregion" to s.id)) }) {
            CentroViewModel.CUENTAS.forEach { (k, titulo) -> campo(titulo, d[k].orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 20) { d[k] = it.trim() } }
        }
    }

    /** Se cierra solo cuando el servidor lo guardó; si no, dice por qué. */
    private fun dialogo(titulo: String, guardar: suspend () -> Unit, otra: Pair<String, suspend () -> Unit>? = null, armar: LinearLayout.() -> Unit) {
        val borde = (24 * resources.displayMetrics.density).toInt()
        val cuerpo = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(borde, borde / 3, borde, 0); armar() }
        val falla = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }.also(cuerpo::addView)
        val v = MaterialAlertDialogBuilder(requireContext()).setTitle(titulo).setView(NestedScrollView(requireContext()).apply { addView(cuerpo) })
            .setPositiveButton(R.string.planilla_guardar, null).setNegativeButton(android.R.string.cancel, null).apply { otra?.let { setNeutralButton(it.first, null) } }.show()
        fun alTocar(cual: Int, accion: suspend () -> Unit) = v.getButton(cual)?.setOnClickListener { b ->
            b.isEnabled = false
            falla.removeAllViews()
            viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                try {
                    accion()
                    v.dismiss()
                    view?.let { Snackbar.make(it, "Cambio guardado", Snackbar.LENGTH_SHORT).show() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalStateException) {
                    b.isEnabled = true
                    falla.aviso(e.message.orEmpty(), tono = TonoAviso.PELIGRO)
                }
            }
        }
        alTocar(DialogInterface.BUTTON_POSITIVE, guardar)
        otra?.let { alTocar(DialogInterface.BUTTON_NEUTRAL, it.second) }
    }

    private fun cargo(nivel: String) = if (nivel == "regiones") "Coordinación" else "Supervisión"
    private fun limpio(n: String) = n.replace(Regex("^(sub)?regi[oó]n\\s+", RegexOption.IGNORE_CASE), "")
}
