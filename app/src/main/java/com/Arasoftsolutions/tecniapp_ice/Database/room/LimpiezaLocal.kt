package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.withTransaction

/** Qué filas se conservan al vaciar la base: las que todavía no llegaron al servidor. */
private val SIN_SUBIR = mapOf(
    "averias" to "isSynced = 0",
    "programaciones" to "syncState <> 'SYNCED'",
    "programacion_fotos" to "programacionId IN (SELECT programacionId FROM programaciones WHERE syncState <> 'SYNCED')",
    "vehiculo_log" to "syncState <> 'SYNCED'",
    "vehiculo" to "vehiculoId IN (SELECT vehiculoId FROM vehiculo_log WHERE syncState <> 'SYNCED')",
    "jornada_tramo" to "EXISTS (SELECT 1 FROM jornada_planilla p WHERE p.uid = jornada_tramo.uid AND p.dia = jornada_tramo.dia AND p.pendiente = 1)",
    "jornada_planilla" to "pendiente = 1",
    "jornada_colaboracion" to "pendiente = 1",
    "jornada_config" to "pendiente = 1"
)

/** Vacía todas las tablas sin perder lo que el técnico hizo sin conexión. */
suspend fun AppDatabase.vaciarSalvoPendientes() = withTransaction {
    val sql = openHelper.writableDatabase
    val tablas = sql.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }.filterNot { it.startsWith("sqlite_") || it.startsWith("room_") || it == "android_metadata" }
    // Las que deciden por otra tabla van primero.
    (listOf("programacion_fotos", "vehiculo", "jornada_tramo") + tablas).distinct().forEach { t ->
        sql.execSQL("DELETE FROM `$t`" + (SIN_SUBIR[t]?.let { " WHERE NOT ($it)" } ?: ""))
    }
}
