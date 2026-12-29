package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import com.Arasoftsolutions.tecniapp_ice.session.Permisos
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
data class Persona(val uid: String, val activo: Boolean, val datos: Map<String, String>, /** Tiene camión y agencia, pero aún no ha hecho su cuenta. */ val sinCuenta: Boolean = false) {
    operator fun get(campo: String): String = datos[campo].orEmpty()
    val nombrePropio get() = this["nombre"]
    val apellidos get() = listOf(this["primer_apellido"], this["segundo_apellido"]).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { this["apellidos"] }
    val nombre get() = listOf(nombrePropio, apellidos).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { this["email"].ifEmpty { "Sin nombre" } }
    val region get() = this["region_nombre"].ifEmpty { this["region"] }
    val subregion get() = this["subregion_nombre"].ifEmpty { this["subregion"] }
    val rol get() = Rol.de(this["rol"])
    val lugar get() = Lugar(this["rol"], region, subregion)
    val permisos get() = Permisos.de(this["rol"], this["departamento"], this["permiso_averias"], this["permiso_guardias"], this["permiso_luminarias"], this["permiso_medidores"])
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
    fun revisar(d: Map<String, String>, conCorreo: Boolean): Map<String, String> {
        fun v(k: String) = d[k].orEmpty().trim()
        fun digitos(k: String) = v(k).count(Char::isDigit)
        return buildMap {
            if (v("nombre").isEmpty()) put("nombre", "Falta el nombre.")
            if (v("primer_apellido").isEmpty()) put("primer_apellido", "Falta el apellido.")
            if ((conCorreo || v("email").isNotEmpty()) && !CORREO.matches(v("email"))) put("email", "Escribe un correo válido.")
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

/** Agencia y camión de una solicitud. */
data class LugarPedido(val agencia: String, val placa: String) {
    val texto get() = listOf(agencia, if (placa.isEmpty()) "sin vehículo" else "vehículo $placa").filter { it.isNotEmpty() }.joinToString(", ")
}
data class Solicitud(val uid: String, val nombre: String, val cedula: String, val antes: LugarPedido, val queda: LugarPedido, val motivo: String, val cuentaNueva: Boolean, val en: Long)
data class MiSolicitud(val estado: String, val queda: LugarPedido, val nota: String, val en: Long)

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
        return aCargo("personal", yo).map(::persona).filter { Rol.alcanza(yo.lugar(), it.lugar) }.sortedBy { it.nombre.lowercase() }
    }

    /** Las entradas de [nodo] (`{region}/{subregion}/{uid}`) que le tocan según su rol. */
    private suspend fun aCargo(nodo: String, yo: UserEntity): List<DataSnapshot> {
        val lugar = yo.lugar()
        val (ruta, niveles) = when (Rol.de(yo.rol)) {
            NombreRol.ADMINISTRADOR -> nodo to 2
            NombreRol.COORDINADOR -> "$nodo/${claveRegion(lugar.region)}" to 1
            else -> "$nodo/${claveRegion(lugar.region)}/${Rol.claveSubregion(lugar.subregion).ifEmpty { "sin_subregion" }}" to 0
        }
        var nodos: List<DataSnapshot> = listOf(base.getReference(ruta).get().awaitRtdb(ESPERA_MS))
        repeat(niveles) { nodos = nodos.flatMap { it.children } }
        return nodos.flatMap { it.children }
    }

    private fun DataSnapshot.t(k: String) = child(k).value?.toString()?.trim().orEmpty()
    private fun lugarDe(s: DataSnapshot) = LugarPedido(s.t("agencia"), s.t("placa"))

    /** Cuentas nuevas y cambios de lugar por resolver, de la más antigua a la más reciente. */
    suspend fun solicitudes(yo: UserEntity): List<Solicitud> = aCargo("solicitudes", yo).map { s ->
        Solicitud(s.key.orEmpty(), s.t("nombre"), s.t("cedula"), lugarDe(s.child("antes")), lugarDe(s.child("queda")), s.t("motivo"), s.child("cuentaNueva").value == true, (s.child("en").value as? Number)?.toLong() ?: 0L)
    }.sortedBy { it.en }

    suspend fun resolver(uid: String, aprobar: Boolean, nota: String = "") { administrar(mapOf("accion" to "resolver", "uid" to uid, "aprobar" to aprobar, "nota" to nota)) }

    suspend fun miSolicitud(uid: String): MiSolicitud? = base.getReference("misSolicitudes/$uid").get().awaitRtdb(ESPERA_MS).takeIf { it.exists() }?.let { s ->
        MiSolicitud(s.t("estado"), lugarDe(s.child("queda")), s.t("nota"), (s.child("en").value as? Number)?.toLong() ?: 0L)
    }

    /** `PENDIENTE`, `APROBADA` o `IGUAL`. */
    suspend fun solicitar(datos: Map<String, String>, motivo: String): String = administrar(mapOf("accion" to "solicitar", "motivo" to motivo, "datos" to datos))["estado"]?.toString().orEmpty()

    private fun persona(s: DataSnapshot) = Persona(
        s.key.orEmpty(), s.child("activo").value != false,
        s.children.mapNotNull { c -> c.key?.let { k -> k to c.value.takeIf { it is String || it is Number }?.toString()?.trim().orEmpty() } }.filter { it.second.isNotEmpty() }.toMap(),
        s.child("sinCuenta").value == true
    )

    suspend fun bitacora(region: String?, subregion: String?, dia: String): List<Anotacion> =
        base.getReference("bitacora/${claveRegion(region)}/${Rol.claveSubregion(subregion).ifEmpty { "sin_subregion" }}/$dia").get().awaitRtdb(ESPERA_MS).children.map { n ->
            fun t(s: DataSnapshot, k: String) = s.child(k).value?.toString().orEmpty()
            Anotacion(n.key.orEmpty(), (n.child("ts").value as? Number)?.toLong() ?: 0L, t(n, "quien"), t(n, "sobre"), t(n, "texto"), n.child("cambios").children.map { Triple(t(it, "campo"), t(it, "antes"), t(it, "ahora")) })
        }.sortedByDescending { it.ts }

    suspend fun administrar(datos: Map<String, Any?>): Map<*, *> = try {
        withTimeout(ESPERA_MS) { FirebaseFunctions.getInstance().getHttpsCallable("administrarPersonal").call(datos).await() }.getData() as? Map<*, *> ?: emptyMap<String, Any>()
    } catch (e: TimeoutCancellationException) {
        throw IllegalStateException(SIN_RED)
    } catch (e: FirebaseFunctionsException) {
        throw IllegalStateException(if (e.code in setOf(Code.INTERNAL, Code.UNAVAILABLE, Code.DEADLINE_EXCEEDED, Code.NOT_FOUND) && e.message.orEmpty().let { it.isBlank() || it == it.uppercase() }) SIN_RED else e.message ?: SIN_RED)
    }

    private const val SIN_RED = "Sin respuesta del servidor. Revisa tu conexión."
}
