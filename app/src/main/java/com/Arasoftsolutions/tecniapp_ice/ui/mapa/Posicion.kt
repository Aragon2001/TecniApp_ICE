package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.View
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** Sigue la posición y hacia dónde apunta el teléfono. */
class Posicion(private val context: Context, private val vista: () -> View?, private val alCambiar: (Ubicado) -> Unit) {
    private val gps = LocationServices.getFusedLocationProviderClient(context)
    private val sensores = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var ultima: Ubicado? = null
    private var declinacion = 0f
    private var avisado = 0L
    private var activa = false

    private val alUbicar = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            val l = r.lastLocation ?: return
            declinacion = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis()).declination
            // Sin brújula sirve la dirección del recorrido.
            val rumbo = ultima?.rumbo ?: if (l.hasBearing() && l.speed > 1.5f) l.bearing else null
            avisar(Ubicado(l.latitude, l.longitude, l.accuracy, rumbo))
        }
    }
    private val alGirar = object : SensorEventListener {
        private val matriz = FloatArray(9)
        private val girada = FloatArray(9)
        private val angulos = FloatArray(3)
        override fun onAccuracyChanged(s: Sensor?, n: Int) = Unit
        override fun onSensorChanged(e: SensorEvent) {
            val u = ultima ?: return
            val ahora = SystemClock.elapsedRealtime()
            if (ahora - avisado < 120) return
            SensorManager.getRotationMatrixFromVector(matriz, e.values)
            // En horizontal los ejes del teléfono no son los de la pantalla.
            val (x, y) = when (vista()?.display?.rotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            SensorManager.remapCoordinateSystem(matriz, x, y, girada)
            SensorManager.getOrientation(girada, angulos)
            val rumbo = (Math.toDegrees(angulos[0].toDouble()).toFloat() + declinacion + 360) % 360
            if (u.rumbo != null && abs((rumbo - u.rumbo + 540) % 360 - 180) < 2) return
            avisar(u.copy(rumbo = rumbo))
        }
    }

    private fun avisar(u: Ubicado) {
        avisado = SystemClock.elapsedRealtime()
        ultima = u
        alCambiar(u)
    }

    @SuppressLint("MissingPermission")
    fun seguir() {
        if (activa || !hayPermiso(context)) return
        activa = true
        gps.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000).setMinUpdateIntervalMillis(1500).build(), alUbicar, Looper.getMainLooper())
        sensores.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensores.registerListener(alGirar, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun parar() {
        if (!activa) return
        activa = false
        gps.removeLocationUpdates(alUbicar)
        sensores.unregisterListener(alGirar)
    }

    companion object {
        val PERMISOS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        fun hayPermiso(c: Context) = PERMISOS.any { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }

        /** Una sola lectura; `null` si no hay permiso o el teléfono no la da. */
        @SuppressLint("MissingPermission")
        suspend fun ahora(c: Context): Ubicado? {
            if (!hayPermiso(c)) return null
            val gps = LocationServices.getFusedLocationProviderClient(c)
            return try {
                val l = withTimeoutOrNull(12_000) { gps.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await() } ?: gps.lastLocation.await()
                l?.let { Ubicado(it.latitude, it.longitude, it.accuracy) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
    }
}
