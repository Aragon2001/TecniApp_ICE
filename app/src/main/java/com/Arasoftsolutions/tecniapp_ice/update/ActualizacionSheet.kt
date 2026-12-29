package com.Arasoftsolutions.tecniapp_ice.update

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.BuildConfig
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetActualizacionBinding
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla

/** Muestra en qué va la actualización y qué falta. Una vez descargada no se puede cerrar: todos usan la misma versión. */
class ActualizacionSheet : HojaPlanilla(R.layout.sheet_actualizacion) {

    private var vista: SheetActualizacionBinding? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        vista = SheetActualizacionBinding.bind(view)
        lanzar { viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { Actualizador.paso.collect(::pintar) } }
        vista?.btnCerrar?.setOnClickListener { dismissAllowingStateLoss() }
        val p = Actualizador.paso.value
        if (p !is Paso.Lista && p !is Paso.FaltaPermiso) Actualizador.buscar(requireContext())
    }

    override fun onStart() {
        super.onStart()
        Actualizador.aLaVista = true
        // Vuelve de conceder el permiso: continúa sola.
        (Actualizador.paso.value as? Paso.FaltaPermiso)
            ?.takeIf { UpdateInstaller.canInstall(requireContext()) }
            ?.let { Actualizador.instalar(requireContext(), it.info) }
    }

    override fun onStop() {
        super.onStop()
        Actualizador.aLaVista = false
    }

    override fun onDestroyView() {
        super.onDestroyView()
        vista = null
    }

    private fun pintar(p: Paso) {
        val v = vista ?: return
        val info = when (p) {
            is Paso.Descargando -> p.info
            is Paso.Comprobando -> p.info
            is Paso.FaltaPermiso -> p.info
            is Paso.Lista -> p.info
            is Paso.Instalando -> p.info
            is Paso.PorConfirmar -> p.info
            else -> null
        }
        v.tvVersion.text = if (info == null) getString(R.string.update_version_actual, BuildConfig.VERSION_NAME)
        else getString(R.string.update_de_a, BuildConfig.VERSION_NAME, info.versionName)

        v.tvEstado.setText(
            when (p) {
                Paso.Inactivo, Paso.Buscando -> R.string.update_checking
                Paso.AlDia -> R.string.update_no_update
                is Paso.Descargando -> R.string.update_estado_descargando
                is Paso.Comprobando -> R.string.update_estado_comprobando
                is Paso.FaltaPermiso -> R.string.update_estado_permiso
                is Paso.Lista -> R.string.update_estado_lista
                is Paso.Instalando -> R.string.update_estado_instalando
                is Paso.PorConfirmar -> R.string.update_estado_confirmar
                is Paso.Fallo -> R.string.update_estado_fallo
            }
        )
        val detalle = when (p) {
            is Paso.Descargando -> if (p.total > 0) getString(
                R.string.update_detalle_descarga,
                Formatter.formatShortFileSize(requireContext(), p.bajado),
                Formatter.formatShortFileSize(requireContext(), p.total),
                (p.bajado * 100 / p.total).toInt()
            ) else Formatter.formatShortFileSize(requireContext(), p.bajado)
            is Paso.Comprobando -> getString(R.string.update_detalle_comprobando)
            is Paso.FaltaPermiso -> getString(R.string.update_install_permission_required)
            is Paso.Lista -> getString(p.aviso ?: R.string.update_detalle_lista)
            is Paso.Instalando -> getString(R.string.update_detalle_instalando)
            is Paso.PorConfirmar -> getString(R.string.update_detalle_confirmar)
            is Paso.Fallo -> getString(p.motivo)
            else -> null
        }
        v.tvDetalle.isVisible = detalle != null
        v.tvDetalle.text = detalle
        v.tvPlayProtect.isVisible = p is Paso.Lista || p is Paso.Instalando || p is Paso.PorConfirmar

        val conAvance = p is Paso.Descargando && p.total > 0
        v.progreso.isVisible = conAvance || p is Paso.Descargando || p is Paso.Buscando || p is Paso.Inactivo || p is Paso.Comprobando || p is Paso.Instalando
        if (v.progreso.isIndeterminate == conAvance) {
            // Material no admite cambiar de modo con la barra a la vista.
            val visible = v.progreso.visibility
            v.progreso.visibility = View.INVISIBLE
            v.progreso.isIndeterminate = !conAvance
            v.progreso.visibility = visible
        }
        if (p is Paso.Descargando && conAvance) v.progreso.setProgressCompat((p.bajado * 1000 / p.total).toInt(), true)

        val accion: Pair<Int, () -> Unit>? = when (p) {
            is Paso.Lista -> R.string.update_instalar to { Actualizador.instalar(requireContext(), p.info) }
            is Paso.FaltaPermiso -> R.string.update_dar_permiso to ::pedirPermiso
            is Paso.Fallo -> R.string.update_reintentar to { Actualizador.buscar(requireContext()) }
            else -> null
        }
        v.btnAccion.isVisible = accion != null
        accion?.let { (texto, hacer) -> v.btnAccion.setText(texto); v.btnAccion.setOnClickListener { hacer() } }
        isCancelable = !p.obliga
        v.btnCerrar.isVisible = !p.obliga
        v.btnCerrar.setText(
            when (p) {
                Paso.AlDia -> R.string.update_cerrar
                else -> R.string.update_seguir
            }
        )
        if (p is Paso.PorConfirmar) {
            Actualizador.confirmacionAbierta(p)
            startActivity(p.pantalla)
        }
    }

    private fun pedirPermiso() {
        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${requireContext().packageName}")))
    }

    companion object {
        const val TAG = "actualizacion"

        fun mostrar(fm: FragmentManager) {
            if (!fm.isStateSaved && fm.findFragmentByTag(TAG) == null) ActualizacionSheet().show(fm, TAG)
        }
    }
}
