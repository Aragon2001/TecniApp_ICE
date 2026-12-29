package com.Arasoftsolutions.tecniapp_ice.session

import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.firebase.auth.FirebaseAuth
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Lo que el servidor no acepta por permisos. Esperar no lo arregla: se renueva la sesión una vez y, si sigue igual, se avisa. */
object Rechazos {
    private val vistos = ConcurrentHashMap.newKeySet<String>()

    fun es(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any { it.message.orEmpty().replace('_', ' ').contains("permission denied", ignoreCase = true) }

    /** [que] identifica el cambio: el mismo se avisa una sola vez aunque se vuelva a intentar. */
    suspend fun <T> subir(que: String, accion: suspend () -> T): T = try {
        accion()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (!es(e) || que in vistos) throw e
        try {
            // Su lugar o sus permisos pudieron cambiar y la sesión todavía lleva los anteriores.
            FirebaseAuth.getInstance().currentUser?.getIdToken(true)?.awaitRtdb(10_000L)
            delay(1_500)
            accion()
        } catch (otra: CancellationException) {
            throw otra
        } catch (otra: Exception) {
            if (es(otra) && vistos.add(que)) { ErrorReporter.registrar("cambio rechazado: $que", otra); ErrorReporter.avisar(otra) }
            throw otra
        }
    }
}
