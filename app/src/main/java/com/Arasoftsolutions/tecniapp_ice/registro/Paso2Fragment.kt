package com.Arasoftsolutions.tecniapp_ice.registro

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.content.Context
import android.os.CountDownTimer
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.RegistroActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import android.os.Bundle

// hereda de BaseRegistroFragment
class Paso2Fragment : BaseRegistroFragment() {

    private lateinit var viewModel: RegistroViewModel
    private val functions by lazy { FirebaseFunctions.getInstance() }
    private val prefs by lazy {
        requireContext().getSharedPreferences("registro_prefs", Context.MODE_PRIVATE)
    }

    private var _progressBar: ProgressBar? = null
    private var _etVerificationCodeEmail: TextInputEditText? = null
    private var _btnVerifyCode: MaterialButton? = null
    private var _tvResendEmail: TextView? = null
    private var _resendEmailCountDown: TextView? = null
    private var _tvVerificationError: TextView? = null

    private val progressBar get() = requireNotNull(_progressBar)
    private val etVerificationCodeEmail get() = requireNotNull(_etVerificationCodeEmail)
    private val btnVerifyCode get() = requireNotNull(_btnVerifyCode)
    private val tvResendEmail get() = requireNotNull(_tvResendEmail)
    private val resendEmailCountDown get() = requireNotNull(_resendEmailCountDown)
    private val tvVerificationError get() = requireNotNull(_tvVerificationError)

    private var resendEmailAttempts = 0
    private val maxResendAttempts = 3
    private var cooldownTimer: CountDownTimer? = null
    private val resendCooldownMillis = 60_000L

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.fragment_paso_2, container, false)

        setNavigationListeners(view)

        viewModel = ViewModelProvider(requireActivity())[RegistroViewModel::class.java]

        _progressBar = view.findViewById(R.id.progressBar)
        _etVerificationCodeEmail = view.findViewById(R.id.etVerificationCodeEmail)
        _btnVerifyCode = view.findViewById(R.id.btnVerifyCode)
        _tvResendEmail = view.findViewById(R.id.tvResendEmail)
        _resendEmailCountDown = view.findViewById(R.id.resendEmailCountDown)
        _tvVerificationError = view.findViewById(R.id.tvVerificationError)

        btnVerifyCode.setOnClickListener {
            val emailCode = etVerificationCodeEmail.text?.toString()?.trim().orEmpty()
            if (TextUtils.isEmpty(emailCode)) {
                showToast("Por favor, ingresa el código de verificación.")
                tvVerificationError.visibility = View.GONE
            } else {
                verifyCode(emailCode)
            }
        }

        tvResendEmail.setOnClickListener { resendEmailVerificationCode() }

        return view
    }

    // animar barra al 50% al entrar
    override fun onResume() {
        super.onResume()
        _progressBar?.let { animateProgress(it, 50) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        cooldownTimer?.cancel()
        _btnVerifyCode?.setOnClickListener(null)
        _tvResendEmail?.setOnClickListener(null)
        _progressBar = null
        _etVerificationCodeEmail = null
        _btnVerifyCode = null
        _tvResendEmail = null
        _resendEmailCountDown = null
        _tvVerificationError = null
    }

    private fun setNavigationListeners(view: android.view.View) {
        view.findViewById<ImageView>(R.id.backArrow).setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
    }

    private fun verifyCode(emailCode: String) {
        val email = getEmailOrShowError() ?: return

        setVerifying(true)
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            try {
                functions.getHttpsCallable("registrarCuenta")
                    .call(mapOf("email" to email, "codigo" to emailCode, "comprobar" to true)).await()
                if (!isFragmentAlive()) return@launch
                // Con el correo ya comprobado se sabe si sus datos son de otra cuenta.
                val datos = consultarRegistro(email, emailCode, telefono = viewModel.getTelefono().orEmpty())
                if (!isFragmentAlive()) return@launch
                val repetido = when {
                    datos.correoOcupado -> "Ese correo ya tiene cuenta. Inicia sesión o recupera tu contraseña."
                    datos.telefonoOcupado -> "Ese teléfono ya está registrado con otra cuenta. Vuelve y corrígelo."
                    else -> null
                }
                if (repetido != null) {
                    tvVerificationError.text = repetido
                    tvVerificationError.visibility = View.VISIBLE
                    return@launch
                }
                viewModel.codigo = emailCode
                tvVerificationError.visibility = View.GONE
                (activity as? RegistroActivity)?.goToNextStep(2)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Paso2Fragment", "Código no aceptado", e)
                if (!isFragmentAlive()) return@launch
                tvVerificationError.text = mensajeDeRegistro(e, "No se pudo comprobar el código. Revisa tu conexión e inténtalo de nuevo.")
                tvVerificationError.visibility = View.VISIBLE
            } finally {
                if (isFragmentAlive()) setVerifying(false)
            }
        }
    }

    private fun setVerifying(verifying: Boolean) {
        if (!isFragmentAlive()) return
        btnVerifyCode.isEnabled = !verifying
        if (verifying) {
            showLoading(getString(R.string.registro_loading_verificando_codigo))
        } else {
            hideLoading()
        }
    }

    private fun resendEmailVerificationCode() {
        if (resendEmailAttempts >= maxResendAttempts) {
            showToast("Has alcanzado el límite de reenvíos.")
            return
        }

        val email = getEmailOrShowError() ?: return

        resendEmailAttempts++
        val remainingAttempts = maxResendAttempts - resendEmailAttempts
        resendEmailCountDown.text = "Te quedan $remainingAttempts reenvíos"
        resendEmailCountDown.visibility = View.VISIBLE

        startResendCooldown()

        showLoading(getString(R.string.registro_loading_reenviando_codigo))
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            try {
                functions
                    .getHttpsCallable("sendVerificationCode")
                    .call(email)
                    .await()
                if (!isFragmentAlive()) return@launch
                Toast.makeText(requireContext(), "Reenviamos un código a $email", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                Log.e("Paso2Fragment", "Error reenviando código", e)
                if (!isFragmentAlive()) return@launch
                Toast.makeText(requireContext(), mensajeDeCodigo(e), Toast.LENGTH_LONG).show()
            } finally {
                hideLoading()
            }
        }
    }

    private fun startResendCooldown() {
        tvResendEmail.isEnabled = false
        cooldownTimer?.cancel()
        cooldownTimer = object : CountDownTimer(resendCooldownMillis, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                if (!isFragmentAlive()) return
                val s = (millisUntilFinished / 1000).toInt()
                resendEmailCountDown.text = "Puedes reenviar en ${s}s"
            }
            override fun onFinish() {
                if (!isFragmentAlive()) return
                resendEmailCountDown.text = ""
                resendEmailCountDown.visibility = View.GONE
                tvResendEmail.isEnabled = resendEmailAttempts < maxResendAttempts
            }
        }.start()
    }

    private fun showToast(msg: String) {
        if (!isFragmentAlive()) return
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
    }

    private fun getEmailOrShowError(): String? {
        val fromViewModel = viewModel.getEmail()?.trim().orEmpty()
        val email = if (fromViewModel.isNotBlank()) {
            fromViewModel
        } else {
            prefs.getString("registro_email", "")?.trim().orEmpty()
        }

        return if (email.isNotBlank()) {
            if (fromViewModel.isBlank()) viewModel.setEmail(email)
            email
        } else {
            showToast("El correo electrónico no está disponible.")
            null
        }
    }
}