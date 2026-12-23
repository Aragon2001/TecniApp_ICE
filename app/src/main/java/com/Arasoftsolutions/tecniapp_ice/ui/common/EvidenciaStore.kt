package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Fotos de evidencia en el almacenamiento propio de la app.
 *
 * En `cacheDir` Android las borra cuando falta espacio (y también el botón de limpiar caché), y el
 * permiso sobre una foto de la galería termina al cerrar la app: el informe salía sin imágenes.
 */
object EvidenciaStore {

    fun nueva(context: Context, prefijo: String): Uri = uriDe(context, archivo(context, prefijo))

    /** Copia propia de [origen]; si no se pudo leer, devuelve el mismo [origen]. */
    suspend fun copiar(context: Context, origen: Uri, prefijo: String): Uri = withContext(Dispatchers.IO) {
        val destino = archivo(context, prefijo)
        runCatching {
            context.contentResolver.openInputStream(origen)!!.use { entrada ->
                destino.outputStream().use { entrada.copyTo(it) }
            }
            uriDe(context, destino)
        }.getOrElse {
            destino.delete()
            origen
        }
    }

    private fun archivo(context: Context, prefijo: String): File {
        val limpio = prefijo.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(File(context.filesDir, "evidencias").apply { mkdirs() }, "${limpio}_${UUID.randomUUID()}.jpg")
    }

    private fun uriDe(context: Context, archivo: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", archivo)
}
