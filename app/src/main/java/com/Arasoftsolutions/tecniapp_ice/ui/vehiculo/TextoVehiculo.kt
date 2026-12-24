package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.ES_CR
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Medida
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Vencimiento
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private val conAnio = DateTimeFormatter.ofPattern("d MMM yyyy", ES_CR)
private val sinAnio = DateTimeFormatter.ofPattern("d 'de' MMMM", ES_CR)

internal fun LocalDate.conAnio(): String = format(conAnio).replace(".", "")
private fun LocalDate.cerca(): String = if (year == JornadaRepository.hoy().year) format(sinAnio) else conAnio()

internal fun Double.miles(): String = NumberFormat.getIntegerInstance(ES_CR).format(Math.round(this))
internal fun Double.conUnidad(m: Medida): String = "${miles()} ${m.unidad}"

/** Acepta separadores de miles: "84 200", "84.200" y "84,200" son la misma lectura. */
internal fun String.aLectura(): Double? = filter { it.isDigit() }.takeIf { it.length in 1..7 }?.toDouble()

internal fun haceDias(ms: Long): String = when (val d = ChronoUnit.DAYS.between(CalculoVehiculo.diaDe(ms), JornadaRepository.hoy())) {
    0L -> "hoy"
    1L -> "ayer"
    in 2..60 -> "hace $d días"
    else -> "el ${CalculoVehiculo.diaDe(ms).conAnio()}"
}

/** Cuánto falta, en lo que se cumple primero. */
internal fun Vencimiento.falta(c: Context, m: Medida): String {
    val r = restante
    val dias = servicio.proximaFecha?.let { ChronoUnit.DAYS.between(JornadaRepository.hoy(), it) }
    return when {
        r != null && r <= 0 -> c.getString(R.string.vehiculo_pasado, abs(r).conUnidad(m))
        dias != null && dias < 0 -> c.resources.getQuantityString(R.plurals.vehiculo_dias_vencido, abs(dias).toInt(), abs(dias).toInt())
        r != null && (estimada || dias == null) -> c.getString(R.string.vehiculo_faltan, r.conUnidad(m))
        dias == 0L -> c.getString(R.string.vehiculo_vence_hoy)
        dias != null -> c.resources.getQuantityString(R.plurals.vehiculo_dias_faltan, dias.toInt(), dias.toInt())
        else -> ""
    }
}

internal fun Vencimiento.cuando(c: Context, m: Medida): String = listOfNotNull(
    servicio.proximo?.let { c.getString(R.string.vehiculo_a_los, it.conUnidad(m)) },
    if (restante != null && restante <= 0) null else fecha?.let { c.getString(if (estimada) R.string.vehiculo_cerca_del else R.string.vehiculo_el, it.cerca()) }
).joinToString(", ").replaceFirstChar { it.titlecase(ES_CR) }
