package com.Arasoftsolutions.tecniapp_ice.formatos

import com.Arasoftsolutions.tecniapp_ice.ui.planillas.detalleCompleto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.Extra
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Reconocido
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/*
 * Los formatos oficiales del ICE, descritos una sola vez: de aquí salen el PDF y el Excel. La web tiene los
 * mismos en `logica/formato.ts`; un cambio va en los dos.
 */
enum class Estilo { TITULO, NOTA, CABEZA, ROTULO, DATO, CELDA, CENTRO, NUMERO, TOTAL, LIBRE }

/** [c]: columna. [n] y [f]: cuántas columnas y filas ocupa. [v]: texto o número. */
data class Celda(val c: Int, val v: Any, val e: Estilo, val n: Int = 1, val f: Int = 1)

class Formato(
    val hoja: String,
    /** Ancho relativo de cada columna. */
    val anchos: List<Int>,
    val filas: List<List<Celda>>,
    /** Filas que se repiten en cada página. */
    val cabeza: IntRange? = null,
    val vertical: Boolean = false
) {
    fun conNombre(nombre: String) = Formato(nombre, anchos, filas, cabeza, vertical)
}

data class PersonaDeHoras(val nombre: String, val cedula: String, val puesto: String, val centroGestor: String, val agencia: String, val contrato: Contrato?)
class FilaGuardia(val datos: PersonaDeHoras, val encargado: Boolean, val tramos: List<TramoEntity>)

/** Quién revisa (supervisión) y quién aprueba (coordinación) la hoja de horas extras. */
data class Firmas(val supervisor: String = "", val coordinador: String = "")

object Formatos {
    private val FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val ARANDA = Regex("^IM-\\d+-\\d{1,2}-(\\d{5,7})$", RegexOption.IGNORE_CASE)
    /** Cómo termina en SAP el número de cada agencia. No es la cifra del medio de Aranda, que siempre es 3. */
    private val EN_SAP = mapOf("LIMON" to "01", "SIQUIRRES" to "02", "GUAPILES" to "03", "TURRIALBA" to "04", "VALLE_LA_ESTRELLA" to "43", "BIBRI" to "45", "BATAN" to "46", "GUACIMO" to "48", "RIO_FRIO" to "49", "CARIARI" to "51", "JUAN_VINAS" to "52", "TICABAN" to "54", "TORTUGUERO" to "56")

    /** Número con que se nombra el caso en SAP: `IM-1501483-3-453822` de Guácimo es `453822-48`; sin saber la agencia, `453822`. */
    fun arandaCorto(n: String, agencia: String? = null): String =
        ARANDA.find(n.trim())?.let { m -> m.groupValues[1] + EN_SAP[ReglasZona.etiqueta(agencia)]?.let { "-$it" }.orEmpty() } ?: n.trim()

    fun fecha(d: LocalDate): String = d.format(FECHA)
    private fun horas(minutos: Int) = Math.round(minutos / 0.6) / 100.0
    private fun porque(x: Extra) = x.por.joinToString { if (it.por == Reconocido.Motivo.GARANTIA) "garantía por salida" else "${duracionTexto(it.minutos)} de traslado" }

    private fun terminados(l: List<TramoEntity>) = l.filter { it.fin != null }
    private fun extras(l: List<TramoEntity>, contrato: Contrato?, r: ParametrosJornada) = CalculoJornada.extrasDe(l.map { it.intervalo(0, contrato) }, r)

    class FilaDeHoras(val fecha: String, val desde: String, val hasta: String, val tipo: TipoJornada, val horas: Double, val detalle: String, val caso: String)

    /** Lo que va en la hoja de horas extras, sin importar el diseño, y el total. */
    fun datosDeHoras(tramos: List<TramoEntity>, contrato: Contrato?, r: ParametrosJornada): Pair<List<FilaDeHoras>, Double> {
        val l = terminados(tramos)
        val extras = extras(l, contrato, r)
        return extras.map { x ->
            val t = l[x.indice]
            val detalle = frases(t.labor, t.detalleCompleto, t.lugar)
            val extra = porque(x)
            val caso = listOfNotNull(
                t.referencia?.takeIf { t.tipo != TipoTramo.LABOR.name && it.isNotBlank() && it != t.lugar }?.let { "Caso ${arandaCorto(it)}" },
                t.ordenSap?.takeIf { it.isNotBlank() }?.let { "Orden $it" }
            ).joinToString(" ")
            FilaDeHoras(fecha(x.inicio.diaCr()), horaTexto(x.inicio.minutoDelDia()), horaTexto(x.fin.minutoDelDia()), CalculoJornada.tipoDeJornada(x.inicio, x.fin), horas(x.minutos), if (extra.isEmpty()) detalle else "$detalle ($extra)", caso)
        } to horas(extras.sumOf { it.minutos })
    }

    class DatosGuardia(val cedula: String, val nombre: String, val encargado: Boolean, val diurnas: Double, val nocturnas: Double)

    /** Horas extras diurnas y nocturnas de cada quien en la guardia. */
    fun datosDeGuardia(personas: List<FilaGuardia>, r: ParametrosJornada): List<DatosGuardia> = personas.map { p ->
        val (diurnas, otras) = extras(terminados(p.tramos), p.datos.contrato, r).partition { CalculoJornada.tipoDeJornada(it.inicio, it.fin) == TipoJornada.DIURNA }
        DatosGuardia(p.datos.cedula, p.datos.nombre, p.encargado, horas(diurnas.sumOf { it.minutos }), horas(otras.sumOf { it.minutos }))
    }

    /** Reporte individual quincenal de tiempo extraordinario. */
    fun horasExtras(p: PersonaDeHoras, desde: LocalDate, hasta: LocalDate, tramos: List<TramoEntity>, r: ParametrosJornada, hoy: LocalDate, firmas: Firmas = Firmas()): Formato {
        val (datos, total) = datosDeHoras(tramos, p.contrato, r)
        val filas = datos.map { x ->
            fun marca(n: TipoJornada) = if (x.tipo == n) "X" else ""
            listOf(
                Celda(0, x.fecha, Estilo.CENTRO), Celda(1, x.desde, Estilo.CENTRO), Celda(2, x.hasta, Estilo.CENTRO),
                Celda(3, marca(TipoJornada.DIURNA), Estilo.CENTRO), Celda(4, marca(TipoJornada.MIXTA), Estilo.CENTRO), Celda(5, marca(TipoJornada.NOCTURNA), Estilo.CENTRO),
                Celda(6, x.horas, Estilo.NUMERO), Celda(7, x.detalle, Estilo.CELDA, n = 2), Celda(9, x.caso, Estilo.CELDA)
            )
        }.toMutableList()
        while (filas.size < 8) filas += (0..6).map { Celda(it, "", Estilo.CENTRO) } + Celda(7, "", Estilo.CELDA, n = 2) + Celda(9, "", Estilo.CELDA)
        fun ancha(v: String, e: Estilo) = listOf(Celda(0, v, e, n = 10))
        fun firma(rotulo: String, nombre: String) = listOf(
            ancha(rotulo, Estilo.ROTULO),
            listOf(Celda(0, "Nombre", Estilo.ROTULO), Celda(1, nombre, Estilo.DATO, n = 5), Celda(6, "Firma", Estilo.ROTULO), Celda(7, "", Estilo.DATO, n = 3))
        )
        return Formato(
            "Horas extras", listOf(11, 8, 8, 8, 7, 9, 10, 26, 12, 18),
            listOf(
                ancha("INSTITUTO COSTARRICENSE DE ELECTRICIDAD", Estilo.TITULO),
                ancha("REPORTE INDIVIDUAL QUINCENAL DE TIEMPO EXTRAORDINARIO", Estilo.TITULO),
                ancha("Período laborado: del ${fecha(desde)} al ${fecha(hasta)}${p.contrato?.let { ". Planilla ${it.codigo}" }.orEmpty()}", Estilo.NOTA),
                listOf(
                    Celda(0, "Cédula", Estilo.ROTULO), Celda(1, p.cedula, Estilo.DATO, n = 2), Celda(3, "Nombre", Estilo.ROTULO, n = 2),
                    Celda(5, p.nombre, Estilo.DATO, n = 3), Celda(8, "Puesto", Estilo.ROTULO), Celda(9, p.puesto, Estilo.DATO)
                ),
                listOf(
                    Celda(0, "C.G.", Estilo.ROTULO), Celda(1, p.centroGestor, Estilo.DATO, n = 2), Celda(3, "Dependencia", Estilo.ROTULO, n = 2),
                    Celda(5, if (p.agencia.isBlank()) "" else "Mantenimiento ${p.agencia}", Estilo.DATO, n = 3), Celda(8, "Presentación", Estilo.ROTULO), Celda(9, fecha(hoy), Estilo.DATO)
                ),
                ancha("", Estilo.LIBRE),
                listOf(
                    Celda(0, "FECHA", Estilo.CABEZA, f = 2), Celda(1, "HORARIO", Estilo.CABEZA, n = 2), Celda(3, "TIPO DE JORNADA", Estilo.CABEZA, n = 3), Celda(6, "TOTAL DE HORAS", Estilo.CABEZA, f = 2),
                    Celda(7, "DESCRIPCIÓN DE LAS LABORES REALIZADAS", Estilo.CABEZA, n = 2, f = 2), Celda(9, "ENTREGABLE", Estilo.CABEZA, f = 2)
                ),
                listOf("DESDE", "HASTA", "Diurna", "Mixta", "Nocturna").mapIndexed { i, v -> Celda(i + 1, v, Estilo.CABEZA) }
            ) + filas + listOf(listOf(Celda(0, "TOTALES", Estilo.TOTAL, n = 6), Celda(6, total, Estilo.TOTAL), Celda(7, "", Estilo.TOTAL, n = 3))) +
                firma("Realizado por", p.nombre) + firma("Revisado por: jefatura inmediata", firmas.supervisor) +
                firma("Aprobado por jefatura: por el nivel 1 o por el responsable inmediato debajo de esta jefatura", firmas.coordinador) +
                listOf(
                    ancha("La responsabilidad del pago de tiempo extraordinario recae sobre la jefatura que lo autoriza.", Estilo.NOTA),
                    ancha("Observaciones:", Estilo.ROTULO)
                ),
            cabeza = 6..7
        )
    }

    /** Reporte semanal de guardias. La cuenta bancaria no se guarda en TecniApp: se llena a mano. */
    fun reporteGuardia(subregion: String, desde: LocalDate, hasta: LocalDate, personas: List<FilaGuardia>, r: ParametrosJornada): Formato {
        val filas = datosDeGuardia(personas, r).map { p ->
            listOf(
                Celda(0, p.cedula, Estilo.CENTRO), Celda(1, p.nombre, Estilo.CELDA), Celda(2, "", Estilo.CENTRO), Celda(3, "${fecha(desde)} al ${fecha(hasta)}", Estilo.CENTRO),
                Celda(4, if (p.encargado) "Encargado" else "Miembro", Estilo.CENTRO), Celda(5, p.diurnas, Estilo.NUMERO), Celda(6, p.nocturnas, Estilo.NUMERO)
            )
        }
        fun ancha(v: String, e: Estilo) = listOf(Celda(0, v, e, n = 7))
        return Formato(
            "Guardia", listOf(13, 32, 22, 26, 14, 10, 10),
            listOf(
                ancha("INSTITUTO COSTARRICENSE DE ELECTRICIDAD", Estilo.TITULO), ancha("REPORTE DE GUARDIAS. SUBREGIÓN ${subregion.uppercase()}", Estilo.TITULO), ancha("", Estilo.LIBRE),
                listOf("CÉDULA", "NOMBRE", "CUENTA", "PERÍODO", "ENCARGADO O MIEMBRO").mapIndexed { i, v -> Celda(i, v, Estilo.CABEZA, f = 2) } + Celda(5, "EXTRAS", Estilo.CABEZA, n = 2),
                listOf(Celda(5, "Diurnas", Estilo.CABEZA), Celda(6, "Nocturnas", Estilo.CABEZA))
            ) + filas + listOf(
                ancha("Observaciones: ", Estilo.ROTULO), ancha("", Estilo.LIBRE), ancha("", Estilo.LIBRE),
                listOf(Celda(0, "Firma", Estilo.ROTULO), Celda(1, "", Estilo.DATO, n = 2), Celda(3, "Jefe que autoriza", Estilo.ROTULO), Celda(4, "", Estilo.DATO, n = 3))
            ),
            cabeza = 3..4
        )
    }

    /** El reporte de guardia y la hoja de horas extras de quienes la atendieron, en un solo archivo. */
    fun deGuardia(subregion: String, desde: LocalDate, hasta: LocalDate, personas: List<FilaGuardia>, r: ParametrosJornada, hoy: LocalDate, firmas: Firmas = Firmas()): List<Formato> {
        val conHoras = personas.filter { it.tramos.isNotEmpty() }
        return listOf(reporteGuardia(subregion, desde, hasta, personas, r)) + conHoras.mapIndexed { i, p ->
            horasExtras(p.datos, desde, hasta, p.tramos, r, hoy, firmas).let { if (conHoras.size > 1) it.conNombre("Horas ${i + 1} ${p.datos.nombre}") else it }
        }
    }
}
