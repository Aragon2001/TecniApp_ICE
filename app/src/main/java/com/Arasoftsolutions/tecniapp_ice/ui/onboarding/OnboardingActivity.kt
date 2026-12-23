package com.Arasoftsolutions.tecniapp_ice.ui.onboarding

import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.widget.ViewPager2
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.LoginActivity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ActivityOnboardingBinding
import com.Arasoftsolutions.tecniapp_ice.preferences.DataStoreManager
import com.google.android.material.tabs.TabLayoutMediator
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch
import kotlin.math.abs

class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private val dataStore by lazy { DataStoreManager.getInstance(applicationContext) }
    private val returnToCaller by lazy { intent.getBooleanExtra(EXTRA_RETURN_TO_CALLER, false) }
    private var finishingFlow = false

    private val pages by lazy {
        listOf(
            OnboardingPage(
                illustrationRes = R.drawable.ic_menu_home,
                titleRes = R.string.onboarding_title_welcome,
                descriptionRes = R.string.onboarding_desc_welcome,
                accentColorRes = R.color.ice_blue
            ),
            OnboardingPage(
                illustrationRes = R.drawable.ic_menu_localizacion,
                titleRes = R.string.onboarding_title_location,
                descriptionRes = R.string.onboarding_desc_location,
                accentColorRes = R.color.success_green
            ),
            OnboardingPage(
                illustrationRes = R.drawable.ic_menu_medidor,
                titleRes = R.string.onboarding_title_field_ops,
                descriptionRes = R.string.onboarding_desc_field_ops,
                accentColorRes = R.color.chip_asignada
            ),
            OnboardingPage(
                illustrationRes = R.drawable.ic_menu_averias,
                titleRes = R.string.onboarding_title_incidents,
                descriptionRes = R.string.onboarding_desc_incidents,
                accentColorRes = R.color.danger_red
            ),
            OnboardingPage(
                illustrationRes = R.drawable.ic_menu_programacion,
                titleRes = R.string.onboarding_title_planning,
                descriptionRes = R.string.onboarding_desc_planning,
                accentColorRes = R.color.primary_dark
            )
        )
    }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            super.onPageSelected(position)
            updateButtonState(position)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupViewPager()
        setupButtons()
        updateButtonState(binding.viewPager.currentItem)
    }

    override fun onDestroy() {
        binding.viewPager.unregisterOnPageChangeCallback(pageChangeCallback)
        super.onDestroy()
    }

    private fun setupViewPager() {
        val adapter = OnboardingAdapter(pages)
        binding.viewPager.adapter = adapter
        binding.viewPager.setPageTransformer(ScalePageTransformer())
        binding.viewPager.registerOnPageChangeCallback(pageChangeCallback)

        TabLayoutMediator(binding.tabLayout, binding.viewPager) { tab, _ ->
            tab.text = " "
        }.attach()
    }

    private fun setupButtons() {
        binding.buttonSkip.text = getString(R.string.onboarding_action_skip)
        binding.buttonSkip.setOnClickListener { finishOnboarding() }

        binding.buttonNext.setOnClickListener {
            val nextIndex = binding.viewPager.currentItem + 1
            if (nextIndex < pages.size) {
                binding.viewPager.currentItem = nextIndex
            } else {
                finishOnboarding()
            }
        }
    }

    private fun updateButtonState(position: Int) {
        val isLastPage = position == pages.lastIndex
        binding.buttonNext.text = if (isLastPage) {
            getString(R.string.onboarding_action_start)
        } else {
            getString(R.string.onboarding_action_next)
        }
        binding.buttonSkip.isVisible = !isLastPage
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

    // ── Transformer: escala suave al deslizar páginas ─────────────────────────

    private class ScalePageTransformer : ViewPager2.PageTransformer {
        override fun transformPage(page: View, position: Float) {
            val absPos = abs(position).coerceAtMost(1f)
            val scale = 1f - absPos * 0.08f
            page.scaleX = scale
            page.scaleY = scale
            page.alpha = 1f - absPos * 0.4f
        }
    }

    companion object {
        const val EXTRA_RETURN_TO_CALLER = "extra_return_to_caller"
    }
}
