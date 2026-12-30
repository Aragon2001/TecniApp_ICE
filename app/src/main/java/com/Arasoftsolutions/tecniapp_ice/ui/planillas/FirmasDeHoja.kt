package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import com.Arasoftsolutions.tecniapp_ice.formatos.Diseno
import com.Arasoftsolutions.tecniapp_ice.formatos.Firmas
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Jefaturas
import com.Arasoftsolutions.tecniapp_ice.ui.common.buscador
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.opcionesCortas
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

private const val OTRA = "*otra"
private const val EN_BLANCO = "*blanco"

/**
 * Pide quién revisa y quién aprueba antes de generar la hoja de horas extras; si se cancela, no se genera nada. Igual que `ui/Firmas.tsx` en la web.
 * Propone la jefatura del lugar o la última que se usó. [delEquipo]: son las horas de otras personas.
 */
internal suspend fun Fragment.pedirFirmas(repo: JornadaRepository, delEquipo: Boolean): Firmas {
    val yo = repo.trabajador() ?: throw CancellationException()
    val jefaturas = Jefaturas.leer()
    val personas = repo.tecnicos().filter { delEquipo || it.cedula?.trim() != yo.cedula }
    val previas = requireContext().applicationContext.getSharedPreferences("firmas_horas", Context.MODE_PRIVATE)
    val clave = "${if (delEquipo) "equipo" else "propias"}_${yo.uid}"
    // Nadie revisa ni aprueba sus propias horas.
    fun ajeno(cedula: String) = delEquipo || cedula != yo.cedula
    val (supervisor, coordinador) = jefaturas.de(yo.agencia, yo.subregion, yo.region)
    val elegidas = mutableMapOf(
        "supervisor" to (previas.getString("${clave}_supervisor", null) ?: supervisor?.takeIf { ajeno(it.cedula) }?.nombre ?: if (delEquipo && yo.esSupervisor && !yo.vaMasAlla) yo.nombre else ""),
        "coordinador" to (previas.getString("${clave}_coordinador", null) ?: coordinador?.takeIf { ajeno(it.cedula) }?.nombre.orEmpty())
    )
    val contexto = requireContext()
    return suspendCancellableCoroutine { espera ->
        val caja = LinearLayout(contexto).apply {
            orientation = LinearLayout.VERTICAL
            val m = (24 * resources.displayMetrics.density).toInt()
            setPadding(m, m / 3, m, 0)
        }
        var dialogo: AlertDialog? = null
        val buscando = mutableSetOf<String>()
        fun listo() { dialogo?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = buscando.isEmpty() && elegidas.values.none { it.isEmpty() } }
        fun pintar() {
            caja.removeAllViews()
            caja.elegirDiseno()
            listOf("supervisor" to "Supervisión que revisa", "coordinador" to "Coordinación que aprueba").forEach { (cargo, titulo) ->
                val elegida = elegidas.getValue(cargo)
                val nombres = (jefaturas.conCargo(cargo).filter { ajeno(it.cedula) }.map { it.nombre } + elegida).filter { it.isNotEmpty() && it != EN_BLANCO }.distinct()
                caja.lista(titulo, nombres.map { it to it } + listOf(OTRA to "Buscar otra persona", EN_BLANCO to "Dejar en blanco"), if (cargo in buscando) OTRA else elegida) {
                    if (it == OTRA) buscando += cargo else { buscando -= cargo; elegidas[cargo] = it }
                    pintar()
                }
                if (cargo in buscando) caja.buscador("Nombre o cédula", "").second.buscarEn(personas, { p -> "${p.nombre} · ${p.cedula.orEmpty()}" }) { p ->
                    buscando -= cargo
                    elegidas[cargo] = p.nombre
                    pintar()
                }
            }
            listo()
        }
        pintar()
        dialogo = MaterialAlertDialogBuilder(contexto).setTitle("¿Quién firma la hoja?").setView(NestedScrollView(contexto).apply { addView(caja) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Generar") { _, _ ->
                previas.edit().apply { elegidas.forEach { (cargo, n) -> putString("${clave}_$cargo", n) } }.apply()
                fun nombre(cargo: String) = elegidas.getValue(cargo).takeIf { it != EN_BLANCO }.orEmpty()
                if (espera.isActive) espera.resume(Firmas(nombre("supervisor"), nombre("coordinador")))
            }
            .setOnDismissListener { if (espera.isActive) espera.cancel() }
            .show()
        listo()
        espera.invokeOnCancellation { caja.post { dialogo?.dismiss() } }
    }
}

/** La hoja del ICE tal cual, o la de TecniApp con los mismos datos. Se recuerda en este teléfono. */
internal fun ViewGroup.elegirDiseno() {
    texto("Diseño del documento", tenue = true)
    val sitio = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    addView(sitio, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    fun pintar() {
        sitio.removeAllViews()
        sitio.opcionesCortas(Diseno.entries.map { it to it.titulo }, Diseno.de(context)) { Diseno.elegir(context, it); pintar() }
    }
    pintar()
}
