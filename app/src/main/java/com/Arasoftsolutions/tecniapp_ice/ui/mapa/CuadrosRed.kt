package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.google.firebase.database.FirebaseDatabase
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PosteDeCircuito(val localizacion: String, val circuito: String, val seccion: String)

/** Los cuadros de la red: se bajan al verlos y quedan en el teléfono, así el mapa sirve sin conexión. */
object CuadrosRed {
    private const val DIA = 86_400_000L
    private val nodo get() = FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/").getReference("mapa")
    private val turno = Mutex()
    @Volatile private var version: Long? = null

    private fun carpeta(c: Context) = File(c.filesDir, "mapa").apply { mkdirs() }

    /** Cambia al cargar de nuevo el mapa del ICE; se consulta una vez al día. */
    private suspend fun version(c: Context): Long = version ?: turno.withLock {
        version ?: withContext(Dispatchers.IO) {
            val archivo = File(carpeta(c), "version")
            val guardada = if (archivo.exists()) archivo.readText().toLongOrNull() ?: 0 else 0
            if (archivo.exists() && System.currentTimeMillis() - archivo.lastModified() < DIA) guardada.also { version = it }
            else try {
                val n = (nodo.child("version").get().awaitRtdb(10_000L).value as? Number)?.toLong() ?: 0
                archivo.writeText(n.toString())
                n.also { version = it }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { guardada }
        }
    }

    private suspend fun pedir(c: Context, ruta: String): String? = withContext(Dispatchers.IO) {
        val v = version(c)
        // El nombre lleva la versión: un cuadro viejo sirve mientras no llegue el nuevo.
        val base = ruta.replace('/', '-')
        val archivo = File(carpeta(c), "$base.$v")
        if (archivo.exists()) return@withContext archivo.readText()
        fun viejos() = carpeta(c).listFiles { f -> f.name.startsWith("$base.") && f != archivo && !f.name.endsWith(".tmp") }.orEmpty()
        try {
            val t = nodo.child(ruta).get().awaitRtdb(20_000L).value?.toString().orEmpty()
            val nuevo = File(carpeta(c), "$base.tmp").apply { writeText(t) }
            nuevo.renameTo(archivo)
            viejos().forEach { it.delete() }
            t
        } catch (e: CancellationException) { throw e } catch (_: Exception) { viejos().firstOrNull()?.readText() }
    }

    private suspend fun varios(c: Context, nivel: Nivel, claves: List<String>): List<String> = coroutineScope { claves.map { async { pedir(c, "${nivel.nodo}/$it") } }.awaitAll().filterNot { it.isNullOrEmpty() }.map { it!! } }
    suspend fun primaria(c: Context, claves: List<String>): RedPrimaria = varios(c, Nivel.LINEAS, claves).let { withContext(Dispatchers.Default) { RedMapa.primaria(it) } }
    suspend fun detalle(c: Context, claves: List<String>): RedDetalle {
        val r = varios(c, Nivel.DETALLE, claves).let { withContext(Dispatchers.Default) { RedMapa.detalle(it) } }
        val pueblos = r.lamparas.map { it["l"].take(4) }.filter { it.length == 4 }.distinct()
        val cambios = pueblos.flatMap { p -> com.Arasoftsolutions.tecniapp_ice.ui.localizacion.LamparasCambiadas.delPueblo(c, p).map { (poste, x) -> p + poste to x } }.toMap()
        return RedDetalle(r.secundaria, r.postes, r.trafos, RedMapa.conCambios(r.lamparas, cambios))
    }
    /** El poste del mapa más cercano, con su circuito y sección; nulo si no hay ninguno a menos de [m] metros. */
    suspend fun posteCerca(c: Context, p: Coordenada, m: Double = 60.0): PosteDeCircuito? {
        val lat = m / 111_000
        val lng = m / 109_000
        val postes = RedMapa.detalle(varios(c, Nivel.DETALLE, RedMapa.cuadrosEn(Limites(p.lat - lat, p.lng - lng, p.lat + lat, p.lng + lng), Nivel.DETALLE))).postes
        return postes.filter { it["l"].isNotEmpty() }.map { it to com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles.metros(p, it.punto) }.filter { it.second <= m }.minByOrNull { it.second }
            ?.let { (f, _) -> PosteDeCircuito(ReglasRotulo.codigo(f["l"]), f["ct"].filterNot(Char::isWhitespace), f["s"]) }
    }
    /** El circuito de una localización, según la red del ICE. */
    suspend fun circuitoDe(c: Context, localizacion: String): PosteDeCircuito? =
        com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed.de(c, localizacion)?.let { posteCerca(c, Coordenada(it.poste.lat, it.poste.lng), 40.0) }

    /** Los equipos de protección de un circuito. */
    suspend fun protecciones(c: Context, circuito: String): String? = pedir(c, "protecciones/$circuito")
    suspend fun transformador(c: Context, numero: String): Coordenada? = pedir(c, "transformadores/${RedMapa.grupoDeTransformador(numero)}")?.let { RedMapa.transformadorEn(it, numero) }
}
