package com.Arasoftsolutions.tecniapp_ice.formatos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Quién emite los documentos: sale en el membrete y en el pie de cada hoja. Igual que `emisor.ts` en la web. */
data class Emisor(val nombre: String = "", val cedula: String = "", val region: String = "", val agencia: String = "") {
    val dependencia: String get() = listOf(
        region.ifBlank { null }?.let { "Región ${nombrar(it).removePrefix("Región ").removePrefix("Region ")}" }, agencia.ifBlank { null }?.let { "Agencia $it" }
    ).filterNotNull().joinToString(" · ")
    val quien: String get() = listOf(nombre, if (cedula.isBlank()) "" else "cédula $cedula").filter { it.isNotBlank() }.joinToString(", ")
    fun constancia(ahora: Long): String =
        "Emitido en TecniApp${if (quien.isEmpty()) "" else " por $quien,"} el ${FECHA.format(Instant.ofEpochMilli(ahora).atZone(ZONA_CR))}"

    companion object {
        const val INSTITUCION = "Instituto Costarricense de Electricidad"
        private val FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy 'a las' HH:mm")
        private fun nombrar(t: String) = t.trim().lowercase().split(' ').joinToString(" ") { p -> p.replaceFirstChar { it.uppercase() } }

        /** Lee la base: los documentos se arman fuera del hilo principal. Sin sesión, vacío. */
        fun de(context: Context): Emisor {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return Emisor()
            val u = runBlocking { AppDatabase.getInstance(context.applicationContext).usuarioDao().getByUid(uid) } ?: return Emisor()
            return Emisor(listOfNotNull(u.nombre, u.apellidosCompletos).joinToString(" ").trim(), u.cedula.orEmpty(), u.lugar().region.orEmpty(), u.agencia.orEmpty())
        }
    }
}

/**
 * El mismo encabezado y pie en todos los documentos, como `Membrete` en `pdf.ts` de la web: institución,
 * dependencia, título, quién lo emitió, cuándo y el total de páginas.
 */
internal class Membrete(context: Context, private val ancho: Float, private val alto: Float, private val margen: Float) {
    val emisor = Emisor.de(context)
    private val nota = emisor.constancia(System.currentTimeMillis())
    private val fuerte = ResourcesCompat.getFont(context, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
    private val media = ResourcesCompat.getFont(context, R.font.barlow_medium) ?: Typeface.DEFAULT
    private val logo: Bitmap? = BitmapFactory.decodeResource(context.resources, R.drawable.ice, BitmapFactory.Options().apply { inScaled = false; inSampleSize = 4 })
    private val fondo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val etiqueta = letra(8.5f, APAGADO, media)
    private val derecha = ancho - margen

    private fun letra(tam: Float, color: Int, tipo: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; this.color = color; typeface = tipo }
    private fun Canvas.aLaDerecha(t: String, y: Float, p: Paint) = drawText(t, derecha - p.measureText(t), y, p)
    private fun Canvas.franja(y: Float, h: Float, color: Int) { fondo.color = color; drawRect(margen, y, derecha, y + h, fondo) }
    private fun Canvas.reglas(y: Float) { franja(y, 2f, AZUL); franja(y + 2f, 1f, ORO) }

    /** Primera hoja. Devuelve dónde sigue el contenido. */
    fun primera(c: Canvas, titulo: String, datos: List<Pair<String, String>>): Float {
        val x = margen + 62f
        val letra = letra(17f, TINTA, fuerte)
        val dato = letra(10.5f, TINTA, fuerte)
        val w = datos.maxOfOrNull { (r, v) -> maxOf(etiqueta.measureText(r), dato.measureText(v)) } ?: 0f
        val renglones = letra.renglones(titulo, derecha - x - w - 16f)
        logo?.let { c.drawBitmap(it, null, RectF(margen, 18f, margen + 52f, 70f), Paint(Paint.FILTER_BITMAP_FLAG)) }
        c.drawText(Emisor.INSTITUCION.uppercase(), x, 31f, letra(11f, AZUL, fuerte))
        c.drawText(emisor.dependencia, x, 44f, etiqueta)
        renglones.forEachIndexed { i, r -> c.drawText(r, x, 65f + i * 20f, letra) }
        datos.forEachIndexed { i, (r, v) -> c.aLaDerecha(r, 28f + i * 25f, etiqueta); c.aLaDerecha(v, 40f + i * 25f, dato) }
        val y = maxOf(78f, 73f + (renglones.size - 1) * 20f)
        c.reglas(y)
        return y + 15f
    }

    fun siguiente(c: Canvas, texto: String): Float {
        c.drawText(Emisor.INSTITUCION, margen, 19f, letra(8.5f, AZUL, fuerte))
        c.aLaDerecha(etiqueta.renglones(texto, ancho - margen * 2 - 190f).first(), 19f, etiqueta)
        c.reglas(25f)
        return 40f
    }

    fun pie(c: Canvas, pagina: Int, total: Int) {
        c.franja(alto - 32f, 0.7f, LINEA)
        c.drawText("Documento oficial del ${Emisor.INSTITUCION}", margen, alto - 21f, letra(8.5f, TINTA, fuerte))
        c.drawText(etiqueta.renglones(nota, derecha - margen - 70f).first(), margen, alto - 10f, etiqueta)
        c.aLaDerecha("Página $pagina de $total", alto - 10f, etiqueta)
    }

    private companion object {
        val TINTA = Color.parseColor("#0E1B2A")
        val APAGADO = Color.parseColor("#51606E")
        val AZUL = Color.parseColor("#005DAA")
        val ORO = Color.parseColor("#FFD200")
        val LINEA = Color.parseColor("#D5D8D2")
    }
}
