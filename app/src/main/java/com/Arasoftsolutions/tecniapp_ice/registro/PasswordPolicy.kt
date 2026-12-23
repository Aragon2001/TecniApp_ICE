package com.Arasoftsolutions.tecniapp_ice.registro

/**
 * Única fuente de verdad sobre qué es una contraseña válida en el registro (A15.3).
 *
 * Antes Paso1Fragment exigía 8+ caracteres al capturarla y Paso4Fragment la
 * revalidaba con un umbral distinto de 6+, así que relajar una regla sin tocar
 * la otra habría dejado pasar contraseñas que nadie decidió aceptar.
 */
object PasswordPolicy {

    /** Firebase Auth rechaza menos de 6; el proyecto exige 8. */
    const val MIN_LENGTH = 8

    fun isValid(password: String): Boolean = password.length >= MIN_LENGTH

    fun requirementMessage(): String =
        "La contraseña debe tener al menos $MIN_LENGTH caracteres."
}
