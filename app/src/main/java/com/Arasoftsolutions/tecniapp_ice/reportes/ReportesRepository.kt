package com.Arasoftsolutions.tecniapp_ice.reportes

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.detalleCompleto
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaReparacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.Trabajador
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils.mismaPlaca
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Asignado en este momento a la persona o a su vehículo. */
data class Pendientes(val averias: Int = 0, val luminarias: Int = 0, val ordenes: Int = 0)

data class Reporte(
    val desde: LocalDate,
    val hasta: LocalDate,
    val yo: Trabajador,
    val parametros: ParametrosJornada,
    val tramos: List<TramoEntity>,
    val trabajos: List<Trabajo>,
    val gastos: List<Gasto>,
    val materiales: List<MaterialTotal>,
    val pendientes: Pendientes,
    val generado: Long
) {
    val resumen: Resumen = CalculoReportes.resumen(trabajos, parametros, desde, hasta, generado, yo.contrato)
    val reparos: List<Reparo> = Revision.revisar(trabajos, generado)
}

/** Reúne en un solo objeto todo lo de un período. Lee del teléfono: sirve sin señal y no gasta red. */
class ReportesRepository(context: Context) {
    private val db = AppDatabase.getInstance(context)
    private val dao = db.jornadaDao()
    private val jornada = JornadaRepository.getInstance(context)

    suspend fun cargar(desde: LocalDate, hasta: LocalDate): Reporte? = withContext(Dispatchers.IO) {
        val yo = jornada.trabajador() ?: return@withContext null
        val vehiculos = db.vehiculoDao().getAll()
        val nombres = db.materialDao().observarMaterialesSnapshot().associate { it.codigo to it.descripcion }
        val tramos = jornada.trabajo(desde, hasta)

        val casos = tramos.filter { it.tipo == TipoTramo.AVERIA.name }.mapNotNull { it.referencia }
            .chunked(MAXIMO_POR_CONSULTA).flatMap { db.averiaDao().getByCaseIds(it) }.associateBy { it.caseId }
        val luces = tramos.mapNotNull { it.idLuminaria() }
            .chunked(MAXIMO_POR_CONSULTA).flatMap { dao.luminariasPorId(it) }.associateBy { it.id }
        val gastos = gastos(yo, desde.aMillis(), hasta.aMillis(1440), vehiculos, nombres)
        val porTrabajo = gastos.groupBy({ it.trabajoId }, { it.material })

        val existencias = vehiculos.firstOrNull { mismaPlaca(it.placaTexto(), yo.placa) }
            ?.let { v -> db.inventarioDao().obtenerPorVehiculo(v.id).associate { it.codigoMaterial to it.cantidadDisponible } }.orEmpty()

        Reporte(
            desde, hasta, yo, jornada.parametros(), tramos,
            tramos.map { t -> trabajo(t, casos[t.referencia], luces[t.idLuminaria()], porTrabajo[t.id].orEmpty(), nombres) },
            gastos, CalculoReportes.materiales(gastos, existencias), pendientes(yo, vehiculos), System.currentTimeMillis()
        )
    }

    private fun trabajo(t: TramoEntity, a: AveriaEntity?, l: LuminariaReparacionEntity?, propios: List<Material>, nombres: Map<String, String>): Trabajo {
        val tipo = TipoTramo.values().firstOrNull { it.name == t.tipo } ?: TipoTramo.LABOR
        val tecnicos = TecnicosSerializer.fromJson(t.participantesJson)
        return Trabajo(
            id = t.id, tipo = tipo, inicio = t.inicio, fin = t.fin, referencia = t.referencia, lugar = t.lugar, detalle = t.detalleCompleto, placa = t.placa,
            titulo = if (tipo == TipoTramo.AVERIA) "Avería ${a?.numero ?: t.referencia.orEmpty()}".trim() else t.labor,
            tecnicos = tecnicos.joinToString("\n") { it.nombre }, kmInicio = t.kmInicio, kmFin = t.kmFin,
            trasladoAntes = t.trasladoAntes ?: 0, trasladoDespues = t.trasladoDespues ?: 0,
            // En un caso de otro vehículo se ve lo que se usó, aunque no salga del inventario propio.
            materiales = propios.ifEmpty { if (tipo == TipoTramo.LABOR) deLabor(t) else leerMateriales(a?.materialesDetalleJson ?: l?.materialesJson, nombres) },
            caso = a?.let {
                Caso(
                    numero = it.numero, reportada = it.fechaInicioMillis, salida = it.atencionHoraInicioMillis, llegada = it.horaLlegadaMillis, final = it.atencionHoraFinalMillis,
                    estado = it.estado, causa = it.causa.orEmpty(), agencia = it.nombreAgencia ?: it.agencia.orEmpty(),
                    localizacion = it.localizacion.orEmpty(), direccion = it.direccion.orEmpty(), cliente = it.cliente.orEmpty(), nise = it.nise.orEmpty(),
                    medidor = it.numeroMedidor.orEmpty(), clientes = it.clientesAfectados?.trim()?.toIntOrNull()?.takeIf { n -> n > 0 },
                    observaciones = it.observaciones.orEmpty(), conTecnicos = tecnicos.isNotEmpty()
                )
            },
            ordenSap = t.ordenSap, sinHoraInicio = l != null && l.horaInicio == null && !t.editado,
            editado = t.editado
        )
    }

    private fun deLabor(t: TramoEntity) = CatalogoLabores.leerTrabajo(t.trabajoJson)?.m.orEmpty().map { Material(it.codigo, it.descripcion.ifBlank { it.codigo }, it.cantidad.toDouble()) }

    /** Lo que salió del vehículo. Sin vehículo asignado, lo de los casos que atendió la persona. */
    private suspend fun gastos(yo: Trabajador, desde: Long, hasta: Long, vehiculos: List<VehiculoEntity>, nombres: Map<String, String>): List<Gasto> {
        fun mio(placa: String?, tecnicosJson: String?): Boolean =
            if (yo.placa.isNotBlank()) mismaPlaca(placa, yo.placa) else TecnicosSerializer.fromJson(tecnicosJson).any(yo::es)
        val placas = vehiculos.associate { it.id to it.placaTexto() }
        return buildList {
            fun agregar(json: String?, origen: TipoTramo, id: String, referencia: String, lugar: String?, cuando: Long) =
                leerMateriales(json, nombres).forEach { add(Gasto(it, origen, id, referencia, lugar.orEmpty(), cuando)) }

            dao.averiasConMaterial(desde, hasta).filter { mio(it.vehiculoAsignado, it.tecnicosAtendieronJson) }.forEach {
                agregar(it.materialesDetalleJson, TipoTramo.AVERIA, JornadaRepository.idTramo("AV", it.caseId), it.numero, it.localizacion ?: it.direccion, it.atencionHoraInicioMillis ?: 0)
            }
            dao.luminariasConMaterial(desde, hasta).filter { mio(placas[it.vehiculoId], it.tecnicosJson) }.forEach {
                agregar(it.materialesJson, TipoTramo.LUMINARIA, "LU_${it.id}", it.localizacion, it.localizacion, it.horaInicio ?: it.fechaReparacion ?: 0)
            }
            dao.programacionesConMaterial(desde, hasta).filter { mio(it.placa, it.tecnicosAtendieronJson) }.forEach {
                agregar(it.materialesJson, TipoTramo.PROGRAMACION, JornadaRepository.idTramo("PR", it.programacionId), it.actividad, it.localizacion, it.fechaInicioAtencion ?: 0)
            }
            if (yo.placa.isNotBlank()) dao.colaboracionesHechas(yo.placa, desde, hasta - 1).forEach {
                agregar(it.respMaterialesJson, TipoTramo.COLABORACION, "CO_${it.id}", it.referencia, it.lugar, it.respInicio ?: 0)
            }
        }.sortedBy { it.cuando }
    }

    private suspend fun pendientes(yo: Trabajador, vehiculos: List<VehiculoEntity>): Pendientes {
        val propio = vehiculos.firstOrNull { mismaPlaca(it.placaTexto(), yo.placa) }
        return Pendientes(
            averias = dao.averiasAbiertas().count { it.tecnicoAsignadoUid == yo.uid || mismaPlaca(it.vehiculoAsignado, yo.placa) },
            luminarias = dao.luminariasPendientes().count { propio != null && it.vehiculoId == propio.id },
            ordenes = dao.programacionesAbiertas().count { mismaPlaca(it.placa, yo.placa) || it.tecnicoPrincipalUid == yo.uid }
        )
    }

    private fun VehiculoEntity.placaTexto() = placaRaw.ifBlank { placa.toString() }
    private fun TramoEntity.idLuminaria(): Long? = id.takeIf { it.startsWith("LU_") }?.removePrefix("LU_")?.toLongOrNull()

    companion object {
        private const val MAXIMO_POR_CONSULTA = 500

        /** Averías y luminarias guardan `descripcion`; las órdenes, `nombre`. */
        internal fun leerMateriales(json: String?, nombres: Map<String, String> = emptyMap()): List<Material> {
            val lista = try {
                JSONArray(json ?: return emptyList())
            } catch (_: Exception) {
                return emptyList()
            }
            fun JSONObject.texto(campo: String) = optString(campo).trim().takeIf { it.isNotEmpty() && it != "null" }
            return (0 until lista.length()).mapNotNull { i ->
                val o = lista.optJSONObject(i) ?: return@mapNotNull null
                val codigo = o.texto("codigo").orEmpty()
                val nombre = o.texto("descripcion") ?: o.texto("nombre") ?: nombres[codigo] ?: codigo
                val cantidad = o.optDouble("cantidad", 0.0)
                if (cantidad.isNaN() || cantidad <= 0 || nombre.isBlank()) null else Material(codigo, nombre, cantidad)
            }
        }
    }
}
