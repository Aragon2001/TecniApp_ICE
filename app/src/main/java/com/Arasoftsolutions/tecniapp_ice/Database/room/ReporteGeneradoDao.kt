package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ReporteGeneradoEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReporteGeneradoDao {

    @Query("SELECT * FROM reporte_generado WHERE usuarioUid = :uid ORDER BY fechaGeneracion DESC")
    fun observarReportes(uid: String): Flow<List<ReporteGeneradoEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertar(reporte: ReporteGeneradoEntity)

    @Query("DELETE FROM reporte_generado WHERE id = :id")
    suspend fun eliminarPorId(id: String)

    @Delete
    suspend fun eliminar(reporte: ReporteGeneradoEntity)
}