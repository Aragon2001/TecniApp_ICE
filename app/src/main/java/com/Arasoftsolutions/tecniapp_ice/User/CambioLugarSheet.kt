package com.Arasoftsolutions.tecniapp_ice.User

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.FirebaseSyncManager
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.Catalogos
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.Ficha
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** Pedir otra región, agencia o camión. La jefatura lo cambia de una vez dentro de lo que tiene a cargo. Igual que `Formulario` en `Perfil.tsx`. */
class CambioLugarSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: UserViewModel by viewModels({ requireParentFragment() })
    private var cat = Catalogos()
    private var d = mapOf<String, String>()
    private var motivo = ""
    private var camiones: Pair<String, List<VehiculosEntity>>? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFormularioBinding.bind(view)
        val yo = vm.user.value ?: return dismiss()
        val jefatura = Rol.esJefatura(yo.rol)
        b.btnCerrar.setOnClickListener { dismiss() }
        b.tvTitulo.text = if (jefatura) "Cambiar mi lugar" else "Solicitar un cambio"
        b.btnGuardar.text = if (jefatura) "Guardar" else "Enviar solicitud"
        d = DATOS.associateWith { savedInstanceState?.getString(it) ?: propio(yo, it) }
        motivo = savedInstanceState?.getString(MOTIVO).orEmpty()
        lanzar {
            val repo = RoomRepository.getInstance(requireContext().applicationContext)
            cat = Catalogos(repo.observarRegiones().first(), repo.observarSubregiones().first(), repo.observarAgenciasCatalogo().first())
            pintar(b.contenido, jefatura)
        }
        b.btnGuardar.setOnClickListener { boton ->
            val falta = listOf("region" to "una región", "subregion" to "una subregión", "agencia" to "una agencia").firstOrNull { d[it.first].isNullOrEmpty() }
            if (falta != null) { avisar("Selecciona ${falta.second}."); return@setOnClickListener }
            guardarYCerrar(boton) {
                val r = vm.solicitar(yo.uid, d, motivo.trim())
                check(r != "IGUAL") { "Ese ya es tu lugar." }
                Snackbar.make(requireParentFragment().requireView(), if (r == "APROBADA") "Lugar actualizado" else "Solicitud enviada a tu jefatura", Snackbar.LENGTH_LONG).show()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        d.forEach { (k, v) -> outState.putString(k, v) }
        outState.putString(MOTIVO, motivo)
    }

    private fun propio(u: UserEntity, campo: String): String = when (campo) {
        "region" -> u.region ?: u.regionNombre
        "region_nombre" -> u.regionNombre ?: u.region
        "subregion" -> u.subregion ?: u.subregionNombre
        "subregion_nombre" -> u.subregionNombre ?: u.subregion
        "agencia" -> u.agencia
        "agencia_id" -> u.agenciaId
        else -> u.placaVehiculo
    }.orEmpty()

    private fun poner(vararg c: Pair<String, String>) { d = d + c }

    private fun pintar(c: LinearLayout, jefatura: Boolean) {
        c.removeAllViews()
        fun otraVez() { c.post { if (isAdded) pintar(c, jefatura) } }
        val region = Ficha.region(cat.regiones, d["region_nombre"].orEmpty()) ?: cat.regiones.firstOrNull { it.id.equals(d["region"], true) }
        val sub = Ficha.subregion(cat.subregiones, d["subregion"].orEmpty()) ?: Ficha.subregion(cat.subregiones, d["subregion_nombre"].orEmpty())
        c.lista("Región", cat.regiones.map { it to it.nombre }, region) { r ->
            poner("region" to r.id, "region_nombre" to r.nombre, "subregion" to "", "subregion_nombre" to "", "agencia" to "", "agencia_id" to "", PLACA to "")
            otraVez()
        }
        val suyas = cat.subregiones.filter { s -> region == null || s.regionId.isBlank() || ReglasZona.etiqueta(s.regionId) == ReglasZona.etiqueta(region.id) || ReglasZona.region(s.regionId) == ReglasZona.region(region.nombre) }
        c.lista("Subregión", suyas.map { it to it.nombre }, sub) { s ->
            poner("subregion" to s.id, "subregion_nombre" to s.nombre, "agencia" to "", "agencia_id" to "", PLACA to "")
            otraVez()
        }
        val agencias = Ficha.agenciasDe(cat.agencias, sub)
        val suya = agencias.firstOrNull { it.id == d["agencia_id"] } ?: agencias.firstOrNull { it.nombre.equals(d["agencia"], true) }
        c.lista("Agencia", agencias.map { it to it.nombre }, suya) { a -> poner("agencia" to a.nombre, "agencia_id" to a.id, PLACA to ""); otraVez() }
        val caja = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        c.addView(caja)
        pintarCamiones(caja)
        lanzar {
            val clave = d["subregion"].orEmpty()
            if (clave.isEmpty() || camiones?.first == clave) return@lanzar
            val lista = try { vehiculos(clave) } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("lugar", e); emptyList() }
            camiones = clave to lista
            if (d["subregion"] == clave) pintarCamiones(caja)
        }
        if (!jefatura) c.campo("Motivo (opcional)", motivo, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 200) { motivo = it }
    }

    private fun pintarCamiones(caja: LinearLayout) {
        caja.removeAllViews()
        val placa = d[PLACA].orEmpty()
        val lista = camiones?.takeIf { it.first == d["subregion"] }?.second.orEmpty().filter { it.agencia.isBlank() || it.agencia.equals(d["agencia"], true) || it.agencia.equals(d["agencia_id"], true) }
        val opciones = listOf("" to "Sin vehículo") + lista.map { v -> v.placaRaw to listOf(v.placaRaw, v.tipo.orEmpty()).filter { it.isNotBlank() }.joinToString(" • ") }
        val suya = opciones.firstOrNull { it.first.isNotEmpty() && VehiculoPlacaUtils.mismaPlaca(it.first, placa) }
        caja.lista("Vehículo", if (suya == null && placa.isNotEmpty()) opciones + (placa to placa) else opciones, suya?.first ?: placa) { poner(PLACA to it) }
            .helperText = "Define tu cuadrilla, tu inventario y tus guardias."
    }

    /** Las del teléfono si es su subregión; si no, se piden. */
    private suspend fun vehiculos(subregion: String): List<VehiculosEntity> {
        val app = requireContext().applicationContext
        val mia = Rol.claveSubregion(vm.user.value?.lugar()?.subregion) == Rol.claveSubregion(subregion)
        val locales = if (mia) RoomRepository.getInstance(app).observarVehiculosCatalogo().first() else emptyList()
        return locales.ifEmpty { FirebaseSyncManager(app).obtenerVehiculosPorSubregion(SubregionNormalizer.canonicalIdOrSelf(subregion) ?: subregion) }.sortedBy { it.placaRaw }
    }

    private companion object {
        const val PLACA = "placaVehiculo"
        const val MOTIVO = "motivo"
        val DATOS = listOf("region", "region_nombre", "subregion", "subregion_nombre", "agencia", "agencia_id", PLACA)
    }
}
