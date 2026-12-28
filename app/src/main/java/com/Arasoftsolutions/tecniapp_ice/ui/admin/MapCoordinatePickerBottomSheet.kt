package com.Arasoftsolutions.tecniapp_ice.ui.admin

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.BottomsheetMapPickerBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.EventosMapa
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Limites
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.MapaViewModel
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.MotorMapa
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Posicion
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.snackbar.Snackbar
import java.util.Locale
import kotlinx.coroutines.launch

/** Elegir un punto con la red del ICE a la vista: se mueve el mapa bajo el marcador o se toca un poste. El resultado llega por [REQUEST_KEY]. */
class MapCoordinatePickerBottomSheet : BottomSheetDialogFragment(), EventosMapa {
    private val vm: MapaViewModel by viewModels()
    private var _b: BottomsheetMapPickerBinding? = null
    private val b get() = _b!!
    private var motor: MotorMapa? = null
    private var punto = MotorMapa.CENTRO
    private var conPunto = false

    private val permiso = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) irAMiUbicacion() else avisar(R.string.map_picker_permission_denied)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val de = savedInstanceState ?: arguments
        val lat = de?.getDouble(LAT, Double.NaN) ?: Double.NaN
        val lng = de?.getDouble(LNG, Double.NaN) ?: Double.NaN
        if (!lat.isNaN() && !lng.isNaN()) { punto = Coordenada(lat, lng); conPunto = true }
    }

    override fun onStart() {
        super.onStart()
        val hoja = (dialog as? BottomSheetDialog)?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        hoja.layoutParams = hoja.layoutParams.apply { height = ViewGroup.LayoutParams.MATCH_PARENT }
        BottomSheetBehavior.from(hoja).apply { skipCollapsed = true; state = BottomSheetBehavior.STATE_EXPANDED; isDraggable = false }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = BottomsheetMapPickerBinding.inflate(inflater, container, false).also { _b = it }.root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Los estados y las capas apagadas en el mapa grande no aplican aquí: se busca un poste.
        motor = MotorMapa(b.cajaMapa, viewLifecycleOwner, null, this, enHoja = true)
        b.toolbar.setNavigationIcon(R.drawable.ic_close_sheet)
        b.toolbar.setNavigationContentDescription(android.R.string.cancel)
        b.toolbar.setNavigationOnClickListener { dismiss() }
        b.btnUbicacion.setOnClickListener { if (Posicion.hayPermiso(requireContext())) irAMiUbicacion() else permiso.launch(Posicion.PERMISOS) }
        b.btnCancelar.setOnClickListener { dismiss() }
        b.btnConfirmar.setOnClickListener {
            parentFragmentManager.setFragmentResult(REQUEST_KEY, bundleOf(RESULT_LAT to punto.lat, RESULT_LNG to punto.lng))
            dismiss()
        }
        lanzar {
            vm.red.collect { r ->
                motor?.apply {
                    datos("lineas", r.primaria.lineas); datos("equipos", r.primaria.equipos); datos("secundaria", r.detalle.secundaria)
                    datos("postes", r.detalle.postes); datos("trafos", r.detalle.trafos); datos("lamparas", r.detalle.lamparas)
                }
                pintar()
            }
        }
        pintar()
    }

    override fun alListo(motor: MotorMapa) {
        if (conPunto) motor.poner(punto, ZOOM) else if (Posicion.hayPermiso(requireContext())) irAMiUbicacion()
    }
    override fun alMover(l: Limites, zoom: Double) {
        vm.alMover(l, zoom)
        // El centro inicial del país no es una elección de la persona.
        motor?.centro?.let { if (zoom > 9 || conPunto) { punto = it; pintar() } }
    }
    override fun alTocarRed(datos: Map<String, String>, punto: Coordenada) { motor?.ir(punto, ZOOM) }
    override fun alTocarVacio(punto: Coordenada) { motor?.ir(punto, 15.0) }

    private fun pintar() {
        val b = _b ?: return
        b.coordenadas.text = String.format(Locale.US, "%.6f, %.6f", punto.lat, punto.lng)
        val p = vm.red.value.detalle.postes.filter { it["l"].isNotEmpty() }.map { it to RedDeCalles.metros(punto, it.punto) }.minByOrNull { it.second }?.takeIf { it.second < 60 }
        b.instructionsText.text = if (p == null) getString(R.string.map_picker_hint)
            else if (p.second < 2) "Poste ${ReglasRotulo.codigo(p.first["l"])}" else "A ${RedDeCalles.textoDistancia(p.second)} del poste ${ReglasRotulo.codigo(p.first["l"])}"
    }

    private fun irAMiUbicacion() {
        lanzar {
            b.toolbar.setSubtitle(R.string.map_picker_loading_location)
            val u = Posicion.ahora(requireContext().applicationContext)
            b.toolbar.subtitle = null
            if (u == null) return@lanzar avisar(R.string.map_picker_location_unavailable)
            conPunto = true
            motor?.ubicacion(u)
            motor?.ir(Coordenada(u.lat, u.lng), ZOOM)
        }
    }

    private fun lanzar(bloque: suspend () -> Unit) { viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) { bloque() } }
    private fun avisar(t: Int) { _b?.let { Snackbar.make(it.cajaMapa, t, Snackbar.LENGTH_LONG).show() } }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (conPunto || punto != MotorMapa.CENTRO) { outState.putDouble(LAT, punto.lat); outState.putDouble(LNG, punto.lng) }
    }

    override fun onDestroyView() {
        motor = null
        _b = null
        super.onDestroyView()
    }

    companion object {
        const val REQUEST_KEY = "map_picker_result"
        const val RESULT_LAT = "result_latitude"
        const val RESULT_LNG = "result_longitude"
        const val TAG = "MapCoordinatePickerBottomSheet"
        private const val LAT = "lat"
        private const val LNG = "lng"
        private const val ZOOM = 17.5

        fun newInstance(latitud: Double?, longitud: Double?) = MapCoordinatePickerBottomSheet().apply { arguments = bundleOf(LAT to (latitud ?: Double.NaN), LNG to (longitud ?: Double.NaN)) }
    }
}
