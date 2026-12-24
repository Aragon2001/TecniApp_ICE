package com.Arasoftsolutions.tecniapp_ice.ui.averias

import androidx.core.view.updateLayoutParams
import androidx.coordinatorlayout.widget.CoordinatorLayout
import android.view.Gravity
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentAveriasMapBinding
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AveriasMapFragment : Fragment(), OnMapReadyCallback {

    private var _b: FragmentAveriasMapBinding? = null
    private val b get() = _b!!

    private lateinit var googleMap: GoogleMap
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private val marcadores = mutableMapOf<String, Pair<Marker, AveriaEntity>>()
    private val iconos = mutableMapOf<Pair<Estado, Boolean>, BitmapDescriptor>()
    private var elegida: String? = null
    private var encuadrado = false

    private val pedirUbicacion = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permisos ->
        if (permisos.values.any { it }) {
            mostrarMiUbicacion()
            centerOnMyLocation()
        } else {
            avisar(R.string.localizacion_permiso_denegado)
        }
    }

    private val costaRicaCenter = LatLng(9.7489, -83.7534)
    private val twoDaysMillis = 2 * 24 * 60 * 60 * 1000L
    private val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault())

    private val repo by lazy { AveriasRepository(AppDatabase.getInstance(requireContext())) }
    private val roomRepo by lazy { RoomRepository.getInstance(requireContext()) }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _b = FragmentAveriasMapBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireActivity())
        if (resources.getBoolean(R.bool.dos_paneles)) {
            b.cardMarkerInfo.updateLayoutParams<CoordinatorLayout.LayoutParams> {
                width = (400 * resources.displayMetrics.density).toInt()
                gravity = Gravity.BOTTOM or Gravity.START
            }
        }
        b.btnMarkerCerrar.setOnClickListener { elegir(null) }
        b.fabMiUbicacion.setOnClickListener { centerOnMyLocation() }

        val mapFragment = childFragmentManager
            .findFragmentById(R.id.mapFragment) as SupportMapFragment
        mapFragment.getMapAsync(this)
    }

    override fun onMapReady(map: GoogleMap) {
        // El mapa puede quedar listo después de salir de la pantalla.
        if (_b == null || !isAdded) return
        googleMap = map

        googleMap.uiSettings.apply {
            isZoomControlsEnabled = true
            isCompassEnabled = true
            isMyLocationButtonEnabled = false
        }

        googleMap.moveCamera(CameraUpdateFactory.newLatLngZoom(costaRicaCenter, 8f))

        mostrarMiUbicacion()
        googleMap.setOnMarkerClickListener { marker ->
            elegir(marker.tag as? String)
            true
        }
        googleMap.setOnMapClickListener { elegir(null) }

        observeAverias()
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun mostrarMiUbicacion() {
        if (!hasLocationPermission() || !::googleMap.isInitialized) return
        try {
            googleMap.isMyLocationEnabled = true
        } catch (_: SecurityException) { }
    }

    private fun centerOnMyLocation() {
        if (!hasLocationPermission()) {
            pedirUbicacion.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                if (_b == null || !::googleMap.isInitialized) return@addOnSuccessListener
                if (location == null) {
                    avisar(R.string.localizacion_toast_sin_ubicacion_mapa)
                    return@addOnSuccessListener
                }
                googleMap.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 14f)
                )
            }
        } catch (_: SecurityException) { }
    }

    private fun avisar(texto: Int) {
        context?.let { Toast.makeText(it, texto, Toast.LENGTH_SHORT).show() }
    }

    private fun observeAverias() {
        val cutoff = System.currentTimeMillis() - twoDaysMillis
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            // Obtener agencias preferidas del usuario
            val preferredRaw = AveriaNotificationPreferences.getSelectedAgencies(requireContext())
            val preferredNorm = preferredRaw.map { normalizeAveriaText(it) }.toSet()

            // Si no hay preferidas, usar agencia asignada del perfil
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            val user = uid?.let { roomRepo.observarUsuario(it).first() }
            val fallbackAgency: String? = if (preferredNorm.isEmpty()) {
                user?.agencia?.takeIf { it.isNotBlank() } ?: user?.agenciaId?.takeIf { it.isNotBlank() }
            } else null

            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repo.observeParaInicio(cutoff).collectLatest { averias ->
                    val filtered = averias.filter { av ->
                        val est = av.estadoEnMapa()
                        // Para resueltas, usar el tiempo de cierre real (no el de apertura del incidente)
                        val tiempoCierre = listOfNotNull(
                            av.horaFinalMillis,
                            av.atencionHoraFinalMillis,
                            av.lastUpdated.takeIf { it > 0 }
                        ).maxOrNull()
                        val pasaFecha = when (est) {
                            Estado.ANULADA -> false
                            Estado.RESUELTA -> (tiempoCierre ?: av.fechaInicioMillis) >= cutoff
                            else -> true
                        }
                        if (!pasaFecha) return@filter false

                        // Las propias se ven siempre, aunque sean de otra agencia.
                        val propia = (uid != null && av.tecnicoAsignadoUid == uid) ||
                            VehiculoPlacaUtils.mismaPlaca(av.vehiculoAsignado, user?.placaVehiculo)
                        if (propia) return@filter true

                        // Filtro de agencia preferida — rechazar averías sin agencia definida
                        val agenciaNorm = normalizeAveriaText(av.nombreAgencia ?: av.agencia)
                        when {
                            preferredNorm.isNotEmpty() ->
                                agenciaNorm.isNotBlank() &&
                                    preferredNorm.any { pref ->
                                        agenciaNorm.contains(pref) || pref.contains(agenciaNorm)
                                    }
                            fallbackAgency != null ->
                                agenciaNorm.contains(normalizeAveriaText(fallbackAgency))
                            else -> true
                        }
                    }
                    renderMarkers(filtered)
                }
            }
        }
    }

    /** Solo toca lo que cambió: vaciar el mapa en cada aviso parpadeaba y soltaba la avería elegida. */
    private fun renderMarkers(averias: List<AveriaEntity>) {
        if (_b == null || !::googleMap.isInitialized) return
        val visibles = averias.filter { av ->
            val lat = av.lat ?: 0.0
            val lng = av.lng ?: 0.0
            lat != 0.0 && lng != 0.0
        }.associateBy { it.caseId }

        (marcadores.keys - visibles.keys).forEach { marcadores.remove(it)?.first?.remove() }
        visibles.forEach { (id, averia) ->
            val punto = LatLng(averia.lat!!, averia.lng!!)
            val previo = marcadores[id]
            val marker = previo?.first ?: googleMap.addMarker(MarkerOptions().position(punto).anchor(0.5f, 0.5f)) ?: return@forEach
            if (previo?.second != averia) {
                marker.tag = id
                marker.position = punto
                marker.title = "Avería #$id"
                marker.snippet = buildSnippet(averia)
                marker.zIndex = if (averia.estadoEnMapa() == Estado.RESUELTA) 0f else 1f
                marker.setIcon(icono(averia, id == elegida))
                marcadores[id] = marker to averia
            }
        }

        elegida?.let { id ->
            val averia = marcadores[id]?.second
            if (averia == null) elegir(null) else llenarTarjeta(averia)
        }
        if (!encuadrado && visibles.isNotEmpty()) {
            encuadrado = true
            encuadrar(visibles.values.filter { it.estadoEnMapa() != Estado.RESUELTA }.ifEmpty { visibles.values })
        }
    }

    /** Al abrir se ve el trabajo pendiente, no el país entero. */
    private fun encuadrar(averias: Collection<AveriaEntity>) {
        val puntos = averias.map { LatLng(it.lat!!, it.lng!!) }.filter { it.latitude in 5.0..12.0 && it.longitude in -88.0..-82.0 }
        if (puntos.isEmpty()) return
        val limites = LatLngBounds.builder().apply { puntos.forEach(::include) }.build()
        val lejos = limites.northeast.latitude - limites.southwest.latitude > 0.01 || limites.northeast.longitude - limites.southwest.longitude > 0.01
        val margen = (56 * resources.displayMetrics.density).toInt()
        val ancho = b.root.width
        val alto = b.root.height
        googleMap.moveCamera(
            if (lejos && ancho > margen * 3 && alto > margen * 3) CameraUpdateFactory.newLatLngBounds(limites, ancho, alto, margen)
            else CameraUpdateFactory.newLatLngZoom(limites.center, if (lejos) 10f else 14f)
        )
    }

    private fun elegir(id: String?) {
        elegida?.let { previa -> marcadores[previa]?.let { (m, a) -> m.setIcon(icono(a, false)) } }
        elegida = id
        val actual = id?.let { marcadores[it] }
        if (actual == null) {
            hideMarkerCard()
        } else {
            actual.first.setIcon(icono(actual.second, true))
            showMarkerCard(actual.second)
        }
    }

    /** La central puede haberla resuelto aunque el estado del técnico diga otra cosa. */
    private fun AveriaEntity.estadoEnMapa(): Estado =
        if (estadoClor.equals("RESUELTA", ignoreCase = true)) Estado.RESUELTA else Estado.fromLabel(estado)

    private fun buildSnippet(averia: AveriaEntity): String = buildString {
        averia.nombreAgencia?.takeIf { it.isNotBlank() }?.let { append(it) }
        averia.estado.takeIf { it.isNotBlank() }?.let {
            if (isNotBlank()) append(" · ")
            append(it)
        }
    }

    private fun llenarTarjeta(averia: AveriaEntity) {
        val estadoLabel = averia.estadoEnMapa()
        b.tvMarkerTitulo.text = "Avería #${averia.caseId}"

        // Fecha y hora del evento
        if (averia.fechaInicioMillis > 0) {
            b.tvMarkerFecha.text = dateTimeFormat.format(Date(averia.fechaInicioMillis))
            b.tvMarkerFecha.isVisible = true
        } else {
            b.tvMarkerFecha.isVisible = false
        }

        // Agencia + chip estado
        val agencia = averia.nombreAgencia?.takeIf { it.isNotBlank() } ?: averia.agencia
        b.tvMarkerAgencia.text = agencia.orEmpty()
        b.tvMarkerAgencia.isVisible = !agencia.isNullOrBlank()

        b.chipMarkerEstado.text = if (estadoLabel == Estado.RESUELTA) "Resuelta" else averia.estado
        b.chipMarkerEstado.chipBackgroundColor = android.content.res.ColorStateList.valueOf(
            ContextCompat.getColor(requireContext(), estadoLabel.fondo())
        )
        b.chipMarkerEstado.setTextColor(ContextCompat.getColor(requireContext(), estadoLabel.sobreFondo()))

        // Técnico asignado
        val tecnico = averia.tecnicoAsignadoNombre?.takeIf { it.isNotBlank() }
        b.tvMarkerTecnico.text = tecnico.orEmpty()
        b.tvMarkerTecnico.isVisible = !tecnico.isNullOrBlank()

        // Atendido por (solo resueltas)
        val atendidoPor = averia.atendidoPorNombre?.takeIf { it.isNotBlank() }
        if (estadoLabel == Estado.RESUELTA && !atendidoPor.isNullOrBlank()) {
            b.tvMarkerAtendidoPor.text = "Atendido por: $atendidoPor"
            b.tvMarkerAtendidoPor.isVisible = true
        } else {
            b.tvMarkerAtendidoPor.isVisible = false
        }

        // Causa
        val causa = averia.causa?.takeIf { it.isNotBlank() }
        b.tvMarkerCausa.text = causa.orEmpty()
        b.tvMarkerCausa.isVisible = !causa.isNullOrBlank()

        // Dirección
        val dir = averia.direccion?.takeIf { it.isNotBlank() }
            ?: averia.localizacion?.takeIf { it.isNotBlank() }
        b.tvMarkerDireccion.text = dir.orEmpty()
        b.tvMarkerDireccion.isVisible = !dir.isNullOrBlank()

        // NISE
        val nise = averia.nise?.takeIf { it.isNotBlank() }
        b.tvMarkerNise.text = nise?.let { "NISE: $it" } ?: ""
        b.tvMarkerNise.isVisible = !nise.isNullOrBlank()

        // Observaciones
        val obs = averia.observaciones?.takeIf { it.isNotBlank() }
        b.tvMarkerObservacion.text = obs.orEmpty()
        b.tvMarkerObservacion.isVisible = !obs.isNullOrBlank()

        b.btnMarkerVerAveria.setOnClickListener {
            AveriaDetalleBottomSheet.newInstance(buildAveriaUi(averia))
                .show(childFragmentManager, "detalle_map_averia")
        }

    }

    private fun showMarkerCard(averia: AveriaEntity) {
        llenarTarjeta(averia)
        b.cardMarkerInfo.animate()
            .alpha(1f).translationY(0f).setDuration(220)
            .withStartAction {
                b.cardMarkerInfo.translationY = 120f
                b.cardMarkerInfo.alpha = 0f
                b.cardMarkerInfo.isVisible = true
            }.start()
    }

    private fun hideMarkerCard() {
        val tarjeta = _b?.cardMarkerInfo ?: return
        tarjeta.animate()
            .alpha(0f).translationY(120f).setDuration(160)
            .withEndAction { tarjeta.isVisible = false }
            .start()
    }

    private fun buildAveriaUi(entity: AveriaEntity): AveriaUI {
        val materialesDetalle = MaterialesSerializer.fromJson(entity.materialesDetalleJson)
        val materialesResumen = entity.materialesTexto
            ?: MaterialesSerializer.toSummary(materialesDetalle)
        val tecnicosAtendieron = TecnicosSerializer.fromJson(entity.tecnicosAtendieronJson)
        val evidencias = EvidenciasSerializer.fromJson(entity.evidenciasJson)
        return AveriaUI(
            id = entity.caseId,
            descripcion = "Avería #${entity.caseId}",
            fechaMillis = entity.fechaInicioMillis,
            causa = entity.causa?.trim().orEmpty(),
            estado = entity.estado,
            tecnico = entity.tecnicoAsignadoNombre ?: "",
            tecnicoUid = entity.tecnicoAsignadoUid,
            atendidoPor = entity.atendidoPorNombre ?: "",
            atendidoPorUid = entity.atendidoPorUid,
            observaciones = entity.observaciones?.trim().orEmpty(),
            nise = entity.nise ?: "",
            agencia = entity.nombreAgencia ?: (entity.agencia ?: ""),
            region = entity.region ?: "",
            zonaTag = entity.agenciaTag,
            lat = entity.lat ?: 0.0,
            lng = entity.lng ?: 0.0,
            vehiculo = entity.vehiculoAsignado,
            materialesResumen = materialesResumen,
            materialesDetalle = materialesDetalle,
            horaAtencionInicio = entity.atencionHoraInicioMillis,
            horaAtencionFinal = entity.atencionHoraFinalMillis,
            horaLlegada = entity.horaLlegadaMillis,
            kilometrajeInicio = entity.kilometrajeInicio,
            kilometrajeLlegada = entity.kilometrajeLlegada,
            kilometrajeFinal = entity.kilometrajeFinal,
            horaInicio = entity.horaInicioMillis,
            horaFinal = entity.horaFinalMillis,
            cliente = entity.cliente?.trim(),
            localizacion = entity.localizacion?.trim(),
            direccion = entity.direccion?.trim(),
            tecnicosAtendieron = tecnicosAtendieron,
            tipoAfectacion = TipoAfectacion.fromRaw(entity.tipoAfectacion),
            numeroMedidor = entity.numeroMedidor?.trim(),
            medidorCalle = entity.medidorCalle?.trim(),
            medidorPueblo = entity.medidorPueblo?.trim(),
            medidorMetros = entity.medidorMetros?.trim(),
            medidorPoste = entity.medidorPoste?.trim(),
            causaClor = entity.causaClor?.trim(),
            estadoClor = entity.estadoClor?.trim(),
            observacionesClor = entity.observacionesClor?.trim(),
            evidencias = evidencias
        )
    }

    /** Mismo icono y color que el resto de la app; la elegida se ve más grande. */
    private fun icono(averia: AveriaEntity, elegida: Boolean): BitmapDescriptor {
        val estado = averia.estadoEnMapa()
        return iconos.getOrPut(estado to elegida) {
            val dp = resources.displayMetrics.density
            val lado = ((if (elegida) 56 else 40) * dp).toInt()
            val bitmap = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val centro = lado / 2f
            val claro = ContextCompat.getColor(requireContext(), estado.fondo())
            val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = claro }
            canvas.drawCircle(centro, centro, centro, pincel)
            pincel.color = ContextCompat.getColor(requireContext(), estado.sobreFondo())
            canvas.drawCircle(centro, centro, centro - 3 * dp, pincel)
            ContextCompat.getDrawable(requireContext(), estado.icono())?.mutate()?.apply {
                val margen = (lado * 0.27f).toInt()
                setTint(claro)
                setBounds(margen, margen, lado - margen, lado - margen)
                draw(canvas)
            }
            BitmapDescriptorFactory.fromBitmap(bitmap)
        }
    }

    override fun onDestroyView() {
        marcadores.clear()
        iconos.clear()
        elegida = null
        encuadrado = false
        _b = null
        super.onDestroyView()
    }
}
