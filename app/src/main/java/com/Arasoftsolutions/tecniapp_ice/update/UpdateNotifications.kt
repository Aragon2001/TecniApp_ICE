package com.Arasoftsolutions.tecniapp_ice.update

import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.notifications.tipo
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

/** Avisos de la actualización: avance, lista para instalar, permiso pendiente y ya instalada. */
object UpdateNotifications {

    private const val CHANNEL_ID = "app_updates_v1"

    const val NOTIF_ID_READY = 3001
    const val NOTIF_ID_PERMISSION = 3002
    const val NOTIF_ID_PROGRESO = 3003
    const val EXTRA_ABRIR = "abrir_actualizacion"
    private const val CANAL_PROGRESO = "app_updates_progreso"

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

    private fun abrirApp(context: Context, id: Int, enActualizacion: Boolean): PendingIntent = PendingIntent.getActivity(
        context, id,
        Intent(context, ActivityMain::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_ABRIR, enActualizacion),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun publicar(context: Context, id: Int, aviso: NotificationCompat.Builder) {
        context.getSystemService(NotificationManager::class.java)?.notify(id, aviso.build())
    }

    fun progreso(context: Context, version: String, porcentaje: Int) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CANAL_PROGRESO, context.getString(R.string.update_canal_progreso), NotificationManager.IMPORTANCE_LOW)
        )
        publicar(
            context, NOTIF_ID_PROGRESO,
            NotificationCompat.Builder(context, CANAL_PROGRESO)
                .tipo(context, TipoAviso.ACTUALIZACION)
                .setContentTitle(context.getString(R.string.update_descargando, version))
                .setContentText(context.getString(R.string.update_porcentaje, porcentaje))
                .setProgress(100, porcentaje, porcentaje == 0)
                .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
                .setContentIntent(abrirApp(context, NOTIF_ID_PROGRESO, true))
        )
    }

    /** Descargada: al tocar se abre la hoja donde se instala. */
    fun notifyInstallReady(context: Context, version: String) {
        ensureChannel(context)
        publicar(
            context, NOTIF_ID_READY,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .tipo(context, TipoAviso.ACTUALIZACION)
                .setContentTitle(context.getString(R.string.update_notification_ready_title))
                .setContentText(context.getString(R.string.update_notification_ready_text, version))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(true).setAutoCancel(true)
                .setContentIntent(abrirApp(context, NOTIF_ID_READY, true))
        )
    }

    fun actualizada(context: Context, version: String) {
        ensureChannel(context)
        publicar(
            context, NOTIF_ID_READY,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .tipo(context, TipoAviso.LISTO)
                .setContentTitle(context.getString(R.string.update_hecha_titulo))
                .setContentText(context.getString(R.string.update_hecha_texto, version))
                .setAutoCancel(true)
                .setContentIntent(abrirApp(context, NOTIF_ID_READY, false))
        )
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
            .tipo(context, TipoAviso.ACTUALIZACION)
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
