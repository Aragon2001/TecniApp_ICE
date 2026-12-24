package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VehiculoLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: VehiculoLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(logs: List<VehiculoLogEntity>)

    // ─── OBSERVADORES (Flow) ──────────────────────────────────────────────────

    @Query("SELECT * FROM vehiculo_log WHERE vehiculoId = :vehiculoId ORDER BY timestamp DESC")
    fun observeTimeline(vehiculoId: String): Flow<List<VehiculoLogEntity>>

    // ─── LECTURAS PUNTUALES (suspend) ─────────────────────────────────────────

    @Query("SELECT * FROM vehiculo_log WHERE vehiculoId = :vehiculoId AND tipo = :tipo ORDER BY timestamp DESC LIMIT 1")
    suspend fun findLastByTipo(vehiculoId: String, tipo: String): VehiculoLogEntity?

    /**
     * devuelve TODOS los registros de un tipo dado para un vehículo,
     * ordenados por timestamp DESC.
     * Necesario para leer el historial completo sin Flow (e.g. en EtmRegistroRules).
     */
    @Query("SELECT * FROM vehiculo_log WHERE vehiculoId = :vehiculoId AND tipo = :tipo ORDER BY timestamp DESC")
    suspend fun getAll(vehiculoId: String, tipo: String): List<VehiculoLogEntity>

    @Query("SELECT * FROM vehiculo_log WHERE vehiculoId = :vehiculoId")
    suspend fun timeline(vehiculoId: String): List<VehiculoLogEntity>

    @Query("SELECT * FROM vehiculo_log WHERE logId = :logId")
    suspend fun porId(logId: String): VehiculoLogEntity?

    @Query("SELECT * FROM vehiculo_log WHERE syncState != 'SYNCED' AND tipo IN (:tipos) ORDER BY timestamp")
    suspend fun pendientesDe(vararg tipos: String): List<VehiculoLogEntity>

    @Query("SELECT COUNT(*) FROM vehiculo_log WHERE syncState != 'SYNCED' AND tipo != 'DIARIO'")
    suspend fun contarPendientes(): Int

    @Query("SELECT DISTINCT vehiculoId FROM vehiculo_log WHERE syncState != 'SYNCED'")
    suspend fun vehiculosConPendientes(): List<String>

    // ─── ACTUALIZACIONES ──────────────────────────────────────────────────────

    @Query("UPDATE vehiculo_log SET syncState = 'SYNCED' WHERE logId = :logId AND updatedAt = :updatedAt")
    suspend fun marcarSubido(logId: String, updatedAt: Long)

    @Query("DELETE FROM vehiculo_log WHERE logId IN (:logIds)")
    suspend fun eliminar(logIds: List<String>)
}
