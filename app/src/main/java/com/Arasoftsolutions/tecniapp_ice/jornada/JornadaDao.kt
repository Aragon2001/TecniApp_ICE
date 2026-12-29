package com.Arasoftsolutions.tecniapp_ice.jornada

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaReparacionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ProgramacionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface JornadaDao {

    @Query("SELECT * FROM jornada_tramo WHERE uid = :uid AND dia BETWEEN :desde AND :hasta AND eliminado = 0 ORDER BY inicio")
    fun observarTramos(uid: String, desde: String, hasta: String): Flow<List<TramoEntity>>

    @Query("SELECT * FROM jornada_tramo WHERE uid = :uid AND dia BETWEEN :desde AND :hasta AND eliminado = 0 ORDER BY inicio")
    suspend fun tramos(uid: String, desde: String, hasta: String): List<TramoEntity>

    /** Incluye los eliminados. */
    @Query("SELECT * FROM jornada_tramo WHERE uid = :uid AND dia = :dia ORDER BY inicio")
    suspend fun tramosDelDia(uid: String, dia: String): List<TramoEntity>

    @Query("SELECT * FROM jornada_tramo WHERE uid = :uid AND dia BETWEEN :desde AND :hasta ORDER BY inicio")
    suspend fun tramosYQuitados(uid: String, desde: String, hasta: String): List<TramoEntity>

    @Query("SELECT * FROM jornada_tramo WHERE uid = :uid AND id = :id")
    suspend fun tramo(uid: String, id: String): TramoEntity?

    @Query("SELECT * FROM jornada_tramo WHERE uid = :uid AND fin IS NULL AND eliminado = 0 AND tipo = 'LABOR' ORDER BY inicio DESC LIMIT 1")
    suspend fun enCurso(uid: String): TramoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarTramos(tramos: List<TramoEntity>)

    @Query("SELECT * FROM jornada_planilla WHERE uid = :uid AND dia = :dia")
    fun observarPlanilla(uid: String, dia: String): Flow<PlanillaDiaEntity?>

    @Query("SELECT * FROM jornada_planilla WHERE uid = :uid AND dia = :dia")
    suspend fun planilla(uid: String, dia: String): PlanillaDiaEntity?

    @Query("SELECT * FROM jornada_planilla WHERE uid = :uid AND dia BETWEEN :desde AND :hasta")
    fun observarPlanillas(uid: String, desde: String, hasta: String): Flow<List<PlanillaDiaEntity>>

    @Query("SELECT * FROM jornada_planilla WHERE uid = :uid AND dia BETWEEN :desde AND :hasta")
    suspend fun planillas(uid: String, desde: String, hasta: String): List<PlanillaDiaEntity>

    @Query("SELECT * FROM jornada_planilla WHERE uid = :uid AND pendiente = 1")
    suspend fun planillasPorSubir(uid: String): List<PlanillaDiaEntity>

    @Query("SELECT * FROM jornada_planilla WHERE uid = :uid AND estado = 'ENVIADA' AND pendiente = 0")
    suspend fun planillasEnRevision(uid: String): List<PlanillaDiaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarPlanilla(planilla: PlanillaDiaEntity)

    @Query("UPDATE jornada_planilla SET pendiente = 0 WHERE uid = :uid AND dia = :dia AND updatedAt = :updatedAt")
    suspend fun marcarSubida(uid: String, dia: String, updatedAt: Long)

    @Query("SELECT * FROM jornada_colaboracion WHERE placaDestino = :placa AND estado = 'PENDIENTE' ORDER BY inicio DESC")
    fun observarSolicitudes(placa: String): Flow<List<ColaboracionEntity>>

    @Query("SELECT * FROM jornada_colaboracion WHERE referencia = :referencia AND estado != 'CANCELADA' ORDER BY updatedAt")
    fun observarColaboraciones(referencia: String): Flow<List<ColaboracionEntity>>

    @Query("SELECT * FROM jornada_colaboracion WHERE id = :id")
    suspend fun colaboracion(id: String): ColaboracionEntity?

    @Query("SELECT * FROM jornada_colaboracion WHERE pendiente = 1")
    suspend fun colaboracionesPorSubir(): List<ColaboracionEntity>

    @Query("SELECT * FROM jornada_colaboracion WHERE origenUid = :uid AND aplicada = 0 AND estado NOT IN ('RECHAZADA', 'CANCELADA') AND pendiente = 0 AND updatedAt >= :desde")
    suspend fun colaboracionesEsperando(uid: String, desde: Long): List<ColaboracionEntity>

    @Query("SELECT * FROM jornada_colaboracion WHERE placaDestino = :placa AND estado = 'COMPLETADA' AND respInicio BETWEEN :desde AND :hasta")
    suspend fun colaboracionesHechas(placa: String, desde: Long, hasta: Long): List<ColaboracionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarColaboracion(colaboracion: ColaboracionEntity)

    @Query("UPDATE jornada_colaboracion SET pendiente = 0 WHERE id = :id AND updatedAt = :updatedAt")
    suspend fun marcarColaboracionSubida(id: String, updatedAt: Long)

    @Query("SELECT * FROM jornada_labor ORDER BY ultimoUso DESC, nombre")
    suspend fun labores(): List<LaborEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun agregarLabores(labores: List<LaborEntity>)

    /** Las órdenes que ya no vienen en la lista se quitan; las nuevas conservan cuándo se usaron. */
    @Transaction
    suspend fun renovarOrdenes(labores: List<LaborEntity>) {
        val usos = labores().associate { it.id to it.ultimoUso }
        quitarOrdenes()
        agregarLabores(labores.map { it.copy(ultimoUso = usos[it.id] ?: 0) })
    }

    @Query("DELETE FROM jornada_labor WHERE id LIKE 'sap!_%' ESCAPE '!' OR id LIKE 'cir!_%' ESCAPE '!'")
    suspend fun quitarOrdenes()

    @Query("UPDATE jornada_labor SET ultimoUso = :ahora WHERE nombre = :nombre")
    suspend fun marcarUso(nombre: String, ahora: Long)

    @Query("SELECT * FROM jornada_config WHERE clave = :clave")
    suspend fun config(clave: String): ConfigJornadaEntity?

    @Query("SELECT * FROM jornada_config WHERE clave = :clave")
    fun observarConfig(clave: String): Flow<ConfigJornadaEntity?>

    @Query("SELECT * FROM averias WHERE estado LIKE 'Asign%' OR estado LIKE 'En at%' ORDER BY fechaInicioMillis")
    suspend fun averiasEnCurso(): List<AveriaEntity>

    @Query("SELECT * FROM programaciones WHERE eliminada = 0 AND estado IN ('PENDIENTE', 'EN_ATENCION', 'REABIERTA') ORDER BY fechaAsignacion")
    suspend fun programacionesSinTerminar(): List<ProgramacionEntity>

    @Query("SELECT * FROM jornada_config WHERE pendiente = 1")
    suspend fun configPorSubir(): List<ConfigJornadaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarConfig(config: ConfigJornadaEntity)

    // Trabajo ya registrado en otros módulos, del que sale la planilla.

    @Query(
        """
        SELECT * FROM averias
        WHERE atencionHoraInicioMillis >= :desde AND atencionHoraInicioMillis < :hasta
          AND (atendidoPorUid = :uid OR tecnicosAtendieronJson LIKE '%"' || :uid || '"%'
               OR (:cedula != '' AND tecnicosAtendieronJson LIKE '%"' || :cedula || '"%'))
        """
    )
    suspend fun averiasAtendidas(uid: String, cedula: String, desde: Long, hasta: Long): List<AveriaEntity>

    @Query(
        """
        SELECT * FROM luminaria_reparacion
        WHERE estado = 'REPARADA'
          AND COALESCE(horaInicio, fechaReparacion) >= :desde AND COALESCE(horaInicio, fechaReparacion) < :hasta
          AND :cedula != '' AND (ejecutorCedula = :cedula OR tecnicosJson LIKE '%"' || :cedula || '"%')
        """
    )
    suspend fun luminariasReparadas(cedula: String, desde: Long, hasta: Long): List<LuminariaReparacionEntity>

    @Query(
        """
        SELECT * FROM programaciones
        WHERE eliminada = 0 AND fechaInicioAtencion >= :desde AND fechaInicioAtencion < :hasta
          AND (tecnicoPrincipalUid = :uid OR tecnicosAtendieronJson LIKE '%"' || :uid || '"%')
        """
    )
    suspend fun programacionesAtendidas(uid: String, desde: Long, hasta: Long): List<ProgramacionEntity>

    // Lo que necesitan los reportes. El material y lo pendiente son del vehículo, no de una persona.

    @Query("SELECT * FROM averias WHERE materialesDetalleJson IS NOT NULL AND atencionHoraInicioMillis >= :desde AND atencionHoraInicioMillis < :hasta")
    suspend fun averiasConMaterial(desde: Long, hasta: Long): List<AveriaEntity>

    @Query(
        """
        SELECT * FROM luminaria_reparacion
        WHERE estado = 'REPARADA' AND materialesJson IS NOT NULL
          AND COALESCE(horaInicio, fechaReparacion) >= :desde AND COALESCE(horaInicio, fechaReparacion) < :hasta
        """
    )
    suspend fun luminariasConMaterial(desde: Long, hasta: Long): List<LuminariaReparacionEntity>

    @Query("SELECT * FROM programaciones WHERE eliminada = 0 AND materialesJson IS NOT NULL AND fechaInicioAtencion >= :desde AND fechaInicioAtencion < :hasta")
    suspend fun programacionesConMaterial(desde: Long, hasta: Long): List<ProgramacionEntity>

    @Query("SELECT * FROM averias WHERE lower(estado) LIKE 'asign%' OR lower(estado) LIKE 'en at%'")
    suspend fun averiasAbiertas(): List<AveriaEntity>

    @Query("SELECT * FROM luminaria_reparacion WHERE estado = 'PENDIENTE'")
    suspend fun luminariasPendientes(): List<LuminariaReparacionEntity>

    @Query("SELECT * FROM programaciones WHERE eliminada = 0 AND estado IN ('PENDIENTE', 'EN_ATENCION', 'REABIERTA')")
    suspend fun programacionesAbiertas(): List<ProgramacionEntity>

    @Query("SELECT * FROM luminaria_reparacion WHERE id IN (:ids)")
    suspend fun luminariasPorId(ids: List<Long>): List<LuminariaReparacionEntity>
}
