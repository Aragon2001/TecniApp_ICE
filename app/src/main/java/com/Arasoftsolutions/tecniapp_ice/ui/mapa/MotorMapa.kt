package com.Arasoftsolutions.tecniapp_ice.ui.mapa

import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point

/** Dónde está el teléfono; [margen] en metros y [rumbo] hacia dónde apunta. */
data class Ubicado(val lat: Double, val lng: Double, val margen: Float = 0f, val rumbo: Float? = null)

interface EventosMapa {
    fun alListo(motor: MotorMapa) = Unit
    fun alMover(l: Limites, zoom: Double) = Unit
    /** La persona movió el mapa con los dedos. */
    fun alArrastrar() = Unit
    fun alTocarAveria(id: String) = Unit
    fun alTocarRed(datos: Map<String, String>, punto: Coordenada) = Unit
    fun alTocarVacio(punto: Coordenada) = Unit
}

/**
 * OpenStreetMap con la red del ICE encima. Las capas vienen de `assets/mapa/capas.json`, el mismo archivo que usa la
 * web: se generan allá con `node herramientas/capas.mjs` y no se editan a mano.
 */
class MotorMapa(caja: ViewGroup, private val dueno: LifecycleOwner, estado: Bundle?, private val eventos: EventosMapa, enHoja: Boolean = false) : DefaultLifecycleObserver {
    private val context: Context = caja.context
    private val densidad = context.resources.displayMetrics.density
    private val vista: MapView
    private var mapa: MapLibreMap? = null
    private var estilo: Style? = null
    private var viva = true
    private val capas by lazy { JSONObject(context.assets.open("mapa/capas.json").bufferedReader().use { it.readText() }) }
    private val grupos = HashMap<String, MutableList<String>>()
    /** Lo último que se pidió poner en cada fuente: se repone si el dato llega antes que el estilo. */
    private val puestos = HashMap<String, List<Figura>>()

    init {
        MapLibre.getInstance(context.applicationContext)
        // Dentro de una hoja que se desliza hace falta la textura; en la pantalla normal la superficie es más rápida.
        vista = MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(enHoja))
        caja.addView(vista, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        vista.onCreate(estado?.getBundle(ESTADO))
        dueno.lifecycle.addObserver(this)
        vista.getMapAsync { m ->
            if (!viva) return@getMapAsync
            mapa = m
            preparar(m, estado == null)
        }
    }

    private fun preparar(m: MapLibreMap, nuevo: Boolean) {
        m.uiSettings.apply {
            isLogoEnabled = false
            isTiltGesturesEnabled = false
            attributionGravity = Gravity.BOTTOM or Gravity.START
            compassGravity = Gravity.TOP or Gravity.START
            setCompassMargins(dp(16), dp(84), 0, 0)
        }
        m.setMaxZoomPreference(21.0)
        if (nuevo) m.cameraPosition = CameraPosition.Builder().target(LatLng(CENTRO.lat, CENTRO.lng)).zoom(7.5).build()
        m.addOnCameraIdleListener(::avisar)
        m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) eventos.alArrastrar() }
        m.addOnMapClickListener { p -> tocar(m, p); true }
        dueno.lifecycleScope.launch(ErrorReporter.handler) {
            val oscuro = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val base = withContext(Dispatchers.IO) { conRed(EstiloBase.leer(context, oscuro), oscuro) }
            val iconos = withContext(Dispatchers.IO) { leerIconos() }
            if (!viva) return@launch
            m.setStyle(Style.Builder().fromJson(base).apply { iconos.forEach { (n, b) -> withImage(n, b) } }) { s ->
                if (!viva) return@setStyle
                estilo = s
                puestos.toMap().forEach { (f, l) -> datos(f, l) }
                ocultos.forEach { mostrar(it, false) }
                eventos.alListo(this@MotorMapa)
                avisar()
            }
        }
    }

    private fun leerIconos() = capas.getJSONArray("iconos").let { l -> (0 until l.length()).map(l::getString) }.mapNotNull { n ->
        val bitmap = context.assets.open("mapa/$n.png").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) }
        // Se dibujaron al triple del tamaño en que se ven.
        bitmap?.let { it.density = 480; n to it }
    }

    /** Agrega al mapa base las fuentes y las capas de la red. */
    private fun conRed(base: JSONObject, oscuro: Boolean): String {
        val tonos = capas.getJSONObject("colores").getJSONObject(if (oscuro) "oscuro" else "claro")
        fun pintar(v: Any?): Any? = when (v) {
            is String -> if (v.startsWith("@")) tonos.optString(v.drop(1), v) else v
            is JSONArray -> JSONArray().also { r -> for (i in 0 until v.length()) r.put(pintar(v.get(i))) }
            is JSONObject -> JSONObject().also { r -> v.keys().forEach { k -> r.put(k, pintar(v.get(k))) } }
            else -> v
        }
        val fuentes = base.getJSONObject("sources")
        capas.getJSONArray("fuentes").let { l -> for (i in 0 until l.length()) fuentes.put(l.getString(i), JSONObject().put("type", "geojson").put("tolerance", 0.2).put("data", JSONObject(VACIA))) }
        val destino = base.getJSONArray("layers")
        val l = capas.getJSONArray("capas")
        for (i in 0 until l.length()) {
            val c = l.getJSONObject(i)
            val capa = pintar(c.getJSONObject("capa")) as JSONObject
            grupos.getOrPut(c.getString("grupo")) { mutableListOf() } += capa.getString("id")
            destino.put(capa)
        }
        return base.toString()
    }

    private fun avisar() {
        val m = mapa ?: return
        val b = m.projection.visibleRegion.latLngBounds
        eventos.alMover(Limites(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast), m.cameraPosition.zoom)
    }

    /** Un dedo no acierta a un punto de cinco píxeles: se busca alrededor del toque. */
    private fun tocar(m: MapLibreMap, p: LatLng) {
        if (estilo == null) return
        val donde = m.projection.toScreenLocation(p)
        for (r in listOf(6 * densidad, 18 * densidad)) {
            val zona = RectF(donde.x - r, donde.y - r, donde.x + r, donde.y + r)
            for (capa in TOCABLES) {
                val f = m.queryRenderedFeatures(zona, capa).firstOrNull() ?: continue
                val datos = f.properties()?.entrySet().orEmpty().filter { it.value.isJsonPrimitive }.associate { it.key to it.value.asString }
                val punto = (f.geometry() as? Point)?.let { Coordenada(it.latitude(), it.longitude()) } ?: Coordenada(p.latitude, p.longitude)
                when (capa) {
                    "averias" -> eventos.alTocarAveria(datos["id"].orEmpty())
                    "pin" -> Unit
                    else -> eventos.alTocarRed(datos, punto)
                }
                return
            }
        }
        eventos.alTocarVacio(Coordenada(p.latitude, p.longitude))
    }

    // ─── Lo que se dibuja ──

    fun datos(fuente: String, figuras: List<Figura>) {
        puestos[fuente] = figuras
        val s = estilo ?: return
        dueno.lifecycleScope.launch(ErrorReporter.handler) {
            val json = withContext(Dispatchers.Default) { coleccion(figuras) }
            if (viva && estilo === s && puestos[fuente] === figuras) s.getSourceAs<GeoJsonSource>(fuente)?.setGeoJson(json)
        }
    }

    private val ocultos = HashSet<String>()
    fun mostrar(grupo: String, si: Boolean) {
        if (si) ocultos -= grupo else ocultos += grupo
        val s = estilo ?: return
        grupos[grupo].orEmpty().forEach { s.getLayer(it)?.setProperties(PropertyFactory.visibility(if (si) "visible" else "none")) }
    }

    /** Los metros se vuelven píxeles en el acercamiento 22, y de ahí el estilo los reduce. */
    fun ubicacion(u: Ubicado?) = datos("yo", listOfNotNull(u?.let {
        val porPixel = 156_543 * cos(Math.toRadians(it.lat)) / 2.0.pow(23)
        Figura(Coordenada(it.lat, it.lng), buildMap { put("margen", (min(300f, it.margen) / porPixel).toString()); it.rumbo?.let { r -> put("rumbo", r.toString()) } })
    }))

    /** Desde dónde y hacia dónde mira Street View. */
    fun mirada(punto: Coordenada?, rumbo: Float) = datos("vista", listOfNotNull(punto?.let { Figura(it, mapOf("rumbo" to rumbo.toString())) }))

    // ─── La cámara ──

    val centro: Coordenada get() = mapa?.cameraPosition?.target?.let { Coordenada(it.latitude, it.longitude) } ?: CENTRO
    val zoom: Double get() = mapa?.cameraPosition?.zoom ?: 0.0
    fun ir(p: Coordenada, zoom: Double = 17.0) { mapa?.let { it.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lng), max(it.cameraPosition.zoom, zoom)), 500) } }
    fun poner(p: Coordenada, zoom: Double) { mapa?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lng), zoom)) }
    fun acercar(n: Double) { mapa?.easeCamera(CameraUpdateFactory.zoomBy(n), 200) }

    /** [arriba] y [abajo]: dp que tapan el buscador y la tarjeta. */
    fun encuadrar(puntos: List<Coordenada>, arriba: Int = 96, abajo: Int = 96) {
        val m = mapa ?: return
        if (puntos.isEmpty()) return
        val caja = LatLngBounds.from(puntos.maxOf { it.lat } + 1e-5, puntos.maxOf { it.lng } + 1e-5, puntos.minOf { it.lat } - 1e-5, puntos.minOf { it.lng } - 1e-5)
        val lado = dp(40)
        // En una pantalla muy baja los márgenes no dejarían mapa.
        val cabe = vista.height > dp(arriba + abajo + 80)
        val c = m.getCameraForLatLngBounds(caja, intArrayOf(lado, if (cabe) dp(arriba) else lado, lado, if (cabe) dp(abajo) else lado)) ?: return
        m.easeCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(c).zoom(min(c.zoom, 17.0)).build()), 500)
    }

    private fun dp(n: Int) = (n * densidad).toInt()

    // ─── Ciclo de vida ──

    override fun onStart(owner: LifecycleOwner) = vista.onStart()
    override fun onResume(owner: LifecycleOwner) = vista.onResume()
    override fun onPause(owner: LifecycleOwner) = vista.onPause()
    override fun onStop(owner: LifecycleOwner) = vista.onStop()
    override fun onDestroy(owner: LifecycleOwner) {
        viva = false
        estilo = null
        mapa = null
        vista.onDestroy()
        (vista.parent as? ViewGroup)?.removeView(vista)
    }

    fun guardar(estado: Bundle) { if (viva) estado.putBundle(ESTADO, Bundle().also(vista::onSaveInstanceState)) }
    fun pocaMemoria() { if (viva) vista.onLowMemory() }
    /** Para las pruebas y para lectores de pantalla. */
    val comoVista: View get() = vista

    companion object {
        val CENTRO = Coordenada(9.9, -84.0)
        private const val ESTADO = "mapa_libre"
        private const val VACIA = """{"type":"FeatureCollection","features":[]}"""
        private val NUMEROS = setOf("margen", "rumbo", "orden", "radio", "pin")
        /** De lo más importante a lo menos. */
        private val TOCABLES = listOf("averias", "pin", "equipos", "trafos", "medidores", "postes", "lamparas", "primaria", "primaria-sub", "secundaria", "secundaria-sub", "triplex", "alumbrado-linea")

        fun coleccion(figuras: List<Figura>): String = buildString(figuras.size * 160 + 64) {
            append("""{"type":"FeatureCollection","features":[""")
            figuras.forEachIndexed { i, f ->
                if (i > 0) append(',')
                append("""{"type":"Feature","properties":{""")
                var primero = true
                f.datos.forEach { (k, v) ->
                    if (!primero) append(',')
                    primero = false
                    append('"').append(k).append("\":")
                    if (k in NUMEROS) append(v) else append(JSONObject.quote(v))
                }
                append("""},"geometry":{"type":""").append(if (f.puntos.size > 1) "\"LineString\",\"coordinates\":[" else "\"Point\",\"coordinates\":")
                f.puntos.forEachIndexed { j, p -> if (j > 0) append(','); append('[').append(p.lng).append(',').append(p.lat).append(']') }
                if (f.puntos.size > 1) append(']')
                append("}}")
            }
            append("]}")
        }
    }
}

/** El mapa base de OpenFreeMap: gratuito, sin clave ni tope de consultas. Queda una copia para abrir sin conexión. */
private object EstiloBase {
    private const val SITIO = "https://tiles.openfreemap.org"
    private const val VIGENCIA = 7 * 86_400_000L
    /** Edificios en relieve y comercios: estorban para leer la red. */
    private val SOBRAN = Regex("^(building-3d|poi_r20|poi_r7|natural_earth|highway-shield)")
    private val http by lazy { OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build() }

    fun leer(context: Context, oscuro: Boolean): JSONObject {
        val nombre = if (oscuro) "fiord" else "liberty"
        val copia = File(File(context.filesDir, "mapa").apply { mkdirs() }, "estilo-$nombre.json")
        fun guardado() = if (copia.exists()) runCatching { JSONObject(copia.readText()) }.getOrNull() else null
        val base = (if (System.currentTimeMillis() - copia.lastModified() < VIGENCIA) guardado() else null) ?: try {
            http.newCall(Request.Builder().url("$SITIO/styles/$nombre").build()).execute().use { r ->
                check(r.isSuccessful) { "Mapa base: ${r.code}" }
                val t = r.body!!.string()
                JSONObject(t).also { copia.writeText(t) }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { guardado() } ?: return liso(oscuro)
        val capas = base.getJSONArray("layers")
        base.put("layers", JSONArray().also { r -> for (i in 0 until capas.length()) capas.getJSONObject(i).let { if (!SOBRAN.containsMatchIn(it.getString("id"))) r.put(it) } })
        return base
    }

    /** Sin conexión y sin copia, el fondo queda liso y la red del ICE se ve igual. */
    private fun liso(oscuro: Boolean) = JSONObject("""{"version":8,"glyphs":"$SITIO/fonts/{fontstack}/{range}.pbf","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"${if (oscuro) "#101820" else "#F4F1EC"}"}}]}""")
}
