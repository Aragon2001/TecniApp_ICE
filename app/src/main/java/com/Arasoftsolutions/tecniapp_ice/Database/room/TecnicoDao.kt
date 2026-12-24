package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.Arasoftsolutions.tecniapp_ice.Database.entities.TecnicoEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TecnicoDao {

    @Query("SELECT * FROM tecnicos ORDER BY nombre")
    fun observarTecnicos(): Flow<List<TecnicoEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<TecnicoEntity>)

    @Query("SELECT * FROM tecnicos")
    suspend fun observarTecnicosSnapshot(): List<TecnicoEntity>

    @Query("SELECT cedula FROM tecnicos")
    suspend fun cedulas(): List<String>

    /** SQLite admite como máximo 999 parámetros: llamar por bloques. */
    @Query("DELETE FROM tecnicos WHERE cedula IN (:cedulas)")
    suspend fun eliminar(cedulas: List<String>)

    @Query("DELETE FROM tecnicos")
    suspend fun limpiarTodo()
}
