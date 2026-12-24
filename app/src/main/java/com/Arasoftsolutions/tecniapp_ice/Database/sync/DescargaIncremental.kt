package com.Arasoftsolutions.tecniapp_ice.Database.sync

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Resultado de poner al día un catálogo: cuánto se bajó y cuántas filas cambiaron aquí. */
data class Bajada(val bytes: Long = 0L, val cambios: Int = 0) {
    operator fun plus(otra: Bajada) = Bajada(bytes + otra.bytes, cambios + otra.cambios)

    companion object {
        val NADA = Bajada()
    }
}

/** Un catálogo en el servidor. Las lecturas que fallan por red lanzan [IOException]. */
internal interface CatalogoRemoto<T : Any> {
    /** Hora del último cambio; `null` si el servidor no lleva registro de este catálogo. */
    suspend fun ultimoCambio(): Long?

    /** Claves que cambiaron desde [momento]; `null` si el registro empezó después. */
    suspend fun cambiosDesde(momento: Long): Set<String>?

    /** Todas las claves, sin los datos. */
    suspend fun claves(): Set<String>

    /** `null` si la fila ya no existe. */
    suspend fun fila(clave: String): T?

    /** Filas entre dos claves, ambas incluidas. */
    suspend fun rango(desde: String, hasta: String): List<T>

    /** Bytes bajados hasta ahora por este objeto. */
    val bytes: Long
}

internal interface CatalogoLocal<T : Any> {
    suspend fun claves(): Set<String>
    suspend fun guardar(filas: List<T>)
    suspend fun quitar(claves: List<String>)
}

/** Dónde se recuerda hasta cuándo está al día cada catálogo. */
internal interface Marcas {
    suspend fun leer(nombre: String): Long
    suspend fun poner(nombre: String, valor: Long)
}

/**
 * Pone al día un catálogo bajando solo lo que falta o cambió:
 * 1. Si el servidor no registra cambios nuevos, no baja nada.
 * 2. Si se sabe qué cambió, baja solo esas filas.
 * 3. Si no se sabe, compara las claves y baja las ausentes. También completa una primera descarga
 *    que se cortó. No detecta filas editadas antes de que existiera el registro de cambios; para eso
 *    está "Actualizar catálogo de medidores".
 *
 * La descarga completa ocurre solo cuando el teléfono no tiene nada.
 */
internal class DescargaIncremental(
    private val marcas: Marcas,
    private val ahora: () -> Long = System::currentTimeMillis
) {
    suspend fun <T : Any> actualizar(
        nombre: String,
        remoto: CatalogoRemoto<T>,
        local: CatalogoLocal<T>,
        /** `false` si la clave remota no identifica la fila local: lo que no se sepa se baja completo. */
        clavesComparables: Boolean = true,
        avance: (hechas: Int, total: Int, bytes: Long) -> Unit = { _, _, _ -> },
        completa: suspend () -> Bajada
    ): Bajada {
        // Antes de bajar: un cambio ocurrido durante la descarga se verá en la siguiente.
        val ultimo = remoto.ultimoCambio()
        val aplicado = marcas.leer(nombre)
        val locales = local.claves()

        suspend fun alDia(b: Bajada): Bajada {
            if (ultimo != null) marcas.poner(nombre, ultimo)
            return b.copy(bytes = b.bytes + remoto.bytes)
        }

        if (locales.isEmpty()) return alDia(completa())
        if (ultimo != null && ultimo <= aplicado) return Bajada.NADA
        val revisado = "revisado_$nombre"
        if (ultimo == null) {
            val vez = marcas.leer(revisado)
            if (vez > 0L && ahora() - vez in 0..REVISION_SIN_REGISTRO_MS) return Bajada.NADA
        }

        val cambiadas = if (ultimo != null && aplicado > 0L) remoto.cambiosDesde(aplicado) else null
        if (cambiadas != null && cambiadas.size <= MAX_SUELTAS) {
            val filas = sueltas(remoto, cambiadas.toList()) { hechas -> avance(hechas, cambiadas.size, remoto.bytes) }
            val borradas = cambiadas - filas.keys
            if (borradas.isNotEmpty() && !clavesComparables) return alDia(completa())
            if (filas.isNotEmpty()) local.guardar(filas.values.toList())
            val quitar = borradas.filter { it in locales }
            if (quitar.isNotEmpty()) local.quitar(quitar)
            return alDia(Bajada(cambios = filas.size + quitar.size))
        }
        if (!clavesComparables) return alDia(completa())

        val claves = remoto.claves()
        // Un nodo vacío o con otra forma no es motivo para vaciar el teléfono.
        if (claves.isEmpty()) return Bajada.NADA
        if (claves.none { it in locales }) return alDia(completa())

        val faltan = (claves - locales) + cambiadas.orEmpty().filter { it in claves }
        val pedidos = PlanDescarga.armar(claves, faltan)
        var hechas = 0
        pedidos.rangos.forEach { (desde, hasta) ->
            val filas = remoto.rango(desde, hasta)
            if (filas.isNotEmpty()) local.guardar(filas)
            hechas += filas.size
            avance(hechas, pedidos.total, remoto.bytes)
        }
        pedidos.sueltas.chunked(MAX_SUELTAS).forEach { lote ->
            val filas = sueltas(remoto, lote) { avance(hechas + it, pedidos.total, remoto.bytes) }
            if (filas.isNotEmpty()) local.guardar(filas.values.toList())
            hechas += lote.size
        }
        val sobran = (locales - claves).toList()
        if (sobran.isNotEmpty()) local.quitar(sobran)
        marcas.poner(revisado, ahora())
        return alDia(Bajada(cambios = faltan.size + sobran.size))
    }

    private suspend fun <T : Any> sueltas(
        remoto: CatalogoRemoto<T>,
        claves: List<String>,
        avance: (Int) -> Unit
    ): Map<String, T> {
        val filas = LinkedHashMap<String, T>()
        var hechas = 0
        claves.chunked(EN_PARALELO).forEach { lote ->
            coroutineScope { lote.map { clave -> async { clave to remoto.fila(clave) } }.awaitAll() }
                .forEach { (clave, fila) -> if (fila != null) filas[clave] = fila }
            hechas += lote.size
            avance(hechas)
        }
        return filas
    }

    private companion object {
        const val EN_PARALELO = 20
        const val MAX_SUELTAS = 1_000

        /** Sin registro en el servidor, solo listar las claves de medidores pesa más de 1 MB. */
        const val REVISION_SIN_REGISTRO_MS = 7 * 24 * 60 * 60_000L
    }
}

/** Reparte lo que falta entre rangos (muchas filas seguidas) y filas sueltas. */
internal object PlanDescarga {
    private const val POR_RANGO = 500
    private const val MIN_EN_RANGO = 100

    data class Pedidos(val rangos: List<Pair<String, String>>, val sueltas: List<String>, val total: Int)

    fun armar(claves: Collection<String>, faltan: Set<String>): Pedidos {
        if (faltan.isEmpty()) return Pedidos(emptyList(), emptyList(), 0)
        val rangos = mutableListOf<Pair<String, String>>()
        val sueltas = mutableListOf<String>()
        var total = 0
        claves.sortedWith(ORDEN).chunked(POR_RANGO).forEach { bloque ->
            val aqui = bloque.filter { it in faltan }
            if (aqui.size >= MIN_EN_RANGO) {
                rangos += aqui.first() to aqui.last()
                total += bloque.indexOf(aqui.last()) - bloque.indexOf(aqui.first()) + 1
            } else {
                sueltas += aqui
                total += aqui.size
            }
        }
        return Pedidos(rangos, sueltas, total)
    }

    /** Orden de claves de Realtime Database: primero los enteros de 32 bits, luego el texto. */
    val ORDEN: Comparator<String> = Comparator { a, b ->
        val na = entero(a)
        val nb = entero(b)
        when {
            na != null && nb != null -> na.compareTo(nb)
            na != null -> -1
            nb != null -> 1
            else -> a.compareTo(b)
        }
    }

    private fun entero(clave: String): Int? = clave.toIntOrNull()?.takeIf { it.toString() == clave }
}
