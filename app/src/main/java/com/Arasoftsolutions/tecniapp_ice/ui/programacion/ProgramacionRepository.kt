package com.Arasoftsolutions.tecniapp_ice.ui.programacion

import androidx.room.withTransaction
import android.util.Log
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.CancellationException
import com.google.firebase.database.DatabaseReference
import com.Arasoftsolutions.tecniapp_ice.session.Rechazos
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionFotoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.tasks.await
import java.util.UUID

class ProgramacionRepository(private val db: AppDatabase) {

    private val dao get() = db.programacionDao()
    private val firebaseRef = FirebaseDatabase
        .getInstance("https://tecniapp-ice-programacion.firebaseio.com/")
        .reference
        .child("programaciones")

    /**
     * Las claves de RTDB no pueden contener '.', '#', '$', '[', ']' ni '/'; las
     * subregiones reales sí ("S.GUAPILES"). Sanea todo segmento de ruta derivado de
     * datos (mismo reemplazo que usa TecniAppMessagingService para tokens FCM).
     * Solo afecta la ruta remota: Room y el payload conservan el valor original.
     */
    private fun clavePath(raw: String): String =
        raw.trim().replace(Regex("[.#$\\[\\]/]"), "_")

    // ─── Consultas ────────────────────────────────────────────────────────────

    fun observeOrdenesSupervisor(agenciaTag: String): Flow<List<ProgramacionEntity>> =
        dao.observeOrdenesSupervisor(agenciaTag)

    fun observeOrdenesPendientesTecnico(agenciaTag: String, vehiculo: String): Flow<List<ProgramacionEntity>> =
        dao.observeOrdenesPendientesTecnico(agenciaTag, vehiculo)

    fun observeOrdenesAtendidasPorTecnico(agenciaTag: String, uid: String): Flow<List<ProgramacionEntity>> =
        dao.observeOrdenesAtendidasPorTecnico(agenciaTag, uid)

    fun observeTodasOrdenesTecnico(agenciaTag: String, vehiculo: String, uid: String): Flow<List<ProgramacionEntity>> =
        dao.observeTodasOrdenesTecnico(agenciaTag, vehiculo, uid)

    suspend fun observeTieneFotos(programacionId: String): Boolean =
        dao.observeTieneFotos(programacionId).firstOrNull() ?: false

    suspend fun getById(id: String): ProgramacionEntity? = dao.getById(id)

    // ─── Crear orden (supervisor) ─────────────────────────────────────────────

    /**
     * Se guarda aquí y se sube con el mismo id tantas veces como haga falta. Antes, sin señal, se
     * informaba un error aunque el envío seguía en cola: al reintentar la orden quedaba duplicada.
     */
    suspend fun crearOrden(input: ProgramacionEntity, fotosAsignacion: List<String>): Result<Unit> = try {
        val orden = input.copy(syncState = "PENDING")
        dao.upsert(orden)
        if (fotosAsignacion.isNotEmpty()) {
            dao.upsertFotos(fotosAsignacion.map {
                ProgramacionFotoEntity(UUID.randomUUID().toString(), input.programacionId, it, FOTO_TIPO_ASIGNACION)
            })
        }
        if (subir(orden) == Subida.RECHAZADA) {
            dao.borrar(orden.programacionId)
            error(SIN_PERMISO)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // Método heredado — compatibilidad
    suspend fun crearProgramacion(input: ProgramacionEntity, fotosAsignacion: List<String>) {
        crearOrden(input, fotosAsignacion).getOrThrow()
    }

    // ─── Cambios de estado ────────────────────────────────────────────────────

    /** Las órdenes viven en `programaciones/{subregión}/{vehículo}/{id}`. */
    private fun ordenRef(orden: ProgramacionEntity): DatabaseReference =
        firebaseRef.child(clavePath(orden.subregion)).child(clavePath(orden.vehiculoId)).child(orden.programacionId)

    /**
     * Aplica un cambio en Room (queda `PENDING`) e intenta subirlo. Sin conexión el cambio se
     * conserva y lo sube [subirPendientes]; no es un error para quien usa la app.
     */
    private suspend fun cambiar(id: String, aplicar: suspend (ahora: Long) -> Unit): Result<Unit> = try {
        val antes = dao.getById(id) ?: error("No se encontró la orden.")
        val ahora = maxOf(System.currentTimeMillis(), antes.updatedAt + 1)
        aplicar(ahora)
        val orden = dao.getById(id)
        // Las consultas exigen un estado previo válido; si no se cumple no modifican nada.
        if (orden == null || orden.updatedAt != ahora) error("La orden ya cambió. Actualiza la lista e inténtalo de nuevo.")
        if (subir(orden) == Subida.RECHAZADA) {
            dao.upsert(antes)
            error(SIN_PERMISO)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private enum class Subida { HECHA, EN_ESPERA, RECHAZADA }

    /** Sin señal queda en espera; un rechazo del servidor no se arregla esperando y hay que decirlo. */
    private suspend fun subir(orden: ProgramacionEntity): Subida = try {
        // Con los permisos de antes el servidor la rechaza: se renueva la sesión y, si sigue igual, se avisa.
        Rechazos.subir("orden ${orden.programacionId}, ${orden.updatedAt}") { ordenRef(orden).updateChildren(orden.camposParaSubir()).awaitRtdb(8_000L) }
        dao.marcarSubida(orden.programacionId, orden.updatedAt)
        Subida.HECHA
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Orden ${orden.programacionId} pendiente de subir: ${e.message}")
        if (Rechazos.es(e)) Subida.RECHAZADA else Subida.EN_ESPERA
    }

    /** Sube los cambios hechos sin conexión. Una orden rechazada no detiene a las demás. */
    suspend fun subirPendientes() {
        for (orden in dao.getPendingSync()) if (subir(orden) == Subida.EN_ESPERA) return
    }

    suspend fun iniciarAtencion(id: String, uid: String, nombre: String): Result<Unit> =
        cambiar(id) { dao.iniciarAtencion(id, uid, nombre, it) }

    suspend fun finalizarAtencion(
        id: String,
        uid: String,
        descripcion: String,
        fotosAtencion: List<String>,
        tecnicosParticipantes: List<TecnicoParticipante>,
        gastoMateriales: Boolean,
        materiales: List<MaterialGastado>
    ): Result<Unit> {
        if (descripcion.isBlank()) return Result.failure(IllegalArgumentException("La descripción de atención es obligatoria."))
        if (gastoMateriales && materiales.isEmpty()) {
            return Result.failure(IllegalArgumentException("Debe agregar al menos un material."))
        }
        // JSONObject escapa comillas y saltos de línea; armarlo a mano producía JSON inválido con
        // materiales como `Tubo 1/2"`.
        val fotosJson = fotosAtencion.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() }
        val tecnicosJson = tecnicosParticipantes.takeIf { it.isNotEmpty() }?.let { lista ->
            JSONArray(lista.map { JSONObject().put("uid", it.uid).put("nombre", it.nombre) }).toString()
        }
        val materialesJson = materiales.takeIf { gastoMateriales }?.let { lista ->
            JSONArray(
                lista.map {
                    JSONObject().put("codigo", it.codigo).put("nombre", it.nombre)
                        .put("cantidad", it.cantidad).put("unidad", it.unidad)
                }
            ).toString()
        }
        return cambiar(id) {
            dao.finalizarAtencion(id, uid, descripcion, fotosJson, tecnicosJson, gastoMateriales, materialesJson, it)
        }
    }

    suspend fun reabrirOrden(id: String, uid: String, motivo: String?): Result<Unit> =
        cambiar(id) { dao.reabrirOrden(id, uid, motivo, it) }

    suspend fun cancelarOrden(id: String, uid: String, motivo: String?): Result<Unit> =
        cambiar(id) { dao.cancelarOrden(id, uid, motivo, it) }

    suspend fun eliminarOrden(id: String, uid: String, motivo: String?): Result<Unit> =
        cambiar(id) { dao.eliminarLogico(id, uid, motivo, it) }

    suspend fun restaurarOrden(id: String): Result<Unit> =
        cambiar(id) { dao.restaurarOrden(id, it) }

    // ─── Sync ─────────────────────────────────────────────────────────────────

    suspend fun syncScoped(subregion: String, vehiculoId: String?) {
        if (subregion.isBlank()) return
        subirPendientes()
        val root = if (vehiculoId.isNullOrBlank()) firebaseRef.child(clavePath(subregion))
        else firebaseRef.child(clavePath(subregion)).child(clavePath(vehiculoId))

        val snap = root.get().await()
        val items = mutableListOf<ProgramacionEntity>()
        val fotos = mutableListOf<ProgramacionFotoEntity>()

        val vehiculoNodes = if (vehiculoId.isNullOrBlank()) snap.children else listOf(snap)
        vehiculoNodes.forEach { vehiculoNode ->
            vehiculoNode.children.forEach { node ->
                val parsed = runCatching { node.toProgramacionEntity(subregion) }
                    .onFailure { Log.w(TAG, "Orden ${node.key} con formato inválido, se omite", it) }
                    .getOrNull()
                if (parsed != null) {
                    items += parsed
                    val fotosAsignacion = node.child("fotosAsignacion").children.mapNotNull { it.getValue(String::class.java) }
                    val fotosCierre = node.child("fotosCierre").children.mapNotNull { it.getValue(String::class.java) }
                    fotos += fotosAsignacion.map { url ->
                        ProgramacionFotoEntity(UUID.randomUUID().toString(), parsed.programacionId, url, FOTO_TIPO_ASIGNACION)
                    }
                    fotos += fotosCierre.map { url ->
                        ProgramacionFotoEntity(UUID.randomUUID().toString(), parsed.programacionId, url, FOTO_TIPO_CIERRE)
                    }
                }
            }
        }

        db.withTransaction {
            // Lo editado aquí y aún sin subir es más reciente que lo descargado.
            val pendientes = dao.getPendingSync().mapTo(HashSet()) { it.programacionId }
            val aplicables = items.filter { it.programacionId !in pendientes }
            if (aplicables.isNotEmpty()) dao.upsertProgramaciones(aplicables)
            fotos.groupBy { it.programacionId }.forEach { (id, lista) -> dao.replaceFotos(id, lista) }
        }
    }

    // Método heredado — compatibilidad
    suspend fun actualizarEstado(
        programacionId: String,
        subregion: String,
        vehiculoId: String,
        nuevoEstado: String,
        observaciones: String?,
        fotosCierre: List<String>
    ): Result<Unit> {
        val current = dao.getById(programacionId)
            ?: return Result.failure(IllegalStateException("No encontrada"))
        if (!transicionValidaLegacy(current.estado, nuevoEstado)) {
            return Result.failure(IllegalArgumentException("Transición inválida"))
        }
        val now = System.currentTimeMillis()
        val updated = current.copy(
            estado = nuevoEstado,
            observaciones = observaciones?.trim().takeIf { !it.isNullOrEmpty() } ?: current.observaciones,
            fechaEjecucion = if (nuevoEstado == ESTADO_ATENDIDA) now else current.fechaEjecucion,
            updatedAt = now
        )
        dao.upsertProgramaciones(listOf(updated))
        if (fotosCierre.isNotEmpty()) {
            dao.upsertFotos(fotosCierre.map {
                ProgramacionFotoEntity(UUID.randomUUID().toString(), programacionId, it, FOTO_TIPO_CIERRE)
            })
        }
        val remote = firebaseRef.child(clavePath(subregion)).child(clavePath(vehiculoId)).child(programacionId)
        val fbUpdates = mutableMapOf<String, Any>("estado" to nuevoEstado, "updatedAt" to now)
        updated.observaciones?.let { fbUpdates["observaciones"] = it }
        updated.fechaEjecucion?.let { fbUpdates["fechaEjecucion"] = it }
        remote.updateChildren(fbUpdates).awaitRtdb()
        if (fotosCierre.isNotEmpty()) remote.child("fotosCierre").setValue(fotosCierre).awaitRtdb()
        return Result.success(Unit)
    }

    private fun transicionValidaLegacy(actual: String, nuevo: String): Boolean = when (actual) {
        ESTADO_PENDIENTE -> nuevo == ESTADO_EN_ATENCION
        ESTADO_EN_ATENCION -> nuevo == ESTADO_ATENDIDA
        ESTADO_ATENDIDA -> nuevo == ESTADO_REABIERTA
        ESTADO_REABIERTA -> nuevo in listOf(ESTADO_EN_ATENCION, ESTADO_ATENDIDA)
        else -> false
    }

    companion object {
        private const val TAG = "ProgramacionRepo"
        private const val SIN_PERMISO = "El servidor no permitió guardar la orden. Avísale a administración."
        const val ESTADO_PENDIENTE = "PENDIENTE"
        const val ESTADO_EN_ATENCION = "EN_ATENCION"
        const val ESTADO_ATENDIDA = "ATENDIDA"
        const val ESTADO_REABIERTA = "REABIERTA"
        const val ESTADO_CANCELADA = "CANCELADA"
        const val ESTADO_ELIMINADA = "ELIMINADA"

        const val FOTO_TIPO_ASIGNACION = "ASIGNACION"
        const val FOTO_TIPO_CIERRE = "CIERRE"
    }
}

data class TecnicoParticipante(val uid: String, val nombre: String)
data class MaterialGastado(val codigo: String, val nombre: String, val cantidad: Int, val unidad: String)

private fun com.google.firebase.database.DataSnapshot.toProgramacionEntity(subregion: String): ProgramacionEntity? {
    val programacionId = child("programacionId").getValue(String::class.java) ?: key ?: return null
    val vehiculoId = child("vehiculoId").getValue(String::class.java) ?: return null
    val rawEstado = child("estado").getValue(String::class.java) ?: ProgramacionRepository.ESTADO_PENDIENTE
    val estado = when (rawEstado) {
        "EN_PROCESO" -> ProgramacionRepository.ESTADO_EN_ATENCION
        "EJECUTADA" -> ProgramacionRepository.ESTADO_ATENDIDA
        else -> rawEstado
    }

    return ProgramacionEntity(
        programacionId = programacionId,
        vehiculoId = vehiculoId,
        placa = child("placa").getValue(String::class.java) ?: "",
        localizacion = child("localizacion").getValue(String::class.java) ?: "",
        circuito = child("circuito").getValue(String::class.java) ?: "",
        cuenta = child("cuenta").getValue(String::class.java) ?: "",
        actividad = child("actividad").getValue(String::class.java) ?: "",
        descripcion = child("descripcion").getValue(String::class.java),
        lat = child("lat").getValue(Double::class.java),
        lng = child("lng").getValue(Double::class.java),
        estado = estado,
        observaciones = child("observaciones").getValue(String::class.java),
        fechaAsignacion = child("fechaAsignacion").getValue(Long::class.java) ?: System.currentTimeMillis(),
        fechaEjecucion = child("fechaEjecucion").getValue(Long::class.java),
        supervisorId = child("supervisorId").getValue(String::class.java) ?: "",
        tecnicoId = child("tecnicoId").getValue(String::class.java) ?: "",
        subregion = child("subregion").getValue(String::class.java) ?: subregion,
        updatedAt = child("updatedAt").getValue(Long::class.java) ?: System.currentTimeMillis(),
        // Nuevos campos
        localizacionOriginal = child("localizacionOriginal").getValue(String::class.java),
        localizacionNormalizada = child("localizacionNormalizada").getValue(String::class.java) ?: "",
        agenciaTag = child("agenciaTag").getValue(String::class.java) ?: subregion,
        cuadrillaAsignada = child("cuadrillaAsignada").getValue(String::class.java),
        supervisorNombre = child("supervisorNombre").getValue(String::class.java),
        fotosSupervisorJson = child("fotosSupervisorJson").getValue(String::class.java),
        tecnicoPrincipalUid = child("tecnicoPrincipalUid").getValue(String::class.java),
        tecnicoPrincipalNombre = child("tecnicoPrincipalNombre").getValue(String::class.java),
        tecnicosAtendieronJson = child("tecnicosAtendieronJson").getValue(String::class.java),
        descripcionAtencion = child("descripcionAtencion").getValue(String::class.java),
        fotosAtencionJson = child("fotosAtencionJson").getValue(String::class.java),
        gastoMateriales = child("gastoMateriales").getValue(Boolean::class.java) ?: false,
        materialesJson = child("materialesJson").getValue(String::class.java),
        fechaInicioAtencion = child("fechaInicioAtencion").getValue(Long::class.java),
        fechaFinalizacion = child("fechaFinalizacion").getValue(Long::class.java),
        reabierta = child("reabierta").getValue(Boolean::class.java) ?: false,
        fechaReapertura = child("fechaReapertura").getValue(Long::class.java),
        reabiertaPorUid = child("reabiertaPorUid").getValue(String::class.java),
        motivoReapertura = child("motivoReapertura").getValue(String::class.java),
        canceladaPorUid = child("canceladaPorUid").getValue(String::class.java),
        fechaCancelacion = child("fechaCancelacion").getValue(Long::class.java),
        motivoCancelacion = child("motivoCancelacion").getValue(String::class.java),
        eliminada = child("eliminada").getValue(Boolean::class.java) ?: false,
        eliminadaPorUid = child("eliminadaPorUid").getValue(String::class.java),
        fechaEliminacion = child("fechaEliminacion").getValue(Long::class.java),
        motivoEliminacion = child("motivoEliminacion").getValue(String::class.java),
        syncState = "SYNCED"
    )
}

/** Solo valores presentes: un `null` en `updateChildren` borraría el dato de otra persona. */
private fun ProgramacionEntity.camposParaSubir(): Map<String, Any> = buildMap {
    put("programacionId", programacionId)
    put("vehiculoId", vehiculoId)
    put("placa", placa)
    put("localizacion", localizacion)
    put("localizacionNormalizada", localizacionNormalizada)
    put("circuito", circuito)
    put("cuenta", cuenta)
    put("actividad", actividad)
    put("fechaAsignacion", fechaAsignacion)
    put("supervisorId", supervisorId)
    put("tecnicoId", tecnicoId)
    put("subregion", subregion)
    put("agenciaTag", agenciaTag)
    put("estado", estado)
    put("eliminada", eliminada)
    put("reabierta", reabierta)
    put("gastoMateriales", gastoMateriales)
    put("updatedAt", updatedAt)
    fun opcional(clave: String, valor: Any?) { if (valor != null) put(clave, valor) }
    opcional("localizacionOriginal", localizacionOriginal)
    opcional("descripcion", descripcion)
    opcional("lat", lat)
    opcional("lng", lng)
    opcional("observaciones", observaciones)
    opcional("fechaEjecucion", fechaEjecucion)
    opcional("supervisorNombre", supervisorNombre)
    opcional("cuadrillaAsignada", cuadrillaAsignada)
    opcional("fotosSupervisorJson", fotosSupervisorJson)
    opcional("tecnicoPrincipalUid", tecnicoPrincipalUid)
    opcional("tecnicoPrincipalNombre", tecnicoPrincipalNombre)
    opcional("fechaInicioAtencion", fechaInicioAtencion)
    opcional("descripcionAtencion", descripcionAtencion)
    opcional("fotosAtencionJson", fotosAtencionJson)
    opcional("tecnicosAtendieronJson", tecnicosAtendieronJson)
    opcional("materialesJson", materialesJson)
    opcional("fechaFinalizacion", fechaFinalizacion)
    opcional("reabiertaPorUid", reabiertaPorUid)
    opcional("motivoReapertura", motivoReapertura)
    opcional("fechaReapertura", fechaReapertura)
    opcional("canceladaPorUid", canceladaPorUid)
    opcional("motivoCancelacion", motivoCancelacion)
    opcional("fechaCancelacion", fechaCancelacion)
    opcional("eliminadaPorUid", eliminadaPorUid)
    opcional("motivoEliminacion", motivoEliminacion)
    opcional("fechaEliminacion", fechaEliminacion)
}
