package com.Arasoftsolutions.tecniapp_ice.ui.common

import android.view.View
import android.widget.EditText
import androidx.fragment.app.Fragment
import com.Arasoftsolutions.tecniapp_ice.databinding.DialogCampoBinding

/** Campo de texto con márgenes y estilo de la app, listo para `setView` de un diálogo. */
fun Fragment.campoDeDialogo(etiqueta: String, tipo: Int, valor: String = ""): Pair<View, EditText> {
    val binding = DialogCampoBinding.inflate(layoutInflater)
    binding.tilCampo.hint = etiqueta
    binding.etCampo.inputType = tipo
    binding.etCampo.setText(valor)
    binding.etCampo.setSelection(valor.length)
    return binding.root to binding.etCampo
}
