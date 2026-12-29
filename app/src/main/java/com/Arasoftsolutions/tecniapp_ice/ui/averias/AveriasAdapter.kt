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
import android.widget.LinearLayout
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
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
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

    /** Código del pueblo → nombre, para el título de cada tarjeta. */
    var pueblos: Map<String, String> = emptyMap()
        set(value) { if (field != value) { field = value; notifyDataSetChanged() } }
    /** Coordinación asigna, pero no atiende casos. */
    var atiende = true
        set(value) { if (field != value) { field = value; notifyDataSetChanged() } }
    var fueraDeZona: (AveriaUI) -> Boolean = { false }
    /** Solo consulta: sin botones, salvo el documento de lo suyo ya resuelto. */
    var soloVe = false
        set(value) { if (field != value) { field = value; notifyDataSetChanged() } }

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
        private val tvDireccion: TextView = view.findViewById(R.id.tvDireccion)
        private val tvFuera: View = view.findViewById(R.id.tvFuera)
        private val contenedorDatos: LinearLayout = view.findViewById(R.id.contenedorDatos)
        // Mapa y botones
        private val mapContainer: View = view.findViewById(R.id.cardMapa)
        private val imgMapa: ImageView = view.findViewById(R.id.imgMapa)
        private val btnVerMapa: MaterialButton = view.findViewById(R.id.btnVerMapa)
        private val btnAsignar: MaterialButton = view.findViewById(R.id.btnAsignar)
        private val btnAtender: MaterialButton = view.findViewById(R.id.btnAtender)
        private val btnResolver: MaterialButton = view.findViewById(R.id.btnResolver)

        fun bind(item: AveriaUI) {
            val context = itemView.context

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
            val deOtraZona = !regionMismatch && fueraDeZona(item)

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

            val lugar = Lugar.titulo(item, pueblos)
            tvLugar.text = lugar
            tvDireccion.text = item.direccion
            tvDireccion.isVisible = !item.direccion.isNullOrBlank() && item.direccion != lugar
            tvResumen.text = listOf(DatosDeCaso.resumen(item, CatalogoTrabajo.de(context)), item.clientes.takeIf { (it.toIntOrNull() ?: 0) > 1 }?.let { "$it clientes" }, item.agencia)
                .filter { !it.isNullOrBlank() }.joinToString(" · ")
            tvFuera.isVisible = deOtraZona

            mostrarDetalle(item, item.id in expandidas)
            btnMasDatos.setOnClickListener {
                val abrir = expandidas.add(item.id)
                if (!abrir) expandidas.remove(item.id)
                mostrarDetalle(item, abrir)
            }

            tvHora.text = if (DateUtils.isToday(item.fechaMillis)) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.fechaMillis)) else fecha(item.fechaMillis)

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
            if (regionMismatch || deOtraZona || (soloVe && estadoEnum != Estado.RESUELTA)) {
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

            if (!atiende && estadoEnum != Estado.RESUELTA) {
                btnAtender.isVisible = false
                btnResolver.isVisible = false
            }
        }

        private fun fecha(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

        /** Los datos se arman solo al abrirlos: son muchos para hacerlo en cada tarjeta al desplazarse. */
        private fun ponerDatos(item: AveriaUI) {
            val context = itemView.context
            contenedorDatos.removeAllViews()
            DatosDeCaso.grupos(item, CatalogoTrabajo.de(context), item.restablecido(context, ::fecha), ::fecha).forEach { (titulo, datos) ->
                contenedorDatos.addView(View(context).apply { setBackgroundColor(ContextCompat.getColor(context, R.color.outline_variant)) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.resources.displayMetrics.density.toInt().coerceAtLeast(1)).apply { val m = (12 * context.resources.displayMetrics.density).toInt(); topMargin = m; bottomMargin = m / 2 })
                contenedorDatos.texto(titulo, R.style.TextAppearance_Tecni_TitleSmall).setTextColor(ContextCompat.getColor(context, R.color.primary))
                contenedorDatos.pares(datos)
            }
        }

        /** El mapa estático se pide solo al abrir los datos: es una descarga por tarjeta. */
        private fun mostrarDetalle(item: AveriaUI, abierto: Boolean) {
            val context = itemView.context
            containerDetalle.isVisible = abierto
            if (abierto) ponerDatos(item) else contenedorDatos.removeAllViews()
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
            ponerDatos(item)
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
                        File(carpeta, "Avería ${item.descripcion.substringAfter('#').replace(Regex("[^a-zA-Z0-9-]"), "")}.png").also { f ->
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
}