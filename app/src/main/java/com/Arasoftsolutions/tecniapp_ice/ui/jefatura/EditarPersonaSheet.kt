package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Permisos
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.casilla
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.buscarEn
import com.google.android.material.textfield.TextInputLayout

/** Lo escrito en el formulario; se conserva al girar el teléfono. */
internal class BorradorPersona : ViewModel() { var datos: Map<String, String>? = null }

/** Agregar o editar una persona. Mismos campos, orden y textos que `Editar` en `Empleados.tsx` de la web. */
class EditarPersonaSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: PersonalViewModel by viewModels({ requireParentFragment() })
    private val borrador: BorradorPersona by viewModels()
    private var cajaPermisos: LinearLayout? = null
    private val campos = mutableMapOf<String, TextInputLayout>()
    private var d: Map<String, String>
        get() = borrador.datos.orEmpty()
        set(v) { borrador.datos = v }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFormularioBinding.bind(view)
        val uid = arguments?.getString(UID)
        val p = uid?.let { vm.persona(it) ?: return dismiss() }
        val yo = vm.estado.value.yo ?: return dismiss()
        if (borrador.datos == null) d = p?.let { x ->
            val apellidos = x.apellidos.split(' ', limit = 2)
            CAMPOS.associateWith { x[it] } + mapOf("primer_apellido" to x["primer_apellido"].ifEmpty { apellidos[0] }, "segundo_apellido" to x["segundo_apellido"].ifEmpty { apellidos.getOrElse(1) { "" } }, "rol" to x.rol.clave)
        } ?: (CAMPOS.associateWith { "" } + yo.lugar().let { l ->
            val region = ReglasZona.region(l.region)
            mapOf("region" to region, "region_nombre" to region, "subregion" to SubregionNormalizer.canonicalIdOrSelf(yo.subregion ?: l.subregion).orEmpty(), "subregion_nombre" to l.subregion.orEmpty(), "rol" to NombreRol.TECNICO.clave)
        })
        b.btnCerrar.setOnClickListener { dismiss() }
        b.tvTitulo.text = if (p != null) "Editar datos" else "Agregar persona"
        b.btnGuardar.text = if (p != null) "Guardar" else "Agregar"
        pintar(b.contenido, p)
        b.btnGuardar.setOnClickListener { boton ->
            val sinCuenta = p?.sinCuenta == true || (p == null && d["email"].isNullOrBlank())
            val fallas = Ficha.revisar(d, !sinCuenta)
            campos.forEach { (k, c) -> c.error = fallas[k] }
            fallas.keys.firstNotNullOfOrNull { campos[it] }?.let { c -> c.requestChildFocus(c, c); return@setOnClickListener }
            guardarYCerrar(boton) {
                val r = vm.guardar(uid, d.mapValues { it.value.trim() }, sinCuenta)
                val raiz = requireParentFragment().requireView()
                val mensaje = if (p != null) "Datos guardados" else if (r["correo"] == false) "La cuenta se creó, pero el correo de invitación no salió. Reenvíalo desde su ficha." else if (sinCuenta) "Asignación guardada" else "Persona agregada"
                com.google.android.material.snackbar.Snackbar.make(raiz, mensaje, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun poner(vararg c: Pair<String, String>) { d = d + c }

    private fun pintar(c: LinearLayout, p: Persona?) {
        val e = vm.estado.value
        val yo = e.yo ?: return
        val mio = p?.uid == yo.uid
        c.removeAllViews()
        campos.clear()
        fun escribir(k: String, titulo: String, tipo: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, nota: String? = null) =
            c.campo(titulo, d[k].orEmpty(), tipo, 120, nota) { poner(k to it) }.also { campos[k] = it }
        if (p == null) c.texto("Con su correo recibe una invitación para elegir su contraseña. Sin correo queda asignada y toma este lugar al registrarse con su cédula.", tenue = true)
        escribir("nombre", "Nombre")
        escribir("primer_apellido", "Primer apellido")
        escribir("segundo_apellido", "Segundo apellido")
        escribir("cedula", "Cédula", InputType.TYPE_CLASS_NUMBER)
        if (p?.sinCuenta != true) escribir("email", if (p == null) "Correo (opcional)" else "Correo", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, if (p != null) "Es el de ingreso; no se puede cambiar." else null).isEnabled = p == null
        escribir("telefono", "Teléfono", InputType.TYPE_CLASS_PHONE)

        val cat = e.catalogos
        val region = Ficha.region(cat.regiones, d["region_nombre"].orEmpty().ifEmpty { d["region"].orEmpty() })
        val sub = Ficha.subregion(cat.subregiones, d["subregion"].orEmpty()) ?: Ficha.subregion(cat.subregiones, d["subregion_nombre"].orEmpty())
        val sinLugar = arrayOf("agencia" to "", "agencia_id" to "", "placaVehiculo" to "")
        if (Rol.esAdministrador(yo.rol)) c.lista("Región", cat.regiones.map { it to it.nombre }, region) { r ->
            val nombre = ReglasZona.region(r.nombre)
            poner("region" to nombre, "region_nombre" to nombre, "subregion" to "", "subregion_nombre" to "", *sinLugar)
            c.post { if (isAdded) pintar(c, p) }
        }
        if (Rol.esAdministrador(yo.rol) || Rol.esCoordinador(yo.rol)) {
            val suyas = cat.subregiones.filter { s -> region == null || s.regionId.isBlank() || ReglasZona.etiqueta(s.regionId) == ReglasZona.etiqueta(region.id) || ReglasZona.etiqueta(s.regionId) == ReglasZona.etiqueta(region.nombre) }
            c.lista("Subregión", suyas.map { it to it.nombre }, sub) { s ->
                poner("subregion" to SubregionNormalizer.canonicalIdOrSelf(s.nombre).orEmpty(), "subregion_nombre" to s.nombre, *sinLugar)
                c.post { if (isAdded) pintar(c, p) }
            }
        }
        val agencias = Ficha.agenciasDe(cat.agencias, sub)
        val suya = agencias.firstOrNull { it.id == d["agencia_id"] } ?: agencias.firstOrNull { it.nombre.equals(d["agencia"], true) }
        // Una agencia que ya no está en el catálogo se sigue mostrando.
        campos["agencia"] = c.lista("Agencia", agencias.map { it to it.nombre }, suya) { a -> poner("agencia" to a.nombre, "agencia_id" to a.id) }
            .also { if (suya == null && !d["agencia"].isNullOrEmpty()) it.editText?.setText(d["agencia"]) }
        val (_, placa) = c.buscador("Vehículo", d["placaVehiculo"].orEmpty().ifEmpty { "Sin vehículo" })
        placa.setSelectAllOnFocus(true)
        placa.setOnFocusChangeListener { _, tiene -> if (!tiene) placa.setText(d["placaVehiculo"].orEmpty().ifEmpty { "Sin vehículo" }, false) }
        lanzar {
            val lista = listOf("" to "") + vm.vehiculos(d["subregion"].orEmpty())
            fun nombre(v: Pair<String, String>) = v.first.ifEmpty { "Sin vehículo" }
            placa.buscarEn(lista, { v -> listOf(nombre(v), v.second).filter { it.isNotEmpty() }.joinToString(" · ") }) { v ->
                poner("placaVehiculo" to v.first)
                placa.setText(nombre(v), false)
                placa.clearFocus()
            }
        }
        val actual = Rol.de(d["rol"])
        val roles = NombreRol.values().filter { it in Rol.rolesQueDa(yo.rol) || it == actual }
        val rol = c.lista("Rol", roles.map { it to it.texto }, actual) { r -> poner("rol" to r.clave); campos["rol"]?.helperText = r.detalle; cajaPermisos?.let(::pintarPermisos) }
        campos["rol"] = rol
        rol.helperText = actual.detalle
        rol.isEnabled = !mio

        c.tarjeta("Contratación y trabajo") {
            val planilla = lista("Planilla", Ficha.CONTRATOS, d["planilla"].orEmpty()) { v -> poner("planilla" to v); campos["planilla"]?.helperText = Ficha.notaDeContrato(v) }
            campos["planilla"] = planilla
            planilla.helperText = Ficha.notaDeContrato(d["planilla"].orEmpty())
            campo("Puesto", d["puesto"].orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 40) { poner("puesto" to it) }
            campo("Centro gestor", d["centro_gestor"].orEmpty(), InputType.TYPE_CLASS_NUMBER, 12) { poner("centro_gestor" to it) }
            lista("Trabajo", Ficha.LABORES, d["tipo_trabajo"].orEmpty()) { poner("tipo_trabajo" to it) }
            lista("Equipo", Ficha.EQUIPOS, d["equipo"].orEmpty()) { poner("equipo" to it) }
            lista("Disponibilidad", Ficha.DISPONIBILIDAD, d["disponibilidad"].orEmpty()) { poner("disponibilidad" to it) }
            lista("A cargo de", listOf("" to "Toda la jefatura de su subregión") + e.personas.filter { it.rol != NombreRol.TECNICO && it.uid != p?.uid }.map { it.uid to it.nombre }, d["supervisor_uid"].orEmpty()) { poner("supervisor_uid" to it) }
        }
        val caja = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        c.addView(caja)
        cajaPermisos = caja
        pintarPermisos(caja)
    }

    /** El departamento trae sus permisos; se guarda solo lo que sea distinto. */
    private fun pintarPermisos(caja: LinearLayout) {
        caja.removeAllViews()
        caja.tarjeta("Departamento y permisos") {
            if (Rol.esJefatura(d["rol"])) { texto("La jefatura puede usar todas las partes.", tenue = true); return@tarjeta }
            texto("El departamento trae sus permisos. Cambia solo los que sean distintos para esta persona.", tenue = true)
            val base = Permisos.base(d["departamento"])
            lista("Departamento", Permisos.DEPARTAMENTOS, d["departamento"].orEmpty().ifEmpty { "mantenimiento" }) { v ->
                poner("departamento" to v, "permiso_averias" to "", "permiso_guardias" to "", "permiso_luminarias" to "", "permiso_medidores" to "")
                caja.post { if (isAdded) pintarPermisos(caja) }
            }
            lista("Averías", listOf(Permisos.ATENDER to "Las atiende", Permisos.VER to "Solo las consulta", Permisos.NO to "No las ve"), d["permiso_averias"].orEmpty().ifEmpty { base.averias }) { v -> poner("permiso_averias" to if (v == base.averias) "" else v) }
                .helperText = "Los avisos llegan solo a quien las atiende."
            fun siNo(titulo: String, campo: String, de: Boolean) = casilla(titulo, d[campo].orEmpty().let { if (it.isEmpty()) de else it == "si" }) { v -> poner(campo to if (v == de) "" else if (v) "si" else "no") }
            siNo("Hace guardias", "permiso_guardias", base.guardias)
            siNo("Repara luminarias", "permiso_luminarias", base.luminarias)
            siNo("Registra y corrige medidores", "permiso_medidores", base.medidores)
            texto("Planilla, programación, mapa, vehículo y reportes los usan todos.", tenue = true)
        }
    }

    companion object {
        private const val UID = "uid"
        private val CAMPOS = listOf(
            "email", "nombre", "primer_apellido", "segundo_apellido", "cedula", "telefono", "region", "region_nombre", "subregion", "subregion_nombre", "agencia", "agencia_id", "placaVehiculo", "rol",
            "planilla", "puesto", "centro_gestor", "tipo_trabajo", "equipo", "disponibilidad", "supervisor_uid", "departamento", "permiso_averias", "permiso_guardias", "permiso_luminarias", "permiso_medidores"
        )
        fun de(uid: String) = EditarPersonaSheet().apply { arguments = bundleOf(UID to uid) }
    }
}
