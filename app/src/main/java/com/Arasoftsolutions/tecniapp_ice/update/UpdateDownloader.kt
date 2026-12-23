package com.Arasoftsolutions.tecniapp_ice.update

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Descarga silenciosa del APK de actualización a `getExternalFilesDir("updates")` y verificación de
 * integridad (SHA-256). Pensado para correr en segundo plano desde [UpdateWorker] — sin UI ni
 * `DownloadManager` (que mostraba notificación y requería un flujo con `Activity`).
 */
object UpdateDownloader {

    private const val TAG = "UpdateDownloader"
    private const val UPDATES_DIR = "updates"

    /** El worker y la pantalla principal pueden pedir el mismo APK a la vez. */
    private val mutex = Mutex()

    fun apkFileFor(context: Context, info: UpdateInfo): File? {
        val dir = context.getExternalFilesDir(UPDATES_DIR) ?: return null
        return File(dir, "tecniapp-ice-${info.versionName}.apk")
    }

    /**
     * Devuelve el APK ya verificado. Si el archivo ya existe y su SHA-256 coincide, no vuelve a
     * descargar (evita gastar datos en cada ciclo del worker). Devuelve `null` si no se pudo
     * descargar o la verificación falló.
     */
    suspend fun ensureDownloaded(
        context: Context,
        info: UpdateInfo,
        client: OkHttpClient = OkHttpClient()
    ): File? = mutex.withLock { descargar(context, info, client) }

    private suspend fun descargar(
        context: Context,
        info: UpdateInfo,
        client: OkHttpClient
    ): File? = withContext(Dispatchers.IO) {
        val dir = context.getExternalFilesDir(UPDATES_DIR) ?: run {
            Log.e(TAG, "Sin directorio de updates disponible")
            return@withContext null
        }
        if (!dir.exists()) dir.mkdirs()

        val target = File(dir, "tecniapp-ice-${info.versionName}.apk")

        if (target.exists() && verify(target, info.sha256)) {
            return@withContext target
        }
        // Versiones anteriores y descargas a medias: decenas de MB cada una.
        dir.listFiles()?.forEach { it.delete() }

        // Se descarga aparte y se renombra al final: `target` siempre es un APK completo.
        val parcial = File(dir, "${target.name}.part")
        val request = Request.Builder().url(info.apkUrl).get().build()
        val downloaded = runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "Descarga no exitosa: ${response.code}")
                    return@use false
                }
                val body = response.body ?: return@use false
                parcial.outputStream().use { output ->
                    body.byteStream().use { input -> input.copyTo(output) }
                }
                true
            }
        }.getOrElse { error ->
            Log.e(TAG, "Error descargando APK", error)
            false
        }

        if (!downloaded) {
            parcial.delete()
            return@withContext null
        }

        if (!verify(parcial, info.sha256)) {
            Log.e(TAG, "SHA-256 del APK descargado no coincide")
            parcial.delete()
            return@withContext null
        }
        if (!parcial.renameTo(target)) {
            Log.e(TAG, "No se pudo guardar el APK descargado")
            parcial.delete()
            return@withContext null
        }

        target
    }

    private fun verify(file: File, expectedSha256: String?): Boolean {
        if (expectedSha256.isNullOrBlank()) return true
        return computeSha256(file).equals(expectedSha256, ignoreCase = true)
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var read = input.read(buffer)
            while (read >= 0) {
                if (read > 0) digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}
