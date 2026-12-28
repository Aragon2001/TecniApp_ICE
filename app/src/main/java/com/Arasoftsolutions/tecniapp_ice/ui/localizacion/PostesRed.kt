package com.Arasoftsolutions.tecniapp_ice.ui.localizacion

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LocalizacionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.google.firebase.database.FirebaseDatabase
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Poste(val codigo: String, val lat: Double, val lng: Double, val lamparas: List<String>, val equipos: List<String>)
/** Un medidor en el mapa: [localizacion] de 12 dígitos. */
data class PuntoMedidor(val localizacion: String, val lat: Double, val lng: Double)
/** [numero]: el de su luminaria, si se cambió desde que se cargó el mapa. */
data class PosteHallado(val poste: Poste, val exacto: Boolean, val numero: String = "")

/** Postes de la red del ICE. Mismas reglas que `logica/postes.ts` en la web. */
object PostesRed {
    private const val DE_LUZ = "LACRDO"
    private const val CERCA = 10

    /** Un pueblo llega como `calleposte,lat,lng,equipos|…`, con las coordenadas en cienmilésimas de grado. */
    fun leer(texto: String): List<Poste> = texto.split('|').filter { it.isNotEmpty() }.mapNotNull { t ->
        val p = t.split(',')
        val lat = p.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
        val lng = p.getOrNull(2)?.toDoubleOrNull() ?: return@mapNotNull null
        val e = p.getOrElse(3) { "" }.split('+').filter { it.isNotEmpty() }
        Poste(p[0], lat / 1e5, lng / 1e5, e.filter { it[0] in DE_LUZ }, e.filter { it[0] !in DE_LUZ })
    }

    /** Los medidores de un pueblo: `calleposteresto,lat,lng|…`. */
    fun leerMedidores(pueblo: String, texto: String): List<PuntoMedidor> = texto.split('|').mapNotNull { t ->
        val p = t.split(',')
        val lat = p.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
        val lng = p.getOrNull(2)?.toDoubleOrNull() ?: return@mapNotNull null
        PuntoMedidor(pueblo + p[0], lat / 1e5, lng / 1e5)
    }

    /** El poste de una localización; si ese número no existe, el más cercano de la misma calle. */
    fun posteDe(l: List<Poste>, localizacion: String): PosteHallado? {
        val d = localizacion.filter(Char::isDigit)
        val codigo = d.drop(4).take(6)
        val resto = d.drop(10)
        if (codigo.length < 6 || codigo == "000000") return null
        val iguales = l.filter { it.codigo.take(6) == codigo }
        if (iguales.isNotEmpty()) return PosteHallado(iguales.firstOrNull { it.codigo.drop(6) == if (resto == "00") "" else resto } ?: iguales[0], true)
        val n = codigo.drop(3).toInt()
        fun lejos(p: Poste) = p.codigo.drop(3).take(3).toIntOrNull()?.let { abs(it - n) } ?: Int.MAX_VALUE
        return l.filter { it.codigo.take(3) == codigo.take(3) }.minByOrNull(::lejos)?.takeIf { lejos(it) <= CERCA }?.let { PosteHallado(it, false) }
    }

    /** El poste más cercano a un punto, hasta 300 m, y a cuántos metros. */
    fun posteCercano(l: List<Poste>, lat: Double, lng: Double): Pair<Poste, Int>? {
        val aqui = Coordenada(lat, lng)
        return l.map { it to RedDeCalles.metros(aqui, Coordenada(it.lat, it.lng)) }.minByOrNull { it.second }?.takeIf { it.second <= 300 }?.let { it.first to it.second.roundToInt() }
    }

    /** Las calles que el catálogo no trae, ubicadas en su primer poste. */
    fun callesQueFaltan(l: List<Poste>, pueblo: Int, conocidas: Set<Int>): List<LocalizacionesEntity> =
        l.filter { it.codigo.length >= 6 }.groupBy { it.codigo.take(3).toIntOrNull() ?: 0 }.filterKeys { it != 0 && it !in conocidas }.map { (calle, postes) ->
            fun numero(p: Poste) = p.codigo.substring(3, 6).toIntOrNull() ?: 0
            val primero = postes.minBy(::numero)
            // El id negativo no choca con los del catálogo, y no se guarda en la base.
            LocalizacionesEntity(id = -(pueblo * 1000 + calle), calle = calle, pueblo = pueblo, latitud = primero.lat, longitud = primero.lng, delPoste = numero(primero), alPoste = postes.maxOf(::numero))
        }

    private val tipos = mapOf('L' to "LED", 'A' to "Abierta", 'C' to "Cerrada", 'R' to "Reflector", 'D' to "Decorativa", 'O' to "Lámpara")
    private val rangos = mapOf("3090" to "30 a 90", "91120" to "91 a 120", "121180" to "121 a 180")
    fun verLampara(c: String): String {
        val w = c.drop(1)
        return (tipos[c[0]] ?: "Lámpara") + if ((w.toIntOrNull() ?: 0) > 0) " de ${rangos[w] ?: w} W" else ""
    }

    /** «2 LED de 30 a 90 W, 1 Abierta de 100 W» */
    fun verLamparas(l: List<String>): String = l.groupingBy { it }.eachCount().entries.joinToString(", ") { (c, n) -> "$n ${verLampara(c)}" }
    fun verEquipo(c: String): String = when {
        c[0] == 'T' -> "Transformador" + if (c.length > 1) " de ${c.drop(1)} kVA" else ""
        c == "F" -> "Fusible"
        c == "S" -> "Seccionador"
        else -> "Protección automática"
    }

    // ─── Descarga: unos 10 KB por pueblo, solo al necesitarlos, guardados tres meses ───

    private const val VIGENCIA = 90L * 86_400_000
    private val memoria = java.util.concurrent.ConcurrentHashMap<String, List<Poste>>()
    private val medidores = java.util.concurrent.ConcurrentHashMap<String, List<PuntoMedidor>>()

    suspend fun delPueblo(context: Context, pueblo: String): List<Poste> {
        if (pueblo.length != 4) return emptyList()
        memoria[pueblo]?.let { return it }
        return bajar(context, "red", "postes", pueblo)?.let(::leer)?.also { memoria[pueblo] = it }.orEmpty()
    }

    /** Unos 25 KB por pueblo: se piden al elegir una calle o un medidor. */
    suspend fun medidoresDe(context: Context, pueblo: String): List<PuntoMedidor> {
        if (pueblo.length != 4) return emptyList()
        medidores[pueblo]?.let { return it }
        return bajar(context, "puntos", "medidores", pueblo)?.let { leerMedidores(pueblo, it) }?.also { medidores[pueblo] = it }.orEmpty()
    }

    /** `null` si no hay señal ni copia guardada. */
    private suspend fun bajar(context: Context, nodo: String, carpeta: String, pueblo: String): String? =
        withContext(Dispatchers.IO) {
            val archivo = File(File(context.filesDir, carpeta).apply { mkdirs() }, "$pueblo.txt")
            val vigente = archivo.exists() && System.currentTimeMillis() - archivo.lastModified() < VIGENCIA
            if (!vigente) try {
                val origen = FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/").getReference(nodo).child(pueblo)
                archivo.writeText(origen.get().awaitRtdb(15_000L).getValue(String::class.java).orEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Sin señal sirve la copia vencida: los postes casi nunca cambian.
                if (!archivo.exists()) return@withContext null
            }
            archivo.readText()
        }

    /** La localización del poste más cercano a un punto del mapa y a cuántos metros; nula donde la red no está cargada. */
    suspend fun localizacionEn(context: Context, lat: Double, lng: Double): Pair<String, Int>? {
        val aqui = Coordenada(lat, lng)
        val calle = com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase.getInstance(context).localizacionDao().obtenerEnZona(lat - 0.02, lat + 0.02, lng - 0.02, lng + 0.02)
            .minByOrNull { RedDeCalles.metros(aqui, Coordenada(it.latitud, it.longitud)) } ?: return null
        val pueblo = calle.pueblo.toString().padStart(4, '0')
        return posteCercano(delPueblo(context, pueblo), lat, lng)?.let { (p, m) -> (pueblo + p.codigo.take(6) + p.codigo.drop(6).ifEmpty { "00" }) to m }
    }

    suspend fun de(context: Context, localizacion: String): PosteHallado? {
        val pueblo = localizacion.filter(Char::isDigit).takeIf { it.length == 10 || it.length == 12 }?.take(4) ?: return null
        val h = posteDe(delPueblo(context, pueblo), localizacion) ?: return null
        val c = LamparasCambiadas.delPueblo(context, pueblo)[h.poste.codigo] ?: return h
        return h.copy(poste = h.poste.copy(lamparas = c.lamparas), numero = c.numero)
    }
}
