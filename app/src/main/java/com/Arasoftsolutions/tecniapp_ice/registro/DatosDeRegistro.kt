package com.Arasoftsolutions.tecniapp_ice.registro

import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await

/** Lo que el servidor responde a quien se registra. Quien no tiene cuenta no puede leer la base. */
internal data class DatosDeRegistro(val cedulaOcupada: Boolean, val telefonoOcupado: Boolean, val correoOcupado: Boolean, val ficha: Map<String, String>?)

/** Vale con el código del correo o con la sesión recién creada. */
internal suspend fun consultarRegistro(email: String, codigo: String, cedula: String = "", telefono: String = ""): DatosDeRegistro {
    val r = FirebaseFunctions.getInstance().getHttpsCallable("datosDeRegistro")
        .call(mapOf("email" to email, "codigo" to codigo, "cedula" to cedula, "telefono" to telefono)).await().getData() as? Map<*, *> ?: emptyMap<String, Any>()
    val ficha = (r["ficha"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value?.toString().orEmpty() }
    return DatosDeRegistro(r["cedulaOcupada"] == true, r["telefonoOcupado"] == true, r["correoOcupado"] == true, ficha)
}
