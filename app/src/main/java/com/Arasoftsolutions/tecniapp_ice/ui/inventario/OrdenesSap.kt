package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.reportes.Trabajo
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.CuadrosRed
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.OrdenSap
import com.google.firebase.database.FirebaseDatabase
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

/** La orden SAP de cada trabajo. La de una avería va por su consecutivo de Aranda y se consulta una vez por ingreso a la app: la de un caso nuevo sale al volver a entrar, después de que la jefatura carga la lista. Igual que `datos/ordenes.ts` en la web. */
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

    /** Las órdenes de la lista de SAP que están en el teléfono. */
    suspend fun lista(context: Context): List<OrdenSap> = JornadaRepository.getInstance(context).labores()
        .mapNotNull { x -> x.ordenSap?.ifBlank { null }?.let { OrdenSap(it, x.nombre, x.circuito.orEmpty().split(",").filter(String::isNotEmpty)) } }

    private data class Pedida(val tipo: String, val referencia: String?, val lugar: String?, val labor: String, val trabajo: String?)
    private fun de(t: TramoEntity) = Pedida(t.tipo, t.referencia, t.lugar, t.labor, t.trabajoJson)

    private suspend fun circuito(app: Context, lugar: String?): String {
        if (lugar.orEmpty().count(Char::isDigit) < 10) return ""
        return try { CuadrosRed.circuitoDe(app, lugar.orEmpty())?.circuito.orEmpty() } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
    }

    /**
     * La orden de cualquier trabajo. Avería: por su consecutivo de Aranda. Lámpara: la de alumbrado del circuito de su
     * poste. Lo demás: la única de la lista para ese trabajo. No sale si no hay o no se pudo saber.
     */
    private suspend fun buscar(context: Context, l: Collection<Pedida>): Map<Pedida, String> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val (casos, otros) = l.distinct().filter { CatalogoLabores.pideOrden(it.tipo, it.trabajo) }.partition { it.tipo == TipoTramo.AVERIA.name || it.tipo == TipoTramo.COLABORACION.name }
        val deCasos = if (casos.isEmpty()) emptyMap() else de(app, casos.mapNotNull { it.referencia?.ifBlank { null } })
        val ordenes = if (otros.isEmpty()) emptyList() else lista(app)
        val catalogo = CatalogoLabores.de(app)
        val circuitos = HashMap<String, String>()
        buildMap {
            casos.forEach { p -> deCasos[p.referencia]?.ifEmpty { null }?.let { put(p, it) } }
            if (ordenes.isNotEmpty()) otros.forEach { p ->
                val x = CatalogoLabores.leerTrabajo(p.trabajo)
                val ct = x?.ct ?: circuitos.getOrPut(p.lugar.orEmpty()) { circuito(app, p.lugar) }
                when {
                    p.tipo == TipoTramo.LUMINARIA.name -> catalogo.cuentaDeAlumbrado(ct, ordenes)?.orden.orEmpty()
                    x != null -> catalogo.ordenQueQueda("", catalogo.ordenesPara(x.a, x.s, ct, ordenes))
                    else -> catalogo.ordenDeNombre(p.labor, ct, ordenes)
                }.ifEmpty { null }?.let { put(p, it) }
            }
        }
    }

    /** Completa la orden de los trabajos que no la traen. No cambia lo guardado. */
    suspend fun enTramos(context: Context, l: List<TramoEntity>): List<TramoEntity> {
        val o = buscar(context, l.filter { it.ordenSap.isNullOrBlank() }.map(::de))
        return l.map { t -> if (t.ordenSap.isNullOrBlank()) t.copy(ordenSap = o[de(t)]) else t }
    }

    suspend fun enTrabajos(context: Context, l: List<Trabajo>): List<Trabajo> {
        fun de(t: Trabajo) = Pedida(t.tipo.name, t.referencia, t.lugar, t.titulo, null)
        val o = buscar(context, l.filter { it.ordenSap.isNullOrBlank() }.map(::de))
        return l.map { t -> if (t.ordenSap.isNullOrBlank()) t.copy(ordenSap = o[de(t)]) else t }
    }

    /** Por localización, la de cada lámpara. */
    suspend fun deLamparas(context: Context, lugares: Collection<String>): Map<String, String> =
        buscar(context, lugares.map { Pedida(TipoTramo.LUMINARIA.name, null, it, "", null) }).entries.associate { (p, orden) -> p.lugar.orEmpty() to orden }
}
