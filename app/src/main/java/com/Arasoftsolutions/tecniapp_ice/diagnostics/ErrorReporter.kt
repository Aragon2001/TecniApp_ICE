package com.Arasoftsolutions.tecniapp_ice.diagnostics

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
        val dir = directory ?: return
        runCatching {
            dir.mkdirs()
            val ahora = Date()
            val stack = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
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

    fun textoParaCompartir(): String? =
        informes().takeIf { it.isNotEmpty() }
            ?.joinToString("\n\n────────────\n\n") { it.readText() }
            ?.take(200_000)
}
