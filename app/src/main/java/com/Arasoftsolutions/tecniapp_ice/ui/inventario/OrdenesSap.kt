package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.reportes.Trabajo
import com.google.firebase.database.FirebaseDatabase
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

/** La orden SAP de una avería, por su consecutivo de Aranda. Se consulta una vez por ingreso a la app: la de un caso nuevo sale al volver a entrar, después de que la jefatura carga la lista. Igual que `datos/ordenes.ts` en la web. */
object OrdenesSap {
    const val SIN_ORDEN = "Aún sin orden"
    private const val ESPERA_MS = 5_000L
    private val consultadas = ConcurrentHashMap<String, String>()

    /** Al volver a la app tras un rato: Android puede dejarla días en segundo plano. */
    fun olvidar() = consultadas.clear()

    /** Vacía si todavía no está en la lista; nulo si no se pudo consultar. */
    suspend fun leer(subregion: String, caso: String): String? = if (subregion.isBlank()) null else consultadas["$subregion/$caso"] ?: try {
        FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS).getReference("ordenesAveria").child(subregion).child(caso).get().awaitRtdb(ESPERA_MS).value?.toString().orEmpty().also { consultadas["$subregion/$caso"] = it }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** Por referencia. Sin señal usa la última que se vio en este teléfono. Las que no registró el ICE no salen. */
    suspend fun de(context: Context, referencias: Collection<String>): Map<String, String> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val subregion = JornadaRepository.getInstance(app).trabajador()?.subregion.orEmpty()
        val vistas = app.getSharedPreferences("ordenes_sap", Context.MODE_PRIVATE)
        // La que registró un técnico guarda aparte su número de Aranda.
        val propias = referencias.filter { it.startsWith("TA-") }.distinct().chunked(500).flatMap { AppDatabase.getInstance(app).averiaDao().getByCaseIds(it) }.associate { it.caseId to it.numero }
        val halladas = referencias.distinct().mapNotNull { r -> ReglasDescargo.casoSap(TipoTramo.AVERIA, propias[r] ?: r)?.let { r to it } }
            .map { (r, caso) -> async { Triple(r, caso, leer(subregion, caso)) } }.awaitAll()
        vistas.edit().apply { halladas.forEach { (_, caso, orden) -> if (!orden.isNullOrEmpty()) putString(caso, orden) } }.apply()
        halladas.mapNotNull { (r, caso, orden) -> (orden ?: vistas.getString(caso, null))?.let { r to it } }.toMap()
    }

    private fun falta(tipo: String, referencia: String?, orden: String?) = (tipo == TipoTramo.AVERIA.name || tipo == TipoTramo.COLABORACION.name) && !referencia.isNullOrBlank() && orden.isNullOrBlank()

    /** Completa la orden de las averías que no la traen. No cambia lo guardado. */
    suspend fun enTramos(context: Context, l: List<TramoEntity>): List<TramoEntity> {
        val o = de(context, l.filter { falta(it.tipo, it.referencia, it.ordenSap) }.mapNotNull { it.referencia })
        return l.map { t -> if (falta(t.tipo, t.referencia, t.ordenSap)) t.copy(ordenSap = o[t.referencia]?.ifEmpty { null }) else t }
    }

    suspend fun enTrabajos(context: Context, l: List<Trabajo>): List<Trabajo> {
        val o = de(context, l.filter { falta(it.tipo.name, it.referencia, it.ordenSap) }.mapNotNull { it.referencia })
        return l.map { t -> if (falta(t.tipo.name, t.referencia, t.ordenSap)) t.copy(ordenSap = o[t.referencia]?.ifEmpty { null }) else t }
    }
}
