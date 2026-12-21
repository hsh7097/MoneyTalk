package com.sanha.moneytalk.core.util

import com.sanha.moneytalk.BuildConfig
import com.sanha.moneytalk.core.ad.BannerAdVisibilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PersonalBuildPolicyTest {
    @Test
    fun personalInstallNeverEnablesAds() {
        assertEquals("personal", BuildConfig.BUILD_TYPE)
        assertFalse(BuildConfig.DEBUG)
        assertFalse(BuildVariantPolicy.isMonetizationTestOverride)
        assertFalse(BuildVariantPolicy.isMonetizationEnabled)
        assertFalse(BuildVariantPolicy.shouldUseProductionAdUnits)
        assertFalse(BannerAdVisibilityPolicy.canShowBanner(rewardAdEnabled = true, appEntryCount = 100))
    }
}
