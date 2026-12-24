package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.notifications.tipo
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.R

/**
 * Notificación local de "programación asignada a tu cuadrilla". La dispara
 * TecniAppMessagingService al recibir el push data-only de la Cloud Function
 * notifyProgramacionAssigned (mismo patrón que AveriaNotificationDispatcher).
 */
object ProgramacionNotifications {

    private const val TAG = "ProgramacionNotif"
    const val CHANNEL_ID = "programacion_channel"
    const val EXTRA_OPEN_PROGRAMACION = "open_programacion"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Programaciones",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Órdenes de trabajo asignadas a tu cuadrilla"
        }
        manager.createNotificationChannel(channel)
    }

    fun notifyAsignada(
        context: Context,
        programacionId: String,
        datos: Map<String, String>
    ) {
        ensureChannel(context)
        fun dato(campo: String) = datos[campo]?.trim()?.ifEmpty { null }
        val actividad = dato("actividad")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Sin permiso POST_NOTIFICATIONS — notificación cancelada")
            return
        }

        val intent = Intent(context, ActivityMain::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PROGRAMACION, programacionId)
            putExtra("source", "notification")
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            programacionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cuerpo = buildString {
            actividad?.let { appendLine("Labor: $it") }
            dato("localizacion")?.let { appendLine("Localización: ${LocalizacionUtils.formatearParaMostrar(it)}") }
            dato("cuenta")?.let { appendLine("Cuenta: $it") }
            dato("placa")?.let { appendLine("Camión: $it") }
            dato("descripcion")?.takeIf { it != actividad }?.let { appendLine("Detalle: $it") }
            dato("supervisor")?.let { appendLine("Asignada por: $it") }
        }.trimEnd().ifEmpty { "Nueva orden de trabajo" }
        val lat = dato("lat")?.toDoubleOrNull() ?: 0.0
        val lng = dato("lng")?.toDoubleOrNull() ?: 0.0
        val mapa = if (lat == 0.0 || lng == 0.0) null else PendingIntent.getActivity(
            context,
            programacionId.hashCode() + 1,
            Intent(context, ActivityMain::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("openMapOptions", true)
                putExtra("mapLat", lat)
                putExtra("mapLng", lng)
                putExtra("mapLabel", actividad)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .tipo(context, TipoAviso.PROGRAMACION)
            .setContentTitle("Programación asignada a tu cuadrilla")
            .setContentText(
                listOfNotNull(actividad, dato("localizacion")?.let(LocalizacionUtils::formatearParaMostrar))
                    .joinToString(" · ").ifEmpty { "Nueva orden de trabajo" }
            )
            .setStyle(NotificationCompat.BigTextStyle().bigText(cuerpo))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_aviso_programacion, "Ver orden", pendingIntent)
            .apply { if (mapa != null) addAction(R.drawable.ic_location, "Abrir mapa", mapa) }
            .build()

        NotificationManagerCompat.from(context).notify(programacionId.hashCode(), notification)
        Log.d(TAG, "Notificación de programación enviada id=$programacionId")
    }
}
