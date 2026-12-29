package com.Arasoftsolutions.tecniapp_ice.ui.mas

import com.Arasoftsolutions.tecniapp_ice.session.permisos
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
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
import com.Arasoftsolutions.tecniapp_ice.ui.common.grupo
import com.bumptech.glide.Glide
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

/** Quinta sección de la barra: perfil, módulos de uso menos frecuente y opciones de la app. */
class MasFragment : Fragment(R.layout.fragment_mas) {

    private data class Modulo(val destino: Int, @param:StringRes val titulo: Int, @param:DrawableRes val icono: Int)

    private class Grupo(val id: String, @param:StringRes val titulo: Int, val modulos: List<Modulo>)

    /** Los mismos grupos que el menú de la web (`ui/Armazon.tsx`). */
    private fun grupos(u: UserEntity?): List<Grupo> = listOfNotNull(
        Grupo("trabajo", R.string.mas_trabajo, listOfNotNull(
            Modulo(R.id.nav_programacion, R.string.menu_programacion, R.drawable.ic_menu_programacion),
            Modulo(R.id.nav_luminarias, R.string.menu_luminarias, R.drawable.ic_menu_luminarias).takeIf { u.permisos().luminarias },
            Modulo(R.id.nav_medidor, R.string.home_quick_action_medidor, R.drawable.ic_menu_medidor),
            Modulo(R.id.nav_inventario, R.string.menu_inventario, R.drawable.ic_menu_inventario)
        )),
        Grupo("horas", R.string.mas_horas, listOf(
            Modulo(R.id.nav_planillas, R.string.menu_planillas, R.drawable.ic_menu_planillas),
            Modulo(R.id.nav_reportes, R.string.menu_reportes, R.drawable.ic_menu_reportes)
        )),
        Grupo("personal", R.string.mas_personal, listOf(Modulo(R.id.nav_personal, R.string.menu_personal, R.drawable.ic_accounts))).takeIf { Rol.esJefatura(u?.rol) },
        Grupo("region", R.string.mas_region, listOfNotNull(
            Modulo(R.id.nav_centro, R.string.menu_centro, R.drawable.ic_settings).takeIf { Rol.de(u?.rol) == NombreRol.ADMINISTRADOR },
            Modulo(R.id.nav_tablero, R.string.menu_tablero, R.drawable.ic_menu_tablero),
            Modulo(R.id.nav_zonas, R.string.menu_zonas, R.drawable.map_24px),
            Modulo(R.id.nav_bitacora, R.string.menu_bitacora, R.drawable.ic_report_clock),
            Modulo(R.id.nav_admin, R.string.menu_admin, R.drawable.ic_menu_admin)
        )).takeIf { Rol.esJefatura(u?.rol) },
        Grupo("aplicacion", R.string.mas_aplicacion, listOf(
            Modulo(R.id.nav_guia, R.string.menu_guia, R.drawable.ic_menu_guia),
            Modulo(R.id.nav_settings, R.string.menu_settings, R.drawable.ic_settings),
            Modulo(R.id.nav_help, R.string.menu_help, R.drawable.ic_menu_help),
            Modulo(R.id.nav_privacy, R.string.menu_privacy, R.drawable.ic_menu_policy)
        ))
    )
    private var pintados: List<List<Int>> = emptyList()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentMasBinding.bind(view)
        b.tarjetaPerfil.setOnClickListener { abrir(R.id.nav_account) }
        pintados = emptyList()
        pintarGrupos(b, null)

        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RoomRepository.getInstance(app).observarUsuario(uid).collect { usuario ->
                    if (usuario != null) pintarPerfil(b, usuario)
                    pintarGrupos(b, usuario)
                }
            }
        }
    }

    private fun pintarPerfil(b: FragmentMasBinding, usuario: UserEntity) {
        b.textoNombre.text = listOfNotNull(usuario.nombre, usuario.apellidosCompletos)
            .joinToString(" ").trim().ifBlank { getString(R.string.profile_default_name) }
        b.textoDatos.text = listOfNotNull(
            Rol.de(usuario.rol).texto,
            usuario.agencia,
            usuario.placaVehiculo
        ).filter { it.isNotBlank() }.joinToString(" · ")
        Glide.with(this)
            .load(usuario.fotoUrl)
            .placeholder(R.drawable.ic_perfil_cabecera)
            .error(R.drawable.ic_perfil_cabecera)
            .into(b.fotoPerfil)
    }

    private fun pintarGrupos(b: FragmentMasBinding, usuario: UserEntity?) {
        val lista = grupos(usuario)
        val estos = lista.map { g -> g.modulos.map { it.destino } }
        if (pintados == estos) return
        pintados = estos
        b.grupos.removeAllViews()
        val guardado = requireContext().getSharedPreferences("menu_mas", Context.MODE_PRIVATE)
        lista.forEach { g ->
            b.grupos.grupo(getString(g.titulo), g.modulos.joinToString(", ") { getString(it.titulo) }, guardado.getBoolean(g.id, g.id != "aplicacion"), { guardado.edit().putBoolean(g.id, it).apply() }) {
                val rejilla = GridLayout(requireContext()).apply { columnCount = resources.getInteger(R.integer.columnas_mas) }
                val margen = (6 * resources.displayMetrics.density).toInt()
                addView(rejilla, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(-margen, 0, -margen, 0) })
                g.modulos.forEach { m -> pintarModulo(rejilla, m, margen) }
                // Con un solo módulo en el último renglón, el espacio que sobra no lo estira.
                repeat((rejilla.columnCount - g.modulos.size % rejilla.columnCount) % rejilla.columnCount) {
                    rejilla.addView(View(requireContext()), GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0; height = 1; setMargins(margen, margen, margen, margen) })
                }
            }
        }
    }

    private fun pintarModulo(rejilla: GridLayout, modulo: Modulo, margen: Int) {
        val item = ItemMasModuloBinding.inflate(layoutInflater, rejilla, true)
        item.iconoModulo.setImageResource(modulo.icono)
        item.textoModulo.setText(modulo.titulo)
        item.root.setOnClickListener { abrir(modulo.destino) }
        item.root.updateLayoutParams<GridLayout.LayoutParams> {
            width = 0
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            setMargins(margen, margen, margen, margen)
        }
    }

    private fun abrir(destino: Int) {
        (activity as? ActivityMain)?.abrirSeccion(destino) ?: findNavController().navigate(destino)
    }
}
