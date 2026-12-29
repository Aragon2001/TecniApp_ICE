package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import com.Arasoftsolutions.tecniapp_ice.ui.averias.Reconectador
import java.text.Normalizer

enum class QueSugiere { POSTE, CALLE, PUEBLO, AVERIA, TRANSFORMADOR, MEDIDOR, SERVICIO, NISE, CLIENTE, EQUIPO }
/** [valor]: la localización, el número o el código que hay que abrir. */
data class Sugerencia(val que: QueSugiere, val valor: String, val titulo: String, val nota: String)
class CalleDe(val pueblo: Int, val calle: Int, val direccion: String)
class AveriaDe(val id: String, val numero: String, val lugar: String, val texto: String)
/** [actual]: el pueblo que se está viendo. [medidores]: las localizaciones de los medidores del pueblo escrito; nulo si no se pudieron traer. */
class DondeBuscar(val pueblos: Map<String, String> = emptyMap(), val calles: List<CalleDe> = emptyList(), val averias: List<AveriaDe> = emptyList(), val actual: String = "", val medidores: List<String>? = null, val reconectadores: List<Reconectador> = emptyList())

/** Sugerencias del buscador del mapa. Mismas reglas que `logica/buscarMapa.ts` en la web. */
object BuscarMapa {
    private const val MEDIDORES = 6
    /** «reconectador», «recerrador» o «recloser» al escribir: busca entre los reconectadores. */
    private val ES_EQUIPO = Regex("^(recon|recer|reclo)")
    private val TILDES = Regex("\\p{M}+")
    private fun plano(t: String) = Normalizer.normalize(t, Normalizer.Form.NFD).replace(TILDES, "").lowercase()
    private fun cuatro(n: Int) = n.toString().padStart(4, '0')
    private fun tres(n: Int) = n.toString().padStart(3, '0')

    /** El pueblo del que hacen falta los medidores: solo cuando ya se escribió hasta el poste. */
    fun puebloEscrito(texto: String, pueblos: Set<String>): String = (RedMapa.entender(texto, pueblos) as? Busqueda.Localizacion)?.takeIf { it.poste.isNotEmpty() }?.pueblo.orEmpty()

    fun sugerir(texto: String, d: DondeBuscar): List<Sugerencia> {
        val b = RedMapa.entender(texto, d.pueblos.keys) ?: return emptyList()
        val r = LinkedHashMap<String, Sugerencia>()
        fun poner(que: QueSugiere, valor: String, titulo: String, nota: String) { r.getOrPut("$que$valor") { Sugerencia(que, valor, titulo, nota) } }
        fun nombre(p: String) = d.pueblos[p].orEmpty().ifEmpty { "Pueblo $p" }
        fun senas(p: String, c: String) = d.calles.firstOrNull { cuatro(it.pueblo) == p && tres(it.calle) == c && it.direccion.isNotBlank() }?.direccion?.trim().orEmpty()
        fun calle(p: String, c: String, direccion: String = senas(p, c)) = poner(QueSugiere.CALLE, p + c, "Calle $p-$c", listOf(direccion.trim(), nombre(p)).filter { it.isNotEmpty() }.joinToString(", "))
        fun pueblo(p: String) = poner(QueSugiere.PUEBLO, p, nombre(p), "Pueblo $p")
        fun averia(a: AveriaDe) = poner(QueSugiere.AVERIA, a.id, "Avería ${a.numero}", a.lugar)
        when (b) {
            is Busqueda.Localizacion -> {
                if (b.poste.isNotEmpty()) {
                    val l = b.pueblo + b.calle + b.poste + b.resto
                    val nota = senas(b.pueblo, b.calle).ifEmpty { nombre(b.pueblo) }
                    fun medidor(x: String) = poner(QueSugiere.SERVICIO, x, "Medidor ${ReglasRotulo.codigo(x)}", nota)
                    // Los que terminan en 32, 50… son medidores conectados a ese poste.
                    val suyos = d.medidores?.filter { it.startsWith(l.take(10)) }
                    val deMedidor = b.resto.isNotEmpty() && b.resto != "00"
                    if (deMedidor && (suyos == null || l in suyos)) medidor(l)
                    poner(QueSugiere.POSTE, l, "Poste ${ReglasRotulo.codigo(l.take(10) + if (deMedidor) "00" else b.resto)}", nota)
                    if (deMedidor || (suyos?.size ?: 0) <= MEDIDORES) suyos?.sorted()?.take(MEDIDORES)?.forEach(::medidor)
                    d.averias.filter { l in it.texto }.take(3).forEach(::averia)
                }
                val hayCalle = (b.calle.toIntOrNull() ?: 0) > 0
                if (hayCalle && (b.poste.isNotEmpty() || d.calles.any { cuatro(it.pueblo) == b.pueblo && tres(it.calle) == b.calle })) calle(b.pueblo, b.calle)
                // Mientras se escribe la calle: 4830-8 sugiere 817, 820…
                val inicio = b.calle.trimStart('0')
                if (b.poste.isEmpty()) for (c in d.calles) { if (r.size >= 8) break; if (cuatro(c.pueblo) == b.pueblo && c.calle.toString().startsWith(inicio)) calle(b.pueblo, tres(c.calle), c.direccion) }
                if (hayCalle) calle(b.pueblo, b.calle)
                pueblo(b.pueblo)
            }
            is Busqueda.Numero -> {
                val n = b.numero
                d.averias.filter { n in it.numero.filter(Char::isDigit) }.take(4).forEach(::averia)
                if (n.length <= 3 && d.actual.isNotEmpty()) calle(d.actual, n.padStart(3, '0'))
                if (n.length <= 4) d.pueblos.keys.filter { it.startsWith(n) || it.trimStart('0').startsWith(n) }.take(4).forEach(::pueblo)
                if (n.length in 3..8) poner(QueSugiere.TRANSFORMADOR, n, "Transformador $n", "Buscar por su número")
                if (n.length >= 4) poner(QueSugiere.MEDIDOR, n, "Medidor $n", "Buscar por su número")
                if (n.length >= 5) poner(QueSugiere.NISE, n, "NISE $n", "Buscar el servicio")
            }
            is Busqueda.Texto -> {
                val t = plano(b.texto)
                if (t.length < 2) return emptyList()
                val palabras = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val pide = palabras.any { ES_EQUIPO.containsMatchIn(it) }
                val resto = palabras.filterNot { ES_EQUIPO.containsMatchIn(it) }.joinToString(" ")
                val suyos = if (resto.length >= 2) d.reconectadores.filter { resto in plano(it.nombre) || resto in plano(it.circuito) } else if (pide) d.reconectadores else emptyList()
                suyos.sortedBy { plano(it.titulo) }.take(if (pide) 8 else 4).forEach { poner(QueSugiere.EQUIPO, "${it.lat},${it.lng}", it.titulo, "Circuito ${it.circuito}") }
                if (pide && resto.isEmpty()) return r.values.take(12)
                d.pueblos.filterValues { t in plano(it) }.keys.take(5).forEach(::pueblo)
                d.calles.asSequence().filter { it.direccion.isNotBlank() && t in plano(it.direccion) }.take(6).forEach { calle(cuatro(it.pueblo), tres(it.calle), it.direccion) }
                d.averias.filter { t in plano(it.texto) }.take(4).forEach(::averia)
                if (t.length >= 4) poner(QueSugiere.CLIENTE, b.texto, "Cliente «${b.texto}»", "Buscar por nombre")
            }
        }
        return r.values.take(12)
    }
}
