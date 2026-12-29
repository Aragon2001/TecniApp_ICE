package com.Arasoftsolutions.tecniapp_ice.Database.sync

import android.content.Context
import android.content.SharedPreferences
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DatabaseReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Tiempo máximo que la UI espera la confirmación del servidor en una escritura. */
internal const val RTDB_WRITE_TIMEOUT_MS = 15_000L

/**
 * Espera una operación de RTDB con límite de tiempo.
 *
 * Sin conexión, la `Task` de una escritura no termina nunca: el SDK la deja en cola y la envía al
 * reconectar. Un `.await()` directo deja la pantalla cargando para siempre. Aquí se lanza una
 * [IOException] (no una `CancellationException`, que cancelaría en silencio la corrutina del
 * llamador); la escritura sigue encolada en el SDK.
 */
internal suspend fun <T> Task<T>.awaitRtdb(timeoutMs: Long = RTDB_WRITE_TIMEOUT_MS): T =
    try {
        withTimeout(timeoutMs) { await() }
    } catch (e: TimeoutCancellationException) {
        throw IOException("Sin respuesta de Firebase en ${timeoutMs / 1000} s", e)
    }

/**
 * Resuelve en qué ruta viven los datos SIN descargarlos.
 *
 * Varias bases tienen nombres de nodo históricamente inconsistentes ("Medidores"/"medidores",
 * "inventario"/"Inventario"…). Antes se averiguaba con `nodo.get().exists()`, que baja el nodo
 * completo: resolver una subregión descargaba el catálogo nacional de medidores en cada búsqueda.
 *
 * Aquí se usa `?shallow=true` de la API REST, que devuelve solo las claves del primer nivel, y el
 * resultado se guarda en memoria y en disco (7 días). Los fallos nunca se guardan.
 */
internal object RtdbNodeResolver {

    private const val TAG = "RtdbNodeResolver"
    private val diacritics = Regex("\\p{Mn}+")
    private val nonAlnum = Regex("[^a-z0-9]+")

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private const val CACHE_TTL_MS = 7 * 24 * 60 * 60_000L
    private const val KEY_SAVED_AT = "saved_at"

    private val cache = ConcurrentHashMap<String, String>()

    @Volatile
    private var prefs: SharedPreferences? = null

    /** Recupera las rutas ya resueltas para que un arranque normal no haga ninguna consulta. */
    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("rtdb_rutas", Context.MODE_PRIVATE)
        prefs = p
        if (System.currentTimeMillis() - p.getLong(KEY_SAVED_AT, 0L) > CACHE_TTL_MS) {
            p.edit().clear().putLong(KEY_SAVED_AT, System.currentTimeMillis()).apply()
            return
        }
        p.all.forEach { (clave, valor) -> if (valor is String) cache.putIfAbsent(clave, valor) }
    }

    private fun recordar(clave: String, valor: String) {
        cache[clave] = valor
        prefs?.edit()?.putString(clave, valor)?.apply()
    }

    /** El perfil dice «HUETAR», «Huetar Atlántica» o «Región Huetar Atlántica»: es la misma región. Igual que `mismaRegion` en la web. */
    fun mismaRegion(a: String?, b: String?): Boolean {
        fun de(v: String?) = normalizar(v)?.removePrefix("region").let { if (it in CARIBE) "huetaratlantica" else it }
        return de(a) == de(b)
    }
    private val CARIBE = setOf("huetar", "caribe", "atlantica", "atlantico", "huetaratlantico", "huetarcaribe")

    /** Debe coincidir con `normalizarClave` de `functions/index.js`. */
    fun normalizar(valor: String?): String? {
        if (valor.isNullOrBlank()) return null
        val sinTildes = diacritics.replace(Normalizer.normalize(valor, Normalizer.Form.NFD), "")
        return nonAlnum.replace(sinTildes.lowercase(Locale.ROOT), "").takeIf { it.isNotEmpty() }
    }

    /**
     * Claves del primer nivel de [ref]. Conjunto vacío = el nodo no existe; `null` = no se pudo
     * saber (sin red, sin permiso), que el llamador no debe confundir con "no existe".
     */
    suspend fun claves(ref: DatabaseReference): Set<String>? = withContext(Dispatchers.IO) {
        val token = runCatching {
            FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.awaitRtdb(10_000L)?.token
        }.getOrNull()
        val url = buildString {
            append(ref.toString().trimEnd('/'))
            append(if (ref.key == null) "/.json" else ".json")
            append("?shallow=true")
            if (!token.isNullOrBlank()) append("&auth=").append(URLEncoder.encode(token, "UTF-8"))
        }
        try {
            http.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (!response.isSuccessful) {
                    // No se registra la URL: lleva el token de sesión.
                    SyncLog.w(TAG, "shallow $ref respondió ${response.code}")
                    return@withContext null
                }
                parseClaves(response.body?.string())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SyncLog.w(TAG, "shallow $ref falló: ${e.javaClass.simpleName}")
            null
        }
    }

    internal fun parseClaves(body: String?): Set<String>? {
        val json = body?.trim().orEmpty()
        if (json.isEmpty() || json == "null") return emptySet()
        if (!json.startsWith("{")) return emptySet() // valor primitivo: no tiene hijos
        return runCatching { JSONObject(json).keys().asSequence().toSet() }.getOrNull()
    }

    /**
     * Primer candidato que existe como hijo directo de [parent]; si ninguno existe o no se pudo
     * comprobar, devuelve el primero (el nombre canónico) sin guardarlo en caché.
     */
    suspend fun hijo(parent: DatabaseReference, vararg candidatos: String): DatabaseReference {
        val cacheKey = "$parent|${candidatos.joinToString("|")}"
        cache[cacheKey]?.let { return parent.child(it) }

        val claves = claves(parent)
        val elegido = if (claves != null) {
            candidatos.firstOrNull { it in claves }
        } else {
            // Las reglas pueden negar la raíz y permitir el hijo.
            candidatos.firstOrNull { !claves(parent.child(it)).isNullOrEmpty() }
        }
        if (elegido != null) recordar(cacheKey, elegido)
        return parent.child(elegido ?: candidatos.first())
    }

    sealed interface Subregion {
        data class Encontrada(val ref: DatabaseReference) : Subregion
        data class NoExiste(val raiz: DatabaseReference) : Subregion
        object SinRespuesta : Subregion
    }

    /** Nodo `/Medidores/{subregión}` que corresponde a alguno de [nombres] (id o nombre). */
    suspend fun subregionMedidores(db: DatabaseReference, nombres: List<String>): Subregion {
        val objetivos = nombres.mapNotNull { normalizar(it) }.distinct()
        if (objetivos.isEmpty()) return Subregion.SinRespuesta
        objetivos.forEach { objetivo ->
            cache["medidores|$objetivo"]?.let { ruta -> return Subregion.Encontrada(db.child(ruta)) }
        }

        val raiz = hijo(db, "Medidores", "medidores")
        val claves = claves(raiz) ?: return Subregion.SinRespuesta
        val clave = elegirClave(claves, objetivos) ?: return Subregion.NoExiste(raiz)
        val ruta = "${raiz.key}/$clave"
        objetivos.forEach { recordar("medidores|$it", ruta) }
        return Subregion.Encontrada(db.child(ruta))
    }

    internal fun elegirClave(claves: Collection<String>, objetivosNormalizados: List<String>): String? =
        objetivosNormalizados.firstNotNullOfOrNull { objetivo ->
            claves.firstOrNull { normalizar(it) == objetivo }
        } ?: objetivosNormalizados.firstNotNullOfOrNull { objetivo ->
            // "S.GUAPILES" y "SubRegion Guapiles" son la misma.
            claves.firstOrNull { normalizar(it)?.let(::sinPrefijo) == sinPrefijo(objetivo) }
        }

    private fun sinPrefijo(normalizada: String): String =
        if (normalizada.startsWith("subregion")) normalizada.removePrefix("subregion") else PREFIJOS_S[normalizada] ?: normalizada

    /** Ya sin puntos no se distingue la "s" de "S.GUAPILES" de la de "Siquirres". */
    private val PREFIJOS_S = mapOf(
        "sguapiles" to "guapiles", "ssiquirres" to "siquirres", "slimontalamanca" to "limontalamanca",
        "sslimontalamanca" to "limontalamanca", "sturrialba" to "turrialba"
    )
}
