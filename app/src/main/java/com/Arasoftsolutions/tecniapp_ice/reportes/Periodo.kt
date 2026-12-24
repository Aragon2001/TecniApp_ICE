package com.Arasoftsolutions.tecniapp_ice.reportes

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class TipoPeriodo { DIA, SEMANA, MES, ANIO, FECHAS }

/** Rango de un reporte. Nunca pasa de hoy: lo que falta de la semana o del mes no tiene datos. */
data class Periodo(val tipo: TipoPeriodo, val desde: LocalDate, private val cierre: LocalDate, val hoy: LocalDate) {
    val hasta: LocalDate get() = maxOf(desde, minOf(cierre, hoy))
    val hayPosterior: Boolean get() = cierre < hoy

    fun mover(n: Long): Periodo = when (tipo) {
        TipoPeriodo.DIA -> de(tipo, desde.plusDays(n), hoy)
        TipoPeriodo.SEMANA -> de(tipo, desde.plusWeeks(n), hoy)
        TipoPeriodo.MES -> de(tipo, desde.plusMonths(n), hoy)
        TipoPeriodo.ANIO -> de(tipo, desde.plusYears(n), hoy)
        TipoPeriodo.FECHAS -> {
            val dias = (ChronoUnit.DAYS.between(desde, cierre) + 1) * n
            copy(desde = desde.plusDays(dias), cierre = cierre.plusDays(dias))
        }
    }

    companion object {
        fun de(tipo: TipoPeriodo, dia: LocalDate, hoy: LocalDate): Periodo = when (tipo) {
            TipoPeriodo.SEMANA -> dia.with(DayOfWeek.MONDAY).let { Periodo(tipo, it, it.plusDays(6), hoy) }
            TipoPeriodo.MES -> dia.withDayOfMonth(1).let { Periodo(tipo, it, it.plusMonths(1).minusDays(1), hoy) }
            TipoPeriodo.ANIO -> dia.withDayOfYear(1).let { Periodo(tipo, it, it.plusYears(1).minusDays(1), hoy) }
            else -> Periodo(TipoPeriodo.DIA, dia, dia, hoy)
        }

        fun entre(a: LocalDate, b: LocalDate, hoy: LocalDate) = Periodo(TipoPeriodo.FECHAS, minOf(a, b), maxOf(a, b), hoy)
    }
}
