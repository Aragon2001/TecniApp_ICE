package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculoLogEntity
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.tasks.await

private const val VEHICULOS_URL = "https://tecniapp-ice-datosgenerales.firebaseio.com/"
private const val VEHICULOS_PATH = "vehiculos"
private const val VEHICULO_ETM_PATH = "vehiculo_etm"

/** Registro diario del vehículo (ETM), en pausa. Lo demás del vehículo está en `VehiculoRepository`. */
class FirebaseVehicleDataSource {

    private val vehiculosRef =
        FirebaseDatabase.getInstance(VEHICULOS_URL).reference.child(VEHICULOS_PATH)
    private val etmRef =
        FirebaseDatabase.getInstance(VEHICULOS_URL).reference.child(VEHICULO_ETM_PATH)

    // ─── PUSH LOGS ────────────────────────────────────────────────────────────
    /**
     * Sube los registros diarios y devuelve los que quedaron arriba:
     * `vehiculo_etm/{vehículo}/{fecha}/apertura` y `.../cierre`, separados para que ninguno pise al otro.
     */
    suspend fun subirRegistros(logs: List<VehiculoLogEntity>): List<VehiculoLogEntity> {
        if (logs.isEmpty()) return logs
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)

        logs.forEach { log ->
            val vehiculoId     = log.vehiculoId
            // La fecha del registro, no la de hoy: cerrar el ETM de ayer lo anotaba en el día de hoy.
            val fechaIso       = extractString(log.payloadJson, "fecha")
                ?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }
                ?: fmt.format(java.util.Date(log.timestamp))
            val tecnico        = extractString(log.payloadJson, "registradoPor")
            val observacion    = extractString(log.payloadJson, "observaciones")
            val cerrado        = extractBoolean(log.payloadJson, "cerrado") ?: false
            val kmFinal        = extractDouble(log.payloadJson, "kmFinal")
            val actividad      = extractString(log.payloadJson, "actividad")
            val cuenta         = extractString(log.payloadJson, "cuenta")
            val numeroCaso     = extractString(log.payloadJson, "numeroCaso")
            val lugar          = extractString(log.payloadJson, "lugar")
            val horasLaboradas = extractInt(log.payloadJson, "horasLaboradas")
            val combustible    = extractString(log.payloadJson, "combustible")

            when (log.tipo.uppercase()) {

                // ── ETM: apertura y cierre como subnodos distintos ───────────
                "DIARIO" -> {
                    if (cerrado && kmFinal != null) {
                        val cierrePayload = mutableMapOf<String, Any>(
                            "creadoEn" to log.timestamp,
                            "kmFinal"  to kmFinal,
                            "cerrado"  to true
                        )
                        actividad?.let      { cierrePayload["actividad"]      = it }
                        cuenta?.let         { cierrePayload["cuenta"]         = it }
                        numeroCaso?.let     { cierrePayload["numeroCaso"]     = it }
                        lugar?.let          { cierrePayload["lugar"]          = it }
                        horasLaboradas?.let { cierrePayload["horasLaboradas"] = it }
                        observacion?.let    { cierrePayload["observacion"]    = it }
                        tecnico?.let        { cierrePayload["tecnico"]        = it }
                        etmRef.child(vehiculoId).child(fechaIso).child("cierre")
                            .updateChildren(cierrePayload).awaitRtdb()

                        // El diálogo de ETM decide si hay un cierre pendiente leyendo `apertura`.
                        etmRef.child(vehiculoId).child(fechaIso).child("apertura")
                            .updateChildren(mapOf<String, Any>("cerrado" to true)).awaitRtdb()

                        // Actualizar registroCerrado en nodo padre para consultas rápidas
                        vehiculosRef.child(vehiculoId).updateChildren(
                            mapOf("registroCerrado" to true, "updatedAt" to log.timestamp)
                        ).awaitRtdb()

                    } else {
                        val aperturaPayload = mutableMapOf<String, Any>(
                            "creadoEn"  to log.timestamp,
                            "kmInicio"  to (log.km ?: 0.0),
                            "cerrado"   to false
                        )
                        tecnico?.let     { aperturaPayload["tecnico"]     = it }
                        observacion?.let { aperturaPayload["observacion"] = it }
                        combustible?.let { aperturaPayload["combustible"] = it }
                        log.km?.let      { aperturaPayload["km"]          = it }
                        etmRef.child(vehiculoId).child(fechaIso).child("apertura")
                            .updateChildren(aperturaPayload).awaitRtdb()
                    }
                }
            }
        }
        return logs
    }

    /**
     * Lee vehiculo_etm/{vehiculoId} y reconstruye el JSON de registros diarios
     * en el formato de RegistroDiarioVehiculo.
     *
     * Soporta:
     *   - Formato nuevo: {fecha}/apertura + {fecha}/cierre como subnodos
     *   - Formato legacy plano: {fecha}/{km, kmInicio, …} directamente
     */
    suspend fun pullRegistrosDiariosJson(vehiculoId: String): String? {
        val etmSnap = etmRef.child(vehiculoId).get().await()
        if (!etmSnap.exists()) return null

        val registros = mutableListOf<org.json.JSONObject>()

        for (fechaSnap in etmSnap.children) {
            val fecha = fechaSnap.key ?: continue

            val aperturaSnap = fechaSnap.child("apertura")
            val cierreSnap   = fechaSnap.child("cierre")
            val esFlatLegacy = !aperturaSnap.exists() && !cierreSnap.exists()

            val kmInicio: Double
            val kmFinal: Double?
            val cerrado: Boolean
            val creadoEn: Long
            val tecnico: String?
            val observacion: String?
            val combustible: String?
            val actividad: String?
            val cuenta: String?
            val numeroCaso: String?
            val lugar: String?
            val horasLaboradas: Int?

            if (esFlatLegacy) {
                kmInicio       = fechaSnap.child("kmInicio").getValue(Double::class.java) ?: 0.0
                kmFinal        = fechaSnap.child("kmFin").getValue(Double::class.java)
                cerrado        = fechaSnap.child("cerrado").getValue(Boolean::class.java) ?: false
                creadoEn       = fechaSnap.child("createdAt").getValue(Long::class.java) ?: 0L
                tecnico        = fechaSnap.child("tecnico").getValue(String::class.java)
                observacion    = fechaSnap.child("observacion").getValue(String::class.java)
                combustible    = null
                actividad      = null
                cuenta         = null
                numeroCaso     = null
                lugar          = null
                horasLaboradas = null
            } else {
                kmInicio       = aperturaSnap.child("kmInicio").getValue(Double::class.java)
                    ?: aperturaSnap.child("km").getValue(Double::class.java) ?: 0.0
                kmFinal        = cierreSnap.child("kmFinal").getValue(Double::class.java)
                    ?: aperturaSnap.child("kmFinal").getValue(Double::class.java)
                cerrado        = cierreSnap.child("cerrado").getValue(Boolean::class.java)
                    ?: aperturaSnap.child("cerrado").getValue(Boolean::class.java) ?: false
                creadoEn       = aperturaSnap.child("creadoEn").getValue(Long::class.java) ?: 0L
                tecnico        = aperturaSnap.child("tecnico").getValue(String::class.java)
                observacion    = cierreSnap.child("observacion").getValue(String::class.java)
                    ?: aperturaSnap.child("observacion").getValue(String::class.java)
                combustible    = aperturaSnap.child("combustible").getValue(String::class.java)
                actividad      = cierreSnap.child("actividad").getValue(String::class.java)
                cuenta         = cierreSnap.child("cuenta").getValue(String::class.java)
                numeroCaso     = cierreSnap.child("numeroCaso").getValue(String::class.java)
                lugar          = cierreSnap.child("lugar").getValue(String::class.java)
                horasLaboradas = cierreSnap.child("horasLaboradas").getValue(Int::class.java)
            }

            val obj = org.json.JSONObject()
            obj.put("fecha",        fecha)
            obj.put("valorInicial", kmInicio)
            obj.put("cerrado",      cerrado)
            obj.put("registradoEn", creadoEn)
            kmFinal?.let        { obj.put("valorFinal",      it) }
            tecnico?.let        { obj.put("registradoPor",   it) }
            observacion?.let    { obj.put("observaciones",   it) }
            combustible?.let    { obj.put("combustible",     it) }
            actividad?.let      { obj.put("actividad",       it) }
            cuenta?.let         { obj.put("cuenta",          it) }
            numeroCaso?.let     { obj.put("numeroCaso",      it) }
            lugar?.let          { obj.put("lugar",           it) }
            horasLaboradas?.let { obj.put("horasLaboradas",  it) }

            registros.add(obj)
        }

        if (registros.isEmpty()) return null
        registros.sortByDescending { it.optString("fecha") }
        val array = org.json.JSONArray()
        registros.forEach { array.put(it) }
        return array.toString()
    }

    // ─── HELPERS PRIVADOS ────────────────────────────────────────────────────
    private fun extractString(json: String, key: String): String? = runCatching {
        org.json.JSONObject(json).optString(key).takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun extractDouble(json: String, key: String): Double? = runCatching {
        org.json.JSONObject(json).optDouble(key).takeIf { !it.isNaN() }
    }.getOrNull()

    private fun extractBoolean(json: String, key: String): Boolean? = runCatching {
        if (org.json.JSONObject(json).has(key))
            org.json.JSONObject(json).getBoolean(key)
        else null
    }.getOrNull()

    private fun extractInt(json: String, key: String): Int? = runCatching {
        val v = org.json.JSONObject(json).optInt(key, -1)
        if (v > 0) v else null
    }.getOrNull()
}