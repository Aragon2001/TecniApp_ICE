package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.corta
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Ficha del servicio dentro de una avería. Mismo contenido y orden que `FichaServicio.tsx` en la web. */
internal class FichaServicioView(private val pantalla: Fragment, private val caja: LinearLayout, private val alUbicar: (localizacion: String, direccion: String) -> Unit) {
    private var tarea: Job? = null
    private var contacto: Contacto? = null
    private var enPoste = ServiciosEn(emptyList(), 0)
    private var poste: FichaPoste? = null
    private var comunes = emptyList<AveriaUI>()
    private var previas = emptyList<AveriaUI>()

    fun mostrar(a: AveriaUI) {
        pintar(a)
        tarea?.cancel()
        tarea = pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val app = pantalla.requireContext().applicationContext
            var lugar = a.localizacion.orEmpty().filter(Char::isDigit)
            val sinRed = a.red.c.isEmpty() && a.red.m.isEmpty()
            // El NISE dice exactamente cuál servicio es; la localización, solo cuáles hay en el poste.
            if (sinRed && a.nise.isNotBlank()) intentar {
                ServicioRemoto.buscar(nise = a.nise.trim())?.let { r ->
                    enPoste = ServiciosEn(listOf(r), 1)
                    if (lugar.isEmpty()) lugar = r.l.filter(Char::isDigit).let { if (it.isEmpty()) "" else it.padStart(12, '0') }
                }
                pintar(a)
            }
            val completa = lugar.length == 10 || lugar.length == 12
            val clave = if (completa) lugar.take(10) else "-"
            val cerca = AppDatabase.getInstance(app).averiaDao()
                .cercanas(a.id, a.nise.trim(), clave, clave.trimStart('0').ifEmpty { "-" }, a.fechaMillis - VENTANA, a.fechaMillis + VENTANA).map { it.aUi() }
            comunes = FichaServicio.relacionadas(a, cerca)
            previas = FichaServicio.previas(a, cerca)
            pintar(a)
            if (completa) {
                poste = FichaServicio.datosDelPoste(PostesRed.delPueblo(app, lugar.take(4)), lugar)
                pintar(a)
                if (sinRed && enPoste.servicios.isEmpty()) intentar { enPoste = ServicioRemoto.en(lugar); pintar(a) }
            }
            // Quien la tiene asignada ve al cliente de una vez; los demás lo piden.
            if (contacto == null && esMia(a) && puedeVerCliente(a)) intentar { contacto = ServicioRemoto.contacto(a.id); pintar(a) }
        }
    }

    private suspend fun intentar(accion: suspend () -> Unit): Exception? = try {
        accion()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }

    private fun esMia(a: AveriaUI): Boolean {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return false
        return a.tecnicoUid == uid || a.atendidoPorUid == uid
    }

    private fun puedeVerCliente(a: AveriaUI): Boolean {
        val abierta = Estado.fromLabel(a.estado).let { it != Estado.RESUELTA && it != Estado.ANULADA } && !a.estadoClor.equals("RESUELTA", true)
        return abierta && (a.nise.isNotBlank() || enPoste.servicios.size == 1)
    }

    private fun pintar(a: AveriaUI) {
        if (pantalla.view == null) return
        caja.removeAllViews()
        val l = enPoste.servicios
        fun igual(dato: (Red) -> String) = l.map(dato).distinct().singleOrNull().orEmpty()
        val red = when {
            a.red.c.isNotEmpty() || a.red.m.isNotEmpty() -> a.red
            l.size == 1 -> l[0]
            // Con varios servicios en el poste solo se afirma lo que todos comparten.
            else -> Red(c = igual { it.c }, s = igual { it.s }, f = igual { it.f })
        }
        // Si la avería llegó sin ellas, se completan arriba.
        if (l.size == 1) alUbicar(a.localizacion.orEmpty().ifBlank { red.l.filter(Char::isDigit).let { if (it.isEmpty()) "" else it.padStart(12, '0') } }, a.direccion.orEmpty().ifBlank { red.d })
        val filas = FichaServicio.datosDeRed(red) + poste?.filas.orEmpty()
        val cliente = puedeVerCliente(a)
        if (red.g || l.any { it.g }) caja.aviso(
            if (l.size > 1) "En este poste hay un cliente que genera su propia electricidad." else "Este cliente genera su propia electricidad.",
            "Puede haber tensión aunque la línea esté abierta.", TonoAviso.PELIGRO
        )
        if (red.p || l.any { it.p }) caja.aviso("Servicio prioritario.", (red.a.ifEmpty { l.firstOrNull { it.p }?.a.orEmpty() }).ifEmpty { "Alguien ahí depende de la electricidad." })
        if (comunes.isNotEmpty()) caja.aviso(
            "Posible falla común.",
            (if (comunes.size == 1) "Hay otra avería" else "Hay otras ${comunes.size} averías") + " en el mismo sector de la red (${a.seccion}) con menos de 2 horas de diferencia: " +
                comunes.take(4).joinToString(", ") { "#${it.numero}" } + if (comunes.size > 4) "…" else ""
        )
        if (filas.isEmpty() && previas.isEmpty() && !cliente) return
        caja.tarjeta("Ficha del servicio") {
            if (cliente) cliente(a)
            pares(filas + if (l.size > 1) listOf("Servicios en el poste" to "${enPoste.total}") else emptyList())
            poste?.takeIf { a.lat == 0.0 || a.lng == 0.0 }?.let { p ->
                boton("Ir al poste", R.drawable.ic_navegar_maps) { AveriaMapLauncher.show(context, p.poste.lat, p.poste.lng, "Avería #${a.numero}") {} }.iconTint = null
            }
            if (previas.isNotEmpty()) {
                texto(if (previas.size == 1) "Una avería anterior aquí" else "${previas.size} averías anteriores aquí", R.style.TextAppearance_Tecni_TitleSmall)
                previas.take(5).forEach { texto("${it.fechaMillis.diaCr().corta()} · ${it.causa.ifBlank { it.causaClor.orEmpty() }.ifBlank { "Sin causa" }}", tenue = true) }
            }
        }
    }

    private fun LinearLayout.cliente(a: AveriaUI) {
        val c = contacto
        if (c == null) {
            boton("Ver cliente y teléfono", R.drawable.ic_phone) { b ->
                b.isEnabled = false
                pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                    val falla = intentar { contacto = ServicioRemoto.contacto(a.id) }
                    pintar(a)
                    if (falla != null) com.google.android.material.snackbar.Snackbar.make(caja, (falla as? FirebaseFunctionsException)?.takeIf { it.code != FirebaseFunctionsException.Code.INTERNAL && it.code != FirebaseFunctionsException.Code.UNAVAILABLE }?.message ?: "No se pudo consultar. Revisa la conexión.", 5000).show()
                }
            }
            return
        }
        pares(listOf("Cliente" to c.cliente.ifEmpty { "El ICE no tiene el nombre" }))
        c.telefonos.forEach { t -> boton("Llamar al $t", R.drawable.ic_phone) { pantalla.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$t"))) } }
        if (c.telefonos.isEmpty()) texto("El ICE no tiene un teléfono de este cliente.", tenue = true)
    }

    private companion object {
        const val VENTANA = 2 * 3_600_000L
    }
}
