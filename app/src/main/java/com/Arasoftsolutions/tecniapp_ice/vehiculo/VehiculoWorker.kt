package com.Arasoftsolutions.tecniapp_ice.vehiculo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Sube lo anotado del vehículo en cuanto hay red. */
class VehiculoWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        VehiculoRepository.getInstance(applicationContext).sincronizar()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Sigue pendiente en Room; el recordatorio diario y la pantalla lo retoman.
        if (runAttemptCount < 4) Result.retry() else Result.failure()
    }

    companion object {
        fun ahora(context: Context) {
            val trabajo = OneTimeWorkRequestBuilder<VehiculoWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(2, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("vehiculo_sync", ExistingWorkPolicy.REPLACE, trabajo)
        }
    }
}
