package com.Arasoftsolutions.tecniapp_ice.ui.guia

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaRecorridoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** La primera vez que se abre una versión muestra lo nuevo, pantalla por pantalla. Igual que `Recorrido.tsx` en la web. */
class Recorrido(private val pantalla: ActivityMain, private val barra: View) {
    private val guia = Guia.de(pantalla)
    private val memoria = DataStoreManager.getInstance(pantalla.applicationContext)
    private var pasos = emptyList<Paso>()
    private var tarjeta: PiezaRecorridoBinding? = null
    /** Paso a la vista; -1 invita a empezar y nulo es cerrado. Se conserva al girar el teléfono. */
    var paso: Int? = null
        private set

    /** Solo si esta versión no se ha visto. */
    fun ofrecer(guardado: Int? = null) = abrir(guardado ?: INVITA, siempre = guardado != null)
    fun empezar() = abrir(0, siempre = true)

    private fun abrir(desde: Int, siempre: Boolean) {
        pantalla.lifecycleScope.launch(ErrorReporter.handler) {
            if (!siempre && memoria.guiaVista.first() == guia.version) return@launch
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
            pasos = guia.novedadesDe(Rol.esJefatura(RoomRepository.getInstance(pantalla.applicationContext).observarUsuario(uid).filterNotNull().first().rol))
            mostrar(desde.coerceAtMost(pasos.lastIndex))
        }
    }

    private fun mostrar(i: Int) {
        paso = i
        val v = tarjeta ?: PiezaRecorridoBinding.inflate(LayoutInflater.from(pantalla)).also { nueva ->
            val d = pantalla.resources.displayMetrics
            val margen = (12 * d.density).toInt()
            val ancho = if (d.widthPixels > 600 * d.density) (420 * d.density).toInt() else FrameLayout.LayoutParams.MATCH_PARENT
            // Encima de la barra de abajo; con riel lateral, en la esquina.
            val abajo = if (barra.width > barra.height) barra.height else 0
            pantalla.findViewById<FrameLayout>(android.R.id.content).addView(nueva.root, FrameLayout.LayoutParams(ancho, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(margen, margen, margen, margen + abajo) })
            tarjeta = nueva
        }
        val p = pasos.getOrNull(i)
        val ultimo = i == pasos.lastIndex
        v.avance.isVisible = p != null
        v.avance.max = pasos.size
        v.avance.progress = i + 1
        v.titulo.text = p?.titulo ?: pantalla.getString(R.string.recorrido_titulo, guia.version)
        v.texto.text = p?.texto ?: pantalla.getString(R.string.recorrido_texto, pasos.size)
        v.btnSalir.setText(if (p == null) R.string.recorrido_ahora_no else if (ultimo) R.string.recorrido_cerrar else R.string.recorrido_salir)
        v.btnAtras.isVisible = i > 0
        v.btnSeguir.setText(if (p == null) R.string.onboarding_action_start else if (ultimo) R.string.recorrido_ver_guia else R.string.onboarding_action_next)
        v.btnSalir.setOnClickListener { cerrar() }
        v.btnAtras.setOnClickListener { mostrar(i - 1) }
        v.btnSeguir.setOnClickListener { if (ultimo) { cerrar(); pantalla.abrirSeccion(R.id.nav_guia) } else mostrar(i + 1) }
        p?.let { Guia.DESTINOS[it.ir] }?.let(pantalla::irDesdeElRecorrido)
        v.titulo.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun cerrar() {
        paso = null
        tarjeta?.let { pantalla.findViewById<FrameLayout>(android.R.id.content).removeView(it.root) }
        tarjeta = null
        pantalla.lifecycleScope.launch(ErrorReporter.handler) { memoria.setGuiaVista(guia.version) }
    }

    private companion object { const val INVITA = -1 }
}
