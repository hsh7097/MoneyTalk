package com.sanha.moneytalk.feature.intro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromoLinkTest {
    private val base = "https://cheokcheok.sanhasan.chatgpt.site/open"

    @Test fun appAndQrIdentifyTheSource() {
        assertEquals(PromoLink("blind", "qr"), PromoLink.parse("$base?src=blind&via=qr"))
        assertEquals(PromoLink("kakaochannel", "open"), PromoLink.parse("$base?utm_source=KakaoChannel"))
        assertEquals(PromoLink("syde", "open"), PromoLink.parse("$base?src=syde&src=blind"))
    }

    @Test fun onlyAllowlistedValuesReachAnalytics() {
        val default = PromoLink("moneytalk_web", "open")
        assertEquals(default, PromoLink.parse(base))
        assertEquals(default, PromoLink.parse("$base?src=user%40example.com&via=personal&url=example.org"))
        assertEquals(default, PromoLink.parse("$base?src=blind%26via%3Dqr"))
    }

    @Test fun otherHostsAndPathsDoNotCount() {
        listOf(
            null, "", "bad uri", "https://other.test/open", "$base/other",
            base.replace("/open", "/%6fpen"), base.replace("https:", "http:"),
            base.replace("/open", ".example.org/open"), base.replace("://", "://user@"),
            base.replace("/open", ":443/open"), base + "?src=" + "x".repeat(2048)
        ).forEach { assertNull(PromoLink.parse(it)) }
    }
}
