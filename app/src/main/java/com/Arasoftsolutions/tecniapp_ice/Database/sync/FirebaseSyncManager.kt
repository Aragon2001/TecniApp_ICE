package com.Arasoftsolutions.tecniapp_ice.Database.sync

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.entities.*
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.android.gms.tasks.Task
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.google.firebase.database.ChildEventListener
import kotlinx.coroutines.tasks.await
import com.google.firebase.database.DataSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.Normalizer
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Acceso centralizado a Realtime Database en *varios* proyectos.
 *
 * Endpoints:
 * - Usuarios / verificationCodes: https://tecniapp-ice-user.firebaseio.com/
 * - Agencias / Subregiones / Vehículos: https://tecniapp-ice-datosgenerales.firebaseio.com/
 * - Localizaciones / pueblos: https://tecniapp-ice.firebaseio.com/
 * - Medidores: https://tecniapp-ice-default-rtdb.firebaseio.com/
 */
class FirebaseSyncManager(@Suppress("UNUSED_PARAMETER") context: Context) {

    private val dbUsers: DatabaseReference by lazy {
        database("https://tecniapp-ice-user.firebaseio.com")
    }

    private val dbDatosGenerales: DatabaseReference by lazy {
        database( "https://tecniapp-ice-datosgenerales.firebaseio.com")
    }

    private val dbLocal: DatabaseReference by lazy {
        database("https://tecniapp-ice.firebaseio.com")
    }

    private val dbMedidores: DatabaseReference by lazy {
        database("https://tecniapp-ice-default-rtdb.firebaseio.com")
    }

    private val dbTecnicos: DatabaseReference by lazy {
        database("https://tecniapp-ice-personal.firebaseio.com/")
    }

    private val dbMaterialesIce: DatabaseReference by lazy {
        database("https://tecniapp-ice-materiales.firebaseio.com/")
    }

    private val dbInventario: DatabaseReference by lazy {
        database("https://tecniapp-ice-inventario.firebaseio.com/")
    }

    private val dbLuminarias: DatabaseReference by lazy {
        database("https://tecniapp-ice-luminarias.firebaseio.com/")
    }

    private val subregionNombreCache = ConcurrentHashMap<String, String>()
    @Volatile
    private var campoPuebloDetectado: String? = null
    private val localizacionesFallbackWarnThreshold = 10_000

    private fun database(url: String): DatabaseReference {
        return runCatching { FirebaseDatabase.getInstance(url).reference }
            .getOrElse { throwable ->
                SyncLog.e(TAG, "Error inicializando FirebaseDatabase", throwable)
                throw IllegalStateException("No se pudo inicializar la base de datos en $url", throwable)
            }

    }

    private suspend fun resolveDatosGeneralesNode(vararg candidates: String): String =
        RtdbNodeResolver.hijo(dbDatosGenerales, *candidates).key ?: candidates.first()

    // --- USUARIOS ---
    suspend fun obtenerUsuario(uid: String): UserEntity? {
        val snap = dbUsers.child("usuarios").child(uid).get().await()
        return snap.toUserEntity()
    }

    suspend fun upsertUsuarioConEmail(uid: String, email: String, otrosCampos: Map<String, Any?> = emptyMap()) {
        val emailLower = email.trim().lowercase()
        val base = mapOf(
            "uid" to uid,
            "email" to email,
            "email_lower" to emailLower
        )
        val payload = base + otrosCampos
        dbUsers.child("usuarios").child(uid).updateChildren(payload).awaitRtdb()
    }

    suspend fun buscarUsuarioPorEmail(email: String): UserEntity? {
        val emailLower = email.trim().lowercase()
        val snap = dbUsers.child("usuarios")
            .orderByChild("email_lower")
            .equalTo(emailLower)
            .limitToFirst(1)
            .get()
            .await()

        val first = snap.children.firstOrNull() ?: return null
        return first.toUserEntity()
    }

    suspend fun buscarUsuarioPorCedula(cedula: String): UserEntity? {
        val cedulaTrim = cedula.trim()
        if (cedulaTrim.isEmpty()) return null
        val snap = dbUsers.child("usuarios")
            .orderByChild("cedula")
            .equalTo(cedulaTrim)
            .limitToFirst(1)
            .get()
            .await()

        val first = snap.children.firstOrNull() ?: return null
        return first.toUserEntity()
    }

    suspend fun actualizarUsuarioAdmin(user: UserEntity) {
        val uid = user.uid.trim()
        require(uid.isNotEmpty()) { "UID vacío" }
        val email = user.email?.trim()?.takeIf { it.isNotEmpty() }
        val payload = buildMap<String, Any?> {
            put("uid", uid)
            if (email != null) {
                put("email", email)
                put("email_lower", email.lowercase())
            }
            user.nombre?.let { put("nombre", it) }
            user.apellidos?.let { put("apellidos", it) }
            user.primerApellido?.let { put("primer_apellido", it) }
            user.segundoApellido?.let { put("segundo_apellido", it) }
            user.cedula?.let { put("cedula", it) }
            user.region?.let { put("region", it) }
            user.regionNombre?.let { put("region_nombre", it) }
            user.subregion?.let { put("subregion", it) }
            user.subregionNombre?.let { put("subregion_nombre", it) }
            user.agenciaId?.let { put("agencia_id", it) }
            user.agencia?.let { put("agencia", it) }
            user.placaVehiculo?.let { put("placaVehiculo", it) }
            user.telefono?.let { put("telefono", it) }
            user.rol?.let { put("rol", it) }
        }
        dbUsers.child("usuarios").child(uid).updateChildren(payload).awaitRtdb()
    }

    // --- DATOS GENERALES (Regiones / Agencias / Subregiones / Vehículos) ---
    suspend fun obtenerRegiones(): List<RegionEntity> {
        val snap = dbDatosGenerales.child("regiones").get().await()
        return snap.children.mapNotNull { child ->
            val id = child.stringChild("id") ?: child.key ?: return@mapNotNull null
            val nombre = child.stringChild("nombre") ?: return@mapNotNull null
            val trimmedId = id.trim()
            if (trimmedId.isEmpty()) return@mapNotNull null
            RegionEntity(id = trimmedId, nombre = nombre.trim())
        }
    }

    suspend fun obtenerAgencias(subregionId: String? = null): List<AgenciaEntity> {
        val nodeName = resolveDatosGeneralesNode("agencias", "Agencias")
        val snap = dbDatosGenerales.child(nodeName).get().await()
        val filtroSubregion = subregionId?.trim()?.takeIf { it.isNotEmpty() }
        val regionPorSubregion = if (filtroSubregion != null) {
            runCatching {
                obtenerSubregiones().associate { it.id.lowercase(Locale.getDefault()) to it.regionId }
            }.getOrDefault(emptyMap())
        } else emptyMap()
        return snap.children.mapNotNull { child ->
            val id = child.stringChild("id") ?: child.key
            val nombre = child.stringChild("nombre") ?: return@mapNotNull null
            val regionId = child.stringChild("region_id")
                ?: child.stringChild("regionId")
                ?: child.stringChild("region")
            val subregion = child.stringChild("subregion")
                ?: child.stringChild("subregion_id")
                ?: child.stringChild("subregionId")
            val entityId = (id ?: nombre).trim()
            if (entityId.isEmpty()) return@mapNotNull null
            AgenciaEntity(
                id = entityId,
                nombre = nombre.trim(),
                regionId = regionId?.trim(),
                subregion = subregion?.trim()
            )
        }.filter { agency ->
            if (filtroSubregion == null) {
                true
            } else {
                val regionOfSub = regionPorSubregion[filtroSubregion.lowercase(Locale.getDefault())]
                regionOfSub != null && agency.regionId?.equals(regionOfSub, ignoreCase = true) == true
            }
        }
    }

    suspend fun obtenerAgenciasPorSubregion(subregionId: String): List<AgenciaEntity> {
        val filtro = subregionId.trim().takeIf { it.isNotEmpty() } ?: return emptyList()
        val nodeName = resolveDatosGeneralesNode("agencias", "Agencias")
        val startedAt = System.currentTimeMillis()
        return try {
            SyncLog.i(TAG, "[SYNC_FETCH][datos_generales/$nodeName] query=orderByChild(subregion).equalTo($filtro) start")
            val snap = dbDatosGenerales.child(nodeName)
                .orderByChild("subregion")
                .equalTo(filtro)
                .get()
                .await()
            val result = if (!snap.exists()) {
                emptyList()
            } else {
                snap.children.mapNotNull { child ->
                    val id = child.stringChild("id") ?: child.key
                    val nombre = child.stringChild("nombre") ?: return@mapNotNull null
                    val regionId = child.stringChild("region_id")
                        ?: child.stringChild("regionId")
                        ?: child.stringChild("region")
                    val subregion = child.stringChild("subregion")
                        ?: child.stringChild("subregion_id")
                        ?: child.stringChild("subregionId")
                    val entityId = (id ?: nombre).trim()
                    if (entityId.isEmpty()) return@mapNotNull null
                    AgenciaEntity(
                        id = entityId,
                        nombre = nombre.trim(),
                        regionId = regionId?.trim(),
                        subregion = subregion?.trim()
                    )
                }
            }
            SyncLog.i(TAG, "[SYNC_FETCH][datos_generales/$nodeName] query_indexed=true fallback=false count=${result.size} bytes=${estimatePayloadBytes(result)} tookMs=${System.currentTimeMillis()-startedAt}")
            result
        } catch (e: Exception) {
            val isIndexError = e.message?.contains("Index not defined", ignoreCase = true) == true
            SyncLog.w(
                TAG,
                "[SYNC_FETCH][datos_generales/$nodeName] indexed_query_failed fallback_skipped=true indexError=$isIndexError detail=${e.message}"
            )
            emptyList()
        }
    }

    suspend fun obtenerVehiculos(): List<VehiculosEntity> {
        val nodeName = resolveDatosGeneralesNode("vehiculos", "Vehiculos")
        return dbDatosGenerales.child(nodeName).get().await().children.mapNotNull(::parseVehiculo)
    }

    /**
     * Solo los vehículos modificados desde [desde]. Cada registro de kilometraje mueve el
     * `updatedAt` máximo, y con él todos los teléfonos volvían a bajar la flota completa.
     */
    suspend fun obtenerVehiculosDesde(desde: Long): List<VehiculosEntity> {
        val nodeName = resolveDatosGeneralesNode("vehiculos", "Vehiculos")
        return dbDatosGenerales.child(nodeName)
            .orderByChild("updatedAt")
            .startAt(desde.toDouble())
            .get()
            .await()
            .children.mapNotNull(::parseVehiculo)
    }

    private fun parseVehiculo(child: DataSnapshot): VehiculosEntity? {
        val placaNodo = child.key?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val placaTexto = child.stringChild("placa")?.trim()?.takeIf { it.isNotEmpty() } ?: placaNodo
        val placaLong = placaTexto.toLongOrNull() ?: return null
        val agencia = child.stringChild("agencia")?.trim().orEmpty()
        if (agencia.isEmpty()) return null
        return VehiculosEntity(
            vehiculoId = placaNodo,
            placaRaw = placaTexto,
            placa = placaLong,
            id = placaTexto.hashCode(),
            tipo = child.stringChild("tipo")?.trim().orEmpty(),
            subregion = child.stringChild("subregion")?.trim(),
            agencia = agencia,
            kmActual = child.doubleValueAny("kmActual") ?: 0.0,
            registroCerrado = child.booleanValueAny("registroCerrado", "registro_cerrado") ?: false
        )
    }

    suspend fun obtenerVehiculosPorSubregion(subregionId: String): List<VehiculosEntity> {
        val filtro = subregionId.trim().takeIf { it.isNotEmpty() } ?: return emptyList()
        val nodeName = resolveDatosGeneralesNode("vehiculos", "Vehiculos")
        val startedAt = System.currentTimeMillis()
        return try {
            SyncLog.i(TAG, "[SYNC_FETCH][datos_generales/$nodeName] query=orderByChild(subregion).equalTo($filtro) start")
            val snap = dbDatosGenerales.child(nodeName)
                .orderByChild("subregion")
                .equalTo(filtro)
                .get()
                .await()
            val result = if (!snap.exists()) {
                emptyList()
            } else {
                snap.children.mapNotNull(::parseVehiculo)
            }
            SyncLog.i(TAG, "[SYNC_FETCH][datos_generales/$nodeName] query_indexed=true fallback=false count=${result.size} bytes=${estimatePayloadBytes(result)} tookMs=${System.currentTimeMillis()-startedAt}")
            result
        } catch (e: Exception) {
            val isIndexError = e.message?.contains("Index not defined", ignoreCase = true) == true
            SyncLog.w(
                TAG,
                "[SYNC_FETCH][datos_generales/$nodeName] indexed_query_failed fallback_skipped=true indexError=$isIndexError detail=${e.message}"
            )
            emptyList()
        }
    }


    suspend fun obtenerSubregiones(): List<SubregionesEntity> {
        val snap = dbDatosGenerales.child("subregiones").get().await()
        return snap.children.mapNotNull { child ->
            val id = child.stringChild("id") ?: child.key ?: return@mapNotNull null
            val nombre = child.stringChild("nombre") ?: return@mapNotNull null
            val regionId = child.stringChild("region_id")
                ?: child.stringChild("regionId")
                ?: child.stringChild("region")
                ?: ""
            val trimmedId = id.trim()
            if (trimmedId.isEmpty()) return@mapNotNull null
            SubregionesEntity(
                id = trimmedId,
                nombre = nombre.trim(),
                regionId = regionId.trim()
            )
        }
    }

    // --- LOCALIZACIONES / PUEBLOS ---
    suspend fun obtenerPueblos(): List<PueblosEntity> {
        val node = RtdbNodeResolver.hijo(dbLocal, "pueblos", "Pueblos").key ?: "pueblos"
        val snap = dbLocal.child(node).get().await()
        if (!snap.exists()) return emptyList()

        return snap.children.mapNotNull { child ->
            val id = child.key?.trim()?.toIntOrNull()
                ?: child.intValueAny("id", "Id", "ID")
                ?: return@mapNotNull null
            val nombre = child.stringValueAny("nombre", "Nombre", "NOMBRE")?.trim()
                ?: return@mapNotNull null
            val remoteSubregion = child.stringValueAny("subregion", "Subregion", "SubRegión", "Subregión")?.trim()
            val canonical = SubregionNormalizer.canonicalIdOrSelf(remoteSubregion) ?: ""

            PueblosEntity(
                id = id,
                nombre = nombre,
                subregion = remoteSubregion.orEmpty(),
                subregion_id_normalizado = canonical
            )
        }.distinctBy { it.id }
    }

    suspend fun obtenerPueblosPorSubregion(subregionId: String): List<PueblosEntity> {
        val node = RtdbNodeResolver.hijo(dbLocal, "pueblos", "Pueblos").key ?: "pueblos"
        val filtro = subregionId.trim().takeIf { it.isNotEmpty() } ?: return emptyList()
        val canonicalFiltro = SubregionNormalizer.canonicalIdOrSelf(filtro) ?: filtro
        val filtroNormalizado = normalizarClave(filtro)
        val canonicalFiltroNormalizado = normalizarClave(canonicalFiltro)

        val resultadoIndexado = dbLocal.child(node)
            .orderByChild("subregion")
            .equalTo(filtro)
            .get()
            .await()
            .children.mapNotNull { child ->
            child.toPuebloEntity()
        }.distinctBy { it.id }
        SyncLog.i(
            TAG,
            "[SYNC_FETCH][local/$node] query=orderByChild(subregion).equalTo($filtro) primaryCount=${resultadoIndexado.size}"
        )

        if (resultadoIndexado.isNotEmpty()) {
            SyncLog.i(
                TAG,
                "[SYNC_FETCH][local/$node] fallback=false finalCount=${resultadoIndexado.size}"
            )
            return resultadoIndexado
        }

        SyncLog.w(
            TAG,
            "[SYNC_FETCH][local/$node] fallback=true reason=primary_empty query=orderByChild(subregion).equalTo($filtro)"
        )
        val datasetCompleto = obtenerPueblos()
        val resultadoFallback = datasetCompleto.filter { pueblo ->
            val subregionNormalizada = normalizarClave(pueblo.subregion)
            val canonicalPueblo = pueblo.subregion_id_normalizado
                .ifBlank { SubregionNormalizer.canonicalIdOrSelf(pueblo.subregion).orEmpty() }
            val canonicalPuebloNormalizada = normalizarClave(canonicalPueblo)
            (filtroNormalizado != null && subregionNormalizada == filtroNormalizado) ||
                    (canonicalFiltroNormalizado != null && canonicalPuebloNormalizada == canonicalFiltroNormalizado)
        }.distinctBy { it.id }
        SyncLog.i(
            TAG,
            "[SYNC_FETCH][local/$node] fallback=true datasetCount=${datasetCompleto.size} finalCount=${resultadoFallback.size}"
        )
        return resultadoFallback
    }

    private fun DataSnapshot.toPuebloEntity(): PueblosEntity? {
        val id = key?.trim()?.toIntOrNull()
            ?: intValueAny("id", "Id", "ID")
            ?: return null
        val nombre = stringValueAny("nombre", "Nombre", "NOMBRE")?.trim()
            ?: return null
        val remoteSubregion = stringValueAny("subregion", "Subregion", "SubRegión", "Subregión")?.trim()
        val canonical = SubregionNormalizer.canonicalIdOrSelf(remoteSubregion) ?: ""
        return PueblosEntity(
            id = id,
            nombre = nombre,
            subregion = remoteSubregion.orEmpty(),
            subregion_id_normalizado = canonical
        )
    }

    suspend fun obtenerLocalizacionesPorPueblos(
        puebloIds: List<Int>,
        subregionId: String? = null
    ): List<LocalizacionesEntity> {
        if (puebloIds.isEmpty()) return emptyList()

        val nodeName = localizacionesRoot().key ?: "Localizaciones"

        val canonicalSubregion = SubregionNormalizer.canonicalIdOrSelf(subregionId)
            ?: subregionId?.trim()

        // --- Estrategia 1: query indexada por cada pueblo ---
        // Evita descargar toda la tabla. Prueba los nombres de campo tal como
        // aparecen realmente en Firebase ("Pueblo", "pueblo", "PUEBLO").
        val camposPueblo = listOf("Pueblo", "pueblo", "PUEBLO")
        val resultadosIndexados = mutableListOf<LocalizacionesEntity>()
        var queryIndexadaExitosa = false

        // Un fallo de red se propaga: interpretarlo como "sin resultados" disparaba la descarga
        // del nodo completo justo cuando la conexión era peor.
        for (campo in (listOfNotNull(campoPuebloDetectado) + camposPueblo).distinct()) {
            var alMenosUnaExitosa = false
            for (puebloId in puebloIds) {
                val snap = dbLocal.child(nodeName)
                    .orderByChild(campo)
                    .equalTo(puebloId.toDouble())
                    .get()
                    .await()
                if (snap.exists() && snap.childrenCount > 0) {
                    alMenosUnaExitosa = true
                    resultadosIndexados += snap.children
                        .flatMap { parseLocalizacionNode(it, inheritedPueblo = puebloId) }
                        .filter { it.calle != 0 }
                        .map { it.copy(direccion = it.direccion.trim(), subregion = canonicalSubregion) }
                }
            }
            if (alMenosUnaExitosa) {
                campoPuebloDetectado = campo
                queryIndexadaExitosa = true
                break
            }
        }

        if (queryIndexadaExitosa) {
            val final = resultadosIndexados.filter { it.pueblo != 0 }.distinctBy { it.id }
            SyncLog.i(TAG, "[SYNC_FETCH][local/$nodeName] source=indexed finalCount=${final.size} subregion=${canonicalSubregion ?: "null"}")
            return final
        }

        // --- Estrategia 2 (fallback): descarga completa y filtra en memoria ---
        SyncLog.w(TAG, "[SYNC_FETCH][local/$nodeName] fallback=full_scan pueblosFiltro=${puebloIds.size}")
        val pueblosSet = puebloIds.toSet()

        val snapFull = dbLocal.child(nodeName).get().await()
        if (!snapFull.exists()) {
            SyncLog.w(TAG, "[SYNC_FETCH][local/$nodeName] exists=false count=0")
            return emptyList()
        }

        val datasetSize = snapFull.childrenCount.toInt()
        SyncLog.i(TAG, "[SYNC_FETCH][local/$nodeName] full_scan datasetSize=$datasetSize")
        if (datasetSize > localizacionesFallbackWarnThreshold) {
            SyncLog.w(TAG, "[SYNC_FETCH][local/$nodeName] dataset_size_warning size=$datasetSize threshold=$localizacionesFallbackWarnThreshold")
        }

        val final = snapFull.children
            .flatMap { child -> parseLocalizacionNode(child, inheritedPueblo = null) }
            .filter { it.pueblo != 0 && it.calle != 0 }
            .filter { it.pueblo in pueblosSet }
            .map { entity -> entity.copy(direccion = entity.direccion.trim(), subregion = canonicalSubregion) }
            .distinctBy { it.id }

        SyncLog.i(TAG, "[SYNC_FETCH][local/$nodeName] source=full_scan finalCount=${final.size} subregion=${canonicalSubregion ?: "null"}")
        return final
    }

    private fun parseLocalizacionNode(
        node: DataSnapshot,
        inheritedPueblo: Int? = null
    ): List<LocalizacionesEntity> {
        if (!node.exists()) return emptyList()

        val calleRaw = node.stringValueAny("calle", "Calle", "CALLE")
        val puebloRaw = node.stringValueAny("pueblo", "Pueblo", "PUEBLO")
        val calle = node.intValueAny("calle", "Calle", "CALLE")
            ?: calleRaw.toIntLooseOrNull()
        val pueblo = node.intValueAny("pueblo", "Pueblo", "PUEBLO")
            ?: puebloRaw.toIntLooseOrNull()
        val direccion = node.stringValueAny("direccion", "Dirección", "Direccion", "DIRECCION", "DIRECCIÓN")
        val hasLeafData = calle != null ||
                pueblo != null ||
                !calleRaw.isNullOrBlank() ||
                !puebloRaw.isNullOrBlank() ||
                !direccion.isNullOrBlank()

        if (!hasLeafData && node.childrenCount > 0) {
            return node.children.flatMap { child ->
                parseLocalizacionNode(child, inheritedPueblo = inheritedPueblo)
            }
        }

        val latitud = node.doubleValueAny("latitud", "Latitud", "LATITUD") ?: 0.0
        val longitud = node.doubleValueAny("longitud", "Longitud", "LONGITUD") ?: 0.0
        val delPoste = node.intValueAny("del poste", "del poste ", "Del poste", "DelPoste", "del_poste", "delposte") ?: 0
        val alPoste = node.intValueAny("al poste", "Al poste", "al_poste", "alposte") ?: 0

        val calleValue = calle ?: 0
        val puebloValue = pueblo ?: inheritedPueblo ?: 0
        val direccionValue = direccion?.trim().orEmpty()

        val id = node.intValueAny("id", "Id", "ID")
            ?: node.key?.trim()?.toIntOrNull()
            ?: generarIdLocalizacion(puebloValue, calleValue, delPoste, direccionValue, node.key)

        if (puebloValue == 0 && calleValue == 0 && direccionValue.isBlank()) {
            return emptyList()
        }

        val entity = LocalizacionesEntity(
            id = id,
            calle = calleValue,
            direccion = direccionValue,
            latitud = latitud,
            longitud = longitud,
            pueblo = puebloValue,
            alPoste = alPoste,
            delPoste = delPoste,
            subregion = null
        )

        return listOf(entity)
    }

    // --- MEDIDORES (Sync por lotes) ---
    suspend fun obtenerMedidoresPorLotes(
        subregionId: String,
        subregionNombre: String? = null,
        batchSize: Int = 500,
        onBatch: suspend (medidores: List<MedidorEntity>) -> Unit
    ) {
        require(batchSize in 1..1000) { "batchSize debe estar entre 1 y 1000" }

        val storageKey = subregionId.takeIf { it.isNotBlank() }?.trim()
            ?: subregionNombre?.takeIf { it.isNotBlank() }?.trim()
            ?: return

        val lookupNombre = subregionNombre?.takeIf { it.isNotBlank() }
            ?: nombreSubregionDesdeCatalogo(subregionId)

        val referencia = obtenerReferenciaSubregion(storageKey, lookupNombre, createIfMissing = false)
            ?: return

        var lastKey: String? = null
        var keepPaging = true
        while (keepPaging) {
            val snapshot = if (lastKey == null) {
                referencia.orderByKey().limitToFirst(batchSize).get().await()
            } else {
                referencia.orderByKey().startAt(lastKey).limitToFirst(batchSize + 1).get().await()
            }

            if (!snapshot.exists() || snapshot.childrenCount == 0L) break

            val children = snapshot.children
                .filterNot { child -> lastKey != null && child.key == lastKey }
            if (children.isEmpty()) break

            val medidoresBatch = buildList {
                children.forEach { child ->
                    addAll(extraerMedidores(child, storageKey))
                }
            }.distinctBy { it.medidorNumber }

            if (medidoresBatch.isNotEmpty()) {
                onBatch(medidoresBatch)
            }

            lastKey = children.lastOrNull()?.key
            keepPaging = children.size >= batchSize && !lastKey.isNullOrBlank()
        }
    }

    suspend fun contarMedidoresSubregion(
        subregionId: String,
        subregionNombre: String? = null
    ): Int {
        val storageKey = subregionId.takeIf { it.isNotBlank() }?.trim()
            ?: subregionNombre?.takeIf { it.isNotBlank() }?.trim()
            ?: return 0

        val lookupNombre = subregionNombre?.takeIf { it.isNotBlank() }
            ?: nombreSubregionDesdeCatalogo(subregionId)

        val referencia = obtenerReferenciaSubregion(storageKey, lookupNombre, createIfMissing = false)
            ?: return 0
        return RtdbNodeResolver.claves(referencia)?.size ?: 0
    }

    // --- MEDIDOR (Búsqueda puntual de uno solo) ---
    suspend fun buscarMedidorEnFirebaseLigero(
        subregionId: String,
        subregionNombre: String?,
        medidorNumber: String
    ): MedidorEntity? {
        val storageKey = subregionId.takeIf { it.isNotBlank() }?.trim()
            ?: subregionNombre?.takeIf { it.isNotBlank() }?.trim()
            ?: return null
        val numeroBuscado = medidorNumber.trim()
        if (numeroBuscado.isEmpty()) return null

        val lookupNombre = subregionNombre?.takeIf { it.isNotBlank() }
            ?: nombreSubregionDesdeCatalogo(subregionId)

        val referencia = obtenerReferenciaSubregion(storageKey, lookupNombre, createIfMissing = false)
            ?: return null

        val directo = referencia.child(numeroBuscado).get().await()
        if (directo.exists()) {
            return parseMedidorSnapshot(directo, storageKey, numeroBuscado)
        }
        return null
    }

    suspend fun registrarMedidorManual(
        subregionId: String,
        subregionNombre: String?,
        medidor: MedidorEntity
    ) {
        val storageKey = subregionId.takeIf { it.isNotBlank() }?.trim()
            ?: subregionNombre?.takeIf { it.isNotBlank() }?.trim()
            ?: throw IllegalArgumentException("Subregión inválida para registrar medidor")
        val numero = medidor.medidorNumber.trim()
        require(numero.isNotEmpty()) { "Número de medidor vacío" }

        val lookupNombre = subregionNombre?.takeIf { it.isNotBlank() }
            ?: nombreSubregionDesdeCatalogo(subregionId)

        val referencia = obtenerReferenciaSubregion(storageKey, lookupNombre, createIfMissing = true)
            ?: throw IllegalStateException("No se pudo resolver el nodo de la subregión para medidores")

        val payload = mutableMapOf<String, Any?>()
        payload["medidorNumber"] = numero
        medidor.cliente?.takeIf { it.isNotBlank() }?.let { payload["cliente"] = it }
        medidor.calle?.takeIf { it.isNotBlank() }?.let { payload["calle"] = it }
        medidor.poste?.takeIf { it.isNotBlank() }?.let { payload["poste"] = it }
        medidor.metros?.takeIf { it.isNotBlank() }?.let { payload["metros"] = it }
        medidor.pueblo?.takeIf { it.isNotBlank() }?.let { payload["pueblo"] = it }
        medidor.localizacion?.let { payload["localizacion"] = it }
        payload["subregion"] = storageKey

        referencia.child(numero).setValue(payload).awaitRtdb()
    }

    suspend fun eliminarMedidor(
        subregionId: String,
        subregionNombre: String?,
        medidorNumber: String,
    ) {
        val storageKey = subregionId.takeIf { it.isNotBlank() }?.trim()
            ?: subregionNombre?.takeIf { it.isNotBlank() }?.trim()
            ?: throw IllegalArgumentException("Subregión inválida para eliminar medidor")
        val numero = medidorNumber.trim()
        require(numero.isNotEmpty()) { "Número de medidor vacío" }

        val lookupNombre = subregionNombre?.takeIf { it.isNotBlank() }
            ?: nombreSubregionDesdeCatalogo(subregionId)

        val referencia = obtenerReferenciaSubregion(storageKey, lookupNombre, createIfMissing = false)
            ?: return

        referencia.child(numero).removeValue().awaitRtdb()
    }


    suspend fun actualizarVehiculoCampos(vehiculoKey: String, campos: Map<String, Any?>) {
        if (vehiculoKey.isBlank() || campos.isEmpty()) return
        val payload = campos.toMutableMap()
        payload["updatedAt"] = ServerValue.TIMESTAMP
        // Base con persistencia en disco: se envía al recuperar la señal, sin hacer esperar.
        dbDatosGenerales.child("vehiculos").child(vehiculoKey).updateChildren(payload).encolar()
    }

    suspend fun actualizarVehiculoKm(vehiculoKey: String, kmActual: Double) {
        actualizarVehiculoCampos(vehiculoKey, mapOf("kmActual" to kmActual))
    }
    suspend fun guardarVehiculoMeta(vehiculo: VehiculosEntity) {
        val root = dbDatosGenerales.child("vehiculos")
        val idKey = vehiculo.id.takeIf { it != 0 }?.toString()
        val placaKey = vehiculo.placa.takeIf { it != 0L }?.toString()
        val primaryKey = placaKey ?: idKey
        ?: throw IllegalArgumentException("Vehículo inválido, requiere id o placa")

        val payload = mapOf(
            "placa" to (vehiculo.placaRaw.ifBlank { placaKey ?: primaryKey }),
            "tipo" to vehiculo.tipo,
            "subregion" to vehiculo.subregion,
            "agencia" to vehiculo.agencia,
            "kmActual" to vehiculo.kmActual,
            "registroCerrado" to vehiculo.registroCerrado,
            "updatedAt" to ServerValue.TIMESTAMP
        )

        root.child(primaryKey).updateChildren(payload).awaitRtdb()
    }

    /** Borra el vehículo cuya clave remota sea alguna de [claves] (placa o id, según quién lo creó). */
    suspend fun eliminarVehiculo(claves: List<String>) {
        val root = dbDatosGenerales.child(resolveDatosGeneralesNode("vehiculos", "Vehiculos"))
        val candidatas = claves.map { it.trim() }.filter { it.isNotEmpty() && it != "0" }.distinct()
        for (clave in candidatas) {
            if (root.child(clave).get().await().exists()) {
                root.child(clave).removeValue().awaitRtdb()
                return
            }
        }
        throw IllegalStateException("El vehículo no se encontró en el servidor")
    }

    suspend fun guardarLocalizacion(localizacion: LocalizacionesEntity) {
        val root = localizacionesRoot()
        val key = localizacion.id.takeIf { it != 0 }?.toString()
            ?: throw IllegalArgumentException("La localización requiere un id válido")

        val payload = mapOf(
            "id" to localizacion.id,
            "pueblo" to localizacion.pueblo,
            "calle" to localizacion.calle,
            "direccion" to localizacion.direccion,
            "latitud" to localizacion.latitud,
            "longitud" to localizacion.longitud,
            "del poste" to localizacion.delPoste,
            "al poste" to localizacion.alPoste,
            "subregion" to localizacion.subregion
        )

        root.child(key).setValue(payload).awaitRtdb()
    }

    suspend fun guardarReparacionLuminaria(
        reparacion: LuminariaReparacionEntity,
        agencia: String?
    ) {
        val root = luminariasRoot(agencia)
        val payload = mapOf(
            "id" to reparacion.id,
            "vehiculoId" to reparacion.vehiculoId,
            "localizacion" to reparacion.localizacion,
            "cliente" to reparacion.cliente,
            "contacto" to reparacion.contacto,
            "observaciones" to reparacion.observaciones,
            "materialesJson" to reparacion.materialesJson,
            "estado" to reparacion.estado,
            "ejecutorNombre" to reparacion.ejecutorNombre,
            "ejecutorCedula" to reparacion.ejecutorCedula,
            "fechaRegistro" to reparacion.fechaRegistro,
            "fechaCarga" to reparacion.fechaCarga,
            "fechaReparacion" to reparacion.fechaReparacion
        )
        val estado = LuminariaEstado.fromRaw(reparacion.estado)
        val destino = if (estado == LuminariaEstado.PENDIENTE) "pendientes" else "reparadas"
        val limpiar = if (estado == LuminariaEstado.PENDIENTE) "reparadas" else "pendientes"
        root.child(destino).child(reparacion.id.toString()).setValue(payload).encolar()
        root.child(limpiar).child(reparacion.id.toString()).removeValue().encolar()
    }

    suspend fun eliminarReparacionLuminaria(id: Long, agencia: String?) {
        val root = luminariasRoot(agencia)
        root.child("pendientes").child(id.toString()).removeValue().encolar()
        root.child("reparadas").child(id.toString()).removeValue().encolar()
    }

    // --- INVENTARIO ---
    suspend fun obtenerInventarioDeVehiculo(vehiculoKey: String): List<InventarioItemEntity> {
        val key = vehiculoKey.trim()
        if (key.isEmpty()) {
            SyncLog.w(TAG, "[INV_DIAG][FIREBASE_INVENTARIO_SKIP] reason=vehiculoKey_blank")
            return emptyList()
        }
        val base = inventarioRoot()
        val root = base.child(key)
        SyncLog.i(TAG, "[INV_DIAG][FIREBASE_INVENTARIO_FETCH] basePath=$base candidatePath=$root key=$key")
        val snap = root.get().await()
        if (!snap.exists()) {
            SyncLog.i(TAG, "[INV_DIAG][FIREBASE_INVENTARIO_FETCH] path_not_found candidatePath=$root key=$key")
            return emptyList()
        }
        val parsed = parseInventarioVehiculoNode(snap)
        SyncLog.i(TAG, "[INV_DIAG][FIREBASE_INVENTARIO_FETCH] path_found candidatePath=$root key=$key items=${parsed.size}")
        return parsed
    }

    suspend fun guardarInventarioVehiculo(vehiculoKey: String, vehiculoId: Int, items: List<InventarioItemEntity>) {
        val payload = items.associate { item ->
            val key = item.codigoMaterial.trim()
            key to mapOf(
                "id" to item.id,
                "vehiculoId" to vehiculoId,
                "codigoMaterial" to item.codigoMaterial,
                "descripcionMaterial" to item.descripcionMaterial,
                "cantidadDisponible" to item.cantidadDisponible
            )
        }
        val root = inventarioRoot()
        root.child(vehiculoKey).setValue(payload).encolar()
    }

    suspend fun guardarInventarioItem(vehiculoKey: String, item: InventarioItemEntity) {
        val codigo = item.codigoMaterial.trim()
        if (codigo.isEmpty()) return
        val payload = mapOf(
            "id" to item.id,
            "vehiculoId" to item.vehiculoId,
            "codigoMaterial" to item.codigoMaterial,
            "descripcionMaterial" to item.descripcionMaterial,
            "cantidadDisponible" to item.cantidadDisponible
        )
        val root = inventarioRoot()
        root.child(vehiculoKey).child(codigo).setValue(payload).encolar()
    }

    suspend fun eliminarInventarioItem(vehiculoKey: String, codigoMaterial: String) {
        val codigo = codigoMaterial.trim()
        if (codigo.isEmpty()) return
        val root = inventarioRoot()
        root.child(vehiculoKey).child(codigo).removeValue().encolar()
    }

    suspend fun eliminarInventarioVehiculo(vehiculoKey: String) {
        val root = inventarioRoot()
        root.child(vehiculoKey).removeValue().encolar()
    }

    suspend fun obtenerLuminariasPorAgencia(agencia: String): List<LuminariaReparacionEntity> {
        val agenciaRaw = agencia.trim()
        if (agenciaRaw.isBlank()) {
            SyncLog.w(TAG, "[LUM_FIREBASE][PATH_NOT_FOUND] reason=agencia_blank")
            return emptyList()
        }
        val base = luminariasBase()
        SyncLog.i(TAG, "[LUM_FIREBASE][ROOT] path=$base")
        val candidates = buildAgencyKeyCandidates(agenciaRaw)
        candidates.forEach { agencyKey ->
            val node = base.child(agencyKey)
            SyncLog.i(TAG, "[LUM_FIREBASE][AGENCY_PATH] trying=$node")
            val snap = node.get().await()
            if (!snap.exists()) {
                SyncLog.w(TAG, "[LUM_FIREBASE][PATH_NOT_FOUND] path=$node")
                return@forEach
            }
            val pendientesCount = snap.child("pendientes").childrenCount.toInt()
            val reparadasCount = snap.child("reparadas").childrenCount.toInt()
            val parsed = parseLuminariasSnapshot(snap)
            SyncLog.i(TAG, "[LUM_FIREBASE][PENDIENTES_COUNT] agencyKey=$agencyKey count=$pendientesCount")
            SyncLog.i(TAG, "[LUM_FIREBASE][REPARADAS_COUNT] agencyKey=$agencyKey count=$reparadasCount")
            SyncLog.i(TAG, "[LUM_FIREBASE][TOTAL_COUNT] agencyKey=$agencyKey count=${parsed.size}")
            return parsed
        }
        return emptyList()
    }

    private fun buildAgencyKeyCandidates(agencia: String): List<String> {
        val raw = agencia.trim()
        val normalizedStrong = normalizeAgencyKeyForFirebase(raw)
        val mojibakeFixed = fixCommonMojibake(raw)
        val lower = raw.lowercase(Locale.getDefault())
        val noSpaces = raw.replace("\\s+".toRegex(), "")
        val underscore = raw.replace("\\s+".toRegex(), "_")
        val noDiacriticsRaw = removeDiacritics(raw).lowercase(Locale.getDefault())
        val noDiacriticsNoSpaces = noDiacriticsRaw.replace("\\s+".toRegex(), "")
        val legacyNormalized = normalizarClave(raw).orEmpty()

        SyncLog.i(
            TAG,
            "[LUM_FIREBASE][AGENCY_NORMALIZE] rawLength=${raw.length} normalized=$normalizedStrong"
        )
        val candidates = linkedSetOf<String>()
        listOf(
            normalizedStrong,
            raw,
            lower,
            noSpaces,
            noDiacriticsRaw,
            noDiacriticsNoSpaces,
            underscore,
            legacyNormalized
        ).forEach { candidate ->
            val key = candidate.trim()
            if (key.isNotEmpty()) candidates.add(key)
        }
        return candidates.toList()
    }

    private fun normalizeAgencyKeyForFirebase(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val mojibakeFixed = fixCommonMojibake(trimmed)
        val withoutDiacritics = removeDiacritics(mojibakeFixed).lowercase(Locale.getDefault())
        val noSpacesOrPunctuation = withoutDiacritics
            .replace("[\\s_\\-]+".toRegex(), "")
            .replace("[^a-z0-9]".toRegex(), "")
        return noSpacesOrPunctuation
    }

    private fun removeDiacritics(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
        return DIACRITIC_REGEX.replace(normalized, "")
    }

    private fun fixCommonMojibake(value: String): String {
        var fixed = value
        val replacements = listOf(
            "Ã¡" to "á",
            "Ã©" to "é",
            "Ã­" to "í",
            "Ã³" to "ó",
            "Ãº" to "ú",
            "Ã±" to "ñ",
            "Ã" to "Á",
            "Ã‰" to "É",
            "Ã" to "Í",
            "Ã“" to "Ó",
            "Ãš" to "Ú",
            "Ã‘" to "Ñ"
        )
        replacements.forEach { (broken, corrected) ->
            fixed = fixed.replace(broken, corrected)
        }
        return fixed
    }

    /** Suscripción en vivo; [detach] la libera. */
    fun interface RealtimeHandle {
        fun detach()
    }

    /**
     * Escritura local-primero: el SDK la guarda en disco y la envía cuando haya red, así que no se
     * espera. Solo para bases con persistencia activada (ver `TecniApp.enableFirebasePersistence`).
     * Un rechazo real del servidor (permisos) se registra y se avisa.
     */
    private fun Task<Void>.encolar() {
        addOnFailureListener { error ->
            ErrorReporter.registrar("escritura rechazada por Firebase", error)
            ErrorReporter.avisar(error)
        }
    }

    /**
     * Inventario en vivo de un vehículo. Entrega el estado completo del nodo (el SDK solo descarga
     * lo que cambió) para que también se reflejen los materiales borrados desde otro teléfono.
     */
    suspend fun startInventarioRealtimeForVehiculo(
        vehiculoKey: String,
        vehiculoIdLocal: Int,
        scope: CoroutineScope,
        onEstado: suspend (List<InventarioItemEntity>) -> Unit,
        onError: (DatabaseError) -> Unit
    ): RealtimeHandle {
        val target = inventarioRoot().child(vehiculoKey.trim())
        val estados = Channel<List<InventarioItemEntity>>(Channel.CONFLATED)
        val consumidor = scope.launch {
            for (items in estados) {
                aplicar("inventario en vivo") { onEstado(items) }
            }
        }
        val listener = object : ValueEventListener {
            private var huboDatos = false

            override fun onDataChange(snapshot: DataSnapshot) {
                // Un nodo que nunca existió puede ser una clave equivocada: no vaciar lo local.
                if (!snapshot.exists() && !huboDatos) return
                huboDatos = true
                estados.trySend(parseInventarioItems(snapshot, vehiculoIdLocal))
            }

            override fun onCancelled(error: DatabaseError) = onError(error)
        }
        target.addValueEventListener(listener)
        return RealtimeHandle {
            target.removeEventListener(listener)
            consumidor.cancel()
        }
    }

    sealed interface CambioLuminaria {
        data class Guardada(val entidad: LuminariaReparacionEntity) : CambioLuminaria
        data class Quitada(val id: Long, val estado: LuminariaEstado) : CambioLuminaria
    }

    /**
     * Luminarias en vivo de una agencia. Los registros viven en `pendientes` y `reparadas`, así que
     * se escucha cada subnodo. Los eventos se agrupan para hacer una sola transacción en Room en
     * lugar de una por registro al conectar.
     */
    suspend fun startLuminariasRealtimeForAgencia(
        agenciaKey: String,
        scope: CoroutineScope,
        onCambios: suspend (List<CambioLuminaria>) -> Unit,
        onError: (DatabaseError) -> Unit
    ): RealtimeHandle {
        val root = luminariasRoot(agenciaKey.trim())
        val cola = Channel<CambioLuminaria>(Channel.UNLIMITED)
        val consumidor = scope.launch {
            for (primero in cola) {
                delay(AGRUPAR_CAMBIOS_MS)
                val lote = mutableListOf(primero)
                while (true) lote += cola.tryReceive().getOrNull() ?: break
                aplicar("luminarias en vivo") { onCambios(lote) }
            }
        }

        val suscripciones = listOf(
            "pendientes" to LuminariaEstado.PENDIENTE,
            "reparadas" to LuminariaEstado.REPARADA
        ).map { (nodo, estado) ->
            val target = root.child(nodo)
            val listener = object : ChildEventListener {
                override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                    parseLuminariaSnapshot(snapshot, estado)?.let { cola.trySend(CambioLuminaria.Guardada(it)) }
                }

                override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) =
                    onChildAdded(snapshot, previousChildName)

                override fun onChildRemoved(snapshot: DataSnapshot) {
                    parseLuminariaSnapshot(snapshot, estado)?.let {
                        cola.trySend(CambioLuminaria.Quitada(it.id, estado))
                    }
                }

                override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
                override fun onCancelled(error: DatabaseError) = onError(error)
            }
            target.addChildEventListener(listener)
            target to listener
        }
        return RealtimeHandle {
            suscripciones.forEach { (target, listener) -> target.removeEventListener(listener) }
            consumidor.cancel()
        }
    }

    private suspend fun aplicar(origen: String, bloque: suspend () -> Unit) {
        try {
            bloque()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorReporter.registrar(origen, e)
        }
    }

    suspend fun eliminarLocalizacion(id: Int) {
        if (id == 0) return
        val root = localizacionesRoot()
        val key = id.toString()
        val direct = runCatching { root.child(key).get().await() }.getOrNull()
        if (direct != null && direct.exists()) {
            direct.ref.removeValue().awaitRtdb()
            return
        }

        val match = runCatching {
            root.orderByChild("id").equalTo(id.toDouble()).get().await().children.firstOrNull()
        }.getOrNull()
        match?.ref?.removeValue()?.awaitRtdb()
    }

    private suspend fun nombreSubregionDesdeCatalogo(subregionId: String): String? {
        val id = subregionId.trim()
        if (id.isEmpty()) return null
        subregionNombreCache[id]?.let { return it }
        val catalogo = runCatching { obtenerSubregiones() }.getOrElse { emptyList() }
        catalogo.forEach { subregion ->
            if (subregion.id.isNotBlank() && subregion.nombre.isNotBlank()) {
                subregionNombreCache[subregion.id] = subregion.nombre
            }
        }
        return subregionNombreCache[id]
    }

    private suspend fun obtenerReferenciaSubregion(
        storageKey: String,
        lookupNombre: String?,
        createIfMissing: Boolean
    ): DatabaseReference? {
        val candidatos = listOfNotNull(storageKey, lookupNombre, nombreSubregionDesdeCatalogo(storageKey))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (candidatos.isEmpty()) return null

        return when (val resultado = RtdbNodeResolver.subregionMedidores(dbMedidores, candidatos)) {
            is RtdbNodeResolver.Subregion.Encontrada -> resultado.ref
            is RtdbNodeResolver.Subregion.NoExiste ->
                if (createIfMissing) {
                    resultado.raiz.child(lookupNombre?.trim()?.takeIf { it.isNotEmpty() } ?: candidatos.first())
                } else {
                    null
                }
            // Sin respuesta no equivale a "no existe": crear aquí duplicaría la subregión.
            RtdbNodeResolver.Subregion.SinRespuesta ->
                throw IOException("No se pudo consultar el catálogo de medidores. Revisa la conexión.")
        }
    }

    private fun extraerMedidores(node: DataSnapshot, storageKey: String): List<MedidorEntity> {
        val result = mutableListOf<MedidorEntity>()
        if (esNodoMedidor(node)) {
            parseMedidorSnapshot(node, storageKey)?.let { result.add(it) }
        } else {
            node.children.forEach { child ->
                result += extraerMedidores(child, storageKey)
            }
        }
        return result
    }


    private suspend fun localizacionesRoot(): DatabaseReference =
        RtdbNodeResolver.hijo(dbLocal, "Localizaciones", "localizaciones")

    private suspend fun luminariasRoot(agencia: String?): DatabaseReference =
        luminariasBase().child(normalizarClave(agencia)?.takeIf { it.isNotBlank() } ?: "sin_agencia")

    private suspend fun luminariasBase(): DatabaseReference =
        RtdbNodeResolver.hijo(dbLuminarias, "luminarias", "Luminarias")

    private suspend fun inventarioRoot(): DatabaseReference =
        RtdbNodeResolver.hijo(dbInventario, "inventario", "Inventario")

    private fun parseLuminariaSnapshot(
        snapshot: DataSnapshot,
        estadoFallback: LuminariaEstado?
    ): LuminariaReparacionEntity? {
        if (!snapshot.exists()) return null
        val idFromPayload = snapshot.longChildAny("id")
        val idFromKey = snapshot.key?.toLongOrNull()
        val id = idFromPayload ?: idFromKey
        if (id == null) {
            SyncLog.w(
                TAG,
                "[LUM_PARSE][INVALID_ID] key=${snapshot.key ?: "null"} hasIdField=${idFromPayload != null}"
            )
            return null
        }
        if (id == 0L) {
            SyncLog.w(TAG, "[LUM_PARSE][ZERO_ID] key=${snapshot.key ?: "null"}")
        }
        val vehiculoId = snapshot.intValueAny("vehiculoId", "vehiculo_id") ?: 0
        val localizacion = snapshot.stringChildAny("localizacion", "Localizacion", "Localización").orEmpty()
        val cliente = snapshot.stringChildAny("cliente", "Cliente")
        val contacto = snapshot.stringChildAny("contacto", "Contacto")
        val observaciones = snapshot.stringChildAny("observaciones", "Observaciones")
        val materialesJson = snapshot.stringChildAny("materialesJson", "materiales")
        val estadoRaw = snapshot.stringChildAny("estado", "Estado")
        val estado = when {
            estadoRaw.isNullOrBlank() -> estadoFallback ?: LuminariaEstado.REPARADA
            else -> LuminariaEstado.fromRaw(estadoRaw)
        }
        val ejecutorNombre = snapshot.stringChildAny("ejecutorNombre", "ejecutor", "Ejecutor").orEmpty()
        val ejecutorCedula = snapshot.stringChildAny("ejecutorCedula", "ejecutor_cedula")
        val fechaRegistro = snapshot.longChildAny("fechaRegistro", "fecha_registro") ?: System.currentTimeMillis()
        val fechaCarga = snapshot.longChildAny("fechaCarga", "fecha_carga") ?: fechaRegistro
        val fechaReparacion = snapshot.longChildAny("fechaReparacion", "fecha_reparacion")

        return LuminariaReparacionEntity(
            id = id,
            vehiculoId = vehiculoId,
            localizacion = localizacion,
            cliente = cliente,
            contacto = contacto,
            observaciones = observaciones,
            materialesJson = materialesJson,
            estado = estado.name,
            ejecutorNombre = ejecutorNombre,
            ejecutorCedula = ejecutorCedula,
            fechaRegistro = fechaRegistro,
            fechaCarga = fechaCarga,
            fechaReparacion = fechaReparacion
        )
    }

    private fun parseLuminariasSnapshot(snapshot: DataSnapshot): List<LuminariaReparacionEntity> {
        if (!snapshot.exists()) return emptyList()
        val parsed = if (snapshot.hasChild("pendientes") || snapshot.hasChild("reparadas")) {
            parseLuminariasFromAgencia(snapshot)
        } else {
            val reparaciones = mutableListOf<LuminariaReparacionEntity>()
            snapshot.children.forEach { agenciaNode ->
                if (!agenciaNode.exists()) return@forEach
                reparaciones += parseLuminariasFromAgencia(agenciaNode)
            }
            reparaciones
        }
        val duplicateIds = parsed
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .keys
        if (duplicateIds.isNotEmpty()) {
            duplicateIds.forEach { duplicateId ->
                SyncLog.w(TAG, "[LUM_PARSE][DUPLICATE_ID] id=$duplicateId occurrences=${parsed.count { it.id == duplicateId }}")
            }
        }
        val zeroIdCount = parsed.count { it.id == 0L }
        SyncLog.i(
            TAG,
            "[LUM_PARSE][SUMMARY] parsed=${parsed.size} duplicateIds=${duplicateIds.size} zeroIds=$zeroIdCount"
        )
        return parsed
    }

    private fun parseLuminariasFromAgencia(agenciaNode: DataSnapshot): List<LuminariaReparacionEntity> {
        val pendientesNode = agenciaNode.child("pendientes")
        val reparadasNode = agenciaNode.child("reparadas")
        return if (pendientesNode.exists() || reparadasNode.exists()) {
            pendientesNode.children.mapNotNull { parseLuminariaSnapshot(it, LuminariaEstado.PENDIENTE) } +
                    reparadasNode.children.mapNotNull { parseLuminariaSnapshot(it, LuminariaEstado.REPARADA) }
        } else {
            agenciaNode.children.mapNotNull { parseLuminariaSnapshot(it, null) }
        }
    }

    private fun parseInventarioVehiculoNode(vehiculoNode: DataSnapshot): List<InventarioItemEntity> {
        if (!vehiculoNode.exists()) return emptyList()
        val vehiculoId = vehiculoNode.intValueAny("vehiculoId", "vehiculo_id")
            ?: vehiculoNode.key?.toIntOrNull()
        if (vehiculoId == null) return emptyList()
        return parseInventarioItems(vehiculoNode, vehiculoId)
    }

    private fun parseInventarioItems(vehiculoNode: DataSnapshot, vehiculoId: Int): List<InventarioItemEntity> =
        vehiculoNode.children.mapNotNull { itemNode ->
            val codigo = itemNode.stringChildAny("codigoMaterial", "codigo", "codigo_material")
                ?: itemNode.key?.trim()
            if (codigo.isNullOrBlank()) return@mapNotNull null
            val descripcion = itemNode.stringChildAny(
                "descripcionMaterial",
                "descripcion",
                "descripcion_material"
            ).orEmpty()
            val cantidad = itemNode.doubleValueAny(
                "cantidadDisponible",
                "cantidad",
                "cantidad_disponible"
            ) ?: 0.0
            val id = itemNode.longChildAny("id") ?: 0L
            InventarioItemEntity(
                id = id,
                vehiculoId = vehiculoId,
                codigoMaterial = codigo,
                descripcionMaterial = descripcion,
                cantidadDisponible = cantidad
            )
        }

    private fun esNodoMedidor(node: DataSnapshot): Boolean {
        if (!node.hasChildren()) return false
        val keys = node.children.mapNotNull { it.key?.lowercase(Locale.getDefault()) }
        if (keys.isEmpty()) return false
        val expected = setOf(
            "cliente",
            "calle",
            "metros",
            "poste",
            "pueblo",
            "localizacion",
            "localización",
            "medidornumber"
        )
        return keys.any { it in expected }
    }

    private fun parseMedidorSnapshot(
        snapshot: DataSnapshot,
        storageKey: String,
        fallbackNumero: String? = null
    ): MedidorEntity? {
        if (!snapshot.hasChildren()) return null
        val entity = snapshot.getValue(MedidorEntity::class.java)
        val numero = (entity?.medidorNumber?.takeIf { it.isNotBlank() }
            ?: snapshot.key?.takeIf { it.isNotBlank() }
            ?: fallbackNumero).orEmpty().trim()
        if (numero.isEmpty()) return null

        val cliente = entity?.cliente?.trim()
            ?: snapshot.stringChildAny("cliente", "Cliente")
        val calle = entity?.calle?.trim()
            ?: snapshot.stringChildAny("calle", "Calle")
        val metros = entity?.metros?.trim()
            ?: snapshot.stringChildAny("metros", "Metros")
        val poste = entity?.poste?.trim()
            ?: snapshot.stringChildAny("poste", "Poste")
        val pueblo = entity?.pueblo?.trim()
            ?: snapshot.stringChildAny("pueblo", "Pueblo")
        val localizacion = entity?.localizacion
            ?: snapshot.longChildAny("localizacion", "Localizacion", "Localización")
            ?: snapshot.stringChildAny("localizacion", "Localizacion", "Localización")?.toLongOrNull()

        val base = entity ?: MedidorEntity()
        val cleaned = base.copy(
            medidorNumber = numero,
            cliente = cliente,
            calle = calle,
            metros = metros,
            poste = poste,
            pueblo = pueblo,
            localizacion = localizacion,
            subregion = storageKey
        )
        return cleaned.takeIf { it.medidorNumber.isNotBlank() }
    }

    private fun normalizarClave(valor: String?): String? {
        if (valor.isNullOrBlank()) return null
        val normalized = Normalizer.normalize(valor, Normalizer.Form.NFD)
        val sinTildes = DIACRITIC_REGEX.replace(normalized, "")
        return NON_ALNUM_REGEX.replace(sinTildes.lowercase(Locale.getDefault()), "")
    }

    // --- META DE SINCRONIZACIÓN (compuerta de descarga incremental, AUDITORIA.md §A12) ---
    // Los nodos de técnicos/materiales/medidores NO tienen campo de fecha por registro, así que
    // no admiten el delta-sync de Averías (§A9). En su lugar, una Cloud Function mantiene un
    // único timestamp pequeño `_meta/lastUpdated` que avanza en cada alta/baja/edición del
    // catálogo. La app lee ese timestamp (unos bytes) antes de decidir si re-descarga todo el
    // catálogo. Devuelve null si el nodo `_meta` aún no existe (p. ej. antes de desplegar la
    // Cloud Function): en ese caso el llamador debe caer al comportamiento de descarga completa.
    suspend fun obtenerMetaTecnicos(): Long? = leerMetaLastUpdated(dbTecnicos, "personal")

    suspend fun obtenerMetaMateriales(): Long? = leerMetaLastUpdated(dbMaterialesIce, "materiales")

    /**
     * Medidores: `_meta` por subregión en un árbol hermano `/Medidores_meta/{claveNormalizada}`.
     * La Cloud Function escribe la clave como `normalizarClave(nodoSubregionDeMedidores)`; aquí se
     * prueban las mismas claves normalizadas candidatas que usa [obtenerReferenciaSubregion]
     * (id canónico y nombre de catálogo) hasta encontrar una que exista. Cada intento es una
     * lectura mínima de bytes: NO se descarga el árbol `/Medidores` (a diferencia de resolver el
     * nodo real, que sí lo bajaría completo). Devuelve null si aún no existe `_meta`.
     */
    suspend fun obtenerMetaMedidores(subregionId: String, subregionNombre: String? = null): Long? {
        val storageKey = subregionId.trim().takeIf { it.isNotEmpty() } ?: return null
        val lookupNombre = subregionNombre?.takeIf { it.isNotBlank() }
            ?: nombreSubregionDesdeCatalogo(subregionId)
        val candidatos = buildList {
            add(storageKey)
            lookupNombre?.let { add(it) }
        }.mapNotNull { normalizarClave(it) }.distinct()
        for (cand in candidatos) {
            val ts = try {
                anyToLong(
                    dbMedidores.child("Medidores_meta").child(cand)
                        .child("lastUpdated").get().await().value
                )
            } catch (e: Exception) {
                SyncLog.w(TAG, "[SYNC_META][medidores/$cand] no se pudo leer _meta: ${e.message}")
                null
            }
            if (ts != null) return ts
        }
        return null
    }

    private suspend fun leerMetaLastUpdated(ref: DatabaseReference, etiqueta: String): Long? {
        return try {
            val snap = ref.child("_meta").child("lastUpdated").get().await()
            anyToLong(snap.value)
        } catch (e: Exception) {
            SyncLog.w(TAG, "[SYNC_META][$etiqueta] no se pudo leer _meta/lastUpdated: ${e.message}")
            null
        }
    }

    /**
     * Vehículos SÍ tienen `updatedAt` por registro, así que su compuerta no necesita Cloud
     * Function: se lee el mayor `updatedAt` de todo el nodo con `limitToLast(1)` (un solo
     * registro). Requiere `.indexOn: "updatedAt"` en las reglas para ser barato; sin índice el
     * query sigue funcionando pero baja el nodo completo (sin ahorro, sin romper).
     */
    suspend fun obtenerVehiculosMaxUpdatedAt(): Long? {
        return try {
            val nodeName = resolveDatosGeneralesNode("vehiculos", "Vehiculos")
            val snap = dbDatosGenerales.child(nodeName)
                .orderByChild("updatedAt")
                .limitToLast(1)
                .get()
                .await()
            snap.children.firstOrNull()?.let { anyToLong(it.child("updatedAt").value) }
        } catch (e: Exception) {
            SyncLog.w(TAG, "[SYNC_META][vehiculos] no se pudo leer max updatedAt: ${e.message}")
            null
        }
    }

    private fun anyToLong(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> value.toLong()
        is Float -> value.toLong()
        is String -> value.trim().toDoubleOrNull()?.toLong()
        else -> null
    }

    // --- TÉCNICOS ---
    suspend fun obtenerTecnicos(): List<TecnicoEntity> {
        val root = dbTecnicos.get().await()
        val nodo = when {
            root.hasChild("personal") -> root.child("personal")
            else -> root
        }
        return nodo.children.mapNotNull { child ->
            val cedula = child.key?.trim().orEmpty()
            val nombre = child.child("nombre").value?.toString()?.trim().orEmpty()
            if (cedula.isBlank() || nombre.isBlank()) return@mapNotNull null
            TecnicoEntity(cedula = cedula, nombre = nombre)
        }
    }

    // --- MATERIALES ---
    suspend fun obtenerMaterialesCatalogo(): List<MaterialEntity> {
        val snap = dbMaterialesIce.get().await()
        return snap.children.mapNotNull { child ->
            val codigo = child.key?.trim().orEmpty()
            val nombre = child.child("Nombre").value?.toString()?.trim().orEmpty()
            if (codigo.isBlank() || nombre.isBlank()) return@mapNotNull null
            val unidad = child.child("Unidad").value?.toString()?.trim().orEmpty()
            MaterialEntity(
                id = codigo.hashCode().toLong(),
                codigo = codigo,
                descripcion = nombre,
                unidad = unidad
            )
        }
    }

    private fun DataSnapshot.stringChildAny(vararg names: String): String? {
        names.forEach { nombre ->
            val valor = child(nombre).value?.toString()?.trim()
            if (!valor.isNullOrEmpty()) return valor
        }
        return null
    }

    private fun DataSnapshot.longChildAny(vararg names: String): Long? {
        names.forEach { nombre ->
            val valor = child(nombre).value ?: return@forEach
            when (valor) {
                is Long -> return valor
                is Int -> return valor.toLong()
                is Double -> return valor.toLong()
                is Float -> return valor.toLong()
                else -> valor.toString().toLongOrNull()?.let { return it }
            }
        }
        return null
    }


    private fun estimatePayloadBytes(value: Any?): Long =
        value?.toString()?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L

    private fun DataSnapshot.valueAny(vararg names: String): Any? {
        names.forEach { nombre ->
            val direct = child(nombre)
            if (direct.exists()) return direct.value
        }
        val normalizedTargets = names.mapNotNull { normalizarClave(it) }.toSet()
        if (normalizedTargets.isEmpty()) return null
        children.forEach { child ->
            val keyNormalized = normalizarClave(child.key)
            if (keyNormalized != null && keyNormalized in normalizedTargets) {
                return child.value
            }
        }
        return null
    }

    private fun DataSnapshot.intValueAny(vararg names: String): Int? {
        val value = valueAny(*names) ?: return null
        return when (value) {
            is Int -> value
            is Long -> value.toInt()
            is Double -> value.toInt()
            is Float -> value.toInt()
            is String -> value.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.toInt()
            else -> value.toString().toDoubleOrNull()?.toInt()
        }
    }

    private fun DataSnapshot.doubleValueAny(vararg names: String): Double? {
        val value = valueAny(*names) ?: return null
        return when (value) {
            is Double -> value
            is Float -> value.toDouble()
            is Int -> value.toDouble()
            is Long -> value.toDouble()
            is String -> value.trim().replace(",", ".").toDoubleOrNull()
            else -> value.toString().toDoubleOrNull()
        }
    }

    private fun DataSnapshot.booleanValueAny(vararg names: String): Boolean? {
        val value = valueAny(*names) ?: return null
        return when (value) {
            is Boolean -> value
            is Int -> value != 0
            is Long -> value != 0L
            is Double -> value != 0.0
            is Float -> value != 0f
            is String -> {
                val normalized = value.trim().lowercase(Locale.getDefault())
                normalized in setOf("true", "1", "si", "sí", "yes")
            }
            else -> value.toString().trim().lowercase(Locale.getDefault()) in setOf("true", "1", "si", "sí", "yes")
        }
    }

    private fun DataSnapshot.stringValueAny(vararg names: String): String? {
        val value = valueAny(*names) ?: return null
        return value.toString()
    }

    private fun DataSnapshot.stringValueAnyTrim(vararg names: String): String? {
        return stringValueAny(*names)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun DataSnapshot.toUserEntity(): UserEntity? {
        val uid = stringValueAnyTrim("uid") ?: key?.trim().orEmpty()
        if (uid.isBlank()) return null
        return UserEntity(
            uid = uid,
            email = stringValueAnyTrim("email"),
            email_lower = stringValueAnyTrim("email_lower", "emailLower"),
            nombre = stringValueAnyTrim("nombre"),
            apellidos = stringValueAnyTrim("apellidos"),
            primerApellido = stringValueAnyTrim("primer_apellido", "primerApellido"),
            segundoApellido = stringValueAnyTrim("segundo_apellido", "segundoApellido"),
            cedula = stringValueAnyTrim("cedula"),
            region = stringValueAnyTrim("region"),
            regionNombre = stringValueAnyTrim("region_nombre", "regionNombre"),
            subregion = stringValueAnyTrim("subregion"),
            subregionNombre = stringValueAnyTrim("subregion_nombre", "subregionNombre"),
            agenciaId = stringValueAnyTrim("agencia_id", "agenciaId"),
            agencia = stringValueAnyTrim("agencia"),
            placaVehiculo = stringValueAnyTrim("placaVehiculo", "placa_vehiculo", "placa"),
            telefono = stringValueAnyTrim("telefono", "tel", "phone"),
            // No re-hidratamos la contraseña en texto plano desde Firebase (ver AUDITORIA.md §A5).
            password = null,
            fotoUrl = stringValueAnyTrim("fotoUrl", "foto_url", "foto"),
            rol = stringValueAnyTrim("rol")
        )
    }

    private fun String?.toIntLooseOrNull(): Int? {
        val cleaned = this?.trim().orEmpty()
        if (cleaned.isBlank()) return null
        cleaned.toDoubleOrNull()?.toInt()?.let { return it }
        val digits = cleaned.filter { it.isDigit() }
        return digits.toIntOrNull()
    }

    private fun generarIdLocalizacion(
        pueblo: Int,
        calle: Int,
        delPoste: Int,
        direccion: String?,
        rawKey: String?
    ): Int {
        val composite = pueblo * 100_000 + calle * 1_000 + delPoste
        if (composite != 0) return composite
        val source = buildString {
            append(pueblo)
            append('_')
            append(calle)
            append('_')
            append(delPoste)
            append('_')
            append(rawKey.orEmpty())
            append('_')
            append(direccion.orEmpty())
        }
        return source.hashCode()
    }

    private fun DataSnapshot.stringChild(name: String): String? =
        child(name).value?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}

private val DIACRITIC_REGEX = Regex("\\p{Mn}+")
private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

private const val TAG = "FirebaseSyncManager"

/** Ventana para agrupar eventos en vivo en una sola transacción de Room. */
private const val AGRUPAR_CAMBIOS_MS = 250L
