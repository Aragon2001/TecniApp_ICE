package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.Geocoder
import android.os.Build
import android.widget.RemoteViews
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AveriaNotificationDispatcher {

    private const val TAG = "AveriaDispatcher"

    /** El servicio de avisos dispone de pocos segundos: en una tormenta el resto va sin mapa. */
    private const val MAX_COMPLETADAS = 3

    fun notifyNewCases(context: Context, averias: List<AveriaEntity>) {
        notify(context, averias, type = NotifType.NEW)
    }

    fun notifyResolvedCases(context: Context, averias: List<AveriaEntity>) {
        notify(context, averias, type = NotifType.RESOLVED)
    }

    fun notifyAssignedCase(context: Context, averia: AveriaEntity) {
        notify(context, listOf(averia), type = NotifType.ASSIGNED)
    }

    private enum class NotifType { NEW, RESOLVED, ASSIGNED }

    private fun notify(context: Context, averias: List<AveriaEntity>, type: NotifType) {
        if (averias.isEmpty()) return

        AveriaNotifications.ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Sin permiso POST_NOTIFICATIONS — notificación cancelada")
            return
        }

        // Primero el aviso; la dirección y el mapa necesitan red y con señal débil lo demoraban.
        averias.forEach { averia ->
            manager.notify(averia.caseId.hashCode(), buildNotification(context, averia, type, mapa = null))
        }
        averias.take(MAX_COMPLETADAS).forEach { averia ->
            val conDireccion = enrichDireccion(context, averia)
            val mapa = mapaDe(context, averia)
            if (conDireccion === averia && mapa == null) return@forEach
            val id = averia.caseId.hashCode()
            // Si la persona ya lo descartó, no vuelve a aparecer.
            if (manager.activeNotifications.none { it.id == id }) return@forEach
            manager.notify(id, buildNotification(context, conDireccion, type, mapa))
        }
    }

    private fun mapaDe(context: Context, averia: AveriaEntity): Bitmap? {
        val url = AveriaStaticMapProvider.buildUrl(context, averia.lat, averia.lng, label = averia.caseId)
        return AveriaStaticMapProvider.bitmapOrNull(context, url)
    }

    private fun buildNotification(
        context: Context,
        averia: AveriaEntity,
        type: NotifType,
        mapa: Bitmap?
    ): Notification {
        val hasCoords = averia.lat != null && averia.lng != null &&
            averia.lat != 0.0 && averia.lng != 0.0

        // ── Colores y texto según tipo ──────────────────────────────────────
        val (colorRes, smallIconRes, titulo, subtitulo) = when (type) {
            NotifType.NEW -> Quad(
                R.color.averia_notification_pending,
                R.drawable.ic_notification_bolt,
                "Nueva avería reportada",
                buildShortline(averia)
            )
            NotifType.ASSIGNED -> Quad(
                R.color.averia_notification_accent,
                R.drawable.ic_outage_assign,
                "Avería asignada a su cuadrilla",
                buildShortline(averia)
            )
            NotifType.RESOLVED -> Quad(
                R.color.averia_notification_resolved,
                R.drawable.ic_notification,
                "Avería resuelta",
                buildShortline(averia)
            )
        }

        val accentColor = ContextCompat.getColor(context, colorRes)
        val cuerpo = buildBody(averia)

        // ── Intents ─────────────────────────────────────────────────────────
        val openAveriaIntent = buildOpenAveriaIntent(context, averia)
        // "Abrir mapa" entra por la app para mostrar el MISMO diálogo de selección
        // (Field Maps / Google Maps / Waze / Navegar) que usa el detalle, en vez del
        // chooser genérico del sistema.
        val mapOptionsIntent = if (hasCoords) buildMapOptionsIntent(context, averia) else null

        // Las averías RESUELTAS van por el canal silencioso (sin sonido/vibración)
        // y sin heads-up; las nuevas/asignadas por el canal con sonido de alerta.
        val isResolved = type == NotifType.RESOLVED
        val channelId = if (isResolved) {
            AveriaNotifications.CHANNEL_ID_RESUELTA
        } else {
            AveriaNotifications.CHANNEL_ID_NUEVA
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIconRes)
            .setContentTitle(titulo)
            .setContentText(subtitulo)
            .setColor(accentColor)
            .setColorized(true)
            .setPriority(if (isResolved) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setSilent(isResolved)
            .setCategory(
                if (isResolved) NotificationCompat.CATEGORY_STATUS
                else NotificationCompat.CATEGORY_ALARM
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(true) // al completarse con dirección y mapa no vuelve a sonar
            .setContentIntent(openAveriaIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        // Añadir acción Ver avería
        builder.addAction(
            NotificationCompat.Action.Builder(
                smallIconRes,
                "Ver avería",
                openAveriaIntent
            ).build()
        )

        // Añadir acción Abrir mapa (si hay coordenadas)
        if (mapOptionsIntent != null) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_map_placeholder,
                    "Abrir mapa",
                    mapOptionsIntent
                ).build()
            )
        }

        // Modo expandido: si hay coordenadas, se usa una vista PERSONALIZADA que
        // muestra TODOS los campos descriptivos Y el mapa en grande a la vez
        // (DecoratedCustomViewStyle + RemoteViews). Sin coordenadas (o si falla el
        // mapa), se usa BigTextStyle con todos los campos.
        var customExpandedOk = false
        if (mapa != null) {
            runCatching {
                val big = RemoteViews(context.packageName, R.layout.notification_averia_expanded).apply {
                    setTextViewText(R.id.notif_title, titulo)
                    setTextViewText(R.id.notif_body, cuerpo)
                    setImageViewBitmap(R.id.notif_map, mapa)
                }
                builder.setStyle(NotificationCompat.DecoratedCustomViewStyle())
                builder.setCustomBigContentView(big)
                builder.setLargeIcon(mapa) // miniatura en modo colapsado
                customExpandedOk = true
            }.onFailure {
                Log.w(TAG, "No se pudo construir la vista expandida con mapa", it)
            }
        }
        if (!customExpandedOk) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(cuerpo))
        }

        return builder.build()
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /** Nombre de agencia preferido (nombreAgencia > agencia). */
    private fun agenciaDe(averia: AveriaEntity): String? =
        averia.nombreAgencia?.takeIf { it.isNotBlank() }
            ?: averia.agencia?.takeIf { it.isNotBlank() }

    /** Valor mostrado o guion si viene vacío (layout empresarial predecible). */
    private fun ov(value: String?): String = value?.takeIf { it.isNotBlank() } ?: "—"

    /** Hora de reporte (fechaInicioMillis) formateada, o null si no hay dato. */
    private fun horaReporte(averia: AveriaEntity): String? =
        averia.fechaInicioMillis.takeIf { it > 0 }?.let {
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(it))
        }

    /** Rellena la dirección por geocodificación inversa si viene vacía y hay coords. */
    private fun enrichDireccion(context: Context, averia: AveriaEntity): AveriaEntity {
        if (!averia.direccion.isNullOrBlank()) return averia
        val lat = averia.lat
        val lng = averia.lng
        if (lat == null || lng == null || (lat == 0.0 && lng == 0.0)) return averia
        val dir = resolveDireccion(context, lat, lng) ?: return averia
        return averia.copy(direccion = dir)
    }

    /**
     * Geocodificación inversa DETALLADA. El problema previo era que devolvía solo
     * "ciudad, provincia" (p.ej. "Guácimo, Limón"). Ahora: (1) pide varios resultados
     * y elige el MÁS específico (con calle/número/barrio), (2) prioriza calle +
     * subLocality (barrio) + featureName ANTES de la ciudad/provincia, (3) descarta
     * Plus Codes, (4) usa getAddressLine(0) como respaldo. Nota: el detalle real
     * depende de la densidad de datos del backend del dispositivo en Costa Rica; si
     * el punto no tiene barrio/calle en ese backend, seguirá cayendo a ciudad+provincia.
     */
    private fun resolveDireccion(context: Context, lat: Double, lng: Double): String? {
        if (!Geocoder.isPresent()) return null
        return try {
            val geocoder = Geocoder(context, Locale("es", "CR"))
            @Suppress("DEPRECATION")
            val results = geocoder.getFromLocation(lat, lng, 3) ?: return null
            if (results.isEmpty()) return null

            // Preferimos la línea de dirección COMPLETA de Google (la más detallada,
            // la misma de Google Maps) del resultado con más texto útil; solo limpiamos
            // país, Plus Codes y códigos postales. Si no hay addressLine, armamos por
            // partes priorizando calle + barrio.
            val best = results.maxByOrNull { a ->
                (0..a.maxAddressLineIndex.coerceAtLeast(0))
                    .mapNotNull { i -> runCatching { a.getAddressLine(i) }.getOrNull() }
                    .joinToString(" ").length
            } ?: results.first()

            val fromLine = best.getAddressLine(0)?.let { linea ->
                linea.split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .filterNot { it.equals("Costa Rica", true) || esPlusCode(it) || esCodigoPostal(it) }
                    .joinToString(", ")
            }?.takeIf { it.isNotBlank() }
            if (fromLine != null) return fromLine

            val calle = listOfNotNull(
                best.thoroughfare?.takeIf { it.isNotBlank() && !esPlusCode(it) },
                best.subThoroughfare?.takeIf { it.isNotBlank() }
            ).joinToString(" ").trim().ifBlank { null }
            val barrio = best.subLocality?.takeIf { it.isNotBlank() && !esPlusCode(it) }
            val feature = best.featureName?.takeIf {
                it.isNotBlank() && !esPlusCode(it) &&
                    !it.equals(best.thoroughfare, true) && !it.equals(best.subThoroughfare, true)
            }
            listOfNotNull(calle, barrio ?: feature, best.locality, best.adminArea)
                .distinct().joinToString(", ").takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            Log.w(TAG, "Geocodificación inversa falló ($lat,$lng)", t)
            null
        }
    }

    private fun esPlusCode(v: String?): Boolean {
        if (v.isNullOrBlank()) return false
        return v.contains("+") && v.any { it.isLetterOrDigit() }
    }

    /** Token de solo dígitos (código postal de 4-5 cifras), para descartarlo. */
    private fun esCodigoPostal(v: String?): Boolean {
        val t = v?.trim() ?: return false
        return t.length in 4..5 && t.all { it.isDigit() }
    }

    /**
     * Línea colapsada (contentText). Orden pedido: agencia · dirección · caso · estado
     * · hora de reporte. La DIRECCIÓN siempre se muestra ("—" si no se pudo resolver);
     * agencia/hora se omiten solo si vienen vacías.
     */
    private fun buildShortline(averia: AveriaEntity): String =
        listOfNotNull(
            agenciaDe(averia),
            "Dirección: ${ov(averia.direccion)}",
            "Caso ${averia.caseId}",
            averia.estado.takeIf { it.isNotBlank() },
            horaReporte(averia)
        ).joinToString(" · ")

    /**
     * Cuerpo expandido (BigText). Detalle profesional con etiquetas claras, sin
     * emojis. Orden pedido: caso, estado, agencia, dirección, localización (SIEMPRE,
     * aunque esté vacía), NISE, descripción, hora de reporte. Vacíos muestran "—".
     */
    private fun buildBody(averia: AveriaEntity): String = buildString {
        appendLine("N.° de caso: ${averia.caseId}")
        appendLine("Estado: ${ov(averia.estado)}")
        appendLine("Agencia: ${ov(agenciaDe(averia))}")
        appendLine("Dirección: ${ov(averia.direccion)}")
        appendLine("Localización: ${ov(averia.localizacion)}")
        appendLine("NISE: ${ov(averia.nise)}")
        appendLine("Descripción: ${ov(averia.observaciones)}")
        appendLine("Hora de reporte: ${ov(horaReporte(averia))}")
    }.trimEnd()

    private fun buildOpenAveriaIntent(context: Context, averia: AveriaEntity): PendingIntent {
        val intent = Intent(context, ActivityMain::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_averia", averia.caseId)
            putExtra("caseId", averia.caseId)
            putExtra("openAveriaDetail", true)
            putExtra("source", "notification")
        }
        return PendingIntent.getActivity(
            context,
            averia.caseId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Intent que abre la app y dispara el diálogo de selección de mapa
     * (AveriaMapLauncher.show) con las coordenadas de la avería — mismas opciones
     * que en el detalle: Field Maps / Google Maps / Waze / Navegar.
     */
    private fun buildMapOptionsIntent(context: Context, averia: AveriaEntity): PendingIntent {
        val intent = Intent(context, ActivityMain::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("openMapOptions", true)
            putExtra("mapLat", averia.lat ?: 0.0)
            putExtra("mapLng", averia.lng ?: 0.0)
            putExtra("mapLabel", averia.observaciones?.takeIf { it.isNotBlank() } ?: averia.caseId)
            putExtra("source", "notification_map")
        }
        return PendingIntent.getActivity(
            context,
            averia.caseId.hashCode() + 1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
