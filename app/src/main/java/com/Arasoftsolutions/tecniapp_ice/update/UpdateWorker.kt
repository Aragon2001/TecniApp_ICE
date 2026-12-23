package com.Arasoftsolutions.tecniapp_ice.update

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.Arasoftsolutions.tecniapp_ice.BuildConfig
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class UpdateWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val checker = GithubUpdateChecker(BuildConfig.UPDATE_JSON_URL)
        val dataStore = DataStoreManager.getInstance(applicationContext)

        when (val result = checker.checkForUpdate(BuildConfig.VERSION_CODE)) {
            is UpdateCheckResult.UpdateAvailable -> {
                dataStore.setPendingUpdateInfo(result.info)
                handleAutoUpdate(result.info)
                Result.success()
            }
            UpdateCheckResult.UpToDate -> {
                dataStore.setPendingUpdateInfo(null)
                Result.success()
            }
            is UpdateCheckResult.Error -> Result.retry()
        }
    }

    /**
     * Descarga el APK en segundo plano y dispara la instalación vía [PackageInstaller]. La
     * confirmación final la ofrece [UpdateInstallReceiver] como notificación de un toque (el OS no
     * permite instalar apps sideload en total silencio sin Device Owner / Play Store).
     */
    private suspend fun handleAutoUpdate(info: UpdateInfo) {
        val apk = UpdateDownloader.ensureDownloaded(applicationContext, info) ?: return

        if (!UpdateInstaller.canInstall(applicationContext)) {
            UpdateNotifications.notifyInstallPermissionRequired(applicationContext)
            return
        }

        UpdateInstaller.install(applicationContext, apk, info)
    }

    companion object {
        private const val MIN_INTERVALO_MS = 60 * 60_000L
        private const val UNIQUE_WORK = "update_check_daily"
        private const val UNIQUE_WORK_NOW = "update_check_now"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        /**
         * Chequeo inmediato (al abrir la app) para no esperar hasta el ciclo diario: si hay versión
         * nueva, descarga e instala automáticamente. `KEEP` evita duplicar si ya hay uno en curso.
         */
        fun triggerNow(context: Context) {
            // El proceso también arranca por cada push o tarea en segundo plano; sin este límite
            // cada arranque consultaba GitHub y volvía a preparar la instalación.
            val prefs = context.getSharedPreferences("update_check", Context.MODE_PRIVATE)
            val ahora = System.currentTimeMillis()
            if (ahora - prefs.getLong("ultimo", 0L) in 0 until MIN_INTERVALO_MS) return
            prefs.edit().putLong("ultimo", ahora).apply()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<UpdateWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NOW,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
