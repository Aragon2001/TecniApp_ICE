package com.Arasoftsolutions.tecniapp_ice.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.Arasoftsolutions.tecniapp_ice.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Orquestador de descarga + instalación para la ruta en primer plano (botón "Buscar
 * actualizaciones" y apertura de la app). Comparte el mismo motor que la ruta automática en
 * segundo plano ([UpdateWorker]): [UpdateDownloader] + [UpdateInstaller], de modo que el usuario ve
 * un único prompt de instalación del sistema (sin el doble toque del antiguo `DownloadManager` +
 * `ACTION_VIEW`).
 */
class UpdateDownloadManager(private val context: Context) {

    /**
     * Descarga el APK (si no está ya) e inicia la instalación. La confirmación final la entrega el
     * sistema vía [UpdateInstallReceiver] (notificación de un toque). Debe llamarse desde una
     * corrutina con contexto de UI disponible (p. ej. `lifecycleScope`).
     *
     * @param activity si se pasa y falta el permiso de "instalar apps desconocidas", abre esa
     * pantalla de ajustes directamente en lugar de solo notificar.
     */
    suspend fun downloadAndInstall(info: UpdateInfo, activity: Activity? = null) {
        val appContext = context.applicationContext
        UpdateNotifications.ensureChannel(appContext)

        val apk = UpdateDownloader.ensureDownloaded(appContext, info)
        if (apk == null) {
            toast(R.string.update_download_failed)
            return
        }

        if (!UpdateInstaller.canInstall(appContext)) {
            if (activity != null) {
                withContext(Dispatchers.Main) { requestInstallPermission(activity) }
            } else {
                UpdateNotifications.notifyInstallPermissionRequired(appContext)
            }
            toast(R.string.update_install_permission_required)
            return
        }

        val started = UpdateInstaller.install(appContext, apk, info)
        if (!started) {
            toast(R.string.update_install_failed)
        }
    }

    private fun requestInstallPermission(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${activity.packageName}")
        )
        runCatching { activity.startActivity(intent) }
    }

    private suspend fun toast(resId: Int) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, resId, Toast.LENGTH_LONG).show()
        }
    }
}
