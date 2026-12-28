package com.Arasoftsolutions.tecniapp_ice.ui.visor

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream

/**
 * Lo que genera la app queda en su espacio privado y se abre en [VisorActivity]. Solo llega a Descargas si la
 * persona lo pide. Se conservan los más recientes, para volver a verlos desde el historial.
 */
object Documentos {
    const val PDF = "application/pdf"
    const val EXCEL = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val IMAGEN = "image/jpeg"
    private const val CONSERVAR = 40

    private fun carpeta(context: Context) = File(context.filesDir, "documentos").apply { mkdirs() }

    /** Nombre corto y legible: "Horas extras Ana Mora 1 al 15 dic". */
    fun nombre(vararg partes: String?): String = partes.filterNot { it.isNullOrBlank() }.joinToString(" ")
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+"), " ").replace(Regex("\\s+"), " ").trim().take(90)

    fun tipoDe(nombre: String) = when (nombre.substringAfterLast('.').lowercase()) { "pdf" -> PDF; "jpg" -> IMAGEN; else -> EXCEL }

    fun crear(context: Context, nombre: String, escribir: (OutputStream) -> Unit): File {
        val dir = carpeta(context)
        // Se escribe aparte: si algo falla a la mitad no queda un documento dañado con ese nombre.
        val temporal = File(dir, ".$nombre")
        try {
            temporal.outputStream().use(escribir)
            val final = File(dir, nombre)
            final.delete()
            check(temporal.renameTo(final)) { "No se pudo guardar el documento." }
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(CONSERVAR)?.forEach { it.delete() }
            return final
        } finally {
            temporal.delete()
        }
    }

    fun uri(context: Context, archivo: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", archivo)

    /** Nulo si ya no está entre los conservados. */
    fun deUri(context: Context, uri: Uri): File? =
        uri.takeIf { it.authority == "${context.packageName}.fileprovider" }?.lastPathSegment?.let { File(carpeta(context), File(it).name) }?.takeIf { it.isFile }

    fun ver(context: Context, archivo: File) =
        context.startActivity(Intent(context, VisorActivity::class.java).putExtra(VisorActivity.ARCHIVO, archivo.name).apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })

    /** Una foto o un documento de un trabajo, que está en la carpeta de evidencias. */
    fun verEvidencia(context: Context, archivo: File, titulo: String) =
        context.startActivity(Intent(context, VisorActivity::class.java).putExtra(VisorActivity.ARCHIVO, archivo.name).putExtra(VisorActivity.EVIDENCIA, titulo).apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    internal fun evidencia(context: Context, nombre: String?): File? = nombre?.let { File(File(context.filesDir, "evidencias"), File(it).name) }?.takeIf { it.isFile }

    internal fun abrir(context: Context, nombre: String?): File? = nombre?.let { File(carpeta(context), File(it).name) }?.takeIf { it.isFile }
}
