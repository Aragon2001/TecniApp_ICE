package com.Arasoftsolutions.tecniapp_ice.jornada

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

/** Sube los cambios de planilla en cuanto hay red. Los de rutina van con la sincronización periódica. */
class JornadaWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        JornadaRepository.getInstance(applicationContext).sincronizar()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Lo pendiente sigue marcado en Room; la sincronización periódica lo retoma.
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    companion object {
        /** La espera junta en una sola subida los cambios seguidos. */
        fun ahora(context: Context) {
            val trabajo = OneTimeWorkRequestBuilder<JornadaWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(3, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("jornada_sync", ExistingWorkPolicy.REPLACE, trabajo)
        }
    }
}
