package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.chip.Chip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.text.Normalizer
import java.util.Date
import java.util.Locale

class AveriasAdapter(
    private val onVerDetalle: (AveriaUI) -> Unit,
    private val onVerMapa: (AveriaUI) -> Unit,
    private val onAsignar: (AveriaUI) -> Unit,
    private val onAtender: (AveriaUI) -> Unit,
    private val onResolver: (AveriaUI) -> Unit,
    private val onRevertir: (AveriaUI) -> Unit,
) : RecyclerView.Adapter<AveriasAdapter.VH>() {

    private val items = mutableListOf<AveriaUI>()
    private val expandidas = mutableSetOf<String>()

    var currentUserUid: String? = null
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    var currentUserRegion: String? = null
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    var currentUserVehiculo: String? = null
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    private fun normalizeRegion(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
        return normalized.replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .lowercase(Locale.getDefault())
            .replace("[^a-z0-9]".toRegex(), "")
    }

    fun submitList(newItems: List<AveriaUI>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = items.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                items[oldItemPosition].id == newItems[newItemPosition].id
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                items[oldItemPosition] == newItems[newItemPosition]
        })
        items.clear()
        items.addAll(newItems)
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_averia, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvTitulo: TextView = view.findViewById(R.id.tvTitulo)
        private val chipEstado: Chip = view.findViewById(R.id.chipEstado)
        private val btnCompartir: ImageButton = view.findViewById(R.id.btnCompartir)
        private val tvHora: TextView = view.findViewById(R.id.tvHora)
        private val tvResumen: TextView = view.findViewById(R.id.tvResumen)
        private val tvLugar: TextView = view.findViewById(R.id.tvLugar)
        private val containerDetalle: View = view.findViewById(R.id.containerDetalle)
        private val btnMasDatos: MaterialButton = view.findViewById(R.id.btnMasDatos)
        // Detalles
        private val tvCausa: TextView = view.findViewById(R.id.tvCausa)
        private val tvObs: TextView = view.findViewById(R.id.tvObs)
        private val tvCausaTecnico: TextView = view.findViewById(R.id.tvCausaTecnico)
        private val tvObsTecnico: TextView = view.findViewById(R.id.tvObsTecnico)
        // Asignación
        private val tvAsignado: TextView = view.findViewById(R.id.tvAsignado)
        private val tvAtendido: TextView = view.findViewById(R.id.tvAtendido)
        private val tvVehiculo: TextView = view.findViewById(R.id.tvVehiculo)
        private val tvNise: TextView = view.findViewById(R.id.tvNise)
        private val tvRegion: TextView = view.findViewById(R.id.tvRegion)
        private val tvAgencia: TextView = view.findViewById(R.id.tvAgencia)
        // Cliente y ubicación
        private val tvCliente: TextView? = view.findViewById(R.id.tvCliente)
        private val tvMedidor: TextView? = view.findViewById(R.id.tvMedidor)
        private val tvLocalizacion: TextView? = view.findViewById(R.id.tvLocalizacion)
        private val containerDireccion: View = view.findViewById(R.id.containerDireccion)
        private val tvDireccion: TextView? = view.findViewById(R.id.tvDireccion)
        // Kilometraje
        private val containerKm: View = view.findViewById(R.id.containerKm)
        private val tvKmInicial: TextView = view.findViewById(R.id.tvKmInicial)
        private val tvKmLlegada: TextView = view.findViewById(R.id.tvKmLlegada)
        private val tvKmFinal: TextView = view.findViewById(R.id.tvKmFinal)
        // Fechas
        private val tvFechaEvento: TextView = view.findViewById(R.id.tvFechaEvento)
        private val tvRestablecido: TextView = view.findViewById(R.id.tvRestablecidoFecha)
        private val tvFechaInicio: TextView = view.findViewById(R.id.tvFechaInicio)
        private val tvFechaLlegada: TextView = view.findViewById(R.id.tvFechaLlegada)
        private val tvFechaFin: TextView = view.findViewById(R.id.tvFechaFin)
        // Mapa y botones
        private val mapContainer: View = view.findViewById(R.id.cardMapa)
        private val imgMapa: ImageView = view.findViewById(R.id.imgMapa)
        private val btnVerMapa: MaterialButton = view.findViewById(R.id.btnVerMapa)
        private val btnAsignar: MaterialButton = view.findViewById(R.id.btnAsignar)
        private val btnAtender: MaterialButton = view.findViewById(R.id.btnAtender)
        private val btnResolver: MaterialButton = view.findViewById(R.id.btnResolver)

        fun bind(item: AveriaUI) {
            val context = itemView.context
            val empty = "—"

            // ── Lógica de pertenencia y bloqueo ──────────────────────────────
            val currentUid = currentUserUid
            val bloqueadaPorClor = item.estadoClor.equals("RESUELTA", ignoreCase = true)
            val estadoEnum = Estado.fromLabel(item.estado)
            val ownerUid = item.ownerUidFor(estadoEnum)
            val placaUsuario = currentUserVehiculo?.trim()
            val placaAveria = item.vehiculo?.trim().orEmpty()
            val pertenecePorVehiculo =
                placaUsuario != null &&
                placaAveria.isNotBlank() &&
                VehiculoPlacaUtils.mismaPlaca(placaUsuario, placaAveria)
            val asignadaAOtro =
                if (!ownerUid.isNullOrBlank()) {
                    currentUid == null || (ownerUid != currentUid && !pertenecePorVehiculo)
                } else {
                    placaAveria.isNotBlank() && !pertenecePorVehiculo
                }
            val pertenece = if (estadoEnum == Estado.ANULADA && ownerUid.isNullOrBlank()) {
                true
            } else {
                !asignadaAOtro && (!ownerUid.isNullOrBlank() || pertenecePorVehiculo)
            }
            val regionMismatch = currentUserRegion?.let { regionUsuario ->
                val regionAveria = item.region.trim()
                if (regionAveria.isBlank()) false
                else {
                    val userKey = normalizeRegion(regionUsuario)
                    val averiaKey = normalizeRegion(regionAveria)
                    userKey.isNotBlank() && averiaKey.isNotBlank() &&
                        !userKey.contains(averiaKey) && !averiaKey.contains(userKey)
                }
            } ?: false
            val readOnly = bloqueadaPorClor || asignadaAOtro || regionMismatch

            // ── Encabezado ────────────────────────────────────────────────────
            tvTitulo.text = if (!item.manual) item.descripcion else context.getString(
                R.string.averia_titulo_manual, item.descripcion, item.registradaPor?.ifBlank { null } ?: context.getString(R.string.averia_el_tecnico)
            )

            val estadoParaColor = if (bloqueadaPorClor) Estado.RESUELTA else estadoEnum
            chipEstado.text = when {
                bloqueadaPorClor -> "Resuelta (CLOR)"
                asignadaAOtro && estadoEnum == Estado.ASIGNADA -> "Asignada (Otro técnico)"
                else -> item.estado
            }
            chipEstado.isCheckable = false
            chipEstado.isClickable = false

            val fillRes = estadoParaColor.fondo()
            val onFillRes = estadoParaColor.sobreFondo()
            val chipColor = ContextCompat.getColor(context, fillRes)
            chipEstado.chipBackgroundColor = ColorStateList.valueOf(chipColor)
            chipEstado.setTextColor(ContextCompat.getColor(context, onFillRes))
            chipEstado.setChipIconResource(estadoParaColor.icono())
            chipEstado.chipIconTint = ColorStateList.valueOf(ContextCompat.getColor(context, onFillRes))

            btnCompartir.setOnClickListener { shareCard(item) }

            tvResumen.text = listOf(item.causaClor, item.causa, item.observacionesClor)
                .firstOrNull { !it.isNullOrBlank() } ?: context.getString(R.string.averia_sin_causa)
            tvLugar.text = listOf(item.agencia, item.localizacion?.takeIf { it.isNotBlank() } ?: item.direccion)
                .filter { !it.isNullOrBlank() }.joinToString(" · ")
            tvLugar.isVisible = tvLugar.text.isNotBlank()

            mostrarDetalle(item, item.id in expandidas)
            btnMasDatos.setOnClickListener {
                val abrir = expandidas.add(item.id)
                if (!abrir) expandidas.remove(item.id)
                mostrarDetalle(item, abrir)
            }

            // ── Detalles (CLOR y Técnico) ──────────────────────────────────
            tvCausa.text = item.causaClor?.takeIf { it.isNotBlank() } ?: empty
            tvObs.text = item.observacionesClor?.takeIf { it.isNotBlank() } ?: empty
            tvCausaTecnico.text = item.causa.takeIf { it.isNotBlank() } ?: empty
            tvObsTecnico.text = item.observaciones.takeIf { it.isNotBlank() } ?: empty

            // ── Asignación ────────────────────────────────────────────────────
            tvAsignado.text = if (item.tecnico.isBlank()) {
                context.getString(R.string.averia_sin_asignar)
            } else {
                item.tecnico
            }
            tvAtendido.text = item.resolvedAtendidoDisplay(empty)
            tvVehiculo.text = item.vehiculo?.takeIf { it.isNotBlank() } ?: empty
            tvNise.text = item.nise.takeIf { it.isNotBlank() } ?: empty
            tvRegion.text = item.region.takeIf { it.isNotBlank() } ?: empty
            tvAgencia.text = item.agencia.takeIf { it.isNotBlank() } ?: empty

            // ── Cliente y ubicación ────────────────────────────────────────
            tvCliente?.text = when (item.tipoAfectacion) {
                TipoAfectacion.CLIENTE -> buildList {
                    add(context.getString(R.string.averia_tipo_cliente))
                    item.cliente?.takeIf { it.isNotBlank() }?.let { add(it) }
                }.joinToString(" • ")
                TipoAfectacion.SECTOR -> context.getString(R.string.averia_tipo_sector)
            }
            tvMedidor?.text = item.numeroMedidor?.takeIf { it.isNotBlank() } ?: empty

            tvLocalizacion?.text = buildList {
                item.localizacion?.takeIf { it.isNotBlank() }?.let { add(it) }
                item.medidorPueblo?.takeIf { it.isNotBlank() }?.let {
                    add(context.getString(R.string.averia_medidor_pueblo, it))
                }
                item.medidorCalle?.takeIf { it.isNotBlank() }?.let {
                    add(context.getString(R.string.averia_medidor_calle, it))
                }
                item.medidorPoste?.takeIf { it.isNotBlank() }?.let {
                    add(context.getString(R.string.averia_medidor_poste, it))
                }
                item.medidorMetros?.takeIf { it.isNotBlank() }?.let {
                    add(context.getString(R.string.averia_medidor_metros, it))
                }
            }.joinToString(" • ").ifBlank { empty }

            val hasDireccion = !item.direccion.isNullOrBlank()
            containerDireccion.isVisible = hasDireccion
            if (hasDireccion) tvDireccion?.text = item.direccion

            // ── Kilometraje ────────────────────────────────────────────────
            val kmI = item.kilometrajeInicio
            val kmL = item.kilometrajeLlegada
            val kmF = item.kilometrajeFinal
            containerKm.isVisible = kmI != null || kmL != null || kmF != null
            if (containerKm.isVisible) {
                tvKmInicial.text = kmI?.fmtKm() ?: empty
                tvKmLlegada.text = kmL?.fmtKm() ?: empty
                tvKmFinal.text = kmF?.fmtKm() ?: empty
            }

            // ── Fechas ────────────────────────────────────────────────────
            val fmtFull = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            val fmtTime = DateFormat.getTimeInstance(DateFormat.SHORT)
            val fechaEvento = fmtFull.format(Date(item.fechaMillis))
            val inicioMs = item.horaInicio ?: item.horaAtencionInicio
            val llegadaMs = item.horaLlegada
            val finMs = item.horaFinal ?: item.horaAtencionFinal

            tvFechaEvento.text = fechaEvento
            tvRestablecido.text = item.restablecido(itemView.context) { fmtFull.format(Date(it)) }
            tvHora.text = if (DateUtils.isToday(item.fechaMillis)) fmtTime.format(Date(item.fechaMillis)) else fechaEvento
            tvFechaInicio.text = inicioMs?.let { fmtTime.format(Date(it)) } ?: empty
            tvFechaLlegada.text = llegadaMs?.let { fmtTime.format(Date(it)) } ?: empty
            tvFechaFin.text = finMs?.let { fmtTime.format(Date(it)) } ?: empty

            // ── Coordenadas y mapa ────────────────────────────────────────
            val lat = item.lat
            val lng = item.lng
            val hasCoords = !(lat == 0.0 && lng == 0.0)
            mapContainer.isVisible = hasCoords
            btnVerMapa.isVisible = hasCoords
            btnVerMapa.isEnabled = hasCoords
            if (hasCoords) {
                mapContainer.isClickable = true
                mapContainer.isFocusable = true
                mapContainer.setOnClickListener { onVerMapa(item) }
            } else {
                imgMapa.setImageResource(R.drawable.mapa_vacio)
                mapContainer.isClickable = false
                mapContainer.isFocusable = false
                mapContainer.setOnClickListener(null)
            }
            btnVerMapa.setOnClickListener { onVerMapa(item) }

            // ── Click raíz ────────────────────────────────────────────────
            if (regionMismatch) {
                itemView.setOnClickListener(null)
                itemView.isClickable = false
            } else {
                itemView.setOnClickListener { onVerDetalle(item) }
                itemView.isClickable = true
            }

            // ── Callbacks de botones ──────────────────────────────────────
            btnAsignar.setOnClickListener { onAsignar(item) }
            btnAtender.setOnClickListener { onAtender(item) }
            btnResolver.setOnClickListener { onResolver(item) }

            val cancelar = estadoEnum == Estado.EN_ATENCION
            btnAtender.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(context, if (cancelar) R.color.surface_variant else R.color.primary)
            )
            val textoAtender = ContextCompat.getColor(context, if (cancelar) R.color.on_surface else R.color.on_primary)
            btnAtender.setTextColor(textoAtender)
            btnAtender.iconTint = ColorStateList.valueOf(textoAtender)

            // ── Visibilidad de botones por estado ─────────────────────────
            when (estadoEnum) {
                Estado.PENDIENTE -> {
                    btnAsignar.apply {
                        text = context.getString(R.string.averia_asignar)
                        setIconResource(R.drawable.ic_person)
                        isEnabled = true; isVisible = true; alpha = 1f
                    }
                    btnAtender.apply {
                        text = context.getString(R.string.averia_atender)
                        setIconResource(R.drawable.ic_play_arrow)
                        isEnabled = true; isVisible = true; alpha = 1f
                    }
                    btnResolver.isVisible = false
                }
                Estado.ASIGNADA -> {
                    btnAsignar.apply {
                        text = context.getString(R.string.averia_quitar)
                        setIconResource(R.drawable.ic_person)
                        isEnabled = pertenece; isVisible = true
                        alpha = if (pertenece) 1f else 0.5f
                    }
                    btnAtender.apply {
                        text = context.getString(R.string.averia_atender)
                        setIconResource(R.drawable.ic_play_arrow)
                        isEnabled = pertenece; isVisible = true
                        alpha = if (pertenece) 1f else 0.5f
                    }
                    btnResolver.isVisible = false
                }
                Estado.EN_ATENCION -> {
                    btnAsignar.isVisible = false
                    btnAtender.apply {
                        text = context.getString(R.string.averia_cancelar_corto)
                        setIconResource(R.drawable.ic_close_sheet)
                        isEnabled = pertenece; isVisible = true
                        alpha = if (pertenece) 1f else 0.5f
                    }
                    btnResolver.apply {
                        text = context.getString(R.string.averia_resolver)
                        setIconResource(R.drawable.ic_check)
                        isEnabled = pertenece; isVisible = true
                        alpha = if (pertenece) 1f else 0.5f
                    }
                }
                Estado.RESUELTA -> {
                    btnAsignar.isVisible = false
                    btnAtender.isVisible = false
                    btnResolver.apply {
                        text = context.getString(R.string.averia_exportar_pdf)
                        setIconResource(R.drawable.ic_check)
                        isEnabled = pertenece; isVisible = pertenece
                        alpha = if (pertenece) 1f else 0.45f
                    }
                }
                Estado.ANULADA -> {
                    btnAsignar.apply {
                        text = context.getString(R.string.averia_revertir_pendiente)
                        setIconResource(R.drawable.ic_person)
                        isEnabled = pertenece; isVisible = true
                        alpha = if (pertenece) 1f else 0.45f
                        setOnClickListener { onRevertir(item) }
                    }
                    btnAtender.isVisible = false
                    btnResolver.isVisible = false
                }
            }

            // ── Bloqueo final ─────────────────────────────────────────────
            if (regionMismatch) {
                btnAsignar.isVisible = false; btnAtender.isVisible = false; btnResolver.isVisible = false
            } else if (bloqueadaPorClor) {
                btnAsignar.isVisible = false; btnAtender.isVisible = false; btnResolver.isVisible = false
            } else if (asignadaAOtro) {
                btnAsignar.isEnabled = false; btnAtender.isEnabled = false; btnResolver.isEnabled = false
                btnAsignar.alpha = if (btnAsignar.isVisible) 0.45f else 1f
                btnAtender.alpha = if (btnAtender.isVisible) 0.45f else 1f
                btnResolver.alpha = if (btnResolver.isVisible) 0.45f else 1f
            } else {
                btnAsignar.alpha = 1f; btnAtender.alpha = 1f; btnResolver.alpha = 1f
            }

            // Usuario sin vehículo no puede atender en campo
            if (currentUserVehiculo.isNullOrBlank() && btnAtender.isVisible) {
                btnAtender.isEnabled = false
                btnAtender.alpha = 0.45f
            }

            @Suppress("UNUSED_VARIABLE")
            val _readOnly = readOnly
        }

        /** El mapa estático se pide solo al abrir los datos: es una descarga por tarjeta. */
        private fun mostrarDetalle(item: AveriaUI, abierto: Boolean) {
            val context = itemView.context
            containerDetalle.isVisible = abierto
            btnMasDatos.setText(if (abierto) R.string.averia_menos_datos else R.string.averia_mas_datos)
            btnMasDatos.setIconResource(if (abierto) R.drawable.ic_expand_less else R.drawable.ic_expand_more)
            val lat = item.lat
            val lng = item.lng
            if (abierto && !(lat == 0.0 && lng == 0.0)) {
                val mapLabel = item.direccion?.takeIf { it.isNotBlank() } ?: item.agencia
                val mapUrl = AveriaStaticMapProvider.buildUrl(context, lat, lng, mapLabel)
                if (mapUrl != null) AveriaStaticMapProvider.loadInto(context, imgMapa, mapUrl)
                else imgMapa.setImageResource(R.drawable.mapa_vacio)
            }
        }

        /** Llena una copia de la tarjeta, con todos los datos y sin botones, para compartirla. */
        fun dibujar(item: AveriaUI, ancho: Int, mapa: Bitmap?, padre: ViewGroup): Bitmap {
            // Tiene que pertenecer a la ventana para medirse con su tema y su letra.
            padre.overlay.add(itemView)
            bind(item)
            containerDetalle.isVisible = true
            btnCompartir.isVisible = false
            itemView.findViewById<View>(R.id.buttonsLayout).isVisible = false
            btnVerMapa.isVisible = false
            btnMasDatos.isVisible = false
            mapContainer.isVisible = mapa != null
            mapa?.let(imgMapa::setImageBitmap)
            itemView.measure(
                View.MeasureSpec.makeMeasureSpec(ancho, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            itemView.layout(0, 0, itemView.measuredWidth, itemView.measuredHeight)
            chipEstado.onPreDraw() // coloca el texto centrado; en pantalla lo hace el sistema
            val imagen = Bitmap.createBitmap(itemView.width.coerceAtLeast(1), itemView.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(imagen)
            canvas.drawColor(MaterialColors.getColor(itemView, com.google.android.material.R.attr.colorSurface))
            itemView.draw(canvas)
            padre.overlay.remove(itemView)
            return imagen
        }

        private fun shareCard(item: AveriaUI) {
            val context = itemView.context
            val padre = itemView.parent as? ViewGroup ?: return
            val ancho = itemView.width
            val alcance = itemView.findViewTreeLifecycleOwner()?.lifecycleScope ?: return
            btnCompartir.isEnabled = false
            alcance.launch(ErrorReporter.handler) {
                try {
                    val conPunto = item.lat != 0.0 && item.lng != 0.0
                    // Hay que esperar el mapa: si se dibuja antes de que baje, la imagen sale sin él.
                    val mapa = if (!conPunto) null else withContext(Dispatchers.IO) {
                        val url = AveriaStaticMapProvider.buildUrl(context, item.lat, item.lng, item.agencia)
                        AveriaStaticMapProvider.bitmapOrNull(context, url, aunqueHayaTope = true)
                    }
                    val imagen = onCreateViewHolder(padre, 0).dibujar(item, ancho, mapa, padre)
                    val archivo = withContext(Dispatchers.IO) {
                        val carpeta = File(context.cacheDir, "share").apply { mkdirs() }
                        File(carpeta, "averia_${item.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.png").also { f ->
                            FileOutputStream(f).use { imagen.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            imagen.recycle()
                        }
                    }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", archivo)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, item.descripcion)
                        if (conPunto) putExtra(Intent.EXTRA_TEXT, "${item.descripcion}\nhttps://maps.google.com/?q=${item.lat},${item.lng}")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Compartir avería"))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ErrorReporter.registrar("averías: compartir", e)
                    Toast.makeText(context, "No se pudo compartir", Toast.LENGTH_SHORT).show()
                } finally {
                    btnCompartir.isEnabled = true
                }
            }
        }
    }

    private fun Double.fmtKm(): String =
        if (this % 1.0 == 0.0) this.toInt().toString() else "%.1f".format(this)
}
