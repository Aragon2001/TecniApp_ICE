package com.Arasoftsolutions.tecniapp_ice.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import java.io.File

/**
 * Recibe el resultado de la sesión de [PackageInstaller] iniciada por [UpdateInstaller].
 *
 * - [PackageInstaller.STATUS_PENDING_USER_ACTION]: el sistema exige confirmación del usuario. Como
 *   el worker corre en segundo plano y no puede lanzar una `Activity`, se ofrece ese intent de
 *   confirmación como notificación de un toque.
 * - [PackageInstaller.STATUS_SUCCESS]: instalación completada; se limpian notificaciones y APK.
 * - Otros: fallo; se registra en log (el APK se conserva para reintentar en el próximo ciclo).
 */
class UpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateInstaller.ACTION_INSTALL_STATUS) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        val versionName = intent.getStringExtra(UpdateInstaller.EXTRA_VERSION_NAME)
        val appContext = context.applicationContext

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmIntent = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmIntent != null) {
                    UpdateNotifications.notifyInstallReady(appContext, versionName, confirmIntent)
                } else {
                    Log.w(TAG, "STATUS_PENDING_USER_ACTION sin intent de confirmación")
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Log.d(TAG, "Actualización instalada correctamente ($versionName)")
                UpdateNotifications.cancel(appContext, UpdateNotifications.NOTIF_ID_READY)
                UpdateNotifications.cancel(appContext, UpdateNotifications.NOTIF_ID_PERMISSION)
                intent.getStringExtra(UpdateInstaller.EXTRA_APK_PATH)?.let { path ->
                    runCatching { File(path).delete() }
                }
            }

            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w(TAG, "Instalación no completada (status=$status): $message")
            }
        }
    }

    companion object {
        private const val TAG = "UpdateInstallReceiver"
    }
}
