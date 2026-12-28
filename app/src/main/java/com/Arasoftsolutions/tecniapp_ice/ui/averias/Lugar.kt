package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import org.json.JSONObject
import java.io.Serializable

/** La calle del catálogo más cercana al punto, cuando el reporte no trae localización. La calcula el servidor. */
data class Cerca(val pueblo: String, val calle: String, val senas: String, val metros: Int) : Serializable

fun leerCerca(json: String?): Cerca? = runCatching { JSONObject(json!!).let { o -> o.optString("p").takeIf { it.isNotEmpty() }?.let { Cerca(it, o.optString("c"), o.optString("d"), o.optInt("m")) } } }.getOrNull()
fun AveriaEntity.puebloEfectivo(): String = ReglasZona.puebloDe(localizacionEfectiva()).ifEmpty { leerCerca(cercaJson)?.pueblo.orEmpty() }

/** Cómo se nombra una avería en todas las listas. Mismas reglas que `logica/lugar.ts` en la web. */
object Lugar {
    /** Lo primero que se lee: la localización y el pueblo. Sin localización, la calle más cercana a su punto. */
    fun titulo(a: AveriaUI, pueblos: Map<String, String>): String {
        val pueblo = pueblos[a.pueblo].orEmpty()
        val l = ReglasRotulo.codigo(a.localizacion).ifEmpty { a.localizacion.orEmpty() }
        if (l.isNotEmpty()) return listOf(l, pueblo).filter { it.isNotEmpty() }.joinToString(" · ")
        a.cerca?.let { return "${pueblo.ifEmpty { "Pueblo ${it.pueblo}" }}, cerca de la calle ${it.calle}" }
        return a.direccion?.ifBlank { null } ?: a.agencia.ifBlank { "Sin localización" }
    }
    /** La localización con su origen: una calculada no se confunde con la reportada. */
    fun localizacion(a: AveriaUI): String = ReglasRotulo.codigo(a.localizacion).ifEmpty { a.localizacion.orEmpty() }
        .ifEmpty { a.cerca?.let { "Sin reportar. La calle más cercana es ${it.pueblo}-${it.calle}, a ${it.metros} m" }.orEmpty() }
}
