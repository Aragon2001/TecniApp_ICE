package com.Arasoftsolutions.tecniapp_ice.update

import android.content.Context
import androidx.annotation.StringRes
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

sealed interface Descarga {
    data class Lista(val apk: File) : Descarga
    data class Fallo(@StringRes val motivo: Int) : Descarga
}

/** Descarga el APK a `getExternalFilesDir("updates")` y comprueba que sea el publicado (SHA-256). */
object UpdateDownloader {

    private const val CARPETA = "updates"
    private const val CADA_MS = 200L

    /** El trabajo en segundo plano y la pantalla pueden pedir el mismo APK a la vez. */
    private val mutex = Mutex()

    /** No vuelve a descargar lo que ya está, y una descarga cortada sigue donde quedó. */
    suspend fun ensureDownloaded(
        context: Context,
        info: UpdateInfo,
        client: OkHttpClient = OkHttpClient(),
        alComprobar: () -> Unit = {},
        avance: (bajado: Long, total: Long) -> Unit = { _, _ -> }
    ): Descarga = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dir = context.getExternalFilesDir(CARPETA) ?: return@withContext Descarga.Fallo(R.string.update_falla_espacio)
            descargar(dir, info, client, alComprobar, avance)
        }
    }

    internal suspend fun descargar(
        dir: File, info: UpdateInfo, client: OkHttpClient, alComprobar: () -> Unit, avance: (Long, Long) -> Unit
    ): Descarga {
        dir.mkdirs()
        val apk = File(dir, "tecniapp-ice-${info.versionName}.apk")
        if (apk.exists()) {
            alComprobar()
            if (coincide(apk, info.sha256)) return Descarga.Lista(apk)
        }
        // Se descarga aparte y se renombra al final: `apk` siempre es un archivo completo.
        val parcial = File(dir, "${apk.name}.part")
        // Versiones anteriores: decenas de MB cada una.
        dir.listFiles()?.filter { it != parcial }?.forEach { it.delete() }

        val completo = try {
            bajar(info.apkUrl, parcial, client, avance)
        } catch (e: IOException) {
            ErrorReporter.registrar("actualizacion", e)
            return Descarga.Fallo(if (dir.usableSpace < ESPACIO_MINIMO) R.string.update_falla_espacio else R.string.update_download_failed)
        }
        if (!completo) return Descarga.Fallo(R.string.update_download_failed)

        alComprobar()
        if (!coincide(parcial, info.sha256)) {
            parcial.delete()
            return Descarga.Fallo(R.string.update_falla_archivo)
        }
        return if (parcial.renameTo(apk)) Descarga.Lista(apk) else Descarga.Fallo(R.string.update_falla_espacio)
    }

    private suspend fun bajar(url: String, parcial: File, client: OkHttpClient, avance: (Long, Long) -> Unit): Boolean {
        val previo = parcial.length()
        val pedido = Request.Builder().url(url).apply { if (previo > 0) header("Range", "bytes=$previo-") }.build()
        return client.newCall(pedido).execute().use { r ->
            // Lo que había ya no sirve para continuar: se empieza de cero la próxima vez.
            if (r.code == 416) { parcial.delete(); return@use false }
            val cuerpo = r.body
            if (!r.isSuccessful || cuerpo == null) return@use false
            val sigue = r.code == 206
            var bajado = if (sigue) previo else 0L
            val total = cuerpo.contentLength().let { if (it > 0) it + bajado else 0L }
            var ultimo = 0L
            avance(bajado, total)
            FileOutputStream(parcial, sigue).use { salida ->
                cuerpo.byteStream().use { entrada ->
                    val bloque = ByteArray(64 * 1024)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val n = entrada.read(bloque)
                        if (n < 0) break
                        salida.write(bloque, 0, n)
                        bajado += n
                        val ahora = System.nanoTime() / 1_000_000
                        if (ahora - ultimo >= CADA_MS) { ultimo = ahora; avance(bajado, total) }
                    }
                }
            }
            avance(bajado, total)
            true
        }
    }

    private fun coincide(archivo: File, esperado: String?): Boolean {
        if (esperado.isNullOrBlank()) return true
        val suma = MessageDigest.getInstance("SHA-256")
        archivo.inputStream().use { entrada ->
            val bloque = ByteArray(64 * 1024)
            while (true) {
                val n = entrada.read(bloque)
                if (n < 0) break
                suma.update(bloque, 0, n)
            }
        }
        return suma.digest().joinToString("") { "%02x".format(it) }.equals(esperado, ignoreCase = true)
    }

    fun limpiar(context: Context) {
        context.getExternalFilesDir(CARPETA)?.listFiles()?.forEach { it.delete() }
    }

    private const val ESPACIO_MINIMO = 20L * 1024 * 1024
}
