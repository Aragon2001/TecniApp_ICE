package com.Arasoftsolutions.tecniapp_ice.Database.sync

import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException

/**
 * Sincronización completa de una persona: personal, materiales, catálogos de su subregión,
 * inventario de su vehículo y luminarias de su agencia. Baja solo lo que falta o cambió.
 */
class Synchronizer(private val repository: RoomRepository) {

    suspend fun syncSubregion(
        subregionId: String,
        onSyncProgress: (done: Int, total: Int, msg: String?, downloadedBytes: Long) -> Unit,
        onSyncSuccess: (Bajada) -> Unit,
        onSyncError: (Throwable) -> Unit
    ) {
        var total = Bajada.NADA
        // Sin aprobar, el servidor no entrega datos: no hay nada que bajar.
        if (FirebaseAuth.getInstance().currentUser?.uid?.let { repository.obtenerUsuario(it) }.esperaAprobacion) return onSyncSuccess(total)
        try {
            AppSyncCoordinator.runExclusive {
                val scope = FirebaseAuth.getInstance().currentUser?.uid?.let { repository.buildUserScope(it) }
                val vehiculo = scope?.vehiculoKey?.trim().orEmpty()
                val agencia = scope?.agenciaTag?.trim().orEmpty()
                val pasos = (RoomRepository.SUBREGION_SYNC_STEPS + 2 +
                    (if (vehiculo.isNotEmpty()) 1 else 0) + (if (agencia.isNotEmpty()) 1 else 0)) * 100
                var hecho = 0

                suspend fun paso(texto: String, bloque: suspend () -> Bajada) {
                    onSyncProgress(hecho, pasos, texto, total.bytes)
                    total += bloque()
                    hecho += 100
                    onSyncProgress(hecho, pasos, texto, total.bytes)
                }

                paso("Revisando personal…") { repository.syncTecnicos() }
                paso("Revisando materiales…") { repository.syncMateriales() }
                val previo = hecho
                val bajado = total.bytes
                total += repository.syncSubregion(subregionId) { subHecho, _, texto, bytes ->
                    onSyncProgress(previo + subHecho, pasos, texto, bajado + bytes)
                }
                hecho = previo + RoomRepository.SUBREGION_SYNC_STEPS * 100
                if (vehiculo.isNotEmpty()) paso("Revisando inventario…") {
                    Bajada(repository.syncInventarioVehiculo(vehiculo.toIntOrNull() ?: 0, vehiculo))
                }
                if (agencia.isNotEmpty()) paso("Revisando luminarias…") {
                    // Lo demás ya quedó guardado: un fallo aquí no debe anularlo.
                    try {
                        Bajada(repository.syncLuminariasAgencia(agencia))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ErrorReporter.registrar("sincronización: luminarias", e)
                        Bajada.NADA
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e // la pantalla se cerró; no es un fallo de sincronización
        } catch (e: Exception) {
            ErrorReporter.registrar("sincronización", e)
            onSyncError(e)
            return
        }
        // Fuera del try: un error al navegar no debe mostrarse como fallo de sincronización.
        onSyncSuccess(total)
    }
}
