package com.Arasoftsolutions.tecniapp_ice.registro

import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.FirebaseFunctionsException.Code

private val EXPLICADOS = setOf(
    Code.RESOURCE_EXHAUSTED, Code.INVALID_ARGUMENT, Code.UNAVAILABLE, Code.PERMISSION_DENIED, Code.ALREADY_EXISTS
)

/** Motivo que da el servidor cuando la persona puede hacer algo; si no, el texto [general]. */
internal fun mensajeDeRegistro(e: Throwable, general: String): String {
    val f = e as? FirebaseFunctionsException
    return f?.message?.takeIf { f.code in EXPLICADOS && it.contains(' ') } ?: general
}

internal fun mensajeDeCodigo(e: Throwable): String =
    mensajeDeRegistro(e, "No se pudo enviar el código. Revisa tu conexión e inténtalo de nuevo.")
