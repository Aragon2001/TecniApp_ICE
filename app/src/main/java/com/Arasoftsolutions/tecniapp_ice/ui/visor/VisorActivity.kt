package com.Arasoftsolutions.tecniapp_ice.ui.visor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.TextUtils
import android.util.Base64
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityVisorBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DescargaPlanilla
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Muestra un PDF o un Excel sin descargarlo. Las páginas se dibujan cuando hacen falta y el acercamiento lo da el
 * propio WebView, que no ejecuta código ni sale a internet.
 */
class VisorActivity : AppCompatActivity() {

    private lateinit var b: ActivityVisorBinding
    private var paginas: Paginas? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityVisorBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(barras.left, barras.top, barras.right, barras.bottom)
            insets
        }
        val evidencia = intent.getStringExtra(EVIDENCIA)
        val archivo = intent.getStringExtra(ARCHIVO).let { if (evidencia != null) Documentos.evidencia(this, it) else Documentos.abrir(this, it) } ?: return finish()
        val tipo = Documentos.tipoDe(archivo.name)
        b.barra.title = evidencia ?: archivo.nameWithoutExtension
        b.barra.setNavigationOnClickListener { finish() }
        b.btnGuardar.setOnClickListener { guardar(archivo, tipo) }
        b.btnCompartir.setOnClickListener { startActivity(DescargaPlanilla.compartir(Documentos.uri(this, archivo), tipo)) }
        b.btnCorreo.isVisible = tipo != Documentos.IMAGEN
        b.btnCorreo.setOnClickListener { alCorreo(it, archivo) }
        mostrar(archivo, tipo)
    }

    private fun mostrar(archivo: File, tipo: String) {
        b.vista.settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            blockNetworkLoads = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        b.vista.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (tipo == Documentos.IMAGEN) return WebResourceResponse(tipo, null, archivo.inputStream())
                val n = request.url.lastPathSegment?.removeSuffix(".webp")?.toIntOrNull() ?: return null
                val imagen = runCatching { paginas?.dibujar(n) }.getOrNull() ?: return null
                return WebResourceResponse("image/webp", null, ByteArrayInputStream(imagen))
            }

            override fun onPageFinished(view: WebView, url: String?) {
                b.cargando.isVisible = false
            }
        }
        lifecycleScope.launch(ErrorReporter.handler) {
            try {
                val html = withContext(Dispatchers.IO) {
                    when (tipo) {
                        Documentos.PDF -> Paginas(archivo).also { paginas = it }.html()
                        Documentos.IMAGEN -> "<meta name=viewport content='width=device-width'><style>body{margin:0;height:100vh;display:flex;background:#0E1B2A}img{margin:auto;max-width:100%;max-height:100%}</style><img alt='${b.barra.title}' src='${BASE}foto.jpg'>"
                        else -> libro(archivo)
                    }
                }
                b.vista.loadDataWithBaseURL(BASE, html, "text/html", "utf-8", null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ErrorReporter.registrar("visor", e)
                b.cargando.isVisible = false
                b.sinVista.isVisible = true
            }
        }
    }

    private fun libro(archivo: File): String {
        val formato = DataFormatter()
        val cuerpo = StringBuilder()
        WorkbookFactory.create(archivo, null, true).use { libro ->
            for (hoja in libro) {
                if (libro.numberOfSheets > 1) cuerpo.append("<h2>").append(TextUtils.htmlEncode(hoja.sheetName)).append("</h2>")
                val unidas = hoja.mergedRegions
                cuerpo.append("<table>")
                for (n in 0..min(hoja.lastRowNum, MAX_FILAS)) {
                    cuerpo.append("<tr>")
                    val fila = hoja.getRow(n)
                    var c = 0
                    while (c < (fila?.lastCellNum?.toInt() ?: 0)) {
                        val union = unidas.firstOrNull { it.isInRange(n, c) }
                        if (union == null || (union.firstRow == n && union.firstColumn == c)) {
                            val ancho = union?.let { it.lastColumn - it.firstColumn + 1 } ?: 1
                            val alto = union?.let { it.lastRow - it.firstRow + 1 } ?: 1
                            val celda = fila?.getCell(c)
                            val fuerte = celda?.let { libro.getFontAt(it.cellStyle.fontIndex).bold } == true
                            cuerpo.append("<td colspan=").append(ancho).append(" rowspan=").append(alto).append(if (fuerte) " class=f>" else ">")
                                .append(TextUtils.htmlEncode(formato.formatCellValue(celda)).replace("\n", "<br>")).append("</td>")
                        }
                        c++
                    }
                    cuerpo.append("</tr>")
                }
                cuerpo.append("</table>")
                if (hoja.lastRowNum > MAX_FILAS) cuerpo.append("<p>Se muestran $MAX_FILAS de ${hoja.lastRowNum} filas. El archivo las trae todas.</p>")
            }
        }
        return "<meta name=viewport content='width=device-width'><style>body{font:15px sans-serif;margin:12px;color:#0E1B2A;background:#fff}h2{font-size:18px}" +
            "table{border-collapse:collapse;margin-bottom:20px}td{border:1px solid #CBD2D9;padding:6px 8px;vertical-align:top;min-width:56px;max-width:340px}.f{font-weight:600;background:#EAF2F9}</style>$cuerpo"
    }

    private fun guardar(archivo: File, tipo: String) {
        lifecycleScope.launch(ErrorReporter.handler) {
            val texto = try {
                withContext(Dispatchers.IO) { DescargaPlanilla.guardar(this@VisorActivity, if (tipo == Documentos.IMAGEN) "Foto ${archivo.name.takeLast(12)}" else archivo.name, tipo) { salida -> archivo.inputStream().use { it.copyTo(salida) } } }
                "Guardado en Descargas, carpeta TecniApp"
            } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("guardar documento", e); "No se pudo guardar. Revisa el espacio del teléfono." }
            avisar(texto)
        }
    }

    private fun alCorreo(boton: View, archivo: File) {
        if (archivo.length() > MAX_CORREO) return avisar("El archivo pesa demasiado para enviarlo. Compártelo de otra forma.")
        boton.isEnabled = false
        lifecycleScope.launch(ErrorReporter.handler) {
            val texto = try {
                val contenido = withContext(Dispatchers.IO) { Base64.encodeToString(archivo.readBytes(), Base64.NO_WRAP) }
                FirebaseFunctions.getInstance().getHttpsCallable("sendReport")
                    .call(mapOf("fileName" to archivo.name, "reportName" to archivo.nameWithoutExtension, "fileBase64" to contenido)).await()
                "Enviado a tu correo"
            } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorReporter.registrar("documento al correo", e); "No se pudo enviar. Revisa la conexión." }
            boton.isEnabled = true
            avisar(texto)
        }
    }

    private fun avisar(texto: String) = Snackbar.make(b.root, texto, Snackbar.LENGTH_LONG).setAnchorView(b.acciones).show()

    override fun onDestroy() {
        b.vista.destroy()
        paginas?.cerrar()
        super.onDestroy()
    }

    /** `PdfRenderer` solo admite una página abierta a la vez. */
    private class Paginas(archivo: File) {
        private val pdf = PdfRenderer(ParcelFileDescriptor.open(archivo, ParcelFileDescriptor.MODE_READ_ONLY))
        private var cerrado = false

        fun html(): String {
            val medidas = synchronized(pdf) { List(pdf.pageCount) { i -> pdf.openPage(i).use { it.width to it.height } } }
            return "<meta name=viewport content='width=device-width'><style>body{margin:8px;background:#DDE3E8}img{display:block;width:100%;margin-bottom:10px;background:#fff}</style>" +
                medidas.withIndex().joinToString("") { (i, m) -> "<img loading=lazy width=${m.first} height=${m.second} style='height:auto;aspect-ratio:${m.first}/${m.second}' alt='Página ${i + 1} de ${medidas.size}' src='$BASE$i.webp'>" }
        }

        fun dibujar(n: Int): ByteArray? = synchronized(pdf) {
            if (cerrado || n !in 0 until pdf.pageCount) return null
            pdf.openPage(n).use { p ->
                // Más resolución que la pantalla, para acercar sin que la letra se vea borrosa.
                val escala = min(3.2f, 2200f / maxOf(p.width, p.height))
                val mapa = Bitmap.createBitmap((p.width * escala).roundToInt(), (p.height * escala).roundToInt(), Bitmap.Config.ARGB_8888)
                mapa.eraseColor(Color.WHITE)
                p.render(mapa, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                ByteArrayOutputStream().also { salida ->
                    @Suppress("DEPRECATION")
                    mapa.compress(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 90, salida)
                    mapa.recycle()
                }.toByteArray()
            }
        }

        fun cerrar() = synchronized(pdf) { if (!cerrado) { cerrado = true; pdf.close() } }
    }

    companion object {
        const val ARCHIVO = "archivo"
        const val EVIDENCIA = "evidencia"
        private const val BASE = "https://documento.local/"
        private const val MAX_FILAS = 500
        /** Límite de las funciones: 10 MB por llamada, y en base64 ocupa un tercio más. */
        private const val MAX_CORREO = 7_000_000L
    }
}
