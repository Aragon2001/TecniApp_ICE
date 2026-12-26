package com.Arasoftsolutions.tecniapp_ice.ui.tablero

import kotlin.math.roundToInt

/** Abonados afectados y abonados por minutos sin servicio, solo de cortes de más de 5 minutos. */
data class Grupo(val nombre: String, val n: Int = 0, val resueltas: Int = 0, val ab: Double = 0.0, val am: Double = 0.0) {
    operator fun plus(x: Grupo) = copy(n = n + x.n, resueltas = resueltas + x.resueltas, ab = ab + x.ab, am = am + x.am)
}
data class Tiempo(val n: Int = 0, val min: Double = 0.0) {
    operator fun plus(x: Tiempo) = Tiempo(n + x.n, min + x.min)
    val media: Int? get() = if (n > 0) (min / n).roundToInt() else null
}
data class ResumenDia(
    val total: Grupo, val sinDato: Int = 0, val agencias: Map<String, Grupo> = emptyMap(), val circuitos: Map<String, Grupo> = emptyMap(),
    val causas: Map<String, Grupo> = emptyMap(), val plazos: Map<String, Int> = emptyMap(), val salida: Tiempo = Tiempo(), val servicio: Tiempo = Tiempo()
)
data class Abonados(val total: Int, val agencias: Map<String, Int> = emptyMap(), val circuitos: Map<String, Int> = emptyMap())

/** DPIR: horas sin servicio por abonado (norma, artículo 46). FPI: cortes por abonado (artículo 47). */
data class Indice(val nombre: String, val dpir: Double, val fpi: Double)
data class Plazo(val nombre: String, val n: Int, val pct: Double)
class DatosTablero(
    val n: Int, val resueltas: Int, val sinDato: Int, val salida: Int?, val servicio: Int?, val total: Indice?, val porAgencia: List<Indice>, val porCircuito: List<Indice>,
    val meses: List<Pair<String, Double>>, val plazos: List<Plazo>, val dias: List<Pair<String, Int>>, val agencias: List<Grupo>, val causas: List<Grupo>
)

/** Mismas reglas que `logica/tablero.ts` en la web. */
object CalculoTablero {
    /** Límites indicativos de la norma AR-NT-SUCAL de la ARESEP, artículo 62, por año. */
    const val LIMITE_DPIR = 6.0
    const val LIMITE_FPI = 7.0
    private val PLAZOS = listOf("h1" to "Hasta 1 h", "h2" to "1 a 2 h", "h4" to "2 a 4 h", "h8" to "4 a 8 h", "mas" to "Más de 8 h")

    /** Suma los resúmenes diarios entre dos días (AAAAMMDD). Los promedios se ponderan por cantidad de casos. */
    fun sumar(lista: List<Pair<String, ResumenDia>>, desde: String, hasta: String, abonados: Abonados? = null): DatosTablero {
        val con = lista.filter { it.first in desde..hasta }.sortedBy { it.first }
        fun juntar(de: (ResumenDia) -> Map<String, Grupo>): Map<String, Grupo> = LinkedHashMap<String, Grupo>().also { m ->
            con.forEach { (_, r) -> de(r).forEach { (k, x) -> m[k] = m[k]?.plus(x) ?: x } }
        }
        fun indice(x: Grupo, de: Int?) = de?.takeIf { it > 0 }?.let { Indice(x.nombre, x.am / 60 / it, x.ab / it) }
        fun peores(m: Map<String, Grupo>, de: Map<String, Int>?) = m.mapNotNull { (k, x) -> indice(x, de?.get(k)) }.filter { it.dpir > 0 }.sortedByDescending { it.dpir }
        val agencias = juntar { it.agencias }
        val total = con.fold(Grupo("Región")) { t, (_, r) -> t + r.total }
        val plazos = PLAZOS.map { (k, nombre) -> nombre to con.sumOf { it.second.plazos[k] ?: 0 } }
        val cerradas = plazos.sumOf { it.second }
        return DatosTablero(
            total.n, total.resueltas, con.sumOf { it.second.sinDato }, con.fold(Tiempo()) { t, (_, r) -> t + r.salida }.media, con.fold(Tiempo()) { t, (_, r) -> t + r.servicio }.media,
            indice(total, abonados?.total), peores(agencias, abonados?.agencias), peores(juntar { it.circuitos }, abonados?.circuitos),
            abonados?.total?.takeIf { it > 0 }?.let { de -> con.groupBy { it.first.take(6) }.map { (mes, l) -> mes to l.sumOf { it.second.total.am } / 60 / de } }.orEmpty(),
            plazos.map { (nombre, n) -> Plazo(nombre, n, if (cerradas > 0) 100.0 * n / cerradas else 0.0) },
            con.map { it.first to it.second.total.n }, agencias.values.sortedByDescending { it.n }, juntar { it.causas }.values.sortedByDescending { it.n }
        )
    }

    fun duracion(min: Int?): String = if (min == null) "—" else if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    fun horas(h: Double): String = duracion((h * 60).roundToInt())

    fun leerDia(v: Any?): ResumenDia? {
        val r = v as? Map<*, *> ?: return null
        return ResumenDia(
            grupo("Región", r), entero(r["sinDato"]), grupos(r["agencias"]), grupos(r["circuitos"]), grupos(r["causas"]),
            (r["plazos"] as? Map<*, *>).orEmpty().entries.associate { "${it.key}" to entero(it.value) }, tiempo(r["salida"]), tiempo(r["servicio"])
        )
    }

    fun leerAbonados(v: Any?): Abonados? {
        val r = v as? Map<*, *> ?: return null
        fun cuantos(x: Any?) = (x as? Map<*, *>).orEmpty().entries.associate { "${it.key}" to entero(it.value) }
        return Abonados(entero(r["total"]), cuantos(r["agencias"]), cuantos(r["circuitos"])).takeIf { it.total > 0 }
    }

    private fun numero(v: Any?) = (v as? Number)?.toDouble() ?: 0.0
    private fun entero(v: Any?) = (v as? Number)?.toInt() ?: 0
    private fun tiempo(v: Any?) = (v as? Map<*, *>).orEmpty().let { Tiempo(entero(it["n"]), numero(it["min"])) }
    private fun grupo(nombre: String, x: Map<*, *>) = Grupo(nombre, entero(x["n"]), entero(x["resueltas"]), numero(x["ab"]), numero(x["am"]))
    private fun grupos(v: Any?) = (v as? Map<*, *>).orEmpty().entries.mapNotNull { (k, x) -> (x as? Map<*, *>)?.let { "$k" to grupo(it["nombre"]?.toString() ?: "$k", it) } }.toMap()
}
