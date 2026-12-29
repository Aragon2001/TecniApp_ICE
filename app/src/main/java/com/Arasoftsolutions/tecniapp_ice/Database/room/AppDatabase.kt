package com.Arasoftsolutions.tecniapp_ice.Database.room

import com.Arasoftsolutions.tecniapp_ice.jornada.ColaboracionEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.ConfigJornadaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaDao
import com.Arasoftsolutions.tecniapp_ice.jornada.LaborEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaDiaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.Arasoftsolutions.tecniapp_ice.Database.entities.*

@Database(
    entities = [
        UserEntity::class,
        RegionEntity::class,
        AgenciaEntity::class,
        LocalizacionesEntity::class,
        MedidorEntity::class,
        PueblosEntity::class,
        SubregionesEntity::class,
        VehiculoEntity::class,
        VehiculoLogEntity::class,
        MaterialEntity::class,
        TecnicoEntity::class,
        AveriaEntity::class,
        InventarioItemEntity::class,
        LuminariaReparacionEntity::class,
        InventarioMovimientoAveriaEntity::class,
        ProgramacionEntity::class,
        ProgramacionFotoEntity::class,
        ReporteGeneradoEntity::class,
        TramoEntity::class,
        PlanillaDiaEntity::class,
        ColaboracionEntity::class,
        LaborEntity::class,
        ConfigJornadaEntity::class,
    ],
    version = AppDatabase.SCHEMA_VERSION,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun usuarioDao(): UsuarioDao
    abstract fun agenciaDao(): AgenciaDao
    abstract fun regionDao(): RegionDao
    abstract fun localizacionDao(): LocalizacionDao
    abstract fun medidorDao(): MedidorDao
    abstract fun puebloDao(): PuebloDao
    abstract fun subregionDao(): SubregionDao
    abstract fun vehiculoDao(): VehiculoDao
    abstract fun vehiculoLogDao(): VehiculoLogDao
    abstract fun materialDao(): MaterialDao
    abstract fun tecnicoDao(): TecnicoDao
    abstract fun averiaDao(): AveriaDao
    abstract fun inventarioDao(): InventarioDao
    abstract fun luminariaReparacionDao(): LuminariaReparacionDao
    abstract fun programacionDao(): ProgramacionDao
    abstract fun reporteGeneradoDao(): ReporteGeneradoDao
    abstract fun jornadaDao(): JornadaDao

    companion object {
        const val SCHEMA_VERSION = 36

        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vehiculo_log` (
                        `logId` TEXT NOT NULL,
                        `vehiculoId` TEXT NOT NULL,
                        `tipo` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `km` REAL,
                        `payloadJson` TEXT NOT NULL,
                        `syncState` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`logId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_vehiculo_log_vehiculoId_timestamp` ON `vehiculo_log` (`vehiculoId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_vehiculo_log_vehiculoId_syncState` ON `vehiculo_log` (`vehiculoId`, `syncState`)")

                runCatching { db.execSQL("ALTER TABLE vehiculos ADD COLUMN kmActual REAL NOT NULL DEFAULT 0.0") }
                runCatching { db.execSQL("UPDATE vehiculos SET kmActual = COALESCE(kilometrajeActual, 0.0)") }
            }
        }



        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `programaciones` (
                        `programacionId` TEXT NOT NULL,
                        `vehiculoId` TEXT NOT NULL,
                        `placa` TEXT NOT NULL,
                        `localizacion` TEXT NOT NULL,
                        `circuito` TEXT NOT NULL,
                        `cuenta` TEXT NOT NULL,
                        `actividad` TEXT NOT NULL,
                        `descripcion` TEXT,
                        `lat` REAL,
                        `lng` REAL,
                        `estado` TEXT NOT NULL,
                        `observaciones` TEXT,
                        `fechaAsignacion` INTEGER NOT NULL,
                        `fechaEjecucion` INTEGER,
                        `supervisorId` TEXT NOT NULL,
                        `tecnicoId` TEXT NOT NULL,
                        `subregion` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`programacionId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_vehiculoId` ON `programaciones` (`vehiculoId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_tecnicoId` ON `programaciones` (`tecnicoId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_subregion` ON `programaciones` (`subregion`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_estado` ON `programaciones` (`estado`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_updatedAt` ON `programaciones` (`updatedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `programacion_fotos` (
                        `fotoId` TEXT NOT NULL,
                        `programacionId` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `tipo` TEXT NOT NULL,
                        PRIMARY KEY(`fotoId`),
                        FOREIGN KEY(`programacionId`) REFERENCES `programaciones`(`programacionId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programacion_fotos_programacionId` ON `programacion_fotos` (`programacionId`)")
            }
        }



        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE averias ADD COLUMN evidenciasJson TEXT")
            }
        }



        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // IF NOT EXISTS protege a instalaciones que ya tenían la tabla
                // por haber arrancado en v27 como instalación nueva.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `luminaria_reparacion` (
                        `id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                        `vehiculoId` INTEGER NOT NULL,
                        `localizacion` TEXT NOT NULL,
                        `cliente` TEXT,
                        `contacto` TEXT,
                        `observaciones` TEXT,
                        `materialesJson` TEXT,
                        `estado` TEXT NOT NULL,
                        `ejecutorNombre` TEXT NOT NULL,
                        `ejecutorCedula` TEXT,
                        `fechaRegistro` INTEGER NOT NULL,
                        `fechaCarga` INTEGER NOT NULL,
                        `fechaReparacion` INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_luminaria_reparacion_vehiculoId` " +
                        "ON `luminaria_reparacion` (`vehiculoId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_luminaria_reparacion_estado` " +
                        "ON `luminaria_reparacion` (`estado`)"
                )
            }
        }

        val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Campos de planificación (supervisor)
                db.execSQL("ALTER TABLE programaciones ADD COLUMN localizacionOriginal TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN localizacionNormalizada TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN agenciaTag TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN cuadrillaAsignada TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN supervisorNombre TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fotosSupervisorJson TEXT")

                // Campos de atención (técnico)
                db.execSQL("ALTER TABLE programaciones ADD COLUMN tecnicoPrincipalUid TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN tecnicoPrincipalNombre TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN tecnicosAtendieronJson TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN descripcionAtencion TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fotosAtencionJson TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN gastoMateriales INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN materialesJson TEXT")

                // Fechas de atención
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fechaInicioAtencion INTEGER")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fechaFinalizacion INTEGER")

                // Reapertura
                db.execSQL("ALTER TABLE programaciones ADD COLUMN reabierta INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fechaReapertura INTEGER")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN reabiertaPorUid TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN motivoReapertura TEXT")

                // Cancelación
                db.execSQL("ALTER TABLE programaciones ADD COLUMN canceladaPorUid TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fechaCancelacion INTEGER")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN motivoCancelacion TEXT")

                // Eliminación lógica
                db.execSQL("ALTER TABLE programaciones ADD COLUMN eliminada INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN eliminadaPorUid TEXT")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN fechaEliminacion INTEGER")
                db.execSQL("ALTER TABLE programaciones ADD COLUMN motivoEliminacion TEXT")

                // Sincronización
                db.execSQL("ALTER TABLE programaciones ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")

                // Nuevos índices
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_eliminada` ON `programaciones` (`eliminada`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_tecnicoPrincipalUid` ON `programaciones` (`tecnicoPrincipalUid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_programaciones_agenciaTag` ON `programaciones` (`agenciaTag`)")

                // Migrar estados anteriores al nuevo esquema
                db.execSQL("UPDATE programaciones SET estado = 'EN_ATENCION' WHERE estado = 'EN_PROCESO'")
                db.execSQL("UPDATE programaciones SET estado = 'ATENDIDA' WHERE estado = 'EJECUTADA'")

                // Inicializar tecnicoPrincipalUid desde tecnicoId en órdenes ya atendidas
                db.execSQL("""
                    UPDATE programaciones
                    SET tecnicoPrincipalUid = tecnicoId
                    WHERE estado IN ('ATENDIDA', 'EN_ATENCION')
                    AND tecnicoPrincipalUid IS NULL
                """.trimIndent())
            }
        }

        val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE averias ADD COLUMN cambioMedidorJson TEXT")
            }
        }

        val MIGRATION_35_36 = object : Migration(35, 36) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE jornada_tramo ADD COLUMN trabajoJson TEXT")
                db.execSQL("ALTER TABLE jornada_labor ADD COLUMN circuito TEXT")
                db.execSQL("ALTER TABLE averias ADD COLUMN unionJson TEXT")
                listOf("departamento TEXT", "permisoAverias TEXT", "permisoGuardias TEXT", "permisoLuminarias TEXT", "permisoMedidores TEXT", "porConfirmar INTEGER")
                    .forEach { db.execSQL("ALTER TABLE usuarios ADD COLUMN $it") }
            }
        }

        val MIGRATION_34_35 = object : Migration(34, 35) {
            override fun migrate(db: SupportSQLiteDatabase) {
                mapOf(
                    "averias" to listOf("restablecidoMillis INTEGER", "kilometrajeRestablecido REAL", "danosJson TEXT", "vinculadaA TEXT", "reporteSupervisorJson TEXT", "causaTipo TEXT", "proteccion TEXT", "emergencia TEXT", "cercaJson TEXT"),
                    "luminaria_reparacion" to listOf("instaladaJson TEXT"),
                    "usuarios" to listOf("planilla TEXT", "puesto TEXT", "centroGestor TEXT"),
                    "jornada_tramo" to listOf("trasladoAntes INTEGER", "trasladoDespues INTEGER")
                ).forEach { (tabla, campos) -> campos.forEach { db.execSQL("ALTER TABLE $tabla ADD COLUMN $it") } }
            }
        }
        val MIGRATION_33_34 = object : Migration(33, 34) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("estadoIce TEXT", "salidaIceMillis INTEGER", "cierreIceMillis INTEGER", "redJson TEXT")
                    .forEach { db.execSQL("ALTER TABLE averias ADD COLUMN $it") }
                // Las direcciones guardadas eran las de Google: se vuelven a sacar del catálogo del ICE.
                db.execSQL("UPDATE averias SET direccion = NULL WHERE registradaPorUid IS NULL OR registradaPorUid = ''")
                listOf(
                    "cantidad INTEGER NOT NULL DEFAULT 0", "falla TEXT", "creadoPor TEXT", "creadoPorUid TEXT", "resultado TEXT", "motivo TEXT",
                    "motivoPor TEXT", "motivoEn INTEGER", "corregidoPor TEXT", "agencia TEXT NOT NULL DEFAULT ''"
                ).forEach { db.execSQL("ALTER TABLE luminaria_reparacion ADD COLUMN $it") }
            }
        }
        val MIGRATION_32_33 = object : Migration(32, 33) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("numeroIce TEXT", "registradaPorUid TEXT", "registradaPor TEXT", "creadaEn INTEGER", "porCrear INTEGER NOT NULL DEFAULT 0")
                    .forEach { db.execSQL("ALTER TABLE averias ADD COLUMN $it") }
            }
        }

        val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `jornada_tramo` (`id` TEXT NOT NULL, `uid` TEXT NOT NULL, `dia` TEXT NOT NULL, `inicio` INTEGER NOT NULL, `fin` INTEGER, `tipo` TEXT NOT NULL, `labor` TEXT NOT NULL, `ordenSap` TEXT, `referencia` TEXT, `detalle` TEXT, `lugar` TEXT, `placa` TEXT, `participantesJson` TEXT, `kmInicio` REAL, `kmFin` REAL, `editado` INTEGER NOT NULL, `eliminado` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`uid`, `id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_jornada_tramo_uid_dia` ON `jornada_tramo` (`uid`, `dia`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `jornada_planilla` (`uid` TEXT NOT NULL, `dia` TEXT NOT NULL, `estado` TEXT NOT NULL, `firma` TEXT, `comentario` TEXT, `revisadoPor` TEXT, `revisadoEn` INTEGER, `pendiente` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`uid`, `dia`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `jornada_colaboracion` (`id` TEXT NOT NULL, `tipo` TEXT NOT NULL, `referencia` TEXT NOT NULL, `titulo` TEXT NOT NULL, `lugar` TEXT, `placaOrigen` TEXT NOT NULL, `placaDestino` TEXT NOT NULL, `origenUid` TEXT NOT NULL, `origenNombre` TEXT NOT NULL, `inicio` INTEGER NOT NULL, `fin` INTEGER, `pideKm` INTEGER NOT NULL, `pideMateriales` INTEGER NOT NULL, `estado` TEXT NOT NULL, `respInicio` INTEGER, `respFin` INTEGER, `respKmInicio` REAL, `respKmFin` REAL, `respTecnicosJson` TEXT, `respMaterialesJson` TEXT, `respDetalle` TEXT, `respNombre` TEXT, `aplicada` INTEGER NOT NULL, `pendiente` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_jornada_colaboracion_referencia` ON `jornada_colaboracion` (`referencia`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_jornada_colaboracion_placaDestino` ON `jornada_colaboracion` (`placaDestino`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `jornada_labor` (`id` TEXT NOT NULL, `nombre` TEXT NOT NULL, `categoria` TEXT NOT NULL, `ordenSap` TEXT, `agencia` TEXT, `ultimoUso` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_jornada_labor_nombre` ON `jornada_labor` (`nombre`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `jornada_config` (`clave` TEXT NOT NULL, `json` TEXT NOT NULL, `pendiente` INTEGER NOT NULL, PRIMARY KEY(`clave`))")
                db.execSQL("ALTER TABLE luminaria_reparacion ADD COLUMN horaInicio INTEGER")
                db.execSQL("ALTER TABLE luminaria_reparacion ADD COLUMN tecnicosJson TEXT")
            }
        }

        val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reporte_generado` (
                        `id` TEXT NOT NULL,
                        `tipoReporte` TEXT NOT NULL,
                        `formato` TEXT NOT NULL,
                        `nombreArchivo` TEXT NOT NULL,
                        `rutaLocal` TEXT NOT NULL,
                        `fechaGeneracion` INTEGER NOT NULL,
                        `enviadoCorreo` INTEGER NOT NULL DEFAULT 0,
                        `correoDestino` TEXT,
                        `fechaEnvio` INTEGER,
                        `usuarioUid` TEXT NOT NULL DEFAULT '',
                        `errorEnvio` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reporte_generado_usuarioUid` ON `reporte_generado` (`usuarioUid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reporte_generado_fechaGeneracion` ON `reporte_generado` (`fechaGeneracion`)")
            }
        }

        @Volatile private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tecniapp_room.db"
                )
                    .addMigrations(
                        MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27,
                        MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30,
                        MIGRATION_30_31,
                        MIGRATION_31_32,
                        MIGRATION_32_33,
                        MIGRATION_33_34,
                        MIGRATION_34_35,
                        MIGRATION_35_36
                    )
                    .fallbackToDestructiveMigrationFrom(true, 23)
                    .fallbackToDestructiveMigrationOnDowngrade(true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
