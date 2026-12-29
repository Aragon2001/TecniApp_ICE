package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.numero
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia

data class CasoDeRed(
    val caseId: String, val numero: String, val estado: Estado, val inicio: Long, val localizacion: String = "", val seccion: String = "", val circuito: String = "",
    val transformador: String = "", val vinculadaA: String = "", /** Clave del equipo que protege la sección. */ val recloser: String = ""
)
/** De lo más seguro a lo más amplio. */
enum class Lazo(val titulo: String) {
    VINCULADA("Vinculadas a este caso"), TRANSFORMADOR("Mismo transformador"), SECCION("Mismo sector de la red"), CALLE("Misma calle"), RECLOSER("Mismo recloser"), CIRCUITO("Mismo circuito")
}
/** Quién la unió, cuándo y por qué. Claves cortas, iguales en la web. */
data class Union(val por: String, val uid: String, val en: Long, val motivo: String) : java.io.Serializable {
    fun json(): String = org.json.JSONObject().put("p", por).put("u", uid).put("en", en).put("m", motivo).toString()
    /** «Unida por Luis Mora el 28/12/2026 a las 10:20. Mismo transformador» */
    val texto: String get() = en.diaCr().let { d -> "Unida por $por el %02d/%02d/%d a las ${horaTexto(en.minutoDelDia())}".format(java.util.Locale.ROOT, d.dayOfMonth, d.monthValue, d.year) } + if (motivo.isEmpty()) "" else ". $motivo"

    companion object {
        fun leer(json: String?): Union? = try {
            org.json.JSONObject(json.orEmpty().ifBlank { "{}" }).let { o -> Union(o.optString("p"), o.optString("u"), o.optLong("en"), o.optString("m")) }.takeIf { it.por.isNotEmpty() && it.en > 0 }
        } catch (_: org.json.JSONException) { null }
    }
}
data class Pariente(val caso: CasoDeRed, val lazo: Lazo)

fun AveriaEntity.enRed(transformador: String = "", recloser: String = "") =
    CasoDeRed(caseId, numero, estadoEnMapa(), fechaInicioMillis, localizacionEfectiva(), deRed("s"), deRed("c"), transformador, vinculadaA.orEmpty(), recloser)

/** Averías que pueden ser la misma falla. Mismas reglas y textos que `logica/fallas.ts` en la web: cambiar los dos. */
object Fallas {
    const val VENTANA_MS = 2 * 3_600_000L
    val MOTIVOS = listOf("Es el mismo daño en el sitio", "Abrió el mismo equipo de protección", "Lo confirmó el operador")
    /** Con esto basta para unirlas; con los demás parecidos hay que decir por qué. */
    fun motivoSeguro(l: Lazo): String = if (l == Lazo.TRANSFORMADOR || l == Lazo.SECCION) l.titulo else ""
    /** Lo que conviene mirar antes de unirlas. */
    fun duda(a: CasoDeRed, b: CasoDeRed): String =
        if (a.circuito.isNotEmpty() && b.circuito.isNotEmpty() && a.circuito != b.circuito) "Son de circuitos distintos: ${a.circuito} y ${b.circuito}." else ""

    private val CasoDeRed.raiz get() = vinculadaA.ifEmpty { caseId }
    private fun iguales(x: String, y: String) = x.isNotEmpty() && x == y
    /** El número de sección se repite de un circuito a otro. */
    private fun mismaSeccion(a: CasoDeRed, b: CasoDeRed) = iguales(a.seccion, b.seccion) && (a.circuito.isEmpty() || b.circuito.isEmpty() || a.circuito == b.circuito)
    private val porInicio = compareBy<CasoDeRed>({ it.inicio }, { it.caseId })

    /** Pueblo y calle. */
    fun calleDe(l: String): String = l.filter(Char::isDigit).let { if (it.length == 10 || it.length == 12) it.take(7) else "" }

    fun lazoEntre(a: CasoDeRed, b: CasoDeRed): Lazo? = when {
        a.raiz == b.raiz -> Lazo.VINCULADA
        kotlin.math.abs(a.inicio - b.inicio) >= VENTANA_MS -> null
        iguales(a.transformador, b.transformador) -> Lazo.TRANSFORMADOR
        mismaSeccion(a, b) -> Lazo.SECCION
        iguales(calleDe(a.localizacion), calleDe(b.localizacion)) -> Lazo.CALLE
        iguales(a.recloser, b.recloser) -> Lazo.RECLOSER
        iguales(a.circuito, b.circuito) -> Lazo.CIRCUITO
        else -> null
    }

    /** Primero las vinculadas y las más cercanas en la red. */
    fun mismaFalla(a: CasoDeRed, lista: List<CasoDeRed>): List<Pariente> =
        lista.filter { it.caseId != a.caseId && it.estado != Estado.ANULADA }.mapNotNull { x -> lazoEntre(a, x)?.let { Pariente(x, it) } }
            .sortedWith(compareBy({ it.lazo.ordinal }, { it.caso.inicio }))

    fun vinculadas(a: CasoDeRed, lista: List<CasoDeRed>) = lista.filter { it.caseId != a.caseId && it.estado != Estado.ANULADA && it.raiz == a.raiz }

    /** Qué casos cambian, y a cuál quedan unidos, al decir que son la misma falla. Manda la que empezó primero. */
    fun alVincular(a: CasoDeRed, b: CasoDeRed, lista: List<CasoDeRed>): Map<String, String?> {
        val grupo = (listOf(a, b) + vinculadas(a, lista) + vinculadas(b, lista)).distinctBy { it.caseId }
        val primera = grupo.minWith(porInicio)
        fun suya(x: CasoDeRed) = if (x.caseId == primera.caseId) null else primera.caseId
        return grupo.filter { it.vinculadaA.ifEmpty { null } != suya(it) }.associate { it.caseId to suya(it) }
    }

    /** Al soltar la principal, las que quedan se unen a la siguiente. */
    fun alSoltar(a: CasoDeRed, lista: List<CasoDeRed>): Map<String, String?> {
        if (a.vinculadaA.isNotEmpty()) return mapOf(a.caseId to null)
        val resto = vinculadas(a, lista).sortedWith(porInicio)
        return resto.mapIndexed { i, x -> x.caseId to if (i == 0) null else resto[0].caseId }.toMap()
    }

    /** «Hay 4 averías que pueden ser la misma falla» */
    fun titulo(l: List<Pariente>): String {
        val unidas = l.count { it.lazo == Lazo.VINCULADA }
        val posibles = l.size - unidas
        return listOfNotNull(
            when (unidas) { 0 -> null; 1 -> "Hay otra avería de esta misma falla"; else -> "Hay otras $unidas averías de esta misma falla" },
            when {
                posibles == 0 -> null
                unidas > 0 -> if (posibles == 1) "Otra puede ser la misma" else "Otras $posibles pueden ser la misma"
                else -> if (posibles == 1) "Otra avería puede ser la misma falla" else "Otras $posibles averías pueden ser la misma falla"
            }
        ).joinToString(". ")
    }
}
