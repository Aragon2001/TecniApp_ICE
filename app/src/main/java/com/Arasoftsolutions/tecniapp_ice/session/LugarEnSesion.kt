package com.Arasoftsolutions.tecniapp_ice.session

import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Si la jefatura cambió su lugar o sus permisos, la sesión todavía lleva los anteriores: se renueva sin salir. */
class LugarEnSesion(private val ambito: CoroutineScope, private val repo: RoomRepository) {
    private var escucha: Pair<DatabaseReference, ValueEventListener>? = null

    fun iniciar(uid: String) {
        detener()
        val ref = FirebaseDatabase.getInstance("https://tecniapp-ice-planilla.firebaseio.com/").getReference("lugarEn/$uid")
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { (s.value as? Number)?.toLong()?.let { ambito.launch(ErrorReporter.handler) { renovar(uid, it) } } }
            override fun onCancelled(e: DatabaseError) = Unit
        }
        ref.addValueEventListener(l)
        escucha = ref to l
    }

    fun detener() { escucha?.let { (ref, l) -> ref.removeEventListener(l) }; escucha = null }

    private suspend fun renovar(uid: String, cambio: Long) = try {
        val u = FirebaseAuth.getInstance().currentUser?.takeIf { it.uid == uid }
        if (u != null && (u.getIdToken(false).await().issuedAtTimestamp * 1000) < cambio) {
            u.getIdToken(true).await()
            repo.refreshUsuarioActual()
        }
        Unit
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Sin señal: el token se renueva solo antes de una hora.
        ErrorReporter.registrar("sesión", e)
    }
}
