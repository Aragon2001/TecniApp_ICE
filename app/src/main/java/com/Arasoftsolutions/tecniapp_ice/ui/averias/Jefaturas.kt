package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AgenciaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import java.text.Normalizer
import kotlinx.coroutines.CancellationException

data class Jefe(val cedula: String, val nombre: String, val cargo: String)

/**
 * Quién supervisa y quién coordina cada lugar. Mismas reglas que `logica/jefaturas.ts` en la web.
 * En la base: `jefaturas/{agencias|subregiones|regiones}/{lugar}/{cedula, nombre, cargo}`.
 */
data class Jefaturas(val agencias: Map<String, Jefe> = emptyMap(), val subregiones: Map<String, Jefe> = emptyMap(), val regiones: Map<String, Jefe> = emptyMap()) {
    private fun Map<String, Jefe>.para(lugar: String, cargo: String) = plano(lugar).let { l -> if (l.isEmpty()) null else entries.firstOrNull { plano(it.key) == l && it.value.cargo == cargo }?.value }

    /** Supervisión y coordinación. Vale la del lugar más cercano: la agencia, después la subregión y al final la región. */
    fun de(agencia: String, subregion: String, region: String): Pair<Jefe?, Jefe?> {
        fun buscar(cargo: String) = agencias.para(agencia, cargo) ?: subregiones.para(subregion, cargo) ?: regiones.para(ReglasZona.region(region), cargo)
        return buscar("supervisor") to buscar("coordinador")
    }

    /** Todas las personas con ese cargo, sin repetir. */
    fun conCargo(cargo: String): List<Jefe> = (agencias.values + subregiones.values + regiones.values).filter { it.cargo == cargo }.distinctBy { it.cedula.ifEmpty { it.nombre } }.sortedBy { it.nombre }

    companion object {
        private const val VIGENCIA_MS = 30 * 60_000L
        @Volatile private var guardadas: Pair<Long, Jefaturas>? = null
        private fun plano(v: String) = Normalizer.normalize(v, Normalizer.Form.NFD).filter(Char::isLetterOrDigit).lowercase()

        /** Las de la avería. Sin señal y sin haberlas leído antes, la hoja sale sin ese bloque. */
        suspend fun deAveria(a: AveriaUI, catalogo: List<AgenciaEntity>): Pair<Jefe?, Jefe?> {
            val agencia = catalogo.firstOrNull { plano(it.nombre) == plano(a.agencia) }
            return leer().de(a.agencia, agencia?.subregion.orEmpty(), a.region)
        }

        suspend fun leer(): Jefaturas {
            guardadas?.let { (cuando, j) -> if (System.currentTimeMillis() - cuando < VIGENCIA_MS) return j }
            return try {
                val s = FirebaseDatabase.getInstance("https://tecniapp-ice-datosgenerales.firebaseio.com").getReference("jefaturas").get().awaitRtdb(6_000L)
                fun grupo(n: DataSnapshot) = n.children.associate { l ->
                    fun t(k: String) = l.child(k).value?.toString()?.trim().orEmpty()
                    l.key.orEmpty() to Jefe(t("cedula"), t("nombre"), t("cargo"))
                }.filterValues { it.nombre.isNotEmpty() }
                Jefaturas(grupo(s.child("agencias")), grupo(s.child("subregiones")), grupo(s.child("regiones"))).also { guardadas = System.currentTimeMillis() to it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                guardadas?.second ?: Jefaturas()
            }
        }
    }
}
