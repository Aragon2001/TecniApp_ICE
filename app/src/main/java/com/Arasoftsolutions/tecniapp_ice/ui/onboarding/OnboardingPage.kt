package com.Arasoftsolutions.tecniapp_ice.ui.onboarding

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.Arasoftsolutions.tecniapp_ice.R

data class OnboardingPage(
    @param:DrawableRes val illustrationRes: Int,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    @param:ColorRes val accentColorRes: Int = R.color.ice_blue
)
