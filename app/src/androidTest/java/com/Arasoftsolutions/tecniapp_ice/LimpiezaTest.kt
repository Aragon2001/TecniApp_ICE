package com.Arasoftsolutions.tecniapp_ice

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoLogEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.room.vaciarSalvoPendientes
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaDiaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** "Limpiar caché" sin señal no puede borrar trabajo. Usa una base en memoria. */
@RunWith(AndroidJUnit4::class)
class LimpiezaTest {
    @Test
    fun soloSeConservaLoQueFaltaSubir() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            db.usuarioDao().upsert(UserEntity(uid = "u"))
            db.averiaDao().upsertAll(listOf(AveriaEntity(caseId = "subida", isSynced = true), AveriaEntity(caseId = "falta", isSynced = false)))
            listOf("lunes" to false, "martes" to true).forEach { (dia, pendiente) ->
                db.jornadaDao().guardarPlanilla(PlanillaDiaEntity("u", dia, pendiente = pendiente))
                db.jornadaDao().guardarTramos(listOf(TramoEntity(dia, "u", dia, 1L, 2L, TipoTramo.LABOR.name, "Poda")))
            }
            listOf("A" to "SYNCED", "B" to "PENDING").forEach { (v, estado) ->
                db.vehiculoDao().upsertVehiculo(VehiculoEntity(vehiculoId = v, placaRaw = v, id = v[0].code))
                db.vehiculoLogDao().upsert(VehiculoLogEntity(logId = v, vehiculoId = v, tipo = "KM", timestamp = 1L, payloadJson = "{}", syncState = estado, updatedAt = 1L))
            }

            db.vaciarSalvoPendientes()

            fun filas(sql: String) = db.openHelper.readableDatabase.query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            assertEquals(emptyList<String>(), filas("SELECT uid FROM usuarios"))
            assertEquals(listOf("falta"), filas("SELECT caseId FROM averias"))
            assertEquals(listOf("martes"), filas("SELECT dia FROM jornada_planilla"))
            assertEquals(listOf("martes"), filas("SELECT dia FROM jornada_tramo"))
            assertEquals(listOf("B"), filas("SELECT logId FROM vehiculo_log"))
            assertEquals(listOf("B"), filas("SELECT vehiculoId FROM vehiculo"))
        } finally {
            db.close()
        }
    }
}
