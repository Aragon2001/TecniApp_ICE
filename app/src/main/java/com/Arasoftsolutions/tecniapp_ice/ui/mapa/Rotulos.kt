package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Poste

/** Cómo se escriben las localizaciones y los postes. Mismas reglas que `logica/rotulos.ts` en la web: cambiar las dos a la vez. */
object ReglasRotulo {
    /** Con guiones, como en el mapa del ICE. */
    fun codigo(localizacion: String?): String {
        val d = localizacion.orEmpty().filter(Char::isDigit)
        if (d.length < 10) return ""
        return listOf(d.substring(0, 4), d.substring(4, 7), d.substring(7, 10), d.drop(10)).filter { it.isNotEmpty() }.joinToString("-")
    }

    fun dePoste(pueblo: String, p: Poste): String = codigo(pueblo + p.codigo.take(6) + p.codigo.drop(6).ifEmpty { "00" })

    /** «LED 91 - 120 W», «100 W», «25 kVA» */
    fun notaDePoste(p: Poste): String {
        val rangos = mapOf("3090" to "30 - 90", "91120" to "91 - 120", "121180" to "121 - 180")
        val luces = p.lamparas.filter { (it.drop(1).toIntOrNull() ?: 0) > 0 }
            .map { (if (it[0] == 'L') "LED " else "") + (rangos[it.drop(1)] ?: it.drop(1)) + " W" }
        val trafos = p.equipos.filter { it[0] == 'T' && it.length > 1 }.map { "${it.drop(1)} kVA" }
        return (luces + trafos).distinct().joinToString(", ")
    }
}
