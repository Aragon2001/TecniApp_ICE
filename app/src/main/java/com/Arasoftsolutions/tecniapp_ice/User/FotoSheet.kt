package com.Arasoftsolutions.tecniapp_ice.User

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFotoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.bumptech.glide.Glide
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Encuadrar la foto de perfil antes de subirla. */
class FotoSheet : HojaPlanilla(R.layout.sheet_foto) {

    private var b: SheetFotoBinding? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFotoBinding.bind(view).also { this.b = it }
        b.zoom.addOnChangeListener { _, valor, delUsuario ->
            if (delUsuario) b.encuadre.encuadre?.let { it.acercar(valor); b.encuadre.cambio() }
        }
        b.encuadre.alCambiar = { b.encuadre.encuadre?.let { b.zoom.value = it.zoom } }
        b.btnGirar.setOnClickListener { b.encuadre.encuadre?.girar(); b.encuadre.cambio() }
        b.btnGuardar.setOnClickListener {
            val foto = b.encuadre.recortar(LADO)
            val bytes = ByteArrayOutputStream().use { foto.compress(Bitmap.CompressFormat.JPEG, 85, it); it.toByteArray() }
            (parentFragment as? UserFragment)?.subirFoto(bytes)
            dismiss()
        }
        val uri = Uri.parse(requireArguments().getString("uri"))
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val foto = try {
                withContext(Dispatchers.IO) {
                    Glide.with(app).asBitmap().load(uri).disallowHardwareConfig().override(MAXIMO).centerInside().submit().get()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(app, R.string.profile_photo_unreadable, Toast.LENGTH_LONG).show()
                dismissAllowingStateLoss()
                return@launch
            }
            val encuadre = Encuadre(foto.width, foto.height)
            savedInstanceState?.getFloatArray("encuadre")?.let { (z, x, y, g) -> encuadre.restaurar(z, x, y, g.toInt()) }
            b.encuadre.mostrar(foto, encuadre)
            b.cargando.isVisible = false
            listOf(b.zoom, b.btnGirar, b.btnGuardar).forEach { it.isEnabled = true }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        b?.encuadre?.encuadre?.let { outState.putFloatArray("encuadre", floatArrayOf(it.zoom, it.x, it.y, it.giro.toFloat())) }
    }

    override fun onDestroyView() {
        b = null
        super.onDestroyView()
    }

    companion object {
        /** Se muestra en un círculo pequeño: subir la foto original gastaba megas en cada teléfono. */
        private const val LADO = 512
        private const val MAXIMO = 1600

        fun nueva(uri: Uri) = FotoSheet().apply { arguments = bundleOf("uri" to uri.toString()) }
    }
}
