package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaWorker
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.Trabajador
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.reportes.ReportesRepository
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Lo gastado por un camión, las aprobaciones y las solicitudes de descargo. Igual que `datos/descargo.ts` en la web. */
object Descargos {
    private const val DIA = 86_400_000L
    const val VENTANA_MS = 90 * DIA
    private val base get() = FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS)

    private fun <T> observar(q: () -> Query, leer: (DataSnapshot) -> T?): Flow<List<T>> = callbackFlow {
        val consulta = q()
        val oyente = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { trySend(s.children.mapNotNull(leer)) }
            override fun onCancelled(e: DatabaseError) { trySend(emptyList()) }
        }
        consulta.addValueEventListener(oyente)
        awaitClose { consulta.removeEventListener(oyente) }
    }

    private fun DataSnapshot.t(k: String) = child(k).value?.toString().orEmpty()
    private fun DataSnapshot.n(k: String) = (child(k).value as? Number)?.toLong() ?: 0L
    private fun DataSnapshot.materiales() = child("materiales").children.map { MaterialEntrega(it.t("codigo"), it.t("descripcion").ifBlank { it.t("codigo") }, (it.child("cantidad").value as? Number)?.toDouble() ?: 0.0) }

    fun firmas(cuadrilla: String): Flow<List<FirmaDeGasto>> = observar({ base.getReference("gastos").child(cuadrilla) }) { s ->
        val estado = EstadoGasto.entries.firstOrNull { it.name == s.t("estado") }
        if (estado == null) null else FirmaDeGasto(s.key.orEmpty(), estado, s.t("uid"), s.t("nombre"), s.t("referencia"), s.n("en"), s.materiales(), s.t("nota"),
            s.n("cuando").takeIf { it > 0 }?.let { LaborGastada(s.t("lugar"), it, s.t("orden")) })
    }

    fun solicitudes(cuadrilla: String): Flow<List<Descargo>> =
        observar({ base.getReference("descargos").child(cuadrilla).orderByChild("updatedAt").startAt((System.currentTimeMillis() - VENTANA_MS - 30 * DIA).toDouble()) }) { s ->
            val estado = EstadoDescargo.entries.firstOrNull { it.name == s.t("estado") }
            if (estado == null) null else Descargo(
                s.key.orEmpty(), s.t("placa"), estado,
                s.child("gastos").children.map { g -> GastoDeTrabajo(g.key.orEmpty(), TipoTramo.entries.firstOrNull { it.name == g.t("tipo") } ?: TipoTramo.LABOR, g.t("referencia"), g.t("lugar"), g.n("cuando"), g.materiales(), g.t("orden")) },
                s.t("uid"), s.t("nombre"), s.n("creada"), s.n("updatedAt"), s.t("reserva"), s.t("migo"), s.t("nota"), s.t("respondioNombre")
            )
        }

    /** Todo lo que gastó un camión en los últimos tres meses. Sale del teléfono. */
    suspend fun gastado(context: Context, v: VehiculoEntity): List<GastoDeTrabajo> = withContext(Dispatchers.IO) {
        val db = AppDatabase.getInstance(context)
        val dao = db.jornadaDao()
        val hasta = System.currentTimeMillis() + DIA
        val desde = hasta - DIA - VENTANA_MS
        val placa = v.placaRaw.ifBlank { v.placa.toString() }
        val nombres = db.materialDao().observarMaterialesSnapshot().associate { it.codigo to it.descripcion }
        fun suya(otra: String?) = VehiculoPlacaUtils.mismaPlaca(otra, placa)
        buildList {
            fun agregar(trabajo: String, tipo: TipoTramo, cuando: Long?, referencia: String, lugar: String?, json: String?) {
                val m = ReglasDescargo.juntar(ReportesRepository.leerMateriales(json, nombres).map { MaterialEntrega(it.codigo, it.nombre, it.cantidad) })
                if (m.isNotEmpty() && cuando != null) add(GastoDeTrabajo(trabajo, tipo, referencia, lugar.orEmpty(), cuando, m))
            }
            dao.averiasConMaterial(desde, hasta).filter { it.estado.equals("Resuelta", true) && suya(it.vehiculoAsignado) }
                .forEach { agregar(JornadaRepository.idTramo("AV", it.caseId), TipoTramo.AVERIA, it.atencionHoraInicioMillis, Formatos.arandaCorto(it.numeroIce?.ifBlank { null } ?: it.caseId, it.nombreAgencia ?: it.agencia), it.localizacion ?: it.direccion, it.materialesDetalleJson) }
            dao.luminariasConMaterial(desde, hasta).filter { it.vehiculoId == v.id }
                .forEach { agregar("LU_${it.id}", TipoTramo.LUMINARIA, it.horaInicio ?: it.fechaReparacion, it.localizacion, it.localizacion, it.materialesJson) }
            dao.programacionesConMaterial(desde, hasta).filter { suya(it.placa) }
                .forEach { agregar(JornadaRepository.idTramo("PR", it.programacionId), TipoTramo.PROGRAMACION, it.fechaInicioAtencion, it.actividad, it.localizacion, it.materialesJson) }
            dao.colaboracionesHechas(Entregas.cuadrilla(placa), desde, hasta)
                .forEach { agregar("CO_${it.id}", TipoTramo.COLABORACION, it.respInicio, it.titulo.ifBlank { it.referencia }, it.lugar, it.respMaterialesJson) }
        }
    }

    // ─── Material de otro camión ──

    /**
     * Pide la aprobación del otro camión. Se anota en el teléfono y sube con la planilla, también sin señal.
     * La jefatura corrige casos de otros y no necesita pedirla.
     */
    fun avisarGasto(context: Context, yo: Trabajador, trabajo: String, referencia: String, antes: Pair<String?, List<MaterialEntrega>>, ahora: Pair<String?, List<MaterialEntrega>>) {
        if (yo.esSupervisor) return
        val cambios = ReglasDescargo.alGuardar(Entregas.cuadrilla(yo.placa), Entregas.cuadrilla(antes.first) to antes.second, Entregas.cuadrilla(ahora.first) to ahora.second)
        if (cambios.isEmpty()) return
        val guardados = guardados(context).edit()
        cambios.forEach { (cuadrilla, cambio) ->
            val nodo = JSONObject().put("uid", yo.uid).put("nombre", yo.nombre.take(120)).put("referencia", referencia.take(80).ifBlank { "Sin número" }).put("estado", cambio.first.name).put("en", System.currentTimeMillis())
                .put("materiales", JSONArray(cambio.second.map { JSONObject().put("codigo", it.codigo).put("descripcion", it.descripcion).put("cantidad", it.cantidad) }))
            guardados.putString("$cuadrilla/$trabajo", nodo.toString())
        }
        guardados.apply()
        JornadaWorker.ahora(context)
    }

    /** Anota el material de una labor. Sube igual que lo demás, también sin señal. */
    fun avisarLabor(context: Context, yo: Trabajador, t: TramoEntity, placa: String, materiales: List<MaterialUso>) {
        val m = ReglasDescargo.juntar(materiales.map { MaterialEntrega(it.codigo, it.descripcion.ifBlank { it.codigo }, it.cantidad.toDouble()) })
        val nodo = JSONObject().put("uid", yo.uid).put("nombre", yo.nombre.take(120)).put("referencia", t.labor.take(80).ifBlank { "Labor" }).put("estado", EstadoGasto.RETIRADO.name).put("en", System.currentTimeMillis())
            .put("cuando", t.inicio).put("lugar", t.lugar.orEmpty().take(120)).put("orden", t.ordenSap.orEmpty())
            .put("materiales", JSONArray(m.map { JSONObject().put("codigo", it.codigo).put("descripcion", it.descripcion).put("cantidad", it.cantidad) }))
        guardados(context).edit().putString("${Entregas.cuadrilla(placa)}/${t.id}", nodo.toString()).apply()
    }

    private fun guardados(context: Context) = context.applicationContext.getSharedPreferences("gastos_por_avisar", Context.MODE_PRIVATE)

    /** Sube lo anotado por esta persona. Lo llama la sincronización de planillas. */
    suspend fun subirPendientes(context: Context, uid: String) {
        val caja = guardados(context)
        caja.all.forEach { (ruta, texto) ->
            val o = JSONObject(texto as? String ?: return@forEach)
            if (o.optString("uid") != uid) return@forEach
            val m = o.getJSONArray("materiales")
            val nodo = (listOf("uid", "nombre", "referencia", "estado", "en") + listOf("cuando", "lugar", "orden").filter(o::has)).associateWith { o.get(it) } +
                ("materiales" to (0 until m.length()).map { i -> m.getJSONObject(i).let { x -> mapOf("codigo" to x.getString("codigo"), "descripcion" to x.getString("descripcion"), "cantidad" to x.getDouble("cantidad")) } })
            base.getReference("gastos").child(ruta).setValue(nodo).awaitRtdb()
            // Si mientras subía se guardó otro cambio, ese se queda para la próxima.
            if (caja.getString(ruta, null) == texto) caja.edit().remove(ruta).apply()
        }
    }

    // ─── Lo que decide el servidor ──

    private suspend fun llamar(placa: String, vararg datos: Pair<String, Any?>) = Entregas.llamar("descargarMaterial", mapOf("cuadrilla" to Entregas.cuadrilla(placa), "placa" to placa) + datos)
    suspend fun responder(placa: String, f: FirmaDeGasto, aprobar: Boolean, nota: String = "") = llamar(placa, "accion" to if (aprobar) "APROBAR" else "RECHAZAR", "trabajo" to f.trabajo, "en" to f.en, "nota" to nota)

    /** [id]: el mismo al reintentar, para no pedirlo dos veces. */
    suspend fun solicitar(placa: String, id: String, gastos: List<GastoDeTrabajo>) = llamar(placa, "accion" to "SOLICITAR", "id" to id, "gastos" to gastos.map { g ->
        mapOf("trabajo" to g.trabajo, "tipo" to g.tipo.name, "referencia" to g.referencia, "lugar" to g.lugar, "cuando" to g.cuando, "orden" to g.orden, "materiales" to g.materiales.map { mapOf("codigo" to it.codigo, "descripcion" to it.descripcion, "cantidad" to it.cantidad) })
    })
    suspend fun descargar(placa: String, id: String, reserva: String, migo: String) = llamar(placa, "accion" to "DESCARGAR", "id" to id, "reserva" to reserva, "migo" to migo)
    suspend fun anular(placa: String, id: String, nota: String) = llamar(placa, "accion" to "ANULAR", "id" to id, "nota" to nota)

    /** La orden SAP de cada avería, por su consecutivo de Aranda. */
    suspend fun ordenes(subregion: String, l: List<GastoDeTrabajo>): Map<String, String> = coroutineScope {
        if (subregion.isBlank()) return@coroutineScope emptyMap()
        val nodo = base.getReference("ordenesAveria").child(subregion)
        l.mapNotNull { g -> ReglasDescargo.casoSap(g)?.let { g.trabajo to it } }.map { (trabajo, caso) ->
            async { trabajo to try { nodo.child(caso).get().awaitRtdb(10_000L).value?.toString().orEmpty() } catch (e: CancellationException) { throw e } catch (_: Exception) { "" } }
        }.awaitAll().filter { it.second.isNotEmpty() }.toMap()
    }
}
