package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

enum class EstadoEntrega(val texto: String) { PENDIENTE("Esperando que la aprueben"), APROBADA("Aprobada"), RECHAZADA("Rechazada"), CANCELADA("Cancelada") }

data class MaterialEntrega(val codigo: String, val descripcion: String, val cantidad: Double)

data class Entrega(
    val id: String, val placaDe: String, val placaA: String, val cuadrillaDe: String, val cuadrillaA: String, val materiales: List<MaterialEntrega>,
    val estado: EstadoEntrega, val origenUid: String, val origenNombre: String, val respondioNombre: String, val creada: Long, val updatedAt: Long
)

/** Las entregas de un camión, separadas como se muestran. Igual que `Entregas` en `Inventario.tsx` de la web. */
data class EntregasDeCamion(val recibir: List<Entrega>, val enviadas: List<Entrega>, val cerradas: List<Entrega>) {
    companion object {
        fun de(lista: List<Entrega>, cuadrilla: String): EntregasDeCamion {
            val (pendientes, cerradas) = lista.sortedByDescending { it.updatedAt }.partition { it.estado == EstadoEntrega.PENDIENTE }
            return EntregasDeCamion(pendientes.filter { it.cuadrillaA == cuadrilla }, pendientes.filter { it.cuadrillaDe == cuadrilla }, cerradas.take(5))
        }
    }
}

/**
 * Material que pasa de un camión a otro. Solo escribe el servidor (`entregarMaterial`): el inventario cambia
 * cuando el otro camión lo aprueba, y por eso hace falta señal.
 */
object Entregas {
    private const val VENTANA_MS = 30 * 24 * 3_600_000L
    private const val ESPERA_MS = 30_000L

    /** Placa sin ceros ni guiones, como la guarda el servidor. */
    fun cuadrilla(placa: String?): String = placa.orEmpty().uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.trimStart('0')

    fun observar(cuadrilla: String): Flow<List<Entrega>> = callbackFlow {
        val q = FirebaseDatabase.getInstance("https://tecniapp-ice-planilla.firebaseio.com").getReference("entregas").child(cuadrilla)
            .orderByChild("updatedAt").startAt((System.currentTimeMillis() - VENTANA_MS).toDouble())
        val oyente = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { trySend(s.children.mapNotNull(::leer)) }
            override fun onCancelled(e: DatabaseError) { trySend(emptyList()) }
        }
        q.addValueEventListener(oyente)
        awaitClose { q.removeEventListener(oyente) }
    }

    private fun leer(s: DataSnapshot): Entrega? {
        fun t(k: String) = s.child(k).value?.toString().orEmpty()
        fun n(k: String) = (s.child(k).value as? Number)?.toLong() ?: 0L
        return Entrega(
            s.key ?: return null, t("placaDe"), t("placaA"), t("cuadrillaDe"), t("cuadrillaA"),
            s.child("materiales").children.map { m -> MaterialEntrega(m.child("codigo").value?.toString().orEmpty(), m.child("descripcion").value?.toString().orEmpty(), (m.child("cantidad").value as? Number)?.toDouble() ?: 0.0) },
            EstadoEntrega.entries.firstOrNull { it.name == t("estado") } ?: return null, t("origenUid"), t("origenNombre"), t("respondioNombre"), n("creada"), n("updatedAt")
        )
    }

    /** [id]: el mismo al reintentar, para no enviarla dos veces. */
    suspend fun enviar(id: String, de: String, a: String, materiales: List<MaterialEntrega>) = llamar(
        "entregarMaterial",
        mapOf("accion" to "ENVIAR", "id" to id, "de" to de, "a" to a, "materiales" to materiales.map { mapOf("codigo" to it.codigo, "cantidad" to it.cantidad) })
    )

    suspend fun responder(e: Entrega, accion: String) = llamar("entregarMaterial", mapOf("accion" to accion, "id" to e.id, "cuadrilla" to e.cuadrillaA))

    internal suspend fun llamar(funcion: String, datos: Map<String, Any?>) {
        try {
            withTimeout(ESPERA_MS) { FirebaseFunctions.getInstance().getHttpsCallable(funcion).call(datos).await() }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException(SIN_RED)
        } catch (e: FirebaseFunctionsException) {
            val sinRed = e.code == FirebaseFunctionsException.Code.INTERNAL || e.code == FirebaseFunctionsException.Code.UNAVAILABLE || e.code == FirebaseFunctionsException.Code.DEADLINE_EXCEEDED
            throw IllegalStateException(if (sinRed) SIN_RED else e.message ?: SIN_RED)
        }
    }

    private const val SIN_RED = "Sin respuesta del servidor. Revisa tu conexión."
}
