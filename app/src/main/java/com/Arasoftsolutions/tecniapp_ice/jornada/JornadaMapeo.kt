package com.Arasoftsolutions.tecniapp_ice.jornada

import com.google.firebase.database.DataSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate

/** Conversión de los modelos de jornada desde y hacia JSON y Firebase. */
internal object JornadaMapeo {

    /** Firebase no admite estos caracteres en una clave. */
    fun clave(valor: String): String = valor.trim().replace(Regex("[.#$\\[\\]/]"), "_")

    fun json(p: ParametrosJornada): String = JSONObject()
        .put("entrada", p.entrada).put("salida", p.salida).put("salidaViernes", p.salidaViernes)
        .put("almuerzoInicio", p.almuerzoInicio).put("almuerzoMinutos", p.almuerzoMinutos)
        .put("diasLaborales", p.diasLaborales.sorted().joinToString(",") { it.value.toString() })
        .put("almuerzoEnAveriaEsExtra", p.almuerzoEnAveriaEsExtra)
        .put("extraMinimo", p.extraMinimo)
        .put("feriadosNacionales", p.feriadosNacionales)
        .put("feriadosPropios", p.feriadosPropios.sorted().joinToString(","))
        .put("garantiaSalida", p.garantiaSalida).put("trasladoMaximo", p.trasladoMaximo)
        .toString()

    fun parametros(json: String?): ParametrosJornada {
        val base = ParametrosJornada()
        val o = objeto(json) ?: return base
        val entrada = o.optInt("entrada", base.entrada).coerceIn(0, 1439)
        val salida = o.optInt("salida", base.salida).coerceIn(0, 1440).let { if (it > entrada) it else maxOf(base.salida, entrada) }
        val viernes = o.optInt("salidaViernes", minOf(base.salidaViernes, salida)).coerceIn(0, 1440)
        return ParametrosJornada(
            entrada = entrada,
            salida = salida,
            salidaViernes = if (viernes > entrada) viernes else salida,
            almuerzoInicio = o.optInt("almuerzoInicio", base.almuerzoInicio).coerceIn(0, 1439),
            almuerzoMinutos = o.optInt("almuerzoMinutos", base.almuerzoMinutos).coerceIn(0, 240),
            diasLaborales = if (!o.has("diasLaborales")) base.diasLaborales else
                o.optString("diasLaborales").split(',').mapNotNull { it.trim().toIntOrNull() }
                    .filter { it in 1..7 }.map(DayOfWeek::of).toSet(),
            almuerzoEnAveriaEsExtra = o.optBoolean("almuerzoEnAveriaEsExtra", base.almuerzoEnAveriaEsExtra),
            extraMinimo = o.optInt("extraMinimo", 0).coerceIn(0, 240),
            feriadosNacionales = o.optBoolean("feriadosNacionales", true),
            feriadosPropios = o.optString("feriadosPropios").split(',').mapNotNull(::fecha).toSet(),
            garantiaSalida = o.optInt("garantiaSalida", base.garantiaSalida).coerceIn(0, 480),
            trasladoMaximo = o.optInt("trasladoMaximo", base.trasladoMaximo).coerceIn(0, 180)
        )
    }

    fun json(g: Guardia): String = JSONObject()
        .put("inicio", g.inicio.toString()).put("cadaSemanas", g.cadaSemanas)
        .put("dias", g.dias).put("relevo", g.relevo).apply { g.encargado?.let { put("encargado", it) } }.toString()

    fun guardia(json: String?): Guardia? {
        val o = objeto(json) ?: return null
        val inicio = fecha(o.optString("inicio")) ?: return null
        return Guardia(
            inicio,
            o.optInt("cadaSemanas", 3).coerceIn(1, 52),
            o.optInt("dias", 7).coerceIn(1, 364),
            o.optInt("relevo", 420).coerceIn(0, 1439),
            o.optString("encargado").ifBlank { null }
        )
    }

    fun fecha(texto: String?): LocalDate? = runCatching { LocalDate.parse(texto?.trim().orEmpty()) }.getOrNull()

    /** Los nodos de configuración viajan como objetos planos: así las funciones también los leen. */
    fun mapa(json: String): Map<String, Any> = JSONObject(json).let { o -> o.keys().asSequence().associateWith(o::get) }

    fun texto(snap: DataSnapshot): String? =
        (snap.value as? Map<*, *>)?.let { m -> JSONObject(m.filterKeys { it is String }).toString() }

    fun mapa(t: TramoEntity): Map<String, Any?> = mapOf(
        "id" to t.id, "dia" to t.dia, "inicio" to t.inicio, "fin" to t.fin, "tipo" to t.tipo, "labor" to t.labor,
        "ordenSap" to t.ordenSap, "referencia" to t.referencia, "detalle" to t.detalle, "lugar" to t.lugar,
        "placa" to t.placa, "participantes" to t.participantesJson, "kmInicio" to t.kmInicio, "kmFin" to t.kmFin,
        "editado" to t.editado.takeIf { it }, "eliminado" to t.eliminado.takeIf { it }, "updatedAt" to t.updatedAt,
        "trasladoAntes" to t.trasladoAntes, "trasladoDespues" to t.trasladoDespues, "trabajo" to t.trabajoJson
    )

    fun tramo(s: DataSnapshot, uid: String): TramoEntity? {
        return TramoEntity(
            id = s.texto("id") ?: return null,
            uid = uid,
            dia = s.texto("dia")?.takeIf { fecha(it) != null } ?: return null,
            inicio = s.largo("inicio") ?: return null,
            fin = s.largo("fin"),
            tipo = s.texto("tipo") ?: TipoTramo.LABOR.name,
            labor = s.texto("labor").orEmpty(),
            ordenSap = s.texto("ordenSap"),
            referencia = s.texto("referencia"),
            detalle = s.texto("detalle"),
            lugar = s.texto("lugar"),
            placa = s.texto("placa"),
            participantesJson = s.texto("participantes"),
            kmInicio = s.decimal("kmInicio"),
            kmFin = s.decimal("kmFin"),
            editado = s.logico("editado"),
            eliminado = s.logico("eliminado"),
            updatedAt = s.largo("updatedAt") ?: 0,
            trasladoAntes = s.largo("trasladoAntes")?.toInt(),
            trasladoDespues = s.largo("trasladoDespues")?.toInt(),
            trabajoJson = s.texto("trabajo")
        )
    }

    fun mapa(c: ColaboracionEntity): Map<String, Any?> = mapOf(
        "id" to c.id, "tipo" to c.tipo, "referencia" to c.referencia, "titulo" to c.titulo, "lugar" to c.lugar,
        "placaOrigen" to c.placaOrigen, "placaDestino" to c.placaDestino, "origenUid" to c.origenUid,
        "origenNombre" to c.origenNombre, "inicio" to c.inicio, "fin" to c.fin, "pideKm" to c.pideKm,
        "pideMateriales" to c.pideMateriales, "estado" to c.estado, "respInicio" to c.respInicio, "respFin" to c.respFin,
        "respKmInicio" to c.respKmInicio, "respKmFin" to c.respKmFin, "respTecnicos" to c.respTecnicosJson,
        "respMateriales" to c.respMaterialesJson, "respDetalle" to c.respDetalle, "respNombre" to c.respNombre,
        "updatedAt" to c.updatedAt
    )

    fun colaboracion(s: DataSnapshot): ColaboracionEntity? {
        return ColaboracionEntity(
            id = s.texto("id") ?: return null,
            tipo = s.texto("tipo") ?: TipoTramo.AVERIA.name,
            referencia = s.texto("referencia") ?: return null,
            titulo = s.texto("titulo").orEmpty(),
            lugar = s.texto("lugar"),
            placaOrigen = s.texto("placaOrigen").orEmpty(),
            placaDestino = s.texto("placaDestino") ?: return null,
            origenUid = s.texto("origenUid").orEmpty(),
            origenNombre = s.texto("origenNombre").orEmpty(),
            inicio = s.largo("inicio") ?: return null,
            fin = s.largo("fin"),
            pideKm = s.logico("pideKm"),
            pideMateriales = s.logico("pideMateriales"),
            estado = s.texto("estado") ?: EstadoColaboracion.PENDIENTE.name,
            respInicio = s.largo("respInicio"),
            respFin = s.largo("respFin"),
            respKmInicio = s.decimal("respKmInicio"),
            respKmFin = s.decimal("respKmFin"),
            respTecnicosJson = s.texto("respTecnicos"),
            respMaterialesJson = s.texto("respMateriales"),
            respDetalle = s.texto("respDetalle"),
            respNombre = s.texto("respNombre"),
            pendiente = false,
            updatedAt = s.largo("updatedAt") ?: 0
        )
    }

    fun DataSnapshot.texto(campo: String): String? = child(campo).value?.toString()?.takeIf { it.isNotBlank() }
    fun DataSnapshot.largo(campo: String): Long? = (child(campo).value as? Number)?.toLong()
    fun DataSnapshot.decimal(campo: String): Double? = (child(campo).value as? Number)?.toDouble()
    fun DataSnapshot.logico(campo: String): Boolean = child(campo).value == true

    private fun objeto(json: String?): JSONObject? =
        json?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
}

/** Trazo de la firma, como listas de puntos entre 0 y 1000 para que no dependa del tamaño de pantalla. */
object Firma {
    fun aTexto(trazos: List<List<Pair<Int, Int>>>): String =
        JSONArray(trazos.map { t -> JSONArray(t.flatMap { listOf(it.first, it.second) }) }).toString()

    fun deTexto(texto: String?): List<List<Pair<Int, Int>>> = runCatching {
        val a = JSONArray(texto)
        List(a.length()) { i ->
            val t = a.getJSONArray(i)
            List(t.length() / 2) { k -> t.getInt(2 * k) to t.getInt(2 * k + 1) }
        }
    }.getOrDefault(emptyList())
}
