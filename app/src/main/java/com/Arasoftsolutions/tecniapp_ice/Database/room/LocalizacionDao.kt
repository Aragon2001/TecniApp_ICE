// ======================
// LocalizacionDao.kt
// ======================
package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.*
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalizacionDao {
    // Inserta o reemplaza todas las localizaciones
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(localizaciones: List<LocalizacionesEntity>)

    // Devuelve todas las localizaciones disponibles
    @Query("SELECT * FROM localizaciones")
    suspend fun getAll(): List<LocalizacionesEntity>

    @Query("SELECT * FROM localizaciones WHERE pueblo = :puebloId")
    suspend fun obtenerPorPueblo(puebloId: Int): List<LocalizacionesEntity>

    /** Las que caen dentro de un cuadro de coordenadas. */
    @Query("SELECT * FROM localizaciones WHERE latitud BETWEEN :sur AND :norte AND longitud BETWEEN :oeste AND :este")
    suspend fun obtenerEnZona(sur: Double, norte: Double, oeste: Double, este: Double): List<LocalizacionesEntity>

    @Query("SELECT * FROM localizaciones")
    fun observarTodas(): Flow<List<LocalizacionesEntity>>

    @Query("SELECT * FROM localizaciones WHERE pueblo = :puebloId AND calle = :calleId")
    suspend fun buscarPorCalle(
        puebloId: Int,
        calleId: Int
    ): List<LocalizacionesEntity>

    @Query("SELECT * FROM localizaciones WHERE id = :localizacionId LIMIT 1")
    suspend fun buscarPorId(localizacionId: Long): LocalizacionesEntity?

    @Query("SELECT COUNT(*) FROM localizaciones WHERE pueblo IN (:pueblos)")
    suspend fun contarPorPueblos(pueblos: List<Int>): Int

    @Query("DELETE FROM localizaciones WHERE pueblo = :puebloId")
    suspend fun eliminarPorPueblo(puebloId: Int)

    /** Sustituye las calles de [pueblos], para que también desaparezcan las eliminadas en el servidor. */
    @Transaction
    suspend fun reemplazar(pueblos: List<Int>, localizaciones: List<LocalizacionesEntity>) {
        pueblos.forEach { eliminarPorPueblo(it) }
        insertAll(localizaciones)
    }

    @Query("DELETE FROM localizaciones")
    suspend fun limpiarTodo()

    @Query("DELETE FROM localizaciones WHERE id = :id")
    suspend fun eliminarPorId(id: Int)
}
