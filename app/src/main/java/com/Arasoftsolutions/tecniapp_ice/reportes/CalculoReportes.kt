package com.Arasoftsolutions.tecniapp_ice.reportes

import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * Reglas de los reportes. Las mismas están en la web (`src/logica/reportes.ts`): cambiar las dos.
 *
 *  - Un trabajo es de quien aparece en él como técnico y cuenta el día en que empezó, igual que en
 *    la planilla: así las horas de un reporte y las de la planilla siempre coinciden.
 *  - Está terminado cuando tiene hora final.
 *  - El material es del vehículo: sale de su inventario, sin importar quién lo anotó.
 *  - Lo pendiente es lo asignado en este momento; no depende del período.
 */

data class Material(val codigo: String, val nombre: String, val cantidad: Double)

data class Trabajo(
    val id: String,
    val tipo: TipoTramo,
    val titulo: String,
    val inicio: Long,
    val fin: Long?,
    val referencia: String? = null,
    val lugar: String? = null,
    val detalle: String? = null,
    val placa: String? = null,
    val tecnicos: String = "",
    val kmInicio: Double? = null,
    val kmFin: Double? = null,
    val materiales: List<Material> = emptyList(),
    val caso: Caso? = null,
    val sinHoraInicio: Boolean = false,
    val ordenSap: String? = null,
    /** Horas corregidas en la planilla: mandan sobre las del caso. */
    val editado: Boolean = false,
    val trasladoAntes: Int = 0,
    val trasladoDespues: Int = 0
) {
    val terminado: Boolean get() = fin != null
    val minutos: Int get() = fin?.let { ((it - inicio) / CalculoJornada.MINUTO).toInt().coerceAtLeast(0) } ?: 0
    val recorrido: Double? get() = if (kmInicio == null || kmFin == null) null else (kmFin - kmInicio).takeIf { it >= 0 && it <= Revision.RECORRIDO_MAXIMO }
}

/** Lo que solo tiene una avería. */
data class Caso(
    val reportada: Long,
    val salida: Long?,
    val llegada: Long?,
    val final: Long?,
    val estado: String,
    val causa: String,
    val agencia: String,
    val localizacion: String,
    val direccion: String,
    val cliente: String,
    val nise: String,
    val medidor: String,
    val clientes: Int?,
    val observaciones: String,
    val conTecnicos: Boolean,
    /** El número que se muestra; `referencia` es el que lleva al caso. */
    val numero: String? = null
)

data class Gasto(
    val material: Material, val origen: TipoTramo, val trabajoId: String,
    val referencia: String, val lugar: String, val cuando: Long
)

data class MaterialTotal(val codigo: String, val nombre: String, val cantidad: Double, val trabajos: Int, val existencia: Double?)

data class Conteo(val nombre: String, val cantidad: Int)

data class BarraHoras(val desde: LocalDate, val hasta: LocalDate, val horas: Horas)

data class Resumen(
    val horas: Horas,
    val barras: List<BarraHoras>,
    val terminados: Map<TipoTramo, Int>,
    val enCurso: Int,
    val minutosEnLlegar: Int?,
    val minutosPorAveria: Int?,
    val kilometros: Double,
    val clientes: Int,
    val causas: List<Conteo>,
    val repetidos: List<Conteo>
)

object CalculoReportes {

    fun resumen(trabajos: List<Trabajo>, p: ParametrosJornada, desde: LocalDate, hasta: LocalDate, ahora: Long, contrato: Contrato? = null): Resumen {
        val porDia = CalculoJornada.porDia(trabajos.map { it.intervalo(ahora, contrato) }, p)
        val terminados = trabajos.filter { it.terminado }
        val averias = terminados.filter { it.tipo == TipoTramo.AVERIA }
        return Resumen(
            horas = porDia.values.fold(Horas()) { t, h -> t + h },
            barras = barras(porDia, desde, hasta),
            terminados = terminados.groupingBy { it.tipo }.eachCount(),
            enCurso = trabajos.size - terminados.size,
            minutosEnLlegar = averias.mapNotNull { a ->
                a.caso?.llegada?.let { (it - a.inicio) / CalculoJornada.MINUTO }?.takeIf { it in 0..Revision.DURACION_MAXIMA }
            }.promedio(),
            minutosPorAveria = averias.map { it.minutos.toLong() }.filter { it in 1..Revision.DURACION_MAXIMA }.promedio(),
            kilometros = terminados.sumOf { it.recorrido ?: 0.0 },
            clientes = averias.sumOf { it.caso?.clientes ?: 0 },
            causas = averias.map { causa(it.caso?.causa) }.contar(),
            repetidos = averias.mapNotNull { it.caso?.localizacion?.takeIf(String::isNotBlank) }.contar().filter { it.cantidad > 1 }
        )
    }

    /** Un trabajo sin terminar suma hasta ahora, salvo que lleve más de un día abierto. */
    private fun Trabajo.intervalo(ahora: Long, contrato: Contrato?) = Intervalo(
        inicio, fin ?: ahora.takeIf { it - inicio in 0..86_400_000L } ?: inicio,
        tipo == TipoTramo.AVERIA || tipo == TipoTramo.COLABORACION, contrato, trasladoAntes, trasladoDespues
    )

    fun causa(texto: String?): String =
        texto?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("Pendiente de verificar", ignoreCase = true) } ?: SIN_CAUSA

    /** Por día hasta dos semanas, por semana hasta tres meses y después por mes. */
    private fun barras(porDia: Map<LocalDate, Horas>, desde: LocalDate, hasta: LocalDate): List<BarraHoras> {
        val dias = ChronoUnit.DAYS.between(desde, hasta) + 1
        fun grupo(d: LocalDate): LocalDate = when {
            dias <= 14 -> d
            dias <= 92 -> maxOf(d.with(DayOfWeek.MONDAY), desde)
            else -> maxOf(d.withDayOfMonth(1), desde)
        }
        val salida = LinkedHashMap<LocalDate, BarraHoras>()
        var d = desde
        while (d <= hasta) {
            val g = grupo(d)
            val previa = salida[g] ?: BarraHoras(g, d, Horas())
            salida[g] = previa.copy(hasta = d, horas = previa.horas + (porDia[d] ?: Horas()))
            d = d.plusDays(1)
        }
        // Lo que pasó de la medianoche del último día sigue siendo de ese trabajo.
        val sobrante = porDia.filterKeys { it > hasta }.values.fold(Horas()) { t, h -> t + h }
        return salida.values.toMutableList().apply { if (sobrante.total > 0) this[lastIndex] = last().copy(horas = last().horas + sobrante) }
    }

    fun materiales(gastos: List<Gasto>, existencias: Map<String, Double>): List<MaterialTotal> =
        gastos.groupBy { it.material.codigo.ifBlank { it.material.nombre.lowercase() } }.values.map { g ->
            val m = g.first().material
            MaterialTotal(
                m.codigo, g.firstNotNullOfOrNull { it.material.nombre.takeIf(String::isNotBlank) } ?: m.codigo,
                g.sumOf { it.material.cantidad }, g.distinctBy { it.trabajoId }.size, existencias[m.codigo]
            )
        }.sortedWith(compareByDescending<MaterialTotal> { it.trabajos }.thenBy { it.nombre })

    private fun List<Long>.promedio(): Int? = if (isEmpty()) null else average().toInt()

    private fun List<String>.contar(): List<Conteo> =
        groupBy { it.lowercase() }.values.map { Conteo(it.first(), it.size) }
            .sortedWith(compareByDescending<Conteo> { it.cantidad }.thenBy { it.nombre })

    const val SIN_CAUSA = "Sin causa anotada"
}

/** Qué está incompleto o no cuadra en un trabajo. */
data class Reparo(val trabajo: Trabajo, val motivos: List<String>)

object Revision {
    const val RECORRIDO_MAXIMO = 400.0
    /** En minutos. */
    const val DURACION_MAXIMA = 16 * 60L
    private const val OLVIDADO = 12 * 3_600_000L

    fun revisar(trabajos: List<Trabajo>, ahora: Long): List<Reparo> {
        val cruces = cruces(trabajos)
        val lecturas = saltosDeLectura(trabajos)
        return trabajos.mapNotNull { t ->
            val motivos = propios(t, ahora) + listOfNotNull(lecturas[t.id], cruces[t.id])
            if (motivos.isEmpty()) null else Reparo(t, motivos)
        }.sortedByDescending { it.trabajo.inicio }
    }

    private fun propios(t: Trabajo, ahora: Long): List<String> = buildList {
        val fin = t.fin
        // Lo que se está atendiendo todavía no se puede exigir completo.
        if (fin == null) {
            if (ahora - t.inicio > OLVIDADO) add("Falta la hora final")
            return@buildList
        }
        when {
            t.sinHoraInicio -> add("Falta la hora de inicio")
            fin < t.inicio -> add("Termina antes de empezar")
            fin == t.inicio -> add("Empieza y termina a la misma hora")
            t.minutos > DURACION_MAXIMA -> add("Duró ${t.minutos / 60} horas: revisa el inicio y el final")
        }
        val caso = t.caso
        if (caso != null) {
            if (caso.reportada > 0 && t.inicio.diaCr() < caso.reportada.diaCr()) add("La atención empieza antes del día del reporte")
            if (caso.llegada == null) add("Falta la hora de llegada")
            else if (caso.salida != null && caso.final != null && caso.llegada !in caso.salida..caso.final) add("La llegada queda fuera de la atención")
            if (CalculoReportes.causa(caso.causa) == CalculoReportes.SIN_CAUSA) add("Falta la causa")
            else if (caso.causa.trim().length < 4) add("La causa «${caso.causa.trim()}» no dice qué pasó")
            if (caso.localizacion.isBlank()) add("Falta la localización")
            if (!caso.conTecnicos) add("Falta indicar quiénes atendieron")
        }
        if (caso != null || t.tipo == TipoTramo.COLABORACION) {
            val (a, b) = t.kmInicio to t.kmFin
            when {
                a == null || b == null -> add("Falta el kilometraje")
                b < a -> add("El kilometraje final es menor que el inicial")
                b - a > RECORRIDO_MAXIMO -> add("Son ${(b - a).toInt()} km en un solo trabajo: revisa las lecturas")
            }
        }
        if (t.tipo == TipoTramo.PROGRAMACION && t.detalle.isNullOrBlank()) add("Falta describir el trabajo hecho")
    }

    private fun cruces(trabajos: List<Trabajo>): Map<String, String> {
        val salida = HashMap<String, String>()
        val cerrados = trabajos.filter { it.fin != null && it.fin > it.inicio }.sortedBy { it.inicio }
        cerrados.forEachIndexed { i, a ->
            for (j in i + 1 until cerrados.size) {
                val b = cerrados[j]
                if (b.inicio >= a.fin!!) break
                // Se señala el segundo: es el que empezó sin haber terminado el anterior.
                salida.putIfAbsent(b.id, "Se cruza con ${a.titulo.replaceFirstChar { it.lowercase() }}")
            }
        }
        return salida
    }

    /** El odómetro no retrocede: un caso no puede empezar con menos kilómetros que el anterior. */
    private fun saltosDeLectura(trabajos: List<Trabajo>): Map<String, String> {
        val salida = HashMap<String, String>()
        trabajos.filter { it.kmInicio != null && it.kmFin != null && it.kmFin >= it.kmInicio && !it.placa.isNullOrBlank() }
            .groupBy { it.placa }.values.forEach { delVehiculo ->
                delVehiculo.sortedBy { it.inicio }.zipWithNext { a, b ->
                    val falta = a.kmFin!! - b.kmInicio!!
                    if (falta >= 1) salida[b.id] = "Empieza con ${falta.toInt()} km menos que el trabajo anterior"
                }
            }
        return salida
    }
}
