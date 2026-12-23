package com.Arasoftsolutions.tecniapp_ice.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Instalación de la actualización usando la API [PackageInstaller].
 *
 * A diferencia del antiguo `ACTION_VIEW`, permite disparar la instalación desde segundo plano
 * (el worker de actualización) sin una `Activity`: el sistema entrega el resultado a
 * [UpdateInstallReceiver] vía `IntentSender`, y ese receiver muestra el único prompt de
 * confirmación que el OS exige para apps sideload (protección de seguridad no evitable sin
 * Device Owner / Play Store).
 */
object UpdateInstaller {

    const val ACTION_INSTALL_STATUS = "com.Arasoftsolutions.tecniapp_ice.update.INSTALL_STATUS"
    const val EXTRA_VERSION_NAME = "extra_version_name"
    const val EXTRA_APK_PATH = "extra_apk_path"

    private const val TAG = "UpdateInstaller"

    /**
     * Indica si el usuario ya concedió "instalar apps desconocidas" para esta app. En Android < O
     * no aplica (siempre permitido).
     */
    fun canInstall(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    /**
     * Escribe el APK en una sesión de [PackageInstaller] y la confirma. El resultado (incluido el
     * prompt de confirmación) llega a [UpdateInstallReceiver]. Devuelve `true` si la sesión se creó
     * y confirmó correctamente (no implica que la instalación haya terminado — eso es asíncrono).
     */
    @Synchronized
    fun install(context: Context, apk: File, info: UpdateInfo): Boolean {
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
                    putExtra(EXTRA_VERSION_NAME, info.versionName)
                    putExtra(EXTRA_APK_PATH, apk.absolutePath)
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
