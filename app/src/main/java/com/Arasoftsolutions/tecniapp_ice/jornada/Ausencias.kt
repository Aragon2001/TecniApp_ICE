package com.Arasoftsolutions.tecniapp_ice.jornada

import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.TrabajoLabor
import java.time.DayOfWeek
import java.time.LocalDate

/** Días de trabajo en que no quedó nada registrado y por qué. Mismas reglas que `logica/ausencias.ts` en la web: cambiar las dos. */
object Ausencias {
    private const val ACTIVIDAD = "Tiempo_No_Laborado"
    const val DIAS_QUE_REVISA = 14L

    data class Labor(val labor: String, val trabajo: String, val inicio: Long, val fin: Long)

    /** Los mismos motivos del Survey: quedan en la planilla como labor y así los ve la jefatura. */
    fun motivos(c: CatalogoLabores): List<Pair<String, String>> = c.actividadDe(ACTIVIDAD)?.subs.orEmpty().map { it.id to it.nombre }

    /** De lunes a viernes, sin feriados ni el día de hoy, del más viejo al más reciente. [creada]: cuándo se abrió la cuenta. */
    fun diasSinActividad(hoy: LocalDate, con: Set<LocalDate>, p: ParametrosJornada, creada: Long? = null): List<LocalDate> {
        val primero = creada?.diaCr()?.plusDays(1)
        return (DIAS_QUE_REVISA downTo 1L).map(hoy::minusDays).filter { deTrabajo(it, p) && it !in con && (primero == null || it >= primero) }
    }

    /** El último día de trabajo antes de [hoy]: el que se recuerda. */
    fun ultimoLaboral(hoy: LocalDate, p: ParametrosJornada): LocalDate? = (1L..DIAS_QUE_REVISA).map(hoy::minusDays).firstOrNull { deTrabajo(it, p) }

    /** La jornada de ese día con el motivo, sin el almuerzo. */
    fun laboresDe(dia: LocalDate, motivo: String, p: ParametrosJornada, c: CatalogoLabores): List<Labor> =
        CalculoJornada.huecos(dia, emptyList(), p, Long.MAX_VALUE).map { Labor(c.nombreDe(ACTIVIDAD, motivo), CatalogoLabores.escribir(TrabajoLabor(ACTIVIDAD, motivo)), it.inicio, it.fin) }

    private fun deTrabajo(d: LocalDate, p: ParametrosJornada) = d.dayOfWeek <= DayOfWeek.FRIDAY && p.esLaboral(d)
}
