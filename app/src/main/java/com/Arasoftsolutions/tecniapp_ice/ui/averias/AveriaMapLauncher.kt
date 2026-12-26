package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.VistaCalleActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale

/** Pregunta con qué abrir una coordenada. Las mismas opciones que `ComoLlegar.tsx` en la web. */
object AveriaMapLauncher {

    private const val FIELD_MAPS = "com.esri.fieldmaps"
    private const val GOOGLE_MAPS = "com.google.android.apps.maps"
    private const val WAZE = "com.waze"

    /**
     * El mapa del ICE en Field Maps. Sin este identificador la app abre, pero ignora la coordenada:
     * Esri exige `itemID` junto con `center`. También sirve con el mapa descargado y sin red.
     */
    private const val MAPA_FIELD_MAPS = "117a74cb5ed64fe2b2abdc85a491c98e"

    private class Opcion(
        val nombre: String,
        @DrawableRes val icono: Int?,
        /** Se intentan en orden hasta que uno abra. */
        val intents: List<Intent>,
        val error: String,
        val abrir: ((Context) -> Unit)? = null
    )

    fun show(
        context: Context,
        lat: Double,
        lng: Double,
        label: String? = null,
        conStreetView: Boolean = true,
        onUnavailable: (() -> Unit)? = null
    ) {
        if (lat == 0.0 || lng == 0.0) {
            onUnavailable?.invoke()
            return
        }
        val opciones = opciones(lat, lng, label, conStreetView)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.averia_map_select_app)
            .setAdapter(OpcionesAdapter(context, opciones)) { _, cual -> abrir(context, opciones[cual]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun abrir(context: Context, opcion: Opcion) {
        opcion.abrir?.let { return it(context) }
        for (intent in opcion.intents) {
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // Se prueba el siguiente formato.
            }
        }
        Toast.makeText(context, opcion.error, Toast.LENGTH_LONG).show()
    }

    private fun opciones(lat: Double, lng: Double, label: String?, conStreetView: Boolean): List<Opcion> {
        val punto = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        val nombre = label?.takeIf { it.isNotBlank() }?.let { "(${Uri.encode(it)})" }.orEmpty()
        val campo = "referenceContext=center&itemID=$MAPA_FIELD_MAPS&center=$punto&scale=2257"
        return listOfNotNull(
            Opcion("Google Maps", null, listOf(ver("geo:$punto?q=$punto$nombre", GOOGLE_MAPS)), "Google Maps no está disponible."),
            Opcion("Street View", R.drawable.ic_street_view, emptyList(), "") { VistaCalleActivity.abrir(it, lat, lng, label) }
                .takeIf { conStreetView },
            Opcion("Navegar con Waze", R.drawable.waze, listOf(ver("waze://?ll=$punto&navigate=yes", WAZE)), "Waze no está instalado."),
            Opcion("Navegar con Google Maps", R.drawable.ic_navegar_maps, listOf(ver("google.navigation:q=$punto", GOOGLE_MAPS)), "Google Maps no está disponible."),
            Opcion(
                "Field Maps",
                R.drawable.field_maps,
                listOf(ver("https://fieldmaps.arcgis.app/?$campo", FIELD_MAPS), ver("arcgis-fieldmaps://?$campo", FIELD_MAPS)),
                "Field Maps no está instalado."
            )
        )
    }

    private fun ver(uri: String, paquete: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(paquete)

    private class OpcionesAdapter(context: Context, items: List<Opcion>) : ArrayAdapter<Opcion>(context, 0, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_map_app_option, parent, false)
            val opcion = getItem(position) ?: return view
            val icono = opcion.icono?.let { AppCompatResources.getDrawable(context, it) }
                ?: runCatching { context.packageManager.getApplicationIcon(GOOGLE_MAPS) }.getOrNull()
                ?: AppCompatResources.getDrawable(context, R.drawable.map_24px)
            view.findViewById<ImageView>(R.id.imgAppIcon).setImageDrawable(icono)
            view.findViewById<TextView>(R.id.tvAppName).text = opcion.nombre
            return view
        }
    }
}
