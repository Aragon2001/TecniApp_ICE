package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.ui.mapa.RedMapa
import com.Arasoftsolutions.tecniapp_ice.Database.entities.MedidorEntity
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Poste
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles
import com.google.firebase.functions.FirebaseFunctions
import kotlin.math.roundToInt
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

/** l localización · m medidor · c circuito · s sección · f fase · v voltaje · a actividad · g genera su electricidad · p prioritario · d señas */
data class Red(
    val l: String = "", val m: String = "", val c: String = "", val s: String = "", val f: String = "", val v: String = "",
    val a: String = "", val g: Boolean = false, val p: Boolean = false, val d: String = "", val nise: String = ""
) : java.io.Serializable

class FichaPoste(val poste: Poste, val exacto: Boolean, val filas: List<Pair<String, String>>, val transformador: Poste?)

/** Lo que se sabe de un servicio con solo su localización o su NISE. Mismas reglas que `logica/ficha.ts` en la web. */
object FichaServicio {
    private const val LEJOS = 400.0

    fun red(json: String?): Red = json?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { j -> red { j.opt(it) } } ?: Red()
    fun red(de: (String) -> Any?): Red {
        fun t(k: String) = de(k)?.toString()?.trim().orEmpty()
        return Red(t("l"), t("m"), t("c"), t("s"), t("f"), t("v"), t("a"), t("g") == "1", t("p") == "1", t("d"), t("nise"))
    }

    fun datosDeRed(r: Red, circuitos: Map<String, String> = emptyMap()): List<Pair<String, String>> = listOf(
        "Circuito" to Protecciones.conNombre(r.c, circuitos), "Sector de la red" to r.s, "Fase" to RedMapa.verFases(r.f), "Voltaje" to if (r.v.isEmpty()) "" else "${r.v} V", "Medidor" to r.m, "Actividad" to r.a
    ).filter { it.second.isNotEmpty() }

    /** El poste, lo que tiene montado y el transformador más cercano: así se sabe a dónde ir primero. */
    fun datosDelPoste(postes: List<Poste>, localizacion: String): FichaPoste? {
        val h = PostesRed.posteDe(postes, localizacion) ?: return null
        val aqui = Coordenada(h.poste.lat, h.poste.lng)
        fun numero(p: Poste) = "${p.codigo.take(3)}-${p.codigo.substring(3, 6)}"
        val t = postes.filter { p -> p.equipos.any { it[0] == 'T' } }.map { it to RedDeCalles.metros(aqui, Coordenada(it.lat, it.lng)) }.filter { it.second <= LEJOS }.minByOrNull { it.second }
        val filas = buildList {
            add((if (h.exacto) "Poste" else "Poste más cercano") to numero(h.poste))
            if (h.poste.equipos.isNotEmpty()) add("En el poste" to h.poste.equipos.joinToString(", ", transform = PostesRed::verEquipo))
            if (t != null && t.second > 1) add("Transformador más cercano" to "${PostesRed.verEquipo(t.first.equipos.first { it[0] == 'T' }).removePrefix("Transformador de ")}, poste ${numero(t.first)} a ${t.second.roundToInt()} m")
            if (h.poste.lamparas.isNotEmpty()) add("Alumbrado" to PostesRed.verLamparas(h.poste.lamparas))
        }
        return FichaPoste(h.poste, h.exacto, filas, t?.first)
    }

    /** Otras averías del mismo servicio o poste, de la más reciente a la más vieja. */
    fun previas(a: AveriaUI, l: List<AveriaUI>): List<AveriaUI> {
        fun poste(x: AveriaUI) = x.localizacion.orEmpty().filter(Char::isDigit).take(10)
        val k = poste(a)
        return l.filter { x ->
            x.id != a.id && Estado.fromLabel(x.estado) != Estado.ANULADA && x.fechaMillis < a.fechaMillis && ((a.nise.isNotBlank() && x.nise == a.nise) || (k.length == 10 && poste(x) == k))
        }.sortedByDescending { it.fechaMillis }
    }
}

data class Contacto(val cliente: String, val telefonos: List<String>)
class ServiciosEn(val servicios: List<Red>, val total: Int)

/** Consultas al servidor. Los datos personales se piden caso por caso y cada consulta queda anotada. */
data class ClienteHallado(val nise: String, val cliente: String, val medidor: String, val localizacion: String)
data class ClientesHallados(val lista: List<ClienteHallado>, val total: Int)

/** El servicio como medidor del catálogo, para los que el catálogo no trae. Nulo si no tiene localización. */
fun Red.comoMedidor(numero: String, subregion: String?): MedidorEntity? {
    val lugar = l.filter(Char::isDigit).ifEmpty { return null }.padStart(12, '0')
    fun parte(a: Int, b: Int) = lugar.substring(a, b).toInt().toString()
    return MedidorEntity(m.ifBlank { numero }, parte(4, 7), "", lugar.toLong(), parte(10, 12), parte(7, 10), parte(0, 4), subregion)
}

object ServicioRemoto {
    private suspend fun llamar(funcion: String, datos: Map<String, Any?>): Map<*, *> =
        FirebaseFunctions.getInstance().getHttpsCallable(funcion).call(datos).await().getData() as? Map<*, *> ?: emptyMap<String, Any>()

    suspend fun contacto(caso: String): Contacto = llamar("contactoDeAveria", mapOf("caseId" to caso)).let { r ->
        Contacto(r["cliente"]?.toString().orEmpty(), (r["telefonos"] as? List<*>).orEmpty().map { it.toString() })
    }

    suspend fun buscar(medidor: String? = null, nise: String? = null): Red? =
        (llamar("consultarServicio", mapOf("medidor" to medidor, "nise" to nise))["servicio"] as? Map<*, *>)?.let { s -> FichaServicio.red { s[it] } }

    /** Servicios de quien tenga ese nombre, sin teléfonos. Devuelve los primeros y cuántos hay. */
    suspend fun buscarCliente(nombre: String): ClientesHallados = llamar("buscarCliente", mapOf("nombre" to nombre)).let { r ->
        fun Map<*, *>.t(k: String) = this[k]?.toString().orEmpty()
        ClientesHallados((r["clientes"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.map { ClienteHallado(it.t("nise"), it.t("cliente"), it.t("medidor"), it.t("localizacion")) }, (r["n"] as? Number)?.toInt() ?: 0)
    }

    /** El nombre del cliente de un servicio. Cada consulta queda anotada. */
    suspend fun clienteDe(nise: String): String =
        ((llamar("buscarCliente", mapOf("nise" to nise))["clientes"] as? List<*>)?.firstOrNull() as? Map<*, *>)?.get("cliente")?.toString().orEmpty()

    suspend fun en(localizacion: String): ServiciosEn = llamar("consultarServicio", mapOf("localizacion" to localizacion)).let { r ->
        ServiciosEn((r["servicios"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.let { s -> FichaServicio.red { k -> s[k] } } }, (r["n"] as? Number)?.toInt() ?: 0)
    }
}
