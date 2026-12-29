package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.notifications.VehiculoNotifications
import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.AvisosPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.larga
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroEtm
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.cuando
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.falta
import com.Arasoftsolutions.tecniapp_ice.vehiculo.FichaVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Nivel
import com.Arasoftsolutions.tecniapp_ice.vehiculo.VehiculoRepository
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Cada mañana revisa el vehículo y si el último día de trabajo quedó sin registrar. Avisa cuando algo cambia y, si sigue vencido, una vez por semana. */
class VehiculoReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val repo = VehiculoRepository.getInstance(applicationContext)
        try {
            repo.sincronizar()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Sin red se avisa con lo que hay en el teléfono.
        }
        avisarSinActividad()
        val f = repo.propio() ?: return Result.success()
        if (RegistroEtm.activo) avisarRegistroDiario(f)
        avisarMantenimiento(f)
        return Result.success()
    }

    /** Una sola vez por día sin registro: el fin de semana no se repite lo del viernes. */
    private suspend fun avisarSinActividad() {
        val dia = JornadaRepository.getInstance(applicationContext).diasSinActividad(soloUltimo = true)?.firstOrNull() ?: return
        val previo = applicationContext.getSharedPreferences("planilla_avisos", Context.MODE_PRIVATE)
        if (previo.getString("sin_actividad", null) == dia.toString()) return
        val ayer = dia == JornadaRepository.hoy().minusDays(1)
        AvisosPlanilla.mostrar(
            applicationContext, ID_SIN_ACTIVIDAD, TipoAviso.PLANILLA, applicationContext.getString(if (ayer) R.string.ausencia_aviso_titulo else R.string.ausencia_aviso_titulo_dia),
            applicationContext.getString(R.string.ausencia_inicio, dia.larga().replaceFirstChar { it.lowercase() }), dia.toString()
        )
        previo.edit().putString("sin_actividad", dia.toString()).apply()
    }

    private suspend fun avisarRegistroDiario(f: FichaVehiculo) {
        val hoy = JornadaRepository.hoy().toString()
        if (RoomRepository.getInstance(applicationContext).obtenerRegistroDiarioPorFecha(f.vehiculo.id, hoy) != null) return
        VehiculoNotifications.notifyRegistroPendiente(
            applicationContext, "Registro diario pendiente", "El vehículo ${f.placa} aún no registra su lectura diaria."
        )
    }

    private fun avisarMantenimiento(f: FichaVehiculo) {
        val previo = applicationContext.getSharedPreferences("vehiculo_avisos", Context.MODE_PRIVATE)
        val urgentes = f.vencimientos.filter { it.nivel != Nivel.AL_DIA }
        if (urgentes.isEmpty()) return previo.edit().clear().apply()

        // Se identifica por el servicio y no por la distancia, que cambia todos los días.
        val estado = urgentes.joinToString("|") { "${it.servicio.id}:${it.nivel}" }
        val ahora = System.currentTimeMillis()
        val repetido = previo.getString("estado", null) == estado
        val tocaRepetir = urgentes.first().nivel == Nivel.VENCIDO && ahora - previo.getLong("en", 0) >= REPETIR_MS
        if (repetido && !tocaRepetir) return

        val primero = urgentes.first()
        val titulo = if (primero.nivel == Nivel.VENCIDO) R.string.vehiculo_aviso_vencido else R.string.vehiculo_aviso_pronto
        val lineas = urgentes.map { v ->
            val detalle = listOf(v.falta(applicationContext, f.medida), v.cuando(applicationContext, f.medida).replaceFirstChar { it.lowercase() }).filter { it.isNotBlank() }.joinToString(", ")
            if (urgentes.size == 1) detalle else "${v.servicio.tipo.texto}: ${detalle.replaceFirstChar { it.lowercase() }}"
        }
        VehiculoNotifications.notifyMantenimientoProximo(
            applicationContext, applicationContext.getString(titulo, primero.servicio.tipo.texto, f.placa), lineas.first(), lineas.joinToString("\n")
        )
        previo.edit().putString("estado", estado).putLong("en", ahora).apply()
    }

    companion object {
        private const val ID_SIN_ACTIVIDAD = 7_312
        private const val UNICO = "vehiculo_reminder_daily"
        private val REPETIR_MS = TimeUnit.DAYS.toMillis(7) - TimeUnit.HOURS.toMillis(6)

        fun scheduleDaily(context: Context) {
            val ahora = ZonedDateTime.now(ZONA_CR)
            val hoy = ahora.toLocalDate().atTime(7, 30).atZone(ZONA_CR)
            val proxima = if (hoy.isAfter(ahora)) hoy else hoy.plusDays(1)
            val trabajo = PeriodicWorkRequestBuilder<VehiculoReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(ahora, proxima).toMillis(), TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNICO, ExistingPeriodicWorkPolicy.UPDATE, trabajo)
        }
    }
}
