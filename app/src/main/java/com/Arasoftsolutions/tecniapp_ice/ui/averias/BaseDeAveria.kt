package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Context
import com.google.firebase.FirebaseApp
import org.json.JSONObject

/**
 * Cómo estaba un caso en el servidor antes de editarlo aquí. Con eso se sube solo lo que cambió esta persona: lo que
 * otra guardó mientras tanto, en otros campos, no se pisa. Sin copia se sube todo, como antes.
 */
internal object BaseDeAveria {
    private val prefs by lazy { FirebaseApp.getInstance().applicationContext.getSharedPreferences("averias_base", Context.MODE_PRIVATE) }

    fun recordar(caseId: String, campos: Map<String, Any?>) = prefs.edit().putString(caseId, escribir(campos)).apply()
    fun olvidar(caseId: String) = prefs.edit().remove(caseId).apply()
    fun de(caseId: String): String? = prefs.getString(caseId, null)

    fun escribir(campos: Map<String, Any?>): String = JSONObject(campos.filterValues { it != null }.mapValues { it.value.toString() }).toString()

    /** Los campos de [ahora] que no están igual en [base]. [siempre] van aunque no cambien. */
    fun soloCambios(ahora: Map<String, Any?>, base: String?, siempre: Set<String>): Map<String, Any?> {
        val antes = base?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return ahora
        return ahora.filter { (k, v) -> k in siempre || v?.toString().orEmpty() != antes.optString(k) }
    }
}
