package com.Arasoftsolutions.tecniapp_ice.jornada

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId

/** Costa Rica no cambia de hora: el día laboral no depende de la zona configurada en el teléfono. */
val ZONA_CR: ZoneId = ZoneId.of("America/Costa_Rica")

fun Long.diaCr(): LocalDate = Instant.ofEpochMilli(this).atZone(ZONA_CR).toLocalDate()
fun Long.minutoDelDia(): Int = Instant.ofEpochMilli(this).atZone(ZONA_CR).toLocalTime().let { it.hour * 60 + it.minute }

/** Admite 1440 como la medianoche en que termina el día. */
fun LocalDate.aMillis(minuto: Int = 0): Long =
    plusDays((minuto / 1440).toLong())
        .atTime(LocalTime.of(minuto % 1440 / 60, minuto % 60))
        .atZone(ZONA_CR).toInstant().toEpochMilli()

fun horaTexto(minuto: Int): String = "%02d:%02d".format(java.util.Locale.ROOT, minuto / 60, minuto % 60)

fun duracionTexto(minutos: Int): String = when {
    minutos < 60 -> "$minutos min"
    minutos % 60 == 0 -> "${minutos / 60} h"
    else -> "${minutos / 60} h ${minutos % 60} min"
}

/** Reglas con que se clasifican las horas. Las fija la jefatura; estos son los valores de partida. */
data class ParametrosJornada(
    val entrada: Int = 7 * 60,
    val salida: Int = 17 * 60,
    val salidaViernes: Int = 15 * 60,
    val almuerzoInicio: Int = 12 * 60,
    val almuerzoMinutos: Int = 60,
    val diasLaborales: Set<DayOfWeek> = DayOfWeek.values().filter { it <= DayOfWeek.FRIDAY }.toSet(),
    /** Una avería no espera al almuerzo: lo trabajado en esa hora cuenta como extra. */
    val almuerzoEnAveriaEsExtra: Boolean = true,
    /** Tiempo extra diario por debajo del cual no se reconoce. */
    val extraMinimo: Int = 0,
    val feriadosNacionales: Boolean = true,
    val feriadosPropios: Set<LocalDate> = emptySet(),
    /** Planilla 01: minutos que se pagan como mínimo por cada salida fuera de la jornada (Estatuto de Personal, 23-4 y 10.5.4). */
    val garantiaSalida: Int = 120,
    /** Planilla 08: tope de minutos de traslado, tanto al ir al plantel como al volver. */
    val trasladoMaximo: Int = 30
) {
    val almuerzoFin: Int get() = (almuerzoInicio + almuerzoMinutos).coerceAtMost(1440)

    fun esLaboral(dia: LocalDate): Boolean = dia.dayOfWeek in diasLaborales && !esFeriado(dia)

    fun esFeriado(dia: LocalDate): Boolean =
        dia in feriadosPropios || (feriadosNacionales && Feriados.esNacional(dia))

    /** Los viernes se sale antes: lo que sigue ya es fuera de la jornada. */
    fun salidaDe(dia: LocalDate): Int = if (dia.dayOfWeek == DayOfWeek.FRIDAY) salidaViernes else salida

    /** De la entrada a la salida, con el almuerzo: 10 horas, y 8 los viernes. Cero si no se trabaja. */
    fun jornada(dia: LocalDate): Int = if (esLaboral(dia)) (salidaDe(dia) - entrada).coerceAtLeast(0) else 0

    fun texto(): String = "Jornada de ${horaTexto(entrada)} a ${horaTexto(salida)}" +
        (if (salidaViernes != salida && DayOfWeek.FRIDAY in diasLaborales) " (viernes, a ${horaTexto(salidaViernes)})" else "") + ", almuerzo de $almuerzoMinutos min."
}

/** Feriados del artículo 148 del Código de Trabajo de Costa Rica. */
object Feriados {
    private val fijos = setOf(
        MonthDay.of(1, 1), MonthDay.of(4, 11), MonthDay.of(5, 1), MonthDay.of(7, 25), MonthDay.of(8, 2),
        MonthDay.of(8, 15), MonthDay.of(8, 31), MonthDay.of(9, 15), MonthDay.of(12, 1), MonthDay.of(12, 25)
    )

    fun esNacional(dia: LocalDate): Boolean {
        if (MonthDay.from(dia) in fijos) return true
        val pascua = pascua(dia.year)
        return dia == pascua.minusDays(3) || dia == pascua.minusDays(2)
    }

    /** Algoritmo gregoriano anónimo. */
    fun pascua(anio: Int): LocalDate {
        val a = anio % 19
        val b = anio / 100
        val c = anio % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(anio, n / 31, n % 31 + 1)
    }
}

/** Planilla con que el ICE contrató a la persona. Cambia lo que se reconoce fuera de la jornada. */
enum class Contrato(val codigo: String) {
    P01("01"), P08("08");
    companion object { fun de(v: String?): Contrato? = v?.trim()?.padStart(2, '0').let { c -> values().firstOrNull { it.codigo == c } } }
}

data class Intervalo(
    val inicio: Long, val fin: Long, val esAveria: Boolean = false,
    val contrato: Contrato? = null, val trasladoAntes: Int = 0, val trasladoDespues: Int = 0
)

/** Minutos que se pagan además del tiempo efectivo. */
data class Reconocido(val inicio: Long, val minutos: Int, val por: Motivo) { enum class Motivo { GARANTIA, TRASLADO } }

/** Una parte trabajada fuera de la jornada: un renglón de la hoja de tiempo extraordinario. */
data class Extra(val indice: Int, val inicio: Long, val fin: Long, val minutos: Int, val por: List<Reconocido>)

enum class TipoJornada(val texto: String) { DIURNA("Diurna"), MIXTA("Mixta"), NOCTURNA("Nocturna") }

data class Horas(val ordinarias: Int = 0, val extras: Int = 0, val feriado: Int = 0) {
    val total: Int get() = ordinarias + extras + feriado
    val fueraDeJornada: Int get() = extras + feriado
    operator fun plus(o: Horas) = Horas(ordinarias + o.ordinarias, extras + o.extras, feriado + o.feriado)
}

object CalculoJornada {

    /**
     * Clasifica el tiempo trabajado. Lo que se solapa se cuenta una sola vez y un tramo que cruza la
     * medianoche se reparte entre los dos días, cada uno con sus propias reglas.
     */
    fun clasificar(intervalos: List<Intervalo>, p: ParametrosJornada): Horas =
        porDia(intervalos, p).values.fold(Horas()) { total, h -> total + h }

    /** Lo mismo, separado por día del calendario. */
    fun porDia(intervalos: List<Intervalo>, p: ParametrosJornada): Map<LocalDate, Horas> {
        // El tiempo en avería pesa más que otra labor en el mismo rato.
        val averias = unir(intervalos.filter { it.esAveria })
        val otras = restar(unir(intervalos.filter { !it.esAveria }), averias)
        val porDia = HashMap<LocalDate, Horas>()
        listOf(averias to true, otras to false).forEach { (lista, esAveria) ->
            lista.forEach { (inicio, fin) ->
                var dia = inicio.diaCr()
                while (dia.aMillis() < fin) {
                    val medianoche = dia.aMillis()
                    val desde = ((maxOf(inicio, medianoche) - medianoche) / MINUTO).toInt()
                    val hasta = ((minOf(fin, dia.aMillis(1440)) - medianoche) / MINUTO).toInt()
                    if (hasta > desde) {
                        porDia[dia] = (porDia[dia] ?: Horas()) + enUnDia(dia, desde, hasta, esAveria, p)
                    }
                    dia = dia.plusDays(1)
                }
            }
        }
        reconocidos(intervalos, p).forEach { r -> r.inicio.diaCr().let { porDia[it] = (porDia[it] ?: Horas()) + comoHoras(r, p) } }
        return porDia.mapValues { (_, h) -> if (h.extras < p.extraMinimo) h.copy(extras = 0) else h }
    }

    fun comoHoras(r: Reconocido, p: ParametrosJornada): Horas =
        if (p.esLaboral(r.inicio.diaCr())) Horas(extras = r.minutos) else Horas(feriado = r.minutos)

    private fun dias(a: Long, b: Long) = generateSequence(a.diaCr()) { it.plusDays(1) }.takeWhile { it.aMillis() < b }

    /**
     * Lo que se paga además del tiempo efectivo. Solo en salidas que no tocan la jornada: quien ya venía
     * trabajando desde antes de la salida cobra el tiempo efectivo.
     */
    fun reconocidos(l: List<Intervalo>, p: ParametrosJornada): List<Reconocido> =
        unir(l).filterNot { (a, b) -> dias(a, b + 1).any { d -> p.esLaboral(d) && a <= d.aMillis(p.salidaDe(d)) && b >= d.aMillis(p.entrada) } }.flatMap { (a, b) ->
            val suyos = l.filter { it.fin > it.inicio && it.inicio >= a && it.inicio < b }
            val falta = p.garantiaSalida - ((b - a) / MINUTO).toInt()
            val garantia = if (falta > 0 && suyos.any { it.esAveria && it.contrato == Contrato.P01 }) listOf(Reconocido(a, falta, Reconocido.Motivo.GARANTIA)) else emptyList()
            garantia + suyos.filter { it.contrato == Contrato.P08 }.mapNotNull { i ->
                val minutos = i.trasladoAntes.coerceIn(0, p.trasladoMaximo) + i.trasladoDespues.coerceIn(0, p.trasladoMaximo)
                Reconocido(i.inicio / MINUTO * MINUTO, minutos, Reconocido.Motivo.TRASLADO).takeIf { minutos > 0 }
            }
        }

    /** Lo trabajado fuera de la jornada, por tramos: lo que pide la hoja de tiempo extraordinario. */
    fun extrasDe(l: List<Intervalo>, p: ParametrosJornada): List<Extra> {
        val pendientes = reconocidos(l, p).toMutableList()
        val porDia = porDia(l, p)
        val contado = mutableListOf<Pair<Long, Long>>()
        return l.withIndex().filter { it.value.fin > it.value.inicio }.sortedBy { it.value.inicio }.flatMap { (indice, i) ->
            val yo = unir(listOf(i)).firstOrNull() ?: return@flatMap emptyList()
            val jornada = dias(yo.first, yo.second).filter { p.esLaboral(it) }.flatMap { d ->
                val salida = maxOf(p.salidaDe(d), p.entrada)
                val a = p.almuerzoInicio.coerceIn(p.entrada, salida)
                val b = (p.almuerzoInicio + p.almuerzoMinutos).coerceIn(p.entrada, salida)
                if (i.esAveria && p.almuerzoEnAveriaEsExtra) listOf(d.aMillis(p.entrada) to d.aMillis(a), d.aMillis(b) to d.aMillis(salida))
                else listOf(d.aMillis(p.entrada) to d.aMillis(salida))
            }.toList()
            val partes = restar(restar(listOf(yo), jornada), contado)
            contado += yo
            partes.mapIndexedNotNull { n, (inicio, fin) ->
                if (porDia[inicio.diaCr()]?.let { it.fueraDeJornada == 0 } == true) return@mapIndexedNotNull null
                val por = if (n > 0) emptyList() else pendientes.filter { it.inicio >= yo.first && it.inicio < yo.second }
                pendientes -= por.toSet()
                Extra(indice, inicio, fin, ((fin - inicio) / MINUTO).toInt() + por.sumOf { it.minutos }, por)
            }
        }
    }

    /** Diurna de 5:00 a 19:00. Con tres horas y media o más de noche, toda es nocturna (artículo 138 del Código de Trabajo). */
    fun tipoDeJornada(inicio: Long, fin: Long): TipoJornada {
        val noche = generateSequence(inicio.diaCr().minusDays(1)) { it.plusDays(1) }.takeWhile { it.aMillis() < fin }.sumOf { d ->
            ((minOf(fin, d.plusDays(1).aMillis(300)) - maxOf(inicio, d.aMillis(1140))).coerceAtLeast(0) / MINUTO).toInt()
        }
        return when {
            noche == 0 -> TipoJornada.DIURNA
            noche >= 210 || noche >= (fin - inicio) / MINUTO -> TipoJornada.NOCTURNA
            else -> TipoJornada.MIXTA
        }
    }

    private fun enUnDia(dia: LocalDate, desde: Int, hasta: Int, esAveria: Boolean, p: ParametrosJornada): Horas {
        val total = hasta - desde
        if (!p.esLaboral(dia)) return Horas(feriado = total)
        fun comun(a: Int, b: Int) = (minOf(hasta, b) - maxOf(desde, a)).coerceAtLeast(0)
        val salida = p.salidaDe(dia)
        val enJornada = comun(p.entrada, salida)
        val enAlmuerzo = comun(maxOf(p.almuerzoInicio, p.entrada), minOf(p.almuerzoFin, salida))
        val almuerzoTrabajado = if (esAveria && p.almuerzoEnAveriaEsExtra) enAlmuerzo else 0
        return Horas(ordinarias = enJornada - enAlmuerzo, extras = total - enJornada + almuerzoTrabajado)
    }

    /** Ratos de la jornada sin nada registrado, para que la planilla no quede con vacíos. */
    fun huecos(dia: LocalDate, intervalos: List<Intervalo>, p: ParametrosJornada, ahora: Long): List<Intervalo> {
        if (!p.esLaboral(dia)) return emptyList()
        val salida = p.salidaDe(dia)
        val limite = minOf(ahora, dia.aMillis(salida))
        val partes = listOf(
            Intervalo(dia.aMillis(p.entrada), dia.aMillis(maxOf(p.entrada, minOf(p.almuerzoInicio, salida)))),
            Intervalo(dia.aMillis(minOf(salida, maxOf(p.almuerzoFin, p.entrada))), dia.aMillis(salida))
        ).map { it.copy(fin = minOf(it.fin, limite)) }.filter { it.fin > it.inicio }
        return restar(partes.map { it.inicio to it.fin }, unir(intervalos))
            .filter { it.second - it.first >= HUECO_MINIMO * MINUTO }
            .map { Intervalo(it.first, it.second) }
    }

    /** Minutos que faltan para completar la jornada de ese día, haya terminado o no. Con algo pendiente la planilla no se envía. */
    fun porRegistrar(dia: LocalDate, intervalos: List<Intervalo>, p: ParametrosJornada): Int =
        huecos(dia, intervalos, p, Long.MAX_VALUE).sumOf { ((it.fin - it.inicio) / MINUTO).toInt() }

    private fun unir(lista: List<Intervalo>): List<Pair<Long, Long>> {
        val salida = mutableListOf<Pair<Long, Long>>()
        lista.map { it.inicio / MINUTO * MINUTO to it.fin / MINUTO * MINUTO }
            .filter { it.second > it.first }
            .sortedBy { it.first }
            .forEach { actual ->
                val ultimo = salida.lastOrNull()
                if (ultimo != null && actual.first <= ultimo.second) {
                    salida[salida.lastIndex] = ultimo.first to maxOf(ultimo.second, actual.second)
                } else {
                    salida += actual
                }
            }
        return salida
    }

    private fun restar(base: List<Pair<Long, Long>>, quitar: List<Pair<Long, Long>>): List<Pair<Long, Long>> =
        quitar.fold(base) { restante, (a, b) ->
            restante.flatMap { (i, f) ->
                if (b <= i || a >= f) listOf(i to f)
                else listOf(i to a, b to f).filter { it.second > it.first }
            }
        }

    const val MINUTO = 60_000L
    private const val HUECO_MINIMO = 10
}

/** Rotación de disponibilidad de una cuadrilla. [inicio] es el primer día de una guardia cualquiera. */
data class Guardia(
    val inicio: LocalDate,
    val cadaSemanas: Int = 3,
    val dias: Int = 7,
    val relevo: Int = 7 * 60,
    /** Quien dirige la cuadrilla: en el reporte de guardia sale como persona encargada. */
    val encargado: String? = null
) {
    private val ciclo: Long get() = maxOf(cadaSemanas, 1) * 7L

    fun periodo(ms: Long): Intervalo? = desde(ms).takeIf { ms >= it.inicio && ms < it.fin }

    fun enGuardia(ms: Long): Boolean = periodo(ms) != null

    /** La guardia en curso o, si no hay, la que sigue. */
    fun actualOSiguiente(ms: Long): Intervalo = periodo(ms) ?: desplazar(desde(ms), 1)

    fun desplazar(periodo: Intervalo, vueltas: Int): Intervalo {
        val dia = periodo.inicio.diaCr().plusDays(ciclo * vueltas)
        return Intervalo(dia.aMillis(relevo), dia.plusDays(duracion).aMillis(relevo))
    }

    private val duracion: Long get() = dias.toLong().coerceIn(1, ciclo)

    /** La última guardia que empezó antes de [ms]. */
    private fun desde(ms: Long): Intervalo {
        val transcurridos = (ms - inicio.aMillis(relevo)).floorDiv(DIA)
        val dia = inicio.plusDays(transcurridos.floorDiv(ciclo) * ciclo)
        return Intervalo(dia.aMillis(relevo), dia.plusDays(duracion).aMillis(relevo))
    }

    private companion object {
        const val DIA = 86_400_000L
    }
}

/**
 * Convierte las horas escritas en un caso (solo "HH:mm") en momentos reales. Cada una es la primera
 * vez que el reloj marca esa hora después de la anterior, así que una atención puede pasar de la
 * medianoche. Devuelve nulo donde la hora no encaja: aún no ha llegado o supera [MAXIMO_ATENCION].
 */
object HorasDeCaso {
    const val MAXIMO_ATENCION = 20 * 3_600_000L

    fun inicio(minuto: Int, previo: Long?, ahora: Long, zona: ZoneId): Long {
        // Al corregir un caso anterior la hora sigue siendo de aquel día, no de hoy. Una que aún no llega es de la noche anterior.
        val dia = Instant.ofEpochMilli(previo ?: ahora).atZone(zona).toLocalDate()
        val propuesto = enDia(dia, minuto, zona)
        return if (propuesto > ahora + TOLERANCIA) enDia(dia.minusDays(1), minuto, zona) else propuesto
    }

    fun posterior(minuto: Int, inicio: Long, ahora: Long, zona: ZoneId): Long? {
        return siguiente(minuto, inicio, zona).takeIf { it <= ahora + TOLERANCIA && it - inicio <= MAXIMO_ATENCION }
    }

    /** Por qué [posterior] no aceptó esa hora, o la aceptó sin que pasara tiempo. Mismos textos que `horasDeCaso` en la web. */
    fun motivo(minuto: Int, inicio: Long, ahora: Long, zona: ZoneId): String {
        val valor = siguiente(minuto, inicio, zona)
        val empezo = listOf(horaTexto(Instant.ofEpochMilli(inicio).atZone(zona).let { it.hour * 60 + it.minute }), nota(inicio, ahora, zona)).filter { it.isNotEmpty() }.joinToString(" ").replace("Del", "del")
        return when {
            valor == inicio -> "Es la misma hora del inicio. Debe pasar al menos un minuto."
            valor <= ahora + TOLERANCIA -> "Serían más de 20 horas desde el inicio ($empezo). Corrige la hora de inicio."
            Instant.ofEpochMilli(valor).atZone(zona).toLocalDate() == Instant.ofEpochMilli(inicio).atZone(zona).toLocalDate() -> "Esa hora aún no ha llegado."
            else -> "Es antes del inicio ($empezo)."
        }
    }

    /** El día de una hora que no es de hoy; vacío si es de hoy. */
    fun nota(momento: Long, ahora: Long, zona: ZoneId): String {
        val d = Instant.ofEpochMilli(momento).atZone(zona).toLocalDate()
        return if (d == Instant.ofEpochMilli(ahora).atZone(zona).toLocalDate()) "" else "Del %02d/%02d".format(java.util.Locale.ROOT, d.dayOfMonth, d.monthValue)
    }

    /** La primera vez que da esa hora desde [inicio]. Se compara por minuto: el inicio puede traer segundos. */
    private fun siguiente(minuto: Int, inicio: Long, zona: ZoneId): Long {
        val dia = Instant.ofEpochMilli(inicio).atZone(zona).toLocalDate()
        val mismo = enDia(dia, minuto, zona)
        return if (mismo / 60_000 >= inicio / 60_000) maxOf(mismo, inicio) else enDia(dia.plusDays(1), minuto, zona)
    }

    private fun enDia(dia: LocalDate, minuto: Int, zona: ZoneId): Long =
        dia.atTime(minuto / 60 % 24, minuto % 60).atZone(zona).toInstant().toEpochMilli()

    private const val TOLERANCIA = 5 * 60_000L
}
