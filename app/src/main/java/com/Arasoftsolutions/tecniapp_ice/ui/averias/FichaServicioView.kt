package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaClienteBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.corta
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Ficha del servicio dentro de una avería. Mismo contenido y orden que `FichaServicio.tsx` en la web. */
internal class FichaServicioView(
    private val pantalla: Fragment, private val caja: LinearLayout, private val arriba: LinearLayout,
    private val alUbicar: (localizacion: String, direccion: String) -> Unit, private val alHallar: (Red) -> Unit, private val alAbrir: (caso: String) -> Unit
) {
    /** El nombre que ya trae la avería; el del ICE lo reemplaza cuando se consulta. */
    var nombre: String = ""
        set(v) { field = v; caso?.let(::pintarCliente) }
    private var caso: AveriaUI? = null
    private var tarea: Job? = null
    private var contacto: Contacto? = null
    private var enPoste = ServiciosEn(emptyList(), 0)
    private var poste: FichaPoste? = null
    /** El recloser de la sección, con la sección a la que corresponde. */
    private var protege: Pair<Pair<String, String>, Pair<String, String>>? = null
    private var previas = emptyList<AveriaUI>()
    private var circuitos = emptyMap<String, String>()

    fun mostrar(a: AveriaUI) {
        pintar(a)
        tarea?.cancel()
        tarea = pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val app = pantalla.requireContext().applicationContext
            circuitos = JornadaRepository.getInstance(app).circuitos()
            if (circuitos.isNotEmpty()) pintar(a)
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
        caso = a
        pintarCliente(a)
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
        if (l.size <= 1) alHallar(red)
        val lugar = red.c to red.s
        if (red.c.isNotEmpty() && red.s.isNotEmpty() && protege?.first != lugar) {
            protege = lugar to ("" to "")
            pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
                val fila = Protecciones.fila(pantalla.requireContext().applicationContext, red.c, red.s)
                if (protege?.first == lugar && fila.second.isNotEmpty()) { protege = lugar to fila; caso?.let(::pintar) }
            }
        }
        val filas = FichaServicio.datosDeRed(red, circuitos) + listOfNotNull(protege?.takeIf { it.first == lugar }?.second?.takeIf { it.second.isNotEmpty() }) + poste?.filas.orEmpty()
        if (red.g || l.any { it.g }) caja.aviso(
            if (l.size > 1) "En este poste hay un cliente que genera su propia electricidad." else "Este cliente genera su propia electricidad.",
            "Puede haber tensión aunque la línea esté abierta.", TonoAviso.PELIGRO
        )
        if (red.p || l.any { it.p }) caja.aviso("Servicio prioritario.", (red.a.ifEmpty { l.firstOrNull { it.p }?.a.orEmpty() }).ifEmpty { "Alguien ahí depende de la electricidad." })
        if (filas.isEmpty() && previas.isEmpty()) return
        caja.tarjeta("Ficha del servicio") {
            pares(filas + if (l.size > 1) listOf("Servicios en el poste" to "${enPoste.total}") else emptyList())
            poste?.takeIf { a.lat == 0.0 || a.lng == 0.0 }?.let { p ->
                boton("Ir al poste", R.drawable.ic_navegar_maps) { AveriaMapLauncher.show(context, p.poste.lat, p.poste.lng, "Avería #${a.numero}") {} }.iconTint = null
            }
            if (previas.isNotEmpty()) {
                texto(if (previas.size == 1) "Una avería anterior aquí" else "${previas.size} averías anteriores aquí", R.style.TextAppearance_Tecni_TitleSmall)
                previas.take(5).forEach { enlace(it, it.causa.ifBlank { it.causaClor.orEmpty() }.ifBlank { "Sin causa" }) }
            }
        }
    }

    /** Otra avería: su número de Aranda, el día y qué pasó. Al tocarla se abre. */
    private fun LinearLayout.enlace(a: AveriaUI, detalle: String) = fila("#${a.numero}", "${a.fechaMillis.diaCr().corta()} · $detalle") { alAbrir(a.id) }

    /** Quién es y cómo llamarlo, arriba de todo. Son datos personales: el teléfono se pide al servidor caso por caso. */
    private fun pintarCliente(a: AveriaUI) {
        val c = contacto
        val puede = puedeVerCliente(a)
        val quien = c?.cliente.orEmpty().ifBlank { nombre }
        arriba.removeAllViews()
        arriba.isVisible = puede || quien.isNotBlank()
        if (!arriba.isVisible) return
        val v = PiezaClienteBinding.inflate(LayoutInflater.from(arriba.context), arriba, true)
        v.tvNombre.text = quien.ifBlank { if (c == null) "Toca para verlo" else "El ICE no tiene el nombre" }
        v.tvTelefono.text = when {
            c == null -> if (puede) "Ver teléfono" else ""
            c.telefonos.isEmpty() -> "El ICE no tiene un teléfono."
            else -> c.telefonos.joinToString(" · ")
        }
        v.tvTelefono.isVisible = v.tvTelefono.text.isNotEmpty()
        v.btnLlamar.isVisible = if (c == null) puede else c.telefonos.isNotEmpty()
        val tocar = View.OnClickListener { if (c == null) pedirContacto(a, v.btnLlamar) else llamar(c.telefonos) }
        v.btnLlamar.setOnClickListener(tocar)
        if (v.btnLlamar.isVisible) v.root.setOnClickListener(tocar)
    }

    private fun pedirContacto(a: AveriaUI, boton: View) {
        boton.isEnabled = false
        pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val falla = intentar { contacto = ServicioRemoto.contacto(a.id) }
            pintarCliente(a)
            if (falla != null) Snackbar.make(caja, (falla as? FirebaseFunctionsException)?.takeIf { it.code != FirebaseFunctionsException.Code.INTERNAL && it.code != FirebaseFunctionsException.Code.UNAVAILABLE }?.message ?: "No se pudo consultar. Revisa la conexión.", 5000).show()
        }
    }

    private fun llamar(telefonos: List<String>) {
        fun marcar(t: String) = pantalla.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$t")))
        if (telefonos.size == 1) return marcar(telefonos[0])
        MaterialAlertDialogBuilder(pantalla.requireContext()).setTitle("Llamar al cliente").setItems(telefonos.toTypedArray()) { _, i -> marcar(telefonos[i]) }.show()
    }

    private companion object {
        const val VENTANA = 2 * 3_600_000L
    }
}
