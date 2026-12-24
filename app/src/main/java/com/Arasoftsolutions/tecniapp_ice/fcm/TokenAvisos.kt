package com.Arasoftsolutions.tecniapp_ice.fcm

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/**
 * Asocia este teléfono con la persona que tiene la sesión abierta, para que reciba sus avisos.
 *
 * Se comprueba en cada apertura: si el guardado al iniciar sesión fallaba por falta de señal, esa
 * persona no volvía a recibir avisos hasta que Google cambiara el token.
 */
object TokenAvisos {
    private const val PREFS = "fcm_prefs"
    private const val REGISTRADO = "registrado"

    suspend fun registrar(context: Context) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        try {
            val token = FirebaseMessaging.getInstance().token.await()
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val marca = "$uid|$token"
            if (prefs.getString(REGISTRADO, null) == marca) return
            perfil(uid).updateChildren(
                mapOf(
                    "fcmToken" to token,
                    "fcm/currentToken" to token,
                    "fcm/lastUpdated" to ServerValue.TIMESTAMP,
                    "fcm/tokens/${clave(token)}" to token
                )
            ).awaitRtdb()
            prefs.edit().clear().putString(REGISTRADO, marca).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar("registro de avisos", e)
        }
    }

    /**
     * Desvincula el teléfono antes de cerrar sesión; si no, seguía recibiendo los avisos de quien
     * salió. Sin señal no retrasa el cierre: el servidor descarta el token al cambiar.
     */
    suspend fun quitar(context: Context) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        try {
            withTimeout(4_000L) {
                val token = FirebaseMessaging.getInstance().token.await()
                perfil(uid).updateChildren(
                    mapOf("fcmToken" to null, "fcm/currentToken" to null, "fcm/tokens/${clave(token)}" to null)
                ).await()
                Unit
            }
        } catch (e: Exception) {
            // Con otro token, los avisos dirigidos al anterior ya no llegan a este teléfono.
            FirebaseMessaging.getInstance().deleteToken()
        }
    }

    private fun perfil(uid: String) =
        FirebaseDatabase.getInstance("https://tecniapp-ice-user.firebaseio.com").getReference("usuarios").child(uid)

    private fun clave(token: String) = token.replace(Regex("[.#$\\[\\]/]"), "_")
}
