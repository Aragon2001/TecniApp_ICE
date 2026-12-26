package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import android.content.SharedPreferences
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** [pueblos]: código del pueblo y turno en que lo atiende: `D` de día, `N` de noche, `A` siempre. */
data class Zona(val nombre: String, val diaDesde: Int = 360, val nocheDesde: Int = 1080, val pueblos: Map<String, String> = emptyMap())

/** Qué pueblos ve cada agencia de día y de noche. Misma regla en la web (`logica/zonas.ts`) y en `functions/index.js`. */
object ReglasZona {
    fun etiqueta(v: String?): String = Normalizer.normalize(v.orEmpty().trim().uppercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("[\u0300-\u036f]"), "").replace(Regex("[^A-Z0-9]+"), "_").trim('_')

    private val REGIONES = listOf(
        "norte" to "Huetar Norte", "huetar|atlantic|caribe" to "Huetar Atlántica", "pacific" to "Pacífico Central",
        "chorotega" to "Chorotega", "brunca" to "Brunca", "central" to "Central"
    ).map { Regex(it.first) to it.second }

    /** Nombre único de una región, igual que `regionCanonica` en la web. */
    fun region(v: String?): String = etiqueta(v).lowercase(Locale.ROOT).let { k -> REGIONES.firstOrNull { it.first.containsMatchIn(k) }?.second } ?: v.orEmpty().trim()

    /** Los cuatro primeros dígitos de la localización: pueblo-calle-poste-distancia. */
    fun puebloDe(localizacion: String?): String {
        val d = localizacion.orEmpty().filter(Char::isDigit)
        return if (d.length !in 9..12) "" else d.padStart(if (d.length > 10) 12 else 10, '0').take(4)
    }

    fun turnoDe(z: Zona, ms: Long): String {
        val minuto = Math.floorMod(Math.floorDiv(ms - 6 * 3_600_000L, 60_000L), 1440L).toInt()
        val esDia = if (z.diaDesde <= z.nocheDesde) minuto >= z.diaDesde && minuto < z.nocheDesde else minuto >= z.diaDesde || minuto < z.nocheDesde
        return if (esDia) "D" else "N"
    }

    /** Si ninguna agencia tiene ese pueblo en el turno, la que puso el ICE: nunca queda sin quien la vea. */
    fun agenciasQueAtienden(agencia: String, pueblo: String, zonas: Map<String, Zona>, ms: Long): List<String> {
        val suya = etiqueta(agencia)
        val atienden = if (pueblo.isEmpty()) emptyList() else zonas.filter { (_, z) -> z.pueblos[pueblo].let { it == "A" || it == turnoDe(z, ms) } }.keys.toList()
        if (atienden.isEmpty()) return listOf(suya)
        return if (zonas[suya]?.pueblos.isNullOrEmpty()) (listOf(suya) + atienden).distinct() else atienden
    }
}

/** Copia en el teléfono de las zonas que configura la jefatura. */
object ZonasAtencion {
    private const val PREFS = "zonas_atencion"
    private const val CLAVE = "zonas"
    private var prefs: SharedPreferences? = null
    private val estado = MutableStateFlow<Map<String, Zona>>(emptyMap())
    val zonas: StateFlow<Map<String, Zona>> = estado
    private val nodo get() = FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/").getReference("zonas")

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        estado.value = runCatching { leer(JSONObject(prefs?.getString(CLAVE, null) ?: "{}")) }.getOrDefault(emptyMap())
    }

    suspend fun actualizar() {
        val json = JSONObject(nodo.get().awaitRtdb(15_000L).value as? Map<*, *> ?: emptyMap<String, Any>())
        guardarLocal(leer(json))
    }

    /** Guarda la zona para todos; vuelve cuando el servidor la tiene. */
    suspend fun guardar(z: Zona, uid: String) {
        nodo.child(ReglasZona.etiqueta(z.nombre)).setValue(
            mapOf("nombre" to z.nombre, "diaDesde" to z.diaDesde, "nocheDesde" to z.nocheDesde, "pueblos" to z.pueblos.ifEmpty { null }, "actualizadaPor" to uid, "updatedAt" to ServerValue.TIMESTAMP)
        ).awaitRtdb(15_000L)
        guardarLocal(estado.value + (ReglasZona.etiqueta(z.nombre) to z))
    }

    /** Agencias que ven la avería. Una cerrada es de quien la veía cuando empezó. */
    fun atienden(a: AveriaEntity, ahora: Long = System.currentTimeMillis()): List<String> {
        val cerrada = Estado.fromLabel(a.estado).let { it == Estado.RESUELTA || it == Estado.ANULADA }
        return ReglasZona.agenciasQueAtienden(a.nombreAgencia?.ifBlank { null } ?: a.agencia?.ifBlank { null } ?: a.agenciaTag, ReglasZona.puebloDe(a.localizacionEfectiva()), estado.value, if (cerrada) a.fechaInicioMillis else ahora)
    }

    private fun guardarLocal(z: Map<String, Zona>) {
        if (z == estado.value) return
        val json = JSONObject()
        z.forEach { (k, v) -> json.put(k, JSONObject().put("nombre", v.nombre).put("diaDesde", v.diaDesde).put("nocheDesde", v.nocheDesde).put("pueblos", JSONObject(v.pueblos))) }
        prefs?.edit()?.putString(CLAVE, json.toString())?.apply()
        estado.value = z
    }

    private fun leer(json: JSONObject): Map<String, Zona> = json.keys().asSequence().mapNotNull { k ->
        val z = json.optJSONObject(k) ?: return@mapNotNull null
        val p = z.optJSONObject("pueblos")
        k to Zona(z.optString("nombre").ifEmpty { k }, z.optInt("diaDesde", 360), z.optInt("nocheDesde", 1080), p?.keys()?.asSequence()?.associateWith { p.optString(it) }.orEmpty())
    }.toMap()
}

/** Datos del servicio según la red eléctrica: `l` localización, `d` señas, `m` medidor, `s` sección. */
fun AveriaEntity.deRed(campo: String): String = redJson?.let { runCatching { JSONObject(it).optString(campo) }.getOrNull() }.orEmpty().trim()

/** La que escribió el técnico o, si no hay, la del servicio en la red. */
fun AveriaEntity.localizacionEfectiva(): String =
    localizacion?.trim().orEmpty().ifEmpty { deRed("l").filter(Char::isDigit).let { if (it.isEmpty()) "" else it.padStart(12, '0') } }
