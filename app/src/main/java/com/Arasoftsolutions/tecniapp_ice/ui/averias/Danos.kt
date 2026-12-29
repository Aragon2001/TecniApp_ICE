package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.Serializable
import java.text.Normalizer
import java.util.Locale

/** [si]: solo con estas acciones. */
data class CampoDano(val id: String, val nombre: String, val opciones: List<String>, val numero: Boolean, val exige: Boolean, val si: List<String>)
data class TipoDano(val id: String, val nombre: String, val campos: List<CampoDano>)
data class OpcionTrabajo(val id: String, val nombre: String, val causas: List<String> = emptyList())
data class Dano(val tipo: String, val datos: Map<String, String> = emptyMap()) : Serializable
/** Lo que se le reporta a la jefatura al cerrar. */
data class ReporteSupervisor(val tipo: String, val detalle: String = "") : Serializable

/** Catálogo del trabajo en la red y lo que se cambió en una avería. Mismas reglas que `logica/danos.ts` y el mismo `trabajo.json` en la web. */
class CatalogoTrabajo(json: String) {
    private val raiz = JSONObject(json)
    private fun textos(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }
    private fun objetos(k: String) = raiz.getJSONArray(k).let { a -> (0 until a.length()).map(a::getJSONObject) }
    private fun opciones(k: String) = objetos(k).map { OpcionTrabajo(it.getString("id"), it.getString("nombre"), textos(it.optJSONArray("causas"))) }

    val danos = objetos("danos").map { t ->
        val c = t.getJSONArray("campos")
        TipoDano(t.getString("id"), t.getString("nombre"), (0 until c.length()).map(c::getJSONObject).map {
            CampoDano(it.getString("id"), it.getString("nombre"), textos(it.optJSONArray("opciones")), it.optString("clase") == "numero", it.optBoolean("exige"), textos(it.optJSONArray("si")))
        })
    }
    val causas = opciones("causas")
    val protecciones = opciones("protecciones")
    val trabajos = opciones("avisos")
    val fauna = textos(raiz.getJSONArray("fauna"))
    val motivosMedidor = textos(raiz.getJSONArray("motivosMedidor"))

    fun nombreDeCausa(id: String?) = causas.firstOrNull { it.id == id }?.nombre.orEmpty()
    fun nombreDeProteccion(id: String?) = protecciones.firstOrNull { it.id == id }?.nombre.orEmpty()
    fun nombreDeTrabajo(id: String) = trabajos.firstOrNull { it.id == id }?.nombre ?: id
    /** El trabajo que se le propone a la jefatura según la causa. */
    fun trabajoPara(causa: String?) = trabajos.firstOrNull { causa in it.causas }?.id.orEmpty()

    fun tipoDe(d: Dano) = danos.firstOrNull { it.id == d.tipo }
    fun camposDe(d: Dano) = tipoDe(d)?.campos.orEmpty().filter { it.si.isEmpty() || d.datos["accion"].orEmpty() in it.si }
    /** El primer campo obligatorio sin llenar. */
    fun faltaEn(d: Dano) = camposDe(d).firstOrNull { it.exige && d.datos[it.id].isNullOrBlank() }
    /** Sin lo que quedó de otra acción ni campos vacíos. */
    fun limpio(d: Dano) = Dano(d.tipo, (camposDe(d).map { it.id } + if (d.tipo == "FUSIBLE") listOf("codigo") else emptyList()).associateWith { d.datos[it].orEmpty().trim() }.filterValues { it.isNotEmpty() })
    fun filas(d: Dano) = camposDe(d).filter { !d.datos[it.id].isNullOrBlank() }.map { it.nombre to d.datos.getValue(it.id) }
    fun nombre(d: Dano) = listOf(tipoDe(d)?.nombre ?: d.tipo, d.datos["accion"].orEmpty().lowercase()).filter { it.isNotEmpty() }.joinToString(": ")
    /** «Poste: reemplazo · Concreto, 12 m» */
    fun resumen(d: Dano): String {
        val datos = camposDe(d).filter { it.id != "accion" && !it.id.endsWith("Anterior") && !d.datos[it.id].isNullOrBlank() }.map { if (it.numero) "${it.nombre.lowercase()} ${d.datos[it.id]}" else d.datos.getValue(it.id) }
        return listOf(nombre(d), datos.joinToString()).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    companion object {
        @Volatile private var unico: CatalogoTrabajo? = null
        fun de(c: Context): CatalogoTrabajo = unico ?: CatalogoTrabajo(c.applicationContext.resources.openRawResource(R.raw.trabajo).bufferedReader().use { it.readText() }).also { unico = it }

        // El fusible instalado sale del camión: se anota una vez y queda también en materiales.

        /** Marca de un fusible que no salió del camión. */
        const val AJENO = "NO"
        private val ESPACIOS = Regex("\\s+")
        private val DUAL = Regex("DUAL [O0]?(\\.?\\d+(?:[.,]\\d+)?)")
        private val AMPERIOS = listOf(Regex("(\\d+(?:[.,]\\d+)?) ?A(?:MP)?\\b"), Regex("^FUSIBLE (\\d+) TIPO"))
        private val TIPO_KT = Regex("TIPO ([KT])\\b")
        fun esFusible(descripcion: String) = descripcion.trimStart().startsWith("FUSIBLE", ignoreCase = true)
        /** «FUSIBLE PARA A.T. TIPO K 15 A» es «15 A tipo K». */
        fun nombreDeFusible(descripcion: String): String {
            val t = ESPACIOS.replace(descripcion.uppercase(Locale.ROOT), " ").trim()
            DUAL.find(t)?.let { m -> return "Dual " + (if (m.groupValues[1].startsWith(".")) "0" else "") + m.groupValues[1] }
            val a = AMPERIOS.firstNotNullOfOrNull { it.find(t) } ?: return descripcion.trim()
            return "${a.groupValues[1]} A" + TIPO_KT.find(t)?.let { " tipo ${it.groupValues[1]}" }.orEmpty()
        }
        /** Cuántos de cada código piden los daños: uno por fase. */
        fun fusiblesDe(l: List<Dano>): Map<String, Int> = l.filter { d -> d.tipo == "FUSIBLE" && d.datos["codigo"].orEmpty().let { it.isNotEmpty() && it != AJENO } }
            .groupBy { it.datos.getValue("codigo") }.mapValues { (_, v) -> v.sumOf { it.datos["fase"].orEmpty().ifEmpty { "R" }.split("-").size } }
        /** El material sigue a los daños sin repetir lo que ya se había agregado a mano ni quitar lo que se usó de más. */
        fun materialesConFusibles(materiales: List<MaterialUso>, antes: List<Dano>, ahora: List<Dano>, descripcion: (String) -> String): List<MaterialUso> {
            val de = fusiblesDe(antes)
            val a = fusiblesDe(ahora)
            return (de.keys + a.keys).fold(materiales) { l, c ->
                val previo = de[c] ?: 0
                val pide = a[c] ?: 0
                val hay = l.firstOrNull { it.codigo == c }?.cantidad ?: 0
                val n = if (hay <= previo) pide else maxOf(hay, pide)
                when {
                    previo == pide -> l
                    n <= 0 -> l.filterNot { it.codigo == c }
                    l.any { it.codigo == c } -> l.map { if (it.codigo == c) it.copy(cantidad = n) else it }
                    else -> l + MaterialUso(c, descripcion(c), n)
                }
            }
        }

        fun leerDanos(json: String?): List<Dano> = runCatching {
            val a = JSONArray(json!!)
            (0 until a.length()).mapNotNull(a::optJSONObject).filter { it.optString("tipo").isNotEmpty() }.map { o ->
                val d = o.optJSONObject("datos")
                Dano(o.getString("tipo"), d?.keys()?.asSequence()?.associateWith { d.optString(it) }.orEmpty())
            }
        }.getOrDefault(emptyList())
        fun escribirDanos(l: List<Dano>): String? = if (l.isEmpty()) null else JSONArray(l.map { JSONObject().put("tipo", it.tipo).put("datos", JSONObject(it.datos)) }).toString()
        fun leerReporte(json: String?): ReporteSupervisor? = runCatching { JSONObject(json!!).let { o -> o.optString("tipo").takeIf { it.isNotEmpty() }?.let { ReporteSupervisor(it, o.optString("detalle")) } } }.getOrNull()
        /** [porEnviar]: todavía no llegó a la jefatura; la marca nunca sale del teléfono. */
        fun escribirReporte(r: ReporteSupervisor?, porEnviar: Boolean = false): String? =
            r?.let { JSONObject().put("tipo", it.tipo).put("detalle", it.detalle).apply { if (porEnviar) put(POR_ENVIAR, true) }.toString() }
        fun porEnviar(json: String?): Boolean = json?.contains(POR_ENVIAR) == true
        private const val POR_ENVIAR = "porEnviar"

        private fun plano(t: String?) = Normalizer.normalize(t.orEmpty(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT)
        private val PISTAS = listOf(
            "FLORA" to "rama|arbol|flora|bejuco|vegetaci|palma|bambu", "FAUNA" to "fauna|animal|ardilla|mono |perezoso|culebra|pajaro|zopilote|garrobo|zorro|nido|abeja", "RAYERIA" to "rayo|rayeria|descarga atmosf",
            "VIENTO" to "viento", "VEHICULO" to "vehicul|choque|colision|carro|camion", "CLIENTE" to "cliente|particular|interna", "DESGASTE" to "desgaste|vieja|podrid|corrosi"
        ).map { it.first to Regex(it.second) }
        /** Las averías anteriores al catálogo solo traen la causa escrita. */
        fun causaDe(tipo: String?, causa: String?, causaClor: String?): String = tipo?.trim().orEmpty().ifEmpty {
            listOf(causa, causaClor).firstNotNullOfOrNull { t -> PISTAS.firstOrNull { it.second.containsMatchIn(plano(t)) }?.first }.orEmpty()
        }
    }
}
