package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase

/**
 * Gestor centralizado de preferencias de notificaciones de averías.
 *
 * Las preferencias son POR USUARIO (keyed con UID) para que el cierre de sesión
 * no borre las configuraciones del usuario. Solo se sincronizan a Firebase
 * cuando el usuario ha configurado explícitamente sus preferencias.
 *
 * De qué averías se avisa no se elige aquí: son las de los pueblos que atiende su agencia (`ReglasZona`).
 * Firebase path: /usuarios/{uid}/notificationEnabled : true/false
 */
object AveriaNotificationPreferences {

    private const val PREFS_BASE = "averia_notif_v2"
    private const val LEGACY_PREFS = "averia_notification_prefs"
    private const val KEY_ENABLED = "notifications_enabled"
    private const val KEY_SOLO_GUARDIA = "solo_en_guardia"
    private const val KEY_HAS_EXPLICIT_DATA = "has_explicit_data"

    private const val TAG = "AveriaNotifPrefs"

    private fun currentUid(): String? = FirebaseAuth.getInstance().currentUser?.uid

    private fun prefsForUid(context: Context, uid: String): SharedPreferences =
        context.applicationContext.getSharedPreferences("${PREFS_BASE}_$uid", Context.MODE_PRIVATE)

    private fun prefs(context: Context): SharedPreferences {
        val uid = currentUid()
        return if (uid != null) {
            val userPrefs = prefsForUid(context, uid)
            // Migrar datos del prefs global al prefs de usuario si aún no se migró
            migrateLegacyIfNeeded(context, uid, userPrefs)
            userPrefs
        } else {
            context.applicationContext.getSharedPreferences(PREFS_BASE, Context.MODE_PRIVATE)
        }
    }

    private fun migrateLegacyIfNeeded(context: Context, uid: String, userPrefs: SharedPreferences) {
        if (userPrefs.contains(KEY_ENABLED)) return
        val legacy = context.applicationContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        if (legacy.getBoolean(KEY_ENABLED, true)) return
        userPrefs.edit {
            putBoolean(KEY_ENABLED, false)
            putBoolean(KEY_HAS_EXPLICIT_DATA, true)
        }
    }

    fun areNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun soloEnGuardia(context: Context): Boolean = prefs(context).getBoolean(KEY_SOLO_GUARDIA, false)

    fun fijarSoloEnGuardia(context: Context, activo: Boolean) {
        prefs(context).edit { putBoolean(KEY_SOLO_GUARDIA, activo) }
        val uid = currentUid() ?: return
        // La función que envía los avisos también lo consulta.
        FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS).getReference("avisos").child(uid)
            .setValue(mapOf("soloGuardia" to activo))
            .addOnFailureListener { Log.e(TAG, "No se pudo guardar soloGuardia", it) }
    }

    /** De guardia se avisa siempre; fuera de ella manda lo que eligió la persona. */
    suspend fun debeAvisar(context: Context): Boolean =
        JornadaRepository.getInstance(context).enGuardia() ||
            (areNotificationsEnabled(context) && !soloEnGuardia(context))

    fun setNotificationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putBoolean(KEY_ENABLED, enabled)
            putBoolean(KEY_HAS_EXPLICIT_DATA, true)
        }
        pushFiltersToFirebase(context)
    }

    fun hasExplicitData(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HAS_EXPLICIT_DATA, false)

    fun pushFiltersToFirebase(context: Context) {
        val uid = currentUid()
        if (uid.isNullOrBlank()) {
            Log.w(TAG, "pushFiltersToFirebase: sin usuario autenticado; se omite")
            return
        }

        // No sobreescribir Firebase con datos vacíos/default si el usuario nunca configuró
        if (!hasExplicitData(context)) {
            Log.d(TAG, "pushFiltersToFirebase: sin datos explícitos del usuario, se omite push")
            return
        }

        FirebaseDatabase.getInstance("https://tecniapp-ice-user.firebaseio.com/")
            .getReference("usuarios")
            .child(uid)
            .updateChildren(mapOf("notificationEnabled" to areNotificationsEnabled(context)))
            .addOnFailureListener { e ->
                Log.e(TAG, "No se pudo sincronizar notificationEnabled", e)
            }
    }
}
