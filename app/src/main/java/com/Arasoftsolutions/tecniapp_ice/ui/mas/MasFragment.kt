package com.Arasoftsolutions.tecniapp_ice.ui.mas

import com.Arasoftsolutions.tecniapp_ice.session.Rol
import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.gridlayout.widget.GridLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentMasBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemMasModuloBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.bumptech.glide.Glide
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Quinta sección de la barra: perfil, módulos de uso menos frecuente y opciones de la app. */
class MasFragment : Fragment(R.layout.fragment_mas) {

    private data class Modulo(val destino: Int, @param:StringRes val titulo: Int, @param:DrawableRes val icono: Int)

    private val modulos = listOf(
        Modulo(R.id.nav_luminarias, R.string.menu_luminarias, R.drawable.ic_menu_luminarias),
        Modulo(R.id.nav_medidor, R.string.home_quick_action_medidor, R.drawable.ic_menu_medidor),
        Modulo(R.id.nav_localizacion, R.string.menu_localizacion, R.drawable.ic_menu_localizacion),
        Modulo(R.id.nav_inventario, R.string.menu_inventario, R.drawable.ic_menu_inventario),
        Modulo(R.id.nav_programacion, R.string.menu_programacion, R.drawable.ic_menu_programacion),
        Modulo(R.id.nav_planillas, R.string.menu_planillas, R.drawable.ic_menu_planillas),
        Modulo(R.id.nav_reportes, R.string.menu_reportes, R.drawable.ic_menu_reportes)
    )
    private val administrar = Modulo(R.id.nav_admin, R.string.menu_admin, R.drawable.ic_menu_admin)
    private val jefatura = listOf(
        Modulo(R.id.nav_tablero, R.string.menu_tablero, R.drawable.ic_menu_tablero),
        Modulo(R.id.nav_zonas, R.string.menu_zonas, R.drawable.map_24px)
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentMasBinding.bind(view)
        b.tarjetaPerfil.setOnClickListener { abrir(R.id.nav_account) }
        b.filaAjustes.setOnClickListener { abrir(R.id.nav_settings) }
        b.filaAyuda.setOnClickListener { abrir(R.id.nav_help) }
        b.filaPoliticas.setOnClickListener { abrir(R.id.nav_privacy) }
        pintarModulos(b, modulos)

        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    RoomRepository.getInstance(app).observarUsuario(uid),
                    DataStoreManager.getInstance(app).adminPrivilegesEnabled
                ) { usuario, admin -> usuario to admin }.collect { (usuario, admin) ->
                    if (usuario != null) pintarPerfil(b, usuario)
                    val rol = usuario?.rol?.trim()?.lowercase()
                    val esJefatura = Rol.esJefatura(rol)
                    pintarModulos(b, modulos + (if (esJefatura) jefatura else emptyList()) + listOfNotNull(administrar.takeIf { admin && esJefatura }))
                }
            }
        }
    }

    private fun pintarPerfil(b: FragmentMasBinding, usuario: UserEntity) {
        b.textoNombre.text = listOfNotNull(usuario.nombre, usuario.apellidosCompletos)
            .joinToString(" ").trim().ifBlank { getString(R.string.profile_default_name) }
        b.textoDatos.text = listOfNotNull(
            usuario.rol?.trim()?.replaceFirstChar { it.titlecase() },
            usuario.agencia,
            usuario.placaVehiculo
        ).filter { it.isNotBlank() }.joinToString(" · ")
        Glide.with(this)
            .load(usuario.fotoUrl)
            .placeholder(R.drawable.ic_perfil_cabecera)
            .error(R.drawable.ic_perfil_cabecera)
            .into(b.fotoPerfil)
    }

    private fun pintarModulos(b: FragmentMasBinding, lista: List<Modulo>) {
        if (b.rejillaModulos.childCount == lista.size) return
        b.rejillaModulos.removeAllViews()
        val margen = (6 * resources.displayMetrics.density).toInt()
        lista.forEach { modulo ->
            val item = ItemMasModuloBinding.inflate(layoutInflater, b.rejillaModulos, true)
            item.iconoModulo.setImageResource(modulo.icono)
            item.textoModulo.setText(modulo.titulo)
            item.root.setOnClickListener { abrir(modulo.destino) }
            item.root.updateLayoutParams<GridLayout.LayoutParams> {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(margen, margen, margen, margen)
            }
        }
    }

    private fun abrir(destino: Int) {
        (activity as? ActivityMain)?.abrirSeccion(destino) ?: findNavController().navigate(destino)
    }
}
