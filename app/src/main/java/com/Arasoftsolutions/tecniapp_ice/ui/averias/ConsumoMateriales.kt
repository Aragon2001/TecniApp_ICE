package com.Arasoftsolutions.tecniapp_ice.ui.averias

/** Cambio de inventario que provoca guardar una avería. */
internal data class AjusteMaterial(val codigo: String, val descripcion: String, val delta: Double)

/**
 * Diferencia entre los materiales ya descontados ([previos]) y los que se guardan ahora
 * ([nuevos]). `delta` negativo = descontar del vehículo; positivo = devolver.
 *
 * Guardar "En atención" y luego "Resuelta", o editar un caso cerrado, vuelve a enviar la lista
 * completa: descontarla entera cada vez restaba el mismo material dos o más veces.
 */
internal fun calcularAjustes(previos: List<MaterialUso>, nuevos: List<MaterialUso>): List<AjusteMaterial> {
    fun totales(lista: List<MaterialUso>) = lista
        .filter { it.cantidad > 0 && it.codigo.isNotBlank() }
        .groupBy { it.codigo.trim() }

    val antes = totales(previos)
    val ahora = totales(nuevos)
    return (antes.keys + ahora.keys).mapNotNull { codigo ->
        val delta = antes[codigo].orEmpty().sumOf { it.cantidad } - ahora[codigo].orEmpty().sumOf { it.cantidad }
        if (delta == 0) return@mapNotNull null
        val descripcion = (ahora[codigo] ?: antes[codigo]).orEmpty().firstOrNull()?.descripcion.orEmpty()
        AjusteMaterial(codigo, descripcion, delta.toDouble())
    }
}
