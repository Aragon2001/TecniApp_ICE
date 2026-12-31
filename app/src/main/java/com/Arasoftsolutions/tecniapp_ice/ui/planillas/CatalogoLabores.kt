package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialesSerializer
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** [si]: se ve solo si cada uno de esos campos está a la vista con uno de esos valores. */
data class CampoLabor(val id: String, val nombre: String, val opciones: List<String>, val numero: Boolean, val exige: Boolean, val si: Map<String, List<String>>)
/** [orden]: cómo se llaman sus órdenes en SAP. [oficina]: no pide lugar. [detalle]: hay que describirla. */
data class Actividad(
    val id: String, val nombre: String, val pide: List<String>, val orden: Regex?, val oficina: Boolean?, val detalle: Boolean,
    val proceso: String = "", val modulo: String? = null, val subs: List<Actividad> = emptyList()
)
data class OrdenSap(val orden: String, val nombre: String, val circuitos: List<String>)
/** Lo que se hizo en una labor; viaja como texto dentro del tramo, con las mismas claves cortas que en la web. */
data class TrabajoLabor(
    val a: String, val s: String? = null, val d: Map<String, String> = emptyMap(), val m: List<MaterialUso> = emptyList(), val f: List<String> = emptyList(),
    val ct: String? = null, val sc: String? = null
)
data class FaltaLabor(val campo: String, val mensaje: String)
data class LaborHallada(val a: String, val s: String?, val texto: String, val nota: String)

/** Lo escrito a mano más los datos de la labor, para listas y documentos. */
val TramoEntity.faltaOrden: Boolean get() = ordenSap.isNullOrBlank() && CatalogoLabores.pideOrden(tipo, trabajoJson)
val TramoEntity.detalleCompleto: String? get() = if (trabajoJson.isNullOrBlank()) detalle else CatalogoLabores.actual()?.detalleCompleto(this)?.ifBlank { null } ?: detalle

/**
 * Los trabajos que no son averías ni luminarias: actividad, subactividad y sus datos. Mismas reglas que
 * `logica/labores.ts` y el mismo `labores.json` en la web: cambiar los dos.
 */
class CatalogoLabores(json: String) {
    private val raiz = JSONObject(json)
    private fun textos(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }
    private fun objetos(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }
    private fun leer(o: JSONObject): Actividad = Actividad(
        o.getString("id"), o.getString("nombre"), textos(o.optJSONArray("pide")), o.optString("orden").ifEmpty { null }?.let(::Regex),
        if (o.has("oficina")) o.getBoolean("oficina") else null, o.optBoolean("detalle"), o.optString("proceso"), o.optString("modulo").ifEmpty { null }, objetos(o.optJSONArray("subs")).map(::leer)
    )

    val procesos = objetos(raiz.getJSONArray("procesos")).map { it.getString("id") to it.getString("nombre") }
    val actividades = objetos(raiz.getJSONArray("actividades")).map(::leer)
    private val grupos: Map<String, List<CampoLabor>> = raiz.getJSONObject("grupos").let { g ->
        g.keys().asSequence().associateWith { k ->
            objetos(g.getJSONArray(k)).map { c ->
                val si = c.optJSONObject("si")
                CampoLabor(c.getString("id"), c.getString("nombre"), textos(c.optJSONArray("opciones")), c.optString("clase") == "numero", c.optBoolean("exige"),
                    si?.keys()?.asSequence()?.associateWith { textos(si.getJSONArray(it)) }.orEmpty())
            }
        }
    }

    fun actividadDe(a: String): Actividad? = actividades.firstOrNull { it.id == a }
    fun subDe(a: String, s: String?): Actividad? = actividadDe(a)?.subs?.firstOrNull { it.id == s }
    fun nombreDe(a: String, s: String?): String = listOfNotNull(actividadDe(a)?.nombre, subDe(a, s)?.nombre).joinToString(": ")
    fun nombreDeProceso(a: String): String = actividadDe(a)?.let { x -> procesos.firstOrNull { it.first == x.proceso }?.second }.orEmpty()
    fun deOficina(t: TrabajoLabor): Boolean = subDe(t.a, t.s)?.oficina ?: actividadDe(t.a)?.oficina ?: false
    fun pideDetalle(t: TrabajoLabor): Boolean = subDe(t.a, t.s)?.detalle == true || actividadDe(t.a)?.detalle == true

    /** Los campos que se ven con lo elegido hasta ahora, en orden y sin repetir. */
    fun camposDe(t: TrabajoLabor): List<CampoLabor> {
        val vistos = LinkedHashMap<String, CampoLabor>()
        (actividadDe(t.a)?.pide.orEmpty() + subDe(t.a, t.s)?.pide.orEmpty()).flatMap { grupos[it].orEmpty() }.forEach { c ->
            if (c.id !in vistos && c.si.all { (k, v) -> k in vistos && t.d[k].orEmpty() in v }) vistos[c.id] = c
        }
        return vistos.values.toList()
    }

    /** El primer dato que falta o no sirve. */
    fun faltaEn(t: TrabajoLabor): FaltaLabor? {
        val a = actividadDe(t.a) ?: return FaltaLabor("a", "Elige el trabajo.")
        if (a.subs.isNotEmpty() && subDe(t.a, t.s) == null) return FaltaLabor("s", "Elige cuál.")
        camposDe(t).forEach { c ->
            val v = t.d[c.id].orEmpty().trim()
            if (v.isEmpty() && c.exige) return FaltaLabor(c.id, "Falta este dato.")
            if (v.isNotEmpty() && c.numero && !NUMERO.matches(v)) return FaltaLabor(c.id, "Escribe solo números.")
        }
        return null
    }

    /** Para no dar por terminada una labor sin sus datos. */
    fun faltaAlTerminar(t: TramoEntity): Boolean = leerTrabajo(t.trabajoJson)?.let { faltaEn(it) != null || (pideDetalle(it) && t.detalle.isNullOrBlank()) } ?: false

    /** Sin lo que quedó de otra elección ni datos vacíos. */
    fun limpio(t: TrabajoLabor) = t.copy(
        s = subDe(t.a, t.s)?.id, d = camposDe(t).associate { it.id to t.d[it.id].orEmpty().trim() }.filterValues { it.isNotEmpty() },
        m = t.m.filter { it.codigo.isNotBlank() && it.cantidad > 0 }, ct = t.ct?.ifBlank { null }, sc = t.sc?.ifBlank { null }
    )
    fun filasDe(t: TrabajoLabor): List<Pair<String, String>> = camposDe(t).mapNotNull { c -> t.d[c.id]?.trim()?.ifEmpty { null }?.let { c.nombre to it } }
    /** «Cantidad: 5. Circuito: 707-4» */
    fun resumenDe(t: TrabajoLabor): String =
        (filasDe(t).map { (n, v) -> if (n.endsWith("?")) "$n $v" else "$n: $v" } + listOfNotNull(t.ct?.let { "Circuito: $it" })).joinToString(". ")

    /** Lo escrito a mano y los datos del trabajo, para los documentos. */
    fun detalleCompleto(t: TramoEntity): String = detalleCompleto(t.detalle, t.trabajoJson)
    fun detalleCompleto(detalle: String?, json: String?): String =
        listOfNotNull(detalle?.trim()?.trimEnd('.'), leerTrabajo(json)?.let(::resumenDe)).filter { it.isNotEmpty() }.joinToString(". ")

    /** Todas las que se pueden elegir. Las de averías y luminarias se registran en su propia pantalla. */
    val elegibles: List<LaborHallada> = actividades.filter { it.modulo == null }.flatMap { a ->
        val nota = nombreDeProceso(a.id)
        if (a.subs.isEmpty()) listOf(LaborHallada(a.id, null, a.nombre, nota)) else a.subs.map { LaborHallada(a.id, it.id, nombreDe(a.id, it.id), nota) }
    }

    /** Las órdenes de ese trabajo: las del circuito y, si no tiene, las generales. Sin circuito, todas. */
    fun ordenesPara(a: String, s: String?, ct: String?, ordenes: List<OrdenSap>): List<OrdenSap> {
        val patron = subDe(a, s)?.orden ?: actividadDe(a)?.orden ?: return emptyList()
        val suyas = ordenes.filter { patron.containsMatchIn(plano(it.nombre)) }
        if (ct.isNullOrBlank()) return suyas
        return suyas.filter { ct in it.circuitos }.ifEmpty { suyas.filter { it.circuitos.isEmpty() } }
    }
    /** La orden de un trabajo del que solo se sabe el nombre, cuando hay una sola posible. */
    fun ordenDeNombre(nombre: String, ct: String, ordenes: List<OrdenSap>): String {
        val n = plano(nombre).ifEmpty { return "" }
        fun Actividad.sub() = subs.firstOrNull { plano(it.nombre) == n || plano(nombreDe(id, it.id)) == n }
        val a = actividades.firstOrNull { plano(it.nombre) == n || it.sub() != null } ?: return ""
        return ordenQueQueda("", ordenesPara(a.id, a.sub()?.id, ct, ordenes))
    }
    /** La cuenta de una lámpara: la orden de «Correctivo de alumbrado público» de su circuito. Entre varias, la que
     *  dice «de alumbrado» (no las de cabezote o estructura) y, entre esas, la de menor número. ↔ `cuentaDeAlumbrado`. */
    fun cuentaDeAlumbrado(ct: String, ordenes: List<OrdenSap>): OrdenSap? {
        if (ct.isEmpty()) return null
        return ordenesPara("Mantener_Alumbrado", null, ct, ordenes).filter { ct in it.circuitos }
            .sortedWith(compareBy<OrdenSap> { !plano(it.nombre).contains("DE ALUMBRADO") }.thenBy { it.orden }).firstOrNull()
    }
    /** Los circuitos entre los que hay que elegir para saber la orden. */
    fun circuitosPara(a: String, s: String?, ordenes: List<OrdenSap>): List<String> = ordenesPara(a, s, null, ordenes).flatMap { it.circuitos }.distinct().sorted()
    /** Lo único que falta para dar con la orden es saber el circuito. */
    fun faltaCircuito(t: TrabajoLabor, ordenes: List<OrdenSap>): Boolean = t.ct.isNullOrBlank() && circuitosPara(t.a, t.s, ordenes).size > 1
    /** Al cambiar una respuesta: la orden puesta sigue si todavía corresponde; si solo hay una, es esa. */
    fun ordenQueQueda(actual: String, posibles: List<OrdenSap>): String =
        if (posibles.any { it.orden == actual }) actual else posibles.singleOrNull()?.orden.orEmpty()
    /** Ya se respondió qué trabajo es: se puede pasar a los demás datos. */
    fun trabajoElegido(t: TrabajoLabor): Boolean = actividadDe(t.a)?.let { it.subs.isEmpty() || subDe(t.a, t.s) != null } ?: false
    /** Qué hacer para dar con la orden cuando no sale sola. */
    fun ayudaDeOrden(t: TrabajoLabor?, ordenes: List<OrdenSap>): String {
        if (ordenes.isEmpty()) return "Tu región aún no tiene lista de órdenes. Escribe el número."
        if (t == null) return "Busca por nombre, circuito o número."
        val n = ordenesPara(t.a, t.s, t.ct, ordenes).size
        return when {
            n == 0 && ordenesPara(t.a, t.s, null, ordenes).isNotEmpty() -> "Este trabajo no tiene orden en ese circuito. Busca por nombre o número."
            n == 0 -> "La lista de SAP no trae una orden para este trabajo. Busca por nombre o número."
            faltaCircuito(t, ordenes) -> "Elige el circuito y sale la orden."
            n > 1 -> "Hay $n para este trabajo: abre la lista y elige."
            else -> "Busca por nombre, circuito o número."
        }
    }
    /** A qué trabajo corresponde una orden. Con varios posibles, la actividad sin precisar cuál. */
    fun trabajoDeOrden(o: OrdenSap): TrabajoLabor? {
        val n = plano(o.nombre)
        val ct = o.circuitos.singleOrNull()
        actividades.filter { it.modulo == null }.forEach { a ->
            val subs = a.subs.filter { it.orden?.containsMatchIn(n) == true }
            if (subs.isNotEmpty()) return TrabajoLabor(a.id, subs.singleOrNull()?.id, ct = ct)
            if (a.orden?.containsMatchIn(n) == true) return TrabajoLabor(a.id, ct = ct)
        }
        return null
    }

    companion object {
        private val NUMERO = Regex("^\\d+([.,]\\d+)?$")
        private val ESPACIOS = Regex("\\s+")
        private val TILDES = Regex("\\p{Mn}+")
        fun plano(t: String): String = ESPACIOS.replace(TILDES.replace(Normalizer.normalize(t, Normalizer.Form.NFD), "").uppercase(Locale.ROOT), " ").trim()

        /** Una ausencia no lleva orden; todo lo demás, sí. */
        fun pideOrden(tipo: String, trabajoJson: String?): Boolean = tipo != TipoTramo.LABOR.name || leerTrabajo(trabajoJson)?.a != "Tiempo_No_Laborado"
        /** Lo que se muestra en lugar de la orden cuando no hay. La de una avería la carga la jefatura. */
        fun sinOrden(tipo: String): String = if (tipo == TipoTramo.AVERIA.name || tipo == TipoTramo.COLABORACION.name) "Aún sin orden SAP" else "Falta la orden SAP"
        /** La cuenta de una orden programada es su orden SAP cuando trae el número. */
        fun ordenDeCuenta(cuenta: String): String? = cuenta.trim().takeIf { it.length >= 6 && it.all { c -> c in '0'..'9' } }

        fun leerTrabajo(json: String?): TrabajoLabor? = try {
            val o = JSONObject(json.orEmpty().ifBlank { "{}" })
            fun texto(k: String) = o.optString(k).ifBlank { null }
            val d = o.optJSONObject("d")
            val f = o.optJSONArray("f")
            texto("a")?.let { a ->
                TrabajoLabor(a, texto("s"), d?.keys()?.asSequence()?.associateWith(d::getString).orEmpty(), MaterialesSerializer.fromJson(o.optJSONArray("m")?.toString()),
                    (0 until (f?.length() ?: 0)).map { f!!.getString(it) }, texto("ct"), texto("sc"))
            }
        } catch (_: Exception) { null }

        fun escribir(t: TrabajoLabor): String = JSONObject().put("a", t.a).put("s", t.s).put("d", JSONObject(t.d)).put("m", JSONArray(MaterialesSerializer.toJson(t.m) ?: "[]"))
            .put("f", JSONArray(t.f)).put("ct", t.ct).put("sc", t.sc).toString()

        /** La lista publicada: `orden;circuitos;nombre` por renglón; los circuitos, `C;código;nombre`. */
        fun leerOrdenes(texto: String): Pair<List<OrdenSap>, Map<String, String>> {
            val ordenes = ArrayList<OrdenSap>()
            val circuitos = LinkedHashMap<String, String>()
            texto.lineSequence().forEach { l ->
                val p = l.split(";", limit = 3)
                val nombre = p.getOrNull(2)?.trim().orEmpty()
                when {
                    nombre.isEmpty() -> Unit
                    p[0] == "C" -> circuitos[p[1]] = nombre
                    p[0].isNotEmpty() && p[0].all(Char::isDigit) -> ordenes += OrdenSap(p[0], nombre, p[1].split(",").filter { it.isNotEmpty() })
                }
            }
            return ordenes to circuitos
        }

        @Volatile private var unico: CatalogoLabores? = null
        @Volatile private var contexto: Context? = null
        /** Los documentos se arman sin contexto: queda anotado al abrir la app. */
        fun iniciar(c: Context) { contexto = c.applicationContext }
        fun actual(): CatalogoLabores? = unico ?: contexto?.let(::de)
        fun de(c: Context): CatalogoLabores = unico ?: CatalogoLabores(c.applicationContext.resources.openRawResource(R.raw.labores).bufferedReader().use { it.readText() }).also { unico = it }
    }
}
