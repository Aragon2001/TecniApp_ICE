package com.Arasoftsolutions.tecniapp_ice.fcm

import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaWorker
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.AvisosPlanilla
import android.util.Log
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaNotificationDispatcher
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaNotificationPreferences
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasForegroundTracker
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriasRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ZonasAtencion
import com.Arasoftsolutions.tecniapp_ice.ui.averias.shouldNotifyForAgency
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.ProgramacionNotifications
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class TecniAppMessagingService : FirebaseMessagingService() {

    private val repo by lazy {
        AveriasRepository(AppDatabase.getInstance(applicationContext))
    }

    override fun onNewToken(token: String) {
        // Sin sesión no hay a quién asociarlo; se registra al iniciarla.
        runBlocking { TokenAvisos.registrar(applicationContext) }
    }

    // =====================================================
    // MENSAJE RECIBIDO
    // =====================================================

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        val data = remoteMessage.data
        if (data.isEmpty()) {
            Log.w(TAG, "Mensaje FCM vacío")
            return
        }

        // Programación asignada a la cuadrilla (Cloud Function notifyProgramacionAssigned)
        if (data["type"]?.trim()?.uppercase() == "PROGRAMACION_ASSIGNED") {
            val programacionId = data["programacionId"]?.trim().orEmpty()
            if (programacionId.isBlank()) {
                Log.w(TAG, "PROGRAMACION_ASSIGNED sin programacionId — ignorado")
                return
            }
            Log.d(TAG, "FCM programación asignada id=$programacionId")
            ProgramacionNotifications.notifyAsignada(
                this,
                programacionId = programacionId,
                datos = data
            )
            return
        }

        // Aviso de planillas: otra cuadrilla pide datos o la jefatura revisó una planilla.
        if (data["type"] == "PLANILLA") {
            AvisosPlanilla.mostrar(
                this, data["id"].orEmpty().hashCode(), TipoAviso.dePlanilla(data["clase"]),
                data["titulo"].orEmpty(), data["texto"].orEmpty(), data["dia"]
            )
            JornadaWorker.ahora(this)
            return
        }

        val caseId = data["caseId"]
        if (caseId.isNullOrBlank()) {
            Log.w(TAG, "Mensaje ignorado: caseId faltante")
            return
        }

        val evento = data["evento"]?.trim()?.lowercase()
        // Solo procesar eventos de nueva avería o avería asignada
        if (evento != null && evento != "nueva_averia" && evento != "averia_asignada" && evento != "averia_resuelta") {
            Log.d(TAG, "Evento ignorado: evento=$evento caseId=$caseId")
            return
        }

        val estadoRaw = data["estado"] ?: data["estadoClor"] ?: "PENDIENTE"
        val estadoClor = data["estadoClor"]?.trim()?.uppercase()

        Log.d(TAG, "FCM caseId=$caseId evento=$evento estadoRaw=$estadoRaw estadoClor=$estadoClor")

        val averia = buildAveriaFromMessage(caseId, data, estadoRaw, estadoClor)

        // Insertar/Actualizar en Room
        // Síncrono a propósito: Android puede destruir el servicio en cuanto este método termina, y
        // una corrutina suelta se cancelaba con la avería sin guardar. Corre en un hilo de FCM.
        try {
            runBlocking { withTimeout(8_000L) { repo.upsertFromPush(averia) } }
        } catch (e: Exception) {
            Log.e(TAG, "Error insertando en Room caseId=$caseId", e)
        }

        val resuelta = evento != "averia_asignada" && (estadoClor == "RESUELTA" || evento == "averia_resuelta")
        // Con la lista abierta, el cambio a resuelta ya se ve; lo nuevo y lo asignado sí debe sonar.
        if (resuelta && AveriasForegroundTracker.isAveriasVisible) return

        // Una avería asignada a la cuadrilla no depende de las preferencias de agencias.
        if (evento == "averia_asignada") {
            AveriaNotificationDispatcher.notifyAssignedCase(this, averia)
            return
        }

        // Verificar preferencias del usuario
        if (!runBlocking { AveriaNotificationPreferences.debeAvisar(this@TecniAppMessagingService) }) {
            Log.d(TAG, "Notificaciones desactivadas por usuario")
            return
        }

        val agencyFilters = AveriaNotificationPreferences.normalizedAgencies(this)
        // El servidor ya calculó quién la atiende en este turno; sin ese dato, con las zonas del teléfono.
        val atienden = data["atiende"]?.split(',')?.filter { it.isNotBlank() }?.ifEmpty { null } ?: ZonasAtencion.atienden(averia)
        if (!shouldNotifyForAgency(averia, agencyFilters, atienden)) {
            Log.d(TAG, "Filtrado por agencia para caseId=$caseId")
            return
        }

        if (resuelta) {
            AveriaNotificationDispatcher.notifyResolvedCases(this, listOf(averia))
        } else {
            AveriaNotificationDispatcher.notifyNewCases(this, listOf(averia))
        }
    }

    // =====================================================
    // BUILD ENTITY DESDE FCM
    // =====================================================

    private fun buildAveriaFromMessage(
        caseId: String,
        data: Map<String, String>,
        estadoRaw: String,
        estadoClor: String?
    ): AveriaEntity {

        val agencia = data["agencia"]
        val nombreAgencia = data["nombreAgencia"] ?: agencia
        val descripcion = data["descripcion"]

        val lastUpdated = data["lastUpdated"]?.toLongOrNull() ?: System.currentTimeMillis()
        val fechaInicio = data["fechaInicioMillis"]?.toLongOrNull() ?: lastUpdated

        // localizacion comes from the FCM payload (may be blank for CLOR-sourced events);
        // do NOT substitute descripcion here — that causes the notification to show the
        // observaciones text labeled as "Localización".
        val localizacion = data["localizacion"]?.takeIf { it.isNotBlank() }

        return AveriaEntity(
            caseId = caseId,
            estado = estadoRaw,
            estadoClor = estadoClor,
            agencia = agencia,
            nombreAgencia = nombreAgencia,
            agenciaTag = data["agenciaTag"] ?: agencia ?: "",
            region = data["region"],
            localizacion = localizacion,
            direccion = data["direccion"]?.takeIf { it.isNotBlank() },
            observaciones = descripcion,
            nise = data["nise"],
            causa = data["causa"],
            clientesAfectados = data["clientesAfectados"],
            vehiculoAsignado = data["vehiculoAsignado"]?.takeIf { it.isNotBlank() },
            tecnicoAsignadoNombre = data["tecnicoAsignadoNombre"]?.takeIf { it.isNotBlank() },
            lat = data["lat"]?.toDoubleOrNull(),
            lng = data["lng"]?.toDoubleOrNull(),
            fechaInicioMillis = fechaInicio,
            numeroIce = data["numeroIce"]?.takeIf { it.isNotBlank() },
            registradaPorUid = data["registradaPorUid"]?.takeIf { it.isNotBlank() },
            registradaPor = data["registradaPor"]?.takeIf { it.isNotBlank() },
            lastUpdated = lastUpdated,
            isSynced = true
        )
    }

    private companion object {
        const val TAG = "TecniAppFCM"
    }
}
