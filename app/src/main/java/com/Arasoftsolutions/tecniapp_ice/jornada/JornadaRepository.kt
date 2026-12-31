package com.Arasoftsolutions.tecniapp_ice.jornada

import com.Arasoftsolutions.tecniapp_ice.session.Rechazos
import com.Arasoftsolutions.tecniapp_ice.formatos.PersonaDeHoras
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.room.withTransaction
import com.Arasoftsolutions.tecniapp_ice.Database.entities.InventarioItemEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.ui.averias.pendientePara
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.sync.RtdbNodeResolver
import com.Arasoftsolutions.tecniapp_ice.Database.sync.SubregionNormalizer
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CuadrillasAverias
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.Descargos
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaMapeo.clave
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaMapeo.largo
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaMapeo.texto
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialesSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicoAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionCatalogo
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionCuadrilla.normalizarPlaca
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Quién registra: lo mínimo del perfil que usan las planillas. */
data class Trabajador(
    val uid: String,
    val cedula: String,
    val nombre: String,
    val placa: String,
    val agencia: String,
    val subregion: String,
    val region: String,
    val esSupervisor: Boolean,
    /** Planilla 01 u 08. Nulo mientras la jefatura no la indique. */
    val contrato: Contrato? = null,
    val puesto: String = "",
    val centroGestor: String = "",
    /** Como se escribe; [subregion] es la clave de Firebase. */
    val nombreSubregion: String = subregion,
    /** Coordinación o administración: su ámbito es más de una agencia. */
    val vaMasAlla: Boolean = false
) {
    fun persona() = PersonaDeHoras(nombre, cedula, puesto, centroGestor, agencia, contrato)

    fun es(t: TecnicoAtencion): Boolean =
        t.uid == uid || (cedula.isNotBlank() && t.cedula?.trim() == cedula)

    fun comoTecnico() = TecnicoAtencion(uid = uid, cedula = cedula, nombre = nombre)
}

/** Trabajo que le tocaba y sigue abierto. [averia] nulo: es una orden de programación. */
data class SinHacer(val titulo: String, val nota: String, val averia: String?)

data class Cuadrilla(val placa: String, val texto: String)

/** Planilla de otra persona, tal como la ve la jefatura. */
data class PlanillaEquipo(
    val uid: String,
    val dia: LocalDate,
    val nombre: String,
    val cedula: String,
    val placa: String,
    val agencia: String,
    val estado: EstadoPlanilla,
    val firma: String?,
    val comentario: String?,
    val revisadoPor: String?,
    val updatedAt: Long,
    val tramos: List<TramoEntity>,
    /** Lo que la persona quitó, para que ningún equipo lo reponga. */
    val quitados: Set<String> = emptySet(),
    val contrato: Contrato? = null,
    val puesto: String = "",
    val centroGestor: String = ""
)

/**
 * Jornada, guardias y colaboraciones.
 *
 * Todo se guarda primero en Room y se sube después. La planilla de cada día es un solo documento, y
 * la mayor parte se arma sola a partir de las averías, luminarias y órdenes ya registradas.
 */
class JornadaRepository private constructor(private val app: Context) {

    private val db = AppDatabase.getInstance(app)
    private val dao = db.jornadaDao()
    private val remoto by lazy { FirebaseDatabase.getInstance(URL_PLANILLAS).reference }
    private val candado = Mutex()

    /** Se puede sustituir en las pruebas, que corren sin iniciar sesión. */
    @VisibleForTesting
    internal var sesion: () -> String? = { FirebaseAuth.getInstance().currentUser?.uid }

    // ─── Quién y con qué reglas ─────────────────────────────────────────────

    suspend fun trabajador(): Trabajador? {
        val uid = sesion() ?: return null
        return db.usuarioDao().getByUid(uid)?.aTrabajador()
    }

    fun observarTrabajador(): Flow<Trabajador?> {
        val uid = sesion() ?: return flowOf(null)
        return db.usuarioDao().observeByUid(uid).map { it?.aTrabajador() }.distinctUntilChanged()
    }

    suspend fun tecnicos(): List<TecnicoAtencion> =
        db.tecnicoDao().observarTecnicosSnapshot().map { TecnicoAtencion(cedula = it.cedula, nombre = it.nombre) }.sortedBy { it.nombre }

    /** Vehículos con que se puede compartir trabajo, sin el propio. */
    suspend fun cuadrillas(): List<Cuadrilla> {
        val yo = trabajador()
        return db.vehiculoDao().getAll()
            .map { v ->
                val placa = v.placaRaw.ifBlank { v.placa.toString() }
                Cuadrilla(normalizarPlaca(placa), listOf(placa, v.agencia).filter { it.isNotBlank() }.joinToString(" · "))
            }
            .filter { it.placa.isNotBlank() && it.placa != yo?.placa }
            .distinctBy { it.placa }.sortedBy { it.texto }
    }

    suspend fun materialesDelVehiculo(placa: String): List<InventarioItemEntity> {
        val vehiculo = db.vehiculoDao().getAll()
            .firstOrNull { normalizarPlaca(it.placaRaw.ifBlank { it.placa.toString() }) == placa } ?: return emptyList()
        return db.inventarioDao().obtenerPorVehiculo(vehiculo.id)
    }

    private fun UserEntity.aTrabajador(): Trabajador {
        val sub = subregionNombre?.takeIf { it.isNotBlank() } ?: subregion
        return Trabajador(
            uid = uid,
            cedula = cedula?.trim().orEmpty(),
            nombre = listOfNotNull(nombre, apellidosCompletos).joinToString(" ").trim().ifBlank { "Sin nombre" },
            placa = normalizarPlaca(placaVehiculo),
            agencia = agencia?.trim().orEmpty(),
            subregion = RtdbNodeResolver.normalizar(SubregionNormalizer.canonicalIdOrSelf(sub)) ?: "sin_subregion",
            region = RtdbNodeResolver.normalizar(regionNombre?.takeIf { it.isNotBlank() } ?: region).orEmpty(),
            esSupervisor = Rol.esJefatura(rol),
            contrato = Contrato.de(planilla),
            puesto = puesto.orEmpty(),
            centroGestor = centroGestor.orEmpty(),
            vaMasAlla = Rol.esCoordinador(rol) || Rol.esAdministrador(rol),
            nombreSubregion = sub.orEmpty()
        )
    }

    suspend fun parametros(): ParametrosJornada = JornadaMapeo.parametros(dao.config(PARAMETROS)?.json)

    fun observarParametros(): Flow<ParametrosJornada> =
        dao.observarConfig(PARAMETROS).map { JornadaMapeo.parametros(it?.json) }

    suspend fun guardarParametros(p: ParametrosJornada) =
        dao.guardarConfig(ConfigJornadaEntity(PARAMETROS, JornadaMapeo.json(p), pendiente = true))

    suspend fun guardia(placa: String): Guardia? = JornadaMapeo.guardia(dao.config(GUARDIA + placa)?.json)

    fun observarGuardia(placa: String): Flow<Guardia?> =
        dao.observarConfig(GUARDIA + placa).map { JornadaMapeo.guardia(it?.json) }

    suspend fun guardarGuardia(placa: String, g: Guardia) {
        require(placa.isNotBlank()) { "Asigna un vehículo a tu perfil para configurar la guardia." }
        dao.guardarConfig(ConfigJornadaEntity(GUARDIA + placa, JornadaMapeo.json(g), pendiente = true))
    }

    /** Quién dirige cada cuadrilla, para el reporte de guardia. */
    suspend fun encargados(placas: List<String>): Map<String, String> = coroutineScope {
        placas.filter { it.isNotBlank() }.map { placa ->
            async { placa to JornadaMapeo.guardia(JornadaMapeo.texto(remoto.child("guardias").child(normalizarPlaca(placa)).get().awaitRtdb(10_000L)))?.encargado }
        }.awaitAll().mapNotNull { (p, uid) -> uid?.let { p to it } }.toMap()
    }

    /** Cuáles de esas cuadrillas están de guardia ahora. Sin red, las que se sepan. */
    suspend fun deGuardia(placas: List<String>, ahora: Long = System.currentTimeMillis()): Set<String> = coroutineScope {
        placas.map { placa ->
            async {
                val g = try { JornadaMapeo.guardia(JornadaMapeo.texto(remoto.child("guardias").child(normalizarPlaca(placa)).get().awaitRtdb(10_000L))) } catch (e: CancellationException) { throw e } catch (_: Exception) { guardia(normalizarPlaca(placa)) }
                placa.takeIf { g?.enGuardia(ahora) == true }
            }
        }.awaitAll().filterNotNull().toSet()
    }

    suspend fun enGuardia(ahora: Long = System.currentTimeMillis()): Boolean =
        trabajador()?.placa?.takeIf { it.isNotBlank() }?.let { guardia(it) }?.enGuardia(ahora) == true

    // ─── Planilla del día ───────────────────────────────────────────────────

    fun observarTramos(uid: String, desde: LocalDate, hasta: LocalDate) =
        dao.observarTramos(uid, desde.toString(), hasta.toString())

    suspend fun tramos(uid: String, desde: LocalDate, hasta: LocalDate) =
        dao.tramos(uid, desde.toString(), hasta.toString())

    fun observarPlanilla(uid: String, dia: LocalDate) = dao.observarPlanilla(uid, dia.toString())

    fun observarPlanillas(uid: String, desde: LocalDate, hasta: LocalDate) = dao.observarPlanillas(uid, desde.toString(), hasta.toString())

    suspend fun planillas(uid: String, desde: LocalDate, hasta: LocalDate) =
        dao.planillas(uid, desde.toString(), hasta.toString())

    suspend fun enCurso(): TramoEntity? = trabajador()?.let { dao.enCurso(it.uid) }

    /** Guarda un tramo hecho a mano o corregido. Con [paraCompaneros] lo comparte con quienes participaron. */
    suspend fun guardarTramo(tramo: TramoEntity) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión para guardar.")
        val previo = dao.tramo(yo.uid, tramo.id)
        candado.withLock {
            // Al cambiar la hora de inicio el tramo puede pasar a otro día.
            val dias = setOfNotNull(previo?.dia, tramo.dia)
            dias.forEach { exigirAbierta(yo.uid, it) }
            db.withTransaction {
                val nuevo = tramo.copy(uid = yo.uid, placa = tramo.placa ?: yo.placa, updatedAt = System.currentTimeMillis())
                dao.guardarTramos(listOf(nuevo))
                dias.forEach { marcarCambio(yo.uid, it) }
                if (!nuevo.eliminado && nuevo.labor.isNotBlank()) dao.marcarUso(nuevo.labor, nuevo.updatedAt)
            }
        }
        guardarMateriales(yo, previo, tramo)
        JornadaWorker.ahora(app)
    }

    /** La misma labor en cada rato vacío de la jornada; el material y las fotos van una sola vez. */
    suspend fun completarJornada(primero: TramoEntity, ratos: List<Intervalo>) {
        guardarTramo(primero)
        val solo = CatalogoLabores.leerTrabajo(primero.trabajoJson)?.copy(m = emptyList(), f = emptyList())?.let(CatalogoLabores::escribir)
        val desde = System.currentTimeMillis()
        ratos.drop(1).forEachIndexed { i, r ->
            guardarTramo(primero.copy(id = "${primero.id.substringBeforeLast('_')}_${desde + i + 1}", inicio = r.inicio, fin = r.fin, trabajoJson = solo))
        }
    }

    /** Descuenta del camión el material de una labor propia y lo deja listo para el descargo. Los compañeros solo la ven. */
    private suspend fun guardarMateriales(yo: Trabajador, previo: TramoEntity?, tramo: TramoEntity) {
        val antes = previo?.takeIf { !it.eliminado }?.let { CatalogoLabores.leerTrabajo(it.trabajoJson)?.m }.orEmpty()
        val ahora = tramo.takeIf { !it.eliminado }?.let { CatalogoLabores.leerTrabajo(it.trabajoJson)?.m }.orEmpty()
        val placa = (tramo.placa ?: previo?.placa ?: yo.placa).ifBlank { return }
        if (!tramo.id.startsWith("LA_${yo.uid}_") || (antes.isEmpty() && ahora.isEmpty())) return
        AveriasRepository(db).consumirEnColaboracion(tramo.id, placa, ahora, yo.uid, yo.nombre, antes)
        Descargos.avisarLabor(app, yo, tramo, placa, ahora)
    }

    suspend fun eliminarTramo(tramo: TramoEntity) = guardarTramo(tramo.copy(eliminado = true, editado = true))

    suspend fun enviarPlanilla(dia: LocalDate, firma: String) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión para enviar.")
        candado.withLock {
            exigirAbierta(yo.uid, dia.toString())
            check(dao.tramos(yo.uid, dia.toString(), dia.toString()).none { it.fin == null }) {
                "Hay una actividad en curso. Finalízala antes de enviar."
            }
            val ahora = System.currentTimeMillis()
            val falta = CalculoJornada.porRegistrar(dia, dao.tramos(yo.uid, dia.toString(), dia.toString()).map { it.intervalo(ahora, yo.contrato) }, parametros())
            check(falta == 0) { "Faltan ${duracionTexto(falta)} para completar la jornada." }
            dao.guardarPlanilla(
                (dao.planilla(yo.uid, dia.toString()) ?: PlanillaDiaEntity(yo.uid, dia.toString())).copy(
                    estado = EstadoPlanilla.ENVIADA.name, firma = firma, comentario = null,
                    pendiente = true, updatedAt = System.currentTimeMillis()
                )
            )
        }
        JornadaWorker.ahora(app)
    }

    private suspend fun exigirAbierta(uid: String, dia: String) =
        check(dao.planilla(uid, dia)?.estado != EstadoPlanilla.APROBADA.name) {
            "La planilla de ese día ya fue aprobada y no se puede cambiar."
        }

    /** Un cambio deja sin efecto la firma y el envío: lo revisado debe ser lo que se firmó. */
    private suspend fun marcarCambio(uid: String, dia: String) {
        val actual = dao.planilla(uid, dia) ?: PlanillaDiaEntity(uid, dia)
        val estado = if (actual.estado == EstadoPlanilla.ENVIADA.name) EstadoPlanilla.ABIERTA.name else actual.estado
        dao.guardarPlanilla(
            actual.copy(estado = estado, firma = null, pendiente = true, updatedAt = System.currentTimeMillis())
        )
    }

    /** Trae a la planilla el trabajo registrado en los demás módulos. Repetirlo no duplica nada. */
    suspend fun armarDia(dia: LocalDate) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: return@withContext
        candado.withLock {
            if (dao.planilla(yo.uid, dia.toString())?.estado == EstadoPlanilla.APROBADA.name) return@withLock
            val derivados = derivar(yo, dia, dia)
            val previos = dao.tramosDelDia(yo.uid, dia.toString()).associateBy { it.id }
            val otrosDias = mutableSetOf<String>()
            val cambiados = derivados.mapNotNull { derivado ->
                // Buscar por id y no por día: si se corrigió la hora puede estar en otra fecha.
                val previo = previos[derivado.id] ?: dao.tramo(yo.uid, derivado.id)
                val nuevo = conLoPropio(derivado, previo)
                when {
                    previo == null -> nuevo
                    // Lo que quitó la persona lleva `editado`; lo retirado solo puede volver.
                    previo.editado -> null
                    previo == nuevo.copy(updatedAt = previo.updatedAt) -> null
                    else -> nuevo.also { if (!previo.eliminado && previo.dia != nuevo.dia) otrosDias += previo.dia }
                }
            }
            // Lo que ya no existe en su módulo (caso revertido, técnico quitado) sale de la planilla.
            val vigentes = derivados.map { it.id }.toSet()
            val sobrantes = previos.values.filter {
                !it.editado && !it.eliminado && it.id !in vigentes && it.tipo != TipoTramo.LABOR.name
            }.map { it.copy(eliminado = true, editado = false, updatedAt = System.currentTimeMillis()) }
            if (cambiados.isEmpty() && sobrantes.isEmpty()) return@withLock
            db.withTransaction {
                dao.guardarTramos(cambiados + sobrantes)
                marcarCambio(yo.uid, dia.toString())
                // Salió de la planilla de otro día: también hay que subir aquella.
                otrosDias.filter { dao.planilla(yo.uid, it)?.estado != EstadoPlanilla.APROBADA.name }.forEach { marcarCambio(yo.uid, it) }
            }
        }
    }

    /** La orden y el traslado se ponen en la planilla: no vienen del caso y no se pierden al actualizarlo. */
    private fun conLoPropio(nuevo: TramoEntity, previo: TramoEntity?) = if (previo == null) nuevo else nuevo.copy(
        ordenSap = previo.ordenSap?.ifBlank { null } ?: nuevo.ordenSap, trasladoAntes = previo.trasladoAntes, trasladoDespues = previo.trasladoDespues
    )

    /** El trabajo ya registrado en los demás módulos, como tramos. No guarda nada. */
    private suspend fun derivar(yo: Trabajador, primero: LocalDate, ultimo: LocalDate): List<TramoEntity> {
        val desde = primero.aMillis()
        val hasta = ultimo.aMillis(1440)
        val hechas = if (yo.placa.isBlank()) emptyList() else dao.colaboracionesHechas(yo.placa, desde, hasta - 1)
        val colaboradas = hechas.map { it.referencia }.toSet()

        return buildList {
            dao.averiasAtendidas(yo.uid, yo.cedula, desde, hasta)
                // Las cerradas junto con otra ya están en las horas de esa otra. En las que ayudó cuentan las horas de su cuadrilla, no las de quien la invitó.
                .filter { it.caseId !in colaboradas && !(!it.vinculadaA.isNullOrBlank() && it.kilometrajeInicio == null) && !it.estado.contains("anulada", ignoreCase = true) }
                .forEach { a ->
                    add(
                        TramoEntity(
                            id = idTramo("AV", a.caseId), uid = yo.uid, dia = "",
                            inicio = a.atencionHoraInicioMillis ?: return@forEach,
                            fin = a.atencionHoraFinalMillis?.takeIf { it > 0 },
                            tipo = TipoTramo.AVERIA.name, labor = "Atención de avería", referencia = a.caseId,
                            detalle = a.causa, lugar = a.localizacion ?: a.direccion ?: a.nombreAgencia,
                            placa = normalizarPlaca(a.vehiculoAsignado).ifBlank { yo.placa },
                            participantesJson = a.tecnicosAtendieronJson,
                            kmInicio = a.kilometrajeInicio, kmFin = a.kilometrajeFinal
                        )
                    )
                }
            dao.luminariasReparadas(yo.cedula, desde, hasta).forEach { l ->
                val fin = l.fechaReparacion ?: return@forEach
                add(
                    TramoEntity(
                        id = "LU_${l.id}", uid = yo.uid, dia = "",
                        inicio = l.horaInicio ?: fin, fin = fin,
                        tipo = TipoTramo.LUMINARIA.name, labor = "Reparación de luminaria",
                        referencia = l.localizacion, detalle = l.observaciones, lugar = l.localizacion,
                        placa = db.vehiculoDao().buscarPorId(l.vehiculoId)
                            ?.let { normalizarPlaca(it.placaRaw.ifBlank { it.placa.toString() }) } ?: yo.placa,
                        participantesJson = l.tecnicosJson
                            ?: TecnicosSerializer.toJson(listOf(TecnicoAtencion(cedula = l.ejecutorCedula, nombre = l.ejecutorNombre)))
                    )
                )
            }
            dao.programacionesAtendidas(yo.uid, desde, hasta).forEach { o ->
                add(
                    TramoEntity(
                        id = idTramo("PR", o.programacionId), uid = yo.uid, dia = "",
                        inicio = o.fechaInicioAtencion ?: return@forEach, fin = o.fechaFinalizacion,
                        tipo = TipoTramo.PROGRAMACION.name, labor = o.actividad, ordenSap = CatalogoLabores.ordenDeCuenta(o.cuenta), referencia = o.programacionId,
                        detalle = o.descripcionAtencion, lugar = o.localizacion, placa = normalizarPlaca(o.placa),
                        participantesJson = o.tecnicosAtendieronJson
                    )
                )
            }
            hechas.filter { TecnicosSerializer.fromJson(it.respTecnicosJson).any(yo::es) }.forEach { c ->
                add(
                    TramoEntity(
                        id = "CO_${c.id}", uid = yo.uid, dia = "",
                        inicio = c.respInicio ?: return@forEach, fin = c.respFin,
                        tipo = TipoTramo.COLABORACION.name, labor = "Colaboración con cuadrilla ${c.placaOrigen}",
                        referencia = c.referencia, detalle = c.respDetalle, lugar = c.lugar, placa = c.placaDestino,
                        participantesJson = c.respTecnicosJson, kmInicio = c.respKmInicio, kmFin = c.respKmFin
                    )
                )
            }
        }.map { it.copy(dia = it.inicio.diaCr().toString()) }
    }

    /**
     * La planilla de un período tal como quedaría al armar cada día, sin escribir: un reporte no debe
     * reabrir una planilla firmada.
     */
    suspend fun trabajo(primero: LocalDate, ultimo: LocalDate): List<TramoEntity> = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: return@withContext emptyList()
        val aprobadas = dao.planillas(yo.uid, primero.toString(), ultimo.toString())
            .filter { it.estado == EstadoPlanilla.APROBADA.name }.map { it.dia }.toSet()
        val guardados = dao.tramosYQuitados(yo.uid, primero.toString(), ultimo.toString()).associateBy { it.id }
        val derivados = derivar(yo, primero, ultimo).associateBy { it.id }
        val vigentes = guardados.values.filter {
            !it.eliminado && (it.editado || it.dia in aprobadas || it.tipo == TipoTramo.LABOR.name || it.id in derivados)
        }.map { if (it.editado || it.dia in aprobadas) it else derivados[it.id]?.let { d -> conLoPropio(d, it) } ?: it }
        val nuevos = derivados.values.filter { d ->
            val previo = guardados[d.id] ?: dao.tramo(yo.uid, d.id)
            d.dia !in aprobadas && (previo == null || (!previo.editado && (previo.eliminado || previo.id !in guardados)))
        }
        (vigentes + nuevos).sortedBy { it.inicio }
    }

    // ─── Colaboración entre cuadrillas ──────────────────────────────────────

    /** Días ya comprobados con el servidor: no se vuelven a pedir en un rato. */
    private val comprobados = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Días de trabajo sin nada registrado, aquí ni en el servidor. Nulo si no lleva planilla o no se pudo comprobar:
     * mejor no decir nada que reclamar un día que sí tiene registro.
     */
    suspend fun diasSinActividad(soloUltimo: Boolean = false): List<LocalDate>? = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: return@withContext null
        val rol = db.usuarioDao().getByUid(yo.uid)?.rol
        if (Rol.esCoordinador(rol) || Rol.esAdministrador(rol)) return@withContext null
        val p = parametros()
        val hoy = hoy()
        val desde = hoy.minusDays(Ausencias.DIAS_QUE_REVISA)
        suspend fun faltan(): List<LocalDate> {
            val con = (dao.tramos(yo.uid, desde.toString(), hoy.toString()) + derivar(yo, desde, hoy)).map { LocalDate.parse(it.dia) }.toSet()
            val creada = FirebaseAuth.getInstance().currentUser?.metadata?.creationTimestamp?.takeIf { it > 0 }
            val ultimo = Ausencias.ultimoLaboral(hoy, p)
            return Ausencias.diasSinActividad(hoy, con, p, creada).filter { !soloUltimo || it == ultimo }
        }
        val ahora = System.currentTimeMillis()
        try {
            faltan().filter { ahora - (comprobados["${yo.uid}$it"] ?: 0) > COMPROBADO_MS }.forEach { dia ->
                restaurar(yo, dia)
                recibirCompartidos(yo, dia)
                comprobados["${yo.uid}$dia"] = ahora
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext null
        }
        faltan()
    }

    /** Anota el motivo en cada día. Si ya tiene algo registrado, no se toca. */
    suspend fun registrarAusencia(dias: List<LocalDate>, motivo: String) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión para guardar.")
        val p = parametros()
        var n = System.currentTimeMillis()
        dias.forEach { dia ->
            if (dao.tramos(yo.uid, dia.toString(), dia.toString()).isNotEmpty()) return@forEach
            Ausencias.laboresDe(dia, motivo, p, CatalogoLabores.de(app)).forEach { l ->
                guardarTramo(TramoEntity(id = "LA_${yo.uid}_${n++}", uid = yo.uid, dia = dia.toString(), inicio = l.inicio, fin = l.fin, tipo = TipoTramo.LABOR.name, labor = l.labor,
                    participantesJson = TecnicosSerializer.toJson(listOf(yo.comoTecnico())), trabajoJson = l.trabajo))
            }
        }
    }

    suspend fun sinHacer(): List<SinHacer> = withContext(Dispatchers.IO) {
        val u = sesion()?.let { db.usuarioDao().getByUid(it) } ?: return@withContext emptyList()
        dao.averiasAbiertas().sortedBy { it.fechaInicioMillis }.filter { it.pendientePara(u) }.map { SinHacer("Avería ${it.numero}", it.direccion ?: it.localizacion.orEmpty(), it.caseId) } +
            dao.programacionesAbiertas().sortedBy { it.fechaAsignacion }.filter { VehiculoPlacaUtils.mismaPlaca(it.placa, u.placaVehiculo) }.map { SinHacer(it.actividad, it.localizacion, null) }
    }

    fun observarSolicitudes(placa: String) = dao.observarSolicitudes(placa)
    fun observarColaboraciones(referencia: String) = dao.observarColaboraciones(referencia)
    suspend fun colaboracion(id: String) = dao.colaboracion(id)

    /** Guarda la solicitud y la envía enseguida. Devuelve qué pasó, para decírselo a quien la pidió. */
    suspend fun invitarCuadrilla(tipo: TipoTramo, referencia: String, titulo: String, lugar: String?, placaDestino: String, inicio: Long, fin: Long?): String = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión.")
        val destino = normalizarPlaca(placaDestino)
        require(yo.placa.isNotBlank()) { "Tu perfil no tiene vehículo: sin él la otra cuadrilla no puede responderte." }
        require(destino.isNotBlank()) { "Elige la cuadrilla que colaboró." }
        require(destino != yo.placa) { "Esa es tu propia cuadrilla: agrega a tus compañeros en Técnicos." }
        // El id sale del caso y las dos placas: invitar dos veces no duplica la solicitud.
        val id = "${clave(referencia)}_${yo.placa}_$destino"
        check(dao.colaboracion(id)?.estado != EstadoColaboracion.COMPLETADA.name) { "Esa cuadrilla ya completó sus datos." }
        val c = ColaboracionEntity(
            id = id, tipo = tipo.name, referencia = referencia, titulo = titulo, lugar = lugar,
            placaOrigen = yo.placa, placaDestino = destino, origenUid = yo.uid, origenNombre = yo.nombre, inicio = inicio, fin = fin
        )
        dao.guardarColaboracion(c)
        JornadaWorker.ahora(app)
        val nodo = remoto.child("colaboraciones").child(destino).child(id)
        val enviada = try {
            // `avisados` lo escribe el servidor al avisar: se borra para no leer el de un envío anterior.
            nodo.updateChildren(JornadaMapeo.mapa(c) + ("avisados" to null)).awaitRtdb(8_000L)
            dao.marcarColaboracionSubida(id, c.updatedAt)
            true
        } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("solicitud", e); false }
        CuadrillasAverias.resultadoSolicitud(placaDestino, enviada, if (enviada) avisados(nodo) else null)
    }

    /** A cuántas personas les llegó; nulo si el servidor no contesta a tiempo. */
    private suspend fun avisados(nodo: DatabaseReference): Int? {
        repeat(5) {
            delay(1_600L)
            val n = try { nodo.child("avisados").get().awaitRtdb(3_000L).value as? Number } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (n != null) return n.toInt()
        }
        return null
    }

    /** Kilometraje que ya tiene anotado ese vehículo. */
    suspend fun ultimaLectura(placa: String): Double? = VehiculoPlacaUtils.parsePlacaLong(placa)?.let { db.vehiculoDao().buscarPorPlaca(it) }?.kmActual?.takeIf { it > 0 }

    suspend fun cancelarColaboracion(id: String) {
        val previa = dao.colaboracion(id)?.takeIf { it.estado == EstadoColaboracion.PENDIENTE.name } ?: return
        dao.guardarColaboracion(previa.copy(estado = EstadoColaboracion.CANCELADA.name, pendiente = true, updatedAt = System.currentTimeMillis()))
        JornadaWorker.ahora(app)
    }

    suspend fun responderColaboracion(
        id: String, inicio: Long, fin: Long, kmInicio: Double?, kmFin: Double?,
        tecnicos: List<TecnicoAtencion>, materiales: List<MaterialUso>, detalle: String
    ) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión.")
        val previa = dao.colaboracion(id) ?: error("La solicitud ya no existe.")
        check(previa.estado == EstadoColaboracion.PENDIENTE.name) { "Otro integrante ya completó estos datos." }
        dao.guardarColaboracion(
            previa.copy(
                estado = EstadoColaboracion.COMPLETADA.name, respInicio = inicio, respFin = fin,
                respKmInicio = kmInicio, respKmFin = kmFin, respTecnicosJson = TecnicosSerializer.toJson(tecnicos),
                respMaterialesJson = MaterialesSerializer.toJson(materiales), respDetalle = detalle.ifBlank { null },
                respNombre = yo.nombre, pendiente = true, updatedAt = System.currentTimeMillis()
            )
        )
        VehiculoRepository.getInstance(app).lecturaDeCaso(previa.placaDestino, kmFin)
        AveriasRepository(db).consumirEnColaboracion(previa.referencia, previa.placaDestino, materiales, yo.uid, yo.nombre)
        armarDia(inicio.diaCr())
        JornadaWorker.ahora(app)
    }

    suspend fun rechazarColaboracion(id: String) {
        val previa = dao.colaboracion(id) ?: return
        dao.guardarColaboracion(
            previa.copy(
                estado = EstadoColaboracion.RECHAZADA.name, respNombre = trabajador()?.nombre,
                pendiente = true, updatedAt = System.currentTimeMillis()
            )
        )
        JornadaWorker.ahora(app)
    }

    // ─── Catálogo de labores ────────────────────────────────────────────────

    suspend fun labores(): List<LaborEntity> {
        val guardadas = dao.labores()
        if (guardadas.any { it.id.startsWith("base_") }) return guardadas.filterNot { it.id.startsWith(CIRCUITO) }
        dao.agregarLabores(ProgramacionCatalogo.TIPOS_LABOR.map { LaborEntity("base_" + clave(it), it, "General") })
        return dao.labores()
    }

    /** El circuito de cada orden SAP que tiene uno solo. */
    suspend fun circuitoDeOrdenes(): Map<String, String> = dao.labores().mapNotNull { l -> l.circuito?.takeIf { ',' !in it }?.let { c -> l.ordenSap?.let { it to c } } }.toMap()

    /** Cómo se llama cada circuito, para elegirlo. */
    suspend fun circuitos(): Map<String, String> = dao.labores().filter { it.id.startsWith(CIRCUITO) }.associate { it.id.removePrefix(CIRCUITO) to it.nombre }

    /** Órdenes SAP y labores propias de la subregión. La lista resumida pesa unos 55 KB: se baja una vez al mes. */
    suspend fun actualizarCatalogo(forzar: Boolean = false): Int = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: return@withContext 0
        val preferencias = DataStoreManager.getInstance(app)
        val ultima = preferencias.getSyncMeta(META_CATALOGO)
        val raiz = FirebaseDatabase.getInstance(URL_ORDENES).reference.child("pm_catalogos")
        // Unos bytes para saber si publicaron otra lista, sin esperar al mes.
        val version = raiz.child("version").get().awaitRtdb(CATALOGO_ESPERA_MS).value?.toString()?.toLongOrNull() ?: 0L
        val vigente = System.currentTimeMillis() - ultima < CATALOGO_VIGENCIA_MS && version == preferencias.getSyncMeta(META_VERSION)
        if (!forzar && vigente) return@withContext 0
        val nuevas = mutableListOf<LaborEntity>()

        // Sin respuesta se vuelve a intentar: antes quedaba un mes sin órdenes por un solo fallo de red.
        val region = (RtdbNodeResolver.claves(raiz) ?: throw java.io.IOException(SIN_LISTA)).firstOrNull { RtdbNodeResolver.mismaRegion(it, yo.region) }
        val subs = region?.let { RtdbNodeResolver.claves(raiz.child(it)) ?: throw java.io.IOException(SIN_LISTA) }.orEmpty()
        // Un mismo catálogo puede cubrir varias subregiones de la región.
        val sub = subs.firstOrNull { RtdbNodeResolver.normalizar(it).orEmpty() in yo.subregion } ?: subs.firstOrNull()
        if (region != null && sub != null) {
            val (ordenes, circuitos) = CatalogoLabores.leerOrdenes(raiz.child(region).child(sub).child("lista").get().awaitRtdb(CATALOGO_ESPERA_MS).value?.toString().orEmpty())
            if (ordenes.isNotEmpty()) dao.renovarOrdenes(
                ordenes.map { LaborEntity("sap_" + clave(it.orden), it.nombre.enOracion(), "Orden SAP", it.orden, circuito = it.circuitos.joinToString(",").ifEmpty { null }) } +
                    circuitos.map { (codigo, nombre) -> LaborEntity(CIRCUITO + codigo, nombre, "Circuito") }
            ) else raiz.child(region).child(sub).child("ordenesSap").get().awaitRtdb(CATALOGO_ESPERA_MS).children.forEach { o ->
                val orden = o.child("ordenSap").value?.toString() ?: return@forEach
                val nombre = o.texto("nombreSap")?.replace(Regex("\\s+"), " ")?.enOracion() ?: return@forEach
                nuevas += LaborEntity(
                    "sap_" + clave(orden), nombre, categoria(o.texto("categoriaId")), orden, o.texto("agenciaId")
                )
            }
        }
        remoto.child("labores").child(yo.subregion).get().awaitRtdb(CATALOGO_ESPERA_MS).children.forEach { l ->
            nuevas += LaborEntity("propia_${l.key}", l.texto("nombre") ?: return@forEach, l.texto("categoria").orEmpty(), l.texto("ordenSap"))
        }
        dao.agregarLabores(nuevas)
        // Sin lista para esta región se vuelve a preguntar: pudo publicarse después.
        if (region == null) return@withContext nuevas.size
        preferencias.setSyncMeta(META_CATALOGO, System.currentTimeMillis())
        preferencias.setSyncMeta(META_VERSION, version)
        nuevas.size
    }

    /** Publica el catálogo que carga la jefatura para toda la subregión. */
    suspend fun importarLabores(labores: List<LaborEntity>) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión.")
        val cambios = labores.associate { l ->
            idPropia(l) to mapOf("nombre" to l.nombre, "categoria" to l.categoria, "ordenSap" to l.ordenSap)
        }
        remoto.child("labores").child(yo.subregion).updateChildren(cambios).awaitRtdb()
        dao.agregarLabores(labores.map { it.copy(id = "propia_" + idPropia(it)) })
    }

    private fun idPropia(l: LaborEntity): String =
        RtdbNodeResolver.normalizar(l.nombre + l.ordenSap.orEmpty())?.take(120) ?: "sin_nombre"

    private fun categoria(id: String?) = when (id) {
        "alumbrado_publico" -> "Alumbrado público"
        "redes_mt_bt" -> "Redes MT/BT"
        "inspeccion_control" -> "Inspección y control"
        "administrativo" -> "Administrativo"
        "comercial" -> "Comercial"
        else -> id.orEmpty()
    }

    private fun String.enOracion() = lowercase(java.util.Locale("es", "CR")).replaceFirstChar { it.titlecase() }

    // ─── Sincronización ─────────────────────────────────────────────────────

    /** Sube lo pendiente, baja lo que afecta a esta persona y rearma los [dias] indicados. */
    suspend fun sincronizar(dias: Collection<LocalDate> = listOf(hoy(), hoy().minusDays(1))) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: return@withContext
        val fallos = mutableListOf<Exception>()
        // Cada paso por separado: que falle uno no debe dejar la planilla sin armar ni subir.
        suspend fun paso(bloque: suspend () -> Unit) {
            try {
                bloque()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallos += e
            }
        }
        paso { sincronizarConfig(yo) }
        paso { sincronizarColaboraciones(yo) }
        paso { Descargos.subirPendientes(app, yo.uid) }
        dias.distinct().forEach { dia ->
            paso { restaurar(yo, dia) }
            paso { recibirCompartidos(yo, dia) }
            paso { armarDia(dia) }
        }
        paso { subirPlanillas(yo) }
        paso { bajarRevisiones(yo) }
        fallos.firstOrNull()?.let {
            ErrorReporter.registrar("planillas", it)
            throw it
        }
    }

    private suspend fun sincronizarConfig(yo: Trabajador) {
        dao.configPorSubir().forEach { c ->
            val ref = if (c.clave == PARAMETROS) remoto.child("parametros").child(yo.subregion)
            else remoto.child("guardias").child(c.clave.removePrefix(GUARDIA))
            ref.setValue(JornadaMapeo.mapa(c.json)).awaitRtdb()
            dao.guardarConfig(c.copy(pendiente = false))
        }
        JornadaMapeo.texto(remoto.child("parametros").child(yo.subregion).get().awaitRtdb())
            ?.let { dao.guardarConfig(ConfigJornadaEntity(PARAMETROS, it)) }
        if (yo.placa.isNotBlank()) {
            JornadaMapeo.texto(remoto.child("guardias").child(yo.placa).get().awaitRtdb())
                ?.let { dao.guardarConfig(ConfigJornadaEntity(GUARDIA + yo.placa, it)) }
        }
    }

    private suspend fun sincronizarColaboraciones(yo: Trabajador) {
        val nodo = remoto.child("colaboraciones")
        dao.colaboracionesPorSubir().forEach { c ->
            Rechazos.subir("solicitud ${c.id}, ${c.updatedAt}") { nodo.child(c.placaDestino).child(c.id).updateChildren(JornadaMapeo.mapa(c)).awaitRtdb() }
            dao.marcarColaboracionSubida(c.id, c.updatedAt)
        }
        val desde = (System.currentTimeMillis() - COLABORACION_VENTANA_MS).toDouble()
        if (yo.placa.isNotBlank()) {
            nodo.child(yo.placa).orderByChild("updatedAt").startAt(desde).get().awaitRtdb().children.forEach { recibir(it) }
        }
        dao.colaboracionesEsperando(yo.uid, desde.toLong()).forEach { c ->
            recibir(nodo.child(c.placaDestino).child(c.id).get().awaitRtdb())
            val actual = dao.colaboracion(c.id) ?: return@forEach
            if (actual.estado == EstadoColaboracion.COMPLETADA.name) {
                if (actual.tipo == TipoTramo.AVERIA.name) {
                    AveriasRepository(db).sumarTecnicos(actual.referencia, TecnicosSerializer.fromJson(actual.respTecnicosJson))
                }
                dao.guardarColaboracion(actual.copy(aplicada = true))
            }
        }
    }

    private suspend fun recibir(s: DataSnapshot) {
        val remota = JornadaMapeo.colaboracion(s) ?: return
        val local = dao.colaboracion(remota.id)
        if (local == null || (!local.pendiente && remota.updatedAt > local.updatedAt)) {
            dao.guardarColaboracion(remota.copy(aplicada = local?.aplicada ?: false))
        }
    }

    /** Labores que un compañero de cuadrilla registró indicando que trabajaron juntos. */
    private suspend fun recibirCompartidos(yo: Trabajador, dia: LocalDate) {
        if (yo.placa.isBlank()) return
        val recibidos = remoto.child("cuadrillas").child(yo.placa).child(dia.toString()).get().awaitRtdb().children
            .mapNotNull { JornadaMapeo.tramo(it, yo.uid) }
            // Si el autor quitó a esta persona, para ella el tramo deja de existir.
            .map { t -> if (TecnicosSerializer.fromJson(t.participantesJson).any(yo::es)) t else t.copy(eliminado = true) }
        candado.withLock {
            if (dao.planilla(yo.uid, dia.toString())?.estado == EstadoPlanilla.APROBADA.name) return
            val nuevos = recibidos.filter { r ->
                val local = dao.tramo(yo.uid, r.id)
                if (local == null) !r.eliminado else !local.editado && r.updatedAt > local.updatedAt
            }
            if (nuevos.isEmpty()) return
            db.withTransaction {
                dao.guardarTramos(nuevos.map { it.copy(editado = false) })
                marcarCambio(yo.uid, dia.toString())
            }
        }
    }

    /**
     * Trae lo que esta persona registró en otro teléfono o en la web. Con cambios sin subir se unen
     * tramo por tramo; subir encima sin mirar borraba lo hecho en el otro equipo.
     */
    private suspend fun restaurar(yo: Trabajador, dia: LocalDate) {
        val s = remoto.child("planillas").child(yo.subregion).child(dia.toString()).child(yo.uid).get().awaitRtdb()
        val remota = aPlanillaEquipo(s, dia) ?: return
        candado.withLock { unirRemota(yo.uid, remota) }
    }

    @VisibleForTesting
    internal suspend fun unirRemota(uid: String, remota: PlanillaEquipo) {
        val dia = remota.dia.toString()
        val local = dao.planilla(uid, dia)
        if (local != null && remota.updatedAt <= local.updatedAt && !local.pendiente) return
        if (local?.estado == EstadoPlanilla.APROBADA.name) return
        val previos = dao.tramosDelDia(uid, dia).associateBy { it.id }
        // Buscar por id y no por día: si aquí se corrigió la hora, el tramo puede estar en otra fecha.
        val nuevos = remota.tramos.filter { r -> (previos[r.id] ?: dao.tramo(uid, r.id))?.let { r.updatedAt > it.updatedAt } ?: true }
        val quitados = previos.values
            .filter { !it.eliminado && it.id in remota.quitados && it.updatedAt < remota.updatedAt }
            .map { it.copy(eliminado = true, editado = true, updatedAt = remota.updatedAt) }
        db.withTransaction {
            dao.guardarTramos(nuevos + quitados)
            if (local == null || !local.pendiente) {
                dao.guardarPlanilla(
                    PlanillaDiaEntity(
                        uid, dia, remota.estado.name, remota.firma, remota.comentario,
                        remota.revisadoPor, pendiente = false, updatedAt = remota.updatedAt
                    )
                )
            } else if (nuevos.isNotEmpty() || quitados.isNotEmpty()) {
                marcarCambio(uid, dia)
            }
        }
    }

    private suspend fun subirPlanillas(yo: Trabajador) {
        val p = parametros()
        dao.planillasPorSubir(yo.uid).forEach { planilla ->
            val todos = dao.tramosDelDia(yo.uid, planilla.dia)
            val vigentes = todos.filter { !it.eliminado }
            val horas = CalculoJornada.clasificar(vigentes.filter { it.fin != null }.map { it.intervalo(0, yo.contrato) }, p)
            val datos = mapOf(
                "nombre" to yo.nombre, "cedula" to yo.cedula, "placa" to yo.placa, "agencia" to yo.agencia,
                "contrato" to yo.contrato?.codigo, "puesto" to yo.puesto.ifBlank { null }, "centroGestor" to yo.centroGestor.ifBlank { null },
                "estado" to planilla.estado, "firma" to planilla.firma,
                "ordinarias" to horas.ordinarias, "extras" to horas.extras, "feriado" to horas.feriado,
                "updatedAt" to planilla.updatedAt,
                "tramos" to vigentes.associate { it.id to JornadaMapeo.mapa(it) },
                "quitados" to todos.filter { it.eliminado && it.editado }.associate { it.id to true }
            )
            val cambios = HashMap<String, Any?>()
            cambios["planillas/${yo.subregion}/${planilla.dia}/${yo.uid}/datos"] = datos
            if (yo.placa.isNotBlank()) {
                // Solo las labores escritas por uno mismo; lo recibido ya lo compartió su autor.
                todos.filter { it.id.startsWith("LA_${yo.uid}_") }
                    .filter { it.eliminado || TecnicosSerializer.fromJson(it.participantesJson).any { t -> !yo.es(t) } }
                    .forEach { cambios["cuadrillas/${yo.placa}/${planilla.dia}/${it.id}"] = JornadaMapeo.mapa(it) }
            }
            Rechazos.subir("planilla ${planilla.dia}, ${planilla.updatedAt}") { remoto.updateChildren(cambios).awaitRtdb() }
            dao.marcarSubida(yo.uid, planilla.dia, planilla.updatedAt)
        }
    }

    private suspend fun bajarRevisiones(yo: Trabajador) {
        dao.planillasEnRevision(yo.uid).forEach { p ->
            val r = remoto.child("planillas").child(yo.subregion).child(p.dia).child(yo.uid).child("revision").get().awaitRtdb()
            if (r.largo("version") != p.updatedAt) return@forEach
            val estado = r.texto("estado") ?: return@forEach
            if (estado != EstadoPlanilla.APROBADA.name && estado != EstadoPlanilla.DEVUELTA.name) return@forEach
            candado.withLock {
                // Si entretanto se editó, la revisión corresponde a una versión que ya no existe.
                if (dao.planilla(yo.uid, p.dia)?.updatedAt != p.updatedAt) return@withLock
                dao.guardarPlanilla(
                    p.copy(estado = estado, comentario = r.texto("comentario"), revisadoPor = r.texto("por"), revisadoEn = r.largo("en"))
                )
            }
        }
    }

    // ─── Jefatura ───────────────────────────────────────────────────────────

    /** Planillas de la subregión entre dos fechas, incluidas. */
    suspend fun equipo(desde: LocalDate, hasta: LocalDate): List<PlanillaEquipo> = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: return@withContext emptyList()
        remoto.child("planillas").child(yo.subregion).orderByKey()
            .startAt(desde.toString()).endAt(hasta.toString()).get().awaitRtdb(CATALOGO_ESPERA_MS).children
            .flatMap { dia ->
                val fecha = JornadaMapeo.fecha(dia.key) ?: return@flatMap emptyList()
                dia.children.mapNotNull { aPlanillaEquipo(it, fecha) }
            }
            .sortedWith(compareBy({ it.dia }, { it.nombre }))
    }

    /** Planillas de una persona de otra subregión o de la propia, para su ficha. */
    suspend fun dePersona(subregion: String, uid: String, desde: LocalDate, hasta: LocalDate): List<PlanillaEquipo> = coroutineScope {
        generateSequence(desde) { it.plusDays(1).takeIf { d -> d <= hasta } }.map { dia ->
            async { aPlanillaEquipo(remoto.child("planillas/$subregion/$dia/$uid").get().awaitRtdb(CATALOGO_ESPERA_MS), dia) }
        }.toList().awaitAll().filterNotNull()
    }

    private fun aPlanillaEquipo(s: DataSnapshot, dia: LocalDate): PlanillaEquipo? {
        val uid = s.key ?: return null
        val d = s.child("datos")
        val r = s.child("revision")
        val version = d.largo("updatedAt") ?: return null
        val revisada = r.largo("version") == version
        val estado = if (revisada) r.texto("estado") else d.texto("estado")
        return PlanillaEquipo(
            uid = uid, dia = dia, nombre = d.texto("nombre").orEmpty(), cedula = d.texto("cedula").orEmpty(),
            placa = d.texto("placa").orEmpty(), agencia = d.texto("agencia").orEmpty(),
            estado = EstadoPlanilla.values().firstOrNull { it.name == estado } ?: EstadoPlanilla.ABIERTA,
            firma = d.texto("firma"), comentario = r.texto("comentario").takeIf { revisada },
            revisadoPor = r.texto("por").takeIf { revisada }, updatedAt = version,
            tramos = d.child("tramos").children.mapNotNull { JornadaMapeo.tramo(it, uid) }.sortedBy { it.inicio },
            quitados = d.child("quitados").children.mapNotNull { it.key }.toSet(),
            contrato = Contrato.de(d.texto("contrato")), puesto = d.texto("puesto").orEmpty(), centroGestor = d.texto("centroGestor").orEmpty()
        )
    }

    suspend fun revisar(planillas: List<PlanillaEquipo>, estado: EstadoPlanilla, comentario: String?) = withContext(Dispatchers.IO) {
        val yo = trabajador() ?: error("Vuelve a iniciar sesión.")
        check(yo.esSupervisor) { "Solo la jefatura puede revisar planillas." }
        remoto.updateChildren(planillas.associate { p ->
            "planillas/${yo.subregion}/${p.dia}/${p.uid}/revision" to mapOf(
                "estado" to estado.name, "comentario" to comentario, "por" to yo.nombre, "porUid" to yo.uid,
                "en" to System.currentTimeMillis(), "version" to p.updatedAt
            )
        }).awaitRtdb()
    }

    companion object {
        /** Identificador de lo que viene de otro módulo. */
        fun idTramo(prefijo: String, id: String) = "${prefijo}_" + clave(id)

        const val URL_PLANILLAS = "https://tecniapp-ice-planilla.firebaseio.com/"
        private const val URL_ORDENES = "https://tecniapp-ice-ordenes.firebaseio.com/"
        private const val PARAMETROS = "parametros"
        private const val GUARDIA = "guardia:"
        private const val SIN_LISTA = "No se pudo bajar la lista de órdenes."
        private const val META_CATALOGO = "labores_v5"
        private const val META_VERSION = "labores_version"
        private const val CIRCUITO = "cir_"
        private const val CATALOGO_VIGENCIA_MS = 30 * 24 * 3_600_000L
        private const val CATALOGO_ESPERA_MS = 45_000L
        private const val COLABORACION_VENTANA_MS = 30 * 24 * 3_600_000L

        private const val COMPROBADO_MS = 30 * 60_000L
        fun hoy(): LocalDate = System.currentTimeMillis().diaCr()

        /** El autor va en el id para distinguir lo propio de lo que comparte un compañero. */
        fun nuevoIdLabor(uid: String): String = "LA_${uid}_${System.currentTimeMillis()}"

        @Volatile
        private var instancia: JornadaRepository? = null

        fun getInstance(context: Context): JornadaRepository = instancia ?: synchronized(this) {
            instancia ?: JornadaRepository(context.applicationContext).also { instancia = it }
        }
    }
}
