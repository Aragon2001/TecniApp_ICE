package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.Arasoftsolutions.tecniapp_ice.databinding.PanelCalleBinding
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.google.android.gms.maps.StreetViewPanorama
import com.google.android.gms.maps.StreetViewPanoramaView
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.StreetViewPanoramaLocation
import com.google.android.gms.maps.model.StreetViewSource

/** Street View junto al mapa, con el punto fijo en su lugar. Se crea al abrir y se destruye al cerrar: Google no deja reutilizar la vista. */
class CalleView(private val b: PanelCalleBinding, dueno: LifecycleOwner, private val alMirar: (Coordenada, Float) -> Unit) : DefaultLifecycleObserver {
    private var vista: StreetViewPanoramaView? = null
    private var panorama: StreetViewPanorama? = null
    private var destino: LatLng? = null
    private var activa = false
    private val sinFoto = Runnable { b.cargando.isVisible = false; b.sinFoto.isVisible = true }

    init { dueno.lifecycle.addObserver(this) }
    val abierta get() = vista != null

    fun mostrar(p: Coordenada, titulo: String, senas: String) {
        val punto = LatLng(p.lat, p.lng)
        destino = punto
        b.tvLugar.text = titulo
        b.tvSenas.text = senas
        b.tvSenas.isVisible = senas.isNotEmpty()
        b.puntoFijo.marcar(punto)
        b.sinFoto.isVisible = false
        b.cargando.isVisible = true
        b.root.removeCallbacks(sinFoto)
        b.root.postDelayed(sinFoto, 15_000)
        panorama?.let { return it.setPosition(punto, VistaCalleActivity.RADIO_FOTO, StreetViewSource.OUTDOOR) }
        if (vista != null) return
        val nueva = StreetViewPanoramaView(b.root.context)
        vista = nueva
        b.contenedor.addView(nueva, 0)
        nueva.onCreate(Bundle())
        nueva.onStart()
        if (activa) nueva.onResume()
        nueva.getStreetViewPanoramaAsync { s ->
            // Pudo cerrarse antes de que Google respondiera.
            if (vista !== nueva) return@getStreetViewPanoramaAsync
            panorama = s
            b.puntoFijo.usar(s)
            s.setOnStreetViewPanoramaCameraChangeListener { c -> b.puntoFijo.invalidate(); lugar()?.let { alMirar(it, c.bearing) } }
            // Google lo declara no nulo, pero llega nulo cuando no hay fotos cerca: sin el `?` la app se cierra.
            s.setOnStreetViewPanoramaChangeListener { l: StreetViewPanoramaLocation? ->
                b.root.removeCallbacks(sinFoto)
                if (l == null) b.root.postDelayed(sinFoto, 900)
                else {
                    b.cargando.isVisible = false
                    b.sinFoto.isVisible = false
                    b.puntoFijo.alCambiarFoto()
                    alMirar(Coordenada(l.position.latitude, l.position.longitude), s.panoramaCamera.bearing)
                }
            }
            destino?.let { s.setPosition(it, VistaCalleActivity.RADIO_FOTO, StreetViewSource.OUTDOOR) }
        }
    }

    private fun lugar() = panorama?.location?.position?.let { Coordenada(it.latitude, it.longitude) }

    fun cerrar() {
        b.root.removeCallbacks(sinFoto)
        panorama?.setOnStreetViewPanoramaChangeListener(null)
        panorama?.setOnStreetViewPanoramaCameraChangeListener(null)
        b.puntoFijo.usar(null)
        panorama = null
        vista?.let { if (activa) it.onPause(); it.onStop(); it.onDestroy(); b.contenedor.removeView(it as View) }
        vista = null
    }

    override fun onResume(owner: LifecycleOwner) { activa = true; vista?.onResume() }
    override fun onPause(owner: LifecycleOwner) { activa = false; vista?.onPause() }
    override fun onDestroy(owner: LifecycleOwner) = cerrar()
}
