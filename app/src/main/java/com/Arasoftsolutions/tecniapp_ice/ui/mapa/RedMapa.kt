package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.CambioDeLampara
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import kotlin.math.floor
import kotlin.math.hypot

data class Limites(val sur: Double, val oeste: Double, val norte: Double, val este: Double) {
    val centro get() = Coordenada((sur + norte) / 2, (oeste + este) / 2)
    fun tiene(p: Coordenada, margen: Double = 0.0) = p.lat > sur - margen && p.lat < norte + margen && p.lng > oeste - margen && p.lng < este + margen
}

/** Un punto o una línea del mapa, con lo que el estilo lee para dibujarlo. */
class Figura(val datos: Map<String, String>, val puntos: List<Coordenada>) {
    constructor(p: Coordenada, datos: Map<String, String>) : this(datos, listOf(p))
    val punto get() = puntos[0]
    operator fun get(k: String): String = datos[k].orEmpty()
}

/** Cuadros por grado: la red primaria va en cuadros de 0,1 y el detalle en cuadros de 0,01. */
enum class Nivel(val nodo: String, val porGrado: Int, val desde: Double, val tope: Int) { LINEAS("lineas", 10, 11.0, 30), DETALLE("detalle", 100, 15.0, 40) }

class RedPrimaria(val lineas: List<Figura> = emptyList(), val equipos: List<Figura> = emptyList())
class RedDetalle(val secundaria: List<Figura> = emptyList(), val postes: List<Figura> = emptyList(), val trafos: List<Figura> = emptyList(), val lamparas: List<Figura> = emptyList())

sealed interface Busqueda {
    data class Localizacion(val pueblo: String, val calle: String, val poste: String, val resto: String) : Busqueda
    data class Numero(val numero: String) : Busqueda
    data class Texto(val texto: String) : Busqueda
}

/** La red eléctrica dibujada en el mapa: cuadros, figuras y fichas. Mismas reglas que `logica/redMapa.ts` en la web: cambiar las dos a la vez. */
object RedMapa {
    const val ZOOM_DE_MEDIDORES = 17.5
    /** Los medidores buscan pueblos este margen fuera de lo que se ve: así no desaparecen al quedar entre dos postes. */
    const val MARGEN_DE_MEDIDORES = 0.002

    /** Los medidores que comparten un punto se reparten alrededor de él: el segundo dice dónde va cada uno en el estilo
     *  (1 derecha, 2 izquierda, 3 arriba, 4 abajo y luego las diagonales); vacío si está solo. ↔ `repartirMedidores`. */
    fun <T> repartirMedidores(lista: List<T>, punto: (T) -> Pair<Double, Double>): List<Pair<T, String>> {
        val cuantos = lista.groupingBy(punto).eachCount()
        val vistos = HashMap<Pair<Double, Double>, Int>()
        return lista.map { m ->
            val k = punto(m)
            if ((cuantos[k] ?: 0) < 2) m to ""
            else { val i = (vistos[k] ?: 0) + 1; vistos[k] = i; m to if (i <= 8) "$i" else "" }
        }
    }

    /** Los cuadros que cubren lo que se ve, primero los del centro. */
    fun cuadrosEn(l: Limites, nivel: Nivel): List<String> {
        val n = nivel.porGrado
        fun p(x: Double) = floor(x * n).toInt()
        val filas = p(l.sur)..p(l.norte)
        val columnas = p(-l.este)..p(-l.oeste)
        if (filas.count().toLong() * columnas.count() > 4000) return emptyList()
        val ca = l.centro.lat * n - 0.5
        val cb = -l.centro.lng * n - 0.5
        return filas.flatMap { a -> columnas.map { b -> "${a}_$b" to hypot(a - ca, b - cb) } }.sortedBy { it.second }.take(nivel.tope).map { it.first }
    }

    /** Lo que falta se omite: así el estilo pregunta con «has». */
    private fun con(vararg d: Pair<String, String>) = d.filter { it.second.isNotEmpty() }.toMap()
    private fun List<String>.en(i: Int) = getOrElse(i) { "" }
    private fun unir(vararg t: String, por: String) = t.filter { it.isNotEmpty() }.joinToString(por)
    private fun kva(v: String) = if (v.isEmpty()) "" else "${v.replace("+", " + ").replace('.', ',')} kVA"
    private fun numeros(n: String) = n.replace("+", ", ")

    /** Los renglones de líneas de varios cuadros, sin repetir las que cruzan de uno a otro. */
    private fun trazosDe(cuadros: List<String>, figura: (List<String>) -> Map<String, String>): List<Figura> {
        val vistas = HashSet<String>()
        val r = ArrayList<Figura>()
        for (c in cuadros) {
            val partes = c.split('\n')
            val atributos = partes.en(0).split('~')
            val hechas = HashMap<Int, Map<String, String>>()
            for (t in partes.en(1).split('|')) {
                val corte = t.indexOf(',')
                val i = if (corte > 0) t.substring(0, corte).toIntOrNull() ?: continue else continue
                val a = atributos.getOrNull(i) ?: continue
                if (!vistas.add(a + t.substring(corte))) continue
                val n = t.substring(corte + 1).split(',').map { it.toLongOrNull() ?: 0L }
                var la = 0L
                var lo = 0L
                val puntos = (0 until n.size - 1 step 2).map { k -> la += n[k]; lo += n[k + 1]; Coordenada(la / 1e5, lo / 1e5) }
                if (puntos.size > 1) r += Figura(hechas.getOrPut(i) { figura(a.split(';')) }, puntos)
            }
        }
        return r
    }

    private inline fun puntosDe(cuadros: List<String>, usar: (Coordenada, List<String>) -> Unit) {
        for (c in cuadros) for (t in c.split('\n').en(2).split('|')) {
            val d = t.split(',')
            val lat = d.en(1).toDoubleOrNull() ?: continue
            val lng = d.en(2).toDoubleOrNull() ?: continue
            usar(Coordenada(lat / 1e5, lng / 1e5), listOf(d[0]) + d.drop(3))
        }
    }

    private val iconoEquipo = mapOf("F" to "fusible", "C" to "cuchilla", "R" to "recerrador", "B" to "abertura", "V" to "regulador", "K" to "capacitor", "X" to "transicion")

    /** Red primaria: aérea (A) y subterránea (S), con sus equipos. */
    fun primaria(cuadros: List<String>): RedPrimaria {
        val lineas = trazosDe(cuadros) { a ->
            val f = a.en(1).ifEmpty { "RST" }
            con("que" to "primaria", "t" to a.en(0), "f" to f, "c" to a.en(2), "n" to a.en(3), "ct" to a.en(4), "s" to a.en(5), "kv" to a.en(6), "e" to unir(f, a.en(2), por = " · "), "g" to unir(a.en(4), a.en(5), por = " / "))
        }
        val equipos = ArrayList<Figura>()
        puntosDe(cuadros) { p, d ->
            val k = d[0]
            val a = d.en(2)
            val icono = (iconoEquipo[k] ?: "abertura") + if (a.isNotEmpty() && k in "FCR") "-abierto" else ""
            equipos += Figura(p, con("que" to "equipo", "k" to k, "f" to d.en(1), "a" to a, "ct" to d.en(3), "s" to d.en(4), "n" to d.en(5), "x" to d.en(6), "icono" to icono, "e" to d.en(5).ifEmpty { if (a.isEmpty()) "" else "Abierto" }))
        }
        return RedPrimaria(lineas, equipos)
    }

    private val rangos = mapOf("3090" to "30-90", "91120" to "91-120", "121180" to "121-180")

    /** Postes, red secundaria, transformadores y lámparas. */
    fun detalle(cuadros: List<String>): RedDetalle {
        val secundaria = trazosDe(cuadros) { a ->
            con("que" to "secundaria", "t" to a.en(0), "f" to a.en(1), "c" to a.en(2), "ct" to a.en(3), "s" to a.en(4), "v" to a.en(5), "e" to unir(a.en(1), a.en(2), por = " · "))
        }
        val postes = ArrayList<Figura>()
        val trafos = ArrayList<Figura>()
        val lamparas = ArrayList<Figura>()
        puntosDe(cuadros) { p, d ->
            val l = d.en(1)
            when (d[0]) {
                "P" -> {
                    val resto = l.drop(10).let { if (it.isEmpty() || it == "00") "" else "-$it" }
                    val largo = l.length >= 10
                    postes += Figura(p, con("que" to "poste", "l" to l, "m" to d.en(2), "h" to d.en(3), "u" to d.en(4), "an" to d.en(5), "re" to d.en(6), "ti" to d.en(7), "du" to d.en(8), "ub" to d.en(9), "ct" to d.en(10), "s" to d.en(11),
                        "mp" to d.en(12), "ms" to d.en(13), "x" to d.en(14), "corto" to if (largo) l.substring(7, 10) + resto else "", "medio" to if (largo) "${l.substring(4, 7)}-${l.substring(7, 10)}$resto" else "", "largo" to ReglasRotulo.codigo(l)))
                }
                "T" -> {
                    val k = kva(d.en(3))
                    trafos += Figura(p, con("que" to "transformador", "l" to l, "f" to d.en(2), "k" to d.en(3), "n" to d.en(4), "p" to d.en(5), "x" to d.en(6), "ct" to d.en(7), "s" to d.en(8), "de" to d.en(9), "e" to k,
                        "largo" to unir(k, if (d.en(4).isEmpty()) "" else "N.° ${numeros(d.en(4))}", por = "\n")))
                }
                "L" -> {
                    val w = d.en(2)
                    lamparas += Figura(p, con("que" to "lampara", "l" to l, "w" to w, "v" to d.en(3), "e" to textoLampara(w)))
                }
            }
        }
        return RedDetalle(secundaria, postes, trafos, lamparas)
    }
    private fun textoLampara(w: String) = (if (w.startsWith("L")) "LED " else "") + (rangos[w.drop(1)] ?: w.drop(1)) + " W"

    /** Las lámparas con los cambios hechos desde que se cargó el mapa. [cambios]: por pueblo, calle y poste. */
    fun conCambios(lamparas: List<Figura>, cambios: Map<String, CambioDeLampara>): List<Figura> {
        if (cambios.isEmpty()) return lamparas
        val vistas = HashMap<String, Int>()
        return lamparas.mapNotNull { f ->
            val l = f["l"]
            val k = if (l.length < 10) "" else l.take(10) + l.drop(10).let { if (it == "00") "" else it }
            val c = cambios[k] ?: return@mapNotNull f
            val i = vistas.merge(k, 1, Int::plus)!! - 1
            val w = c.lamparas.getOrNull(i) ?: return@mapNotNull null
            Figura((f.datos - "v" - "n") + mapOf("w" to w, "e" to textoLampara(w)) + (if (i == 0 && c.numero.isNotEmpty()) mapOf("n" to c.numero) else emptyMap()), f.puntos)
        }
    }

    // ─── Lo que se lee al tocar algo ──

    private val fases = mapOf("RS" to "R y S", "RT" to "R y T", "ST" to "S y T", "RST" to "R, S y T (trifásica)")
    /** Las fases como las llama el ICE en Costa Rica: A es R, B es S y C es T. */
    fun verFases(f: String): String {
        val s = f.uppercase().map { when (it) { 'A' -> 'R'; 'B' -> 'S'; 'C' -> 'T'; else -> it } }
        val k = "RST".filter { it in s }
        return if (k.isEmpty()) f else fases[k] ?: k
    }
    private val material = mapOf("C" to "Concreto", "M" to "Metal", "W" to "Madera", "F" to "Fibra de vidrio")
    private val uso = mapOf("A" to "Primario y secundario", "P" to "Primario", "S" to "Secundario", "L" to "Alumbrado", "B" to "Poste de retenida", "V" to "Poste de servicio")
    private val tipoSecundaria = mapOf("O" to "Red secundaria abierta", "D" to "Red secundaria dúplex", "T" to "Red secundaria tríplex", "Q" to "Red secundaria cuádruplex", "N" to "Red secundaria concéntrica", "L" to "Línea de alumbrado público", "U" to "Red secundaria subterránea")
    private val tension = mapOf("225" to "2,4/4,16 kV", "230" to "7,62/13,2 kV", "340" to "14,4/24,9 kV", "380" to "19,9/34,5 kV", "270" to "7,9/13,8 kV")
    private val voltios = mapOf("30" to "120/240 V", "20" to "120/240/208 V", "22" to "120/208 V", "50" to "277/480 V", "10" to "120 V", "11" to "115 V", "35" to "240/416 V", "54" to "400/690 V", "40" to "240/480/416 V", "60" to "480 V")
    private val proteccion = mapOf("A" to "Autoprotegido", "C" to "Convencional", "B" to "Fusible tipo bayoneta")
    private val equipo = mapOf("F" to "Fusible", "C" to "Cuchilla", "R" to "Recerrador", "B" to "Abertura de línea", "V" to "Regulador de voltaje", "K" to "Banco de capacitores", "X" to "Paso de aéreo a subterráneo")
    private val dueno = mapOf("P" to "Particular", "G" to "ICE Generación")

    class Ficha(val titulo: String, val renglones: List<Pair<String, String>>)

    fun fichaDe(p: Map<String, String>): Ficha {
        fun v(k: String) = p[k].orEmpty()
        fun cuenta(n: String, uno: String, varios: String) = if (n.isEmpty()) "" else "$n ${if (n == "1") uno else varios}"
        val red = arrayOf("Circuito" to v("ct"), "Sector de la red" to v("s"))
        fun ficha(titulo: String, vararg r: Pair<String, String>) = Ficha(titulo, r.filter { it.second.isNotEmpty() })
        return when (v("que")) {
            "poste" -> ficha(if (v("l").isEmpty()) "Poste sin localización" else "Poste ${v("largo")}",
                "Estructura" to unir(v("x"), material[v("m")].orEmpty(), if (v("h").isEmpty()) "" else "${v("h")} m", por = ", "), "Uso" to uso[v("u")].orEmpty(), *red,
                "Anclas y retenidas" to unir(cuenta(v("an"), "ancla", "anclas"), cuenta(v("re"), "retenida", "retenidas"), por = ", "), "Puesta a tierra" to if (v("ti").isEmpty()) "" else "Sí",
                "Montaje primario" to v("mp"), "Montaje secundario" to v("ms"), "Dueño" to dueno[v("du")].orEmpty(), "Lugar" to when (v("ub")) { "P" -> "Propiedad privada"; "S" -> "Servidumbre"; else -> "" })
            "transformador" -> ficha("Transformador" + if (v("k").isEmpty()) "" else " de ${kva(v("k"))}",
                "Número" to numeros(v("n")), "Localización" to ReglasRotulo.codigo(v("l")), "Fase" to verFases(v("f")), *red, "Protección" to proteccion[v("p")].orEmpty(), "Tipo" to v("x"), "Uso" to if (v("de").isEmpty()) "" else "Dedicado a un cliente")
            "lampara" -> ficha(if (v("w").isEmpty()) "Lámpara" else PostesRed.verLampara(v("w")), "Localización" to ReglasRotulo.codigo(v("l")), "Número" to v("n"), "Voltaje" to "${v("v").ifEmpty { "240" }} V")
            "equipo" -> ficha(if (v("k") == "R" && v("x").isNotEmpty()) v("x") else equipo[v("k")] ?: "Equipo",
                "Nombre" to v("n"), "Estado" to when { v("k") !in "FCR" -> ""; v("a").isEmpty() -> "Cerrado"; v("a") == v("f") -> "Abierto"; else -> "Abierta la fase ${verFases(v("a"))}" },
                "Fases" to verFases(v("f")), *red, "Tipo" to if (v("k") == "R") "" else v("x"))
            "primaria" -> ficha(if (v("t") == "S") "Red primaria subterránea" else "Red primaria", "Fases" to verFases(v("f")), *red, "Conductor" to v("c"), "Neutro" to v("n"), "Voltaje" to tension[v("kv").ifEmpty { "380" }].orEmpty())
            "secundaria" -> ficha(tipoSecundaria[v("t")] ?: "Red secundaria", "Fases" to verFases(v("f")), *red, "Neutro" to v("c"), "Voltaje" to voltios[v("v").ifEmpty { "30" }].orEmpty())
            else -> ficha("")
        }
    }

    /** Lo que tiene un poste: transformadores, lámparas y equipos con su misma localización o a menos de tres metros. */
    fun enElPoste(poste: Figura, otros: List<Figura>): List<String> = otros.filter {
        (poste["l"].isNotEmpty() && it["l"] == poste["l"]) || RedDeCalles.metros(poste.punto, it.punto) < 3
    }.map { o ->
        val f = fichaDe(o.datos)
        fun dato(n: String) = f.renglones.firstOrNull { it.first == n }?.second
        val mas = if (o["que"] == "transformador") listOf(dato("Número")?.let { "n.° $it" }, dato("Fase")?.let { "fase $it" }) else listOf(dato("Nombre"), dato("Estado")?.lowercase())
        (listOf(f.titulo) + mas).filterNot { it.isNullOrEmpty() }.joinToString(", ")
    }.distinct()

    // ─── Buscar ──

    /**
     * Lo escrito en el buscador. Una localización se entiende con guiones, espacios o de corrido: 4830-817-1, «4830 817», 4830817001.
     * [pueblos]: si el pueblo no existe y sobra un cero al inicio, se corre un lugar (0483-081-700 es 4830-817-00).
     */
    fun entender(texto: String, pueblos: Set<String>): Busqueda? {
        val t = texto.trim()
        if (t.isEmpty()) return null
        if (t.any(Char::isLetter)) return Busqueda.Texto(t)
        val partes = t.split(Regex("\\D+")).filter { it.isNotEmpty() }
        val d = partes.joinToString("")
        if (d.isEmpty()) return null
        fun de(x: String): Busqueda {
            val q = x.drop(7)
            return Busqueda.Localizacion(x.take(4), x.drop(4).take(3), if (x.length > 9) q.take(3) else if ((q.toIntOrNull() ?: 0) > 0) q.padStart(3, '0') else "", x.drop(10).take(2))
        }
        if (partes.size > 1) {
            val c = partes[1]
            val q = partes.getOrElse(2) { "" }
            val r = partes.getOrElse(3) { "" }
            val x = Busqueda.Localizacion(partes[0].padStart(4, '0'), c.padStart(3, '0'), if (q.isEmpty()) "" else q.padStart(3, '0'), if (r.isEmpty()) "" else r.padStart(2, '0'))
            if (partes[0].length <= 4 && c.length <= 3 && q.length <= 3 && r.length <= 2 && (x.pueblo in pueblos || !d.startsWith('0'))) return x
            return if (d.startsWith('0') && d.drop(1).take(4) in pueblos) de(d.drop(1)) else x
        }
        if (d.length in 7..13) {
            if (d.take(4) in pueblos) return de(d)
            if (d.startsWith('0') && d.drop(1).take(4) in pueblos) return de(d.drop(1))
            if ((d.length == 9 || d.length == 11) && "0${d.take(3)}" in pueblos) return de("0$d")
            if (d.length == 12) return de(d)
        }
        return Busqueda.Numero(d)
    }

    /** Un transformador del índice por número: `numero,lat,lng|…`, repartido por las dos últimas cifras. */
    fun grupoDeTransformador(numero: String) = numero.filter(Char::isDigit).takeLast(2).padStart(2, '0')
    fun transformadorEn(texto: String, numero: String): Coordenada? = texto.split('|').firstOrNull { it.startsWith("$numero,") }?.split(',')?.let { Coordenada(it[1].toDouble() / 1e5, it[2].toDouble() / 1e5) }
}
