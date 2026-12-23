// ======================
// MedidorDao.kt
// ======================
package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.*
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MedidorEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MedidorDao {
    // Inserta o actualiza los medidores en la base de datos
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(medidores: List<MedidorEntity>)

    // Obtiene todos los medidores guardados
    @Query("SELECT * FROM medidores")
    suspend fun getAll(): List<MedidorEntity>

    @Query("SELECT * FROM medidores")
    fun observarTodos(): Flow<List<MedidorEntity>>

    // Observa medidores por subregión
    @Query("SELECT * FROM medidores WHERE subregion = :subregionId")
    fun observarPorSubregion(subregionId: String): Flow<List<MedidorEntity>>

    @Query("SELECT * FROM medidores WHERE medidorNumber = :numero LIMIT 1")
    suspend fun buscarPorNumero(numero: String): MedidorEntity?

    @Query("SELECT * FROM medidores WHERE localizacion = :localizacion LIMIT 1")
    suspend fun buscarPorLocalizacion(localizacion: Long): MedidorEntity?

    @Query("SELECT COUNT(*) FROM medidores WHERE subregion = :subregionId")
    suspend fun contarPorSubregion(subregionId: String): Int

    @Query("SELECT medidorNumber FROM medidores WHERE subregion = :subregionId ORDER BY medidorNumber DESC LIMIT 1")
    suspend fun obtenerUltimoNumeroPorSubregion(subregionId: String): String?

    @Query("DELETE FROM medidores WHERE medidorNumber = :numero")
    suspend fun eliminarPorNumero(numero: String)

    @Query("DELETE FROM medidores WHERE subregion = :subregionId COLLATE NOCASE")
    suspend fun eliminarPorSubregion(subregionId: String)

    @Query("SELECT medidorNumber FROM medidores WHERE subregion = :subregionId COLLATE NOCASE")
    suspend fun obtenerNumerosPorSubregion(subregionId: String): List<String>

    /** SQLite admite como máximo 999 parámetros: llamar por bloques. */
    @Query("DELETE FROM medidores WHERE medidorNumber IN (:numeros)")
    suspend fun eliminarPorNumeros(numeros: List<String>)
}
