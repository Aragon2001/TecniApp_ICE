package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.ui.mapa.RedMapa
import com.Arasoftsolutions.tecniapp_ice.jornada.HorasDeCaso
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import java.time.ZoneId

enum class CampoCaso { VEHICULO, INICIO, LLEGADA, RESTABLECIDO, FIN, KM_INICIO, KM_LLEGADA, KM_RESTABLECIDO, KM_FINAL, CAUSA, OBSERVACIONES, LOCALIZACION }
enum class Guardado { NADA, INICIAR, RESOLVER }

/** Lo escrito en el formulario, tal cual. */
data class FormularioCaso(
    val inicio: String = "", val llegada: String = "", val restablecido: String = "", val fin: String = "",
    val kmInicio: String = "", val kmLlegada: String = "", val kmRestablecido: String = "", val kmFinal: String = "",
    val vehiculo: String = "", val causa: String = "", val causaTipo: String = "", val observaciones: String = "", val localizacion: String = "",
    /** Cuándo se marcó la salida con «Ahora»: la hora es de ese día y no del que ya tenía el caso. */
    val diaSalida: Long? = null
)
data class HorasCaso(
    val inicio: Long? = null, val llegada: Long? = null, val restablecido: Long? = null, val fin: Long? = null,
    val kmInicio: Double? = null, val kmLlegada: Double? = null, val kmRestablecido: Double? = null, val kmFinal: Double? = null
)
sealed class Revision {
    data class Mal(val campo: CampoCaso, val mensaje: String) : Revision()
    data class Bien(val horas: HorasCaso) : Revision()
}

/** Qué falta para guardar una avería. Mismas reglas, orden y textos que `logica/atencion.ts` en la web: cambiar los dos. */
object ReglasDeCaso {
    const val FUERA_DE_ZONA = "Esta avería es de otra zona. Se atiende si tu jefatura te la asigna o abre un permiso de emergencia."
    private val HORA = Regex("^(\\d{1,2}):(\\d{2})$")
    private val KM = Regex("^\\d+(\\.\\d*)?$")

    /** De los pueblos que atiende su agencia, o con permiso de emergencia. La jefatura ve toda su región. */
    fun esDeSuZona(a: AveriaUI, agencia: String?, jefatura: Boolean): Boolean {
        val suya = ReglasZona.etiqueta(agencia)
        return suya.isEmpty() || jefatura || a.atienden.ifEmpty { listOf(a.agencia) }.map { ReglasZona.etiqueta(it) }.any { it.isEmpty() || suya in it || it in suya }
    }

    private fun minutos(t: String): Int? = HORA.find(t.trim())?.destructured?.let { (h, m) -> (h.toInt() * 60 + m.toInt()).takeIf { h.toInt() < 24 && m.toInt() < 60 } }
    private fun km(t: String): Double? = t.filterNot { it.isWhitespace() }.replace(',', '.').takeIf(KM::matches)?.toDouble()
    fun verKm(n: Double): String = if (n % 1.0 == 0.0) n.toLong().toString() else n.toString()

    /** El momento real de cada hora escrita; nulo si falta o no puede ser. */
    fun horas(d: FormularioCaso, previo: HorasCaso, ahora: Long = System.currentTimeMillis(), zona: ZoneId = ZONA_CR): HorasCaso {
        // Si la hora no cambió se conserva tal cual, con su día y sus segundos.
        fun igual(p: Long?, t: String, desde: Long = 0) = p?.takeIf { it > 0 && horaTexto(it.minutoDelDia()) == t.trim() && it >= desde }
        val salida = d.diaSalida ?: previo.inicio
        val inicio = minutos(d.inicio)?.let { igual(salida, d.inicio) ?: HorasDeCaso.inicio(it, salida, ahora, zona) }
        val desde = inicio ?: salida ?: ahora
        fun luego(t: String, p: Long?) = minutos(t)?.let { igual(p, t, desde) ?: HorasDeCaso.posterior(it, desde, ahora, zona) }
        return HorasCaso(inicio, luego(d.llegada, previo.llegada), luego(d.restablecido, previo.restablecido), luego(d.fin, previo.fin))
    }

    /** Se detiene en el primer problema. [previo]: lo que ya tenía el caso. */
    fun revisar(escrito: FormularioCaso, para: Guardado, anterior: HorasCaso, ultimoKm: Double?, ahora: Long = System.currentTimeMillis(), zona: ZoneId = ZONA_CR): Revision {
        // Al iniciar solo cuenta la salida: lo que quede de una atención anterior no se ve en pantalla.
        val nueva = para == Guardado.INICIAR
        val d = if (nueva) escrito.copy(llegada = "", restablecido = "", fin = "", kmLlegada = "", kmRestablecido = "", kmFinal = "") else escrito
        val previo = if (nueva) HorasCaso() else anterior
        val textos = listOf(CampoCaso.LLEGADA to d.llegada, CampoCaso.INICIO to d.inicio, CampoCaso.RESTABLECIDO to d.restablecido, CampoCaso.FIN to d.fin)
        textos.firstOrNull { (_, t) -> t.isNotBlank() && minutos(t) == null }?.let { return Revision.Mal(it.first, "Ingresa la hora en formato HH:mm.") }
        if (para != Guardado.NADA && d.inicio.isBlank()) return Revision.Mal(CampoCaso.INICIO, "Ingresa la hora de inicio.")
        val (inicio, llegada, vuelve, fin) = horas(d, previo, ahora, zona)
        val desde = inicio ?: d.diaSalida ?: previo.inicio ?: ahora
        fun despues(a: Long?, b: Long?) = a != null && b != null && a / 60_000 > b / 60_000
        // En el orden en que pasan las cosas.
        listOf(Triple(CampoCaso.LLEGADA, d.llegada, llegada), Triple(CampoCaso.RESTABLECIDO, d.restablecido, vuelve), Triple(CampoCaso.FIN, d.fin, fin.takeUnless { it == inicio }))
            .firstOrNull { it.second.isNotBlank() && it.third == null }?.let { (campo, t) -> return Revision.Mal(campo, HorasDeCaso.motivo(minutos(t)!!, desde, ahora, zona)) }
        if (despues(llegada, fin)) return Revision.Mal(CampoCaso.LLEGADA, "La llegada no puede ser después del fin del trabajo.")
        if (despues(vuelve, fin) || despues(llegada, vuelve)) return Revision.Mal(CampoCaso.RESTABLECIDO, "El servicio vuelve entre la llegada y el fin del trabajo.")
        if (para == Guardado.RESOLVER && d.fin.isBlank()) return Revision.Mal(CampoCaso.FIN, "Ingresa la hora de fin.")
        if (para == Guardado.RESOLVER && d.restablecido.isBlank()) return Revision.Mal(CampoCaso.RESTABLECIDO, "Ingresa la hora en que volvió el servicio.")

        val h = HorasCaso(inicio, llegada, vuelve, fin, km(d.kmInicio), km(d.kmLlegada), km(d.kmRestablecido), km(d.kmFinal))
        listOf(Triple(CampoCaso.KM_LLEGADA, d.kmLlegada, h.kmLlegada), Triple(CampoCaso.KM_INICIO, d.kmInicio, h.kmInicio), Triple(CampoCaso.KM_RESTABLECIDO, d.kmRestablecido, h.kmRestablecido), Triple(CampoCaso.KM_FINAL, d.kmFinal, h.kmFinal))
            .firstOrNull { it.second.isNotBlank() && it.third == null }?.let { return Revision.Mal(it.first, "Ingresa un kilometraje válido.") }
        if (h.kmInicio != null && h.kmFinal != null && h.kmFinal < h.kmInicio) return Revision.Mal(CampoCaso.KM_FINAL, "El kilometraje final no puede ser menor al inicial.")
        if (h.kmInicio != null && h.kmLlegada != null && h.kmLlegada < h.kmInicio) return Revision.Mal(CampoCaso.KM_LLEGADA, "El kilometraje de llegada no puede ser menor al inicial.")
        if (h.kmRestablecido != null && ((h.kmInicio != null && h.kmRestablecido < (h.kmLlegada ?: h.kmInicio)) || (h.kmFinal != null && h.kmRestablecido > h.kmFinal))) return Revision.Mal(CampoCaso.KM_RESTABLECIDO, "Va entre el kilometraje de llegada y el final.")
        // Solo al iniciar: después el vehículo sigue rodando y la última lectura siempre es mayor.
        if (para == Guardado.INICIAR && h.kmInicio != null && ultimoKm != null && h.kmInicio < ultimoKm) return Revision.Mal(CampoCaso.KM_INICIO, "El kilometraje inicial no puede ser menor al último registrado (último: ${verKm(ultimoKm)}).")
        if (para != Guardado.NADA && h.kmInicio == null) return Revision.Mal(CampoCaso.KM_INICIO, "Ingresa el kilometraje inicial.")
        if (para == Guardado.RESOLVER && h.kmFinal == null) return Revision.Mal(CampoCaso.KM_FINAL, "Ingresa el kilometraje final.")
        if (para != Guardado.NADA && d.vehiculo.isBlank()) return Revision.Mal(CampoCaso.VEHICULO, "Ingresa el vehículo utilizado.")
        if (para == Guardado.RESOLVER) {
            if (d.causa.isBlank() && d.causaTipo.isBlank()) return Revision.Mal(CampoCaso.CAUSA, "Elige la causa de la avería.")
            if (d.observaciones.isBlank()) return Revision.Mal(CampoCaso.OBSERVACIONES, "Ingresa las observaciones.")
            if (d.localizacion.isBlank()) return Revision.Mal(CampoCaso.LOCALIZACION, "La localización es requerida.")
            if (!d.localizacion.trim().matches(Regex("\\d{9,12}"))) return Revision.Mal(CampoCaso.LOCALIZACION, "La localización debe tener entre 9 y 12 dígitos.")
        }
        return Revision.Bien(h)
    }
}

/** Todos los datos del caso, por grupos: «Más datos» en la lista y la imagen que se comparte. Los mismos que `TarjetaAveria.tsx` en la web. */
object DatosDeCaso {
    fun resumen(a: AveriaUI, c: CatalogoTrabajo): String =
        listOf(a.causa, c.nombreDeCausa(a.causaTipo), a.causaClor, a.observacionesClor).firstOrNull { !it.isNullOrBlank() } ?: "Causa por verificar"

    fun grupos(a: AveriaUI, c: CatalogoTrabajo, restablecido: String, fecha: (Long) -> String): List<Pair<String, List<Pair<String, String>>>> {
        fun hora(n: Long?) = n?.takeIf { it > 0 }?.let { horaTexto(it.minutoDelDia()) }.orEmpty()
        fun km(n: Double?) = n?.let(ReglasDeCaso::verKm).orEmpty()
        return listOf(
            "Servicio" to listOf("Cliente" to a.cliente.orEmpty(), "Medidor" to a.numeroMedidor.orEmpty().ifBlank { a.red.m }, "NISE" to a.nise, "Clientes afectados" to a.clientes, "Localización" to Lugar.localizacion(a), "Dirección" to a.direccion.orEmpty()),
            "Red eléctrica" to listOf("Circuito" to a.circuito, "Sector de la red" to a.seccion, "Fase" to RedMapa.verFases(a.red.f), "Voltaje" to a.red.v.let { if (it.isBlank()) "" else "$it V" }),
            "Lo que dice el ICE" to listOf("Causa" to a.causaClor.orEmpty(), "Observaciones" to a.observacionesClor.orEmpty()),
            "Trabajo del técnico" to listOf("Causa" to a.causa.ifBlank { c.nombreDeCausa(a.causaTipo) }, "Observaciones" to a.observaciones) + a.danos.map { "Equipo" to c.resumen(it) },
            "Asignación" to listOf("Técnico" to a.tecnico.ifBlank { "Sin asignar" }, "Agencia" to a.agencia, "Región" to a.region, "Atendido por" to a.atendidoPor, "Vehículo" to a.vehiculo.orEmpty()),
            "Kilometraje" to listOf("Inicial" to km(a.kilometrajeInicio), "Llegada" to km(a.kilometrajeLlegada), "Restablecido" to km(a.kilometrajeRestablecido), "Final" to km(a.kilometrajeFinal)),
            "Fechas" to listOf("Evento" to fecha(a.fechaMillis), "Restablecido" to restablecido, "Inicio" to hora(a.horaAtencionInicio), "Llegada" to hora(a.horaLlegada), "Fin" to hora(a.horaAtencionFinal))
        ).map { (t, l) -> t to l.filter { it.second.isNotBlank() } }.filter { it.second.isNotEmpty() }
    }
}
