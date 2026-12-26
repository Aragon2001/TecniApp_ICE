package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetAlertasBinding
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.combine

/** Avisos de averías: se activan o no, y salen de los pueblos que atiende su agencia. Igual que `Alertas.tsx` en la web. */
class AlertasSheet : HojaPlanilla(R.layout.sheet_alertas) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetAlertasBinding.bind(view)
        val app = requireContext().applicationContext
        b.btnCerrar.setOnClickListener { dismiss() }
        b.swAlertas.isChecked = AveriaNotificationPreferences.areNotificationsEnabled(app)
        b.swAlertas.setOnCheckedChangeListener { _, si ->
            AveriaNotificationPreferences.setNotificationsEnabled(app, si)
            AveriaNotifications.notifyPreferenceToggle(app, si)
            lanzar { DataStoreManager.getInstance(app).setNotificationsEnabled(si) }
        }
        lanzar {
            val repo = RoomRepository.getInstance(app)
            val agencia = FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) }?.agencia?.trim().orEmpty()
            combine(ZonasAtencion.zonas, repo.observarTodosLosPueblos()) { z, p -> PueblosAverias.zonaDe(agencia, z) to PueblosAverias.nombres(p) }.collect { (zona, nombres) ->
                val suyos = zona?.let { PueblosAverias.suyos(it, nombres) }.orEmpty()
                b.tvResumen.text = PueblosAverias.resumenDeAvisos(agencia, zona) + if (suyos.isEmpty() && agencia.isNotEmpty()) getString(R.string.alertas_sin_zona) else ""
                b.listaPueblos.isVisible = suyos.isNotEmpty()
                b.listaPueblos.removeAllViews()
                suyos.forEach { (codigo, nombre) ->
                    b.listaPueblos.texto("$nombre · $codigo", R.style.TextAppearance_Tecni_TitleSmall).setPadding(0, resources.getDimensionPixelSize(R.dimen.espacio_fila), 0, 0)
                    b.listaPueblos.texto(PueblosAverias.horario(zona!!, codigo), tenue = true)
                }
            }
        }
    }

    companion object {
        fun mostrar(fm: FragmentManager) {
            if (fm.findFragmentByTag("alertas") == null && !fm.isStateSaved) AlertasSheet().show(fm, "alertas")
        }
    }
}
