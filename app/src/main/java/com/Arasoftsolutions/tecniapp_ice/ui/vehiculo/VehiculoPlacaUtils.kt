package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

/** La misma placa aparece como "829-227", "829227" o "ICE 829-227": se compara solo por sus dígitos. */
object VehiculoPlacaUtils {
    fun parsePlacaLong(raw: String?): Long? {
        val digits = raw?.filter { it.isDigit() }.orEmpty()
        return digits.takeIf { it.isNotBlank() }?.toLongOrNull()
    }

    fun mismaPlaca(a: String?, b: String?): Boolean {
        val x = parsePlacaLong(a)
        val y = parsePlacaLong(b)
        return if (x != null || y != null) x == y
        else !a.isNullOrBlank() && a.trim().equals(b?.trim(), ignoreCase = true)
    }
}
