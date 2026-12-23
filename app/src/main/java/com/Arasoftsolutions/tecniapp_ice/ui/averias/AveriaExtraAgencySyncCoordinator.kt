package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import android.util.Log
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * A16.2 — Conecta las "agencias de preferencia" (AveriaNotificationPreferences) con la
 * sincronización REAL de averías. Variante B (decidida por el usuario 2026-07-15): la
 * agencia del perfil siempre se sincroniza aparte y sin cambios; esta clase solo maneja las
 * agencias EXTRA que el usuario agrega o quita.
 *
 * - Al AGREGAR una agencia: dispara de inmediato una sync acotada a esa agencia, sin esperar
 *   el ciclo de 15 min de [AveriasSyncWorker].
 * - Al QUITARLA: purga de Room las averías locales de esa agencia. Deja de sincronizarse por sí
 *   sola porque el worker ya no la incluye en la lista de preferencias.
 *
 * Se invoca desde [AveriaNotificationPreferences.setSelectedAgencies] — el único embudo por el
 * que pasan TODOS los cambios (addAgency/removeAgency/setSelectedAgencies y el diálogo de
 * Ajustes) — así que reacciona sin importar desde qué pantalla se cambió la preferencia.
 */
object AveriaExtraAgencySyncCoordinator {

    private const val TAG = "AveriaExtraAgencySync"

    // Scope propio fire-and-forget: los cambios de preferencia son puntuales y del usuario.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun onSelectionChanged(context: Context, previous: List<String>, updated: List<String>) {
        // Sin sesión no hay a quién/qué sincronizar (y resolveSyncScope no tendría uid).
        if (FirebaseAuth.getInstance().currentUser == null) return

        val prevSet = previous.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val newSet = updated.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val added = newSet - prevSet
        val removed = prevSet - newSet
        if (added.isEmpty() && removed.isEmpty()) return

        Log.i(TAG, "onSelectionChanged added=$added removed=$removed")
        val appContext = context.applicationContext
        scope.launch {
            val repo = AveriasRepository(AppDatabase.getInstance(appContext))
            added.forEach { agency ->
                runCatching { repo.syncAgencyDelta(agency) }
                    .onFailure { Log.e(TAG, "sync de agencia agregada falló: $agency", it) }
            }
            removed.forEach { agency ->
                runCatching { repo.purgeAgency(agency) }
                    .onFailure { Log.e(TAG, "purga de agencia quitada falló: $agency", it) }
            }
        }
    }
}
