package com.sanha.moneytalk.core.firebase

import com.sanha.moneytalk.core.util.BuildVariantPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayAiConsentTest {
    @Test
    fun releaseRequiresConsentAndRetainsProductionMonetization() {
        assertFalse(PlayAiConsent.enabledFor("release", false))
        assertTrue(PlayAiConsent.enabledFor("release", true))
        assertTrue(BuildVariantPolicy.shouldUseProductionAdUnits("release", false))
    }

    @Test
    fun personalAndDebugDoNotShareThePlayChoice() {
        for (consent in listOf(false, true)) {
            assertTrue(PlayAiConsent.enabledFor("personal", consent))
            assertFalse(PlayAiConsent.enabledFor("debug", consent))
            assertFalse(PlayAiConsent.enabledFor("preview", consent))
        }
    }
}
