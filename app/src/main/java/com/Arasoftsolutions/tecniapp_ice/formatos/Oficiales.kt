package com.Arasoftsolutions.tecniapp_ice.formatos

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.DatosBoleta
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.GastoDeTrabajo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.ReglasDescargo
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.max

/**
 * Las hojas del ICE tal como son: medidas, letras, bordes, textos y logo salen de `raw/oficiales.json`, copiado de los
 * archivos originales (es el mismo de la web). Aquí solo se dice qué va en cada celda. Igual que `logica/oficiales.ts`.
 *
 * [filas]: de qué fila de la plantilla sale cada una; las de datos se repiten si hay más de las que trae el formato.
 * [valores]: por fila y columna, contando desde cero en [filas].
 */
class Oficial(val hoja: String, val plantilla: String, val filas: List<Int>, valores: List<Triple<Int, Int, Any>>) {
    val valores: Map<Pair<Int, Int>, Any> = valores.filter { it.third != "" }.associate { (it.first to it.second) to it.third }
    private constructor(o: Oficial, hoja: String) : this(hoja, o.plantilla, o.filas, o.valores.map { Triple(it.key.first, it.key.second, it.value) })
    fun conNombre(nombre: String) = Oficial(this, nombre)
}

/** Los mismos datos en los dos diseños; se arma solo el que se va a sacar. */
class Hojas(val ice: () -> List<Oficial>, val tecniapp: () -> List<Formato>) { val vacia: Boolean get() = tecniapp().isEmpty() }

/** Con qué diseño salen los documentos en este teléfono. */
enum class Diseno(val titulo: String) {
    ICE("Hoja del ICE"), TECNIAPP("Diseño TecniApp");

    companion object {
        private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("formatos", Context.MODE_PRIVATE)
        fun de(c: Context): Diseno = if (prefs(c).getString("diseno", null) == TECNIAPP.name) TECNIAPP else ICE
        fun elegir(c: Context, d: Diseno) = prefs(c).edit().putString("diseno", d.name).apply()
    }
}

object Oficiales {
    /** Filas de la plantilla con sitio para [n] datos entre [desde] y [hasta]; las que faltan repiten la última. */
    private fun filasPara(total: Int, desde: Int, hasta: Int, n: Int): List<Int> =
        (0..hasta).toList() + List(max(0, n - (hasta - desde + 1))) { hasta } + (hasta + 1 until total)

    /** Reporte de guardias. La cuenta bancaria no se guarda en TecniApp: se llena a mano. */
    fun reporteGuardia(subregion: String, desde: LocalDate, hasta: LocalDate, personas: List<FilaGuardia>, r: ParametrosJornada) = Oficial(
        "Guardia", "guardia", filasPara(26, 10, 14, personas.size),
        listOf(Triple(2, 0, "Sub Región $subregion")) + Formatos.datosDeGuardia(personas, r).flatMapIndexed { i, p ->
            listOf(
                Triple(10 + i, 0, p.cedula), Triple(10 + i, 1, p.nombre), Triple(10 + i, 3, "${Formatos.fecha(desde)} AL ${Formatos.fecha(hasta)}"),
                Triple(10 + i, 4, if (p.encargado) "ENCARGADO" else "MIEMBRO"), Triple(10 + i, 5, p.diurnas), Triple(10 + i, 6, p.nocturnas)
            )
        }
    )

    /** Reporte individual quincenal de tiempo extraordinario. Las casillas de la jornada semanal se marcan a mano. */
    fun horasExtras(p: PersonaDeHoras, desde: LocalDate, hasta: LocalDate, tramos: List<TramoEntity>, r: ParametrosJornada, hoy: LocalDate, firmas: Firmas = Firmas()): Oficial {
        val (filas, total) = Formatos.datosDeHoras(tramos, p.contrato, r)
        val de = max(0, filas.size - 13)
        return Oficial(
            "Horas extras", "horas", filasPara(37, 8, 20, filas.size),
            listOf(
                Triple(2, 0, "PERIODO LABORADO: DEL   ${Formatos.fecha(desde)}   AL   ${Formatos.fecha(hasta)}"), Triple(4, 1, p.cedula), Triple(4, 5, p.nombre), Triple(4, 9, p.puesto), Triple(5, 1, p.centroGestor),
                Triple(5, 5, if (p.agencia.isBlank()) "" else "Mantenimiento ${p.agencia}"), Triple(5, 9, Formatos.fecha(hoy)),
                Triple(21 + de, 6, total), Triple(23 + de, 1, p.nombre), Triple(25 + de, 1, firmas.supervisor), Triple(28 + de, 1, firmas.coordinador)
            ) + filas.flatMapIndexed { i, x ->
                val tipo = when (x.tipo) { TipoJornada.DIURNA -> 3; TipoJornada.MIXTA -> 4; TipoJornada.NOCTURNA -> 5 }
                listOf(Triple(8 + i, 0, x.fecha), Triple(8 + i, 1, x.desde), Triple(8 + i, 2, x.hasta), Triple(8 + i, tipo, "X"), Triple(8 + i, 6, x.horas), Triple(8 + i, 7, x.detalle), Triple(8 + i, 9, x.caso))
            }
        )
    }

    /** El reporte de guardia y la hoja de horas extras de quienes la atendieron, en un solo archivo. */
    fun deGuardia(subregion: String, desde: LocalDate, hasta: LocalDate, personas: List<FilaGuardia>, r: ParametrosJornada, hoy: LocalDate, firmas: Firmas = Firmas()): List<Oficial> {
        val conHoras = personas.filter { it.tramos.isNotEmpty() }
        return listOf(reporteGuardia(subregion, desde, hasta, personas, r)) + conHoras.mapIndexed { i, p ->
            horasExtras(p.datos, desde, hasta, p.tramos, r, hoy, firmas).let { if (conHoras.size > 1) it.conNombre("Horas ${i + 1} ${p.datos.nombre}") else it }
        }
    }

    private const val ORDENES = 12
    private const val MATERIALES = 35

    /** Boleta de gasto y solicitud de materiales (DC-03-FO-19-002). Lo que no cabe en una hoja sigue en otra. */
    fun boleta(d: DatosBoleta, gastos: List<GastoDeTrabajo>): List<Oficial> {
        val hojas = ReglasDescargo.columnasDe(gastos).chunked(ORDENES).flatMap { cs -> ReglasDescargo.sumar(cs.flatMap { it.gastos }).chunked(MATERIALES).ifEmpty { listOf(emptyList()) }.map { cs to it } }
        fun dia(ms: Long?) = ms?.let { Formatos.fecha(it.diaCr()) }.orEmpty()
        return hojas.mapIndexed { h, (cs, materiales) ->
            val porColumna = cs.map { c -> ReglasDescargo.sumar(c.gastos).associate { it.codigo to it.cantidad } }
            Oficial(
                if (hojas.size > 1) "Boleta ${h + 1}" else "Boleta", "material", (0 until 70).toList(),
                listOf(
                    Triple(6, 15, d.subregion), Triple(9, 1, d.migo), Triple(9, 4, dia(gastos.minOfOrNull { it.cuando })), Triple(9, 8, dia(gastos.maxOfOrNull { it.cuando })),
                    Triple(9, 11, if ('-' in d.placa) "${d.placa.substringBefore('-')}-" else ""), Triple(9, 12, d.placa.substringAfterLast('-')), Triple(10, 1, d.reserva),
                    Triple(11, 2, d.rebajado?.let(Formatos::fecha).orEmpty()), Triple(14, 1, d.fecha?.let(Formatos::fecha).orEmpty()), Triple(16, 1, d.encargado)
                ) + d.cuadrilla.take(3).mapIndexed { i, n -> Triple(20 + i, 1, n) } +
                    cs.flatMapIndexed { i, c ->
                        // Las averías van en su propio cuadro, con el número de Aranda; lo demás, en el de actividades.
                        if (c.gastos.all { it.tipo == TipoTramo.AVERIA }) listOf(
                            Triple(27 + i % 6, if (i < 6) 1 else 3, c.gastos.map { Formatos.arandaCorto(it.referencia) }.distinct().joinToString()), Triple(26 + i % 6, if (i < 6) 7 else 14, c.orden.ifEmpty { "NO EXISTE" })
                        ) else listOf(Triple(11 + i, 5, d.circuitos[c.orden].orEmpty()), Triple(11 + i, 8, c.nombres.joinToString()), Triple(11 + i, 16, c.orden.ifEmpty { "N/A" }))
                    } +
                    materiales.flatMapIndexed { i, m -> listOf<Triple<Int, Int, Any>>(Triple(35 + i, 1, m.descripcion), Triple(35 + i, 7, m.codigo)) + porColumna.mapIndexed { k, c -> Triple(35 + i, 9 + k, c[m.codigo] ?: "") } }
            )
        }
    }
}

/** Bordes: arriba, derecha, abajo e izquierda. */
data class EstiloOficial(
    val letra: String, val tam: Float, val negrita: Boolean, val cursiva: Boolean, val subrayado: Boolean, val color: String?, val fondo: String?,
    val horizontal: String?, val vertical: String?, val ajusta: Boolean, val bordes: List<String>, val numero: String?
)

/** En EMU; las esquinas van por fila, columna y corrimiento. */
class ImagenOficial(val tipo: String, val datos: String, val esquinas: List<Int>)
class PapelOficial(val ancho: Float, val alto: Float, val codigo: Int, val margen: List<Float>, val ajustar: Boolean, val escala: Int, val centroV: Boolean, val centroH: Boolean)
class CeldaOficial(val f: Int, val c: Int, val n: Int, val e: EstiloOficial, val v: Any?, /** La llenó TecniApp. */ val puesto: Boolean, val f2: Int, val c2: Int) {
    /** Hasta qué columna puede seguir el texto sobre celdas vacías. */
    var hasta = c2
    val texto: String get() = when (v) { null -> ""; is Number -> if (numeroConDosDecimales) "%.2f".format(java.util.Locale.ROOT, v.toDouble()) else ReglasDescargo.cantidad(v.toDouble()); else -> v.toString() }
    val numeroConDosDecimales: Boolean get() = e.numero == "0.00"
}
/** [anchos] en píxeles; [altos] en puntos. */
class HojaArmada(val nombre: String, val anchos: List<Int>, val altos: List<Float>, val celdas: List<CeldaOficial>, val unidas: List<List<Int>>, val imagenes: List<ImagenOficial>, val papel: PapelOficial)

/** Las plantillas de `oficiales.json`. Igual que `logica/plantilla.ts`. */
class Plantillas(texto: String) {
    private class Cruda(val f: Int, val c: Int, val n: Int, val v: String?)
    private class Plantilla(val anchos: List<Int>, val altos: List<Float>, val estilos: List<EstiloOficial>, val celdas: List<Cruda>, val unidas: List<List<Int>>, val papel: PapelOficial, val imagenes: List<ImagenOficial>)

    private val todas: Map<String, Plantilla> = JSONObject(texto).let { j -> j.keys().asSequence().associateWith { leer(j.getJSONObject(it)) } }

    private fun <T> JSONArray.lista(leer: JSONArray.(Int) -> T): List<T> = List(length()) { leer(it) }
    private fun leer(j: JSONObject): Plantilla {
        val p = j.getJSONObject("papel")
        return Plantilla(
            j.getJSONArray("anchos").lista { getInt(it) }, j.getJSONArray("altos").lista { getDouble(it).toFloat() },
            j.getJSONArray("estilos").lista { getJSONObject(it) }.map { e ->
                fun t(k: String) = if (e.has(k)) e.getString(k) else null
                EstiloOficial(e.getString("l"), e.getDouble("t").toFloat(), e.has("b"), e.has("i"), e.has("u"), t("c"), t("f"), t("h"), t("v"), e.has("w"), (t("o") ?: "NONE,NONE,NONE,NONE").split(","), t("d"))
            },
            j.getJSONArray("celdas").lista { getJSONArray(it) }.map { Cruda(it.getInt(0), it.getInt(1), it.getInt(2), if (it.length() > 3) it.getString(3) else null) },
            j.getJSONArray("unidas").lista { getJSONArray(it).lista { n -> getInt(n) } },
            PapelOficial(p.getDouble("ancho").toFloat(), p.getDouble("alto").toFloat(), p.getInt("codigo"), p.getJSONArray("margen").lista { getDouble(it).toFloat() }, p.optBoolean("ajustar"), p.optInt("escala", 100), p.optBoolean("centroV"), p.optBoolean("centroH")),
            j.getJSONArray("imagenes").lista { getJSONObject(it) }.map { i -> ImagenOficial(i.getString("t"), i.getString("d"), i.getJSONArray("a").lista { getInt(it) }) }
        )
    }

    /** La plantilla con los datos puestos: lo que dibujan por igual el PDF y el Excel. */
    fun armar(o: Oficial): HojaArmada {
        val p = todas.getValue(o.plantilla)
        val donde = o.filas.withIndex().groupBy({ it.value }, { it.index })
        fun copias(f: Int) = donde[f].orEmpty()
        val unidas = p.unidas.flatMap { (a, b, c, d) -> if (a == c) copias(a).map { listOf(it, b, it, d) } else listOf(listOf(copias(a).first(), b, copias(c).last(), d)) }
        val hasta = unidas.associateBy { it[0] to it[1] }
        val altos = o.filas.map { p.altos[it] }.toMutableList()
        val celdas = p.celdas.flatMap { x ->
            copias(x.f).map { i ->
                val puesto = o.valores[i to x.c]
                val u = hasta[i to x.c]
                CeldaOficial(i, x.c, x.n, p.estilos[x.n], puesto ?: x.v, puesto != null, u?.get(2) ?: i, u?.get(3) ?: x.c)
            }
        }.sortedWith(compareBy({ it.f }, { it.c }))
        val en = celdas.associateBy { it.f to it.c }
        celdas.filter { it.puesto && !it.e.ajusta && it.e.horizontal == null && it.v is String && it.c == it.c2 }.forEach { x ->
            while (x.hasta + 1 < p.anchos.size && en[x.f to x.hasta + 1]?.let { it.e.fondo == null && it.e.bordes[3] == "NONE" && it.texto.isEmpty() } == true) x.hasta++
        }
        celdas.filter { it.puesto && it.e.ajusta && it.f == it.f2 }.forEach { x ->
            val ancho = p.anchos.subList(x.c, x.c2 + 1).sum() * 0.75f
            altos[x.f] = max(altos[x.f], renglones(x.texto, x.e, ancho) * x.e.tam * 1.25f + 3f)
        }
        return HojaArmada(
            o.hoja, p.anchos, altos, celdas, unidas,
            p.imagenes.map { i -> ImagenOficial(i.tipo, i.datos, i.esquinas.mapIndexed { n, v -> if (n == 0 || n == 4) copias(v).first() else v }) }, p.papel
        )
    }

    /** Cuánto ocupa un texto sin medir la letra: así el Excel y el PDF salen con las mismas filas. */
    private fun renglones(t: String, e: EstiloOficial, ancho: Float): Int {
        val caben = max(1, ((ancho - 6) / (e.tam * if (e.negrita) 0.58f else 0.53f)).toInt())
        var r = 1
        var x = 0
        t.split(Regex("\\s+")).forEach { p ->
            if (x > 0 && x + 1 + p.length > caben) { r++; x = 0 }
            x += (if (x > 0) 1 else 0) + p.length
            while (x > caben) { r++; x -= caben }
        }
        return r
    }

    companion object { fun leer(c: Context) = Plantillas(c.resources.openRawResource(R.raw.oficiales).bufferedReader().use { it.readText() }) }
}
