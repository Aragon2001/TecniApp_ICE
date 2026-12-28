package com.Arasoftsolutions.tecniapp_ice.ui.tablero

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

data class Rinde(val nombre: String, val n: Int = 0, val am: Double = 0.0, val lum: Int = 0, val llegar: Tiempo = Tiempo(), val reparar: Tiempo = Tiempo(), val lumMin: Tiempo = Tiempo()) {
    operator fun plus(x: Rinde) = Rinde(nombre, n + x.n, am + x.am, lum + x.lum, llegar + x.llegar, reparar + x.reparar, lumMin + x.lumMin)
}
data class LineaDia(val circuito: String, val seccion: String = "", val n: Int = 0, val flora: Int = 0, val floraAm: Double = 0.0)
data class RendimientoDia(val personas: Map<String, Rinde> = emptyMap(), val cuadrillas: Map<String, Rinde> = emptyMap(), val lineas: Map<String, LineaDia> = emptyMap())

/** Tiempos en minutos promedio. [dpir]: horas sin servicio que sumó al abonado promedio. */
data class FilaRinde(val clave: String, val nombre: String, val casos: Int, val luminarias: Int, val llegar: Int?, val reparar: Int?, val porLuminaria: Int?, val dpir: Double?)
enum class Prioridad(val titulo: String) { ALTA("Alta"), MEDIA("Media"), BAJA("Baja") }
/** [cada]: cada cuántos días falla por vegetación. */
data class Descuaje(
    val clave: String, val circuito: String, val seccion: String, val fallas: Int, val flora: Int, val dias: List<String>, val cada: Int?,
    val ultima: String, val dpir: Double?, val prioridad: Prioridad, val motivo: String
)

/** Rendimiento por técnico y cuadrilla, y fallas por vegetación de cada línea. Mismas reglas que `logica/rendimiento.ts` en la web: cambiar las dos. */
object CalculoRendimiento {
    private fun dia(d: String) = LocalDate.parse(d, DateTimeFormatter.BASIC_ISO_DATE)
    private fun entre(l: List<Pair<String, RendimientoDia>>, desde: String, hasta: String) = l.filter { it.first in desde..hasta }.sortedBy { it.first }

    /** Quien más atendió va primero. */
    fun rendimiento(l: List<Pair<String, RendimientoDia>>, desde: String, hasta: String, abonados: Int?, de: (RendimientoDia) -> Map<String, Rinde>): List<FilaRinde> {
        val m = LinkedHashMap<String, Rinde>()
        entre(l, desde, hasta).forEach { (_, r) -> de(r).forEach { (k, x) -> m[k] = m[k]?.let { it + x }?.copy(nombre = x.nombre) ?: x } }
        return m.map { (k, x) -> FilaRinde(k, x.nombre, x.n, x.lum, x.llegar.media, x.reparar.media, x.lumMin.media, abonados?.takeIf { it > 0 }?.let { x.am / 60 / it }) }
            .sortedWith(compareByDescending<FilaRinde> { it.casos + it.luminarias }.thenBy { it.nombre })
    }

    /**
     * Las líneas donde conviene podar. Alta: tres fallas por vegetación o más, o dos en los últimos 30 días.
     * Media: dos en el período. Baja: una.
     */
    fun descuaje(l: List<Pair<String, RendimientoDia>>, desde: String, hasta: String, abonados: Int?): List<Descuaje> {
        val m = LinkedHashMap<String, Pair<LineaDia, List<String>>>()
        entre(l, desde, hasta).forEach { (d, r) ->
            r.lineas.forEach { (k, x) ->
                val (y, dias) = m[k] ?: (LineaDia(x.circuito, x.seccion) to emptyList())
                m[k] = y.copy(n = y.n + x.n, flora = y.flora + x.flora, floraAm = y.floraAm + x.floraAm) to if (x.flora > 0) dias + d else dias
            }
        }
        return m.filterValues { it.first.flora > 0 }.map { (clave, v) ->
            val (x, dias) = v
            val tramo = ChronoUnit.DAYS.between(dia(dias.first()), dia(dias.last())).toInt()
            val recientes = dias.count { ChronoUnit.DAYS.between(dia(it), dia(hasta)) <= 30 }
            val prioridad = if (x.flora >= 3 || recientes >= 2) Prioridad.ALTA else if (x.flora == 2) Prioridad.MEDIA else Prioridad.BAJA
            val cada = if (x.flora > 1 && tramo > 0) (tramo.toDouble() / (x.flora - 1)).roundToInt().coerceAtLeast(1) else null
            Descuaje(clave, x.circuito, x.seccion, x.n, x.flora, dias, cada, dias.last(), abonados?.takeIf { it > 0 }?.let { x.floraAm / 60 / it }, prioridad, when (prioridad) {
                Prioridad.ALTA -> "Programar la poda ya: ${x.flora} fallas por vegetación${cada?.let { if (it == 1) ", una cada día" else ", una cada $it días" }.orEmpty()}."
                Prioridad.MEDIA -> "Incluir en el próximo plan de poda: ya se repitió."
                Prioridad.BAJA -> "Revisar la línea en la próxima visita."
            })
        }.sortedWith(compareBy<Descuaje> { it.prioridad }.thenByDescending { it.flora }.thenByDescending { it.dpir ?: 0.0 })
    }

    fun leer(v: Any?): RendimientoDia? {
        val r = v as? Map<*, *> ?: return null
        fun numero(x: Any?) = (x as? Number)?.toDouble() ?: 0.0
        fun entero(x: Any?) = (x as? Number)?.toInt() ?: 0
        fun tiempo(x: Any?) = (x as? Map<*, *>).orEmpty().let { Tiempo(entero(it["n"]), numero(it["min"])) }
        fun <T> cada(x: Any?, armar: (Map<*, *>) -> T) = (x as? Map<*, *>).orEmpty().entries.mapNotNull { (k, y) -> (y as? Map<*, *>)?.let { "$k" to armar(it) } }.toMap()
        fun rinde(x: Map<*, *>) = Rinde(x["nombre"]?.toString().orEmpty(), entero(x["n"]), numero(x["am"]), entero(x["lum"]), tiempo(x["llegar"]), tiempo(x["reparar"]), tiempo(x["lumMin"]))
        return RendimientoDia(cada(r["personas"], ::rinde), cada(r["cuadrillas"], ::rinde), cada(r["lineas"]) { LineaDia(it["c"]?.toString().orEmpty(), it["s"]?.toString().orEmpty(), entero(it["n"]), entero(it["flora"]), numero(it["floraAm"])) })
    }
}
