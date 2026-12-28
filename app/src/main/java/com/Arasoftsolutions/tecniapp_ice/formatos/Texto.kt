package com.Arasoftsolutions.tecniapp_ice.formatos

import android.graphics.Paint

/** Reparte el texto en los renglones que necesite, sin cortarlo: respeta los saltos y parte las palabras que no caben. */
internal fun Paint.renglones(texto: String, ancho: Float): List<String> = texto.split('\n').flatMap { parrafo ->
    val salida = mutableListOf("")
    parrafo.split(' ').filter { it.isNotEmpty() }.forEach { palabra ->
        val junta = if (salida.last().isEmpty()) palabra else "${salida.last()} $palabra"
        if (measureText(junta) <= ancho) salida[salida.lastIndex] = junta
        else {
            var resto = palabra
            if (salida.last().isEmpty()) salida.removeAt(salida.lastIndex)
            while (measureText(resto) > ancho) {
                val caben = breakText(resto, true, ancho, null).coerceAtLeast(1)
                // Un apellido compuesto se parte en el guion.
                val n = (resto.take(caben).lastIndexOf('-') + 1).takeIf { it > 1 } ?: caben
                salida += resto.take(n)
                resto = resto.drop(n)
            }
            if (resto.isNotEmpty() || salida.isEmpty()) salida += resto
        }
    }
    salida
}

/** Une las partes con punto, sin repetirlo si ya lo traían. */
internal fun frases(vararg partes: String?): String =
    partes.filterNot { it.isNullOrBlank() }.mapIndexed { i, p -> p!!.trim().let { if (i < partes.lastIndex) it.trimEnd('.') else it } }.joinToString(". ")
