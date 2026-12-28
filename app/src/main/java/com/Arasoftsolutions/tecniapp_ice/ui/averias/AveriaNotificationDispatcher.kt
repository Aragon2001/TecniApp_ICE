package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.notifications.tipo
import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Senas
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import kotlinx.coroutines.runBlocking
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lo que dice el aviso del lugar: [pueblo] por su nombre y [cerca], la calle más cercana si no se reportó localización. */
data class LugarDeAviso(val pueblo: String = "", val cerca: String = "")

/** Títulos y datos iguales a los de `public/avisos-sw.js` en la web: cambiar los dos a la vez. */
object AveriaNotificationDispatcher {

    private const val TAG = "AveriaDispatcher"

    /** El servicio de avisos dispone de pocos segundos: en una tormenta el resto va sin mapa. */
    private const val MAX_COMPLETADAS = 3

    fun notifyNewCases(context: Context, averias: List<AveriaEntity>, lugares: Map<String, LugarDeAviso>) {
        notify(context, averias, NotifType.NEW, lugares)
    }

    fun notifyResolvedCases(context: Context, averias: List<AveriaEntity>, lugares: Map<String, LugarDeAviso>) {
        notify(context, averias, NotifType.RESOLVED, lugares)
    }

    fun notifyAssignedCase(context: Context, averia: AveriaEntity, lugar: LugarDeAviso) {
        notify(context, listOf(averia), NotifType.ASSIGNED, mapOf(averia.caseId to lugar))
    }

    private enum class NotifType { NEW, RESOLVED, ASSIGNED }

    private fun notify(context: Context, averias: List<AveriaEntity>, type: NotifType, lugares: Map<String, LugarDeAviso>) {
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
            manager.notify(averia.caseId.hashCode(), buildNotification(context, averia, type, lugares[averia.caseId] ?: LugarDeAviso(), mapa = null))
        }
        averias.take(MAX_COMPLETADAS).forEach { averia ->
            val id = averia.caseId.hashCode()
            // Si la persona ya lo descartó, no vuelve a aparecer.
            fun completar(datos: AveriaEntity, mapa: Bitmap?) {
                if (manager.activeNotifications.any { it.id == id }) manager.notify(id, buildNotification(context, datos, type, lugares[averia.caseId] ?: LugarDeAviso(), mapa))
            }
            // El mapa se muestra sin esperar la dirección, que puede tardar más de lo que Android concede.
            val mapa = mapaDe(context, averia)
            if (mapa != null) completar(averia, mapa)
            val conDireccion = runBlocking { conSenas(context, averia) }
            if (conDireccion != averia) completar(conDireccion, mapa)
        }
    }

    private fun mapaDe(context: Context, averia: AveriaEntity): Bitmap? {
        if (averia.lat == 0.0 && averia.lng == 0.0) return null
        val url = AveriaStaticMapProvider.buildUrl(context, averia.lat, averia.lng, label = null)
        return AveriaStaticMapProvider.bitmapOrNull(context, url, deAviso = true)
    }

    private fun buildNotification(
        context: Context,
        averia: AveriaEntity,
        type: NotifType,
        lugar: LugarDeAviso,
        mapa: Bitmap?
    ): Notification {
        val hasCoords = averia.lat != null && averia.lng != null &&
            averia.lat != 0.0 && averia.lng != 0.0

        // ── Colores y texto según tipo ──────────────────────────────────────
        val donde = lugar.pueblo.ifBlank { nombrePropio(agenciaDe(averia)) }
        val (tipo, encabezado) = when (type) {
            NotifType.NEW -> TipoAviso.AVERIA_NUEVA to "Nueva avería"
            NotifType.ASSIGNED -> TipoAviso.AVERIA_ASIGNADA to "Avería asignada a tu cuadrilla"
            NotifType.RESOLVED -> TipoAviso.AVERIA_RESUELTA to "Avería resuelta"
        }
        val titulo = if (donde.isEmpty()) encabezado else "$encabezado en $donde"
        val subtitulo = buildShortline(averia, lugar)
        val cuerpo = buildBody(averia, type, lugar)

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
            .tipo(context, tipo)
            .setContentTitle(titulo)
            .setContentText(subtitulo)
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
                tipo.icono,
                "Ver avería",
                openAveriaIntent
            ).build()
        )

        // Añadir acción Abrir mapa (si hay coordenadas)
        if (mapOptionsIntent != null) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_location,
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
                // El reloj no dibuja vistas propias: sin esto solo mostraría la línea resumida.
                builder.addExtras(Bundle().apply { putCharSequence(NotificationCompat.EXTRA_BIG_TEXT, cuerpo) })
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

    /** El servidor lo manda en mayúsculas; se muestra igual que en la lista y en la web. */
    private fun estadoDe(averia: AveriaEntity): String? =
        averia.estado.trim().lowercase().replaceFirstChar { it.uppercase() }.takeIf { it.isNotEmpty() }

    /** Valor mostrado o guion si viene vacío (layout empresarial predecible). */
    private fun ov(value: String?): String = value?.takeIf { it.isNotBlank() } ?: "—"

    /** Hora de reporte (fechaInicioMillis) formateada, o null si no hay dato. */
    private fun horaReporte(averia: AveriaEntity): String? =
        averia.fechaInicioMillis.takeIf { it > 0 }?.let {
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(it))
        }

    private suspend fun conSenas(context: Context, averia: AveriaEntity): AveriaEntity =
        if (averia.direccion.isNullOrBlank()) averia.copy(direccion = Senas.de(context, averia).ifEmpty { null }) else averia

    /** El ICE escribe las agencias en mayúsculas. */
    private fun nombrePropio(v: String?): String = v.orEmpty().trim().lowercase().split(' ').joinToString(" ") { p -> p.replaceFirstChar { it.uppercase() } }

    private fun localizacionDe(averia: AveriaEntity, lugar: LugarDeAviso): String =
        ReglasRotulo.codigo(averia.localizacion).ifEmpty { averia.localizacion.orEmpty() }.ifBlank { if (lugar.cerca.isEmpty()) "" else "Sin reportar, cerca de ${lugar.cerca}" }

    /** Con el aviso cerrado se lee una sola línea: primero la localización y el número. */
    private fun buildShortline(averia: AveriaEntity, lugar: LugarDeAviso): String =
        listOf(localizacionDe(averia, lugar), averia.numero, averia.direccion.orEmpty(), horaReporte(averia).orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")

    /**
     * Cuerpo expandido (BigText). Detalle profesional con etiquetas claras, sin
     * emojis. Orden pedido: caso, estado, agencia, dirección, localización (SIEMPRE,
     * aunque esté vacía), NISE, descripción, hora de reporte. Vacíos muestran "—".
     */
    private fun buildBody(averia: AveriaEntity, type: NotifType, lugar: LugarDeAviso): String = buildString {
        appendLine("N.° de caso: ${averia.numero}")
        appendLine("Estado: ${ov(estadoDe(averia))}")
        appendLine("Agencia: ${ov(agenciaDe(averia))}")
        appendLine("Dirección: ${ov(averia.direccion)}")
        appendLine("Localización: ${ov(localizacionDe(averia, lugar))}")
        appendLine("NISE: ${ov(averia.nise)}")
        averia.clientesAfectados?.takeIf { it.isNotBlank() && it != "0" }?.let { appendLine("Clientes afectados: $it") }
        averia.registradaPor?.takeIf { it.isNotBlank() }?.let { appendLine("Registrada por: $it") }
        appendLine("Descripción: ${ov(averia.observaciones)}")
        if (type == NotifType.RESOLVED) averia.causa?.takeIf { it.isNotBlank() }?.let { appendLine("Causa: $it") }
        if (type == NotifType.ASSIGNED) averia.vehiculoAsignado?.let { appendLine("Vehículo: $it") }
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
            putExtra("mapLabel", averia.observaciones?.takeIf { it.isNotBlank() } ?: averia.numero)
            putExtra("source", "notification_map")
        }
        return PendingIntent.getActivity(
            context,
            averia.caseId.hashCode() + 1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
