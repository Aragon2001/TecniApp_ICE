package com.Arasoftsolutions.tecniapp_ice.ui.guia

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.R
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** El papel que se deja y lo que viene. */
data class Portada(val adios: List<String>, val titulo: String, val texto: String)
data class Paso(val titulo: String, val texto: String, val ir: String, val rol: String)
data class Punto(val titulo: String, val texto: String, val rol: String)
data class Tema(val titulo: String, val ir: String, val rol: String, val puntos: List<Punto>)

/** Recorrido de novedades y guía de funciones. Mismo `guia.json` y mismas reglas que `logica/guia.ts` en la web: al cambiarlo, copiar el archivo. */
class Guia(json: String) {
    private val datos = JSONObject(json)
    val version: String = datos.getString("version")
    val portada = datos.getJSONObject("portada").let { p -> Portada(p.getJSONArray("adios").let { l -> List(l.length(), l::getString) }, p.getString("titulo"), p.getString("texto")) }
    private val novedades = datos.getJSONArray("novedades").cada { Paso(it.getString("titulo"), it.getString("texto"), it.getString("ir"), it.optString("rol")) }
    private val temas = datos.getJSONArray("temas").cada { t ->
        val l = t.getJSONArray("puntos")
        Tema(t.getString("titulo"), t.getString("ir"), t.optString("rol"), List(l.length()) { i -> l.getJSONArray(i).let { Punto(it.getString(0), it.getString(1), it.optString(2)) } })
    }

    fun novedadesDe(jefatura: Boolean) = novedades.filter { alcanza(it.rol, jefatura) }

    /** Los temas de esa persona; con [busca], solo lo que lo menciona. */
    fun temasDe(jefatura: Boolean, busca: String = ""): List<Tema> {
        val palabras = busca.split(Regex("\\s+")).map(::normal).filter { it.isNotEmpty() }
        return temas.filter { alcanza(it.rol, jefatura) }
            .map { t -> t.copy(puntos = t.puntos.filter { p -> alcanza(p.rol, jefatura) && normal("${t.titulo} ${p.titulo} ${p.texto}").let { n -> palabras.all { it in n } } }) }
            .filter { it.puntos.isNotEmpty() }
    }

    companion object {
        /** Pantalla de cada destino; los nombres son los mismos en la web. */
        val DESTINOS = mapOf(
            "averias" to R.id.nav_averias, "mapa" to R.id.averiasMapFragment, "luminarias" to R.id.nav_luminarias, "medidor" to R.id.nav_medidor, "inventario" to R.id.nav_inventario,
            "vehiculo" to R.id.nav_mi_vehiculo, "planilla" to R.id.nav_planillas, "ordenes" to R.id.nav_programacion, "reportes" to R.id.nav_reportes, "ajustes" to R.id.nav_settings,
            "empleados" to R.id.nav_personal, "zonas" to R.id.nav_zonas, "tablero" to R.id.nav_tablero
        )
        @Volatile private var leida: Guia? = null
        fun de(c: Context): Guia = leida ?: Guia(c.resources.openRawResource(R.raw.guia).bufferedReader().use { it.readText() }).also { leida = it }

        private fun alcanza(rol: String, jefatura: Boolean) = rol.isEmpty() || jefatura
        private fun normal(t: String) = Normalizer.normalize(t, Normalizer.Form.NFD).lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        private fun <T> JSONArray.cada(de: (JSONObject) -> T) = List(length()) { de(getJSONObject(it)) }
    }
}
