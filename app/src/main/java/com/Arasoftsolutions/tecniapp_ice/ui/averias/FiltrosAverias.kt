package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class OrdenAverias(val texto: String) { RECIENTES("Más recientes"), ANTIGUAS("Más antiguas"), CLIENTES("Más clientes afectados"), LUGAR("Por localización") }
enum class SoloAverias(val texto: String) { UNIDAS("Unidas a otra avería"), PRIORITARIO("Servicio prioritario"), GENERA("Cliente que genera electricidad"), MANUAL("Registradas por técnicos"), SIN_LUGAR("Sin localización") }

/** [quien]: "mias" o "sin" asignar. [turno] vacío: los pueblos de esta hora; D, N o T (todos los de la agencia). */
data class Filtros(
    val pueblo: String = "", val desde: LocalDate? = null, val hasta: LocalDate? = null, val horaInicio: Int? = null, val horaFin: Int? = null,
    val turno: String = "", val orden: OrdenAverias = OrdenAverias.RECIENTES, val quien: String = "", val tipo: String = "", val circuito: String = "", val solo: Set<SoloAverias> = emptySet()
)

/** Filtros de la lista de averías: los mismos que `logica/filtros.ts` en la web. */
object FiltrosAverias {
    val TURNOS = listOf("" to "Ahora", "D" to "De día", "N" to "De noche", "T" to "Todos")
    val QUIEN = listOf("mias" to "Mías y de mi cuadrilla", "sin" to "Sin asignar")
    val TIPO = listOf("CLIENTE" to "Un cliente", "SECTOR" to "Un sector")
    private const val MINUTO = 60_000L

    /** Si la agencia la atiende en ese turno. Sin pueblo conocido, manda la agencia que puso el ICE. */
    fun delTurno(pueblo: String, turno: String, zona: Zona?, laAtiende: () -> Boolean): Boolean {
        val t = zona?.pueblos?.get(pueblo)
        return if (turno.isNotEmpty() && t != null) turno == "T" || t == "A" || t == turno
        else (turno.isEmpty() || pueblo.isEmpty() || zona?.pueblos.isNullOrEmpty()) && laAtiende()
    }

    private fun es(s: SoloAverias, a: AveriaEntity) = when (s) {
        SoloAverias.UNIDAS -> !a.vinculadaA.isNullOrBlank()
        SoloAverias.PRIORITARIO -> FichaServicio.red(a.redJson).p
        SoloAverias.GENERA -> FichaServicio.red(a.redJson).g
        SoloAverias.MANUAL -> !a.registradaPorUid.isNullOrBlank()
        SoloAverias.SIN_LUGAR -> a.localizacionEfectiva().isBlank()
    }

    fun pasa(a: AveriaEntity, f: Filtros, uid: String, placa: String): Boolean {
        if (f.tipo.isNotEmpty() && a.afectacion().name != f.tipo) return false
        if (f.circuito.isNotEmpty() && a.deRed("c") != f.circuito) return false
        val suya = (uid.isNotEmpty() && (a.tecnicoAsignadoUid == uid || a.atendidoPorUid == uid)) || VehiculoPlacaUtils.mismaPlaca(a.vehiculoAsignado, placa)
        if (f.quien == "mias" && !suya) return false
        if (f.quien == "sin" && listOf(a.tecnicoAsignadoUid, a.tecnicoAsignadoNombre, a.vehiculoAsignado).any { !it.isNullOrBlank() }) return false
        if (f.solo.any { !es(it, a) }) return false
        if (f.pueblo.isNotEmpty() && PueblosAverias.codigoDe(a) != f.pueblo) return false
        return enFecha(a.fechaInicioMillis, f)
    }

    /** Con las dos horas se filtra por hora del día; con una sola, esa recorta el inicio o el final del rango de fechas. */
    private fun enFecha(inicio: Long, f: Filtros): Boolean {
        val hi = f.horaInicio
        val hf = f.horaFin
        val ambas = hi != null && hf != null
        if (f.desde == null && !ambas) return true
        if (inicio <= 0) return false
        fun ms(d: LocalDate) = d.atStartOfDay(ZONA_CR).toInstant().toEpochMilli()
        if (f.desde != null) {
            val ultimo = f.hasta ?: f.desde
            if (inicio < ms(f.desde) + (hi ?: 0) * MINUTO) return false
            if (inicio >= if (hf != null) ms(ultimo) + hf * MINUTO + 1000 else ms(ultimo.plusDays(1))) return false
        }
        return !ambas || inicio.minutoDelDia() in hi!!..hf!!
    }

    fun contiene(a: AveriaEntity, busca: String, pueblos: Map<String, String>): Boolean {
        val q = normalizeAveriaText(busca)
        return q.isEmpty() || listOf(
            a.caseId, a.numero, a.direccion, a.localizacionEfectiva(), a.nise, a.tecnicoAsignadoNombre, a.atendidoPorNombre, a.vehiculoAsignado, a.cliente, a.numeroMedidor, a.nombreAgencia ?: a.agencia,
            a.causa, a.observaciones, a.causaClor, a.deRed("c"), a.deRed("s"), a.deRed("m"), a.deRed("d"), pueblos[a.puebloEfectivo()]
        ).any { q in normalizeAveriaText(it) }
    }

    fun orden(o: OrdenAverias): Comparator<AveriaEntity> {
        val recientes = compareByDescending<AveriaEntity> { it.fechaInicioMillis }.thenByDescending { it.lastUpdated }
        return when (o) {
            OrdenAverias.RECIENTES -> recientes
            OrdenAverias.ANTIGUAS -> compareBy({ it.fechaInicioMillis }, { it.caseId })
            OrdenAverias.CLIENTES -> compareByDescending<AveriaEntity> { it.clientesAfectados?.trim()?.toIntOrNull() ?: 0 }.then(recientes)
            OrdenAverias.LUGAR -> compareBy<AveriaEntity> { it.localizacionEfectiva().ifEmpty { "~" } }.then(recientes)
        }
    }

    private val DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    fun fechas(f: Filtros): String = f.desde?.let { "${it.format(DIA)} → ${(f.hasta ?: it).format(DIA)}" }.orEmpty()

    /** La agencia solo se dice cuando no es la propia: lo de cada día son sus pueblos. */
    fun resumen(f: Filtros, region: String, propia: String, agencia: String, pueblo: String): List<String> = (
        listOf(fechas(f), if (f.pueblo.isEmpty()) "" else pueblo, if (normalizeAveriaText(agencia) == normalizeAveriaText(propia)) "" else agencia,
            if (f.turno.isEmpty()) "" else "Pueblos: ${TURNOS.first { it.first == f.turno }.second.lowercase()}", when (f.quien) { "mias" -> "Mías"; "sin" -> "Sin asignar"; else -> "" },
            TIPO.firstOrNull { it.first == f.tipo }?.second.orEmpty(), if (f.circuito.isEmpty()) "" else "Circuito ${f.circuito}") + f.solo.sorted().map { it.texto } +
            listOf(if (f.orden == OrdenAverias.RECIENTES) "" else f.orden.texto, region)
        ).filter { it.isNotBlank() }
}
