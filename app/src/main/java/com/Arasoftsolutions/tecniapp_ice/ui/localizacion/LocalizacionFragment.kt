package com.Arasoftsolutions.tecniapp_ice.ui.localizacion

// ViewModel en su package correcto

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Bundle
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.snackbar.Snackbar
import androidx.core.os.bundleOf
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Figura
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Rotulo
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.Rotulos
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentLocalizacionBinding
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.Arasoftsolutions.tecniapp_ice.ui.common.BuscadorAdapter
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.PuntoFijoView
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.VistaCalleActivity
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.StreetViewPanorama
import com.google.android.gms.maps.StreetViewPanoramaView
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.StreetViewPanoramaLocation
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.StreetViewSource
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.gms.tasks.CancellationTokenSource
import java.lang.Math.toDegrees
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * LocalizacionFragment
 *
 * Diseño:
 * - GoogleMap dentro de MapView (ciclo de vida completo)
 * - FusedLocationProviderClient para updates
 * - Activity Result API para permisos (sin APIs deprecadas)
 * - Un ÚNICO listener de "idle" que coordina brújula + autorrotación (Maps permite 1 a la vez)
 * - Rotación con sensor y umbral de cambio (anti-jitter)
 * - UI reactiva via ViewModel (pueblos, calles, localización)
 *
 * Nota: No “escondemos” errores; se loguean con contexto y se muestran toasts útiles para operación en campo.
 */
class LocalizacionFragment : Fragment(), OnMapReadyCallback, SensorEventListener {

    // --- ViewBinding ---
    private var _binding: FragmentLocalizacionBinding? = null
    private val binding get() = _binding!!

    // --- ViewModel (scope del fragment) ---
    private val viewModel: LocalizacionViewModel by viewModels()

    // --- Mapa/Ubicación ---
    private lateinit var mapaVista: MapView
    private var mapaGoogle: GoogleMap? = null        // nullable para evitar isInitialized siempre-true
    private var marcador: Marker? = null
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private val CLAVE_MAPA_VISTA_BUNDLE = "ClaveMapaVistaBundle"
    private val CLAVE_STREET_VIEW_BUNDLE = "ClaveStreetViewBundle"
    private var streetViewPanoramaView: StreetViewPanoramaView? = null
    private var streetViewContainer: FrameLayout? = null
    private var streetViewPanorama: StreetViewPanorama? = null
    private var streetViewHasPanorama = false
    private var streetViewLoading = false
    private var streetViewMode = StreetViewMode.HIDDEN
    private var streetViewBehavior: BottomSheetBehavior<*>? = null
    private var pendingStreetViewLatLng: LatLng? = null
    private var streetViewUnavailableTarget: LatLng? = null
    private var streetViewRequestedTarget: LatLng? = null
    private var streetViewSavedState: Bundle? = null
    private var streetViewCreated = false
    private var streetViewStarted = false
    private var streetViewResumed = false
    private var locationUpdatesActive = false
    private var infoWindowAdapterConfigured = false
    private var mostrarCalles = true
    private var rotulos: Rotulos? = null
    private val marcadoresDeCalle = mutableMapOf<Int, BitmapDescriptor>()
    private val coloresDeCalle = intArrayOf(
        R.color.calle_1, R.color.calle_2, R.color.calle_3, R.color.calle_4,
        R.color.calle_5, R.color.calle_6, R.color.calle_7, R.color.calle_8
    )
    private var buscandoCercana = false
    private var ultimaUbicacion: Coordenada? = null
    private val selectedPinCache = mutableMapOf<Int, BitmapDescriptor>()
    private var streetViewPegmanMarker: Marker? = null
    private var svHeadingArrow: ImageView? = null
    private var puntoFijo: PuntoFijoView? = null
    private var lastStreetViewCameraUpdate = 0L
    private val mapLayers = intArrayOf(GoogleMap.MAP_TYPE_NORMAL, GoogleMap.MAP_TYPE_SATELLITE, GoogleMap.MAP_TYPE_HYBRID)
    private var currentMapLayerIndex = 0
    private var pendingStreetUnavailableCheck: Runnable? = null

    private enum class StreetViewMode {
        HIDDEN,
        COLLAPSED,
        EXPANDED
    }

    // --- Permisos (Activity Result API) ---
    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (granted) {
                enableMyLocationAndStartUpdates()
            } else {
                Toast.makeText(requireContext(), getString(R.string.localizacion_permiso_denegado), Toast.LENGTH_SHORT).show()
            }
        }

    // --- Sensores y rotación ---
    private lateinit var sensorManager: SensorManager
    private var rotationVectorSensor: Sensor? = null
    private var autoRotatePreference = true
    private var runtimeAutoRotateEnabled = false  // autorrotación controlada por brújula/sensor
    private var isCompassTouched = false    // true cuando la orientación vuelve ~Norte (bearing≈0)
    private var userIsInteracting = false   // true mientras el usuario mueve la cámara
    private var userRotatedDuringGesture = false
    private var gestureStartBearing: Float? = null

    // Brújula
    private val BEARING_THRESHOLD_DEG = 2f
    private val BEARING_MIN_INTERVAL_MS = 350L
    private val BEARING_SMOOTHING = 0.18f
    private var lastCompassBearing: Float? = null
    private var lastBearingUpdateAt = 0L

    // --- Handler para pequeñas demoras (re-activar autorrotación tras gestos, etc.) ---
    private val handler = Handler(Looper.getMainLooper())

    // --- Ubicación del usuario ---
    private var followLocationEnabled = true
    private var hasCenteredOnUser = false
    private var lastLocationReceivedAt = 0L
    private var singleLocationToken: CancellationTokenSource? = null
    private val LOCATION_STALE_THRESHOLD_MS = 15_000L
    private var gpsActivarPromptShown = false

    // --- Requests de ubicación ---
    private val locationRequest = com.google.android.gms.location.LocationRequest.Builder(
        Priority.PRIORITY_HIGH_ACCURACY,
        750 // updates frecuentes para seguimiento en tiempo real
    ).apply {
        setMinUpdateIntervalMillis(500)
        setMaxUpdateDelayMillis(2_000)
        setMinUpdateDistanceMeters(1f)
        setWaitForAccurateLocation(false)
    }.build()

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(locationResult: LocationResult) {
            val location = locationResult.lastLocation ?: return
            manejarUbicacionUsuario(location)
        }

        override fun onLocationAvailability(locationAvailability: LocationAvailability) {
            if (!locationAvailability.isLocationAvailable) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastLocationReceivedAt >= LOCATION_STALE_THRESHOLD_MS) {
                    mostrarIndicadorGpsNoDisponible()
                }
            } else {
                ocultarIndicadorGps()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Ciclo de vida / Set up
    // ---------------------------------------------------------------------------------------------
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentLocalizacionBinding.inflate(inflater, container, false)

        // Ubicación
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireActivity())
        autoRotatePreference = true
        runtimeAutoRotateEnabled = false

        // Sensores
        sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR).also {
            if (it == null) Log.e("Localizacion", "Sensor de rotación no disponible")
        }

        configurarObservers()
        configurarStreetViewSheet()
        configurarControles()
        streetViewSavedState = savedInstanceState?.getBundle(CLAVE_STREET_VIEW_BUNDLE)
        inicializarMapaVista(savedInstanceState)

        // Datos iniciales
        viewModel.prepararDatos()
        arguments?.getString(ARG_LOCALIZACION)?.let { l ->
            viewModel.abrirMedidor(l, arguments?.getString(ARG_MEDIDOR).orEmpty(), arguments?.getString(ARG_NISE).orEmpty(), arguments?.getString(ARG_DIRECCION).orEmpty())
            // Al volver a esta pantalla se conserva lo que la persona haya elegido después.
            arguments?.remove(ARG_LOCALIZACION)
        }

        return binding.root
    }

    private fun configurarObservers() {
        viewModel.pueblos.observe(viewLifecycleOwner) { pueblos ->
            binding.selectorPueblo.setAdapter(BuscadorAdapter(requireContext(), pueblos))
            binding.selectorPueblo.setText(viewModel.puebloElegido?.toString().orEmpty(), false)
            binding.tilPueblo.isEnabled = pueblos.isNotEmpty()
        }

        viewModel.calles.observe(viewLifecycleOwner) { calles ->
            binding.selectorCalle.setAdapter(BuscadorAdapter(requireContext(), calles))
            binding.selectorCalle.setText(viewModel.calleElegida?.toString().orEmpty(), false)
            binding.tilCalle.isEnabled = calles.isNotEmpty()
            binding.tilCalle.helperText = calles.size.takeIf { it > 0 }
                ?.let { resources.getQuantityString(R.plurals.localizacion_calles_encontradas, it, it) }
        }

        binding.selectorPueblo.setOnItemClickListener { lista, _, posicion, _ ->
            val pueblo = lista.getItemAtPosition(posicion) as? OpcionPueblo ?: return@setOnItemClickListener
            ocultarTeclado()
            limpiarCamposDeTexto()
            viewModel.elegirPueblo(pueblo)
            actualizarBotonCalles()
        }
        binding.selectorCalle.setOnItemClickListener { lista, _, posicion, _ ->
            val calle = lista.getItemAtPosition(posicion) as? OpcionCalle ?: return@setOnItemClickListener
            ocultarTeclado()
            viewModel.elegirCalle(calle)
        }
        binding.btnBusqueda.setOnClickListener { mostrarBusqueda(!binding.camposBusqueda.isVisible) }
        binding.etPoste.setOnEditorActionListener { _, _, _ -> ocultarTeclado(); mostrarBusqueda(false); true }
        binding.etPoste.doAfterTextChanged { t ->
            // Solo lo que escribe la persona: al elegir otra calle el campo se vacía.
            if (!binding.etPoste.hasFocus()) return@doAfterTextChanged
            viewModel.elegirPoste(t?.toString().orEmpty()) { nota -> _binding?.tvNotaPoste?.apply { text = nota; isVisible = nota.isNotEmpty() } }
        }

        viewModel.marcadoresCalles.observe(viewLifecycleOwner) { markers ->
            renderizarMarcadoresCalles(markers)
            encuadrarCalles(markers)
        }

        viewModel.postes.observe(viewLifecycleOwner) { ponerRotulos() }
        viewModel.medidores.observe(viewLifecycleOwner) { ponerRotulos() }

        // Localización ↦ actualizar mapa + textos
        viewModel.localizacion.observe(viewLifecycleOwner) { loc ->
            if (loc == null) return@observe

            // También se elige desde el mapa, sin pasar por las listas.
            binding.selectorPueblo.setText(viewModel.puebloElegido?.toString().orEmpty(), false)
            binding.selectorCalle.setText(viewModel.calleElegida?.toString().orEmpty(), false)
            binding.tilPoste.isVisible = true
            if (binding.tilPoste.tag != viewModel.calleElegida) {
                binding.tilPoste.tag = viewModel.calleElegida
                binding.etPoste.clearFocus()
                binding.etPoste.setText("")
                binding.tvNotaPoste.isVisible = false
                mostrarBusqueda(false)
            }
            actualizarBotonCalles()
            val codigoPueblo = viewModel.puebloElegido?.id?.toString()
            if (!isValidCoordinate(loc.latitud, loc.longitud)) {
                limpiarCamposDeTexto()
                binding.locationTitle.text = loc.direccion.ifBlank { getString(R.string.localizacion_overlay_title) }
                binding.locationCoordinates.text = getString(R.string.localizacion_calle_sin_coordenadas)
                return@observe
            }
            val codigoCalle = loc.calleValor.toString()
            val numeroPoste = loc.delPoste.toString()

            actualizarUbicacionMapa(loc.latitud, loc.longitud, codigoPueblo, codigoCalle, numeroPoste, loc)
            val nuevoTarget = LatLng(loc.latitud, loc.longitud)
            val targetCambio = !pendingStreetViewLatLng.sameCoordinateAs(nuevoTarget)
            pendingStreetViewLatLng = nuevoTarget
            streetViewRequestedTarget = pendingStreetViewLatLng
            if (targetCambio) {
                streetViewUnavailableTarget = null
            }
            val streetViewDisponible = isValidCoordinate(loc.latitud, loc.longitud) &&
                !streetViewUnavailableTarget.sameCoordinateAs(nuevoTarget)
            binding.actionStreetView.isEnabled = streetViewDisponible
            if (!streetViewDisponible) {
                cerrarStreetView()
            }
            actualizarStreetViewSiEstaActivo()

            binding.locationTitle.text = tituloDe(loc)
            binding.locationCoordinates.text = textoDeUbicacion(loc)
            actualizarVecinos()
            binding.actionStreetView.isEnabled = streetViewDisponible
            binding.actionCopy.isEnabled = true
            binding.actionCenter.isEnabled = true
            binding.actionNavigate.isEnabled = true
            binding.actionShare.isEnabled = true
            actualizarStreetViewInfoOverlay()
        }

        // Estado (progress + errores)
        viewModel.estado.observe(viewLifecycleOwner) { estado ->
            when (estado) {
                is LocalizacionViewModel.Estado.Cargando -> binding.progressBar.visibility = View.VISIBLE
                is LocalizacionViewModel.Estado.Exito   -> binding.progressBar.visibility = View.GONE
                is LocalizacionViewModel.Estado.Error   -> {
                    binding.progressBar.visibility = View.GONE
                    Snackbar.make(binding.root, estado.mensaje, Snackbar.LENGTH_LONG)
                        .setAction(R.string.accion_reintentar) { viewModel.reintentar() }
                        .show()
                }
                else -> binding.progressBar.visibility = View.GONE
            }
        }

        viewModel.streetViewState.observe(viewLifecycleOwner) { estado ->
            renderizarStreetViewEstado(estado)
        }
    }

    private fun ocultarTeclado() {
        binding.selectorPueblo.clearFocus()
        binding.selectorCalle.clearFocus()
        WindowCompat.getInsetsController(requireActivity().window, binding.root)
            .hide(WindowInsetsCompat.Type.ime())
    }

    /** Muestra el pueblo completo al elegirlo; antes el mapa se quedaba en la vista del país. */
    private fun encuadrarCalles(calles: List<LocalizacionViewModel.MarcadorCalle>) {
        val map = mapaGoogle ?: return
        if (calles.isEmpty() || viewModel.localizacion.value != null) return
        // Si no, la siguiente lectura del GPS se lleva el mapa a donde está la persona.
        followLocationEnabled = false
        val limites = LatLngBounds.builder()
            .apply { calles.forEach { include(it.tramo.punto.enMapa()) } }
            .build()
        binding.mapView.post {
            if (_binding == null || binding.mapView.width == 0 || viewModel.localizacion.value != null) return@post
            runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(limites, (48 * resources.displayMetrics.density).toInt())) }
        }
    }

    private fun configurarControles() {
        binding.actionNavigate.setOnClickListener { mostrarOpcionesDeNavegacion() }
        binding.actionStreetView.setOnClickListener { abrirStreetView() }
        binding.actionCenter.setOnClickListener { centrarMapaEnLocalizacion() }
        binding.actionCopy.setOnClickListener { copiarCoordenadas() }
        binding.actionShare.setOnClickListener { compartirLocalizacion() }
        binding.actionToggleStreets.setOnClickListener { alternarVisibilidadCalles() }
        binding.actionMapLayer.setOnClickListener { alternarCapaMapa() }
        binding.streetViewActionSurfaceMode.setOnClickListener { irAVistaAereaDesdeStreetView() }
        binding.streetViewActionExpand.setOnClickListener { expandirStreetView() }
        binding.streetViewActionMinimize.setOnClickListener { minimizarStreetView() }
        binding.streetViewActionClose.setOnClickListener { cerrarStreetView() }

        // FABs de control del mapa
        binding.fabRelocate.setOnClickListener {
            followLocationEnabled = true
            hasCenteredOnUser = false
            gpsActivarPromptShown = false  // permitir prompt si GPS sigue apagado
            solicitarUbicacionActual(force = true)
        }
        binding.fabCercana.setOnClickListener {
            buscandoCercana = true
            gpsActivarPromptShown = false
            if (locationUpdatesActive) solicitarUbicacionActual(force = true) else verificarPermisosUbicacion()
        }
        binding.btnAnterior.setOnClickListener { irAlVecino(-1) }
        binding.btnSiguiente.setOnClickListener { irAlVecino(1) }
        binding.fabZoomIn.setOnClickListener {
            mapaGoogle?.animateCamera(CameraUpdateFactory.zoomIn())
        }
        binding.fabZoomOut.setOnClickListener {
            mapaGoogle?.animateCamera(CameraUpdateFactory.zoomOut())
        }

        // Botón de reintentar GPS desde el indicador discreto
        binding.gpsRetryButton.setOnClickListener {
            if (!isLocationEnabled()) {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            } else {
                ocultarIndicadorGps()
                solicitarUbicacionActual(force = true)
            }
        }
        binding.actionStreetView.isEnabled = false
        binding.actionCopy.isEnabled = false
        binding.actionCenter.isEnabled = false
        binding.actionNavigate.isEnabled = false
        binding.actionShare.isEnabled = false
        actualizarBotonCalles()
        actualizarStreetViewUi()
    }

    private fun configurarStreetViewSheet() {
        val behavior = BottomSheetBehavior.from(binding.streetViewSheet).also { streetViewBehavior = it }
        behavior.state = BottomSheetBehavior.STATE_HIDDEN
        streetViewMode = StreetViewMode.HIDDEN
        behavior.isHideable = true
        behavior.skipCollapsed = false
        behavior.isDraggable = false
        behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                streetViewMode = when (newState) {
                    BottomSheetBehavior.STATE_EXPANDED -> StreetViewMode.EXPANDED
                    BottomSheetBehavior.STATE_COLLAPSED -> StreetViewMode.COLLAPSED
                    BottomSheetBehavior.STATE_HIDDEN -> StreetViewMode.HIDDEN
                    else -> streetViewMode
                }
                if (newState == BottomSheetBehavior.STATE_HIDDEN) {
                    releaseStreetViewResources()
                    viewModel.actualizarStreetViewEstado(LocalizacionViewModel.StreetViewState.CLOSED)
                } else if (newState == BottomSheetBehavior.STATE_COLLAPSED || newState == BottomSheetBehavior.STATE_EXPANDED) {
                    ensureStreetViewInflatedAndInitialized()
                    actualizarStreetViewSiEstaActivo()
                    actualizarStreetViewEstadoDesdeSheet()
                }
                actualizarStreetViewUi()
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                // Mantén interacción suave mientras se desliza el bottom sheet.
            }
        })
    }

    private fun codigoDe(loc: LocalizacionViewModel.Localizacion): String = ReglasRotulo.codigo(loc.medidor).ifEmpty {
        "%04d-%03d-%03d-00".format(Locale.ROOT, viewModel.puebloElegido?.id ?: 0, loc.calleValor, loc.delPoste)
    }

    private fun nombreDe(loc: LocalizacionViewModel.Localizacion): String = when {
        loc.medidor.isEmpty() -> getString(R.string.localizacion_marker_poste_unico, loc.delPoste)
        loc.numeroMedidor.isBlank() -> getString(R.string.localizacion_medidor)
        else -> getString(R.string.localizacion_medidor_numero, loc.numeroMedidor)
    }

    private fun tituloDe(loc: LocalizacionViewModel.Localizacion): String =
        "${nombreDe(loc)} · ${loc.direccion.ifBlank { getString(R.string.localizacion_overlay_title) }}"

    private fun textoDeUbicacion(loc: LocalizacionViewModel.Localizacion): String {
        val distancia = ultimaUbicacion?.let { RedDeCalles.metros(it, Coordenada(loc.latitud, loc.longitud)) }?.takeIf { it < 100_000 }
        return listOfNotNull(codigoDe(loc), loc.nise.ifBlank { null }?.let { "NISE $it" }).joinToString(" · ") + distancia?.let { " · a ${RedDeCalles.textoDistancia(it)} de ti" }.orEmpty()
    }

    private fun actualizarVecinos() {
        val id = viewModel.calleElegida?.entidad?.id
        val tramos = viewModel.tramos()
        val hay = id != null && tramos.any { it.id == id }
        binding.btnAnterior.isVisible = hay
        binding.btnSiguiente.isVisible = hay
        if (id == null) return
        binding.btnAnterior.isEnabled = RedDeCalles.vecino(tramos, id, -1) != null
        binding.btnSiguiente.isEnabled = RedDeCalles.vecino(tramos, id, 1) != null
    }

    private fun irAlVecino(paso: Int) {
        val id = viewModel.calleElegida?.entidad?.id ?: return
        RedDeCalles.vecino(viewModel.tramos(), id, paso)?.let { viewModel.elegirPorId(it.id) }
    }

    private fun Coordenada.enMapa() = LatLng(lat, lng)

    private fun abrirStreetView() {

        val target = getStreetViewTargetOrNull()
        if (target == null || streetViewUnavailableTarget.sameCoordinateAs(target)) {
            binding.actionStreetView.isEnabled = false
            Snackbar.make(
                binding.root,
                getString(R.string.localizacion_street_view_unavailable_toast),
                Snackbar.LENGTH_SHORT
            ).show()
            return
        }

        if (!VistaCalleActivity.contar(requireContext())) {
            VistaCalleActivity.abrirEnGoogleMaps(requireContext(), target.latitude, target.longitude)
            return
        }

        // Reducir opacidad del mapa para dejar ver Street View, pero suficiente para ver el marcador
        binding.mapView.animate()
            .alpha(0.45f)
            .setDuration(250)
            .start()

        pendingStreetViewLatLng = target
        streetViewRequestedTarget = target
        mapaGoogle?.mapType = GoogleMap.MAP_TYPE_NORMAL
        currentMapLayerIndex = 0

        addOrUpdateStreetViewPegman(target)
        ensureStreetViewInflatedAndInitialized()

        streetViewMode = StreetViewMode.EXPANDED
        streetViewBehavior?.state = BottomSheetBehavior.STATE_EXPANDED

        binding.streetViewSheet.alpha = 0f
        binding.streetViewSheet.animate()
            .alpha(1f)
            .setDuration(200)
            .start()

        actualizarStreetViewEstadoDesdeSheet()
        actualizarStreetViewUi()
    }


    private fun expandirStreetView() {
        ensureStreetViewInflatedAndInitialized()
        streetViewMode = StreetViewMode.EXPANDED
        streetViewBehavior?.state = BottomSheetBehavior.STATE_EXPANDED
        actualizarStreetViewEstadoDesdeSheet()
        actualizarStreetViewUi()
    }

    private fun minimizarStreetView() {
        ensureStreetViewInflatedAndInitialized()
        streetViewMode = StreetViewMode.COLLAPSED
        streetViewBehavior?.state = BottomSheetBehavior.STATE_COLLAPSED
        actualizarStreetViewEstadoDesdeSheet()
        actualizarStreetViewUi()
    }

    private fun cerrarStreetView() {
        streetViewMode = StreetViewMode.HIDDEN
        streetViewBehavior?.state = BottomSheetBehavior.STATE_HIDDEN

        streetViewPegmanMarker?.remove()
        streetViewPegmanMarker = null

        releaseStreetViewResources()

        viewModel.actualizarStreetViewEstado(LocalizacionViewModel.StreetViewState.CLOSED)
        actualizarStreetViewUi()

        binding.mapView.animate()
            .alpha(1f)
            .setDuration(250)
            .start()
    }




    private fun ensureStreetViewInflatedAndInitialized() {
        val target = getStreetViewTargetOrNull() ?: return

        if (streetViewContainer == null) {
            streetViewContainer = binding.streetViewStub.inflate() as? FrameLayout
        }
        if (streetViewPanoramaView == null) {
            // Se crea al abrir y se destruye al cerrar; una vista destruida no se puede volver a usar.
            streetViewPanoramaView = StreetViewPanoramaView(requireContext()).also {
                streetViewContainer?.addView(it, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            streetViewContainer?.isVisible = true
            svHeadingArrow = streetViewContainer?.findViewById(R.id.svHeadingArrow)
            puntoFijo = streetViewContainer?.findViewById(R.id.puntoFijo)
        }

        val panoramaView = streetViewPanoramaView ?: return
        if (!streetViewCreated) {
            panoramaView.onCreate(streetViewSavedState)
            streetViewSavedState = null
            streetViewCreated = true
            panoramaView.getStreetViewPanoramaAsync { panorama ->
                // La hoja pudo cerrarse antes de que Google respondiera.
                if (_binding == null || streetViewPanoramaView !== panoramaView) return@getStreetViewPanoramaAsync
                puntoFijo?.usar(panorama)
                puntoFijo?.marcar(target)
                streetViewPanorama = panorama.apply {
                    setUserNavigationEnabled(true)
                    setPanningGesturesEnabled(true)
                    setZoomGesturesEnabled(true)
                    setStreetNamesEnabled(true)
                    setOnStreetViewPanoramaCameraChangeListener { camera ->
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastStreetViewCameraUpdate > 200L) {
                            lastStreetViewCameraUpdate = now
                            svHeadingArrow?.rotation = camera.bearing
                            streetViewPegmanMarker?.rotation = camera.bearing
                        }
                        puntoFijo?.invalidate()
                    }
                    setOnStreetViewPanoramaChangeListener { location: StreetViewPanoramaLocation? ->
                        if (location == null) {
                            streetViewHasPanorama = false
                            pendingStreetUnavailableCheck?.let { handler.removeCallbacks(it) }
                            val unavailableCheck = Runnable {
                                if (!isAdded || streetViewHasPanorama) return@Runnable
                                streetViewLoading = false
                                streetViewUnavailableTarget = streetViewRequestedTarget
                                binding.actionStreetView.isEnabled = false
                                Snackbar.make(
                                    binding.root,
                                    getString(R.string.localizacion_street_view_unavailable_toast),
                                    Snackbar.LENGTH_SHORT
                                ).show()
                                streetViewMode = StreetViewMode.HIDDEN
                                streetViewBehavior?.state = BottomSheetBehavior.STATE_HIDDEN
                                streetViewContainer?.isVisible = false
                                actualizarStreetViewEstadoDesdeSheet()
                                actualizarStreetViewUi()
                            }
                            pendingStreetUnavailableCheck = unavailableCheck
                            handler.postDelayed(unavailableCheck, 700L)
                            return@setOnStreetViewPanoramaChangeListener
                        }

                        pendingStreetUnavailableCheck?.let { handler.removeCallbacks(it) }
                        pendingStreetUnavailableCheck = null
                        streetViewHasPanorama = true
                        streetViewLoading = false
                        streetViewUnavailableTarget = null
                        binding.actionStreetView.isEnabled = true
                        streetViewContainer?.isVisible = true
                        addOrUpdateStreetViewPegman(location.position)
                        puntoFijo?.alCambiarFoto()
                        actualizarStreetViewEstadoDesdeSheet()
                        actualizarStreetViewUi()
                    }
                }
                streetViewLoading = true
                panorama.setPosition(target, VistaCalleActivity.RADIO_FOTO, StreetViewSource.OUTDOOR)
            }
        }

        panoramaView.isVisible = true
        if (!streetViewStarted) {
            panoramaView.onStart()
            streetViewStarted = true
        }
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && !streetViewResumed) {
            panoramaView.onResume()
            streetViewResumed = true
        }
        actualizarStreetViewInfoOverlay()
    }

    private fun releaseStreetViewResources() {
        val panorama = streetViewPanorama
        panorama?.setOnStreetViewPanoramaChangeListener(null)
        panorama?.setOnStreetViewPanoramaCameraChangeListener(null)
        svHeadingArrow = null
        puntoFijo?.usar(null)
        puntoFijo = null

        streetViewPanorama = null
        streetViewHasPanorama = false
        streetViewLoading = false
        pendingStreetUnavailableCheck?.let { handler.removeCallbacks(it) }
        pendingStreetUnavailableCheck = null

        val panoramaView = streetViewPanoramaView ?: return
        if (streetViewResumed) {
            panoramaView.onPause()
            streetViewResumed = false
        }
        if (streetViewStarted) {
            panoramaView.onStop()
            streetViewStarted = false
        }
        if (streetViewCreated) {
            panoramaView.onDestroy()
            streetViewCreated = false
        }

        // OOM prevention: destruimos el renderer de Street View al cerrar el sheet,
        // evitando que MapView + StreetView mantengan buffers pesados en paralelo.
        streetViewContainer?.removeView(panoramaView)
        streetViewPanoramaView = null
    }

    private fun actualizarStreetViewEstadoDesdeSheet() {
        val target = getStreetViewTargetOrNull()
        val unavailableForTarget = target != null && streetViewUnavailableTarget.sameCoordinateAs(target)
        val estado = when {
            streetViewMode == StreetViewMode.HIDDEN -> LocalizacionViewModel.StreetViewState.CLOSED
            streetViewLoading -> LocalizacionViewModel.StreetViewState.LOADING
            streetViewHasPanorama && streetViewMode == StreetViewMode.EXPANDED ->
                LocalizacionViewModel.StreetViewState.FULLSCREEN
            streetViewHasPanorama && streetViewMode == StreetViewMode.COLLAPSED ->
                LocalizacionViewModel.StreetViewState.MINIMIZED
            unavailableForTarget -> LocalizacionViewModel.StreetViewState.UNAVAILABLE
            else -> LocalizacionViewModel.StreetViewState.LOADING
        }
        viewModel.actualizarStreetViewEstado(estado)
    }

    private fun renderizarStreetViewEstado(estado: LocalizacionViewModel.StreetViewState) {
        val loading = estado == LocalizacionViewModel.StreetViewState.LOADING
        val unavailable = estado == LocalizacionViewModel.StreetViewState.UNAVAILABLE
        val active = estado == LocalizacionViewModel.StreetViewState.FULLSCREEN ||
            estado == LocalizacionViewModel.StreetViewState.MINIMIZED ||
            estado == LocalizacionViewModel.StreetViewState.LOADING

        binding.streetViewLoadingContainer.isVisible = loading
        binding.streetViewEmptyState.isVisible = unavailable
        streetViewPanoramaView?.isVisible = active && !unavailable

        binding.streetViewActionExpand.isVisible = estado == LocalizacionViewModel.StreetViewState.MINIMIZED
        binding.streetViewActionMinimize.isVisible = estado == LocalizacionViewModel.StreetViewState.FULLSCREEN
        binding.streetViewActionSurfaceMode.isVisible = active && !unavailable
    }

    // Reset de textos y cámara a vista país
    /** Con una calle elegida el panel se recoge, para dejar el mapa a la vista. */
    private fun mostrarBusqueda(abierta: Boolean) {
        binding.camposBusqueda.isVisible = abierta
        binding.btnBusqueda.isVisible = binding.tilPoste.isVisible
        binding.btnBusqueda.setIconResource(if (abierta) R.drawable.ic_close_sheet else R.drawable.ic_search)
        binding.btnBusqueda.contentDescription = getString(if (abierta) R.string.localizacion_ocultar_busqueda else R.string.localizacion_cambiar_busqueda)
    }

    private fun limpiarCamposDeTexto() {
        binding.locationTitle.text = getString(R.string.localizacion_overlay_title)
        binding.locationCoordinates.text = getString(R.string.localizacion_placeholder_coordenadas)
        binding.tilPoste.isVisible = false
        binding.tvNotaPoste.isVisible = false
        mostrarBusqueda(true)
        binding.btnAnterior.isVisible = false
        binding.btnSiguiente.isVisible = false
        binding.actionShare.isEnabled = false
        centrarMapaEnCostaRica()
        hasCenteredOnUser = false
        binding.actionStreetView.isEnabled = false
        binding.actionCopy.isEnabled = false
        binding.actionCenter.isEnabled = false
        binding.actionNavigate.isEnabled = false
        streetViewHasPanorama = false
        streetViewLoading = false
        pendingStreetViewLatLng = null
        cerrarStreetView()
    }

    // ---------------------------------------------------------------------------------------------
    // MapView / GoogleMap
    // ---------------------------------------------------------------------------------------------
    private fun inicializarMapaVista(savedInstanceState: Bundle?) {
        val mapaBundle: Bundle? = savedInstanceState?.getBundle(CLAVE_MAPA_VISTA_BUNDLE)
        mapaVista = binding.mapView
        mapaVista.onCreate(mapaBundle)
        mapaVista.getMapAsync(this)
    }


    override fun onMapReady(map: GoogleMap) {
        mapaGoogle = map

        // Controles de UI
        mapaGoogle?.uiSettings?.apply {
            isZoomControlsEnabled = false        // reemplazado por fabZoomIn/fabZoomOut
            isMyLocationButtonEnabled = false    // reemplazado por fabRelocate
            isMapToolbarEnabled = false
            isZoomGesturesEnabled = true
            isTiltGesturesEnabled = true
            isCompassEnabled = true
            isRotateGesturesEnabled = true
            isScrollGesturesEnabledDuringRotateOrZoom = true
            isScrollGesturesEnabled = true
            isIndoorLevelPickerEnabled = false
        }
        // Empujar la brújula nativa hacia abajo para que no quede tapada por overlayTop
        val topPadPx = (140 * resources.displayMetrics.density).toInt()
        mapaGoogle?.setPadding(0, topPadPx, 0, 0)
        mapaGoogle?.apply {
            currentMapLayerIndex = mapLayers.indexOf(mapType).takeIf { it >= 0 } ?: 0
            // Mapa más liviano: desactivamos capas pesadas para reducir uso de memoria/GPU.
            isTrafficEnabled = false
            isBuildingsEnabled = true
            isIndoorEnabled = false
            setMinZoomPreference(3f)
            setMaxZoomPreference(21f)
            setOnMyLocationButtonClickListener {
                followLocationEnabled = true
                hasCenteredOnUser = false
                solicitarUbicacionActual(force = true)
                true
            }
        }

        rotulos = mapaGoogle?.let { Rotulos(requireContext(), it) }
        configurarInfoWindowPersonalizadoSiHaceFalta()
        configurarInteraccionMarcadores()
        setupCameraListeners()        // mueve/idle centralizado
        verificarPermisosUbicacion()  // si ya hay permiso, activa myLocation + updates
        centrarMapaEnCostaRica()
        renderizarMarcadoresCalles(viewModel.marcadoresCalles.value.orEmpty())
        encuadrarCalles(viewModel.marcadoresCalles.value.orEmpty())
    }

    // Listener único para coordinar gestos (move started), movimiento (move) y fin (idle)
    private fun setupCameraListeners() {
        val map = mapaGoogle ?: return

        // 1) Inicio de movimiento (gesto del usuario)
        map.setOnCameraMoveStartedListener { reason ->
            if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) {
                userIsInteracting = true
                followLocationEnabled = false
                actualizarAutorrotacionRuntime(false)
                userRotatedDuringGesture = false
                lastCompassBearing = mapaGoogle?.cameraPosition?.bearing?.let { normalizeBearing(it) }
                lastBearingUpdateAt = SystemClock.elapsedRealtime()
                gestureStartBearing = lastCompassBearing
                Log.d("Localizacion", "Gesto detectado → autorrotación OFF")
            }
        }

        // 2) Movimiento continuo (señal para activar autorrotación si giran el mapa explícitamente)
        map.setOnCameraMoveListener {
            val bearing = mapaGoogle?.cameraPosition?.bearing ?: return@setOnCameraMoveListener
            // Si el usuario realmente giró el mapa (bearing cambia), permitimos autorrotación posterior
            if (userIsInteracting) {
                gestureStartBearing?.let { start ->
                    if (abs(deltaBearing(start, bearing)) > 1) {
                        userRotatedDuringGesture = true
                    }
                }
            }
            // Si la orientación es ~Norte durante el movimiento, inferimos toque de brújula
            if (abs(bearing) < 1) {
                actualizarAutorrotacionRuntime(false)
                isCompassTouched = true
            }
        }

        // 3) Fin de movimiento (IDLE ÚNICO)
        map.setOnCameraIdleListener {
            rotulos?.acomodar()
            val bearing = mapaGoogle?.cameraPosition?.bearing ?: 0f

            // Si quedó en ~Norte y veníamos “tocando brújula”, mantener autorrotación OFF
            if (abs(bearing) < 1 && isCompassTouched) {
                actualizarAutorrotacionRuntime(false)
                isCompassTouched = false
                Log.d("Localizacion", "Idle ~Norte → autorrotación OFF por brújula")
            }

            if (userIsInteracting) {
                userIsInteracting = false
                actualizarAutorrotacionRuntime(userRotatedDuringGesture && !isCompassTouched)
                userRotatedDuringGesture = false
            }

            lastCompassBearing = normalizeBearing(bearing)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Permisos / Ubicación
    // ---------------------------------------------------------------------------------------------
    private fun verificarPermisosUbicacion() {
        val fine = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED) {
            pedirActivarUbicacionSiOcupa()
            enableMyLocationAndStartUpdates()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun enableMyLocationAndStartUpdates() {
        val fine = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) return

        mapaGoogle?.isMyLocationEnabled = true
        if (!locationUpdatesActive) {
            lastLocationReceivedAt = SystemClock.elapsedRealtime()
            fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper())
            locationUpdatesActive = true
        }
        if (!followLocationEnabled) {
            hasCenteredOnUser = false
        }
        solicitarUbicacionActual(force = true)
    }

    private fun stopLocationUpdates() {
        if (locationUpdatesActive) {
            fusedLocationClient.removeLocationUpdates(locationCallback)
            locationUpdatesActive = false
        }
        singleLocationToken?.cancel()
        singleLocationToken = null
    }

    // ---------------------------------------------------------------------------------------------
    // Cámara / Marcadores
    // ---------------------------------------------------------------------------------------------
    private fun centrarMapaEnCostaRica() {
        val cr = LatLng(9.7489, -83.7534)
        mapaGoogle?.moveCamera(CameraUpdateFactory.newLatLngZoom(cr, 7f))
        lastCompassBearing = null
    }

    private fun actualizarUbicacionMapa(
        latitud: Double,
        longitud: Double,
        codigoPueblo: String?,
        numeroCalle: String?,
        numeroPoste: String?,
        elegida: LocalizacionViewModel.Localizacion
    ) {
        followLocationEnabled = false

        val map = mapaGoogle ?: return
        val ubicacion = LatLng(latitud, longitud)
        val posteTitulo = nombreDe(elegida)

        // Formato con ceros a la izquierda: PPPP-CCC-XXX-00
        val snippetInfo = if (elegida.medidor.isNotEmpty()) codigoDe(elegida) else buildString {
            append((codigoPueblo ?: "0").padStart(4, '0'))
            append("-")
            append((numeroCalle ?: "0").padStart(3, '0'))
            append("-")
            append((numeroPoste ?: "0").padStart(3, '0'))
            append("-00")
        }

        val numeroPosteInt = numeroPoste?.toIntOrNull() ?: 0
        if (marcador == null) {
            marcador = map.addMarker(
                MarkerOptions()
                    .position(ubicacion)
                    .icon(createSelectedPinMarker(numeroPosteInt))
                    .title(posteTitulo)
                    .snippet(snippetInfo)
                    .zIndex(5f)
            )
            marcador?.showInfoWindow()
        } else {
            marcador?.apply {
                position = ubicacion
                title = posteTitulo
                snippet = snippetInfo
                setIcon(createSelectedPinMarker(numeroPosteInt))
                hideInfoWindow()
                showInfoWindow()
            }
        }


        val cameraPosition = CameraPosition.Builder()
            .target(ubicacion)
            .zoom(if (elegida.medidor.isEmpty()) 17f else 19f)
            .bearing(map.cameraPosition.bearing)
            .tilt(45f)
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(cameraPosition), 600, null)
        lastCompassBearing = normalizeBearing(cameraPosition.bearing)
        lastBearingUpdateAt = SystemClock.elapsedRealtime()
    }

    private fun normalizeBearing(raw: Float): Float {
        var value = raw
        while (value < 0f) value += 360f
        while (value >= 360f) value -= 360f
        return value
    }

    private fun deltaBearing(from: Float, to: Float): Float {
        val diff = (to - from + 540f) % 360f - 180f
        return diff
    }

    private fun smoothBearing(previous: Float, target: Float): Float {
        val delta = deltaBearing(previous, target)
        val adjusted = previous + delta * BEARING_SMOOTHING
        return normalizeBearing(adjusted)
    }

    private fun configurarInfoWindowPersonalizadoSiHaceFalta() {
        if (infoWindowAdapterConfigured) return
        mapaGoogle?.setInfoWindowAdapter(object : GoogleMap.InfoWindowAdapter {
            override fun getInfoWindow(marker: Marker): View {
                val v = layoutInflater.inflate(R.layout.custom_info_window, null)
                v.findViewById<TextView>(R.id.titulo).text = marker.title
                v.findViewById<TextView>(R.id.snippet).text = marker.snippet
                return v
            }
            override fun getInfoContents(marker: Marker): View? = null
        })
        infoWindowAdapterConfigured = true
    }

    private fun irAVistaAereaDesdeStreetView() {
        val loc = viewModel.localizacion.value
        if (loc == null) {
            Snackbar.make(binding.root, getString(R.string.localizacion_toast_sin_ubicacion_mapa), Snackbar.LENGTH_SHORT).show()
            return
        }
        cerrarStreetView()
        mapaGoogle?.mapType = GoogleMap.MAP_TYPE_HYBRID
        currentMapLayerIndex = mapLayers.indexOf(GoogleMap.MAP_TYPE_HYBRID)
        centrarMapaEnLocalizacion()
    }

    private fun configurarInteraccionMarcadores() {
        mapaGoogle?.setOnMarkerClickListener { marker ->
            val id = when (val clave = marker.tag) {
                is Int -> clave
                is Poste -> { viewModel.elegirPosteDelMapa(clave); return@setOnMarkerClickListener true }
                is PuntoMedidor -> { viewModel.elegirMedidorDelMapa(clave); return@setOnMarkerClickListener true }
                else -> return@setOnMarkerClickListener false
            }
            viewModel.elegirPorId(id)
            true
        }
        // Tocar el mapa elige la localización registrada más cercana al dedo.
        mapaGoogle?.setOnMapClickListener { viewModel.elegirCercana(it.latitude, it.longitude, ALCANCE_TOQUE) {} }
    }

    /** Cada calle con su número y, de cerca, cada poste con su código y su lámpara. */
    private fun ponerRotulos() {
        val tramos = if (mostrarCalles) viewModel.tramos().take(MAXIMO_MARCADORES) else emptyList()
        val postes = if (mostrarCalles) viewModel.postes.value.orEmpty() else emptyList()
        val pueblo = viewModel.puebloElegido?.id?.toString()?.padStart(4, '0').orEmpty()
        val calles = tramos.distinctBy { it.calle }.map {
            Rotulo(it.id, getString(R.string.localizacion_rotulo_calle, it.calle), it.punto.lat, it.punto.lng, LADO_ROTULO, hasta = if (postes.isEmpty()) 99f else ReglasRotulo.ZOOM_POSTES, principal = true)
        }
        val codigos = if (postes.isNotEmpty()) postes.map {
            Rotulo(it, ReglasRotulo.dePoste(pueblo, it), it.lat, it.lng, LADO_ROTULO, ReglasRotulo.notaDePoste(it), ReglasRotulo.ZOOM_POSTES, figura = Figura.POSTE)
        } else tramos.map {
            Rotulo(it.id, ReglasRotulo.codigo("%s%03d%03d00".format(Locale.ROOT, pueblo, it.calle, it.poste)), it.punto.lat, it.punto.lng, LADO_ROTULO, desde = ReglasRotulo.ZOOM_POSTES)
        }
        val medidores = if (mostrarCalles) viewModel.medidores.value.orEmpty().map {
            Rotulo(it, ReglasRotulo.codigo(it.localizacion), it.lat, it.lng, LADO_ROTULO + 2, desde = ReglasRotulo.ZOOM_MEDIDORES, figura = Figura.MEDIDOR)
        } else emptyList()
        rotulos?.poner(calles + codigos + medidores)
    }

    private fun renderizarMarcadoresCalles(markers: List<LocalizacionViewModel.MarcadorCalle>) {
        val map = mapaGoogle ?: return
        map.clear()
        rotulos?.olvidar()
        marcador = null
        streetViewPegmanMarker = null  // map.clear() elimina todos los marcadores

        if (mostrarCalles) {
            RedDeCalles.trazos(markers.map { it.tramo }).forEach { linea ->
                map.addPolyline(
                    PolylineOptions().addAll(linea.puntos.map { it.enMapa() }).width(5 * resources.displayMetrics.density)
                        .color(ColorUtils.setAlphaComponent(colorDeCalle(linea.calle), 180)).jointType(JointType.ROUND)
                )
            }
            markers.take(MAXIMO_MARCADORES).forEach { marker ->
                map.addMarker(
                    MarkerOptions()
                        .position(marker.tramo.punto.enMapa())
                        .anchor(0.5f, 0.5f)
                        .icon(marcadorDeCalle(marker.tramo.calle))
                        .title(getString(R.string.localizacion_marker_poste_unico, marker.tramo.poste))
                        .snippet(marker.snippet)
                )?.tag = marker.tramo.id
            }
        }
        ponerRotulos()

        val loc = viewModel.localizacion.value ?: return
        val codigoPueblo = viewModel.puebloElegido?.id?.toString()
        actualizarUbicacionMapa(
            latitud = loc.latitud,
            longitud = loc.longitud,
            codigoPueblo = codigoPueblo,
            numeroCalle = loc.calleValor.toString(),
            numeroPoste = loc.delPoste.toString(),
            elegida = loc
        )

        // Re-agregar pegman si Street View estaba activo antes del clear
        if (streetViewMode != StreetViewMode.HIDDEN) {
            val target = getStreetViewTargetOrNull()
            if (target != null) addOrUpdateStreetViewPegman(target)
        }
    }

    private fun alternarCapaMapa() {
        val map = mapaGoogle ?: return
        currentMapLayerIndex = (currentMapLayerIndex + 1) % mapLayers.size
        val nuevoTipo = mapLayers[currentMapLayerIndex]
        map.mapType = nuevoTipo
        val descripcion = when (nuevoTipo) {
            GoogleMap.MAP_TYPE_SATELLITE -> getString(R.string.localizacion_map_layer_satellite)
            GoogleMap.MAP_TYPE_HYBRID -> getString(R.string.localizacion_map_layer_hybrid)
            else -> getString(R.string.localizacion_map_layer_normal)
        }
        binding.actionMapLayer.contentDescription = descripcion
        Snackbar.make(binding.root, descripcion, Snackbar.LENGTH_SHORT).show()
    }

    private fun alternarVisibilidadCalles() {
        if (!hayPuebloSeleccionado()) return
        mostrarCalles = !mostrarCalles
        actualizarBotonCalles()
        renderizarMarcadoresCalles(viewModel.marcadoresCalles.value.orEmpty())
    }

    private fun actualizarBotonCalles() {
        val habilitado = hayPuebloSeleccionado()
        val icon = if (mostrarCalles) R.drawable.disabled_visible_24px else R.drawable.ic_visibility_off
        val legend = if (mostrarCalles) {
            getString(R.string.localizacion_ocultar_calles)
        } else {
            getString(R.string.localizacion_mostrar_calles)
        }
        binding.actionToggleStreets.isEnabled = habilitado
        binding.actionToggleStreets.setIconResource(icon)
        binding.actionToggleStreets.contentDescription = legend
    }

    private fun hayPuebloSeleccionado(): Boolean = viewModel.puebloElegido != null

    private fun isValidCoordinate(lat: Double?, lng: Double?): Boolean {
        if (lat == null || lng == null) return false
        return lat != 0.0 || lng != 0.0
    }

    private fun getStreetViewTargetOrNull(): LatLng? {
        val latLng = pendingStreetViewLatLng
        if (isValidCoordinate(latLng?.latitude, latLng?.longitude)) return latLng

        val loc = viewModel.localizacion.value ?: return null
        if (!isValidCoordinate(loc.latitud, loc.longitud)) return null
        return LatLng(loc.latitud, loc.longitud)
    }

    private fun LatLng?.sameCoordinateAs(other: LatLng): Boolean {
        val current = this ?: return false
        return current.latitude == other.latitude && current.longitude == other.longitude
    }

    private fun colorDeCalle(calle: Int) =
        ContextCompat.getColor(requireContext(), coloresDeCalle[RedDeCalles.indiceDeColor(calle, coloresDeCalle.size)])

    /** Punto pequeño del color de su calle. */
    private fun marcadorDeCalle(calle: Int): BitmapDescriptor {
        val color = colorDeCalle(calle)
        return marcadoresDeCalle.getOrPut(color) {
            val density = resources.displayMetrics.density
            val lado = (15f * density).toInt()
            val bitmap = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.color = android.graphics.Color.WHITE
            canvas.drawCircle(lado / 2f, lado / 2f, lado / 2f, paint)
            paint.color = color
            canvas.drawCircle(lado / 2f, lado / 2f, lado / 2f - 2 * density, paint)
            BitmapDescriptorFactory.fromBitmap(bitmap)
        }
    }

    /** Pin ICE azul con el número de poste — para la localización seleccionada. */
    private fun createSelectedPinMarker(number: Int): BitmapDescriptor {
        selectedPinCache[number]?.let { return it }
        val density = resources.displayMetrics.density
        val wPx = (26f * density).toInt()
        val hPx = (40f * density).toInt()
        val bitmap = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val cx = wPx / 2f
        val cr = wPx / 2f - density
        val cy = cr + density
        val path = android.graphics.Path()
        path.addCircle(cx, cy, cr, android.graphics.Path.Direction.CW)
        path.moveTo(cx - cr * 0.42f, cy + cr * 0.62f)
        path.lineTo(cx + cr * 0.42f, cy + cr * 0.62f)
        path.lineTo(cx, hPx.toFloat() - density)
        path.close()
        paint.color = android.graphics.Color.parseColor("#005DAA")
        canvas.drawPath(path, paint)
        paint.color = android.graphics.Color.WHITE
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = density * 1.8f
        canvas.drawCircle(cx, cy, cr - density, paint)
        paint.style = android.graphics.Paint.Style.FILL
        if (number > 0) {
            val textSizePx = 8.5f * density
            paint.color = android.graphics.Color.WHITE
            paint.textSize = textSizePx
            paint.textAlign = android.graphics.Paint.Align.CENTER
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            canvas.drawText(number.toString(), cx, cy + textSizePx * 0.36f, paint)
        }
        val descriptor = BitmapDescriptorFactory.fromBitmap(bitmap)
        selectedPinCache[number] = descriptor
        return descriptor
    }

    /** Círculo azul estilo GPS que indica la posición de la cámara Street View en el mapa. */
    /**
     * Icono direccional (círculo + cono de visión) al estilo del "pegman" de Google Maps,
     * en vez del punto azul plano anterior (que no comunicaba hacia dónde mira la cámara).
     * El cono apunta "hacia arriba" en el bitmap; `.flat(true)` + `marker.rotation` en
     * addOrUpdateStreetViewPegman() lo orientan según camera.bearing en el mapa real.
     */
    private fun createStreetViewPositionMarker(): BitmapDescriptor {
        val density = resources.displayMetrics.density
        val sizePx = (52f * density).toInt()
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val circleR = sizePx * 0.22f

        // Cono de visión (semitransparente), apuntando hacia arriba (norte del bitmap).
        val conePath = android.graphics.Path()
        val coneLength = sizePx * 0.46f
        val coneHalfWidthRad = Math.toRadians(32.0)
        val tipX = cx
        val tipY = cy - coneLength
        val leftX = (cx - coneLength * sin(coneHalfWidthRad)).toFloat()
        val leftY = (cy - coneLength * cos(coneHalfWidthRad)).toFloat()
        val rightX = (cx + coneLength * sin(coneHalfWidthRad)).toFloat()
        val rightY = leftY
        conePath.moveTo(cx, cy)
        conePath.lineTo(leftX, leftY)
        conePath.lineTo(tipX, tipY)
        conePath.lineTo(rightX, rightY)
        conePath.close()
        paint.color = android.graphics.Color.parseColor("#66005DAA")
        canvas.drawPath(conePath, paint)

        // Halo blanco + círculo azul (cuerpo del pegman), igual que antes pero más chico
        // proporcionalmente para dejar espacio visual al cono.
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(cx, cy, circleR + density * 2f, paint)
        paint.color = android.graphics.Color.parseColor("#005DAA")
        canvas.drawCircle(cx, cy, circleR, paint)
        paint.color = android.graphics.Color.WHITE
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = density * 2f
        canvas.drawCircle(cx, cy, circleR, paint)

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    private fun addOrUpdateStreetViewPegman(position: LatLng) {
        val map = mapaGoogle ?: return
        if (streetViewPegmanMarker == null) {
            streetViewPegmanMarker = map.addMarker(
                MarkerOptions()
                    .position(position)
                    .icon(createStreetViewPositionMarker())
                    .anchor(0.5f, 0.5f)
                    .zIndex(10f)
                    .title("")
                    // .flat(true) es imprescindible para que .rotation se interprete respecto
                    // al norte del mapa (y gire junto con éste) en vez de siempre "mirar" a la
                    // pantalla — sin esto, la orientación de la cámara no se reflejaría bien.
                    .flat(true)
                    .rotation(0f)
            )
        } else {
            streetViewPegmanMarker?.position = position
        }
    }

    private fun actualizarStreetViewInfoOverlay() {
        val loc = viewModel.localizacion.value ?: return
        val nombrePueblo = viewModel.puebloElegido?.nombre.orEmpty()
        val nombreCalle = loc.direccion
        val addressText = if (nombreCalle.isNotBlank()) "$nombreCalle · $nombrePueblo" else nombrePueblo
        val codigoPueblo = viewModel.puebloElegido?.id?.toString()?.padStart(4, '0') ?: "0000"
        val codigoCalle = loc.calleValor.toString().padStart(3, '0')
        val posteNum = loc.delPoste.toString().padStart(3, '0')
        val codeText = "$codigoPueblo-$codigoCalle-$posteNum"
        _binding?.streetViewAddressText?.text = addressText
        if (codeText.isNotBlank() && codeText != "0000-000-000") {
            _binding?.streetViewCodeBadge?.text = codeText
            _binding?.streetViewCodeBadge?.visibility = View.VISIBLE
        }
    }

    private fun buildShareMessage(): String? {
    val loc = viewModel.localizacion.value ?: return null
    val lat = loc.latitud
    val lng = loc.longitud

    val codigoPueblo = viewModel.puebloElegido?.id?.toString()?.padStart(4, '0') ?: "0000"
    val nombrePueblo = viewModel.puebloElegido?.nombre.orEmpty()

    val codigoCalle = loc.calleValor.toString().padStart(3, '0')
    val nombreCalle = loc.direccion

    val posteDesde = loc.delPoste.toString().padStart(3, '0')
    val posteHasta = loc.alPoste.takeIf { it != 0 && it != loc.delPoste }
        ?.toString()
        ?.padStart(3, '0')

    val codigoCompleto = codigoDe(loc)

    val mapsUrl = "https://maps.google.com/?q=$lat,$lng"

    return buildString {
        appendLine("LOCALIZACIÓN ICE")
        appendLine("━━━━━━━━━━━━━━━━━━")
        appendLine("Pueblo: $nombrePueblo")
        appendLine("Calle: $nombreCalle")

        appendLine(
            if (posteHasta != null)
                "Postes: $posteDesde a $posteHasta"
            else
                "Poste: $posteDesde"
        )

        appendLine("Código: $codigoCompleto")
        if (loc.numeroMedidor.isNotBlank()) appendLine("Medidor: ${loc.numeroMedidor}")
        if (loc.nise.isNotBlank()) appendLine("NISE: ${loc.nise}")
        appendLine()
        appendLine("Coordenadas:")
        appendLine("   $lat , $lng")
        appendLine()
        appendLine("Google Maps:")
        appendLine(mapsUrl)
    }
}



    private fun compartirLocalizacion() {
    val message = buildShareMessage()
    if (message == null) {
        Snackbar.make(binding.root, getString(R.string.localizacion_toast_no_compartir), Snackbar.LENGTH_SHORT).show()
        return
    }

    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, message)
    }

    startActivity(Intent.createChooser(shareIntent, "Compartir localización"))
}


    private fun mostrarOpcionesDeNavegacion() {
        val loc = viewModel.localizacion.value
        val lat = loc?.latitud
        val lng = loc?.longitud

        if (lat == null || lng == null) {
            Snackbar.make(binding.root, getString(R.string.localizacion_toast_sin_ubicacion_mapa), Snackbar.LENGTH_SHORT).show()
            return
        }

        AveriaMapLauncher.show(
            context = requireContext(),
            lat = lat,
            lng = lng,
            label = tituloDe(loc)
        ) {
            Snackbar.make(binding.root, getString(R.string.localizacion_toast_sin_apps_mapa), Snackbar.LENGTH_LONG).show()
        }
    }

    private fun centrarMapaEnLocalizacion() {
        val loc = viewModel.localizacion.value
        val lat = loc?.latitud
        val lng = loc?.longitud
        if (lat == null || lng == null) {
            Snackbar.make(binding.root, getString(R.string.localizacion_toast_sin_ubicacion_mapa), Snackbar.LENGTH_SHORT).show()
            return
        }
        val ubicacion = LatLng(lat, lng)
        val cameraPosition = CameraPosition.Builder()
            .target(ubicacion)
            .zoom(17f)
            .bearing(mapaGoogle?.cameraPosition?.bearing ?: 0f)
            .tilt(45f)
            .build()
        mapaGoogle?.animateCamera(CameraUpdateFactory.newCameraPosition(cameraPosition))
    }

   private fun copiarCoordenadas() {
    val message = buildShareMessage()
    if (message == null) {
        Snackbar.make(binding.root, getString(R.string.localizacion_toast_sin_ubicacion_mapa), Snackbar.LENGTH_SHORT).show()
        return
    }

    val clipboard = requireContext()
        .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    clipboard.setPrimaryClip(
        ClipData.newPlainText("Localizacion ICE", message)
    )

    Snackbar.make(binding.root, "Información copiada correctamente", Snackbar.LENGTH_SHORT).show()
}


    // ---------------------------------------------------------------------------------------------
    // Sensores / Autorrotación
    // ---------------------------------------------------------------------------------------------
    override fun onSensorChanged(event: SensorEvent?) {
        val map = mapaGoogle ?: return
        if (event == null || event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        if (!debeAutorrotar() || isCompassTouched || userIsInteracting) return

        val rotationMatrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)

        val orientation = FloatArray(3)
        SensorManager.getOrientation(rotationMatrix, orientation)

        val rawBearing = toDegrees(orientation[0].toDouble()).toFloat()
        val normalizedBearing = normalizeBearing(rawBearing)
        val smoothed = lastCompassBearing?.let { smoothBearing(it, normalizedBearing) } ?: normalizedBearing
        val currentBearing = normalizeBearing(map.cameraPosition.bearing)
        val delta = deltaBearing(currentBearing, smoothed)
        val now = SystemClock.elapsedRealtime()

        if (abs(delta) > BEARING_THRESHOLD_DEG && now - lastBearingUpdateAt > BEARING_MIN_INTERVAL_MS) {
            lastCompassBearing = smoothed
            lastBearingUpdateAt = now
            val pos = CameraPosition.Builder(map.cameraPosition)
                .bearing(smoothed)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(pos))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Log de diagnóstico; útil para soporte si el sensor se degrada
        when (accuracy) {
            SensorManager.SENSOR_STATUS_NO_CONTACT -> Log.w("Sensor", "Sin contacto con el sensor")
            SensorManager.SENSOR_STATUS_UNRELIABLE -> Log.w("Sensor", "Precisión no confiable")
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> Log.i("Sensor", "Precisión baja")
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> Log.i("Sensor", "Precisión media")
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> Log.i("Sensor", "Precisión alta")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Ciclo de vida MapView/Sensores
    // ---------------------------------------------------------------------------------------------
    override fun onStart() {
        super.onStart()
        binding.mapView.onStart()
        if (streetViewCreated && !streetViewStarted) {
            streetViewPanoramaView?.onStart()
            streetViewStarted = true
        }
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        if (streetViewCreated && streetViewMode != StreetViewMode.HIDDEN && !streetViewResumed) {
            streetViewPanoramaView?.onResume()
            streetViewResumed = true
        }
        rotationVectorSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        val fine = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION)
        if ((fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED) && !locationUpdatesActive) {
            enableMyLocationAndStartUpdates()
        }
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        if (streetViewResumed) {
            streetViewPanoramaView?.onPause()
            streetViewResumed = false
        }
        stopLocationUpdates()
        sensorManager.unregisterListener(this)
    }

    override fun onStop() {
        super.onStop()
        stopLocationUpdates()
        sensorManager.unregisterListener(this)
        binding.mapView.onStop()
        if (streetViewStarted) {
            streetViewPanoramaView?.onStop()
            streetViewStarted = false
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        stopLocationUpdates()
        sensorManager.unregisterListener(this)
        mapaGoogle?.setOnCameraMoveStartedListener(null)
        mapaGoogle?.setOnCameraMoveListener(null)
        mapaGoogle?.setOnCameraIdleListener(null)
        mapaGoogle?.setOnMyLocationButtonClickListener(null)
        mapaGoogle?.setOnMapClickListener(null)
        mapaGoogle?.setInfoWindowAdapter(null)
        infoWindowAdapterConfigured = false
        binding.mapView.onDestroy()
        releaseStreetViewResources()
        handler.removeCallbacksAndMessages(null)
        singleLocationToken?.cancel()
        singleLocationToken = null
        streetViewPanorama = null
        streetViewPegmanMarker?.remove()
        streetViewPegmanMarker = null
        rotulos = null
        marcadoresDeCalle.clear()
        selectedPinCache.clear()
        svHeadingArrow = null
        streetViewContainer = null
        _binding = null
        mapaGoogle = null
        marcador = null
    }

    override fun onLowMemory() {
        super.onLowMemory()
        _binding?.mapView?.onLowMemory()
        streetViewPanoramaView?.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val mapaBundle = outState.getBundle(CLAVE_MAPA_VISTA_BUNDLE) ?: Bundle()
        // En la pila de navegación el fragmento sigue vivo sin vista.
        _binding?.mapView?.onSaveInstanceState(mapaBundle)
        outState.putBundle(CLAVE_MAPA_VISTA_BUNDLE, mapaBundle)
        if (streetViewCreated) {
            val streetBundle = outState.getBundle(CLAVE_STREET_VIEW_BUNDLE) ?: Bundle()
            streetViewPanoramaView?.onSaveInstanceState(streetBundle)
            outState.putBundle(CLAVE_STREET_VIEW_BUNDLE, streetBundle)
        }
    }

    private fun actualizarStreetViewSiEstaActivo() {
        if (streetViewMode == StreetViewMode.HIDDEN || !streetViewCreated) return
        val panorama = streetViewPanorama ?: return
        val target = getStreetViewTargetOrNull() ?: return
        streetViewLoading = true
        viewModel.actualizarStreetViewEstado(LocalizacionViewModel.StreetViewState.LOADING)
        actualizarStreetViewUi()
        puntoFijo?.marcar(target)
        panorama.setPosition(target, VistaCalleActivity.RADIO_FOTO, StreetViewSource.OUTDOOR)
    }

    private fun actualizarStreetViewUi() {
        val state = viewModel.streetViewState.value ?: LocalizacionViewModel.StreetViewState.CLOSED
        renderizarStreetViewEstado(state)
    }

    private fun actualizarAutorrotacionRuntime(enabled: Boolean) {
        runtimeAutoRotateEnabled = enabled && autoRotatePreference
    }

    private fun debeAutorrotar(): Boolean = autoRotatePreference && runtimeAutoRotateEnabled

    private fun isLocationEnabled(): Boolean {
        val lm = requireContext().getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        return lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ||
            lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
    }

    private fun pedirActivarUbicacionSiOcupa() {
        if (!isLocationEnabled() && !gpsActivarPromptShown) {
            gpsActivarPromptShown = true
            Snackbar.make(
                binding.root,
                "Ubicación desactivada. Activá GPS para centrar.",
                Snackbar.LENGTH_LONG
            ).setAction("Activar") {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }.show()
        }
    }

    private fun solicitarUbicacionActual(force: Boolean = false) {
        val fine = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) return

        pedirActivarUbicacionSiOcupa()

        try {
            fusedLocationClient.lastLocation
                .addOnSuccessListener { location ->
                    if (location != null) {
                        manejarUbicacionUsuario(location)
                    } else if (force) {
                        solicitarUbicacionPrecisa()
                    }
                }
                .addOnFailureListener { throwable ->
                    Log.e("Localizacion", "Error obteniendo lastLocation", throwable)
                    if (force) solicitarUbicacionPrecisa()
                }
        } catch (sec: SecurityException) {
            Log.e("Localizacion", "Permiso de ubicación perdido", sec)
        }
    }

    private fun solicitarUbicacionPrecisa() {
        if (!isAdded || view == null) return
        val fine = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) return

        singleLocationToken?.cancel()
        val tokenSource = CancellationTokenSource().also { singleLocationToken = it }
        try {
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
                .addOnSuccessListener { location ->
                    if (location != null) manejarUbicacionUsuario(location)
                }
                .addOnFailureListener { throwable ->
                    Log.e("Localizacion", "Error en getCurrentLocation", throwable)
                }
        } catch (sec: SecurityException) {
            Log.e("Localizacion", "Permiso de ubicación perdido durante getCurrentLocation", sec)
        }
    }

    private fun manejarUbicacionUsuario(location: Location) {
        // El GPS puede responder con la pantalla ya cerrada.
        if (!isAdded || view == null) return
        lastLocationReceivedAt = SystemClock.elapsedRealtime()
        ocultarIndicadorGps()
        ultimaUbicacion = Coordenada(location.latitude, location.longitude)
        if (buscandoCercana) {
            buscandoCercana = false
            followLocationEnabled = false
            viewModel.elegirCercana(location.latitude, location.longitude, ALCANCE_CERCANA) { metros ->
                val raiz = _binding?.root ?: return@elegirCercana
                if (metros == null) moverCamaraAUbicacion(location, animate = true)
                val texto = metros?.let { getString(R.string.localizacion_cercana_a, RedDeCalles.textoDistancia(it)) }
                    ?: getString(R.string.localizacion_sin_cercanas)
                Snackbar.make(raiz, texto, Snackbar.LENGTH_LONG).show()
            }
            return
        }
        if (followLocationEnabled && !userIsInteracting) {
            moverCamaraAUbicacion(location, animate = hasCenteredOnUser)
            hasCenteredOnUser = true
        }
    }

    private fun moverCamaraAUbicacion(location: Location, animate: Boolean) {
        val map = mapaGoogle ?: return
        val latLng = LatLng(location.latitude, location.longitude)
        val currentPosition = map.cameraPosition
        val zoom = max(currentPosition.zoom, 17f)

        // Usar el bearing del GPS cuando el dispositivo está en movimiento (> 0.5 m/s ≈ 1.8 km/h)
        val bearing = if (location.hasBearing() && location.speed > 0.5f) {
            normalizeBearing(location.bearing)
        } else {
            currentPosition.bearing
        }

        val position = CameraPosition.Builder()
            .target(latLng)
            .zoom(zoom)
            .bearing(bearing)
            .tilt(currentPosition.tilt)
            .build()

        if (animate) {
            // Duración = intervalo de actualización de ubicación → movimiento continuo y fluido
            map.animateCamera(CameraUpdateFactory.newCameraPosition(position), 750, null)
        } else {
            map.moveCamera(CameraUpdateFactory.newCameraPosition(position))
        }
        lastCompassBearing = normalizeBearing(bearing)
    }

    private fun mostrarIndicadorGpsNoDisponible() {
        _binding?.gpsStatusRow?.visibility = View.VISIBLE
    }

    private fun ocultarIndicadorGps() {
        _binding?.gpsStatusRow?.isVisible = false
    }

    companion object {
        /** Metros a los que se busca al tocar el mapa y al pedir la más cercana. */
        private const val ALCANCE_TOQUE = 400.0
        private const val ALCANCE_CERCANA = 5000.0
        private const val MAXIMO_MARCADORES = 1500
        private const val LADO_ROTULO = 9
        private const val ARG_LOCALIZACION = "localizacion"
        private const val ARG_MEDIDOR = "medidor"
        private const val ARG_NISE = "nise"
        private const val ARG_DIRECCION = "direccion"

        /** Para abrir el mapa en un medidor. */
        fun deMedidor(localizacion: String, medidor: String, nise: String, direccion: String) =
            bundleOf(ARG_LOCALIZACION to localizacion, ARG_MEDIDOR to medidor, ARG_NISE to nise, ARG_DIRECCION to direccion)
    }
}
