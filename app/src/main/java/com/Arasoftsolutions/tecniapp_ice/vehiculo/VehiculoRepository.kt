package com.Arasoftsolutions.tecniapp_ice.vehiculo

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.session.Rechazos
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoLogEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.KilometrajeDeCaso
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.FirebaseVehicleDataSource
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroEtm
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.inferirTipoVehiculo
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** Todo lo que la pantalla y los avisos necesitan saber del vehículo, ya calculado. */
data class FichaVehiculo(
    val vehiculo: VehiculoEntity,
    val medida: Medida,
    val lectura: Double,
    val ultima: Lectura?,
    val ritmo: Double?,
    val vencimientos: List<Vencimiento>,
    val servicios: List<Servicio>,
    val danos: List<Dano>,
    val pendientes: Int,
    val lecturas: List<Lectura> = emptyList()
) {
    val danosAbiertos get() = danos.filter { it.resueltoEn == null }
    val detenido get() = danosAbiertos.any { it.detiene }
    val nivel: Nivel? get() = vencimientos.firstOrNull()?.nivel
    val placa get() = vehiculo.placaRaw.ifBlank { vehiculo.vehiculoId }
}

/** Un vehículo de la flota con lo que la jefatura necesita ver de un vistazo. */
data class EnFlota(val id: String, val placa: String, val tipo: String, val agencia: String, val medida: Medida, val lectura: Double, val siguiente: Vencimiento?, val danos: Int, val detenido: Boolean) {
    /** Lo que necesita atención va primero. */
    val urgencia get() = when { detenido -> 0; siguiente?.nivel == Nivel.VENCIDO -> 1; danos > 0 -> 2; siguiente?.nivel == Nivel.PRONTO -> 3; siguiente == null -> 4; else -> 5 }
}

/**
 * Lecturas, servicios y daños de los vehículos. Se guarda primero en Room y se sube después.
 *
 * Remoto: `vehiculo_mantenimiento/{vehículo}/{día}/{clave}`, donde la clave es el tipo de servicio,
 * [LECTURA] o `Dano-xxxxxx`. En `vehiculos/{vehículo}` queda la lectura vigente (`kmActual`, con su
 * fecha en `lecturaEn`) y un `resumen` para que la jefatura vea la flota sin bajar cada historial.
 */
class VehiculoRepository private constructor(private val app: Context) {

    private val db = AppDatabase.getInstance(app)
    private val logs = db.vehiculoLogDao()
    private val vehiculos = db.vehiculoDao()
    private val jornada = JornadaRepository.getInstance(app)
    private val remoto by lazy { FirebaseDatabase.getInstance(URL).reference }
    private val etm by lazy { FirebaseVehicleDataSource() }
    private val candado = Mutex()
    private var sincronizadoEn = 0L

    // ─── Lectura ────────────────────────────────────────────────────────────

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observarPropio(): Flow<FichaVehiculo?> = jornada.observarTrabajador()
        .flatMapLatest { yo ->
            val placa = VehiculoPlacaUtils.parsePlacaLong(yo?.placa.orEmpty()) ?: return@flatMapLatest flowOf(null)
            vehiculos.observarPorPlaca(placa).flatMapLatest { v ->
                if (v == null) flowOf(null) else conHistorial(v)
            }
        }.flowOn(Dispatchers.Default)

    /** Cualquier vehículo de la flota; el historial baja con [sincronizar]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observar(vehiculoId: String): Flow<FichaVehiculo?> =
        vehiculos.observarPorVehiculoId(vehiculoId).flatMapLatest { v -> if (v == null) flowOf(null) else conHistorial(v) }.flowOn(Dispatchers.Default)

    private fun conHistorial(v: VehiculoEntity) =
        combine(logs.observeTimeline(v.vehiculoId), db.averiaDao().observarKilometrajes(desdeVentana())) { l, casos -> ficha(v, l, casos) }

    /** La flota de la subregión con el resumen que deja cada cuadrilla, sin bajar los historiales. */
    suspend fun flota(): List<EnFlota> = withContext(Dispatchers.IO) {
        val sub = jornada.trabajador()?.nombreSubregion?.takeIf { it.isNotBlank() } ?: return@withContext emptyList()
        setOf(SubregionNormalizer.canonicalIdOrSelf(sub) ?: sub, sub)
            .flatMap { s -> remoto.child("vehiculos").orderByChild("subregion").equalTo(s).get().awaitRtdb().children }
            .distinctBy { it.key }.mapNotNull(::enFlota).sortedWith(compareBy({ it.urgencia }, { it.placa }))
    }

    private fun enFlota(n: DataSnapshot): EnFlota? {
        fun texto(c: String) = n.child(c).value?.toString()?.trim().orEmpty()
        val agencia = texto("agencia").ifEmpty { return null }
        val medida = if (inferirTipoVehiculo(texto("tipo")).usaKilometraje) Medida.KILOMETROS else Medida.HORAS
        val lectura = n.child(campoDe(medida)).numero() ?: 0.0
        val r = n.child("resumen")
        val hoy = JornadaRepository.hoy()
        val siguiente = r.child("tipo").value?.toString()?.let { tipo ->
            val s = Servicio("", TipoServicio.de(tipo), hoy, 0, null, r.child("proximo").numero(), r.child("fecha").value?.toString()?.let { runCatching { LocalDate.parse(it) }.getOrNull() })
            CalculoVehiculo.vencimiento(s, lectura, r.child("ritmo").numero(), medida, hoy)
        }
        return EnFlota(n.key!!, texto("placa").ifEmpty { n.key!! }, texto("tipo"), agencia, medida, lectura, siguiente, r.child("danos").numero()?.toInt() ?: 0, r.child("detenido").value == true)
    }

    suspend fun propio(): FichaVehiculo? = withContext(Dispatchers.IO) {
        val placa = VehiculoPlacaUtils.parsePlacaLong(jornada.trabajador()?.placa.orEmpty()) ?: return@withContext null
        vehiculos.buscarPorPlaca(placa)?.let { ficha(it) }
    }

    private suspend fun ficha(v: VehiculoEntity) =
        ficha(v, logs.timeline(v.vehiculoId), db.averiaDao().kilometrajes(desdeVentana()))

    private fun desdeVentana() = System.currentTimeMillis() - 120 * CalculoVehiculo.DIA

    private fun ficha(v: VehiculoEntity, todos: List<VehiculoLogEntity>, casos: List<KilometrajeDeCaso>): FichaVehiculo {
        val medida = medidaDe(v)
        val vivos = todos.filterNot { it.eliminado }
        val lecturas = lecturasDe(vivos) + if (medida == Medida.HORAS) emptyList() else casos
            .filter { VehiculoPlacaUtils.mismaPlaca(it.vehiculo, v.placaRaw.ifBlank { v.placa.toString() }) }
            .map { Lectura(it.en, it.km) }
        val actual = v.lectura(medida)
        val ahora = System.currentTimeMillis()
        val ritmo = CalculoVehiculo.ritmoDiario(lecturas, ahora)
        val servicios = vivos.filter { it.tipo == SERVICIO }.map { it.aServicio() }.sortedByDescending { it.en }
        return FichaVehiculo(
            v, medida, actual,
            ultima = lecturas.filter { it.valor == actual }.maxByOrNull { it.en },
            ritmo = ritmo,
            vencimientos = CalculoVehiculo.vencimientos(servicios, actual, ritmo, medida, JornadaRepository.hoy()),
            servicios = servicios,
            danos = vivos.filter { it.tipo == DANO }.map { it.aDano() }.sortedByDescending { it.en },
            pendientes = todos.count { it.syncState != SINCRONIZADO },
            lecturas = lecturas.sortedByDescending { it.en }
        )
    }

    // ─── Escritura ──────────────────────────────────────────────────────────

    suspend fun guardarLectura(vehiculoId: String, valor: Double) {
        val ahora = System.currentTimeMillis()
        anotar(vehiculoId, LECTURA_TIPO, LECTURA, JornadaRepository.hoy(), ahora, valor, firmado(), corrige = true)
    }

    /** Corrige una lectura mal escrita, o la quita con [valor] nulo. La vigente pasa a ser la última que queda. */
    suspend fun corregirLectura(l: Lectura, valor: Double?) = db.withTransaction {
        val log = logs.porId(l.id ?: return@withTransaction) ?: return@withTransaction
        val ahora = System.currentTimeMillis()
        val datos = JSONObject(log.payloadJson).put("tecnico", jornada.trabajador()?.nombre)
        val corregido = if (valor == null) log.copy(payloadJson = datos.put("eliminado", true).toString()) else log.copy(km = valor, payloadJson = datos.toString())
        logs.upsert(corregido.copy(syncState = PENDIENTE, updatedAt = ahora))
        val v = vehiculos.buscarPorVehiculoId(log.vehiculoId) ?: return@withTransaction
        val quedan = lecturasDe(logs.timeline(log.vehiculoId).filterNot { it.eliminado })
        val ultima = quedan.maxByOrNull { it.en } ?: return@withTransaction
        if (ultima.en <= log.timestamp) vehiculos.upsertVehiculo(v.conLectura(medidaDe(v), ultima.valor))
    }

    /** Lectura que deja el cierre de una avería. Nunca baja la vigente: el caso pudo cerrarse tarde. */
    suspend fun lecturaDeCaso(placa: String?, km: Double?) = withContext(Dispatchers.IO) {
        if (km == null || km <= 0 || placa.isNullOrBlank()) return@withContext
        val numero = VehiculoPlacaUtils.parsePlacaLong(placa)
            ?: VehiculoPlacaUtils.parsePlacaLong(placa.replace("ICE", "", ignoreCase = true)) ?: return@withContext
        val v = vehiculos.buscarPorPlaca(numero) ?: return@withContext
        if (medidaDe(v) != Medida.KILOMETROS || km <= v.kmActual) return@withContext
        anotar(v.vehiculoId, LECTURA_TIPO, LECTURA, JornadaRepository.hoy(), System.currentTimeMillis(), km, firmado())
        VehiculoWorker.ahora(app)
    }

    suspend fun guardarServicio(
        vehiculoId: String, tipo: TipoServicio, dia: LocalDate, valor: Double?, proximo: Double?,
        proximaFecha: LocalDate?, notas: String?, reemplaza: Servicio?
    ) = db.withTransaction {
        val en = reemplaza?.takeIf { it.dia == dia }?.en
            ?: if (dia == JornadaRepository.hoy()) System.currentTimeMillis() else dia.atTime(12, 0).atZone(ZONA_CR).toInstant().toEpochMilli()
        if (reemplaza != null && reemplaza.id != idDe(vehiculoId, dia, tipo.texto)) eliminarServicio(reemplaza)
        anotar(
            vehiculoId, SERVICIO, tipo.texto, dia, en, valor,
            firmado().put("proximoKm", proximo).put("proximaFecha", proximaFecha?.toString()).put("observaciones", notas)
        )
    }

    suspend fun eliminarServicio(s: Servicio) = withContext(Dispatchers.IO) {
        val log = logs.porId(s.id) ?: return@withContext
        // Se conserva marcado hasta que el servidor confirme; si no, volvería a bajar.
        logs.upsert(log.copy(payloadJson = JSONObject(log.payloadJson).put("eliminado", true).toString(), syncState = PENDIENTE, updatedAt = System.currentTimeMillis()))
    }

    suspend fun reportarDano(vehiculoId: String, detalle: String, detiene: Boolean) = anotar(
        vehiculoId, DANO, "$DANO_PREFIJO${UUID.randomUUID().toString().take(6)}", JornadaRepository.hoy(), System.currentTimeMillis(), null,
        firmado().put("dano", true).put("observaciones", detalle).put("detiene", detiene)
    )

    suspend fun corregirDano(d: Dano, detalle: String, detiene: Boolean) = withContext(Dispatchers.IO) {
        val log = logs.porId(d.id) ?: return@withContext
        val datos = JSONObject(log.payloadJson).put("observaciones", detalle).put("detiene", detiene).put("corrigio", jornada.trabajador()?.nombre)
        logs.upsert(log.copy(payloadJson = datos.toString(), syncState = PENDIENTE, updatedAt = System.currentTimeMillis()))
    }

    suspend fun resolverDano(d: Dano, solucion: String) = withContext(Dispatchers.IO) {
        val log = logs.porId(d.id) ?: return@withContext
        val ahora = System.currentTimeMillis()
        val datos = JSONObject(log.payloadJson).put("resueltoEn", ahora).put("solucion", solucion).put("resueltoPor", jornada.trabajador()?.nombre)
        logs.upsert(log.copy(payloadJson = datos.toString(), syncState = PENDIENTE, updatedAt = ahora))
    }

    private suspend fun firmado() = JSONObject().apply { jornada.trabajador()?.let { put("tecnico", it.nombre).put("uid", it.uid) } }

    private suspend fun anotar(
        vehiculoId: String, tipo: String, clave: String, dia: LocalDate, en: Long, valor: Double?, datos: JSONObject, corrige: Boolean = false
    ) = db.withTransaction {
        logs.upsert(
            VehiculoLogEntity(
                logId = idDe(vehiculoId, dia, clave), vehiculoId = vehiculoId, tipo = tipo, timestamp = en, km = valor,
                payloadJson = datos.put("dia", dia.toString()).put("clave", clave).toString()
            )
        )
        val v = vehiculos.buscarPorVehiculoId(vehiculoId)
        if (v != null && valor != null) {
            val medida = medidaDe(v)
            // Un servicio de una fecha anterior no es la lectura de hoy.
            if (corrige || valor > v.lectura(medida)) vehiculos.upsertVehiculo(v.conLectura(medida, valor))
        }
    }

    // ─── Sincronización ─────────────────────────────────────────────────────

    /** Al abrir la pantalla: solo consulta si hay algo por subir o pasó un rato desde la última vez. */
    suspend fun sincronizarSiHaceFalta() {
        if (System.currentTimeMillis() - sincronizadoEn > VIGENCIA_MS || logs.contarPendientes() > 0) sincronizar()
    }

    /** [vehiculoId]: el que la jefatura tiene abierto, además del propio. */
    suspend fun sincronizar(vehiculoId: String? = null) = candado.withLock {
        withContext(Dispatchers.IO) {
            if (RegistroEtm.activo) etm.subirRegistros(logs.pendientesDe("DIARIO")).forEach { marcar(it) }
            val pendientes = logs.pendientesDe(SERVICIO, LECTURA_TIPO, DANO)
            val afectados = pendientes.map { it.vehiculoId }.toMutableSet()
            pendientes.chunked(LOTE).forEach { lote ->
                Rechazos.subir("vehículo ${lote.first().vehiculoId}, ${lote.maxOf { it.updatedAt }}") { remoto.updateChildren(lote.associate { ruta(it) to if (it.eliminado) null else it.aRemoto() }).awaitRtdb() }
                lote.forEach { marcar(it) }
            }
            propio()?.let { afectados += it.vehiculo.vehiculoId }
            vehiculoId?.let { afectados += it }
            val sinLectura = pendientes.filter { it.eliminado && it.tipo == LECTURA_TIPO }.map { it.vehiculoId }.toSet()
            afectados.forEach { bajar(it, it in sinLectura) }
            sincronizadoEn = System.currentTimeMillis()
        }
    }

    /** Solo si nadie lo editó mientras subía. */
    private suspend fun marcar(log: VehiculoLogEntity) = logs.marcarSubido(log.logId, log.updatedAt)

    /** [quitada]: se borró una lectura, así que manda el historial aunque lo publicado sea más nuevo. */
    private suspend fun bajar(vehiculoId: String, quitada: Boolean) {
        val base = remoto.child("vehiculos").child(vehiculoId).get().awaitRtdb()
        val historial = remoto.child("vehiculo_mantenimiento").child(vehiculoId).get().awaitRtdb()
        val bajados = historial.children.flatMap { dia -> leerDia(vehiculoId, dia) }
        db.withTransaction {
            val locales = logs.timeline(vehiculoId).filter { it.tipo in PROPIOS }
            val pendientes = locales.filter { it.syncState != SINCRONIZADO }.map { it.logId }.toSet()
            val ids = bajados.map { it.logId }.toSet()
            logs.eliminar(locales.filter { it.logId !in ids && it.logId !in pendientes }.map { it.logId })
            logs.upsertAll(bajados.filter { it.logId !in pendientes })
        }
        val v = vehiculos.buscarPorVehiculoId(vehiculoId) ?: return
        val medida = medidaDe(v)
        val campo = campoDe(medida)
        val publicada = base.child(campo).numero() ?: base.child("kilometrajeActual").numero()?.takeIf { medida == Medida.KILOMETROS } ?: 0.0
        val publicadaEn = base.child("lecturaEn").numero()?.toLong()
        val historicas = lecturasDe(logs.timeline(vehiculoId).filterNot { it.eliminado })
        val vigente = historicas.takeIf { quitada }?.maxByOrNull { it.en }?.valor ?: CalculoVehiculo.vigente(publicada, publicadaEn, historicas)
        if (vigente != v.lectura(medida)) vehiculos.upsertVehiculo(v.conLectura(medida, vigente))
        if (!base.exists()) return

        val f = ficha(vehiculos.buscarPorVehiculoId(vehiculoId) ?: return)
        val cambios = mutableMapOf<String, Any?>()
        if (vigente > 0 && vigente != publicada) {
            cambios[campo] = vigente
            if (medida == Medida.KILOMETROS) cambios["kilometrajeActual"] = vigente
            if (quitada) cambios["lecturaEn"] = System.currentTimeMillis()
        }
        historicas.maxByOrNull { it.en }?.takeIf { it.valor == vigente && it.en > (publicadaEn ?: 0) }?.let { cambios["lecturaEn"] = it.en }
        val resumen = resumen(f)
        if (resumen != base.child("resumen").value.comparable()) cambios["resumen"] = resumen
        if (cambios.isNotEmpty()) {
            cambios["updatedAt"] = ServerValue.TIMESTAMP
            remoto.child("vehiculos").child(vehiculoId).updateChildren(cambios).awaitRtdb()
        }
    }

    /** El nivel no se guarda: cambia con los días y quien lo lee lo calcula con la lectura vigente. */
    private fun resumen(f: FichaVehiculo): Map<String, Any>? = buildMap<String, Any> {
        f.vencimientos.firstOrNull()?.servicio?.let { s ->
            put("tipo", s.tipo.texto)
            s.proximo?.let { put("proximo", it.toLong()) }
            s.proximaFecha?.let { put("fecha", it.toString()) }
        }
        if (f.danosAbiertos.isNotEmpty()) put("danos", f.danosAbiertos.size.toLong())
        if (f.detenido) put("detenido", true)
        f.ritmo?.let { put("ritmo", Math.round(it)) }
    }.ifEmpty { null }

    private fun Any?.comparable(): Map<String, Any>? = (this as? Map<*, *>)?.entries
        ?.associate { (k, v) -> k.toString() to if (v is Number) v.toLong() else v as Any }

    // ─── Conversión ─────────────────────────────────────────────────────────

    private fun ruta(log: VehiculoLogEntity): String =
        "vehiculo_mantenimiento/${log.vehiculoId}/${log.dia}/${log.clave.replace(NO_VALIDOS, "")}"

    private fun VehiculoLogEntity.aRemoto(): Map<String, Any?> {
        val j = JSONObject(payloadJson)
        return buildMap {
            put("creadoEn", timestamp)
            put("km", km)
            CAMPOS.forEach { c -> put(c, j.opt(c)?.takeUnless { it == JSONObject.NULL }) }
            // Registros sin subir de versiones anteriores.
            if (get("proximoKm") == null) put("proximoKm", j.optDouble("proximoMantenimiento").takeIf { it > 0 })
        }
    }

    private fun leerDia(vehiculoId: String, dia: DataSnapshot): List<VehiculoLogEntity> {
        val fecha = dia.key?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess } ?: return emptyList()
        // Formato más antiguo: un solo servicio por día, con los campos sueltos.
        if (dia.child("km").exists()) return listOf(leer(vehiculoId, fecha, dia.child("tipo").value?.toString() ?: "General", dia))
        return dia.children.filter { it.hasChildren() }.map { leer(vehiculoId, fecha, it.key!!, it) }
    }

    private fun leer(vehiculoId: String, fecha: String, clave: String, n: DataSnapshot): VehiculoLogEntity {
        val j = JSONObject().put("dia", fecha).put("clave", clave)
        CAMPOS.forEach { c -> n.child(c).value?.let { j.put(c, it) } }
        if (!j.has("observaciones")) n.child("descripcion").value?.let { j.put("observaciones", it) }
        val dia = LocalDate.parse(fecha)
        return VehiculoLogEntity(
            logId = idDe(vehiculoId, dia, clave), vehiculoId = vehiculoId,
            tipo = when {
                clave == LECTURA -> LECTURA_TIPO
                clave.startsWith(DANO_PREFIJO) || n.child("dano").value == true -> DANO
                else -> SERVICIO
            },
            timestamp = (n.child("creadoEn").numero() ?: n.child("createdAt").numero())?.toLong() ?: dia.toEpochDay() * CalculoVehiculo.DIA + CalculoVehiculo.DIA / 2,
            km = n.child("km").numero(), payloadJson = j.toString(), syncState = SINCRONIZADO
        )
    }

    companion object {
        private const val URL = "https://tecniapp-ice-datosgenerales.firebaseio.com/"
        private const val SERVICIO = "MANTENIMIENTO"
        private const val LECTURA_TIPO = "LECTURA"
        private const val DANO = "DANO"
        private const val LECTURA = "Lectura"
        private const val DANO_PREFIJO = "Dano-"
        private const val PENDIENTE = "PENDING"
        private const val SINCRONIZADO = "SYNCED"
        private const val LOTE = 50
        private const val VIGENCIA_MS = 10 * 60_000L
        private val PROPIOS = setOf(SERVICIO, LECTURA_TIPO, DANO)
        private val NO_VALIDOS = Regex("[/.#$\\[\\]]")
        private val CAMPOS = listOf(
            "proximoKm", "proximaFecha", "observaciones", "tecnico", "uid", "dano", "detiene", "resueltoEn", "resueltoPor", "solucion", "corrigio"
        )

        @Volatile private var instancia: VehiculoRepository? = null
        fun getInstance(context: Context): VehiculoRepository = instancia ?: synchronized(this) {
            instancia ?: VehiculoRepository(context.applicationContext).also { instancia = it }
        }

        fun medidaDe(v: VehiculoEntity) = if (inferirTipoVehiculo(v.tipo).usaKilometraje) Medida.KILOMETROS else Medida.HORAS
        private fun campoDe(m: Medida) = if (m == Medida.KILOMETROS) "kmActual" else "orimetroActual"
        private fun idDe(vehiculoId: String, dia: LocalDate, clave: String) = "v_${vehiculoId}_${dia}_${clave.replace(NO_VALIDOS, "")}"

        private fun VehiculoEntity.lectura(m: Medida) = if (m == Medida.KILOMETROS) kmActual else orimetroActual ?: 0.0
        private fun VehiculoEntity.conLectura(m: Medida, valor: Double) =
            if (m == Medida.KILOMETROS) copy(kmActual = valor) else copy(orimetroActual = valor)

        private val VehiculoLogEntity.json get() = runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject())
        private val VehiculoLogEntity.eliminado get() = json.optBoolean("eliminado")
        private val VehiculoLogEntity.dia get() = json.texto("dia") ?: CalculoVehiculo.diaDe(timestamp).toString()
        private val VehiculoLogEntity.clave get() = json.texto("clave") ?: json.texto("tipoMantenimiento") ?: "General"
        private fun JSONObject.texto(c: String) = if (isNull(c)) null else optString(c).ifBlank { null }
        private fun DataSnapshot.numero() = when (val v = value) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }

        private fun lecturasDe(l: List<VehiculoLogEntity>) = l.filter { it.tipo == SERVICIO || it.tipo == LECTURA_TIPO }
            .mapNotNull { x -> x.km?.takeIf { it > 0 }?.let { Lectura(x.timestamp, it, x.json.texto("tecnico"), x.logId.takeIf { x.tipo == LECTURA_TIPO }) } }

        private fun VehiculoLogEntity.aServicio(): Servicio {
            val j = json
            return Servicio(
                logId, TipoServicio.de(clave), LocalDate.parse(dia), timestamp, km?.takeIf { it > 0 },
                (j.opt("proximoKm") as? Number ?: j.opt("proximoMantenimiento") as? Number)?.toDouble()?.takeIf { it > 0 },
                j.texto("proximaFecha")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, j.texto("observaciones"), j.texto("tecnico")
            )
        }

        private fun VehiculoLogEntity.aDano(): Dano {
            val j = json
            return Dano(
                logId, LocalDate.parse(dia), timestamp, j.texto("observaciones").orEmpty(), j.optBoolean("detiene"), j.texto("tecnico"),
                j.optLong("resueltoEn").takeIf { it > 0 }, j.texto("solucion")
            )
        }
    }
}
