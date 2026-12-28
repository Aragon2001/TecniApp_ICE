package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AgenciaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.RegionEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.SubregionesEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.session.Lugar
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.FirebaseFunctionsException.Code
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/** Una persona según la jefatura. [datos]: los campos de su ficha, con los mismos nombres del servidor (`functions/equipo.js`). */
data class Persona(val uid: String, val activo: Boolean, val datos: Map<String, String>) {
    operator fun get(campo: String): String = datos[campo].orEmpty()
    val nombrePropio get() = this["nombre"]
    val apellidos get() = listOf(this["primer_apellido"], this["segundo_apellido"]).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { this["apellidos"] }
    val nombre get() = listOf(nombrePropio, apellidos).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { this["email"].ifEmpty { "Sin nombre" } }
    val region get() = this["region_nombre"].ifEmpty { this["region"] }
    val subregion get() = this["subregion_nombre"].ifEmpty { this["subregion"] }
    val rol get() = Rol.de(this["rol"])
    val lugar get() = Lugar(this["rol"], region, subregion)
    val contrato get() = Contrato.de(this["planilla"])
}

/** Campos de la ficha y sus opciones. Las mismas listas están en la web (`datos/empleados.ts`). */
object Ficha {
    val CONTRATOS = listOf("" to "Sin indicar", "01" to "Planilla 01", "08" to "Planilla 08")
    val LABORES = listOf("" to "Sin indicar", "averias" to "Averías", "mantenimiento" to "Mantenimiento", "alumbrado" to "Alumbrado público", "medidores" to "Medidores")
    val EQUIPOS = listOf("" to "Sin indicar", "camion" to "Camión", "canasta" to "Camión con canasta", "pickup" to "Carro", "moto" to "Moto")
    val DISPONIBILIDAD = listOf("" to "Disponible", "vacaciones" to "Vacaciones", "incapacidad" to "Incapacidad", "permiso" to "Permiso", "capacitacion" to "Capacitación")
    fun etiqueta(lista: List<Pair<String, String>>, v: String) = lista.firstOrNull { it.first == v }?.second ?: v
    fun notaDeContrato(v: String) = when (v) {
        "01" -> "Mínimo de dos horas por cada salida fuera de la jornada."
        "08" -> "Tiempo efectivo y traslado."
        else -> "De esto depende cómo se cuentan sus horas extras."
    }

    private val CORREO = Regex("[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]{2,}")
    /** Campo con problema y su explicación. */
    fun revisar(d: Map<String, String>): Map<String, String> {
        fun v(k: String) = d[k].orEmpty().trim()
        fun digitos(k: String) = v(k).count(Char::isDigit)
        return buildMap {
            if (v("nombre").isEmpty()) put("nombre", "Falta el nombre.")
            if (v("primer_apellido").isEmpty()) put("primer_apellido", "Falta el apellido.")
            if (!CORREO.matches(v("email"))) put("email", "Escribe un correo válido.")
            if (digitos("cedula") < 9) put("cedula", "Debe tener al menos 9 dígitos.")
            if (v("telefono").isNotEmpty() && digitos("telefono") < 8) put("telefono", "Debe tener 8 dígitos.")
            if (v("agencia").isEmpty()) put("agencia", "Elige la agencia.")
        }
    }

    private fun mismaSub(a: String?, b: String?) = Rol.claveSubregion(a) == Rol.claveSubregion(b)
    fun subregion(lista: List<SubregionesEntity>, v: String) = lista.firstOrNull { mismaSub(it.nombre, v) || mismaSub(it.id, v) }
    fun region(lista: List<RegionEntity>, v: String) = lista.firstOrNull { ReglasZona.region(it.nombre) == ReglasZona.region(v) }
    /** Las agencias solo traen su región: valen para todas sus subregiones, salvo que indiquen una. */
    fun agenciasDe(lista: List<AgenciaEntity>, sub: SubregionesEntity?): List<AgenciaEntity> = if (sub == null) emptyList() else lista.filter { a ->
        if (!a.subregion.isNullOrBlank()) mismaSub(a.subregion, sub.id) || mismaSub(a.subregion, sub.nombre)
        else a.regionId.isNullOrBlank() || sub.regionId.isBlank() || ReglasZona.etiqueta(a.regionId) == ReglasZona.etiqueta(sub.regionId) || ReglasZona.region(a.regionId) == ReglasZona.region(sub.regionId)
    }.distinctBy { it.id }.sortedBy { it.nombre }
}

data class Anotacion(val id: String, val ts: Long, val quien: String, val sobre: String, val texto: String, val cambios: List<Triple<String, String, String>>)

/** Personal a cargo y bitácora. Se leen de la base de planillas; los cambios los hace el servidor, que comprueba el rol. */
object PersonalRemoto {
    private const val ESPERA_MS = 30_000L
    private val base get() = FirebaseDatabase.getInstance("https://tecniapp-ice-planilla.firebaseio.com/")
    private fun claveRegion(v: String?) = ReglasZona.etiqueta(ReglasZona.region(v)).ifEmpty { "SIN_REGION" }
    @Volatile private var preparado = false

    suspend fun lista(yo: UserEntity): List<Persona> {
        // Recién actualizado el servidor las listas no existen: las arma la primera jefatura que entra.
        if (!preparado) { administrar(mapOf("accion" to "preparar")); preparado = true }
        val lugar = yo.lugar()
        val (ruta, niveles) = when (Rol.de(yo.rol)) {
            NombreRol.ADMINISTRADOR -> "personal" to 2
            NombreRol.COORDINADOR -> "personal/${claveRegion(lugar.region)}" to 1
            else -> "personal/${claveRegion(lugar.region)}/${Rol.claveSubregion(lugar.subregion).ifEmpty { "sin_subregion" }}" to 0
        }
        var nodos: List<DataSnapshot> = listOf(base.getReference(ruta).get().awaitRtdb(ESPERA_MS))
        repeat(niveles) { nodos = nodos.flatMap { it.children } }
        return nodos.flatMap { it.children }.map(::persona).filter { Rol.alcanza(lugar, it.lugar) }.sortedBy { it.nombre.lowercase() }
    }

    private fun persona(s: DataSnapshot) = Persona(
        s.key.orEmpty(), s.child("activo").value != false,
        s.children.mapNotNull { c -> c.key?.let { k -> k to c.value.takeIf { it is String || it is Number }?.toString()?.trim().orEmpty() } }.filter { it.second.isNotEmpty() }.toMap()
    )

    suspend fun bitacora(region: String?, subregion: String?, dia: String): List<Anotacion> =
        base.getReference("bitacora/${claveRegion(region)}/${Rol.claveSubregion(subregion).ifEmpty { "sin_subregion" }}/$dia").get().awaitRtdb(ESPERA_MS).children.map { n ->
            fun t(s: DataSnapshot, k: String) = s.child(k).value?.toString().orEmpty()
            Anotacion(n.key.orEmpty(), (n.child("ts").value as? Number)?.toLong() ?: 0L, t(n, "quien"), t(n, "sobre"), t(n, "texto"), n.child("cambios").children.map { Triple(t(it, "campo"), t(it, "antes"), t(it, "ahora")) })
        }.sortedByDescending { it.ts }

    suspend fun administrar(datos: Map<String, Any?>): Map<*, *> = try {
        withTimeout(ESPERA_MS) { FirebaseFunctions.getInstance().getHttpsCallable("administrarEmpleado").call(datos).await() }.getData() as? Map<*, *> ?: emptyMap<String, Any>()
    } catch (e: TimeoutCancellationException) {
        throw IllegalStateException(SIN_RED)
    } catch (e: FirebaseFunctionsException) {
        throw IllegalStateException(if (e.code in setOf(Code.INTERNAL, Code.UNAVAILABLE, Code.DEADLINE_EXCEEDED, Code.NOT_FOUND) && e.message.orEmpty().let { it.isBlank() || it == it.uppercase() }) SIN_RED else e.message ?: SIN_RED)
    }

    private const val SIN_RED = "Sin respuesta del servidor. Revisa tu conexión."
}
