package com.Arasoftsolutions.tecniapp_ice.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File

/** Entrega el APK al instalador del sistema; la respuesta llega a [UpdateInstallReceiver]. */
object UpdateInstaller {

    const val ACTION_INSTALL_STATUS = "com.Arasoftsolutions.tecniapp_ice.update.INSTALL_STATUS"
    private const val TAG = "UpdateInstaller"

    /**
     * Indica si el usuario ya concedió "instalar apps desconocidas" para esta app. En Android < O
     * no aplica (siempre permitido).
     */
    fun canInstall(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    /** `true` si el sistema recibió la instalación, no que haya terminado. [alAbrir] recibe la sesión antes de enviarla. */
    @Synchronized
    fun install(context: Context, apk: File, alAbrir: (Int) -> Unit): Boolean {
        val appContext = context.applicationContext
        val installer = appContext.packageManager.packageInstaller

        // Abandona sesiones previas de esta app para no acumular sesiones colgadas si el worker
        // corre varias veces sin que el usuario confirme.
        runCatching {
            installer.mySessions.forEach { session ->
                runCatching { installer.abandonSession(session.sessionId) }
            }
        }

        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL
        ).apply {
            setAppPackageName(appContext.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { setInstallReason(PackageManager.INSTALL_REASON_USER) }
            }
            // Desde Android 12 una app puede actualizarse a sí misma sin confirmar; si el sistema no lo admite, pregunta.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }

        val sessionId = runCatching { installer.createSession(params) }.getOrElse { error ->
            Log.e(TAG, "Error creando sesión de instalación", error)
            return false
        }

        val ok = runCatching {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("tecniapp-update.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }

                val statusIntent = Intent(appContext, UpdateInstallReceiver::class.java).apply {
                    action = ACTION_INSTALL_STATUS
                    setPackage(appContext.packageName)
                }
                val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        android.app.PendingIntent.FLAG_MUTABLE
                    } else {
                        0
                    }
                val pendingIntent = android.app.PendingIntent.getBroadcast(
                    appContext,
                    sessionId,
                    statusIntent,
                    flags
                )
                alAbrir(sessionId)
                session.commit(pendingIntent.intentSender)
            }
            true
        }.getOrElse { error ->
            Log.e(TAG, "Error escribiendo/confirmando sesión de instalación", error)
            runCatching { installer.abandonSession(sessionId) }
            false
        }

        return ok
    }
}
