package com.Arasoftsolutions.tecniapp_ice.Database.room

import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.AtencionLuminaria
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.inferirTipoVehiculo
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasSyncState
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasRepository
import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.entities.*
import com.Arasoftsolutions.tecniapp_ice.Database.sync.Bajada
import com.Arasoftsolutions.tecniapp_ice.Database.sync.CatalogoLocal
import com.Arasoftsolutions.tecniapp_ice.Database.sync.DescargaIncremental
import com.Arasoftsolutions.tecniapp_ice.Database.sync.FirebaseSyncManager
import com.Arasoftsolutions.tecniapp_ice.Database.sync.Marcas
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SyncLog
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.firebase.auth.FirebaseAuth
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroDiarioEntity
import kotlin.random.Random
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import androidx.room.withTransaction
import org.json.JSONObject
import java.util.UUID
// Si usas transacciones, habilita esto y agrega la dependencia de room-ktx:
// import androidx.room.withTransaction

/**
 * Repositorio centralizado para exponer operaciones de lectura sobre Room
 * y para sincronizar datos desde Firebase hacia la base de datos local.
 */
data class UserScope(
    val regionId: String?,
    val subregionId: String?,
    val agenciaTag: String?,
    val vehiculoKey: String?
)

class   RoomRepository(context: Context) {

    private val db = AppDatabase.getInstance(context.applicationContext)
    private val firebase = FirebaseSyncManager(context.applicationContext)
    private val dataStore = DataStoreManager.getInstance(context.applicationContext)
    private val vehiculoDao = db.vehiculoDao()
    private val vehiculoLogDao = db.vehiculoLogDao()
    private val inventarioDao = db.inventarioDao()
    private val luminariaReparacionDao = db.luminariaReparacionDao()

    private val realtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var inventarioRealtimeListener: FirebaseSyncManager.RealtimeHandle? = null
    private var luminariasRealtimeListener: FirebaseSyncManager.RealtimeHandle? = null
    private val realtimeMutex = Mutex()
    private val inventarioMutex = Mutex()
    private val geoMutex = Mutex()

    companion object {
        private const val TAG = "RoomRepositorySync"

        /**
         * Número de pasos con progreso (`done += 100`) dentro de [syncSubregion]:
         * agencias, pueblos, localizaciones, vehículos y medidores = 5.
         * IMPORTANTE: si se agrega/quita un paso en `syncSubregion`,
         * actualizar esta constante o la barra de progreso quedará descalibrada.
         */
        const val SUBREGION_SYNC_STEPS = 5

        /**
         * Pueblos y calles no tienen `_meta`, así que no se sabe si cambiaron sin bajarlos (~1 MB).
         * Cambian muy poco: se refrescan cada semana, al pedir un pueblo sin calles o con
         * "Limpiar caché".
         */
        private const val GEO_TTL_MS = 7 * 24 * 60 * 60_000L

        /** Un pueblo que de verdad no tiene calles no debe bajar el catálogo en cada consulta. */
        private const val GEO_REINTENTO_MS = 10 * 60_000L

        /** Margen para no borrar luminarias recién creadas que aún no llegaron al servidor. */
        private const val LUMINARIA_GRACIA_MS = 24 * 60 * 60_000L

        /**
         * Id único entre teléfonos: es también la clave en Firebase. Con el autoincremental de
         * Room, dos teléfonos creaban la luminaria "1" y se sobrescribían. Cabe en 2^53, el
         * límite de enteros exactos de RTDB y JavaScript.
         */
        internal fun nuevoIdLuminaria(ahora: Long = System.currentTimeMillis()): Long =
            ahora * 1000L + Random.nextInt(1000)

        @Volatile
        private var INSTANCE: RoomRepository? = null

        /** Instancia ya creada por la aplicación, para capas sin acceso a un `Context`. */
        internal fun actual(): RoomRepository? = INSTANCE

        fun getInstance(context: Context): RoomRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: RoomRepository(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }

    fun observarTodosLosMedidores(): Flow<List<MedidorEntity>> = db.medidorDao().observarTodos()

    fun observarPueblos(subregionId: String): Flow<List<PueblosEntity>> =
        db.puebloDao().observarPorSubregion(subregionId)

    suspend fun contarPueblos(subregionId: String): Int =
        db.puebloDao().obtenerIdsPorSubregion(subregionId).size

    fun observarTodasLasLocalizaciones(): Flow<List<LocalizacionesEntity>> =
        db.localizacionDao().observarTodas()

    fun observarAgencias(regionId: String): Flow<List<AgenciaEntity>> =
        db.agenciaDao().observarPorRegion(regionId)

    fun observarAgenciasCatalogo(): Flow<List<AgenciaEntity>> =
        db.agenciaDao().observarTodas()

    fun observarVehiculos(agencia: String): Flow<List<VehiculosEntity>> =
        db.vehiculoDao().observarPorAgencia(agencia)

    fun observarVehiculosCatalogo(): Flow<List<VehiculosEntity>> =
        db.vehiculoDao().observarTodos()

    fun observarUltimoKilometraje(placa: String): Flow<Double?> {
        val placaLong = VehiculoPlacaUtils.parsePlacaLong(placa) ?: return flowOf(null)
        return vehiculoDao.observarPorPlaca(placaLong)
            .map { it?.kmActual?.takeIf { km -> km > 0.0 } ?: it?.kmActual }
    }

    fun observarTodosLosPueblos(): Flow<List<PueblosEntity>> = db.puebloDao().observarTodos()

    fun observarMateriales(): Flow<List<MaterialEntity>> =
        db.materialDao().observarMateriales()

    fun observarTecnicos(): Flow<List<TecnicoEntity>> =
        db.tecnicoDao().observarTecnicos()

    fun observarInventarioPorVehiculo(vehiculoId: Int): Flow<List<InventarioConVehiculo>> =
        inventarioDao.observarInventarioPorVehiculo(vehiculoId)

    fun observarInventarioGeneral(): Flow<List<InventarioConVehiculo>> =
        inventarioDao.observarInventarioGeneral()

    fun observarVehiculoPorPlaca(placa: Long): Flow<VehiculosEntity?> =
        vehiculoDao.observarPorPlaca(placa)

    suspend fun insertarRegistroDiario(registro: RegistroDiarioEntity) = withContext(Dispatchers.IO) {
        val vehiculoKey = resolveVehiculoKey(registro.vehiculoId)
        val uniqueId = UUID.randomUUID().toString().replace("-", "").take(12)
        val log = VehiculoLogEntity(
            logId = "diario_${vehiculoKey}_${registro.registradoEn}_$uniqueId",
            vehiculoId = vehiculoKey,
            tipo = "DIARIO",
            timestamp = registro.registradoEn,
            km = registro.valor,
            payloadJson = JSONObject()
                .put("fecha",          registro.fecha)
                .put("unidad",         registro.unidad)
                .put("registradoPor",  registro.registradoPor)
                .put("cerrado",        registro.cerrado)
                .put("kmFinal",        registro.kmFinal)
                .put("actividad",      registro.actividad)
                .put("cuenta",         registro.cuenta)
                .put("numeroCaso",     registro.numeroCaso)
                .put("lugar",          registro.lugar)
                .put("horasLaboradas", registro.horasLaboradas)
                .put("combustible",    registro.combustible)
                .put("observaciones",  registro.observaciones)
                .toString(),
            syncState = "PENDING"
        )
        addLogAndUpdateKm(log)
    }

    suspend fun addLogAndUpdateKm(log: VehiculoLogEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            vehiculoLogDao.upsert(log)
            if (log.km != null) {
                val vehiculo = vehiculoDao.buscarPorVehiculoId(log.vehiculoId)
                if (vehiculo != null) {
                    val ahora = System.currentTimeMillis()
                    // La maquinaria se mide en horas: guardarlas como kilómetros dejaba el orímetro sin avanzar.
                    vehiculoDao.upsertVehiculo(
                        if (inferirTipoVehiculo(vehiculo.tipo).usaKilometraje) {
                            vehiculo.copy(kmActual = maxOf(vehiculo.kmActual, log.km), updatedAt = ahora)
                        } else {
                            vehiculo.copy(orimetroActual = maxOf(vehiculo.orimetroActual ?: 0.0, log.km), updatedAt = ahora)
                        }
                    )
                }
            }
        }
    }

    suspend fun actualizarRegistroDiarioVehiculo(
        vehiculoId: Int,
        fecha: String,
        inicial: Double,
        final: Double?,
        cerrado: Boolean,
        kilometrajeActual: Double?,
        orimetroActual: Double?,
        registrosJson: String?
    ) = withContext(Dispatchers.IO) {
        val vehiculo = vehiculoDao.buscarPorId(vehiculoId) ?: return@withContext
        val actualizado = vehiculo.copy(
            registroFecha = fecha,
            registroInicial = inicial,
            registroFinal = final,
            registroCerrado = cerrado,
            kmActual = maxOf(vehiculo.kmActual, kilometrajeActual ?: 0.0)
                .takeIf { it > 0.0 } ?: vehiculo.kmActual,
            orimetroActual = maxOf(vehiculo.orimetroActual ?: 0.0, orimetroActual ?: 0.0)
                .takeIf { it > 0.0 } ?: vehiculo.orimetroActual,
            updatedAt = System.currentTimeMillis(),
            registrosDiariosJson = registrosJson
        )
        firebase.actualizarVehiculoCampos(actualizado.vehiculoId, mapOf(
            "kmActual" to actualizado.kmActual,
            "registroCerrado" to actualizado.registroCerrado
        ))
        vehiculoDao.insertAll(listOf(actualizado))
    }

    fun observarReparaciones(): Flow<List<LuminariaReparacionEntity>> =
        luminariaReparacionDao.observarTodas()

    fun observarRegiones(): Flow<List<RegionEntity>> = db.regionDao().observarTodas()

    fun observarSubregiones(): Flow<List<SubregionesEntity>> =
        db.subregionDao().observarTodas()

    fun observarCatalogosGenerales(): Flow<Triple<List<RegionEntity>, List<SubregionesEntity>, List<AgenciaEntity>>> =
        combine(
            observarRegiones(),
            observarSubregiones(),
            observarAgenciasCatalogo()
        ) { regiones, subregiones, agencias ->
            Triple(regiones, subregiones, agencias)
        }

    suspend fun buscarMedidorPorNumero(numero: String): MedidorEntity? =
        db.medidorDao().buscarPorNumero(numero)

    suspend fun buscarMedidorPorLocalizacion(localizacion: Long): MedidorEntity? =
        db.medidorDao().buscarPorLocalizacion(localizacion)

    suspend fun insertarMedidor(entity: MedidorEntity) {
        db.medidorDao().insertAll(listOf(entity))
    }

    suspend fun guardarMedidor(
        subregionId: String,
        subregionNombre: String?,
        medidor: MedidorEntity,
    ) = withContext(Dispatchers.IO) {
        firebase.registrarMedidorManual(subregionId, subregionNombre, medidor)
        db.medidorDao().insertAll(listOf(medidor))
    }

    suspend fun contarMedidores(subregionId: String): Int =
        db.medidorDao().contarPorSubregion(subregionId)

    suspend fun obtenerUsuario(uid: String): UserEntity? =
        db.usuarioDao().getByUid(uid)

    fun observarUsuario(uid: String): Flow<UserEntity?> =
        db.usuarioDao().observeByUid(uid)

    suspend fun saveUser(user: UserEntity) = withContext(Dispatchers.IO) {
        db.usuarioDao().upsert(user)
    }

    suspend fun buscarUsuarioPorEmail(email: String): UserEntity? = withContext(Dispatchers.IO) {
        firebase.buscarUsuarioPorEmail(email)
    }

    suspend fun buscarUsuarioPorCedula(cedula: String): UserEntity? = withContext(Dispatchers.IO) {
        firebase.buscarUsuarioPorCedula(cedula)
    }

    suspend fun buildUserScope(uid: String): UserScope = withContext(Dispatchers.IO) {
        val user = db.usuarioDao().getByUid(uid) ?: runCatching { upsertUserFromFirebase(uid) }.getOrNull()
        SyncLog.i(
            TAG,
            "[INV_DIAG][USER_SCOPE] uid=$uid placaVehiculo=${user?.placaVehiculo ?: "null"} agenciaId=${user?.agenciaId ?: "null"} agencia=${user?.agencia ?: "null"} subregion=${user?.subregion ?: "null"}"
        )
        UserScope(
            regionId = user?.region?.trim()?.takeIf { it.isNotEmpty() },
            subregionId = user?.subregion?.trim()?.takeIf { it.isNotEmpty() },
            agenciaTag = user?.agencia?.trim()?.takeIf { it.isNotEmpty() }
                ?: user?.agenciaId?.trim()?.takeIf { it.isNotEmpty() },
            vehiculoKey = user?.placaVehiculo?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    suspend fun actualizarUsuarioAdmin(user: UserEntity) = withContext(Dispatchers.IO) {
        firebase.actualizarUsuarioAdmin(user)
        db.usuarioDao().upsert(user)
    }

    suspend fun obtenerPuebloPorId(puebloId: Int): PueblosEntity? =
        db.puebloDao().buscarPorId(puebloId)

    suspend fun obtenerCallesPorPueblo(puebloId: Int): List<LocalizacionesEntity> =
        db.localizacionDao().obtenerPorPueblo(puebloId)

    /** Localizaciones a [grados] o menos de un punto (0.01 son 1,1 km). */
    suspend fun obtenerLocalizacionesCerca(lat: Double, lng: Double, grados: Double): List<LocalizacionesEntity> =
        db.localizacionDao().obtenerEnZona(lat - grados, lat + grados, lng - grados, lng + grados)

    suspend fun obtenerLocalizacionPorId(id: Long): LocalizacionesEntity? =
        db.localizacionDao().buscarPorId(id)

    suspend fun obtenerVehiculoPorId(id: Int): VehiculosEntity? = db.vehiculoDao().buscarPorId(id)

    suspend fun obtenerVehiculoPorPlaca(placa: Long): VehiculosEntity? =
        db.vehiculoDao().buscarPorPlaca(placa)

    suspend fun obtenerRegistroDiarioPorFecha(vehiculoId: Int, fecha: String): RegistroDiarioEntity? {
        val vehiculoKey = resolveVehiculoKey(vehiculoId)
        return vehiculoLogDao.findLastByTipo(vehiculoKey, "DIARIO")
            ?.toRegistroDiarioEntity(vehiculoId)
            ?.takeIf { it.fecha == fecha }
    }

    suspend fun obtenerUltimoRegistroDiario(vehiculoId: Int): RegistroDiarioEntity? {
        val vehiculoKey = resolveVehiculoKey(vehiculoId)
        return vehiculoLogDao.findLastByTipo(vehiculoKey, "DIARIO")
            ?.toRegistroDiarioEntity(vehiculoId)
    }

    suspend fun obtenerTodosRegistrosDiarios(vehiculoId: String): List<RegistroDiarioEntity> =
        withContext(Dispatchers.IO) {
            val numericId = vehiculoId.toIntOrNull()
            val vehiculoKey = if (numericId != null) resolveVehiculoKey(numericId) else vehiculoId
            vehiculoLogDao.getAll(vehiculoKey, "DIARIO").map { log ->
                log.toRegistroDiarioEntity(vehiculoKey.toIntOrNull() ?: 0)
            }
        }

    suspend fun buscarLocalizacion(
        puebloId: Int,
        calleId: Int,
        direccion: String?
    ): LocalizacionesEntity? {
        val coincidencias = db.localizacionDao().buscarPorCalle(puebloId, calleId)
        return seleccionarLocalizacion(coincidencias, direccion)
    }

    private fun seleccionarLocalizacion(
        coincidencias: List<LocalizacionesEntity>,
        direccion: String?
    ): LocalizacionesEntity? {
        if (coincidencias.isEmpty()) return null

        val direccionNormalizada = direccion?.trim()?.lowercase()
        return coincidencias.firstOrNull { loc ->
            val dir = loc.direccion.trim().lowercase()
            direccionNormalizada?.let { dir == it } ?: true
        } ?: coincidencias.first()
    }

    suspend fun guardarVehiculo(vehiculo: VehiculosEntity) = withContext(Dispatchers.IO) {
        firebase.actualizarVehiculoCampos(vehiculo.vehiculoId, mapOf(
            // Sin kilometraje ni ETM: administración edita la ficha y pisaría lecturas más nuevas.
            "placa" to vehiculo.placaRaw,
            "tipo" to vehiculo.tipo,
            "subregion" to vehiculo.subregion,
            "agencia" to vehiculo.agencia
        ))
        db.vehiculoDao().insertAll(listOf(vehiculo))
    }

    suspend fun eliminarVehiculo(id: Int) = withContext(Dispatchers.IO) {
        // `id` es un hash local de la placa; en Firebase el nodo se llama como la placa.
        val vehiculo = db.vehiculoDao().buscarPorId(id)
        firebase.eliminarVehiculo(
            listOfNotNull(
                vehiculo?.vehiculoId,
                vehiculo?.placaRaw,
                vehiculo?.placa?.takeIf { it != 0L }?.toString(),
                id.toString()
            )
        )
        db.vehiculoDao().eliminarPorId(id)
    }

    suspend fun guardarLocalizacion(localizacion: LocalizacionesEntity) = withContext(Dispatchers.IO) {
        firebase.guardarLocalizacion(localizacion)
        db.localizacionDao().insertAll(listOf(localizacion))
    }

    suspend fun eliminarLocalizacion(id: Int) = withContext(Dispatchers.IO) {
        firebase.eliminarLocalizacion(id)
        db.localizacionDao().eliminarPorId(id)
    }

    suspend fun ajustarInventario(
        vehiculoId: Int,
        codigo: String,
        descripcion: String,
        delta: Double
    ) = withContext(Dispatchers.IO) {
        val codigoLimpio = codigo.trim()
        if (codigoLimpio.isEmpty() || delta == 0.0) return@withContext
        val vehiculoKey = resolveVehiculoKey(vehiculoId)
        // Leer-modificar-escribir: sin exclusión, dos ajustes simultáneos perdían uno.
        inventarioMutex.withLock {
            val existente = inventarioDao.obtenerItem(vehiculoId, codigoLimpio)
            val nuevaCantidad = (existente?.cantidadDisponible ?: 0.0) + delta
            if (nuevaCantidad <= 0) {
                existente?.let { inventarioDao.eliminarPorId(it.id) }
                firebase.eliminarInventarioItem(vehiculoKey, codigoLimpio)
            } else {
                val item = InventarioItemEntity(
                    id = existente?.id ?: 0L,
                    vehiculoId = vehiculoId,
                    codigoMaterial = codigoLimpio,
                    descripcionMaterial = descripcion.ifBlank { existente?.descripcionMaterial ?: codigoLimpio },
                    cantidadDisponible = nuevaCantidad
                )
                inventarioDao.upsert(item)
                firebase.sumarInventario(vehiculoKey, item, delta)
            }
        }
    }

    /**
     * Deja el inventario local de un vehículo igual al remoto. El `id` remoto es el autoincremental
     * de otro teléfono: insertarlo tal cual reemplazaba en Room un material distinto.
     */
    private suspend fun aplicarInventarioRemoto(vehiculoId: Int, remotos: List<InventarioItemEntity>) {
        inventarioMutex.withLock {
            db.withTransaction {
                val locales = inventarioDao.obtenerPorVehiculo(vehiculoId).associateBy { it.codigoMaterial }
                val codigosRemotos = remotos.mapTo(HashSet()) { it.codigoMaterial.trim() }
                locales.values.filter { it.codigoMaterial.trim() !in codigosRemotos }
                    .forEach { inventarioDao.eliminarPorId(it.id) }
                val cambios = remotos.map { remoto ->
                    remoto.copy(
                        id = locales[remoto.codigoMaterial]?.id ?: 0L,
                        vehiculoId = vehiculoId
                    )
                }.filter { it != locales[it.codigoMaterial] }
                if (cambios.isNotEmpty()) inventarioDao.insertAll(cambios)
            }
        }
    }

    suspend fun eliminarInventarioItem(id: Long) = withContext(Dispatchers.IO) {
        val item = inventarioDao.obtenerItemPorId(id)
        inventarioDao.eliminarPorId(id)
        item?.let { firebase.eliminarInventarioItem(resolveVehiculoKey(it.vehiculoId), it.codigoMaterial) }
    }

    suspend fun cargarInventarioDesdeCsv(
        vehiculoId: Int,
        items: List<Pair<String, Double>>
    ) = withContext(Dispatchers.IO) {
        cargarInventarioDesdeLista(vehiculoId, items)
    }

    suspend fun cargarInventarioDesdeLista(
        vehiculoId: Int,
        items: List<Pair<String, Double>>
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        // Todo o nada: un fallo a mitad de la carga dejaba el camión con el inventario incompleto.
        val inventarioActualizado = inventarioMutex.withLock {
            db.withTransaction {
                inventarioDao.eliminarPorVehiculo(vehiculoId)
                items
                    .filter { it.second > 0 && it.first.isNotBlank() }
                    .forEach { (codigo, cantidad) ->
                        val descripcion = db.materialDao().obtenerPorCodigo(codigo)?.descripcion ?: codigo
                        inventarioDao.upsert(
                            InventarioItemEntity(
                                vehiculoId = vehiculoId,
                                codigoMaterial = codigo.trim(),
                                descripcionMaterial = descripcion,
                                cantidadDisponible = cantidad
                            )
                        )
                    }
                inventarioDao.obtenerPorVehiculo(vehiculoId)
            }
        }
        firebase.guardarInventarioVehiculo(resolveVehiculoKey(vehiculoId), vehiculoId, inventarioActualizado)
    }

    suspend fun obtenerCodigosMateriales(codigos: Set<String>): Set<String> = withContext(Dispatchers.IO) {
        if (codigos.isEmpty()) return@withContext emptySet()
        db.materialDao().obtenerCodigos(codigos.toList()).toSet()
    }

    suspend fun registrarReparacionLuminaria(
        vehiculoId: Int,
        localizacion: String,
        materiales: List<com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialUso>,
        estado: com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado,
        ejecutorNombre: String,
        ejecutorCedula: String?,
        cliente: String? = null,
        contacto: String? = null,
        observaciones: String? = null,
        atencion: AtencionLuminaria? = null
    ) = withContext(Dispatchers.IO) {
        val ahora = System.currentTimeMillis()
        val fechaReparacion = if (estado == com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.REPARADA) {
            atencion?.fin ?: ahora
        } else {
            null
        }
        val reparacion = LuminariaReparacionEntity(
            id = nuevoIdLuminaria(ahora),
            vehiculoId = vehiculoId,
            localizacion = localizacion,
            cliente = cliente?.trim()?.ifBlank { null },
            contacto = contacto?.trim()?.ifBlank { null },
            observaciones = observaciones?.trim()?.ifBlank { null },
            materialesJson = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
                .toJson(materiales),
            estado = estado.name,
            ejecutorNombre = ejecutorNombre,
            ejecutorCedula = ejecutorCedula,
            fechaRegistro = ahora,
            fechaCarga = ahora,
            fechaReparacion = fechaReparacion,
            horaInicio = atencion?.inicio,
            tecnicosJson = atencion?.tecnicosJson
        )
        luminariaReparacionDao.insertar(reparacion)
        val agencia = db.vehiculoDao().buscarPorId(vehiculoId)?.agencia
        firebase.guardarReparacionLuminaria(reparacion, agencia)
        materiales.forEach { material ->
            ajustarInventario(vehiculoId, material.codigo, material.descripcion, -material.cantidad)
        }
    }

    suspend fun registrarLuminariasPendientes(
        vehiculoId: Int,
        registros: List<com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaCsvRegistro>,
        ejecutorNombre: String,
        ejecutorCedula: String?
    ) = withContext(Dispatchers.IO) {
        if (registros.isEmpty()) return@withContext
        val agencia = db.vehiculoDao().buscarPorId(vehiculoId)?.agencia
        registros
            .mapNotNull { it.localizacion.trim().takeIf(String::isNotEmpty)?.let { loc -> it.copy(localizacion = loc) } }
            .forEach { registro ->
                val existente = luminariaReparacionDao.obtenerPorLocalizacionYEstado(
                    registro.localizacion,
                    com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.PENDIENTE.name,
                    vehiculoId
                )
                val cliente = registro.cliente?.trim().takeIf { !it.isNullOrEmpty() }
                val contacto = registro.contacto?.trim().takeIf { !it.isNullOrEmpty() }
                val observaciones = registro.observaciones?.trim().takeIf { !it.isNullOrEmpty() }
                if (existente != null) {
                    val actualizado = existente.copy(
                        cliente = existente.cliente ?: cliente,
                        contacto = existente.contacto ?: contacto,
                        observaciones = existente.observaciones ?: observaciones
                    )
                    if (actualizado != existente) {
                        luminariaReparacionDao.actualizar(actualizado)
                        firebase.guardarReparacionLuminaria(actualizado, agencia)
                    }
                    return@forEach
                }
                val ahora = System.currentTimeMillis()
                val reparacion = LuminariaReparacionEntity(
                    id = nuevoIdLuminaria(ahora),
                    vehiculoId = vehiculoId,
                    localizacion = registro.localizacion,
                    cliente = cliente,
                    contacto = contacto,
                    observaciones = observaciones,
                    materialesJson = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
                        .toJson(emptyList()),
                    estado = com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.PENDIENTE.name,
                    ejecutorNombre = ejecutorNombre,
                    ejecutorCedula = ejecutorCedula,
                    fechaRegistro = ahora,
                    fechaCarga = ahora
                )
                luminariaReparacionDao.insertar(reparacion)
                firebase.guardarReparacionLuminaria(reparacion, agencia)
            }
    }

    suspend fun eliminarReparacionLuminaria(id: Long) = withContext(Dispatchers.IO) {
        val reparacion = luminariaReparacionDao.obtenerPorId(id) ?: return@withContext
        luminariaReparacionDao.eliminar(id)
        val agencia = db.vehiculoDao().buscarPorId(reparacion.vehiculoId)?.agencia
        firebase.eliminarReparacionLuminaria(id, agencia)
        val materiales = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
            .fromJson(reparacion.materialesJson)
        materiales.forEach { material ->
            ajustarInventario(
                vehiculoId = reparacion.vehiculoId,
                codigo = material.codigo,
                descripcion = material.descripcion,
                delta = material.cantidad
            )
        }
    }

    suspend fun marcarReparacionLuminariaPendiente(id: Long) = withContext(Dispatchers.IO) {
        val reparacion = luminariaReparacionDao.obtenerPorId(id) ?: return@withContext
        if (com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.fromRaw(reparacion.estado) !=
            com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.REPARADA
        ) {
            return@withContext
        }
        val materialesPrevios = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
            .fromJson(reparacion.materialesJson)
        val actualizado = reparacion.copy(
            estado = com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.PENDIENTE.name,
            materialesJson = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
                .toJson(emptyList()),
            fechaReparacion = null,
            horaInicio = null,
            tecnicosJson = null
        )
        luminariaReparacionDao.actualizar(actualizado)
        val agencia = db.vehiculoDao().buscarPorId(reparacion.vehiculoId)?.agencia
        firebase.guardarReparacionLuminaria(actualizado, agencia)
        materialesPrevios.forEach { material ->
            ajustarInventario(
                vehiculoId = reparacion.vehiculoId,
                codigo = material.codigo,
                descripcion = material.descripcion,
                delta = material.cantidad
            )
        }
    }

    suspend fun obtenerReparacionLuminaria(id: Long): LuminariaReparacionEntity? = withContext(Dispatchers.IO) {
        luminariaReparacionDao.obtenerPorId(id)
    }

    suspend fun actualizarVehiculoLuminaria(id: Long, nuevoVehiculoId: Int) = withContext(Dispatchers.IO) {
        val reparacion = luminariaReparacionDao.obtenerPorId(id) ?: return@withContext
        if (reparacion.vehiculoId == nuevoVehiculoId) return@withContext
        val agenciaAnterior = db.vehiculoDao().buscarPorId(reparacion.vehiculoId)?.agencia
        val agenciaNueva = db.vehiculoDao().buscarPorId(nuevoVehiculoId)?.agencia
        val actualizado = reparacion.copy(vehiculoId = nuevoVehiculoId)
        luminariaReparacionDao.actualizar(actualizado)
        if (!agenciaAnterior.equals(agenciaNueva, ignoreCase = true)) {
            firebase.eliminarReparacionLuminaria(id, agenciaAnterior)
        }
        firebase.guardarReparacionLuminaria(actualizado, agenciaNueva)
    }

    suspend fun actualizarReparacionLuminaria(
        id: Long,
        nuevaLocalizacion: String,
        nuevosMateriales: List<com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialUso>,
        nuevoEstado: com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado,
        nuevoEjecutorNombre: String,
        nuevoEjecutorCedula: String?,
        nuevoCliente: String? = null,
        nuevoContacto: String? = null,
        nuevasObservaciones: String? = null,
        atencion: AtencionLuminaria? = null
    ) = withContext(Dispatchers.IO) {
        val reparacion = luminariaReparacionDao.obtenerPorId(id) ?: return@withContext
        val materialesPrevios = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
            .fromJson(reparacion.materialesJson)
        val mapPrevio = materialesPrevios.associateBy({ it.codigo }, { it })
        val mapNuevo = nuevosMateriales.associateBy({ it.codigo }, { it })
        val todosCodigos = (mapPrevio.keys + mapNuevo.keys).toSet()
        val fechaReparacion = if (nuevoEstado == com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado.REPARADA) {
            atencion?.fin ?: reparacion.fechaReparacion ?: System.currentTimeMillis()
        } else {
            reparacion.fechaReparacion
        }
        val agencia = db.vehiculoDao().buscarPorId(reparacion.vehiculoId)?.agencia
        val entidadActualizada = reparacion.copy(
            localizacion = nuevaLocalizacion,
            cliente = nuevoCliente?.trim()?.ifBlank { null } ?: reparacion.cliente,
            contacto = nuevoContacto?.trim()?.ifBlank { null } ?: reparacion.contacto,
            observaciones = nuevasObservaciones?.trim()?.ifBlank { null } ?: reparacion.observaciones,
            materialesJson = com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LuminariaMaterialSerializer
                .toJson(nuevosMateriales),
            estado = nuevoEstado.name,
            ejecutorNombre = nuevoEjecutorNombre,
            ejecutorCedula = nuevoEjecutorCedula,
            fechaReparacion = fechaReparacion,
            horaInicio = atencion?.inicio ?: reparacion.horaInicio,
            tecnicosJson = atencion?.tecnicosJson ?: reparacion.tecnicosJson
        )
        luminariaReparacionDao.actualizar(entidadActualizada)
        firebase.guardarReparacionLuminaria(entidadActualizada, agencia)
        todosCodigos.forEach { codigo ->
            val anterior = mapPrevio[codigo]
            val nuevo = mapNuevo[codigo]
            val deltaCantidad = (nuevo?.cantidad ?: 0.0) - (anterior?.cantidad ?: 0.0)
            if (deltaCantidad != 0.0) {
                ajustarInventario(
                    vehiculoId = reparacion.vehiculoId,
                    codigo = codigo,
                    descripcion = nuevo?.descripcion ?: anterior?.descripcion.orEmpty(),
                    delta = -deltaCantidad
                )
            }
        }
    }

    suspend fun eliminarMedidor(
        subregionId: String,
        subregionNombre: String?,
        numero: String,
    ) = withContext(Dispatchers.IO) {
        firebase.eliminarMedidor(subregionId, subregionNombre, numero)
        db.medidorDao().eliminarPorNumero(numero)
    }

    // ----- Sincronización -----

    private val incremental = DescargaIncremental(object : Marcas {
        override suspend fun leer(nombre: String) = dataStore.getSyncMeta(nombre)
        override suspend fun poner(nombre: String, valor: Long) = dataStore.setSyncMeta(nombre, valor)
    })

    /** Baja solo los cambios si ya hubo una descarga completa; si no, ejecuta [completa]. */
    private suspend fun descargarVehiculos(
        metaKey: String,
        hayLocales: Boolean,
        completa: suspend () -> List<VehiculosEntity>
    ): List<VehiculosEntity> {
        val ultimo = dataStore.getSyncMeta(metaKey)
        // `updatedAt` mezcla hora del servidor y de teléfonos: se solapa un día.
        return if (hayLocales && ultimo > 0L) firebase.obtenerVehiculosDesde(ultimo - 24 * 60 * 60_000L)
        else completa()
    }

    /** Los vehículos llevan `updatedAt`: basta comparar el mayor con el último aplicado. */
    private suspend fun hayVehiculosNuevos(metaName: String, remoteTs: Long?, hayDatosLocales: Boolean): Boolean =
        remoteTs == null || !hayDatosLocales || remoteTs > dataStore.getSyncMeta(metaName)

    suspend fun syncTecnicos(): Bajada = withContext(Dispatchers.IO) {
        val dao = db.tecnicoDao()
        incremental.actualizar("tecnicos", firebase.catalogoTecnicos(), object : CatalogoLocal<TecnicoEntity> {
            override suspend fun claves() = dao.cedulas().toSet()
            override suspend fun guardar(filas: List<TecnicoEntity>) = dao.insertAll(filas)
            override suspend fun quitar(claves: List<String>) = claves.chunked(500).forEach { dao.eliminar(it) }
        }) {
            val tecnicos = firebase.obtenerTecnicos()
            if (tecnicos.isNotEmpty()) dao.insertAll(tecnicos)
            Bajada(estimateBytes(tecnicos), tecnicos.size)
        }
    }

    suspend fun syncMateriales(): Bajada = withContext(Dispatchers.IO) {
        val dao = db.materialDao()
        incremental.actualizar("materiales", firebase.catalogoMateriales(), object : CatalogoLocal<MaterialEntity> {
            override suspend fun claves() = dao.codigos().toSet()
            override suspend fun guardar(filas: List<MaterialEntity>) = dao.insertAll(filas)
            override suspend fun quitar(claves: List<String>) = claves.chunked(500).forEach { dao.eliminar(it) }
        }) {
            val materiales = firebase.obtenerMaterialesCatalogo()
            if (materiales.isNotEmpty()) dao.insertAll(materiales)
            Bajada(estimateBytes(materiales), materiales.size)
        }
    }

    suspend fun syncInventarioVehiculo(vehiculoId: Int, vehiculoKey: String): Long = withContext(Dispatchers.IO) {
        // Con la suscripción activa los datos ya están al día: no volver a bajarlos.
        if (inventarioRealtimeListener != null) return@withContext 0L
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val scope = uid?.let { buildUserScope(it) } ?: UserScope(
            regionId = null,
            subregionId = null,
            agenciaTag = null,
            vehiculoKey = vehiculoKey.trim().takeIf { it.isNotEmpty() }
        )
        SyncLog.i(TAG, "[INV_DIAG][SYNC_INVENTARIO] start uid=${uid ?: "null"} vehiculoIdInput=$vehiculoId")

        val vehiculoLocal = resolveVehiculoLocal(scope)
        if (vehiculoLocal == null) {
            SyncLog.w(TAG, "[INV_DIAG][SYNC_INVENTARIO_SKIP] reason=vehiculo_local_not_resolved uid=${uid ?: "null"}")
            return@withContext 0L
        }
        val vehiculoIdLocal = vehiculoLocal.id
        SyncLog.i(
            TAG,
            "[INV_DIAG][SYNC_INVENTARIO] vehiculo_local_resolved vehiculoIdLocal=$vehiculoIdLocal vehiculoKeyLength=${vehiculoLocal.vehiculoId.length}"
        )

        val candidates = buildInventarioKeyCandidates(scope, vehiculoLocal)
        val (selectedKey, inventario) = fetchInventarioForCandidates(vehiculoIdLocal, candidates)
        if (inventario.isEmpty()) {
            SyncLog.i(
                TAG,
                "[INV_DIAG][SYNC_INVENTARIO_SKIP] reason=no_remote_items vehiculoIdLocal=$vehiculoIdLocal selectedKey=${selectedKey ?: "none"} items=0"
            )
            SyncLog.i(
                TAG,
                "[SYNC_INVENTARIO] Sin datos remotos para vehiculoIdLocal=$vehiculoIdLocal; se omite fallback global para evitar descargas masivas"
            )
            return@withContext 0L
        }
        SyncLog.i(TAG, "[INV_DIAG][SYNC_INVENTARIO] fetch_success vehiculoIdLocal=$vehiculoIdLocal selectedKey=${selectedKey ?: "none"} remoteItems=${inventario.size}")
        val bytes = estimateBytes(inventario)

        aplicarInventarioRemoto(vehiculoIdLocal, inventario)
        bytes
    }

    private suspend fun fetchInventarioForCandidates(
        vehiculoIdLocal: Int,
        candidates: List<String>
    ): Pair<String?, List<InventarioItemEntity>> {
        if (candidates.isEmpty()) {
            SyncLog.w(TAG, "[INV_DIAG][FETCH_CANDIDATES] vehiculoIdLocal=$vehiculoIdLocal reason=no_candidates")
            return null to emptyList()
        }
        candidates.forEachIndexed { index, candidate ->
            SyncLog.i(
                TAG,
                "[INV_DIAG][FETCH_CANDIDATES] vehiculoIdLocal=$vehiculoIdLocal attempt=${index + 1}/${candidates.size} keyLength=${candidate.length}"
            )
            val items = firebase.obtenerInventarioDeVehiculo(candidate)
            if (items.isNotEmpty()) {
                SyncLog.i(
                    TAG,
                    "[INV_DIAG][FETCH_CANDIDATES] vehiculoIdLocal=$vehiculoIdLocal selectedAttempt=${index + 1} keyLength=${candidate.length} items=${items.size}"
                )
                return candidate to items
            }
            SyncLog.i(
                TAG,
                "[INV_DIAG][FETCH_CANDIDATES] vehiculoIdLocal=$vehiculoIdLocal emptyAttempt=${index + 1} keyLength=${candidate.length}"
            )
        }
        SyncLog.w(TAG, "[INV_DIAG][FETCH_CANDIDATES] vehiculoIdLocal=$vehiculoIdLocal result=no_items")
        return null to emptyList()
    }

    suspend fun syncLuminariasAgencia(agencia: String): Long = withContext(Dispatchers.IO) {
        val agenciaValue = agencia.trim()
        if (agenciaValue.isEmpty()) {
            SyncLog.w(TAG, "[LUM_ROOM][SKIP_REASON] reason=agencia_blank")
            return@withContext 0L
        }
        if (luminariasRealtimeListener != null) return@withContext 0L
        SyncLog.i(TAG, "[LUM_ROOM][FETCH_START] agencia=$agenciaValue")
        val reparaciones = firebase.obtenerLuminariasPorAgencia(agenciaValue)
        SyncLog.i(TAG, "[LUM_ROOM][FETCH_RESULT] agencia=$agenciaValue reparaciones=${reparaciones.size}")
        val duplicateCount = reparaciones
            .groupBy { it.id }
            .values
            .sumOf { bucket -> (bucket.size - 1).coerceAtLeast(0) }
        SyncLog.i(TAG, "[LUM_ROOM][DUPLICATE_COUNT] agencia=$agenciaValue duplicates=$duplicateCount")
        if (reparaciones.isEmpty()) {
            SyncLog.i(TAG, "[LUM_ROOM][SKIP_REASON] reason=no_remote_data agencia=$agenciaValue")
            return@withContext 0L
        }
        val bytes = estimateBytes(reparaciones)
        // Swap atómico: eliminar registros locales de la agencia e insertar los remotos en una sola transacción.
        db.withTransaction {
            luminariaReparacionDao.eliminarPorAgencia(agenciaValue, System.currentTimeMillis() - LUMINARIA_GRACIA_MS)
            luminariaReparacionDao.insertarTodas(reparaciones)
        }
        SyncLog.i(TAG, "[LUM_ROOM][SYNC_ATOMIC] agencia=$agenciaValue synced=${reparaciones.size}")
        val totalLocal = luminariaReparacionDao.contar()
        SyncLog.i(TAG, "[LUM_ROOM][POST_SYNC_TOTAL] agencia=$agenciaValue totalLocal=$totalLocal")
        bytes
    }

    private suspend fun resolveVehiculoLocal(scope: UserScope): VehiculoEntity? {
        val rawKey = scope.vehiculoKey?.trim().orEmpty()
        if (rawKey.isBlank()) {
            SyncLog.w(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] fail method=none reason=vehiculoKey_blank")
            return null
        }

        rawKey.toIntOrNull()?.let { numericId ->
            db.vehiculoDao().buscarPorId(numericId)?.let { vehiculo ->
                SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] success method=vehiculoId_int vehiculoId=${vehiculo.id}")
                return vehiculo
            }
            SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] miss method=vehiculoId_int value=$numericId")
        }

        db.vehiculoDao().buscarPorVehiculoId(rawKey)?.let { vehiculo ->
            SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] success method=placaRaw vehiculoId=${vehiculo.id}")
            return vehiculo
        }
        SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] miss method=placaRaw")

        rawKey.toLongOrNull()?.let { placaLong ->
            db.vehiculoDao().buscarPorPlaca(placaLong)?.let { vehiculo ->
                SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] success method=placa_long vehiculoId=${vehiculo.id}")
                return vehiculo
            }
            SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] miss method=placa_long value=$placaLong")
        }

        db.vehiculoDao().buscarPorVehiculoId(rawKey)?.let { vehiculo ->
            SyncLog.i(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] success method=placaVehiculo_usuario vehiculoId=${vehiculo.id}")
            return vehiculo
        }

        SyncLog.w(TAG, "[INV_DIAG][RESOLVE_VEHICULO_LOCAL] fail method=all keyLength=${rawKey.length}")
        return null
    }

    private fun buildInventarioKeyCandidates(
        scope: UserScope,
        vehiculo: VehiculoEntity?
    ): List<String> {
        val ordered = listOf(
            vehiculo?.vehiculoId,
            vehiculo?.placaRaw,
            vehiculo?.placa?.takeIf { it > 0L }?.toString(),
            scope.vehiculoKey
        )
        val deduped = linkedSetOf<String>()
        ordered.forEach { raw ->
            val candidate = raw?.trim().orEmpty()
            if (candidate.isNotEmpty()) {
                deduped.add(candidate)
            }
        }
        val candidates = deduped.toList()
        SyncLog.i(
            TAG,
            "[INV_DIAG][KEY_CANDIDATES] count=${candidates.size} order=vehiculoId>placaRaw>placaLong>scopeKey lengths=${candidates.map { it.length }}"
        )
        return candidates
    }

    private suspend fun resolveVehiculoKey(vehiculoId: Int): String {
        val vehiculo = db.vehiculoDao().buscarPorId(vehiculoId)
        return vehiculo?.vehiculoId?.takeIf { it.isNotBlank() }
            ?: vehiculo?.placaRaw?.takeIf { it.isNotBlank() }
            ?: vehiculo?.placa?.takeIf { it != 0L }?.toString()
            ?: vehiculoId.toString()
    }

    /**
     * Pone al día pueblos y calles de la subregión, sin tocar medidores ni vehículos. Con [faltante]
     * se reintenta antes, porque la consulta de un pueblo no encontró calles. Un fallo de red se
     * propaga y deja intacto lo guardado.
     */
    suspend fun actualizarPueblosYCalles(subregionId: String, faltante: Boolean = false): Bajada =
        geoMutex.withLock {
            withContext(Dispatchers.IO) {
                val subregion = SubregionNormalizer.canonicalIdOrSelf(subregionId)
                    ?: throw IllegalArgumentException("Subregión inválida: $subregionId")
                val metaKey = "geo2_$subregion"
                val pueblosLocales = db.puebloDao().obtenerIdsPorSubregion(subregion).toSet()
                val hayLocal = pueblosLocales.isNotEmpty() && db.localizacionDao().contarPorPueblos(pueblosLocales.toList()) > 0
                val antiguedad = System.currentTimeMillis() - dataStore.getSyncMeta(metaKey)
                val remoto = firebase.catalogoCalles()
                val cambio = remoto.ultimoCambio()
                val alDia = hayLocal && when {
                    cambio != null && cambio <= dataStore.getSyncMeta("calles_$subregion") -> true
                    faltante -> antiguedad in 0..GEO_REINTENTO_MS
                    // Sin registro de cambios no se sabe si algo cambió sin bajarlo (~1 MB).
                    cambio == null -> antiguedad in 0..GEO_TTL_MS
                    else -> false
                }
                if (alDia) return@withContext Bajada.NADA

                suspend fun completa(): Bajada {
                    val pueblos = firebase.obtenerPueblosPorSubregion(subregion)
                    if (pueblos.isNotEmpty()) db.puebloDao().insertAll(pueblos)
                    val ids = (pueblos.map { it.id } + pueblosLocales).distinct()
                    val calles = firebase.obtenerLocalizacionesPorPueblos(ids, subregion)
                    if (calles.isNotEmpty()) {
                        db.localizacionDao().reemplazar(ids, calles)
                        dataStore.setSyncMeta(metaKey, System.currentTimeMillis())
                    }
                    return Bajada(estimateBytes(pueblos) + estimateBytes(calles), calles.size)
                }
                if (!hayLocal || faltante || cambio == null) return@withContext completa().also {
                    if (cambio != null && it.cambios > 0) dataStore.setSyncMeta("calles_$subregion", cambio)
                }

                // Las calles antiguas no guardan su clave: un borrado obliga a bajarlas todas.
                incremental.actualizar("calles_$subregion", remoto, object : CatalogoLocal<LocalizacionesEntity> {
                    override suspend fun claves() = setOf("hay")
                    override suspend fun guardar(filas: List<LocalizacionesEntity>) = db.localizacionDao().insertAll(
                        filas.filter { it.calle != 0 && it.pueblo in pueblosLocales }.map { it.copy(subregion = subregion) }
                    )
                    override suspend fun quitar(claves: List<String>) = Unit
                }, clavesComparables = false) { completa() }
            }
        }

    suspend fun syncSubregion(
        subregionId: String,
        progress: (done: Int, total: Int, msg: String?, downloadedBytes: Long) -> Unit = { _, _, _, _ -> }
    ): Bajada = withContext(Dispatchers.IO) {
        val total = SUBREGION_SYNC_STEPS * 100
        var done = 0
        var downloadedBytes = 0L
        var cambios = 0
        val syncStartedAt = System.currentTimeMillis()
        SyncLog.i(TAG, "[SYNC_SUBREGION] start subregion=$subregionId totalSteps=$total")

        val canonicalSubregion = SubregionNormalizer.canonicalIdOrSelf(subregionId)
            ?: throw IllegalArgumentException("Subregión inválida: $subregionId")
        SyncLog.i(TAG, "[SYNC_SUBREGION] canonicalSubregion=$canonicalSubregion")

        val agencias = firebase.obtenerAgenciasPorSubregion(canonicalSubregion)
        downloadedBytes += estimateBytes(agencias)
        if (agencias.isNotEmpty()) {
            val localesAgencias = db.agenciaDao().getAll()
                .filter { it.subregion.equals(canonicalSubregion, ignoreCase = true) }
                .associateBy { it.id }
            val agenciasNuevasOCambiadas = agencias.filter { remoto ->
                val local = localesAgencias[remoto.id]
                local == null || local != remoto
            }
            cambios += agenciasNuevasOCambiadas.size
            if (agenciasNuevasOCambiadas.isNotEmpty()) {
                db.agenciaDao().insertAll(agenciasNuevasOCambiadas)
            }
        }
        done += 100
        progress(done, total, "Revisando agencias…", downloadedBytes)
        SyncLog.i(TAG, "[SYNC_SUBREGION] step=$done/$total source=datos_generales/agencias count=${agencias.size} bytes=$downloadedBytes")

        actualizarPueblosYCalles(canonicalSubregion).let { downloadedBytes += it.bytes; cambios += it.cambios }
        done += 200
        progress(done, total, "Revisando pueblos y calles…", downloadedBytes)

        // Compuerta incremental de vehículos: solo re-descarga la subregión
        // si el mayor `updatedAt` remoto avanzó desde el último sync. Clave por subregión para no
        // invalidar unas subregiones por cambios en otras.
        val vehiculoMetaKey = "vehiculos_sub_$canonicalSubregion"
        val vehiculosRemoteTs = firebase.obtenerVehiculosMaxUpdatedAt()
        val hayVehiculosLocales = db.vehiculoDao().getAll().isNotEmpty()
        if (hayVehiculosNuevos(vehiculoMetaKey, vehiculosRemoteTs, hayVehiculosLocales)) {
            val vehiculosRemotos = descargarVehiculos(vehiculoMetaKey, hayVehiculosLocales) {
                firebase.obtenerVehiculosPorSubregion(canonicalSubregion)
            }
            val vehiculos = deduplicarVehiculos(vehiculosRemotos)
            downloadedBytes += estimateBytes(vehiculos)
            val vehiculosCombinados = combinarVehiculosConLocales(vehiculos)
            val vehiculosLocales = db.vehiculoDao().getAll().toSet()
            val vehiculosCambiados = vehiculosCombinados.filter { it !in vehiculosLocales }
            if (vehiculosCambiados.isNotEmpty()) db.vehiculoDao().insertAll(vehiculosCambiados)
            cambios += vehiculosCambiados.size
            vehiculosRemoteTs?.let { dataStore.setSyncMeta(vehiculoMetaKey, it) }
            SyncLog.i(TAG, "[SYNC_SUBREGION] step=vehiculos source=datos_generales/vehiculos count=${vehiculosCombinados.size} bytes=$downloadedBytes")
        } else {
            SyncLog.i(TAG, "[SYNC_META] vehiculos subregion=$canonicalSubregion sin cambios (remoteTs=$vehiculosRemoteTs) — se omite descarga")
        }
        done += 100
        progress(done, total, "Revisando vehículos…", downloadedBytes)

        // Los medidores son lo más pesado (18 MB en Guápiles): solo se bajan los nuevos y los que
        // cambiaron. "Actualizar catálogo de medidores" fuerza la descarga completa.
        progress(done, total, "Revisando medidores…", downloadedBytes)
        val medidores = firebase.catalogoMedidores(canonicalSubregion)?.let { remoto ->
            val dao = db.medidorDao()
            incremental.actualizar("medidores_$canonicalSubregion", remoto, object : CatalogoLocal<MedidorEntity> {
                override suspend fun claves() = dao.obtenerNumerosPorSubregion(canonicalSubregion).toSet()
                override suspend fun guardar(filas: List<MedidorEntity>) = dao.insertAll(filas)
                override suspend fun quitar(claves: List<String>) = claves.chunked(500).forEach { dao.eliminarPorNumeros(it) }
            }, avance = { hechas, objetivo, b ->
                progress(done + progressUnitsForMedidores(hechas, objetivo), total, "Medidores que faltaban: $hechas de $objetivo", downloadedBytes + b)
            }) {
                val (b, cantidad) = descargarMedidoresSubregion(canonicalSubregion, 0L) { mTotal, objetivo, _, b ->
                    progress(done + progressUnitsForMedidores(mTotal, objetivo), total, "Primera descarga de medidores: $mTotal de $objetivo", downloadedBytes + b)
                }
                Bajada(b, cantidad)
            }
        } ?: Bajada.NADA
        downloadedBytes += medidores.bytes
        cambios += medidores.cambios
        done += 100
        progress(done, total, "Revisando medidores…", downloadedBytes)
        SyncLog.i(TAG, "[SYNC_SUBREGION] completed subregion=$canonicalSubregion cambios=$cambios totalBytes=$downloadedBytes tookMs=${System.currentTimeMillis()-syncStartedAt}")
        Bajada(downloadedBytes, cambios)
    }

    /**
     * Descarga forzada (borra local + re-baja por lotes) del catálogo de medidores de una
     * subregión. La usan la primera descarga de [syncSubregion] y el botón
     * manual [actualizarCatalogoMedidores]. Devuelve (bytesAcumulados, cantidadDeMedidores).
     * [onBatchProgress] recibe (medidoresTotal, objetivo, elapsedText, bytesAcumulados) por lote.
     */
    private suspend fun descargarMedidoresSubregion(
        canonicalSubregion: String,
        bytesPrevios: Long,
        onBatchProgress: (medidoresTotal: Int, objetivo: Int, elapsed: String, bytes: Long) -> Unit
    ): Pair<Long, Int> {
        var medidoresTotal = 0
        var medidoresLotes = 0
        val medidoresSyncStartedAt = System.currentTimeMillis()
        // Contar en remoto baja todas las claves; solo hace falta la primera vez.
        var totalMedidoresObjetivo = db.medidorDao().contarPorSubregion(canonicalSubregion)
            .takeIf { it > 0 }
            ?: firebase.contarMedidoresSubregion(canonicalSubregion)
        var bytes = bytesPrevios
        val descargados = HashSet<String>()
        firebase.obtenerMedidoresPorLotes(
            subregionId = canonicalSubregion,
            batchSize = 1000
        ) { medidoresBatch ->
            if (medidoresBatch.isEmpty()) return@obtenerMedidoresPorLotes
            db.medidorDao().insertAll(medidoresBatch)
            medidoresBatch.mapTo(descargados) { it.medidorNumber }
            bytes += estimateMedidoresBatchBytes(medidoresBatch.size)
            medidoresTotal += medidoresBatch.size
            medidoresLotes += 1
            if (medidoresTotal > totalMedidoresObjetivo) {
                totalMedidoresObjetivo = medidoresTotal
            }
            val elapsed = formatElapsed(medidoresSyncStartedAt)
            SyncLog.i(
                TAG,
                "[MEDIDORES] lote=$medidoresLotes loteSize=${medidoresBatch.size} total=$medidoresTotal objetivo=$totalMedidoresObjetivo elapsed=$elapsed bytes=$bytes"
            )
            onBatchProgress(medidoresTotal, totalMedidoresObjetivo, elapsed, bytes)
        }
        // Lo que ya no existe en el servidor se quita solo tras una descarga completa. Antes se
        // borraba todo primero y un corte de red dejaba al técnico con el catálogo a medias.
        if (descargados.isNotEmpty()) {
            val sobrantes = db.medidorDao().obtenerNumerosPorSubregion(canonicalSubregion)
                .filterNot { it in descargados }
            if (sobrantes.isNotEmpty()) {
                db.withTransaction { sobrantes.chunked(500).forEach { db.medidorDao().eliminarPorNumeros(it) } }
            }
        }
        return bytes to medidoresTotal
    }

    /**
     * Botón "Actualizar catálogo de medidores": fuerza la re-descarga
     * completa del catálogo de medidores de la subregión, aunque nada haya cambiado. Debe
     * dispararse solo desde una acción explícita del usuario, nunca desde el sync general.
     * Devuelve los bytes descargados. Tras forzar, alinea el `_meta` local con el remoto para no
     * volver a descargar de inmediato en el siguiente sync automático.
     */
    suspend fun actualizarCatalogoMedidores(
        subregionId: String,
        progress: (done: Int, total: Int, msg: String?, downloadedBytes: Long) -> Unit = { _, _, _, _ -> }
    ): Long = withContext(Dispatchers.IO) {
        val canonicalSubregion = SubregionNormalizer.canonicalIdOrSelf(subregionId)
            ?: throw IllegalArgumentException("Subregión inválida: $subregionId")
        SyncLog.i(TAG, "[MEDIDORES_MANUAL] start subregion=$canonicalSubregion")
        // Se lee antes de descargar: un cambio ocurrido durante la descarga se verá en la próxima.
        val metaAntes = firebase.catalogoMedidores(canonicalSubregion)?.ultimoCambio()
        val (bytes, medidoresTotal) = descargarMedidoresSubregion(
            canonicalSubregion,
            0L
        ) { mTotal, objetivo, elapsed, b ->
            progress(
                progressUnitsForMedidores(mTotal, objetivo),
                100,
                "Actualizando medidores… ($mTotal/$objetivo) · $elapsed",
                b
            )
        }
        metaAntes?.let {
            dataStore.setSyncMeta("medidores_$canonicalSubregion", it)
        }
        progress(100, 100, "Medidores actualizados ($medidoresTotal)", bytes)
        SyncLog.i(TAG, "[MEDIDORES_MANUAL] done subregion=$canonicalSubregion count=$medidoresTotal bytes=$bytes")
        bytes
    }

    suspend fun upsertUserFromFirebase(uid: String): UserEntity = withContext(Dispatchers.IO) {
        val user = firebase.obtenerUsuario(uid)
            ?: throw IllegalStateException("Usuario no encontrado en Firebase")
        db.usuarioDao().upsert(user)
        user
    }

    suspend fun refreshUsuarioActual(): UserEntity? = withContext(Dispatchers.IO) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@withContext null
        val user = firebase.obtenerUsuario(uid) ?: return@withContext null
        db.usuarioDao().upsert(user)
        user
    }

    suspend fun syncCatalogosGenerales(): Long = withContext(Dispatchers.IO) {
        var downloadedBytes = 0L
        val regiones = firebase.obtenerRegiones()
        downloadedBytes += estimateBytes(regiones)
        if (regiones.isNotEmpty()) {
            val locales = db.regionDao().getAll().associateBy { it.id }
            val nuevasOCambiadas = regiones.filter { remoto ->
                val local = locales[remoto.id]
                local == null || local != remoto
            }
            if (nuevasOCambiadas.isNotEmpty()) db.regionDao().insertAll(nuevasOCambiadas)
        }

        val subregiones = firebase.obtenerSubregiones()
        downloadedBytes += estimateBytes(subregiones)
        if (subregiones.isNotEmpty()) {
            val locales = db.subregionDao().getAll().associateBy { it.id }
            val nuevasOCambiadas = subregiones.filter { remoto ->
                val local = locales[remoto.id]
                local == null || local != remoto
            }
            if (nuevasOCambiadas.isNotEmpty()) db.subregionDao().insertAll(nuevasOCambiadas)
        }

        val agencias = firebase.obtenerAgencias()
        downloadedBytes += estimateBytes(agencias)
        if (agencias.isNotEmpty()) {
            val locales = db.agenciaDao().getAll().associateBy { it.id }
            val nuevasOCambiadas = agencias.filter { remoto ->
                val local = locales[remoto.id]
                local == null || local != remoto
            }
            if (nuevasOCambiadas.isNotEmpty()) db.agenciaDao().insertAll(nuevasOCambiadas)
        }

        // Compuerta incremental de vehículos: clave "vehiculos_all" (nodo
        // completo), independiente de la clave por subregión de syncSubregion.
        val vehiculosRemoteTs = firebase.obtenerVehiculosMaxUpdatedAt()
        val hayVehiculosLocales = db.vehiculoDao().getAll().isNotEmpty()
        if (hayVehiculosNuevos("vehiculos_all", vehiculosRemoteTs, hayVehiculosLocales)) {
            val vehiculosRemotos = descargarVehiculos("vehiculos_all", hayVehiculosLocales) { firebase.obtenerVehiculos() }
            val vehiculos = deduplicarVehiculos(vehiculosRemotos)
            downloadedBytes += estimateBytes(vehiculos)
            if (vehiculos.isNotEmpty()) {
                val vehiculosCombinados = combinarVehiculosConLocales(vehiculos)
                val locales = db.vehiculoDao().getAll().associateBy { it.vehiculoId }
                val nuevosOCambiados = vehiculosCombinados.filter { remoto ->
                    val local = locales[remoto.vehiculoId]
                    local == null || local != remoto
                }
                if (nuevosOCambiados.isNotEmpty()) db.vehiculoDao().insertAll(nuevosOCambiados)
            }
            vehiculosRemoteTs?.let { dataStore.setSyncMeta("vehiculos_all", it) }
        } else {
            SyncLog.i(TAG, "[SYNC_META] vehiculos (all) sin cambios (remoteTs=$vehiculosRemoteTs) — se omite descarga")
        }

        runCatching { syncTecnicos() }
        runCatching { syncMateriales() }
        downloadedBytes
    }

    private fun estimateBytes(value: Any?): Long {
        return when (value) {
            null -> 0L
            is String -> value.toByteArray(Charsets.UTF_8).size.toLong()
            is Number, is Boolean -> 8L
            is MedidorEntity -> estimateMedidorBytes(value)
            is Collection<*> -> value.sumOf { estimateBytes(it) }
            is Map<*, *> -> value.entries.sumOf { estimateBytes(it.key) + estimateBytes(it.value) }
            else -> 64L
        }
    }

    private fun estimateMedidorBytes(medidor: MedidorEntity): Long {
        return estimateBytes(medidor.medidorNumber) +
                estimateBytes(medidor.subregion) +
                estimateBytes(medidor.cliente) +
                estimateBytes(medidor.calle) +
                estimateBytes(medidor.poste) +
                estimateBytes(medidor.metros) +
                estimateBytes(medidor.pueblo) +
                8L
    }

    private fun estimateMedidoresBatchBytes(batchSize: Int): Long {
        return batchSize.toLong() * 180L
    }

    private fun formatElapsed(startedAtMs: Long): String {
        val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val totalSeconds = elapsedMs / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format("%02d:%02d", minutes, seconds)
    }

    private fun progressUnitsForMedidores(descargados: Int, objetivo: Int): Int {
        if (objetivo <= 0) return 0
        val ratio = descargados.toDouble() / objetivo.toDouble()
        return (ratio * 100.0).toInt().coerceIn(0, 100)
    }

    private suspend fun combinarVehiculosConLocales(remotos: List<VehiculosEntity>): List<VehiculosEntity> {
        val remotosNormalizados = deduplicarVehiculos(remotos)
        if (remotosNormalizados.isEmpty()) return remotosNormalizados
        val locales = db.vehiculoDao().getAll()
        if (locales.isEmpty()) return remotosNormalizados
        val conPendientes = vehiculoLogDao.vehiculosConPendientes().toSet()
        val localesPorId = locales.associateBy { it.id }
        val localesPorPlaca = locales.associateBy { it.placa }
        return remotosNormalizados.map { remoto ->
            val local = localesPorId[remoto.id] ?: localesPorPlaca[remoto.placa]
            if (local == null) {
                remoto
            } else {
                remoto.copy(
                    // Lo publicado manda, también cuando corrige una lectura equivocada, salvo que aquí falte subir una.
                    kmActual = if (remoto.kmActual <= 0.0 || local.vehiculoId in conPendientes) local.kmActual else remoto.kmActual,
                    orimetroActual = if (local.vehiculoId in conPendientes) local.orimetroActual else remoto.orimetroActual ?: local.orimetroActual,
                    registroFecha = remoto.registroFecha ?: local.registroFecha,
                    registroInicial = remoto.registroInicial ?: local.registroInicial,
                    registroFinal = remoto.registroFinal ?: local.registroFinal,
                    registroCerrado = remoto.registroCerrado || local.registroCerrado,
                    registrosDiariosJson = remoto.registrosDiariosJson ?: local.registrosDiariosJson,
                    mantenimientoUltimo = remoto.mantenimientoUltimo ?: local.mantenimientoUltimo,
                    mantenimientoProximo = remoto.mantenimientoProximo ?: local.mantenimientoProximo
                )
            }
        }
    }

    private fun deduplicarVehiculos(vehiculos: List<VehiculosEntity>): List<VehiculosEntity> {
        if (vehiculos.isEmpty()) return vehiculos
        val deduplicados = linkedMapOf<String, VehiculosEntity>()
        vehiculos.forEach { vehiculo ->
            val key = if (vehiculo.placa != 0L) {
                "placa:${vehiculo.placa}"
            } else {
                "id:${vehiculo.id}"
            }
            val existente = deduplicados[key]
            deduplicados[key] = if (existente == null) {
                vehiculo
            } else {
                fusionarVehiculos(existente, vehiculo)
            }
        }
        return deduplicados.values.toList()
    }

    private fun fusionarVehiculos(base: VehiculosEntity, otro: VehiculosEntity): VehiculosEntity {
        return base.copy(
            id = if (base.id != 0) base.id else otro.id,
            agencia = base.agencia.ifBlank { otro.agencia },
            placa = if (base.placa != 0L) base.placa else otro.placa,
            tipo = base.tipo.ifBlank { otro.tipo },
            subregion = base.subregion ?: otro.subregion,
            kmActual = maxOf(base.kmActual, otro.kmActual),
            orimetroActual = maxOf(base.orimetroActual ?: 0.0, otro.orimetroActual ?: 0.0)
                .takeIf { it > 0.0 } ?: base.orimetroActual,
            registroFecha = base.registroFecha ?: otro.registroFecha,
            registroInicial = base.registroInicial ?: otro.registroInicial,
            registroFinal = base.registroFinal ?: otro.registroFinal,
            registroCerrado = base.registroCerrado || otro.registroCerrado,
            registrosDiariosJson = base.registrosDiariosJson ?: otro.registrosDiariosJson,
            mantenimientoUltimo = base.mantenimientoUltimo ?: otro.mantenimientoUltimo,
            mantenimientoProximo = base.mantenimientoProximo ?: otro.mantenimientoProximo
        )
    }

    /** Vacía la base local. Lo que no se haya podido subir se conserva. */
    suspend fun limpiarBaseLocal() = withContext(Dispatchers.IO) {
        AveriasRepository(db).syncPendientesConFirebase()
        db.vaciarSalvoPendientes()
        dataStore.clearSyncMeta()
        AveriasSyncState.reiniciar()
    }

    /** Devuelve `false` si aún falta el vehículo local (antes de la primera sincronización). */
    suspend fun startRealtimeSyncForScope(scope: UserScope): Boolean = realtimeMutex.withLock {
        detenerRealtime()

        val vehiculoLocal = resolveVehiculoLocal(scope)
        if (vehiculoLocal != null) {
            // Misma clave con la que se escribe; con la del perfil se podía escuchar otro nodo.
            inventarioRealtimeListener = firebase.startInventarioRealtimeForVehiculo(
                vehiculoKey = resolveVehiculoKey(vehiculoLocal.id),
                vehiculoIdLocal = vehiculoLocal.id,
                scope = realtimeScope,
                onEstado = { items -> aplicarInventarioRemoto(vehiculoLocal.id, items) },
                onError = { err ->
                    inventarioRealtimeListener = null
                    SyncLog.e(TAG, "Inventario en vivo cancelado", err.toException())
                }
            )
        } else {
            SyncLog.w(TAG, "[INV_DIAG][REALTIME_SKIP] reason=vehiculo_local_not_resolved")
        }

        val agenciaTag = scope.agenciaTag?.trim().orEmpty()
        if (agenciaTag.isNotBlank()) {
            luminariasRealtimeListener = firebase.startLuminariasRealtimeForAgencia(
                agenciaKey = agenciaTag,
                scope = realtimeScope,
                onCambios = ::aplicarCambiosLuminarias,
                onError = { err ->
                    luminariasRealtimeListener = null
                    SyncLog.e(TAG, "Luminarias en vivo canceladas", err.toException())
                }
            )
        }
        vehiculoLocal != null || scope.vehiculoKey.isNullOrBlank()
    }

    private suspend fun aplicarCambiosLuminarias(cambios: List<FirebaseSyncManager.CambioLuminaria>) {
        db.withTransaction {
            cambios.forEach { cambio ->
                when (cambio) {
                    is FirebaseSyncManager.CambioLuminaria.Guardada -> luminariaReparacionDao.upsert(cambio.entidad)
                    is FirebaseSyncManager.CambioLuminaria.Quitada -> {
                        // Al pasar de pendiente a reparada se borra del nodo de origen: solo es un
                        // borrado real si aquí sigue en el estado de ese nodo.
                        val local = luminariaReparacionDao.obtenerPorId(cambio.id)
                        if (local != null && LuminariaEstado.fromRaw(local.estado) == cambio.estado) {
                            luminariaReparacionDao.eliminar(cambio.id)
                        }
                    }
                }
            }
        }
    }

    suspend fun stopRealtimeSync() = realtimeMutex.withLock { detenerRealtime() }

    private fun detenerRealtime() {
        inventarioRealtimeListener?.detach()
        luminariasRealtimeListener?.detach()
        inventarioRealtimeListener = null
        luminariasRealtimeListener = null
    }
}

private fun VehiculoLogEntity.toRegistroDiarioEntity(vehiculoId: Int): RegistroDiarioEntity {
    return RegistroDiarioEntity(
        vehiculoId    = vehiculoId,
        fecha         = payloadJson.optStringSafe("fecha"),
        valor         = km ?: 0.0,
        unidad        = payloadJson.optStringSafe("unidad", "km"),
        registradoEn  = timestamp,
        registradoPor = payloadJson.optStringSafe("registradoPor").ifBlank { null },
        syncStatus    = syncState,
        cerrado       = payloadJson.optBoolSafe("cerrado"),
        kmFinal       = payloadJson.optDoubleSafe("kmFinal").takeIf { it > 0.0 },
        actividad     = payloadJson.optStringSafe("actividad").ifBlank { null },
        cuenta        = payloadJson.optStringSafe("cuenta").ifBlank { null },
        numeroCaso    = payloadJson.optStringSafe("numeroCaso").ifBlank { null },
        lugar         = payloadJson.optStringSafe("lugar").ifBlank { null },
        horasLaboradas = payloadJson.optIntSafe("horasLaboradas").takeIf { it > 0 },
        combustible   = payloadJson.optStringSafe("combustible").ifBlank { null },
        observaciones = payloadJson.optStringSafe("observaciones").ifBlank { null }
    )
}

private fun String.optStringSafe(key: String, default: String = ""): String =
    runCatching { JSONObject(this).optString(key, default) }.getOrDefault(default)

private fun String.optDoubleSafe(key: String, default: Double = 0.0): Double =
    runCatching { JSONObject(this).optDouble(key, default) }.getOrDefault(default)

private fun String.optBoolSafe(key: String, default: Boolean = false): Boolean =
    runCatching { JSONObject(this).optBoolean(key, default) }.getOrDefault(default)

private fun String.optIntSafe(key: String, default: Int = 0): Int =
    runCatching { JSONObject(this).optInt(key, default) }.getOrDefault(default)