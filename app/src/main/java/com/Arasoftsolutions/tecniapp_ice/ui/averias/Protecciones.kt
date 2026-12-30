package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.CuadrosRed

/** [poste]: su localización, si se conoce. [antes]: el equipo que queda antes, hacia la subestación. */
data class Proteccion(val clave: String, val nombre: String, val tipo: String, val lat: Double, val lng: Double, val poste: String, val antes: Int?) {
    val titulo: String get() = "${TIPO[tipo] ?: "Recloser"} ${nombre.lowercase().replace(Regex("(^|[\\s-])(\\p{L})")) { it.value.uppercase() }}"
    private companion object { val TIPO = mapOf("S" to "Subestación", "R" to "Recloser", "C" to "Seccionalizador") }
}
data class Reconectador(val circuito: String, val nombre: String, val titulo: String, val lat: Double, val lng: Double)
/** Qué revisar primero en una posible falla común. [equipo]: el que la protege, si se sabe. */
data class Pista(val tipo: String, val titulo: String, val texto: String, val equipo: Proteccion?)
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

    /** Qué revisar primero: varias de sectores distintos del mismo equipo en poco tiempo, el equipo; si comparten sector, ese sector. ↔ `pistaDeFalla`. */
    fun pista(a: CasoDeRed, otras: List<CasoDeRed>): Pista? {
        // Solo cuentan las que entraron casi juntas: una de hace horas no debe ocultar lo que acaba de pasar.
        val cerca = otras.filter { a.circuito.isNotEmpty() && it.circuito == a.circuito && kotlin.math.abs(it.inicio - a.inicio) <= EQUIPO_MS }
        val juntas = (cerca.map { it.inicio } + a.inicio).filter { it <= a.inicio }.distinct().sorted().mapNotNull { desde ->
            val enEsas = cerca.filter { it.inicio >= desde && it.inicio <= desde + EQUIPO_MS }
            val eq = comun(a, enEsas)?.equipo ?: return@mapNotNull null
            val grupo = listOf(a) + enEsas.filter { eq in cadena(it.seccion) }
            (eq to grupo).takeIf { grupo.map { it.seccion.trim() }.filter { it.isNotEmpty() }.toSet().size >= 2 }
        }.maxByOrNull { it.second.size }
        if (juntas != null) {
            val (eq, grupo) = juntas
            val m = maxOf(1L, Math.round((grupo.maxOf { it.inicio } - grupo.minOf { it.inicio }) / 60_000.0))
            return Pista("equipo", eq.titulo, "${grupo.size} averías de ${grupo.map { it.seccion.trim() }.filter { it.isNotEmpty() }.toSet().size} sectores en ${if (m == 1L) "1 minuto" else "$m minutos"}: posiblemente abrió este equipo. Revísalo primero.", eq)
        }
        val c = comun(a, otras)
        val sector = a.seccion.trim()
        val delSector = if (sector.isEmpty()) 0 else otras.count { it.seccion.trim() == sector && (a.circuito.isEmpty() || it.circuito.isEmpty() || it.circuito == a.circuito) }
        if (delSector > 0) return Pista("sector", "Sector de la red $sector", "${if (delSector == 1) "Esta avería y otra son" else "Esta avería y otras $delSector son"} del mismo sector: posiblemente la falla está en ese sector.${c?.let { " Lo protege ${it.equipo.titulo}." }.orEmpty()}", c?.equipo)
        return c?.let { Pista("equipo", it.equipo.titulo, it.aviso, it.equipo) }
    }

    companion object {
        /** Averías de sectores distintos bajo el mismo equipo en menos de esto: posiblemente abrió el equipo. */
        const val EQUIPO_MS = 20 * 60_000L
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
        /** Los datos de una línea o un poste con el equipo que los protege, después del sector de la red. ↔ `conProteccion`. */
        fun conProteccion(r: List<Pair<String, String>>, x: Proteccion?): List<Pair<String, String>> {
            if (x == null) return r
            val i = r.indexOfFirst { it.first == "Sector de la red" }
            val fila = "Lo protege" to x.titulo
            return if (i < 0) r + fila else r.take(i + 1) + fila + r.drop(i + 1)
        }
        /** Los reconectadores de los circuitos, para el buscador del mapa. ↔ `reconectadores`. */
        fun reconectadores(p: Map<String, Protecciones>): List<Reconectador> = p.flatMap { (circuito, x) ->
            x.equipos.filter { it.tipo == "R" && it.nombre.isNotEmpty() && it.lat != 0.0 }.map { Reconectador(circuito, it.nombre, it.titulo, it.lat, it.lng) }
        }
        /** Renglón de la ficha y del documento. */
        suspend fun fila(c: Context, circuito: String, seccion: String) = "Lo protege" to if (seccion.isBlank()) "" else de(c, circuito).recloser(seccion)?.titulo.orEmpty()
    }
}
