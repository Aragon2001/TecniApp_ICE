package com.Arasoftsolutions.tecniapp_ice.reportes

import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TipoInforme(val titulo: String, val contenido: String) {
    COMPLETO("Informe del período", "Resumen, trabajos, causas y materiales"),
    AVERIAS("Averías atendidas", "Horas, llegada, causa, kilómetros y materiales de cada caso"),
    OTROS("Luminarias, órdenes y labores", "Todo lo que no es avería"),
    HORAS("Planilla de horas", "Ordinarias, extras y feriados, con espacio de firmas"),
    MATERIALES("Descargo de materiales", "Total por código y en qué se usó, con espacio de firmas"),
    RECORRIDOS("Recorridos del vehículo", "Lectura inicial y final de cada salida"),
    CORREGIR("Datos por corregir", "Lo que falta o no cuadra en cada trabajo")
}

/** Un documento listo para escribirse en PDF o en Excel. */
class Informe(
    val titulo: String, val periodo: String, val persona: List<Pair<String, String>>,
    val cifras: List<Pair<String, String>>, val tablas: List<Tabla>, val firmas: List<String> = emptyList()
) {
    val nombreArchivo: String
        get() = Documentos.nombre(titulo, persona.firstOrNull()?.second, periodo.replace('/', '-'))
}

/** [ancho] reparte la hoja del PDF; con cero la columna solo sale en Excel. */
class Columna(val titulo: String, val ancho: Float, val numero: Boolean = false)

class Tabla(val titulo: String, val columnas: List<Columna>, val filas: List<List<Any?>>)

object Informes {
    private val cantidades = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.ROOT).apply { groupingSeparator = ' ' })
    private val fecha = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    fun cantidad(n: Double): String = cantidades.format(n)
    private fun dia(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZONA_CR).format(fecha)
    private fun hora(ms: Long?): String? = ms?.let { horaTexto(it.minutoDelDia()) }

    fun periodo(desde: LocalDate, hasta: LocalDate): String =
        if (desde == hasta) desde.format(fecha) else "${desde.format(fecha)} al ${hasta.format(fecha)}"

    fun armar(tipo: TipoInforme, r: Reporte): Informe {
        val averias = r.trabajos.filter { it.tipo == TipoTramo.AVERIA }
        return Informe(
            tipo.titulo, periodo(r.desde, r.hasta),
            listOf("Nombre" to r.yo.nombre, "Cédula" to r.yo.cedula, "Vehículo" to r.yo.placa, "Agencia" to r.yo.agencia),
            cifras = when (tipo) {
                TipoInforme.COMPLETO -> cifras(r)
                TipoInforme.AVERIAS -> cifrasDeAverias(r.resumen, averias.count { it.terminado })
                TipoInforme.MATERIALES -> listOf("Materiales distintos" to "${r.materiales.size}", "Trabajos con material" to "${r.gastos.distinctBy { it.trabajoId }.size}")
                TipoInforme.RECORRIDOS -> listOf("Kilómetros" to cantidad(r.resumen.kilometros))
                TipoInforme.CORREGIR -> listOf("Trabajos por corregir" to "${r.reparos.size} de ${r.trabajos.size}")
                else -> emptyList()
            },
            tablas = when (tipo) {
                TipoInforme.COMPLETO -> listOf(trabajos("Trabajos", r.trabajos), causas(r), materiales(r), reparos(r))
                TipoInforme.AVERIAS -> listOf(averias(averias), causas(r))
                TipoInforme.OTROS -> listOf(trabajos("Trabajos", r.trabajos.filter { it.tipo != TipoTramo.AVERIA }))
                TipoInforme.HORAS -> emptyList()
                TipoInforme.MATERIALES -> listOf(materiales(r), gastos(r))
                TipoInforme.RECORRIDOS -> listOf(recorridos(r))
                TipoInforme.CORREGIR -> listOf(reparos(r))
            }.filterIndexed { i, t -> i == 0 || t.filas.isNotEmpty() },
            firmas = if (tipo == TipoInforme.MATERIALES) listOf("Entrega: ${r.yo.nombre}", "Recibe") else emptyList()
        )
    }

    private fun cifras(r: Reporte): List<Pair<String, String>> {
        val s = r.resumen
        return listOf(
            "Horas trabajadas" to duracionTexto(s.horas.total), "Extras" to duracionTexto(s.horas.extras),
            "Feriado o descanso" to duracionTexto(s.horas.feriado), "Trabajos terminados" to "${s.terminados.values.sum()}"
        ) + cifrasDeAverias(s, s.terminados[TipoTramo.AVERIA] ?: 0)
    }

    private fun cifrasDeAverias(s: Resumen, cuantas: Int) = listOfNotNull(
        "Averías" to "$cuantas",
        s.minutosEnLlegar?.let { "Promedio en llegar" to duracionTexto(it) },
        s.minutosPorAveria?.let { "Promedio por avería" to duracionTexto(it) },
        ("Clientes afectados" to cantidad(s.clientes.toDouble())).takeIf { s.clientes > 0 },
        ("Kilómetros" to cantidad(s.kilometros)).takeIf { s.kilometros > 0 }
    )

    private fun usados(t: Trabajo) = t.materiales.joinToString("\n") { "${cantidad(it.cantidad)} ${it.nombre}" }

    private fun trabajos(titulo: String, lista: List<Trabajo>) = Tabla(
        titulo,
        listOf(
            Columna("Fecha", 54f), Columna("Inicio", 38f), Columna("Final", 38f), Columna("Trabajo", 112f), Columna("Orden", 58f), Columna("Lugar", 104f),
            Columna("Detalle", 118f), Columna("Participaron", 108f), Columna("Materiales", 98f), Columna("Minutos", 0f, true), Columna("Vehículo", 0f)
        ),
        lista.map { listOf(dia(it.inicio), hora(it.inicio), hora(it.fin), it.titulo, it.ordenSap, it.lugar, it.detalle, it.tecnicos, usados(it), it.minutos, it.placa) }
    )

    private fun averias(lista: List<Trabajo>) = Tabla(
        "Averías",
        listOf(
            Columna("Fecha", 54f), Columna("Caso", 62f), Columna("Orden", 58f), Columna("Reportada", 56f), Columna("Salida", 38f), Columna("Llegada", 42f), Columna("Final", 38f),
            Columna("Localización", 70f), Columna("Causa", 80f), Columna("Clientes", 42f, true), Columna("Km", 34f, true), Columna("Atendieron", 76f), Columna("Materiales", 78f),
            Columna("Minutos", 0f, true), Columna("Agencia", 0f), Columna("Dirección", 0f), Columna("Cliente", 0f), Columna("NISE", 0f), Columna("Medidor", 0f),
            Columna("Km inicial", 0f, true), Columna("Km final", 0f, true), Columna("Vehículo", 0f), Columna("Observaciones", 0f)
        ),
        lista.map {
            val c = it.caso
            listOf(
                dia(it.inicio), c?.numero ?: it.referencia, it.ordenSap, c?.reportada?.takeIf { ms -> ms > 0 }?.let { ms -> "${dia(ms)} ${hora(ms)}" }, hora(it.inicio), hora(c?.llegada), hora(it.fin),
                c?.localizacion, c?.causa ?: it.detalle, c?.clientes, it.recorrido, it.tecnicos, usados(it),
                it.minutos, c?.agencia, c?.direccion, c?.cliente, c?.nise, c?.medidor, it.kmInicio, it.kmFin, it.placa, c?.observaciones
            )
        }
    )

    private fun causas(r: Reporte): Tabla {
        val total = r.resumen.causas.sumOf { it.cantidad }
        return Tabla(
            "Causas de las averías", listOf(Columna("Causa", 520f), Columna("Averías", 104f, true), Columna("Porcentaje", 104f, true)),
            r.resumen.causas.map { listOf(it.nombre, it.cantidad, Math.round(it.cantidad * 100.0 / total).toInt()) }
        )
    }

    private fun materiales(r: Reporte) = Tabla(
        "Materiales usados",
        listOf(Columna("Código", 110f), Columna("Material", 380f), Columna("Cantidad", 80f, true), Columna("Trabajos", 70f, true), Columna("Quedan", 88f, true)),
        r.materiales.map { listOf(it.codigo, it.nombre, it.cantidad, it.trabajos, it.existencia) }
    )

    private fun gastos(r: Reporte): Tabla {
        val trabajos = r.trabajos.associateBy { it.id }
        return Tabla(
            "En qué se usó",
            listOf(
                Columna("Fecha", 60f), Columna("Trabajo", 84f), Columna("Referencia", 110f), Columna("Lugar", 130f), Columna("Código", 84f),
                Columna("Material", 200f), Columna("Cantidad", 60f, true), Columna("Participaron", 0f)
            ),
            r.gastos.map {
                listOf(dia(it.cuando), nombre(it.origen), it.referencia, it.lugar, it.material.codigo, it.material.nombre, it.material.cantidad, trabajos[it.trabajoId]?.tecnicos)
            }
        )
    }

    private fun recorridos(r: Reporte) = Tabla(
        "Recorridos",
        listOf(
            Columna("Fecha", 70f), Columna("Salida", 60f), Columna("Final", 60f), Columna("Vehículo", 80f), Columna("Trabajo", 198f),
            Columna("Km inicial", 90f, true), Columna("Km final", 90f, true), Columna("Recorrido", 80f, true)
        ),
        r.trabajos.filter { it.kmInicio != null || it.kmFin != null }
            .map { listOf(dia(it.inicio), hora(it.inicio), hora(it.fin), it.placa, it.titulo, it.kmInicio, it.kmFin, it.recorrido) }
    )

    private fun reparos(r: Reporte) = Tabla(
        "Datos por corregir",
        listOf(Columna("Fecha", 70f), Columna("Trabajo", 190f), Columna("Qué revisar", 468f)),
        r.reparos.map { listOf(dia(it.trabajo.inicio), it.trabajo.titulo, it.motivos.joinToString(". ")) }
    )

    fun nombre(t: TipoTramo): String = when (t) {
        TipoTramo.AVERIA -> "Avería"
        TipoTramo.LUMINARIA -> "Luminaria"
        TipoTramo.PROGRAMACION -> "Orden"
        TipoTramo.COLABORACION -> "Colaboración"
        TipoTramo.LABOR -> "Labor"
    }
}
