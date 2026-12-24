package com.Arasoftsolutions.tecniapp_ice.registro

import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.FirebaseFunctionsException.Code

/** Motivo que da el servidor cuando la persona puede hacer algo; si no, un texto general. */
internal fun mensajeDeCodigo(e: Throwable): String {
    val f = e as? FirebaseFunctionsException
    val explicado = f?.code == Code.RESOURCE_EXHAUSTED || f?.code == Code.INVALID_ARGUMENT || f?.code == Code.UNAVAILABLE
    return f?.message?.takeIf { explicado && it.contains(' ') } ?: "No se pudo enviar el código. Revisa tu conexión e inténtalo de nuevo."
}
