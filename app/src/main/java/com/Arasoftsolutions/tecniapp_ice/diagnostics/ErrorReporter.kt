package com.Arasoftsolutions.tecniapp_ice.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.Arasoftsolutions.tecniapp_ice.BuildConfig
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro local de fallos. Guarda los últimos [MAX_FILES] informes en el almacenamiento privado
 * de la app para poder diagnosticar un cierre sin tener el teléfono conectado a Logcat. No envía
 * nada a ningún servidor: el usuario lo comparte desde Ajustes.
 */
object ErrorReporter {

    private const val TAG = "ErrorReporter"
    private const val DIR = "crash_reports"
    private const val MAX_FILES = 15
    private const val MAX_STACK_CHARS = 60_000
    private val TEXTO_LEGIBLE = Regex("[ -~]{6,300}")
    private val CODIGO = Regex("""\.so\b|\.apk\b|^_Z|\bat [\w.$]+\(|SIG[A-Z]{3,}""")

    @Volatile
    private var directory: File? = null

    private val _errores = MutableSharedFlow<Throwable>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** Fallos no controlados de corrutinas; la pantalla principal muestra un aviso por cada uno. */
    val errores: SharedFlow<Throwable> = _errores.asSharedFlow()

    /**
     * Para `scope.launch(ErrorReporter.handler)`: una excepción de red o de base de datos queda
     * registrada y avisa al usuario, en lugar de cerrar la app.
     */
    val handler = CoroutineExceptionHandler { _, error ->
        registrar("corrutina", error)
        avisar(error)
    }

    fun avisar(error: Throwable) {
        _errores.tryEmit(error)
    }

    fun install(context: Context) {
        directory = File(context.applicationContext.filesDir, DIR)
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { registrar("CIERRE en hilo ${thread.name}", error) }
            // Se delega siempre: el sistema debe cerrar el proceso, su estado ya no es fiable.
            anterior?.uncaughtException(thread, error)
        }
    }

    fun registrar(origen: String, error: Throwable) {
        Log.e(TAG, "Fallo registrado: $origen", error)
        guardar(origen, StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString(), Date())
    }

    /** Cierres que no pasan por Kotlin (código nativo, bloqueos): solo los conoce Android 11 o superior. */
    fun registrarCierresDelSistema(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val prefs = context.getSharedPreferences("cierres", Context.MODE_PRIVATE)
            val visto = prefs.getLong("visto", 0L)
            val cierres = context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .filter { it.timestamp > visto }
            cierres.filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || it.reason == ApplicationExitInfo.REASON_ANR }.forEach { c ->
                // Solo nombres de funciones y archivos: el resto puede traer datos de la memoria.
                val traza = runCatching { c.traceInputStream?.use { it.readBytes() } }.getOrNull()
                    ?.let { TEXTO_LEGIBLE.findAll(String(it, Charsets.ISO_8859_1)) }
                    ?.map { it.value }?.filter { t -> CODIGO.containsMatchIn(t) }?.distinct()?.joinToString("\n").orEmpty()
                val origen = if (c.reason == ApplicationExitInfo.REASON_ANR) "SIN RESPUESTA" else "CIERRE nativo"
                guardar("$origen en ${c.processName}", "${c.description.orEmpty()}\n$traza", Date(c.timestamp))
            }
            cierres.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("visto", it).apply() }
        }
    }

    private fun guardar(origen: String, stack: String, ahora: Date) {
        val dir = directory ?: return
        runCatching {
            dir.mkdirs()
            File(dir, "error_${ahora.time}.txt").writeText(
                buildString {
                    appendLine("TecniApp ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(ahora))
                    appendLine("Origen: $origen")
                    appendLine()
                    append(stack.take(MAX_STACK_CHARS))
                }
            )
            informes().drop(MAX_FILES).forEach { it.delete() }
        }
    }

    /** Informes guardados, del más reciente al más antiguo. */
    fun informes(): List<File> =
        directory?.listFiles { f -> f.name.startsWith("error_") }
            ?.sortedByDescending { it.name }
            .orEmpty()
}
