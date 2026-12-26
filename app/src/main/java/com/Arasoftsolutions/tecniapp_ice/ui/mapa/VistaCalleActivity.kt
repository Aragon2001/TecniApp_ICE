package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityVistaCalleBinding
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaMapLauncher
import com.google.android.gms.maps.StreetViewPanoramaView
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.StreetViewPanoramaLocation
import com.google.android.gms.maps.model.StreetViewSource
import java.time.LocalDate

/** Street View de cualquier coordenada, con el punto fijo en su lugar. */
class VistaCalleActivity : AppCompatActivity() {

    private lateinit var b: ActivityVistaCalleBinding
    private lateinit var vista: StreetViewPanoramaView
    private val sinFoto = Runnable {
        b.cargando.isVisible = false
        b.sinFoto.isVisible = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityVistaCalleBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(barras.left, barras.top, barras.right, barras.bottom)
            insets
        }
        val lat = intent.getDoubleExtra(LAT, 0.0)
        val lng = intent.getDoubleExtra(LNG, 0.0)
        val titulo = intent.getStringExtra(TITULO)
        val punto = LatLng(lat, lng)
        b.barra.title = titulo?.takeIf { it.isNotBlank() } ?: getString(R.string.localizacion_street_view_title)
        b.barra.subtitle = getString(R.string.localizacion_coordenadas_format, lat, lng)
        b.barra.setNavigationOnClickListener { finish() }
        b.btnVerPunto.setOnClickListener { b.puntoFijo.mirarAlPunto() }
        b.btnAbrirCon.setOnClickListener { AveriaMapLauncher.show(this, lat, lng, titulo, conStreetView = false) }

        vista = StreetViewPanoramaView(this)
        b.contenedor.addView(vista, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        vista.onCreate(savedInstanceState?.getBundle(VISTA))
        b.puntoFijo.marcar(punto)
        // Si el servicio no responde también hay que decirlo.
        b.root.postDelayed(sinFoto, 15_000)
        vista.getStreetViewPanoramaAsync { p ->
            b.puntoFijo.usar(p)
            p.setOnStreetViewPanoramaCameraChangeListener { b.puntoFijo.invalidate() }
            // Google lo declara no nulo, pero llega nulo cuando no hay fotos cerca: sin el `?` la app se cierra.
            p.setOnStreetViewPanoramaChangeListener { lugar: StreetViewPanoramaLocation? ->
                b.root.removeCallbacks(sinFoto)
                if (lugar == null) {
                    b.root.postDelayed(sinFoto, 900)
                } else {
                    b.cargando.isVisible = false
                    b.sinFoto.isVisible = false
                    b.puntoFijo.alCambiarFoto()
                }
            }
            p.setPosition(punto, RADIO_FOTO, StreetViewSource.OUTDOOR)
        }
    }

    override fun onStart() { super.onStart(); vista.onStart() }
    override fun onResume() { super.onResume(); vista.onResume() }
    override fun onPause() { vista.onPause(); super.onPause() }
    override fun onStop() { vista.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); vista.onLowMemory() }
    override fun onDestroy() {
        b.root.removeCallbacks(sinFoto)
        b.puntoFijo.usar(null)
        vista.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(VISTA, Bundle().also { vista.onSaveInstanceState(it) })
    }

    companion object {
        private const val LAT = "lat"
        private const val LNG = "lng"
        private const val TITULO = "titulo"
        private const val VISTA = "vista"

        /** Metros alrededor del punto en los que se acepta una foto. */
        const val RADIO_FOTO = 120

        /** Google da 5.000 vistas al mes entre todos los teléfonos; las demás se abren en Google Maps, que no cobra. */
        private const val VISTAS_POR_DIA = 12

        fun intent(context: Context, lat: Double, lng: Double, titulo: String?): Intent =
            Intent(context, VistaCalleActivity::class.java).putExtra(LAT, lat).putExtra(LNG, lng).putExtra(TITULO, titulo)

        fun abrirEnGoogleMaps(context: Context, lat: Double, lng: Double) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=$lat,$lng")))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, R.string.localizacion_street_view_empty, Toast.LENGTH_LONG).show()
            }
        }

        fun abrir(context: Context, lat: Double, lng: Double, titulo: String?) =
            if (contar(context)) context.startActivity(intent(context, lat, lng, titulo)) else abrirEnGoogleMaps(context, lat, lng)

        /** Apunta una vista más; `false` si ya se usaron las de hoy. */
        fun contar(context: Context): Boolean {
            val prefs = context.getSharedPreferences("vistas_calle", Context.MODE_PRIVATE)
            val hoy = LocalDate.now().toString()
            val usadas = if (prefs.getString("dia", null) == hoy) prefs.getInt("usadas", 0) else 0
            if (usadas >= VISTAS_POR_DIA) return false
            prefs.edit().putString("dia", hoy).putInt("usadas", usadas + 1).apply()
            return true
        }
    }
}
