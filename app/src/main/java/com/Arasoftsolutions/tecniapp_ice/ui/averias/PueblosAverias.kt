package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.PueblosEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import java.text.Collator
import java.util.Locale

/** El estado que se muestra: lo que el ICE da por resuelto lo está, aunque aquí siga abierto. */
fun AveriaEntity.estadoEnMapa(): Estado = if (estadoClor.equals("RESUELTA", ignoreCase = true)) Estado.RESUELTA else Estado.fromLabel(estado)

data class PuebloAverias(val codigo: String, val nombre: String, val pendientes: Int = 0, val asignadas: Int = 0) {
    val abiertas get() = pendientes + asignadas
    val detalle: String get() = listOf(contar(pendientes, "pendiente"), contar(asignadas, "asignada")).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "Sin averías" }
    private fun contar(n: Int, uno: String) = if (n == 0) "" else "$n $uno${if (n == 1) "" else "s"}"
}

/** Averías abiertas por pueblo. Mismas reglas y textos que `logica/pueblos.ts` en la web: cambiar los dos. */
object PueblosAverias {
    /** Las que no traen localización: tienen su propio botón para que ninguna quede escondida. */
    const val SIN_PUEBLO = "sin"
    private val alfabeto: Collator get() = Collator.getInstance(Locale("es", "CR"))

    fun nombres(pueblos: List<PueblosEntity>): Map<String, String> = pueblos.filter { it.nombre.isNotBlank() }.associate { it.id.toString().padStart(4, '0') to it.nombre.trim() }
    fun nombre(codigo: String, nombres: Map<String, String>) = if (codigo == SIN_PUEBLO) "Sin localización" else nombres[codigo] ?: "Pueblo $codigo"
    fun codigoDe(a: AveriaEntity): String = a.puebloEfectivo().ifEmpty { SIN_PUEBLO }
    fun zonaDe(agencia: String?, zonas: Map<String, Zona>): Zona? = zonas[ReglasZona.etiqueta(agencia)]

    /** Los que esa zona atiende a esa hora. */
    fun delTurno(z: Zona?, ms: Long, turno: String = ""): List<String> = z?.let { it.pueblos.filterValues { t -> turno == "T" || t == "A" || t == turno.ifEmpty { ReglasZona.turnoDe(it, ms) } }.keys.toList() }.orEmpty()

    /** [PuebloAverias.asignadas] incluye las que están en atención. Primero donde hay más por atender; sin localización, al final. */
    fun porPueblo(averias: List<Pair<String, Estado>>, suyos: List<String>, nombres: Map<String, String>): List<PuebloAverias> {
        val m = LinkedHashMap<String, PuebloAverias>()
        fun de(c: String) = m.getOrPut(c) { PuebloAverias(c, nombre(c, nombres)) }
        suyos.forEach(::de)
        averias.forEach { (c, estado) ->
            when (estado) {
                Estado.PENDIENTE -> m[c] = de(c).let { it.copy(pendientes = it.pendientes + 1) }
                Estado.ASIGNADA, Estado.EN_ATENCION -> m[c] = de(c).let { it.copy(asignadas = it.asignadas + 1) }
                else -> Unit
            }
        }
        return m.values.sortedWith(compareBy<PuebloAverias> { it.codigo == SIN_PUEBLO }.thenByDescending { it.pendientes }.thenByDescending { it.asignadas }.thenBy(alfabeto) { it.nombre })
    }

    fun horario(z: Zona, codigo: String): String {
        val dia = horaTexto(z.diaDesde)
        val noche = horaTexto(z.nocheDesde)
        return when (z.pueblos[codigo]) { "D" -> "De día, de $dia a $noche"; "N" -> "De noche, de $noche a $dia"; else -> "Siempre" }
    }

    fun resumenDeAvisos(agencia: String, z: Zona?): String {
        val n = z?.pueblos?.size ?: 0
        return when {
            agencia.isBlank() -> "Tu perfil no tiene agencia: te avisamos de toda tu región."
            n > 0 -> "Te avisamos de ${if (n == 1) "el pueblo" else "los $n pueblos"} que atiende $agencia."
            else -> "Te avisamos de las averías que el ICE asigna a $agencia."
        }
    }

    fun suyos(z: Zona, nombres: Map<String, String>): List<Pair<String, String>> = z.pueblos.keys.map { it to nombre(it, nombres) }.sortedWith(compareBy(alfabeto) { it.second })
}
