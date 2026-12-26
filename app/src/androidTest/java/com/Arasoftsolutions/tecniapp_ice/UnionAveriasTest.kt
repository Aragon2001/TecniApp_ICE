package com.Arasoftsolutions.tecniapp_ice

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.InternalHelpers
import com.google.firebase.database.snapshot.IndexedNode
import com.google.firebase.database.snapshot.NodeUtilities
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Lo que un teléfono hace con los cambios que otros hicieron en un caso. Base en memoria, sin red. */
@RunWith(AndroidJUnit4::class)
class UnionAveriasTest {

    private val local = AveriaEntity(
        caseId = "1", estado = "Resuelta", region = "Huetar Atlántica", agencia = "Guápiles", causa = "Fusible", direccion = "Calle 3",
        materialesDetalleJson = "[]", atendidoPorUid = "u", horaLlegadaMillis = 5L, cambioMedidorJson = "{\"a\":1}", lastUpdated = 10L, isSynced = true
    )

    private fun remoto(vararg campos: Pair<String, Any?>): DataSnapshot {
        val datos = mapOf("caseId" to "1", "region" to "Huetar Atlántica", "agencia" to "Guápiles", "lastUpdated" to 20L) + campos
        val ref = FirebaseDatabase.getInstance("https://prueba.firebaseio.com").reference.child("averias/1")
        return InternalHelpers.createDataSnapshot(ref, IndexedNode.from(NodeUtilities.NodeFromJSON(datos)))
    }

    private fun unir(previo: AveriaEntity, cambio: DataSnapshot): AveriaEntity = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            db.averiaDao().upsertAll(listOf(previo))
            AveriasRepository(db).mergeChildrenIntoRoom(listOf(cambio))
            db.averiaDao().getByCaseId("1")!!
        } finally {
            db.close()
        }
    }

    @Test
    fun unCasoDevueltoAPendienteQuedaLimpioEnTodosLosTelefonos() {
        val a = unir(local, remoto("estado" to "Pendiente"))
        assertEquals("Pendiente", a.estado)
        assertNull(a.causa)
        assertNull(a.materialesDetalleJson)
        assertNull(a.horaLlegadaMillis)
        assertEquals("la dirección se calcula en cada teléfono", "Calle 3", a.direccion)
    }

    @Test
    fun llegadaYCambioDeMedidorDeOtroEquipoSeReciben() {
        val a = unir(
            local.copy(estado = "En atención", horaLlegadaMillis = null, cambioMedidorJson = null),
            remoto("estado" to "En atención", "horaLlegadaMillis" to 7L, "cambioMedidorJson" to "{\"b\":2}")
        )
        assertEquals(7L, a.horaLlegadaMillis)
        assertEquals("{\"b\":2}", a.cambioMedidorJson)
    }

    @Test
    fun loQueFaltaSubirNoSePisa() {
        val a = unir(local.copy(isSynced = false), remoto("estado" to "Pendiente"))
        assertEquals("Resuelta", a.estado)
        assertEquals("Fusible", a.causa)
    }

    @Test
    fun laRegistradaAManoRecibeElNumeroYConservaSuReporteAlVolverAPendiente() {
        val manual = local.copy(registradaPorUid = "u", registradaPor = "Ana", localizacion = "048308170000", tipoAfectacion = "CLIENTE", numeroMedidor = "55")
        val a = unir(manual, remoto("estado" to "Asignada", "numeroIce" to "2026-8", "registradaPorUid" to "u", "registradaPor" to "Ana"))
        assertEquals(listOf("1", "2026-8", "Ana"), listOf(a.caseId, a.numero, a.registradaPor))
        runBlocking {
            val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
            try {
                db.averiaDao().upsertAll(listOf(manual, local.copy(caseId = "2", numeroMedidor = "66")))
                listOf("1", "2").forEach { db.averiaDao().revertirAPendiente(it, 30L) }
                assertEquals("55", db.averiaDao().getByCaseId("1")!!.numeroMedidor)
                assertNull(db.averiaDao().getByCaseId("2")!!.numeroMedidor)
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun sinEstadoDelServidorSeConservaLoLocal() {
        val a = unir(local, remoto("nise" to "99"))
        assertEquals("Resuelta", a.estado)
        assertEquals("Fusible", a.causa)
        assertEquals("99", a.nise)
    }
}
