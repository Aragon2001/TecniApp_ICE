package com.Arasoftsolutions.tecniapp_ice.ui.guia

import android.animation.ValueAnimator
import android.app.Activity
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaPortadaBinding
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
    private var portada: PiezaPortadaBinding? = null
    /** Paso a la vista; -1 es la portada y nulo es cerrado. Se conserva al girar el teléfono. */
    var paso: Int? = null
        private set

    /** Solo si esta versión no se ha visto. */
    fun ofrecer(guardado: Int? = null) = abrir(guardado ?: INVITA, siempre = guardado != null)
    fun empezar() = abrir(INVITA, siempre = true)

    private fun abrir(desde: Int, siempre: Boolean) {
        pantalla.lifecycleScope.launch(ErrorReporter.handler) {
            if (!siempre && memoria.guiaVista.first() == guia.version) return@launch
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
            pasos = guia.novedadesDe(Rol.esJefatura(RoomRepository.getInstance(pantalla.applicationContext).observarUsuario(uid).filterNotNull().first().rol))
            mostrar(desde.coerceAtMost(pasos.lastIndex))
        }
    }

    private val contenido: FrameLayout get() = pantalla.findViewById(android.R.id.content)

    private fun mostrarPortada() {
        if (portada != null) return
        val v = portadaDe(pantalla, guia, pasos.size).also { portada = it }
        v.btnEmpezar.setOnClickListener { mostrar(0) }
        v.btnAhoraNo.setOnClickListener { cerrar() }
        contenido.addView(v.root)
        // El contenido va debajo de las barras del sistema.
        ViewCompat.getRootWindowInsets(barra)?.getInsets(WindowInsetsCompat.Type.systemBars())?.let { v.contenido.setPadding(it.left, it.top, it.right, it.bottom) }
        v.titulo.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun mostrar(i: Int) {
        paso = i
        if (i == INVITA) return mostrarPortada()
        portada?.let { contenido.removeView(it.root) }
        portada = null
        val v = tarjeta ?: PiezaRecorridoBinding.inflate(LayoutInflater.from(pantalla)).also { nueva ->
            val d = pantalla.resources.displayMetrics
            val margen = (12 * d.density).toInt()
            val ancho = if (d.widthPixels > 600 * d.density) (420 * d.density).toInt() else FrameLayout.LayoutParams.MATCH_PARENT
            // Encima de la barra de abajo; con riel lateral, en la esquina.
            val abajo = if (barra.width > barra.height) barra.height else 0
            contenido.addView(nueva.root, FrameLayout.LayoutParams(ancho, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(margen, margen, margen, margen + abajo) })
            tarjeta = nueva
        }
        val p = pasos[i]
        val ultimo = i == pasos.lastIndex
        v.avance.max = pasos.size
        v.avance.progress = i + 1
        v.titulo.text = p.titulo
        v.texto.text = p.texto
        v.btnSalir.setText(if (ultimo) R.string.recorrido_cerrar else R.string.recorrido_salir)
        v.btnAtras.isVisible = i > 0
        v.btnSeguir.setText(if (ultimo) R.string.recorrido_ver_guia else R.string.onboarding_action_next)
        v.btnSalir.setOnClickListener { cerrar() }
        v.btnAtras.setOnClickListener { mostrar(i - 1) }
        v.btnSeguir.setOnClickListener { if (ultimo) { cerrar(); pantalla.abrirSeccion(R.id.nav_guia) } else mostrar(i + 1) }
        Guia.DESTINOS[p.ir]?.let(pantalla::irDesdeElRecorrido)
        v.titulo.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun cerrar() {
        paso = null
        listOfNotNull(tarjeta?.root, portada?.root).forEach(contenido::removeView)
        tarjeta = null
        portada = null
        pantalla.lifecycleScope.launch(ErrorReporter.handler) { memoria.setGuiaVista(guia.version) }
    }

    private companion object { const val INVITA = -1 }
}

/** El papel se tacha y aparece el futuro. A toda la pantalla y con los tiempos de la web. */
internal fun portadaDe(pantalla: Activity, guia: Guia, pasos: Int): PiezaPortadaBinding {
    val v = PiezaPortadaBinding.inflate(LayoutInflater.from(pantalla))
    val dp = pantalla.resources.displayMetrics.density
    val anima = ValueAnimator.areAnimatorsEnabled()
    fun View.entra(espera: Long, dura: Long) {
        if (!anima) return
        alpha = 0f
        translationY = 8 * dp
        animate().alpha(1f).translationY(0f).setStartDelay(espera).setDuration(dura).start()
    }
    guia.portada.adios.forEachIndexed { n, t ->
        val palabra = TachadoView(pantalla).apply { text = t; setTextAppearance(R.style.TextAppearance_Tecni_HeadlineSmall); setTextColor(ContextCompat.getColor(pantalla, R.color.paisaje_cable)) }
        v.adios.addView(palabra, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() })
        palabra.entra(n * 150L, 300)
        if (anima) {
            palabra.tachado = 0f
            ValueAnimator.ofFloat(0f, 1f).apply { startDelay = 800L + n * 300; duration = 250; addUpdateListener { palabra.tachado = it.animatedValue as Float } }.start()
        }
    }
    v.titulo.text = guia.portada.titulo
    if (anima) v.titulo.run {
        alpha = 0f
        scaleX = 0.7f
        scaleY = 0.7f
        pivotX = 0f
        animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(1_800).setDuration(500).setInterpolator(OvershootInterpolator()).withStartAction { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }.start()
    }
    v.texto.text = guia.portada.texto
    v.detalle.text = pantalla.getString(R.string.recorrido_portada, guia.version, pasos)
    v.resto.entra(2_200, 400)
    return v
}
