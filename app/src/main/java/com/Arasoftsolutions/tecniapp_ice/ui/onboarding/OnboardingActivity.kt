package com.Arasoftsolutions.tecniapp_ice.ui.onboarding

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.LoginActivity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityOnboardingBinding
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemOnboardingPageBinding
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private val dataStore by lazy { DataStoreManager.getInstance(applicationContext) }
    private val returnToCaller by lazy { intent.getBooleanExtra(EXTRA_RETURN_TO_CALLER, false) }
    private var finishingFlow = false

    private val paginas = listOf(
        R.string.onboarding_titulo_1 to R.string.onboarding_texto_1,
        R.string.onboarding_titulo_2 to R.string.onboarding_texto_2,
        R.string.onboarding_titulo_3 to R.string.onboarding_texto_3,
        R.string.onboarding_titulo_4 to R.string.onboarding_texto_4
    )

    private val alCambiarPagina = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            binding.paisaje.posicion = position + positionOffset
            binding.avance.progress = ((position + positionOffset + 1f) / paginas.size * AVANCE_MAX).toInt()
        }

        override fun onPageSelected(position: Int) {
            val ultima = position == paginas.lastIndex
            binding.buttonNext.setText(if (ultima) R.string.onboarding_action_start else R.string.onboarding_action_next)
            // Invisible y no "gone": el botón principal no debe moverse bajo el dedo.
            binding.buttonSkip.visibility = if (ultima) View.INVISIBLE else View.VISIBLE
            binding.paisaje.lanzarDestello()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        window.statusBarColor = Color.TRANSPARENT
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.panel) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }

        binding.viewPager.adapter = Paginas()
        // El paisaje también se desliza con el dedo.
        binding.paisaje.setOnTouchListener(ArrastreAlPager())
        binding.viewPager.registerOnPageChangeCallback(alCambiarPagina)
        binding.buttonSkip.setOnClickListener { finishOnboarding() }
        binding.buttonNext.setOnClickListener {
            val siguiente = binding.viewPager.currentItem + 1
            if (siguiente < paginas.size) binding.viewPager.currentItem = siguiente else finishOnboarding()
        }
    }

    override fun onDestroy() {
        binding.viewPager.unregisterOnPageChangeCallback(alCambiarPagina)
        super.onDestroy()
    }

    private inner class ArrastreAlPager : View.OnTouchListener {
        private var x = 0f

        @SuppressLint("ClickableViewAccessibility") // el texto y los botones ofrecen el mismo avance
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val pager = binding.viewPager
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.x; pager.beginFakeDrag() }
                MotionEvent.ACTION_MOVE -> { if (pager.isFakeDragging) pager.fakeDragBy(e.x - x); x = e.x }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pager.endFakeDrag()
            }
            return true
        }
    }

    private inner class Paginas : RecyclerView.Adapter<Paginas.Pagina>() {
        inner class Pagina(val vista: ItemOnboardingPageBinding) : RecyclerView.ViewHolder(vista.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Pagina(ItemOnboardingPageBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Pagina, position: Int) {
            val (titulo, texto) = paginas[position]
            holder.vista.textTitle.setText(titulo)
            holder.vista.textDescription.setText(texto)
        }

        override fun getItemCount() = paginas.size
    }

    private fun finishOnboarding() {
        if (finishingFlow) return
        finishingFlow = true
        binding.buttonNext.isEnabled = false
        binding.buttonSkip.isEnabled = false

        lifecycleScope.launch(ErrorReporter.handler) {
            dataStore.setOnboardingCompleted(true)

            if (returnToCaller) {
                finish()
            } else {
                navigateToEntryPoint()
            }
        }
    }

    private fun navigateToEntryPoint() {
        val nextIntent = if (FirebaseAuth.getInstance().currentUser == null) {
            Intent(this, LoginActivity::class.java)
        } else {
            Intent(this, ActivityMain::class.java)
        }
        startActivity(nextIntent)
        finish()
    }

    companion object {
        private const val AVANCE_MAX = 1_000
        const val EXTRA_RETURN_TO_CALLER = "extra_return_to_caller"
    }
}
