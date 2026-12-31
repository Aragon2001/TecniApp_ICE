package com.Arasoftsolutions.tecniapp_ice.ui.luminarias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaEstado
import com.Arasoftsolutions.tecniapp_ice.Database.entities.LuminariaReparacionEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.HorasDeCaso
import com.Arasoftsolutions.tecniapp_ice.ui.averias.TecnicosSerializer
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.RedDeCalles.metros
import java.text.Normalizer
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId

typealias Luminaria = LuminariaReparacionEntity

val Luminaria.reparada: Boolean get() = LuminariaEstado.fromRaw(estado) == LuminariaEstado.REPARADA
val Luminaria.funcionaba: Boolean get() = resultado == ReglasLuminaria.FUNCIONABA
fun Luminaria.materiales(): List<LuminariaMaterialUso> = LuminariaMaterialSerializer.fromJson(materialesJson)

enum class Falla(val texto: String) { APAGADA("Apagada"), INTERMITENTE("Intermitente"), DE_DIA("Encendida de día"), DANADA("Dañada o caída"), OTRA("Otra") }

/** Cómo terminó la visita: las dos primeras cierran el reporte. */
enum class Resultado(val texto: String) { REPARADA("Reparada"), FUNCIONABA("Estaba funcionando"), PENDIENTE("No se pudo reparar") }

enum class AccionLuminaria(val titulo: String, val boton: String) {
    VER("Detalle de luminaria", "Cerrar"), CREAR("Nueva luminaria", "Guardar"), REPORTE("Editar reporte", "Guardar reporte"),
    ATENDER("Atender luminaria", "Guardar atención"), CORREGIR("Corregir reparación", "Guardar cambios")
}

/** La lámpara que quedó. [codigo] es el del mapa del ICE: L91120 es LED de 91 a 120 W. */
data class LamparaInstalada(val codigo: String, val numero: String = "")
val Luminaria.instalada: LamparaInstalada? get() = runCatching { org.json.JSONObject(instaladaJson.orEmpty()).let { o -> LamparaInstalada(o.getString("codigo"), o.optString("numero")).takeIf { it.codigo.isNotEmpty() } } }.getOrNull()
/** Una luminaria ubicada en la ruta: su orden y los metros desde la parada anterior. */
data class Parada(val orden: Int, val metros: Double, val punto: Coordenada)

data class QuienLuminaria(val nombre: String, val cedula: String, val esJefatura: Boolean, val vehiculo: Int?, /** Lo que le permite su jefatura. */ val puede: Boolean = true)
data class PermisosLuminaria(val editaReporte: Boolean, val atiende: Boolean, val corrige: Boolean, val elimina: Boolean)
enum class CampoLuminaria { LOCALIZACION, EJECUTOR, DIA, INICIO, FIN, MOTIVO, CANTIDAD }
class DatosLuminaria(val localizacion: String, val cantidad: String, val ejecutor: String, val inicio: Int?, val fin: Int?, val motivo: String, val resultado: Resultado, val dia: LocalDate)
class ValidacionLuminaria(val errores: Map<CampoLuminaria, String>, val inicio: Long?, val fin: Long?)

class FilaMachote(val hoja: String, val numero: Int, val fila: Map<String, String>)
data class LeidaMachote(val localizacion: String, val cantidad: Int, val falla: String?, val cliente: String, val contacto: String, val observaciones: String, val vehiculo: Int)
class RevisionMachote(val nuevas: List<LeidaMachote>, val completadas: List<Luminaria>, val repetidas: Int, val errores: List<String>)

/** Reglas de luminarias: las mismas que `logica/luminarias.ts` en la web. Cambiar las dos a la vez. */
object ReglasLuminaria {
    const val FUNCIONABA = "FUNCIONABA"
    val MOTIVOS = listOf("Falta material", "Necesita canasta o grúa", "Sin tensión en la red", "No se encontró la lámpara", "Sin acceso al lugar", "Otro")
    val COLUMNAS = listOf("Localización", "Cantidad", "Falla", "Cliente", "Contacto", "Observaciones", "Camión")

    fun plano(v: String): String = Normalizer.normalize(v, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
    fun normalizar(v: String?): String = plano(v.orEmpty()).replace(Regex("[^a-z0-9]"), "")
    fun nombreFalla(f: String?): String = Falla.entries.firstOrNull { it.name == f }?.texto.orEmpty()

    /** La jefatura lleva los reportes; el técnico, las reparaciones. Los dos corrigen lo ya reparado: el técnico, solo lo suyo. */
    fun permisos(l: Luminaria, yo: QuienLuminaria): PermisosLuminaria {
        if (!yo.puede) return PermisosLuminaria(editaReporte = false, atiende = false, corrige = false, elimina = false)
        val suya = TecnicosSerializer.fromJson(l.tecnicosJson).any { t -> if (!t.cedula.isNullOrBlank() && yo.cedula.isNotBlank()) t.cedula == yo.cedula else normalizar(t.nombre) == normalizar(yo.nombre) } ||
            normalizar(l.ejecutorNombre) == normalizar(yo.nombre)
        return PermisosLuminaria(
            editaReporte = !l.reparada && yo.esJefatura, atiende = !l.reparada && yo.vehiculo != null,
            corrige = l.reparada && (yo.esJefatura || suya || (yo.vehiculo != null && l.vehiculoId == yo.vehiculo)), elimina = !l.reparada && yo.esJefatura
        )
    }

    /** Nueve y once dígitos: Excel quitó el cero inicial. Vacío si no llega a pueblo, calle y poste. */
    fun localizacion(v: String): String {
        val d = v.filter(Char::isDigit).take(12)
        return if (d.length < 9) "" else d.padStart(if (d.length > 10) 12 else 10, '0')
    }

    /** Pueblo, calle y poste: dos reportes del mismo poste son el mismo trabajo. */
    fun poste(v: String): String = localizacion(v).take(10)
    fun verPoste(v: String): String {
        val d = localizacion(v)
        return if (d.isEmpty()) v else listOf(d.take(4), d.substring(4, 7), d.substring(7, 10), d.drop(10)).filter { it.isNotEmpty() }.joinToString("-")
    }
    fun contactos(v: String?): List<String> = v.orEmpty().split(Regex("[\\n,;/]")).map { it.replace(Regex("[^\\d+]"), "") }.filter { it.isNotEmpty() }.distinct()

    private val numeros = listOf("una", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez")
    private val contadas = Regex("\\b(\\d{1,2}|un|una|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez)\\s+(?:lampara|luminaria|luz|luces|bombillo|foco)")

    /** «Dos lámparas malas» → 2 apagadas. Sirve para los reportes viejos y los del archivo, que lo traen escrito. */
    fun leerReporte(texto: String?): Pair<Int, String?> {
        val t = plano(texto.orEmpty())
        val n = contadas.find(t)?.groupValues?.get(1)?.let { it.toIntOrNull() ?: (numeros.indexOf(if (it == "un") "una" else it) + 1) } ?: 1
        val falla = when {
            Regex("intermit|parpade|titila").containsMatchIn(t) -> Falla.INTERMITENTE
            Regex("de dia|todo el dia|encendida|prendida").containsMatchIn(t) -> Falla.DE_DIA
            Regex("caid|quebrad|golpead|danada|colgando").containsMatchIn(t) -> Falla.DANADA
            Regex("mala|quemada|apagada|no enciende|no prende|sin luz").containsMatchIn(t) -> Falla.APAGADA
            else -> null
        }
        return n.coerceIn(1, 99) to falla?.name
    }

    /** Completa los reportes de versiones anteriores, que traían la cantidad y la falla en las observaciones. */
    fun leida(l: Luminaria): Luminaria {
        val (cantidad, falla) = leerReporte(l.observaciones)
        val base = l.copy(cantidad = l.cantidad.takeIf { it > 0 } ?: cantidad, falla = l.falla?.ifBlank { null } ?: falla)
        // En las pendientes anteriores, el ejecutor era quien cargó el reporte.
        return if (l.reparada) base else base.copy(creadoPor = l.creadoPor?.ifBlank { null } ?: l.ejecutorNombre.ifBlank { null }, ejecutorNombre = "", ejecutorCedula = null)
    }

    private const val DIA = 86_400_000L
    private const val REINCIDE = 90 * DIA
    private const val JUNTAS = 3
    fun dias(desde: Long, hasta: Long = System.currentTimeMillis()): Int = ((hasta - desde) / DIA).toInt().coerceAtLeast(0)

    /** La última vez que se reparó ese poste en los 90 días anteriores al reporte. */
    fun reparadaAntes(l: Luminaria, todas: List<Luminaria>): Luminaria? {
        val k = poste(l.localizacion)
        if (k.isEmpty()) return null
        return todas.filter { x -> x.id != l.id && x.reparada && poste(x.localizacion) == k && x.fechaReparacion?.let { it <= l.fechaRegistro && l.fechaRegistro - it < REINCIDE } == true }.maxByOrNull { it.fechaReparacion!! }
    }

    /** Varias lámparas en la misma calle suelen ser el circuito o la fotocelda, no los bombillos. */
    fun mismaCalle(l: Luminaria, todas: List<Luminaria>): Int {
        val k = poste(l.localizacion).take(7)
        if (k.isEmpty() || l.reparada) return 0
        return todas.filter { !it.reparada && poste(it.localizacion).startsWith(k) }.sumOf { it.cantidad.coerceAtLeast(1) }.takeIf { it >= JUNTAS } ?: 0
    }

    /** Los otros reportes pendientes de la calle, en el orden en que se recorren los postes. */
    fun deLaCalle(l: Luminaria, todas: List<Luminaria>): List<Luminaria> {
        val k = poste(l.localizacion).take(7)
        return if (k.isEmpty()) emptyList() else todas.filter { it.id != l.id && !it.reparada && poste(it.localizacion).startsWith(k) }.sortedBy { poste(it.localizacion) }
    }

    // ─── La lámpara que se instala ──

    /** Tipos y potencias del formulario del ICE, con los códigos del mapa. */
    val TIPOS_DE_LAMPARA = listOf(
        Triple("L", "LED", listOf("3090", "91120", "121180")), Triple("A", "Abierta", listOf("100")), Triple("C", "Cerrada", listOf("150", "175", "250")),
        Triple("R", "Reflector", listOf("400", "500", "1000", "1500")), Triple("D", "Decorativa", listOf("100", "150", "175", "250", "3090", "91120", "121180"))
    )
    fun potenciasDe(tipo: String): List<String> = TIPOS_DE_LAMPARA.firstOrNull { it.first == tipo }?.third.orEmpty()
    fun instaladaJson(i: LamparaInstalada?): String? = i?.let { org.json.JSONObject().put("codigo", it.codigo).put("numero", it.numero).toString() }
    fun verInstalada(i: LamparaInstalada): String = PostesRed.verLampara(i.codigo) + if (i.numero.isEmpty()) "" else ", n.° ${i.numero}"

    /** Las lámparas del poste después de cambiar [n] de [quitada]. Si el mapa no la tenía, se cambian las primeras. */
    fun trasElCambio(actuales: List<String>, quitada: String, nueva: String, n: Int): List<String> {
        val quedan = actuales.toMutableList()
        repeat(n) { if (quedan.isNotEmpty()) quedan.removeAt(quedan.indexOf(quitada).coerceAtLeast(0)) }
        return List(n) { nueva } + quedan
    }

    // ─── Orden de la ruta ──

    /** El recorrido más corto desde [desde]: el más cercano cada vez, y luego se deshacen los cruces y se acomodan las que quedaron lejos. */
    fun <T> ordenarRuta(desde: Coordenada, paradas: List<Pair<T, Coordenada>>): List<Pair<T, Coordenada>> {
        val faltan = paradas.toMutableList()
        val r = ArrayList<Pair<T, Coordenada>>()
        var p = desde
        while (faltan.isNotEmpty()) {
            val x = faltan.minBy { metros(p, it.second) }
            faltan.remove(x); r += x; p = x.second
        }
        if (r.size > 150) return r
        var vueltas = 0
        var mejora = true
        while (mejora && vueltas++ < 30) {
            mejora = false
            for (i in 0 until r.size - 1) for (j in i + 1 until r.size) {
                val a = if (i > 0) r[i - 1].second else desde
                val z = r.getOrNull(j + 1)?.second
                fun hasta(x: Coordenada) = z?.let { metros(x, it) } ?: 0.0
                if (metros(a, r[j].second) + hasta(r[i].second) < metros(a, r[i].second) + hasta(r[j].second) - 0.5) { r.subList(i, j + 1).reverse(); mejora = true }
            }
            for (i in r.indices) {
                val x = r.removeAt(i)
                fun costo(k: Int): Double {
                    val a = if (k > 0) r[k - 1].second else desde
                    val z = r.getOrNull(k)?.second
                    return metros(a, x.second) + if (z == null) 0.0 else metros(x.second, z) - metros(a, z)
                }
                var k = i
                for (j in 0..r.size) if (costo(j) < costo(k) - 0.5) k = j
                if (k != i) mejora = true
                r.add(k, x)
            }
        }
        return r
    }

    /** Google Maps recibe hasta nueve paradas y el destino. */
    fun enlaceDeRuta(paradas: List<Coordenada>): String {
        val p = paradas.take(10).map { String.format(java.util.Locale.US, "%.6f,%.6f", it.lat, it.lng) }
        return "https://www.google.com/maps/dir/?api=1&destination=${p.last()}" + (if (p.size > 1) "&waypoints=" + p.dropLast(1).joinToString("%7C") else "") + "&travelmode=driving"
    }

    fun pendienteEn(todas: List<Luminaria>, localizacion: String): Luminaria? =
        poste(localizacion).ifEmpty { null }?.let { k -> todas.firstOrNull { !it.reparada && poste(it.localizacion) == k } }

    /** [vehiculo]: nulo para toda la agencia. Lo que no tiene camión lo ven todos. */
    fun filtrar(ls: List<Luminaria>, busca: String, vehiculo: Int?, antiguas: Boolean): Pair<List<Luminaria>, List<Luminaria>> {
        val q = busca.filter(Char::isDigit)
        val (hechas, pendientes) = ls.filter { (vehiculo == null || it.vehiculoId == vehiculo || (!it.reparada && it.vehiculoId == 0)) && q in localizacion(it.localizacion) }.partition { it.reparada }
        val ruta = compareBy<Luminaria> { poste(it.localizacion) }
        return pendientes.sortedWith(if (antiguas) compareBy<Luminaria> { it.fechaRegistro }.then(ruta) else ruta) to hechas.sortedByDescending { it.fechaReparacion ?: 0 }
    }

    /** [visita]: el técnico estuvo ahí. Al crear un reporte que queda pendiente no se pide motivo. Una hora que aún no llega se rechaza: nunca se pasa sola a otro día. */
    fun validar(d: DatosLuminaria, visita: Boolean, ahora: Long, zona: ZoneId): ValidacionLuminaria {
        val e = linkedMapOf<CampoLuminaria, String>()
        if (localizacion(d.localizacion).isEmpty()) e[CampoLuminaria.LOCALIZACION] = if (d.localizacion.isBlank()) "Ingresa la localización." else "Faltan dígitos: pueblo, calle y poste son 10."
        if (d.cantidad.toIntOrNull() !in 1..99) e[CampoLuminaria.CANTIDAD] = "Indica cuántas lámparas son."
        if (!visita) return ValidacionLuminaria(e, null, null)
        if (d.resultado == Resultado.PENDIENTE) {
            if (d.motivo.isBlank()) e[CampoLuminaria.MOTIVO] = "Indica por qué queda pendiente."
            return ValidacionLuminaria(e, null, null)
        }
        if (d.ejecutor.isBlank()) e[CampoLuminaria.EJECUTOR] = "Indica quién hizo la reparación."
        if (d.dia > Instant.ofEpochMilli(ahora).atZone(zona).toLocalDate()) {
            e[CampoLuminaria.DIA] = "Ese día aún no ha llegado."
            return ValidacionLuminaria(e, null, null)
        }
        if (d.inicio == null) {
            e[CampoLuminaria.INICIO] = "Ingresa la hora de inicio."
            return ValidacionLuminaria(e, null, null)
        }
        val inicio = d.dia.atTime(d.inicio / 60, d.inicio % 60).atZone(zona).toInstant().toEpochMilli()
        if (inicio > ahora + 300_000) {
            e[CampoLuminaria.INICIO] = "Esa hora aún no ha llegado. Revisa el día."
            return ValidacionLuminaria(e, null, null)
        }
        val fin = d.fin?.let { HorasDeCaso.posterior(it, inicio, ahora, zona) }?.takeIf { it > inicio }
        if (fin == null) e[CampoLuminaria.FIN] = d.fin?.let { HorasDeCaso.motivo(it, inicio, ahora, zona) } ?: "Ingresa la hora final."
        return ValidacionLuminaria(e, inicio, fin)
    }

    /** Revisa el archivo entero antes de guardar nada. Admite también el formato anterior, con una hoja por camión. */
    fun revisarMachote(filas: List<FilaMachote>, actuales: List<Luminaria>, camion: (String) -> Int?): RevisionMachote {
        val vistas = LinkedHashMap<String, LeidaMachote>()
        val completadas = LinkedHashMap<Long, Luminaria>()
        val errores = mutableListOf<String>()
        var repetidas = 0
        fun con(a: String?, b: String): String? = a?.ifBlank { null } ?: b.ifBlank { null }
        for (f in filas) {
            if (f.fila.values.all { it.isBlank() }) continue
            fun de(vararg t: String) = f.fila.entries.firstOrNull { (k, _) -> t.any { it in normalizar(k) } }?.value?.trim().orEmpty()
            val escrita = de("localizacion")
            val donde = "Hoja ${f.hoja}, fila ${f.numero}"
            val loc = localizacion(escrita)
            if (loc.isEmpty()) {
                errores += "$donde: " + if (escrita.isEmpty()) "falta la localización." else "la localización «$escrita» no tiene 10 dígitos."
                continue
            }
            val placa = de("camion", "placa", "vehiculo")
            val v = if (placa.isEmpty()) camion(f.hoja) else camion(placa)
            if (placa.isNotEmpty() && v == null) {
                errores += "$donde: el camión $placa no es de esta agencia."
                continue
            }
            val observaciones = de("observacion")
            val (cantidad, dicha) = leerReporte(observaciones)
            val escritaFalla = normalizar(de("falla"))
            val x = LeidaMachote(
                loc, (de("cantidad").toDoubleOrNull()?.toInt()?.takeIf { it > 0 } ?: cantidad).coerceAtMost(99),
                Falla.entries.firstOrNull { escritaFalla.isNotEmpty() && normalizar(it.texto).startsWith(escritaFalla) }?.name ?: dicha, de("cliente"), de("contacto", "telefono"), observaciones, v ?: 0
            )
            val k = poste(loc)
            val previa = vistas[k]
            val ya = pendienteEn(actuales, loc)?.let { completadas[it.id] ?: it }
            when {
                previa != null -> {
                    repetidas++
                    vistas[k] = previa.copy(
                        cliente = previa.cliente.ifEmpty { x.cliente }, contacto = previa.contacto.ifEmpty { x.contacto },
                        observaciones = previa.observaciones.ifEmpty { x.observaciones }, vehiculo = if (previa.vehiculo != 0) previa.vehiculo else x.vehiculo
                    )
                }
                ya != null -> {
                    val completa = ya.copy(
                        cliente = con(ya.cliente, x.cliente), contacto = con(ya.contacto, x.contacto), observaciones = con(ya.observaciones, x.observaciones),
                        vehiculoId = if (ya.vehiculoId != 0) ya.vehiculoId else x.vehiculo
                    )
                    if (completa != ya) completadas[ya.id] = completa else repetidas++
                }
                else -> vistas[k] = x
            }
        }
        return RevisionMachote(vistas.values.toList(), completadas.values.toList(), repetidas, errores)
    }
}
