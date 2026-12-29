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

/** Permiso temporal para atender fuera de la zona: pueblos sueltos o todo lo de otras agencias. */
data class Emergencia(val desde: Long, val hasta: Long, val motivo: String, val pueblos: Set<String> = emptySet(), val agencias: Set<String> = emptySet(), val por: String = "")

/** [pueblos]: código del pueblo y turno en que lo atiende: `D` de día, `N` de noche, `A` siempre. */
data class Zona(val nombre: String, val diaDesde: Int = 360, val nocheDesde: Int = 1080, val pueblos: Map<String, String> = emptyMap(), val actualizada: Long = 0L, val por: String = "", val emergencia: Emergencia? = null)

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

    fun enEmergencia(z: Zona?, ms: Long): Emergencia? = z?.emergencia?.takeIf { ms >= it.desde && ms < it.hasta }

    /** Las que la atienden todos los días. Si ninguna agencia tiene ese pueblo en el turno, la que puso el ICE: nunca queda sin quien la vea. */
    private fun deSiempre(agencia: String, pueblo: String, zonas: Map<String, Zona>, ms: Long): List<String> {
        val suya = etiqueta(agencia)
        val atienden = if (pueblo.isEmpty()) emptyList() else zonas.filter { (_, z) -> z.pueblos[pueblo].let { it == "A" || it == turnoDe(z, ms) } }.keys.toList()
        if (atienden.isEmpty()) return listOf(suya)
        return if (zonas[suya]?.pueblos.isNullOrEmpty()) (listOf(suya) + atienden).distinct() else atienden
    }

    /** Las de siempre y las que tienen un permiso de emergencia vigente. */
    fun agenciasQueAtienden(agencia: String, pueblo: String, zonas: Map<String, Zona>, ms: Long): List<String> {
        val suya = etiqueta(agencia)
        val ayudan = zonas.filter { (_, z) -> enEmergencia(z, ms)?.let { suya in it.agencias || (pueblo.isNotEmpty() && pueblo in it.pueblos) } == true }.keys
        return (deSiempre(agencia, pueblo, zonas, ms) + ayudan).distinct()
    }

    /**
     * Si un técnico de esa agencia la ve en Inicio: solo los pueblos de su zona en ese turno o los de su permiso de emergencia.
     * Nulo si su agencia no tiene pueblos configurados: entonces manda la agencia que puso el ICE. Igual que `deSuZona` en la web.
     */
    fun deSuZona(propia: String?, agencia: String?, pueblo: String, zonas: Map<String, Zona>, ms: Long): Boolean? {
        val z = zonas[etiqueta(propia)]?.takeIf { it.pueblos.isNotEmpty() } ?: return null
        val t = if (pueblo.isEmpty()) null else z.pueblos[pueblo]
        if (t == "A" || t == turnoDe(z, ms)) return true
        val e = enEmergencia(z, ms) ?: return false
        return etiqueta(agencia) in e.agencias || (pueblo.isNotEmpty() && pueblo in e.pueblos)
    }

    /** El motivo si esa agencia la atiende solo por el permiso de emergencia. */
    fun motivoDeEmergencia(propia: String, agencia: String, pueblo: String, zonas: Map<String, Zona>, ms: Long): String {
        val yo = etiqueta(propia)
        val e = enEmergencia(zonas[yo], ms) ?: return ""
        return if (yo !in deSiempre(agencia, pueblo, zonas, ms) && yo in agenciasQueAtienden(agencia, pueblo, zonas, ms)) e.motivo.ifBlank { "Emergencia" } else ""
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
    suspend fun guardar(z: Zona, uid: String, quien: String) {
        // Campo por campo: un permiso de emergencia abierto por otra persona no se pierde.
        nodo.child(ReglasZona.etiqueta(z.nombre)).updateChildren(
            mapOf("nombre" to z.nombre, "diaDesde" to z.diaDesde, "nocheDesde" to z.nocheDesde, "pueblos" to z.pueblos.ifEmpty { null }, "actualizadaPor" to uid, "actualizadaNombre" to quien, "updatedAt" to ServerValue.TIMESTAMP)
        ).awaitRtdb(15_000L)
        guardarLocal(estado.value + (ReglasZona.etiqueta(z.nombre) to z.copy(actualizada = System.currentTimeMillis(), por = quien)))
    }

    /** Abre o termina ([e] nulo) el permiso de emergencia de una agencia. */
    suspend fun guardarEmergencia(agencia: String, e: Emergencia?, uid: String, quien: String) {
        val clave = ReglasZona.etiqueta(agencia)
        val z = estado.value[clave]
        nodo.child(clave).updateChildren(
            (if (z == null) mapOf<String, Any?>("nombre" to agencia, "diaDesde" to 360, "nocheDesde" to 1080) else emptyMap()) + mapOf(
                "actualizadaPor" to uid, "actualizadaNombre" to quien, "updatedAt" to ServerValue.TIMESTAMP,
                "emergencia" to e?.let { mapOf("desde" to it.desde, "hasta" to it.hasta, "motivo" to it.motivo, "pueblos" to it.pueblos.associateWith { true }, "agencias" to it.agencias.associateWith { true }, "porUid" to uid, "porNombre" to quien) }
            )
        ).awaitRtdb(15_000L)
        guardarLocal(estado.value + (clave to (z ?: Zona(agencia)).copy(emergencia = e?.copy(por = quien))))
    }

    /** El motivo del permiso con el que esta agencia la atiende, si no es de su zona. */
    fun permisoPara(a: AveriaEntity, agencia: String?): String =
        if (agencia.isNullOrBlank()) "" else ReglasZona.motivoDeEmergencia(agencia, agenciaDe(a), a.puebloEfectivo(), estado.value, System.currentTimeMillis())
    private fun agenciaDe(a: AveriaEntity) = a.nombreAgencia?.ifBlank { null } ?: a.agencia?.ifBlank { null } ?: a.agenciaTag

    /** Agencias que ven la avería. Una cerrada es de quien la veía cuando empezó. */
    /** [ReglasZona.deSuZona] con los datos de la avería. */
    fun deSuZona(a: AveriaEntity, propia: String?, ahora: Long = System.currentTimeMillis()): Boolean? =
        ReglasZona.deSuZona(propia, agenciaDe(a), a.puebloEfectivo(), estado.value, ahora)

    fun atienden(a: AveriaEntity, ahora: Long = System.currentTimeMillis()): List<String> {
        val cerrada = Estado.fromLabel(a.estado).let { it == Estado.RESUELTA || it == Estado.ANULADA }
        return ReglasZona.agenciasQueAtienden(agenciaDe(a), a.puebloEfectivo(), estado.value, if (cerrada) a.fechaInicioMillis else ahora)
    }

    private fun guardarLocal(z: Map<String, Zona>) {
        if (z == estado.value) return
        val json = JSONObject()
        z.forEach { (k, v) -> json.put(k, JSONObject().put("nombre", v.nombre).put("diaDesde", v.diaDesde).put("nocheDesde", v.nocheDesde).put("pueblos", JSONObject(v.pueblos)).put("updatedAt", v.actualizada).put("actualizadaNombre", v.por).put("emergencia", v.emergencia?.let(::escribir))) }
        prefs?.edit()?.putString(CLAVE, json.toString())?.apply()
        estado.value = z
    }

    private fun escribir(e: Emergencia) = JSONObject().put("desde", e.desde).put("hasta", e.hasta).put("motivo", e.motivo).put("porNombre", e.por)
        .put("pueblos", JSONObject(e.pueblos.associateWith { true })).put("agencias", JSONObject(e.agencias.associateWith { true }))
    private fun leerEmergencia(o: JSONObject?): Emergencia? {
        if (o == null || o.optLong("hasta") <= 0) return null
        fun claves(k: String) = o.optJSONObject(k)?.keys()?.asSequence()?.toSet().orEmpty()
        return Emergencia(o.optLong("desde"), o.optLong("hasta"), o.optString("motivo"), claves("pueblos"), claves("agencias"), o.optString("porNombre"))
    }

    private fun leer(json: JSONObject): Map<String, Zona> = json.keys().asSequence().mapNotNull { k ->
        val z = json.optJSONObject(k) ?: return@mapNotNull null
        val p = z.optJSONObject("pueblos")
        k to Zona(z.optString("nombre").ifEmpty { k }, z.optInt("diaDesde", 360), z.optInt("nocheDesde", 1080), p?.keys()?.asSequence()?.associateWith { p.optString(it) }.orEmpty(), z.optLong("updatedAt"), z.optString("actualizadaNombre"), leerEmergencia(z.optJSONObject("emergencia")))
    }.toMap()
}

/** Datos del servicio según la red eléctrica: `l` localización, `d` señas, `m` medidor, `s` sección. */
fun AveriaEntity.deRed(campo: String): String = redJson?.let { runCatching { JSONObject(it).optString(campo) }.getOrNull() }.orEmpty().trim()

/** La que escribió el técnico o, si no hay, la del servicio en la red. */
fun AveriaEntity.localizacionEfectiva(): String =
    localizacion?.trim().orEmpty().ifEmpty { deRed("l").filter(Char::isDigit).let { if (it.isEmpty()) "" else it.padStart(12, '0') } }
