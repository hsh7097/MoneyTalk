package com.sanha.moneytalk.core.firebase

import com.sanha.moneytalk.core.util.BuildVariantPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayAiConsentTest {
    @Test
    fun freshAndUndecidedPlayInstallationsSeeLunaBeforeAnyConsentIsGranted() {
        assertTrue(PlayAiConsent.shouldOfferLuna("release", hasChoice = false))
        assertFalse(PlayAiConsent.enabledFor("release", granted = false))
        // 기존 동의와 명시적인 Gemini 선택·철회에는 모두 같은 키가 존재한다.
        assertFalse(PlayAiConsent.shouldOfferLuna("release", hasChoice = true))
        for (build in listOf("personal", "debug", "preview")) {
            assertFalse(PlayAiConsent.shouldOfferLuna(build, hasChoice = false))
        }
    }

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
