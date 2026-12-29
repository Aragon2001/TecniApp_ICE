package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.CuadrosRed

/** [poste]: su localización, si se conoce. [antes]: el equipo que queda antes, hacia la subestación. */
data class Proteccion(val clave: String, val nombre: String, val tipo: String, val lat: Double, val lng: Double, val poste: String, val antes: Int?) {
    val titulo: String get() = "${TIPO[tipo] ?: "Recloser"} ${nombre.lowercase().replace(Regex("(^|[\\s-])(\\p{L})")) { it.value.uppercase() }}"
    private companion object { val TIPO = mapOf("S" to "Subestación", "R" to "Recloser", "C" to "Seccionalizador") }
}
data class RecloserComun(val equipo: Proteccion, val otras: Int) {
    val aviso: String get() = if (otras == 1) "Esta avería y otra dependen del mismo equipo. Revísalo primero." else "Esta avería y otras $otras dependen del mismo equipo. Revísalo primero."
}

/** Qué recloser protege cada sección de la red, según el mapa del ICE. Mismas reglas que `logica/protecciones.ts` en la web: cambiar las dos. */
class Protecciones(val equipos: List<Proteccion>, val secciones: Map<String, Int>) {
    /** Del equipo que protege la sección hasta la subestación. */
    fun cadena(seccion: String): List<Proteccion> {
        val l = mutableListOf<Proteccion>()
        var i = secciones[seccion.trim()]
        while (i != null) {
            val x = equipos.getOrNull(i) ?: break
            if (x in l) break
            l += x
            i = x.antes
        }
        return l
    }

    /** El de esa sección, sin contar la subestación: si no hay otro, es todo el circuito. */
    fun recloser(seccion: String): Proteccion? = cadena(seccion).firstOrNull { it.tipo != "S" }

    /** El equipo del que dependen [a] y la mayor cantidad de las otras; con la misma cantidad, el más cercano. */
    fun comun(a: CasoDeRed, otras: List<CasoDeRed>): RecloserComun? {
        val suyas = otras.filter { a.circuito.isNotEmpty() && it.circuito == a.circuito }.map { cadena(it.seccion).toSet() }
        return cadena(a.seccion).filter { it.tipo != "S" }.map { e -> RecloserComun(e, suyas.count { e in it }) }.filter { it.otras > 0 }.maxByOrNull { it.otras }
    }

    companion object {
        val VACIAS = Protecciones(emptyList(), emptyMap())
        fun claveDe(circuito: String) = circuito.filterNot { it.isWhitespace() }
        /** «707-2 Río Frío»; sin nombre registrado, el número como viene. */
        fun conNombre(circuito: String, nombres: Map<String, String>) = nombres[claveDe(circuito)]?.let { "${claveDe(circuito)} $it" } ?: circuito

        /** `nombre,tipo,lat,lng,poste,antes|…` y en la segunda línea `sección,equipo|…`. */
        fun leer(circuito: String, t: String): Protecciones {
            fun partes(x: String?) = x.orEmpty().split('|').filter { it.isNotEmpty() }.map { it.split(',') }
            val lineas = t.split('\n')
            fun grados(x: String?) = (x?.toDoubleOrNull() ?: 0.0) / 1e5
            return Protecciones(
                partes(lineas.getOrNull(0)).mapIndexed { i, x -> Proteccion("${claveDe(circuito)}#$i", x[0], x.getOrElse(1) { "" }, grados(x.getOrNull(2)), grados(x.getOrNull(3)), x.getOrElse(4) { "" }, x.getOrNull(5)?.toIntOrNull()) },
                partes(lineas.getOrNull(1)).mapNotNull { x -> x.getOrNull(1)?.toIntOrNull()?.let { x[0] to it } }.toMap()
            )
        }

        /** Vacías donde el mapa del ICE no las trae o si no hay conexión y nunca se bajaron. */
        suspend fun de(c: Context, circuito: String): Protecciones {
            val clave = claveDe(circuito)
            return if (!clave.matches(Regex("[\\w-]+"))) VACIAS else CuadrosRed.protecciones(c, clave)?.let { leer(clave, it) } ?: VACIAS
        }
        /** Renglón de la ficha y del documento. */
        suspend fun fila(c: Context, circuito: String, seccion: String) = "Lo protege" to if (seccion.isBlank()) "" else de(c, circuito).recloser(seccion)?.titulo.orEmpty()
    }
}
