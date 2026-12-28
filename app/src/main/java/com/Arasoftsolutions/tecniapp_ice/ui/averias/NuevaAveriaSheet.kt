package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.setFragmentResult
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetNuevaAveriaBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.ui.admin.MapCoordinatePickerBottomSheet
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirHora
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.LocalizacionUtils
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/** El técnico registra una avería. Mismos campos, orden y textos que `NuevaAveria.tsx` en la web. */
class NuevaAveriaSheet : HojaPlanilla(R.layout.sheet_nueva_averia) {

    private val vm: AveriasViewModel by viewModels({ requireParentFragment() })
    private var lat: Double? = null
    private var lng: Double? = null
    private var minuto = LocalTime.now(ZoneId.of("America/Costa_Rica")).let { it.hour * 60 + it.minute }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Alta como el formulario de la web: los dos botones quedan siempre abajo.
        dialog?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)?.let {
            it.layoutParams = it.layoutParams.apply { height = (resources.displayMetrics.heightPixels * 0.92f).toInt() }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        savedInstanceState?.let { s ->
            minuto = s.getInt("minuto", minuto)
            if (s.containsKey("lat")) { lat = s.getDouble("lat"); lng = s.getDouble("lng") }
        }
        val b = SheetNuevaAveriaBinding.bind(view)
        b.btnCerrar.setOnClickListener { dismiss() }

        fun pintarTipo() {
            val cliente = b.toggleTipo.checkedButtonId == R.id.btnCliente
            b.tilCliente.isVisible = cliente
        }
        if (b.toggleTipo.checkedButtonId == View.NO_ID) b.toggleTipo.check(R.id.btnSector)
        b.toggleTipo.addOnButtonCheckedListener { _, _, _ -> pintarTipo() }
        b.toggleTipo.post { pintarTipo() }

        fun pintarHora() {
            b.etHora.setText(horaTexto(minuto))
            b.tilHora.helperText = if (NuevaAveria.esDeAyer(minuto, System.currentTimeMillis())) getString(R.string.averia_nueva_de_ayer) else null
        }
        b.etHora.setOnClickListener { elegirHora(minuto, getString(R.string.averia_nueva_hora)) { minuto = it; pintarHora() } }
        pintarHora()

        fun pintarPunto() {
            val hay = lat != null && lng != null
            b.tvCoordenadas.text = if (hay) String.format(Locale.US, "%.6f, %.6f", lat, lng) else getString(R.string.averia_nueva_sin_coordenadas)
            b.btnQuitarPunto.isVisible = hay
        }
        childFragmentManager.setFragmentResultListener(MapCoordinatePickerBottomSheet.REQUEST_KEY, viewLifecycleOwner) { _, r ->
            lat = r.getDouble(MapCoordinatePickerBottomSheet.RESULT_LAT)
            lng = r.getDouble(MapCoordinatePickerBottomSheet.RESULT_LNG)
            pintarPunto()
        }
        b.btnMapa.setOnClickListener { MapCoordinatePickerBottomSheet.newInstance(lat, lng).show(childFragmentManager, MapCoordinatePickerBottomSheet.TAG) }
        b.btnQuitarPunto.setOnClickListener { lat = null; lng = null; pintarPunto() }
        pintarPunto()

        b.etLocalizacion.doAfterTextChanged {
            b.tilLocalizacion.error = null
            b.tilLocalizacion.helperText = LocalizacionUtils.validarYNormalizar(it?.toString().orEmpty()).getOrNull()
                ?.let { v -> "→ ${LocalizacionUtils.formatearParaMostrar(v)}" }
        }
        b.actAgencia.doAfterTextChanged { b.tilAgencia.error = null }
        var deLaRed: Red? = null
        var consulta: Job? = null
        b.etMedidor.doAfterTextChanged {
            b.tilMedidor.error = null
            b.tilMedidor.helperText = null
            consulta?.cancel()
            val numero = it?.toString()?.trim().orEmpty()
            if (numero.length < 3 || !b.etMedidor.hasFocus()) return@doAfterTextChanged
            consulta = lanzar {
                delay(600)
                b.tilMedidor.helperText = getString(R.string.averia_medidor_busqueda)
                val (red, cliente) = vm.servicioDeMedidor(numero)
                b.tilMedidor.helperText = getString(if (red == null) R.string.averia_nueva_medidor_sin else R.string.averia_nueva_medidor_ok)
                b.toggleTipo.check(R.id.btnCliente)
                // Se completa lo vacío y lo que había puesto el medidor anterior; lo escrito a mano se respeta.
                fun poner(campo: EditText, antes: String?, ahora: String) { if (campo.text.isBlank() || campo.text.toString() == antes) campo.setText(ahora) }
                val previo = deLaRed
                deLaRed = red
                poner(b.etLocalizacion, previo?.lugar(), red?.lugar().orEmpty())
                poner(b.etNise, previo?.nise, red?.nise.orEmpty())
                poner(b.etDireccion, previo?.d, red?.d.orEmpty())
                if (cliente.isNotEmpty() && b.etCliente.text.isNullOrBlank()) b.etCliente.setText(cliente)
            }
        }
        b.etNumero.doAfterTextChanged { b.tilNumero.error = null }

        if (savedInstanceState == null) @Suppress("DEPRECATION") (arguments?.getSerializable(DATOS) as? DatosCompartidos)?.let { c ->
            b.etNumero.setText(c.numero)
            b.etNise.setText(c.nise)
            b.etLocalizacion.setText(c.localizacion)
            b.etDescripcion.setText(c.texto)
            lat = c.lat
            lng = c.lng
            pintarPunto()
            // El campo busca los datos del medidor cuando se escribe en él.
            if (c.medidor.isNotEmpty()) b.etMedidor.post { b.etMedidor.requestFocus(); b.etMedidor.setText(c.medidor) }
        }

        lanzar {
            val agencias = withTimeoutOrNull(5_000L) { vm.agenciasSubregion.first { it.isNotEmpty() } }.orEmpty().map { it.nombreVisible }
            b.actAgencia.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, agencias))
            if (b.actAgencia.text.isNullOrBlank()) agencias.firstOrNull { it.equals(vm.agenciaPropia, ignoreCase = true) }?.let { b.actAgencia.setText(it, false) }
            val conVehiculo = vm.placaPropia.isNotEmpty()
            b.btnAtender.isEnabled = conVehiculo
            b.tvSinVehiculo.isVisible = !conVehiculo
        }

        fun guardar(boton: View, atender: Boolean) = lanzar {
            val d = DatosNuevaAveria(
                cliente = b.toggleTipo.checkedButtonId == R.id.btnCliente, agencia = b.actAgencia.texto(), medidor = b.etMedidor.texto(), nombreCliente = b.etCliente.texto(),
                nise = b.etNise.texto(), localizacion = b.etLocalizacion.texto(), direccion = b.etDireccion.texto(), lat = lat, lng = lng, clientes = b.etClientes.texto(),
                descripcion = b.etDescripcion.texto(), minuto = minuto, numeroIce = b.etNumero.texto()
            )
            val falla = NuevaAveria.validar(d, d.numeroIce.isNotEmpty() && vm.existeNumero(d.numeroIce))
            if (falla != null) {
                val campo: TextInputLayout = when (falla.first) {
                    CampoNueva.NUMERO -> b.tilNumero
                    CampoNueva.MEDIDOR -> b.tilMedidor
                    CampoNueva.LOCALIZACION -> b.tilLocalizacion
                    CampoNueva.AGENCIA -> b.tilAgencia
                }
                campo.error = falla.second
                b.scroll.post { b.scroll.smoothScrollTo(0, campo.top) }
                return@lanzar
            }
            guardarYCerrar(boton) {
                val id = vm.registrar(d, atender)
                setFragmentResult(RESULTADO, bundleOf(CASO to id, ATENDER to atender))
            }
        }
        b.btnPendiente.setOnClickListener { guardar(it, atender = false) }
        b.btnAtender.setOnClickListener { guardar(it, atender = true) }
    }

    private fun Red.lugar() = l.filter(Char::isDigit).let { if (it.isEmpty()) "" else it.padStart(12, '0') }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("minuto", minuto)
        lat?.let { outState.putDouble("lat", it) }
        lng?.let { outState.putDouble("lng", it) }
    }

    companion object {
        const val RESULTADO = "nueva_averia"
        const val CASO = "caso"
        const val ATENDER = "atender"
        private const val DATOS = "datos"

        fun con(d: DatosCompartidos) = NuevaAveriaSheet().apply { arguments = bundleOf(DATOS to d) }
    }
}
