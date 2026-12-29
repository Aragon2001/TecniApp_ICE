package com.Arasoftsolutions.tecniapp_ice.ui.averias

import kotlinx.coroutines.flow.first
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.formatos.Membrete
import com.Arasoftsolutions.tecniapp_ice.formatos.renglones
import com.Arasoftsolutions.tecniapp_ice.reportes.Columna
import com.Arasoftsolutions.tecniapp_ice.ui.common.EvidenciaStore
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** El PDF de una avería. Se abre dentro de la app, con las opciones de descargar y compartir. */
object DocumentoAveria {
    /** Sin las letras IM, que ya vienen en el número. */
    fun archivo(a: AveriaUI) = Documentos.nombre("Avería", Formatos.arandaCorto(a.numero, a.agencia), ReglasRotulo.codigo(a.localizacion).ifEmpty { a.localizacion }) + ".pdf"

    suspend fun ver(context: Context, a: AveriaUI, pueblos: Map<String, String>) {
        val app = context.applicationContext
        try {
            val f = withContext(Dispatchers.IO) {
                val hoja = HojaDeAveria.armar(a, CatalogoTrabajo.de(app), pueblos, a.restablecido(app, HojaDeAveria::diaYHora), Protecciones.fila(app, a.circuito, a.seccion), Jefaturas.deAveria(a, RoomRepository.getInstance(app).observarAgenciasCatalogo().first()), OrdenesSap.de(app, listOf(a.numero))[a.numero].orEmpty())
                val fotos = a.evidencias.map { it.uri to EvidenciaStore.archivoDe(app, it.uri) }
                Documentos.crear(app, archivo(a)) { AveriaPdf(app, hoja, fotos).escribir(it) }
            }
            Documentos.ver(context, f)
        } catch (_: IOException) {
            Toast.makeText(app, R.string.averia_export_error, Toast.LENGTH_LONG).show()
        }
    }
}

/** Hoja A4 vertical. Mismas medidas y colores que `dibujarAveria` en la web: cambiar las dos. */
internal class AveriaPdf(private val context: Context, private val hoja: HojaDeAveria, private val fotos: List<Pair<String, File?>>) {
    private val membrete = Membrete(context, ANCHO, ALTO, MARGEN)
    private var pdf = PdfDocument()
    private var total = 0
    private val fuerte = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
    private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT
    private val pValor = letra(10.5f, TINTA)
    private val pRotulo = letra(8.5f, APAGADO)
    private val pTitulo = letra(12f, AZUL, fuerte)
    private val pCelda = letra(10f, TINTA)
    private val pCabeza = letra(9f, TINTA, fuerte)
    private val fondo = Paint(Paint.ANTI_ALIAS_FLAG)
    private lateinit var pagina: PdfDocument.Page
    private lateinit var lienzo: Canvas
    private var y = 0f

    private fun letra(tam: Float, color: Int, tipo: Typeface = media) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = tipo }
    private fun caja(x: Float, y: Float, ancho: Float, alto: Float, color: Int, radio: Float = 0f) { fondo.color = color; lienzo.drawRoundRect(x, y, x + ancho, y + alto, radio, radio, fondo) }

    /** Se arma dos veces: el total de páginas solo se sabe al terminar la primera, que no abre las fotos. */
    fun escribir(salida: OutputStream) {
        total = armar(null)
        armar(salida)
    }

    private fun armar(salida: OutputStream?): Int = try {
        pdf = PdfDocument()
        nueva()
        encabezado()
        hoja.bloques.forEach { when (it) { is HojaDeAveria.Datos -> datos(it); is HojaDeAveria.Cuadro -> cuadro(it) } }
        firmas()
        evidencias(conFotos = salida != null)
        cerrar()
        salida?.let(pdf::writeTo)
        pdf.pages.size
    } finally {
        pdf.close()
    }

    private fun nueva() {
        pagina = pdf.startPage(PdfDocument.PageInfo.Builder(ANCHO.toInt(), ALTO.toInt(), pdf.pages.size + 1).create())
        lienzo = pagina.canvas
    }
    private fun cerrar() {
        membrete.pie(lienzo, pagina.info.pageNumber, total)
        pdf.finishPage(pagina)
    }
    private fun otra() {
        cerrar()
        nueva()
        y = membrete.siguiente(lienzo, "Avería ${hoja.caso} · ${hoja.lugar}")
    }
    private fun reservar(alto: Float) { if (y + alto > FONDO) otra() }

    /** La localización y el número del caso, antes que todo. */
    private fun encabezado() {
        y = membrete.primera(lienzo, "Hoja de avería", listOf("Avería" to hoja.caso, "Estado" to hoja.estado))
        val grande = letra(19f, AZUL, fuerte)
        grande.renglones(hoja.lugar, UTIL).forEach { lienzo.drawText(it, MARGEN, y + 14f, grande); y += 22f }
        lienzo.drawText("Avería ${hoja.caso}", MARGEN, y + 9f, letra(13f, TINTA, fuerte))
        y += 24f
    }

    /** Van antes de las fotos, para que no queden solas en otra hoja. */
    private fun firmas() {
        reservar(74f)
        val r = hoja.responsable
        val responsable = listOf(r.nombre, if (r.cedula.isBlank()) "" else "cédula ${r.cedula}").filter { it.isNotBlank() }.joinToString(", ").ifEmpty { "sin registrar" }
        listOf("Responsable: $responsable", "Jefatura que revisa").forEachIndexed { k, t ->
            val x = MARGEN + k * (COLUMNA + HUECO)
            caja(x, y + 44f, COLUMNA, 0.7f, APAGADO)
            pRotulo.renglones(t, COLUMNA).forEachIndexed { i, l -> lienzo.drawText(l, x, y + 56f + i * 11f, pRotulo) }
        }
        y += 86f
    }

    private fun titulo(t: String) {
        lienzo.drawText(t, MARGEN, y + 11f, pTitulo)
        caja(MARGEN, y + 15.4f, UTIL, 1.2f, CELESTE)
        y += 22f
    }

    /** Dos columnas; lo que no cabe en una ocupa todo el ancho. Un texto más largo que la hoja sigue en la otra. */
    private fun datos(b: HojaDeAveria.Datos) {
        val filas = mutableListOf<MutableList<Pair<String, String>>>()
        fun corto(v: String) = pValor.renglones(v, COLUMNA).size <= 2
        var junta = false
        b.datos.forEach { x ->
            val c = corto(x.second)
            if (c && junta) { filas.last() += x; junta = false } else { filas += mutableListOf(x); junta = c }
        }
        val partes = filas.map { f ->
            val ancho = if (f.size > 1 || corto(f[0].second)) COLUMNA else UTIL
            f.map { (r, v) -> r to pValor.renglones(v, ancho) }
        }
        fun alto(p: List<Pair<String, List<String>>>) = 17f + p.maxOf { it.second.size } * SALTO
        reservar(22f + minOf(alto(partes[0]), 90f))
        titulo(b.titulo)
        partes.forEach { p ->
            val n = p.maxOf { it.second.size }
            if (alto(p) < 160f) reservar(alto(p))
            var desde = 0
            while (desde < n) {
                val caben = ((FONDO - y - 17f) / SALTO).toInt()
                if (caben < minOf(3, n - desde)) { otra(); continue }
                val aqui = minOf(caben, n - desde)
                p.forEachIndexed { k, (r, v) ->
                    val x = MARGEN + (COLUMNA + HUECO) * k
                    lienzo.drawText(if (desde > 0) "$r (continuación)" else r, x, y + 9f, pRotulo)
                    v.drop(desde).take(aqui).forEachIndexed { i, t -> lienzo.drawText(t, x, y + 21f + i * SALTO, pValor) }
                }
                y += 17f + aqui * SALTO
                desde += aqui
            }
        }
        y += 8f
    }

    private fun cuadro(b: HojaDeAveria.Cuadro) {
        val escala = UTIL / b.columnas.sumOf { it.ancho.toDouble() }.toFloat()
        fun poner(x: Float, c: Columna, t: String, base: Float, p: Paint) = lienzo.drawText(t, if (c.numero) x + c.ancho * escala - 6f - p.measureText(t) else x + 6f, base, p)
        fun cabeza() {
            caja(MARGEN, y, UTIL, 19f, Color.parseColor("#DCEAF6"))
            b.columnas.fold(MARGEN) { x, c -> poner(x, c, c.titulo, y + 13f, pCabeza); x + c.ancho * escala }
            y += 19f
        }
        val celdas = b.filas.map { f -> f.mapIndexed { i, v -> pCelda.renglones(v, b.columnas[i].ancho * escala - 12f) } }
        fun alto(f: List<List<String>>) = f.maxOf { it.size } * 13f + 7f
        reservar(41f + (celdas.firstOrNull()?.let(::alto) ?: 20f))
        titulo(b.titulo)
        cabeza()
        if (celdas.isEmpty()) { lienzo.drawText("Sin registros.", MARGEN + 6f, y + 14f, pCelda); y += 20f }
        celdas.forEachIndexed { n, f ->
            val h = alto(f)
            if (y + h > FONDO) { otra(); cabeza() }
            if (n % 2 == 1) caja(MARGEN, y, UTIL, h, Color.parseColor("#F5F6F3"))
            b.columnas.foldIndexed(MARGEN) { i, x, c -> f[i].forEachIndexed { k, t -> poner(x, c, t, y + 13.5f + k * 13f, pCelda) }; x + c.ancho * escala }
            y += h
            caja(MARGEN, y - 0.5f, UTIL, 0.5f, LINEA)
        }
        y += 12f
    }

    /** Enteras y en su proporción, dos por fila. */
    private fun evidencias(conFotos: Boolean) {
        if (fotos.isEmpty()) return
        reservar(22f + FOTO + 20f)
        titulo("Evidencias")
        fotos.forEachIndexed { i, (uri, f) ->
            val x = MARGEN + (i % 2) * (COLUMNA + HUECO)
            if (i % 2 == 0) { if (i > 0) y += FOTO + 26f; reservar(FOTO + 20f) }
            caja(x, y, COLUMNA, FOTO, Color.parseColor("#F1F2EF"), 6f)
            val esPdf = uri.endsWith(".pdf", true)
            val foto = f?.takeIf { conFotos && !esPdf }?.let { BitmapFactory.decodeFile(it.path) }
            if (foto != null) {
                val e = minOf((COLUMNA - 8f) / foto.width, (FOTO - 8f) / foto.height)
                val ancho = foto.width * e
                val alto = foto.height * e
                val izq = x + (COLUMNA - ancho) / 2
                val arriba = y + (FOTO - alto) / 2
                lienzo.drawBitmap(foto, null, RectF(izq, arriba, izq + ancho, arriba + alto), Paint(Paint.FILTER_BITMAP_FLAG))
                foto.recycle()
            } else {
                val texto = if (esPdf) "Documento PDF adjunto: se abre desde la avería en TecniApp." else "Esta foto sigue en el teléfono con que se tomó."
                pRotulo.renglones(texto, COLUMNA - 40f).forEachIndexed { k, r -> lienzo.drawText(r, x + (COLUMNA - pRotulo.measureText(r)) / 2, y + FOTO / 2 + k * 11f, pRotulo) }
            }
            lienzo.drawText("Evidencia ${i + 1}", x, y + FOTO + 13f, pRotulo)
        }
    }

    private companion object {
        const val ANCHO = 595f
        const val ALTO = 842f
        const val MARGEN = 32f
        const val PIE = 32f
        const val DERECHA = ANCHO - MARGEN
        const val UTIL = ANCHO - 2 * MARGEN
        const val FONDO = ALTO - PIE - 12f
        const val HUECO = 18f
        const val COLUMNA = (UTIL - HUECO) / 2
        const val SALTO = 13.5f
        const val FOTO = 230f
        // El papel es blanco: colores de día fijos.
        val TINTA = Color.parseColor("#0E1B2A")
        val APAGADO = Color.parseColor("#51606E")
        val AZUL = Color.parseColor("#005DAA")
        val LINEA = Color.parseColor("#D5D8D2")
        val CELESTE = Color.parseColor("#D3E6F7")
    }
}
