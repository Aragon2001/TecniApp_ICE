package com.Arasoftsolutions.tecniapp_ice.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.Arasoftsolutions.tecniapp_ice.R

/**
 * Canal y notificaciones del flujo de actualización automática.
 *
 * En segundo plano no se puede lanzar una `Activity` directamente (restricción de background
 * activity launch), así que el prompt de instalación del sistema se ofrece como una notificación
 * de alta prioridad que el usuario toca una sola vez.
 */
object UpdateNotifications {

    private const val CHANNEL_ID = "app_updates_v1"

    const val NOTIF_ID_READY = 3001
    const val NOTIF_ID_PERMISSION = 3002
    const val NOTIF_ID_FAILED = 3003

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.update_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.update_channel_description)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * Muestra el prompt de instalación (entregado por [UpdateInstallReceiver]) como notificación de
     * un toque. `confirmIntent` es el intent del sistema que abre la pantalla de instalación.
     */
    fun notifyInstallReady(context: Context, versionName: String?, confirmIntent: Intent) {
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, NOTIF_ID_READY, confirmIntent, flags)

        val text = if (!versionName.isNullOrBlank()) {
            context.getString(R.string.update_notification_ready_text, versionName)
        } else {
            context.getString(R.string.update_notification_ready_text_generic)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_bolt)
            .setContentTitle(context.getString(R.string.update_notification_ready_title))
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        manager.notify(NOTIF_ID_READY, notification)
    }

    /**
     * El APK ya está descargado pero el usuario aún no concedió "instalar apps desconocidas".
     * La notificación abre esa pantalla de ajustes.
     */
    fun notifyInstallPermissionRequired(context: Context) {
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val settingsIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, NOTIF_ID_PERMISSION, settingsIntent, flags)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_bolt)
            .setContentTitle(context.getString(R.string.update_notification_permission_title))
            .setContentText(context.getString(R.string.update_notification_permission_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        manager.notify(NOTIF_ID_PERMISSION, notification)
    }

    fun cancel(context: Context, id: Int) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id)
    }
}
