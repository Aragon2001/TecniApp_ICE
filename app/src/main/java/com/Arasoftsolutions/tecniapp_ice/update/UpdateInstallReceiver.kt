package com.Arasoftsolutions.tecniapp_ice.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.Arasoftsolutions.tecniapp_ice.BuildConfig

/** Respuestas del instalador del sistema y aviso de que la versión nueva ya quedó puesta. */
class UpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                UpdateNotifications.cancel(app, UpdateNotifications.NOTIF_ID_READY)
                UpdateNotifications.cancel(app, UpdateNotifications.NOTIF_ID_PERMISSION)
                UpdateDownloader.limpiar(app)
                UpdateNotifications.actualizada(app, BuildConfig.VERSION_NAME)
            }
            UpdateInstaller.ACTION_INSTALL_STATUS -> {
                @Suppress("DEPRECATION")
                Actualizador.alResponder(
                    app,
                    intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0),
                    intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE),
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                )
            }
        }
    }
}
