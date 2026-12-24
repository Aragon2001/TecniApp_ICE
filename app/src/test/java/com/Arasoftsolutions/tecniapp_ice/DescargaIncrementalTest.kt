package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.sync.Bajada
import com.Arasoftsolutions.tecniapp_ice.Database.sync.CatalogoLocal
import com.Arasoftsolutions.tecniapp_ice.Database.sync.CatalogoRemoto
import com.Arasoftsolutions.tecniapp_ice.Database.sync.DescargaIncremental
import com.Arasoftsolutions.tecniapp_ice.Database.sync.Marcas
import com.Arasoftsolutions.tecniapp_ice.Database.sync.PlanDescarga
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La sincronización baja lo que falta o cambió, nunca el catálogo entero si ya hay copia. */
class DescargaIncrementalTest {

    private data class Fila(val clave: String, val dato: String)

    private class Servidor(val filas: MutableMap<String, Fila>, var ultimo: Long?, var desde: Long = 0L) : CatalogoRemoto<Fila> {
        val cambios = mutableMapOf<String, Long>()
        var leidas = 0
        var listados = 0
        var sinRed = false
        override var bytes = 0L

        fun editar(clave: String, dato: String?, cuando: Long) {
            if (dato == null) filas.remove(clave) else filas[clave] = Fila(clave, dato)
            cambios[clave] = cuando
            ultimo = cuando
        }

        override suspend fun ultimoCambio() = if (sinRed) throw IOException("sin red") else ultimo
        override suspend fun cambiosDesde(momento: Long) = if (desde <= momento) cambios.filterValues { it >= momento }.keys.toSet() else null
        override suspend fun claves() = filas.keys.toSet().also { listados++ }
        override suspend fun fila(clave: String) = filas[clave].also { leidas++ }
        override suspend fun rango(desde: String, hasta: String) = filas.values
            .filter { PlanDescarga.ORDEN.compare(it.clave, desde) >= 0 && PlanDescarga.ORDEN.compare(it.clave, hasta) <= 0 }
            .also { leidas += it.size }
    }

    private class Telefono(val filas: MutableMap<String, Fila>) : CatalogoLocal<Fila>, Marcas {
        val marcas = mutableMapOf<String, Long>()
        override suspend fun claves() = filas.keys.toSet()
        override suspend fun guardar(filas: List<Fila>) = filas.forEach { this.filas[it.clave] = it }
        override suspend fun quitar(claves: List<String>) = claves.forEach { filas.remove(it) }
        override suspend fun leer(nombre: String) = marcas[nombre] ?: 0L
        override suspend fun poner(nombre: String, valor: Long) { marcas[nombre] = valor }
    }

    private var completas = 0
    private fun catalogo(n: Int) = (1..n).associate { "$it" to Fila("$it", "a") }.toMutableMap()
    private fun sincronizar(s: Servidor, t: Telefono, ahora: Long = 1_000_000L, comparables: Boolean = true): Bajada = runBlocking {
        DescargaIncremental(t) { ahora }.actualizar("x", s, t, comparables) {
            completas++
            t.filas.clear(); t.filas.putAll(s.filas)
            Bajada(cambios = s.filas.size)
        }
    }

    @Test fun `un telefono vacio baja todo una sola vez`() {
        val s = Servidor(catalogo(3000), 10L); val t = Telefono(mutableMapOf())
        assertEquals(3000, sincronizar(s, t).cambios)
        assertEquals(Bajada.NADA, sincronizar(s, t))
        assertEquals(1, completas)
    }

    @Test fun `con un medidor editado baja uno y no los tres mil`() {
        val s = Servidor(catalogo(3000), 10L); val t = Telefono(catalogo(3000)); t.marcas["x"] = 10L
        s.editar("7", "b", 20L); s.editar("8", null, 21L); s.editar("4000", "nuevo", 22L)
        assertEquals(3, sincronizar(s, t).cambios)
        assertEquals(s.filas, t.filas)
        assertEquals(3, s.leidas)
        assertEquals(0, s.listados)
        assertEquals(0, completas)
        assertEquals(22L, t.marcas["x"])
    }

    @Test fun `una primera descarga cortada continua donde quedo`() {
        val s = Servidor(catalogo(3000), 10L); val t = Telefono(catalogo(1200))
        assertEquals(1800, sincronizar(s, t).cambios)
        assertEquals(s.filas, t.filas)
        assertEquals("solo lo que faltaba", 1800, s.leidas)
        assertEquals(0, completas)
    }

    @Test fun `si el registro empezo despues compara claves`() {
        val s = Servidor(catalogo(50), 10L, desde = 15L); val t = Telefono(catalogo(50)); t.marcas["x"] = 10L
        s.editar("60", "nuevo", 20L); s.editar("3", null, 21L)
        assertEquals(2, sincronizar(s, t).cambios)
        assertEquals(s.filas, t.filas)
        assertEquals(1, s.leidas)
    }

    @Test fun `sin registro en el servidor no repite la comparacion a cada rato`() {
        val s = Servidor(catalogo(50), null); val t = Telefono(catalogo(49))
        assertEquals(1, sincronizar(s, t).cambios)
        assertEquals(Bajada.NADA, sincronizar(s, t, ahora = 1_000_500L))
        assertEquals(1, s.listados)
        assertEquals(0, completas)
    }

    @Test fun `un nodo vacio no borra el telefono y sin red avisa`() {
        val s = Servidor(mutableMapOf(), 10L); val t = Telefono(catalogo(5))
        assertEquals(Bajada.NADA, sincronizar(s, t))
        assertEquals(5, t.filas.size)
        s.sinRed = true
        assertTrue(runCatching { sincronizar(s, t) }.exceptionOrNull() is IOException)
    }

    @Test fun `si la clave no identifica la fila un borrado obliga a bajar completo`() {
        val s = Servidor(catalogo(50), 10L); val t = Telefono(catalogo(50)); t.marcas["x"] = 10L
        s.editar("5", "b", 20L)
        sincronizar(s, t, comparables = false)
        assertEquals(0, completas)
        s.editar("5", null, 30L)
        sincronizar(s, t, comparables = false)
        assertEquals(1, completas)
    }

    @Test fun `ordena las claves como la base`() {
        assertEquals(listOf("2", "10", "007", "9999999999", "a"), listOf("a", "10", "9999999999", "007", "2").sortedWith(PlanDescarga.ORDEN))
    }
}
