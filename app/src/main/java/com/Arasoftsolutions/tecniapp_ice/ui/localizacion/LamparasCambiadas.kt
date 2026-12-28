package com.Arasoftsolutions.tecniapp_ice.ui.localizacion

import android.content.Context
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.LamparaInstalada
import com.Arasoftsolutions.tecniapp_ice.ui.luminarias.ReglasLuminaria
import com.google.firebase.database.FirebaseDatabase
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Lo que tiene ahora un poste ([lamparas]), lo que tenía ([antes]) y el reporte con que se cambió. */
data class CambioDeLampara(val lamparas: List<String>, val numero: String, val antes: String = "", val reporte: Long = 0)

/** Luminarias cambiadas desde que se cargó el mapa del ICE. Pocas por pueblo: se piden una vez al día. */
object LamparasCambiadas {
    private const val DIA = 86_400_000L
    private val memoria = ConcurrentHashMap<String, Map<String, CambioDeLampara>>()
    private val leidas = ConcurrentHashMap<String, Long>()

    private fun partir(t: String) = t.split('+').filter { it.isNotEmpty() }
    fun leer(json: String): Map<String, CambioDeLampara> = runCatching {
        val o = JSONObject(json)
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { CambioDeLampara(partir(it.optString("l")), it.optString("n"), it.optString("antes"), it.optLong("id")) } }
    }.getOrDefault(emptyMap())
    private fun escribir(m: Map<String, CambioDeLampara>) = JSONObject(m.mapValues { (_, c) -> JSONObject(datos(c)) }).toString()
    private fun datos(c: CambioDeLampara): Map<String, Any?> = mapOf("l" to c.lamparas.joinToString("+"), "antes" to c.antes, "n" to c.numero, "id" to c.reporte)
    private fun archivo(c: Context, pueblo: String) = File(File(c.filesDir, "lamparas").apply { mkdirs() }, "$pueblo.json")

    suspend fun delPueblo(c: Context, pueblo: String): Map<String, CambioDeLampara> {
        if (System.currentTimeMillis() - (leidas[pueblo] ?: 0) < DIA) memoria[pueblo]?.let { return it }
        return withContext(Dispatchers.IO) {
            val a = archivo(c, pueblo)
            var intentado = System.currentTimeMillis()
            if (!a.exists() || intentado - a.lastModified() > DIA) try {
                val s = FirebaseDatabase.getInstance("https://tecniapp-ice-luminarias.firebaseio.com/").getReference("lamparas").child(pueblo).get().awaitRtdb(10_000L)
                a.writeText(JSONObject(s.children.associate { x -> x.key.orEmpty() to JSONObject((x.value as? Map<*, *>).orEmpty()) }).toString())
            } catch (e: CancellationException) { throw e } catch (_: Exception) { intentado = 0 }
            (if (a.exists()) leer(a.readText()) else emptyMap()).also { memoria[pueblo] = it; leidas[pueblo] = intentado }
        }
    }

    /** Deja en el poste la lámpara nueva, o la que había si [nueva] es nula. Corregir el mismo reporte parte otra vez de lo que había. */
    suspend fun anotar(c: Context, localizacion: String, reporte: Long, nueva: LamparaInstalada?, quitada: String, cuantas: Int) {
        val pueblo = localizacion.take(4)
        val p = PostesRed.posteDe(PostesRed.delPueblo(c, pueblo), localizacion)?.takeIf { it.exacto }?.poste ?: return
        val todos = delPueblo(c, pueblo)
        val previo = todos[p.codigo]
        if (nueva == null && previo?.reporte != reporte) return
        val antes = if (previo == null) p.lamparas.joinToString("+") else if (previo.reporte == reporte) previo.antes else previo.lamparas.joinToString("+")
        val queda = if (nueva == null) CambioDeLampara(partir(antes), "", antes) else CambioDeLampara(ReglasLuminaria.trasElCambio(partir(antes), quitada, nueva.codigo, cuantas), nueva.numero, antes, reporte)
        val m = todos + (p.codigo to queda)
        memoria[pueblo] = m
        withContext(Dispatchers.IO) { archivo(c, pueblo).writeText(escribir(m)) }
        RoomRepository.getInstance(c).guardarLampara(pueblo, p.codigo, datos(queda))
    }
}
