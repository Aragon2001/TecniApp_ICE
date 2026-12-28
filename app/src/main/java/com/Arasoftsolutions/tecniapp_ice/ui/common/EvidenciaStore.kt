package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Fotos y documentos de los trabajos. Se reducen, se enderezan y quedan en el teléfono; después se suben, y desde ahí
 * los abre cualquier teléfono y la web (`datos/evidencias.ts`). Su dirección es `nube://evidencias/{quien}/{nombre}`.
 */
object EvidenciaStore {
    private const val NUBE = "nube://"
    private const val LADO = 1600
    private const val MAXIMO = 8_000_000L
    private const val CONSERVAR_MS = 180L * 86_400_000
    private const val BAJAR_MS = 30_000L
    private val turno = Mutex()

    private fun carpeta(context: Context) = File(context.filesDir, "evidencias").apply { mkdirs() }
    /** Un archivo vacío por cada una que falta subir, con el nombre de quien la agregó. */
    private fun pendientes(context: Context) = File(context.filesDir, "evidencias_por_subir").apply { mkdirs() }
    private fun marca(context: Context, uid: String, nombre: String) = File(File(pendientes(context), uid).apply { mkdirs() }, nombre)

    fun esPdf(uri: String) = uri.endsWith(".pdf", ignoreCase = true)

    /** Donde la cámara deja la foto original. */
    fun paraCamara(context: Context): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(carpeta(context), "camara_${UUID.randomUUID()}.jpg"))

    /** Guarda [origen] y devuelve su dirección. Explica en palabras simples por qué no se pudo. */
    suspend fun guardar(context: Context, origen: Uri): String = withContext(Dispatchers.IO) {
        val pdf = context.contentResolver.getType(origen) == "application/pdf" || esPdf(origen.toString())
        val nombre = "${UUID.randomUUID()}${if (pdf) ".pdf" else ".jpg"}"
        val destino = File(carpeta(context), nombre)
        try {
            if (pdf) abrir(context, origen).use { e -> destino.outputStream().use { e.copyTo(it) } }
            else reducir(destino) { abrir(context, origen) }
            check(destino.length() in 1..MAXIMO) { "El archivo pesa demasiado. El máximo es 8 MB." }
        } catch (e: Exception) {
            destino.delete()
            if (e is IllegalStateException || e is CancellationException) throw e
            ErrorReporter.registrar("evidencia", e)
            throw IllegalStateException("No se pudo abrir ese archivo. Prueba con otro.")
        }
        // La original de la cámara ya no hace falta.
        origen.lastPathSegment?.let { File(it).name }?.takeIf { it.startsWith("camara_") }?.let { File(carpeta(context), it).delete() }
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: "sin"
        marca(context, uid, nombre).createNewFile()
        SubirEvidencias.ahora(context)
        "${NUBE}evidencias/$uid/$nombre"
    }

    private fun abrir(context: Context, uri: Uri): InputStream = checkNotNull(context.contentResolver.openInputStream(uri)) { "No se pudo abrir ese archivo. Prueba con otro." }

    /** La cámara guarda la foto acostada y anota cuánto girarla: aquí se gira de verdad, para que se vea bien en todas partes. */
    private fun reducir(destino: File, abrir: () -> InputStream) {
        val giro = abrir().use { runCatching { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(ExifInterface.ORIENTATION_NORMAL) }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        abrir().use { BitmapFactory.decodeStream(it, null, o) }
        val lado = max(o.outWidth, o.outHeight)
        check(lado > 0) { "No se pudo abrir esa imagen. Prueba con otra." }
        o.inJustDecodeBounds = false
        o.inSampleSize = generateSequence(1) { it * 2 }.last { it == 1 || lado / it >= LADO }
        val cruda = checkNotNull(abrir().use { BitmapFactory.decodeStream(it, null, o) }) { "No se pudo abrir esa imagen. Prueba con otra." }
        val escala = (LADO.toFloat() / max(cruda.width, cruda.height)).coerceAtMost(1f)
        val m = Matrix().apply {
            postScale(escala, escala)
            when (giro) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
            }
        }
        val lista = if (m.isIdentity) cruda else Bitmap.createBitmap(cruda, 0, 0, cruda.width, cruda.height, m, true)
        destino.outputStream().use { lista.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (lista !== cruda) lista.recycle()
        cruda.recycle()
    }

    /**
     * El archivo en este teléfono; si no está, lo baja. Nulo si no se puede abrir aquí: solo existe en otro teléfono
     * (las de versiones anteriores) o todavía no se ha subido.
     */
    suspend fun archivoDe(context: Context, uri: String): File? = withContext(Dispatchers.IO) {
        val nombre = File(uri.substringAfterLast('/')).name
        if (nombre.isBlank()) return@withContext null
        if (uri.startsWith(NUBE)) {
            val f = File(carpeta(context), nombre)
            if (f.length() > 0) return@withContext f
            val temporal = File(carpeta(context), ".$nombre")
            try {
                FirebaseStorage.getInstance().apply { maxDownloadRetryTimeMillis = BAJAR_MS }.getReference(uri.removePrefix(NUBE)).getFile(temporal).await()
                f.takeIf { temporal.renameTo(it) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null } finally { temporal.delete() }
        } else {
            // Las de versiones anteriores pueden estar acostadas: se enderezan una vez y queda la copia.
            val f = File(carpeta(context), "derecha_${Integer.toHexString(uri.hashCode())}.jpg")
            if (f.length() > 0) return@withContext f
            try {
                reducir(f) { abrir(context, Uri.parse(uri)) }
                f
            } catch (e: CancellationException) { throw e } catch (_: Exception) { f.delete(); null }
        }
    }

    /** La que se quitó antes de subirla no llega a salir del teléfono. */
    fun olvidar(context: Context, uri: String) {
        val partes = uri.removePrefix(NUBE).split('/')
        if (!uri.startsWith(NUBE) || partes.size != 3) return
        if (marca(context, partes[1], partes[2]).delete()) File(carpeta(context), partes[2]).delete()
    }

    fun ver(context: Context, uri: String, archivo: File) =
        com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos.verEvidencia(context, archivo, if (esPdf(uri)) "Documento" else "Foto")

    /** Sube las que faltan de la persona con sesión. Devuelve si quedó alguna. */
    suspend fun subirPendientes(context: Context): Boolean = turno.withLock {
        withContext(Dispatchers.IO) {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@withContext false
            var quedan = false
            File(pendientes(context), uid).listFiles().orEmpty().forEach { marca ->
                val f = File(carpeta(context), marca.name)
                if (!f.isFile) { marca.delete(); return@forEach }
                val destino = FirebaseStorage.getInstance().getReference("evidencias/$uid/${marca.name}")
                try {
                    destino.putFile(Uri.fromFile(f), StorageMetadata.Builder().setContentType(if (esPdf(marca.name)) "application/pdf" else "image/jpeg").setCacheControl("private, max-age=31536000").build()).await()
                    marca.delete()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Subió, pero se cortó antes de la respuesta: no se puede escribir dos veces.
                    val yaEsta = (e as? StorageException)?.errorCode == StorageException.ERROR_NOT_AUTHORIZED && runCatching { destino.metadata.await() }.isSuccess
                    if (yaEsta) marca.delete() else quedan = true
                }
            }
            limpiar(context)
            quedan
        }
    }

    /** Las ya subidas se pueden volver a bajar: a los seis meses dejan de ocupar espacio. Las viejas sin copia se conservan. */
    private fun limpiar(context: Context) {
        val limite = System.currentTimeMillis() - CONSERVAR_MS
        val faltan = pendientes(context).listFiles().orEmpty().flatMap { it.list().orEmpty().toList() }.toSet()
        carpeta(context).listFiles().orEmpty().forEach { f ->
            val nuestra = f.name.matches(SUBIDA) || f.name.startsWith("derecha_") || f.name.startsWith("camara_") || f.name.startsWith(".")
            if (nuestra && f.name !in faltan && f.lastModified() < limite) f.delete()
        }
    }
    private val SUBIDA = Regex("[0-9a-f-]{36}\\.(jpg|pdf)")
}

/** Sube las evidencias en cuanto hay red, aunque la app esté cerrada. */
class SubirEvidencias(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (!EvidenciaStore.subirPendientes(applicationContext)) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure()

    companion object {
        fun ahora(context: Context) {
            val trabajo = OneTimeWorkRequestBuilder<SubirEvidencias>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("evidencias", ExistingWorkPolicy.APPEND_OR_REPLACE, trabajo)
        }
    }
}
