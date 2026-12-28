package com.Arasoftsolutions.tecniapp_ice.vehiculo

import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/*
 * Reglas del vehículo, sin dependencias de Android.
 *
 * El servicio que sigue vence por uso o por fecha, lo que llegue primero. La fecha en que se
 * alcanzará el kilometraje se estima con el ritmo real, que sale de las lecturas ya anotadas al
 * cerrar averías: nadie tiene que llenar un registro diario.
 *
 * La web aplica estas mismas reglas en `src/logica/vehiculo.ts`: cambiar las dos a la vez.
 */

enum class Medida(val unidad: String, val aviso: Double, val salto: Double) {
    KILOMETROS("km", 500.0, 1_000.0),
    HORAS("h", 25.0, 100.0)
}

/** Intervalos de partida; al registrar un servicio se guardan los que indique la persona. */
enum class TipoServicio(val texto: String, val km: Double?, val horas: Double?, val meses: Int?) {
    ACEITE("Aceite", 5_000.0, 250.0, 6),
    FILTROS("Filtros", 10_000.0, 500.0, 12),
    FRENOS("Frenos", 20_000.0, 1_000.0, 12),
    LLANTAS("Llantas", 40_000.0, 2_000.0, 36),
    BATERIA("Batería", null, null, 24),
    GENERAL("Revisión general", 10_000.0, 500.0, 6),
    TECNICA("Revisión técnica", null, null, 12),
    OTRO("Otro", null, null, null);

    fun uso(medida: Medida): Double? = if (medida == Medida.KILOMETROS) km else horas

    companion object {
        private val tildes = Regex("\\p{Mn}+")

        /** Reconoce también los nombres que usaron versiones anteriores y la web. */
        fun de(nombre: String): TipoServicio {
            val n = tildes.replace(Normalizer.normalize(nombre.lowercase(), Normalizer.Form.NFD), "")
            return when {
                "aceite" in n -> ACEITE
                "filtro" in n -> FILTROS
                "freno" in n -> FRENOS
                "llanta" in n -> LLANTAS
                "bateria" in n -> BATERIA
                "tecnica" in n -> TECNICA
                "revision" in n || "general" in n -> GENERAL
                else -> OTRO
            }
        }
    }
}

/** [id] solo lo llevan las lecturas sueltas, que se pueden corregir. */
data class Lectura(val en: Long, val valor: Double, val por: String? = null, val id: String? = null)

data class Servicio(
    val id: String,
    val tipo: TipoServicio,
    val dia: LocalDate,
    val en: Long,
    val valor: Double? = null,
    val proximo: Double? = null,
    val proximaFecha: LocalDate? = null,
    val notas: String? = null,
    val por: String? = null
)

data class Dano(
    val id: String,
    val dia: LocalDate,
    val en: Long,
    val detalle: String,
    val detiene: Boolean,
    val por: String? = null,
    val resueltoEn: Long? = null,
    val solucion: String? = null
)

enum class Nivel { AL_DIA, PRONTO, VENCIDO }

data class Vencimiento(
    val servicio: Servicio,
    val nivel: Nivel,
    /** Kilómetros u horas que faltan; negativo si ya se pasó. */
    val restante: Double?,
    /** Día en que se cumple, por fecha fija o por el uso estimado. */
    val fecha: LocalDate?,
    val estimada: Boolean,
    /** Parte del intervalo ya consumida, de 0 a 1. */
    val avance: Float
)

object CalculoVehiculo {
    const val DIA = 86_400_000L
    private const val VENTANA_DIAS = 90
    private const val MINIMO_DIAS = 7
    private const val AVISO_DIAS = 14L

    /** De la última a la primera, sin las equivocadas: una mayor que las posteriores fue un error. */
    private fun utiles(lecturas: List<Lectura>): List<Lectura> {
        var tope = Double.MAX_VALUE
        return lecturas.sortedByDescending { it.en }.filter { l -> (l.valor <= tope).also { if (it) tope = l.valor } }
    }

    /** Lo recorrido en cada uno de los últimos [n] meses: de la última lectura del mes anterior a la última del mes. */
    fun usoPorMes(lecturas: List<Lectura>, ahora: Long, n: Int = 6): List<Pair<YearMonth, Double>> {
        val u = utiles(lecturas.filter { it.en <= ahora }).reversed()
        val actual = YearMonth.from(diaDe(ahora))
        return (n - 1 downTo 0).map { i ->
            val mes = actual.minusMonths(i.toLong())
            val del = u.filter { YearMonth.from(diaDe(it.en)) == mes }
            val antes = u.lastOrNull { YearMonth.from(diaDe(it.en)) < mes } ?: del.firstOrNull()
            mes to if (del.isEmpty() || antes == null) 0.0 else del.last().valor - antes.valor
        }.takeIf { l -> l.any { it.second > 0 } }.orEmpty()
    }

    /** Uso promedio por día en los últimos tres meses, o nulo si no hay una semana de datos. */
    fun ritmoDiario(lecturas: List<Lectura>, ahora: Long): Double? {
        val utiles = utiles(lecturas.filter { it.en in (ahora - VENTANA_DIAS * DIA)..ahora })
        if (utiles.size < 2) return null
        val dias = (utiles.first().en - utiles.last().en) / DIA.toDouble()
        return if (dias < MINIMO_DIAS) null else ((utiles.first().valor - utiles.last().valor) / dias).takeIf { it > 0 }
    }

    /** Del más urgente al menos urgente. De cada tipo solo cuenta el último servicio. */
    fun vencimientos(servicios: List<Servicio>, actual: Double, ritmo: Double?, medida: Medida, hoy: LocalDate): List<Vencimiento> =
        servicios.groupBy { it.tipo }.values.map { it.maxBy(Servicio::en) }
            .mapNotNull { vencimiento(it, actual, ritmo, medida, hoy) }
            .sortedWith(compareByDescending<Vencimiento> { it.nivel }.thenBy { it.fecha ?: LocalDate.MAX }.thenBy { it.restante ?: Double.MAX_VALUE })

    fun vencimiento(s: Servicio, actual: Double, ritmo: Double?, medida: Medida, hoy: LocalDate): Vencimiento? {
        val proximo = s.proximo?.takeIf { it > 0 && it > (s.valor ?: 0.0) }
        if (proximo == null && s.proximaFecha == null) return null
        val restante = proximo?.minus(actual)
        val porUso = restante?.let { r -> ritmo?.let { hoy.plusDays((r / it).coerceIn(-3650.0, 3650.0).toLong()) } }
        val estimada = porUso != null && (s.proximaFecha == null || porUso < s.proximaFecha)
        val fecha = if (estimada) porUso else s.proximaFecha
        val dias = fecha?.let { ChronoUnit.DAYS.between(hoy, it) }
        val nivel = when {
            restante != null && restante <= 0 -> Nivel.VENCIDO
            s.proximaFecha != null && s.proximaFecha < hoy -> Nivel.VENCIDO
            restante != null && restante <= medida.aviso -> Nivel.PRONTO
            dias != null && dias <= AVISO_DIAS -> Nivel.PRONTO
            else -> Nivel.AL_DIA
        }
        val avanceUso = proximo?.let { (actual - (s.valor ?: 0.0)) / (it - (s.valor ?: 0.0)) } ?: 0.0
        val avanceFecha = s.proximaFecha?.let {
            ChronoUnit.DAYS.between(s.dia, hoy) / ChronoUnit.DAYS.between(s.dia, it).coerceAtLeast(1).toDouble()
        } ?: 0.0
        return Vencimiento(s, nivel, restante, fecha, estimada, maxOf(avanceUso, avanceFecha).coerceIn(0.0, 1.0).toFloat())
    }

    enum class Revision { NORMAL, MENOR, SALTO }

    /** Detecta un dedazo antes de guardarlo. */
    fun revisar(nueva: Double, actual: Double, ultimaEn: Long?, ritmo: Double?, medida: Medida, ahora: Long): Revision {
        if (actual <= 0) return Revision.NORMAL
        if (nueva < actual) return Revision.MENOR
        val dias = ultimaEn?.let { ((ahora - it) / DIA.toDouble()).coerceAtLeast(1.0) } ?: 30.0
        val razonable = maxOf(medida.salto, (ritmo ?: (medida.salto / 5)) * dias * 4)
        return if (nueva - actual > razonable) Revision.SALTO else Revision.NORMAL
    }

    /**
     * Lectura vigente entre la publicada en la flota y la más reciente del historial. La última en el
     * tiempo manda, y así se puede corregir una equivocada. Sin fecha publicada (versiones anteriores)
     * gana la mayor.
     */
    fun vigente(publicada: Double, publicadaEn: Long?, historial: List<Lectura>): Double {
        val ultima = historial.maxByOrNull { it.en } ?: return publicada
        return when {
            publicadaEn == null -> maxOf(publicada, ultima.valor)
            ultima.en >= publicadaEn -> ultima.valor
            else -> publicada
        }
    }

    fun diaDe(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZONA_CR).toLocalDate()
}
