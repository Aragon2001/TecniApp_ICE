package com.Arasoftsolutions.tecniapp_ice.ui.guia

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentGuiaBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

/** Todo lo que hace TecniApp, por tema. */
class GuiaFragment : Fragment(R.layout.fragment_guia) {
    private var jefatura = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentGuiaBinding.bind(view)
        b.btnNovedades.setOnClickListener { (activity as? ActivityMain)?.verRecorrido() }
        b.buscar.doAfterTextChanged { pintar(b) }
        pintar(b)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            jefatura = Rol.esJefatura(FirebaseAuth.getInstance().currentUser?.uid?.let { RoomRepository.getInstance(requireContext().applicationContext).obtenerUsuario(it) }?.rol)
            pintar(b)
        }
    }

    private fun pintar(b: FragmentGuiaBinding) {
        val temas = Guia.de(requireContext()).temasDe(jefatura, b.buscar.text?.toString().orEmpty())
        b.vacio.isVisible = temas.isEmpty()
        b.temas.removeAllViews()
        temas.forEach { t ->
            b.temas.tarjeta(t.titulo) {
                t.puntos.forEach { p ->
                    texto(p.titulo, R.style.TextAppearance_Tecni_TitleSmall)
                    texto(p.texto, tenue = true)
                }
                boton(getString(R.string.guia_abrir, t.titulo.lowercase())) { Guia.DESTINOS[t.ir]?.let { id -> (activity as? ActivityMain)?.abrirSeccion(id) } }
            }
        }
    }
}
