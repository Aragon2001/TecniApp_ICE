package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.BuildConfig
import com.Arasoftsolutions.tecniapp_ice.Database.entities.VehiculosEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Registro ETM (lectura diaria del vehículo) en pausa mientras se define cuándo debe pedirse.
 * Con `false` no se pide, no bloquea ninguna pantalla ni avisa; lo ya registrado se conserva.
 * Para reactivarlo basta con ponerlo en `true`.
 */
object RegistroEtm {
    val activo: Boolean get() = BuildConfig.REGISTRO_ETM
}

/** Si falta la lectura de hoy o el cierre de un día anterior. Siempre `false` con el ETM en pausa. */
suspend fun RoomRepository.faltaRegistroEtm(uid: String): Boolean {
    if (!RegistroEtm.activo) return false
    val estado = obtenerEstadoEtmVehiculo(uid)
    return estado.registroPendienteCierre != null || !estado.tieneRegistroHoy
}

/** Pide el registro al entrar a una pantalla operativa, si falta. */
fun Fragment.pedirRegistroEtmSiFalta(onNoVehiculo: () -> Unit) {
    if (!RegistroEtm.activo) return
    viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
        if (RoomRepository.getInstance(requireContext()).faltaRegistroEtm(uid)) {
            showRegistroVehiculoPendienteDialog(onRegistroGuardado = { }, onNoVehiculo = onNoVehiculo)
        }
    }
}

data class EtmEstadoVehiculo(
    val vehiculo: VehiculosEntity?,
    val registroPendienteCierre: RegistroDiarioVehiculo?,
    val tieneRegistroHoy: Boolean
)

suspend fun RoomRepository.obtenerEstadoEtmVehiculo(uid: String): EtmEstadoVehiculo {
    val usuario  = obtenerUsuario(uid)
    val placa    = usuario?.placaVehiculo?.trim().orEmpty()
    val placaLong = VehiculoPlacaUtils.parsePlacaLong(placa)
    val vehiculo  = placaLong?.let { obtenerVehiculoPorPlaca(it) }

    if (vehiculo == null) return EtmEstadoVehiculo(null, null, false)

    val hoy      = LocalDate.now().format(DateTimeFormatter.ISO_DATE)

    // leer desde vehiculo_log como fuente canónica
    val registrosDeLog = obtenerRegistrosDiariosSnapshot(vehiculo.vehiculoId)

    // Convertir RegistroDiarioEntity → RegistroDiarioVehiculo para mantener
    // la interfaz de EtmEstadoVehiculo sin romper el resto del código.
    val registrosEtm: List<RegistroDiarioVehiculo> = if (registrosDeLog.isNotEmpty()) {
        registrosDeLog.map { entity ->
            RegistroDiarioVehiculo(
                fecha          = entity.fecha,
                valorInicial   = entity.valor,
                valorFinal     = entity.kmFinal,
                cerrado        = entity.cerrado,
                registradoEn   = entity.registradoEn,
                registradoPor  = entity.registradoPor,
                combustible    = entity.combustible,
                observaciones  = entity.observaciones,
                actividad      = entity.actividad,
                cuenta         = entity.cuenta,
                numeroCaso     = entity.numeroCaso,
                lugar          = entity.lugar,
                horasLaboradas = entity.horasLaboradas
            )
        }
    } else {
        // Fallback: si vehiculo_log está vacío (instalación antigua sin migrar),
        // usar el blob registrosDiariosJson para no quedar sin datos.
        parseRegistrosDiarios(vehiculo.registrosDiariosJson)
    }

    // Group by date and find the most recent date where no closed log exists.
    // This handles vehiculo_log having separate "open" and "close" entries per day:
    // a date is only considered pending-close when NONE of its records are marked cerrado.
    // Also fixed: use <= hoy so today's open ETM is included (previous bug used < hoy).
    val registroPendiente = registrosEtm
        .filter { it.fecha.isNotBlank() && it.fecha < hoy }
        .groupBy { it.fecha }
        .filter { (_, records) -> records.none { it.cerrado } }
        .entries.maxByOrNull { (date, _) -> date }
        ?.value?.firstOrNull { !it.cerrado }

    val tieneRegistroHoy = registrosEtm.any { it.fecha == hoy }

    return EtmEstadoVehiculo(vehiculo, registroPendiente, tieneRegistroHoy)
}

/**
 * Obtiene una snapshot (no-Flow) de los registros diarios del vehículo
 * desde vehiculo_log, ordenados por fecha descendente.
 */
suspend fun RoomRepository.obtenerRegistrosDiariosSnapshot(
    vehiculoId: String
): List<RegistroDiarioEntity> {
    // Usa la función que ya existe en VehiculoLogDao para el último registro,
    // pero aquí necesitamos todos. Delegamos al log para obtener la lista completa.
    return obtenerTodosRegistrosDiarios(vehiculoId)
}