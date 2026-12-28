package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.Serializable

/** Trabajo que pide un técnico al cerrar una avería: poda, un poste por cambiar… La jefatura lo programa o lo descarta. */
data class Sugerido(
    val id: String, val tipo: String, val detalle: String, val caso: String, val numero: String, val localizacion: String, val direccion: String,
    val circuito: String, val lat: Double?, val lng: Double?, val por: String, val en: Long, val sub: String
) : Serializable {
    /** Labor con la que se programa. Igual que `LABOR_DE` en la web. */
    fun labor(nombre: String): String = LABORES[tipo] ?: nombre

    companion object {
        val LABORES = mapOf("PODA" to "Poda de árboles", "POSTE" to "Cambio de poste", "TRANSFORMADOR" to "Cambio de transformador", "LINEA" to "Mantenimiento de red")
    }
}

/** Mismo nodo y campos que `datos/sugeridos.ts` en la web. Solo la jefatura los puede leer. */
object Sugeridos {
    private fun nodo(sub: String) = FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS).getReference("sugeridos/$sub")

    /** Los que faltan por resolver, del más reciente al más antiguo. */
    fun observar(sub: String): Flow<List<Sugerido>> = callbackFlow {
        val consulta = nodo(sub).orderByChild("estado").equalTo("PENDIENTE")
        val oyente = consulta.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { trySend(s.children.map { leer(it, sub) }.sortedByDescending { it.en }) }
            override fun onCancelled(error: DatabaseError) { close() }
        })
        awaitClose { consulta.removeEventListener(oyente) }
    }

    private fun leer(s: DataSnapshot, sub: String): Sugerido {
        fun t(c: String) = s.child(c).value?.toString().orEmpty().trim()
        fun n(c: String) = (s.child(c).value as? Number)?.toDouble()
        return Sugerido(s.key.orEmpty(), t("tipo"), t("detalle"), t("caso"), t("numero"), t("localizacion"), t("direccion"), t("circuito"), n("lat"), n("lng"), t("nombre"), n("en")?.toLong() ?: 0L, sub)
    }

    suspend fun resolver(s: Sugerido, estado: String, uid: String, quien: String, motivo: String = "") {
        nodo(s.sub).child(s.id).updateChildren(
            mapOf("estado" to estado, "resueltoPor" to quien, "resueltoPorUid" to uid, "resueltoEn" to ServerValue.TIMESTAMP, "motivo" to motivo.trim().ifEmpty { null })
        ).awaitRtdb(15_000L)
    }
}
