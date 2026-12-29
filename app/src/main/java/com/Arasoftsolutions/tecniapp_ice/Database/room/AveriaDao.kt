package com.Arasoftsolutions.tecniapp_ice.Database.room

import androidx.room.*
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import kotlinx.coroutines.flow.Flow

data class KilometrajeDeCaso(val vehiculo: String, val km: Double, val en: Long)

@Dao
interface AveriaDao {

    @Query(KILOMETRAJES)
    fun observarKilometrajes(desde: Long): Flow<List<KilometrajeDeCaso>>

    @Query(KILOMETRAJES)
    suspend fun kilometrajes(desde: Long): List<KilometrajeDeCaso>


@Query(
    """
    SELECT * FROM averias
    WHERE (:agenciasSize = 0 OR agenciaTag IN (:agencias))
      AND (:estado = '' OR lower(estado) = lower(:estado))
      AND (
        :q = '' OR
        caseId LIKE '%'||:q||'%' OR
        numeroIce LIKE '%'||:q||'%' OR
        nombreAgencia LIKE '%'||:q||'%' OR
        causa LIKE '%'||:q||'%' OR
        observaciones LIKE '%'||:q||'%' OR
        clientesAfectados LIKE '%'||:q||'%'
      )
    ORDER BY fechaInicioMillis DESC
    """
)
fun observe(
    agencias: List<String>,
    agenciasSize: Int,
    estado: String,
    q: String
): Flow<List<AveriaEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<AveriaEntity>)

    @Query("SELECT * FROM averias")
    suspend fun all(): List<AveriaEntity>

    @Query("SELECT * FROM averias WHERE caseId = :caseId LIMIT 1")
    suspend fun getByCaseId(caseId: String): AveriaEntity?

    @Query("SELECT * FROM averias WHERE isSynced = 0")
    suspend fun pendingSync(): List<AveriaEntity>

    @Query(
        """
        UPDATE averias SET
          estado = :nuevoEstado,
          tecnicoAsignadoUid = :uid,
          tecnicoAsignadoNombre = :nombre,
          vehiculoAsignado = :vehiculo,
          horaInicioMillis = COALESCE(horaInicioMillis, :horaInicio),
          lastUpdated = :lastUpdated,
          isSynced = 0
        WHERE caseId = :caseId
        """
    )
    suspend fun marcarAsignada(
        caseId: String,
        uid: String,
        nombre: String?,
        vehiculo: String?,
        horaInicio: Long,
        lastUpdated: Long,
        nuevoEstado: String = "Asignada"
    )

    @Query(
        """
        UPDATE averias SET
          estado = :nuevoEstado,
          causa = :causa,
          observaciones = :obs,
          horaInicioMillis = COALESCE(horaInicioMillis, :horaInicio),
          horaFinalMillis = :horaFinal,
          atencionHoraInicioMillis = :horaInicio,
          atencionHoraFinalMillis = :horaFinal,
          horaLlegadaMillis = :horaLlegada,
          kilometrajeInicio = :kmInicio,
          kilometrajeLlegada = :kmLlegada,
          kilometrajeFinal = :kmFinal,
          atendidoPorUid = :atendidoPorUid,
          atendidoPorNombre = :atendidoPorNombre,
          vehiculoAsignado = :vehiculo,
          materialesTexto = :materialesResumen,
          materialesDetalleJson = :materialesDetalle,
          tecnicosAtendieronJson = :tecnicosAtendieron,
          cliente = COALESCE(:cliente, cliente),
          localizacion = :localizacion,
          tipoAfectacion = :tipoAfectacion,
          numeroMedidor = :numeroMedidor,
          medidorCalle = :medidorCalle,
          medidorPueblo = :medidorPueblo,
          medidorMetros = :medidorMetros,
          medidorPoste = :medidorPoste,
          evidenciasJson = :evidenciasJson,
          lastUpdated = :lastUpdated,
          isSynced = 0
        WHERE caseId = :caseId
        """
    )
    suspend fun actualizarAtencion(
        caseId: String,
        causa: String?,
        obs: String?,
        horaInicio: Long?,
        horaFinal: Long?,
        horaLlegada: Long?,
        kmInicio: Double?,
        kmLlegada: Double?,
        kmFinal: Double?,
        atendidoPorUid: String?,
        atendidoPorNombre: String?,
        vehiculo: String?,
        materialesResumen: String?,
        materialesDetalle: String?,
        tecnicosAtendieron: String?,
        cliente: String?,
        localizacion: String?,
        tipoAfectacion: String?,
        numeroMedidor: String?,
        medidorCalle: String?,
        medidorPueblo: String?,
        medidorMetros: String?,
        medidorPoste: String?,
        evidenciasJson: String?,
        lastUpdated: Long,
        nuevoEstado: String
    )

    @Query(
        """
        UPDATE averias SET
          estado = 'Pendiente',
          idEstadoAve = 1,
          tecnicoAsignadoUid = NULL,
          tecnicoAsignadoNombre = NULL,
          vehiculoAsignado = NULL,
          atendidoPorUid = NULL,
          atendidoPorNombre = NULL,
          materialesTexto = NULL,
          causa = NULL,
          observaciones = NULL,
          horaInicioMillis = NULL,
          horaFinalMillis = NULL,
          atencionHoraInicioMillis = NULL,
          atencionHoraFinalMillis = NULL,
          horaLlegadaMillis = NULL,
          kilometrajeInicio = NULL,
          kilometrajeLlegada = NULL,
          kilometrajeFinal = NULL,
          materialesDetalleJson = NULL,
          tecnicosAtendieronJson = NULL,
          localizacion = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE localizacion END,
          tipoAfectacion = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE tipoAfectacion END,
          numeroMedidor = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE numeroMedidor END,
          medidorCalle = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE medidorCalle END,
          medidorPueblo = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE medidorPueblo END,
          medidorMetros = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE medidorMetros END,
          medidorPoste = CASE WHEN registradaPorUid IS NULL THEN NULL ELSE medidorPoste END,
          evidenciasJson = NULL,
          restablecidoMillis = NULL, kilometrajeRestablecido = NULL, causaTipo = NULL, proteccion = NULL, danosJson = NULL, emergencia = NULL,
          lastUpdated = :lastUpdated,
          isSynced = 0
        WHERE caseId = :caseId
        """
    )
    suspend fun revertirAPendiente(caseId: String, lastUpdated: Long)

    @Query(
        """
        UPDATE averias SET
          estado = :nuevoEstado,
          lastUpdated = :lastUpdated,
          isSynced = 0
        WHERE caseId = :caseId
        """
    )
    suspend fun marcarAnulada(
        caseId: String,
        nuevoEstado: String = "Anulada",
        lastUpdated: Long
    )

    /** Lo que se hizo en la red; acompaña a [actualizarAtencion]. */
    @Query(
        """
        UPDATE averias SET restablecidoMillis = :restablecido, kilometrajeRestablecido = :km, causaTipo = :causaTipo, proteccion = :proteccion,
          danosJson = :danos, reporteSupervisorJson = :reporte, emergencia = :emergencia
        WHERE caseId = :caseId
        """
    )
    suspend fun actualizarTrabajo(caseId: String, restablecido: Long?, km: Double?, causaTipo: String?, proteccion: String?, danos: String?, reporte: String?, emergencia: String?)

    /** Solo si nadie lo cambió mientras se enviaba. */
    @Query("UPDATE averias SET reporteSupervisorJson = :limpio WHERE caseId = :caseId AND reporteSupervisorJson = :enviado")
    suspend fun reporteEnviado(caseId: String, limpio: String?, enviado: String?)

    @Query("UPDATE averias SET vinculadaA = :principal, unionJson = :union, lastUpdated = :lastUpdated, isSynced = 0 WHERE caseId = :caseId")
    suspend fun vincular(caseId: String, principal: String?, union: String, lastUpdated: Long)

    /** Las que empezaron cerca de esa hora o están unidas al mismo caso. */
    @Query("SELECT * FROM averias WHERE fechaInicioMillis BETWEEN :desde AND :hasta OR caseId = :principal OR vinculadaA = :principal")
    fun observarFalla(desde: Long, hasta: Long, principal: String): Flow<List<AveriaEntity>>

    /** [lastUpdated] es la versión subida: si el caso se editó durante la subida, sigue pendiente. */
    @Query("UPDATE averias SET isSynced = 1, porCrear = 0 WHERE caseId = :caseId AND lastUpdated = :lastUpdated")
    suspend fun marcarSincronizado(caseId: String, lastUpdated: Long)

    @Query("SELECT * FROM averias WHERE lower(estado) <> 'resuelta' OR atencionHoraFinalMillis >= :desde")
    fun observeParaInicio(desde: Long): Flow<List<AveriaEntity>>

    /** Otra avería, sin contar las anuladas, que ya tiene ese número. */
    @Query("SELECT COUNT(*) FROM averias WHERE (caseId = :numero OR numeroIce = :numero) AND caseId <> :menos AND lower(estado) <> 'anulada'")
    suspend fun conNumero(numero: String, menos: String = ""): Int

    @Query("SELECT COUNT(*) FROM averias WHERE numeroIce = :numero AND caseId <> :menos")
    suspend fun registradasConNumero(numero: String, menos: String): Int

    @Query("UPDATE averias SET numeroIce = :numero, lastUpdated = :lastUpdated, isSynced = 0 WHERE caseId = :caseId")
    suspend fun actualizarNumeroIce(caseId: String, numero: String, lastUpdated: Long)

    /** Candidatas a compartir falla o lugar con [caseId]. [poste]: pueblo, calle y poste; `-` si no se conoce. */
    @Query(
        """
        SELECT * FROM averias WHERE caseId <> :caseId AND lower(estado) <> 'anulada' AND (
          (nise = :nise AND nise <> '') OR fechaInicioMillis BETWEEN :desde AND :hasta
          OR replace(localizacion, '-', '') LIKE :poste || '%' OR redJson LIKE '%"l":"' || :posteRed || '%')
        """
    )
    suspend fun cercanas(caseId: String, nise: String, poste: String, posteRed: String, desde: Long, hasta: Long): List<AveriaEntity>

    @Query("SELECT COUNT(*) FROM averias")
    suspend fun contar(): Int

    @Query("SELECT COUNT(*) FROM averias WHERE region IN (:regiones)")
    suspend fun contarPorRegion(regiones: List<String>): Int

    @Query("SELECT MAX(lastUpdated) FROM averias WHERE lastUpdated <= :hasta")
    suspend fun maxLastUpdated(hasta: Long): Long?

    /** Las que registró un técnico y ya tienen el número del ICE. */
    @Query("SELECT * FROM averias WHERE numeroIce IN (:numeros)")
    suspend fun conNumeros(numeros: List<String>): List<AveriaEntity>

    /** Hasta 999 ids por llamada (límite de SQLite). */
    @Query("SELECT * FROM averias WHERE caseId IN (:caseIds)")
    suspend fun getByCaseIds(caseIds: List<String>): List<AveriaEntity>

    @Query("""
        UPDATE averias SET
          cambioMedidorJson = :json,
          lastUpdated = :lastUpdated,
          isSynced = 0
        WHERE caseId = :caseId
    """)
    suspend fun actualizarCambioMedidorJson(caseId: String, json: String?, lastUpdated: Long)

    @Query("UPDATE averias SET direccion = :direccion WHERE caseId = :caseId")
    suspend fun actualizarDireccion(caseId: String, direccion: String)
}

private const val KILOMETRAJES = """
    SELECT vehiculoAsignado AS vehiculo, kilometrajeFinal AS km,
           COALESCE(atencionHoraFinalMillis, horaFinalMillis, lastUpdated) AS en
    FROM averias
    WHERE kilometrajeFinal > 0 AND vehiculoAsignado IS NOT NULL
      AND COALESCE(atencionHoraFinalMillis, horaFinalMillis, lastUpdated) >= :desde
"""
