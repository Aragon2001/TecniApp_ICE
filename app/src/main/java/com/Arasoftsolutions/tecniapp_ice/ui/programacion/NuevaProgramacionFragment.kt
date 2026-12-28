package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentNuevaProgramacionBinding
import com.Arasoftsolutions.tecniapp_ice.ui.admin.MapCoordinatePickerBottomSheet
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CatalogoTrabajo
import com.Arasoftsolutions.tecniapp_ice.ui.common.SelectorEvidencias
import com.Arasoftsolutions.tecniapp_ice.ui.common.evidencias
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class NuevaProgramacionFragment : Fragment() {
    private var _binding: FragmentNuevaProgramacionBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val viewModel: ProgramacionViewModel by viewModels()

    private var vehiculos: List<VehiculosEntity> = emptyList()
    private var latSeleccionada: Double? = null
    private var lngSeleccionada: Double? = null
    private val evidencias = mutableListOf<String>()
    private val selectorEvidencias = SelectorEvidencias(this) { uri, _ -> evidencias.add(uri); renderEvidencias() }
    /** Lo que pidió un técnico al cerrar una avería. */
    @Suppress("DEPRECATION")
    private val pedido get() = arguments?.getSerializable(PEDIDO) as? Sugerido
    private var buscandoPunto: Job? = null

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        val vehiculoPorDefecto = vehiculos.getOrNull(binding.spinnerVehiculo.selectedItemPosition)?.vehiculoId
        viewModel.importarMasivo(uri, vehiculoPorDefecto)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentNuevaProgramacionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupLocalizacionValidation()
        setupActividad()
        setupMapa()
        setupEvidencias()
        // Un punto elegido en el mapa llega con su localización y su coordenada.
        if (savedInstanceState == null) arguments?.takeIf { it.containsKey(LAT) }?.let { a ->
            latSeleccionada = a.getDouble(LAT)
            lngSeleccionada = a.getDouble(LNG)
            renderCoordenadas()
            val l = a.getString(LOCALIZACION).orEmpty()
            if (l.isEmpty()) posteDelPunto(latSeleccionada!!, lngSeleccionada!!) else binding.etLocalizacion.setText(l)
        }
        if (savedInstanceState == null) pedido?.let { p ->
            latSeleccionada = p.lat
            lngSeleccionada = p.lng
            renderCoordenadas()
            binding.etLocalizacion.setText(p.localizacion)
            val nombre = CatalogoTrabajo.de(requireContext()).nombreDeTrabajo(p.tipo)
            binding.actvActividad.setText(p.labor(nombre), false)
            binding.etDetalleTrabajo.setText("${p.detalle.ifBlank { nombre }} (avería ${p.numero})")
        }

        if (savedInstanceState == null) arguments?.getString(PODA)?.let {
            binding.actvActividad.setText(Sugerido.LABORES["PODA"], false)
            binding.etDetalleTrabajo.setText(it)
        }

        binding.btnImportarMasivo.setOnClickListener {
            importLauncher.launch(
                arrayOf(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "text/csv",
                    "text/comma-separated-values",
                    "text/plain"
                )
            )
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val db = AppDatabase.getInstance(requireContext())
            vehiculos = db.vehiculoDao().getAll()

            binding.spinnerVehiculo.adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                vehiculos.map { "${it.placaRaw.ifBlank { it.placa.toString() }} — ${it.vehiculoId}" }
            )

            binding.btnAsignar.setOnClickListener {
                val locRaw = binding.etLocalizacion.text?.toString().orEmpty()
                val locResult = LocalizacionUtils.validarYNormalizar(locRaw)
                if (locResult.isFailure) {
                    binding.tilLocalizacion.error = locResult.exceptionOrNull()?.message
                    return@setOnClickListener
                }
                binding.tilLocalizacion.error = null

                val actividad = binding.actvActividad.text?.toString()?.trim().orEmpty()
                if (actividad.isBlank()) {
                    binding.tilActividad.error = "El tipo de labor es obligatorio."
                    return@setOnClickListener
                }
                binding.tilActividad.error = null

                val detalle = binding.etDetalleTrabajo.text?.toString().orEmpty()
                if (detalle.isBlank()) {
                    binding.tilDetalleTrabajo.error = "El detalle del trabajo es obligatorio."
                    return@setOnClickListener
                }
                binding.tilDetalleTrabajo.error = null

                val vehiculo = vehiculos.getOrNull(binding.spinnerVehiculo.selectedItemPosition)
                    ?: return@setOnClickListener

                viewModel.crearOrden(
                    NuevaOrdenInput(
                        vehiculoId = vehiculo.vehiculoId,
                        localizacionRaw = locRaw,
                        detalleTrabajo = detalle,
                        lat = latSeleccionada,
                        lng = lngSeleccionada,
                        fotos = evidencias.toList(),
                        cuenta = binding.etCuenta.text?.toString().orEmpty(),
                        actividad = actividad
                    )
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.btnAsignar.isEnabled = !state.creando
                    binding.btnAsignar.text = if (state.creando) "Creando…" else "Crear orden"
                    binding.btnImportarMasivo.isEnabled = !state.creando
                    if (state.ordenCreada) {
                        viewModel.clearMessage()
                        pedido?.let { viewModel.resolver(it, "PROGRAMADO") }
                        Toast.makeText(requireContext(), "Orden creada", Toast.LENGTH_SHORT).show()
                        findNavController().navigateUp()
                        return@collect
                    }
                    if (state.message != null) {
                        Snackbar.make(binding.root, state.message, Snackbar.LENGTH_LONG).show()
                        viewModel.clearMessage()
                    }
                }
            }
        }
    }

    private fun setupActividad() {
        binding.actvActividad.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, ProgramacionCatalogo.TIPOS_LABOR)
        )
    }

    private fun setupMapa() {
        parentFragmentManager.setFragmentResultListener(
            MapCoordinatePickerBottomSheet.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            latSeleccionada = bundle.getDouble(MapCoordinatePickerBottomSheet.RESULT_LAT)
            lngSeleccionada = bundle.getDouble(MapCoordinatePickerBottomSheet.RESULT_LNG)
            renderCoordenadas()
            posteDelPunto(latSeleccionada!!, lngSeleccionada!!)
        }

        binding.btnSeleccionarMapa.setOnClickListener {
            MapCoordinatePickerBottomSheet.newInstance(latSeleccionada, lngSeleccionada)
                .show(parentFragmentManager, MapCoordinatePickerBottomSheet.TAG)
        }

        binding.btnLimpiarCoordenadas.setOnClickListener {
            latSeleccionada = null
            lngSeleccionada = null
            renderCoordenadas()
        }
    }

    private fun renderCoordenadas() {
        val lat = latSeleccionada
        val lng = lngSeleccionada
        if (lat != null && lng != null) {
            binding.tvCoordenadas.text = String.format(Locale.US, "%.6f, %.6f", lat, lng)
            binding.btnLimpiarCoordenadas.isVisible = true
        } else {
            binding.tvCoordenadas.text = "Sin coordenadas"
            binding.btnLimpiarCoordenadas.isVisible = false
        }
    }

    private fun setupEvidencias() {
        binding.btnAgregarEvidencia.setOnClickListener { selectorEvidencias.abrir() }
        renderEvidencias()
    }

    private fun renderEvidencias() {
        binding.containerEvidencias.evidencias(this, evidencias) { uri -> evidencias.remove(uri); renderEvidencias() }
    }

    private fun setupLocalizacionValidation() {
        binding.etLocalizacion.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val raw = s?.toString().orEmpty()
                val result = LocalizacionUtils.validarYNormalizar(raw)
                if (result.isSuccess) {
                    binding.tilLocalizacion.error = null
                    val fmt = LocalizacionUtils.formatearParaMostrar(result.getOrThrow())
                    binding.tvLocNormalizada.text = "→ $fmt"
                    binding.tvLocNormalizada.isVisible = true
                    puntoDe(result.getOrThrow(), fmt)
                } else {
                    binding.tvLocNormalizada.isVisible = false
                    if (raw.filter { it.isDigit() }.length >= 9) {
                        binding.tilLocalizacion.error = result.exceptionOrNull()?.message
                    } else {
                        binding.tilLocalizacion.error = null
                    }
                }
            }
        })
    }

    /** El punto sale de la localización, y la localización del punto: basta con saber una. */
    private fun puntoDe(localizacion: String, formato: String) {
        buscandoPunto?.cancel()
        buscandoPunto = viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val p = PostesRed.de(requireContext(), localizacion) ?: return@launch
            if (latSeleccionada == null) { latSeleccionada = p.poste.lat; lngSeleccionada = p.poste.lng; renderCoordenadas() }
            binding.tvLocNormalizada.text = listOf("→ $formato", if (p.exacto) "Poste hallado en la red" else "Ese poste no está en la red; se usa el más cercano de la calle", PostesRed.verLamparas(p.poste.lamparas)).filter { it.isNotEmpty() }.joinToString(". ")
        }
    }

    private fun posteDelPunto(lat: Double, lng: Double) {
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val l = PostesRed.localizacionEn(requireContext(), lat, lng)
            if (l != null) {
                binding.etLocalizacion.setText(l.first)
                Snackbar.make(binding.root, "Poste ${ReglasRotulo.codigo(l.first)}, a ${l.second} m del punto", Snackbar.LENGTH_LONG).show()
            } else if (binding.etLocalizacion.text.isNullOrBlank()) Snackbar.make(binding.root, "No hay un poste cargado cerca de ese punto. Escribe la localización.", Snackbar.LENGTH_LONG).show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val PEDIDO = "pedido"
        /** Lo que hay que podar, escrito desde el tablero. */
        const val PODA = "poda"
        const val LOCALIZACION = "localizacion"
        const val LAT = "lat"
        const val LNG = "lng"
    }
}
