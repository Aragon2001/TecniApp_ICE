package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import com.Arasoftsolutions.tecniapp_ice.formatos.Celda
import com.Arasoftsolutions.tecniapp_ice.formatos.Estilo
import com.Arasoftsolutions.tecniapp_ice.formatos.Formato
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale

enum class EstadoGasto { POR_APROBAR, APROBADO, RECHAZADO, RETIRADO }
enum class EstadoDescargo(val texto: String) { SOLICITADO("Falta descargarlo en SAP"), DESCARGADO("Descargado en SAP"), ANULADO("Anulado") }

/** Un trabajo: avería, luminaria, orden o colaboración. [trabajo] es la misma clave de la planilla. */
data class GastoDeTrabajo(val trabajo: String, val tipo: TipoTramo, val referencia: String, val lugar: String, val cuando: Long, val materiales: List<MaterialEntrega>, val orden: String = "") {
    val titulo: String get() = "${when (tipo) { TipoTramo.AVERIA -> "Avería"; TipoTramo.LUMINARIA -> "Luminaria"; TipoTramo.COLABORACION -> "Colaboración"; TipoTramo.LABOR -> "Labor:"; else -> "Orden" }} ${Formatos.arandaCorto(referencia)}"
}

/** Material de un camión que usó otra cuadrilla: lo aprueba el camión. */
data class FirmaDeGasto(val trabajo: String, val estado: EstadoGasto, val uid: String, val nombre: String, val referencia: String, val en: Long, val materiales: List<MaterialEntrega>, val nota: String = "",
    /** Material del propio camión en una labor: no se aprueba, pero se descarga. */ val labor: LaborGastada? = null)
data class LaborGastada(val lugar: String, val cuando: Long, val orden: String)

data class Descargo(
    val id: String, val placa: String, val estado: EstadoDescargo, val gastos: List<GastoDeTrabajo>, val uid: String, val nombre: String, val creada: Long, val updatedAt: Long,
    val reserva: String = "", val migo: String = "", val nota: String = "", val respondioNombre: String = ""
)

data class PorDescargar(val gasto: GastoDeTrabajo, val firma: FirmaDeGasto?) {
    /** Se puede pedir si el material era del propio camión o si el camión ya lo aprobó. */
    val listo: Boolean get() = firma == null || firma.estado == EstadoGasto.APROBADO || firma.estado == EstadoGasto.RETIRADO
}

data class DatosBoleta(val placa: String, val subregion: String, val encargado: String, val cuadrilla: List<String>, val reserva: String, val migo: String, val rebajado: LocalDate?,
    /** Día de la solicitud. */ val fecha: LocalDate? = null, /** Circuito de cada orden SAP. */ val circuitos: Map<String, String> = emptyMap())

/** Material gastado que falta descargar en SAP. Mismas reglas que `logica/descargo.ts` en la web: cambiar los dos. */
object ReglasDescargo {
    private const val COLUMNAS = 12
    private val CASO = Regex("IM-\\d+-\\d{1,2}-(\\d{5,7})(?!\\d)|^\\s*(\\d{5,7})(?:-\\d{1,2})?\\s*$", RegexOption.IGNORE_CASE)
    private val numero = DecimalFormat("0.##", DecimalFormatSymbols(Locale.ROOT))
    private fun dos(n: Double) = Math.round(n * 100) / 100.0

    fun cantidad(n: Double): String = numero.format(n)

    /** Suma los renglones repetidos del mismo código. */
    fun juntar(l: List<MaterialEntrega>): List<MaterialEntrega> =
        l.filter { it.codigo.isNotBlank() && it.cantidad > 0 }.groupBy { it.codigo }.values.map { m -> m.first().copy(cantidad = dos(m.sumOf { it.cantidad })) }

    fun sumar(l: List<GastoDeTrabajo>): List<MaterialEntrega> = juntar(l.flatMap { it.materiales }).sortedBy { it.descripcion }

    /** Lo gastado menos lo que ya está en una solicitud. Si un caso se corrige después, queda solo la diferencia. */
    fun porDescargar(gastos: List<GastoDeTrabajo>, firmas: List<FirmaDeGasto>, descargos: List<Descargo>): List<PorDescargar> {
        val pedido = descargos.filter { it.estado != EstadoDescargo.ANULADO }.flatMap { it.gastos }.flatMap { g -> g.materiales.map { (g.trabajo to it.codigo) to it.cantidad } }.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        val de = firmas.associateBy { it.trabajo }
        return gastos.map { g -> g.copy(materiales = juntar(g.materiales).map { it.copy(cantidad = dos(it.cantidad - (pedido[g.trabajo to it.codigo] ?: 0.0))) }.filter { it.cantidad > 0 }) }
            .filter { it.materiales.isNotEmpty() }.sortedBy { it.cuando }.map { PorDescargar(it, de[it.trabajo]) }
    }

    /** El material de las labores viaja junto a las aprobaciones, porque la planilla es de cada persona. */
    fun deLabores(firmas: List<FirmaDeGasto>, desde: Long): List<GastoDeTrabajo> = firmas.mapNotNull { f ->
        f.labor?.takeIf { f.materiales.isNotEmpty() && it.cuando >= desde }?.let { GastoDeTrabajo(f.trabajo, TipoTramo.LABOR, f.referencia, it.lugar, it.cuando, f.materiales, it.orden) }
    }

    /** El consecutivo de Aranda, que es lo que une la avería con su orden; nulo si no la registró el ICE. También el de una colaboración en esa avería. */
    fun casoSap(g: GastoDeTrabajo): String? = casoSap(g.tipo, g.referencia)
    fun casoSap(tipo: TipoTramo, referencia: String): String? = if (tipo != TipoTramo.AVERIA && tipo != TipoTramo.COLABORACION) null
        else CASO.find(referencia)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

    /**
     * Qué hay que pedirle al otro camión al guardar un caso, por cuadrilla. Vacío si el camión es el propio.
     * Al corregir el camión, la solicitud anterior se retira.
     */
    fun alGuardar(mia: String, antes: Pair<String, List<MaterialEntrega>>, ahora: Pair<String, List<MaterialEntrega>>): Map<String, Pair<EstadoGasto, List<MaterialEntrega>>> {
        val (previa, a) = antes.first to juntar(antes.second)
        val (nueva, b) = ahora.first to juntar(ahora.second)
        return buildMap {
            if (previa.isNotEmpty() && previa != mia && a.isNotEmpty() && (previa != nueva || b.isEmpty())) put(previa, EstadoGasto.RETIRADO to emptyList())
            if (nueva.isNotEmpty() && nueva != mia && b.isNotEmpty() && (previa != nueva || a != b)) put(nueva, EstadoGasto.POR_APROBAR to b)
        }
    }

    class Columna(val orden: String) { val nombres = linkedSetOf<String>(); val gastos = mutableListOf<GastoDeTrabajo>() }

    /** Una columna por orden; lo que no tiene orden, por trabajo. */
    fun columnasDe(gastos: List<GastoDeTrabajo>): List<Columna> {
        val columnas = linkedMapOf<String, Columna>()
        gastos.sortedBy { it.cuando }.forEach { g ->
            val c = columnas.getOrPut(g.orden.ifEmpty { g.trabajo }) { Columna(g.orden) }
            c.nombres += if (g.tipo == TipoTramo.AVERIA || g.tipo == TipoTramo.LUMINARIA) g.titulo else g.referencia
            c.gastos += g
        }
        return columnas.values.toList()
    }

    /** Boleta de gasto y solicitud de materiales (DC-03-FO-19-002). Una columna por orden; con más de doce sigue en otra hoja. */
    fun boleta(d: DatosBoleta, gastos: List<GastoDeTrabajo>): List<Formato> {
        val semana = if (gastos.isEmpty()) "" else "${Formatos.fecha(gastos.minOf { it.cuando }.diaCr())} al ${Formatos.fecha(gastos.maxOf { it.cuando }.diaCr())}"
        val hojas = columnasDe(gastos).chunked(COLUMNAS)
        return hojas.mapIndexed { h, cs -> hoja(d, cs, semana, h, hojas.size) }
    }

    private fun hoja(d: DatosBoleta, cs: List<Columna>, semana: String, h: Int, hojas: Int): Formato {
        val ancho = COLUMNAS + 3
        val mitad = maxOf(6, (cs.size + 1) / 2)
        fun entera(v: String, e: Estilo) = listOf(Celda(0, v, e, n = ancho))
        fun datos(a: String, b: String, vb: String, c: String, vc: String) =
            listOf(Celda(0, a, Estilo.DATO), Celda(1, b, Estilo.ROTULO, n = 3), Celda(4, vb, Estilo.DATO, n = 3), Celda(7, c, Estilo.ROTULO, n = 3), Celda(10, vc, Estilo.DATO, n = 5))
        val inicio = listOf(
            entera("INSTITUTO COSTARRICENSE DE ELECTRICIDAD", Estilo.TITULO),
            entera("BOLETA DE GASTO Y SOLICITUD DE MATERIALES", Estilo.TITULO),
            entera("Control de materiales, labores de mantenimiento y avería. DC-03-FO-19-002, versión 2${if (hojas > 1) ". Hoja ${h + 1} de $hojas" else ""}", Estilo.NOTA),
            datos("Subregión: ${d.subregion}", "Vehículo", d.placa, "Semana", semana),
            datos("Reserva: ${d.reserva}", "MIGO", d.migo, "Rebajado", d.rebajado?.let(Formatos::fecha).orEmpty()),
            entera("", Estilo.LIBRE),
            listOf(
                Celda(0, "ACTIVIDAD O CASO", Estilo.CABEZA), Celda(1, "No.", Estilo.CABEZA), Celda(2, "ORDEN", Estilo.CABEZA, n = 3),
                Celda(5, "No.", Estilo.CABEZA), Celda(6, "ACTIVIDAD O CASO", Estilo.CABEZA, n = 7), Celda(13, "ORDEN", Estilo.CABEZA, n = 2)
            )
        ) + (0 until mitad).map { i ->
            val a = cs.getOrNull(i)
            val b = cs.getOrNull(mitad + i)
            listOf(
                Celda(0, a?.nombres?.joinToString().orEmpty(), Estilo.CELDA), Celda(1, if (a == null) "" else "${i + 1}", Estilo.CENTRO), Celda(2, a?.orden.orEmpty(), Estilo.CENTRO, n = 3),
                Celda(5, if (b == null) "" else "${mitad + i + 1}", Estilo.CENTRO), Celda(6, b?.nombres?.joinToString().orEmpty(), Estilo.CELDA, n = 7), Celda(13, b?.orden.orEmpty(), Estilo.CENTRO, n = 2)
            )
        } + listOf(
            entera("", Estilo.LIBRE),
            listOf(Celda(0, "MATERIALES", Estilo.CABEZA), Celda(1, "CÓDIGO", Estilo.CABEZA)) + (1..COLUMNAS).map { Celda(it + 1, "$it", Estilo.CABEZA) } + Celda(ancho - 1, "TOTAL", Estilo.CABEZA)
        )
        val porColumna = cs.map { c -> sumar(c.gastos).associate { it.codigo to it.cantidad } }
        val materiales = sumar(cs.flatMap { it.gastos }).map { m ->
            listOf(Celda(0, m.descripcion, Estilo.CELDA), Celda(1, m.codigo, Estilo.CENTRO)) +
                (0 until COLUMNAS).map { i -> Celda(i + 2, porColumna.getOrNull(i)?.get(m.codigo) ?: "", Estilo.CENTRO) } + Celda(ancho - 1, m.cantidad, Estilo.TOTAL)
        }
        val firmas = listOf(
            entera("", Estilo.LIBRE),
            listOf(Celda(0, "Encargado", Estilo.ROTULO), Celda(1, d.encargado, Estilo.DATO, n = 6), Celda(7, "Firma", Estilo.ROTULO, n = 2), Celda(9, "", Estilo.DATO, n = 6)),
            listOf(Celda(0, "Miembros de la cuadrilla", Estilo.ROTULO), Celda(1, d.cuadrilla.joinToString(), Estilo.DATO, n = 14))
        )
        return Formato(if (hojas > 1) "Boleta ${h + 1}" else "Boleta", listOf(44, 13) + List(COLUMNAS) { 6 } + 9, inicio + materiales + firmas, cabeza = inicio.lastIndex..inicio.lastIndex)
    }
}
