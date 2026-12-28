// ui/averias/AveriasSyncWorker.kt
package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionRepository
import kotlinx.coroutines.CancellationException
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.AppSyncCoordinator
import com.Arasoftsolutions.tecniapp_ice.session.SessionManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import kotlinx.coroutines.tasks.await
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.Arasoftsolutions.tecniapp_ice.notifications.SyncStatusNotifications


class AveriasSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val resultado = sincronizar()
        // Sin tope, un fallo permanente (permiso denegado, dato corrupto) reintentaba sin fin y
        // gastaba batería y datos. El ciclo periódico vuelve a intentarlo de todos modos.
        return if (resultado == Result.retry() && runAttemptCount >= MAX_REINTENTOS) Result.failure() else resultado
    }

    private suspend fun sincronizar(): Result = withContext(Dispatchers.IO) {
        // Validación extra: rechaza redes sin internet validado (portales cautivos, etc.)
        if (!hasValidatedInternet()) return@withContext Result.retry()

        val shouldNotifySync = inputData.getBoolean(KEY_NOTIFY_SYNC, false)
        val auth = FirebaseAuth.getInstance()
        val currentUser = auth.currentUser

        if (currentUser == null) return@withContext Result.success()

        val reloadResult = runCatching { currentUser.reload().await() }
        if (reloadResult.exceptionOrNull() is FirebaseAuthInvalidUserException) {
            SessionManager.signOutAndClear(applicationContext)
            return@withContext Result.success()
        }

        runCatching {
            AppSyncCoordinator.runExclusive {
                val db = AppDatabase.getInstance(applicationContext)
                val repo = AveriasRepository(db)
                // 1. Sube los pendientes a Firebase
                repo.syncPendientesConFirebase()
                ProgramacionRepository(db).subirPendientes()
                com.Arasoftsolutions.tecniapp_ice.ui.common.EvidenciaStore.subirPendientes(applicationContext)

                // Sin las zonas nuevas se sigue con las que ya tiene el teléfono.
                runCatching { ZonasAtencion.actualizar() }.onFailure { if (it is CancellationException) throw it }

                // 2. Refresca Room desde Firebase cuando aplique.
                val pullResult = repo.pullFromFirebaseOnce()
                pullResult.error?.let { throw it }

                // Respaldo por si no llegó el aviso inmediato. Solo lo pendiente y reciente: la primera
                // descarga de una región trae casos viejos que no deben anunciarse como nuevos.
                val desde = System.currentTimeMillis() - AVISO_VIGENTE_MS
                val recientes = if (!pullResult.hadLocalData) emptyList() else pullResult.newCases.filter {
                    Estado.fromLabel(it.estado) == Estado.PENDIENTE && it.fechaInicioMillis >= desde
                }
                if (recientes.isNotEmpty() && AveriaNotificationPreferences.debeAvisar(applicationContext)) {
                    val agencias = agenciaDe(auth.currentUser?.uid?.let { RoomRepository.getInstance(applicationContext).obtenerUsuario(it) })
                    val propias = recientes.filter { shouldNotifyForAgency(it, agencias) }
                    AveriaNotificationDispatcher.notifyNewCases(applicationContext, propias, propias.associate { a ->
                        val pueblo = a.puebloEfectivo().toIntOrNull()?.let { db.puebloDao().buscarPorId(it)?.nombre }.orEmpty()
                        a.caseId to LugarDeAviso(pueblo, leerCerca(a.cercaJson)?.let { "${it.pueblo}-${it.calle}" }.orEmpty())
                    })
                }

                val uid = auth.currentUser?.uid
                if (!uid.isNullOrBlank()) {
                    RoomRepository.getInstance(applicationContext).upsertUserFromFirebase(uid)
                    try {
                        JornadaRepository.getInstance(applicationContext).sincronizar()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Ya quedó registrado; las planillas no deben hacer repetir la de averías.
                    }
                }
            }
        }.onFailure {
            if (it is CancellationException) throw it
            return@withContext Result.retry()
        }
        if (shouldNotifySync) {
            SyncStatusNotifications.notifySynced(applicationContext)
        }
        Result.success()
    }

    /** Confirma que la red activa tiene internet validado (no solo conectividad local). */
    private fun hasValidatedInternet(): Boolean {
        val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        const val UNIQUE_PERIODIC_WORK = "averias_sync"
        const val UNIQUE_MANUAL_WORK = "averias_sync_now"
        private const val MAX_REINTENTOS = 4
        private const val AVISO_VIGENTE_MS = 3 * 60 * 60_000L
        private const val KEY_NOTIFY_SYNC = "notify_sync"

        fun schedule(ctx: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<AveriasSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun triggerNow(ctx: Context, showSyncNotification: Boolean = false) {
            val manager = WorkManager.getInstance(ctx)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<AveriasSyncWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_NOTIFY_SYNC to showSyncNotification))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            manager.enqueueUniqueWork(
                UNIQUE_MANUAL_WORK,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}