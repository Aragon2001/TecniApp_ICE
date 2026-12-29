package com.Arasoftsolutions.tecniapp_ice.User

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.apellidosCompletos
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentUserBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.session.Permisos
import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.session.esperaAprobacion
import com.Arasoftsolutions.tecniapp_ice.session.lugar
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.jefatura.MiSolicitud
import com.bumptech.glide.Glide
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Perfil propio. Mismas partes y textos que `Perfil.tsx` en la web. */
class UserFragment : Fragment() {

    private var _binding: FragmentUserBinding? = null
    private val binding get() = _binding!!
    private val viewModel: UserViewModel by viewModels { UserViewModel.Factory(RoomRepository.getInstance(requireContext().applicationContext)) }
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val storageRef by lazy { FirebaseStorage.getInstance("gs://tecniapp-ice.firebasestorage.app").reference.child("profilePictures") }
    private var currentUser: UserEntity? = null

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { FotoSheet.nueva(it).show(childFragmentManager, "foto") }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentUserBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnChangePhoto.setOnClickListener { pickImageLauncher.launch("image/*") }
        binding.btnSaveChanges.setOnClickListener { guardar() }
        binding.switchChangePassword.setOnCheckedChangeListener { _, si -> mostrarClave(si) }
        mostrarClave(binding.switchChangePassword.isChecked)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.loading.collect { binding.progressLoading.isVisible = it; binding.contentGroup.isVisible = !it } }
                launch { viewModel.user.collect { u -> u?.let(::pintar) } }
                launch { combine(viewModel.user, viewModel.solicitud, viewModel.subregions) { u, s, l -> Triple(u, s, l) }.collect { (u, s, l) ->
                    if (u == null) return@collect
                    val clave = Rol.claveSubregion(u.lugar().subregion)
                    pintarLugar(u, s, l.firstOrNull { Rol.claveSubregion(it.id) == clave || Rol.claveSubregion(it.nombre) == clave }?.nombre ?: u.lugar().subregion.orEmpty())
                } }
                launch { viewModel.error.collect { e -> if (!e.isNullOrBlank()) { avisar(e); viewModel.clearError() } } }
            }
        }
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) avisar(getString(R.string.profile_error_user_not_found)) else viewModel.loadUser(uid)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun pintar(user: UserEntity) {
        // Lo que se esté escribiendo no se pisa cuando llega un cambio del servidor.
        if (currentUser?.uid != user.uid) binding.etPhoneNumber.setText(user.telefono.orEmpty())
        currentUser = user
        val vacio = getString(R.string.profile_summary_placeholder)
        binding.textDisplayName.text = listOfNotNull(user.nombre, user.apellidosCompletos).joinToString(" ").trim().ifBlank { getString(R.string.profile_default_name) }
        binding.textEmail.text = user.email ?: vacio
        binding.textUserId.text = getString(R.string.profile_user_id_format, user.cedula?.trim().orEmpty().ifEmpty { vacio })
        Glide.with(this).load(user.fotoUrl).placeholder(R.drawable.default_profile_picture).error(R.drawable.default_profile_picture).into(binding.imageProfile)
    }

    /** Región, agencia y camión. Los cambia la jefatura: aquí se consultan y se solicitan. */
    private fun pintarLugar(u: UserEntity, s: MiSolicitud?, subregion: String) {
        val jefatura = Rol.esJefatura(u.rol)
        binding.cajaLugar.removeAllViews()
        binding.cajaLugar.tarjeta("Mi lugar de trabajo") {
            if (u.esperaAprobacion) aviso(Permisos.POR_CONFIRMAR, tono = TonoAviso.INFO)
            else if (s?.estado == "PENDIENTE") aviso("Solicitaste pasar a ${s.queda.texto}.", "Falta que tu jefatura lo apruebe.", TonoAviso.INFO)
            else if (s?.estado == "RECHAZADA" && System.currentTimeMillis() - s.en < SEMANA_MS) aviso("No se aprobó tu cambio.", s.nota)
            pares(listOf("Región" to ReglasZona.region(u.lugar().region), "Subregión" to subregion, "Agencia" to u.agencia, "Vehículo" to u.placaVehiculo.orEmpty().ifBlank { "Sin vehículo" }))
            boton(if (jefatura) "Cambiar" else if (s?.estado == "PENDIENTE") "Corregir la solicitud" else "Solicitar un cambio") {
                if (childFragmentManager.findFragmentByTag("lugar") == null) CambioLugarSheet().show(childFragmentManager, "lugar")
            }
        }
    }

    private fun guardar() {
        val user = currentUser ?: return avisar(getString(R.string.profile_error_user_not_found))
        val clave = if (binding.switchChangePassword.isChecked) binding.etPassword.text?.toString().orEmpty() else null
        val telefono = binding.etPhoneNumber.text?.toString()?.trim().orEmpty()
        binding.tilPhone.error = if (telefono.isNotEmpty() && telefono.count(Char::isDigit) < 8) "Debe tener 8 dígitos." else null
        binding.tilPassword.error = when {
            clave == null -> null
            clave.isEmpty() -> getString(R.string.profile_password_required)
            clave.length < MINIMO -> getString(R.string.profile_password_too_short)
            else -> null
        }
        binding.tilConfirmPassword.error = if (clave != null && binding.tilPassword.error == null && clave != binding.etConfirmPassword.text?.toString()) getString(R.string.profile_password_mismatch) else null
        if (listOf(binding.tilPhone, binding.tilPassword, binding.tilConfirmPassword).any { it.error != null }) return
        ocupado(true)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            try {
                // La contraseña primero: si se rechaza, los datos siguen en pantalla para reintentar.
                if (clave != null) auth.currentUser?.updatePassword(clave)?.await()
                subir(user.uid, mapOf("telefono" to telefono.filter(Char::isDigit).ifEmpty { null }))
                viewModel.guardarLocal(user.copy(telefono = telefono.ifEmpty { null }))
                binding.switchChangePassword.isChecked = false
                avisar(getString(R.string.profile_save_success))
            } catch (e: CancellationException) {
                throw e
            } catch (_: FirebaseAuthRecentLoginRequiredException) {
                avisar(getString(R.string.perfil_reingresar))
            } catch (e: Exception) {
                avisar(getString(R.string.profile_save_error, e.localizedMessage?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()))
            } finally {
                if (_binding != null) ocupado(false)
            }
        }
    }

    /** Solo el teléfono y la foto son de la persona; lo demás lo lleva la jefatura. */
    private suspend fun subir(uid: String, campos: Map<String, Any?>) {
        FirebaseDatabase.getInstance("https://tecniapp-ice-user.firebaseio.com").getReference("usuarios/$uid").updateChildren(campos).awaitRtdb()
    }

    /** Recibe de [FotoSheet] la foto ya encuadrada. */
    fun subirFoto(foto: ByteArray) {
        val user = currentUser ?: run {
            Toast.makeText(requireContext(), R.string.profile_error_user_not_found, Toast.LENGTH_LONG).show()
            return
        }
        setPhotoUploading(true)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            try {
                val photoRef = storageRef.child("${user.uid}.jpg")
                photoRef.putBytes(foto).await()
                val downloadUrl = photoRef.downloadUrl.await()
                val updatedUser = user.copy(fotoUrl = downloadUrl.toString())
                subir(user.uid, mapOf("fotoUrl" to updatedUser.fotoUrl))
                viewModel.guardarLocal(updatedUser)
                currentUser = updatedUser
                Glide.with(this@UserFragment)
                    .load(downloadUrl)
                    .placeholder(R.drawable.default_profile_picture)
                    .error(R.drawable.default_profile_picture)
                    .into(binding.imageProfile)
                Toast.makeText(requireContext(), R.string.profile_photo_updated, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorDetail = e.localizedMessage?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
                Toast.makeText(
                    requireContext(),
                    getString(R.string.profile_photo_update_error, errorDetail),
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                if (_binding != null) setPhotoUploading(false)
            }
        }
    }

    private fun mostrarClave(si: Boolean) {
        binding.passwordGroup.isVisible = si
        if (si) return
        binding.etPassword.text?.clear()
        binding.etConfirmPassword.text?.clear()
        binding.tilPassword.error = null
        binding.tilConfirmPassword.error = null
    }

    private fun ocupado(si: Boolean) {
        binding.progressSaving.isVisible = si
        listOf(binding.btnSaveChanges, binding.btnChangePhoto, binding.switchChangePassword, binding.tilPhone).forEach { it.isEnabled = !si }
    }

    private fun setPhotoUploading(si: Boolean) {
        binding.progressPhoto.isVisible = si
        binding.btnChangePhoto.isEnabled = !si && !binding.progressSaving.isVisible
    }

    private fun avisar(t: String) { context?.let { Toast.makeText(it, t, Toast.LENGTH_LONG).show() } }

    private companion object {
        const val MINIMO = 8
        const val SEMANA_MS = 7 * 86_400_000L
    }
}
