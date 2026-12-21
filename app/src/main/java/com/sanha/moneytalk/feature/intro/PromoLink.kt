package com.sanha.moneytalk.feature.intro

import java.net.URI

/** 홍보 링크의 고정된 코드만 분석에 사용한다. 원본 주소와 임의의 쿼리는 전달하지 않는다. */
internal data class PromoLink(val source: String, val via: String) {
    companion object {
        private val sources = setOf(
            "moneytalk_web", "dreamboat", "cozit", "moduapp", "syde",
            "sidedock", "findupapp", "mangomarket", "ddalkkakrank", "blind",
            "kakaochannel", "kakao", "instagram", "threads", "naver",
            "blog", "youtube", "qr", "share", "qa"
        )

        fun parse(value: String?): PromoLink? {
            if (value == null || value.length > 2048) return null
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            if (uri.scheme != "https" || uri.rawAuthority != "cheokcheok.sanhasan.chatgpt.site" ||
                uri.rawPath != "/open"
            ) return null

            val params = uri.rawQuery.orEmpty().split('&')
            fun first(key: String) = params.firstOrNull { it.startsWith("$key=") }?.substringAfter('=')
            val code = (first("src")?.ifBlank { null } ?: first("utm_source"))?.trim()?.lowercase()
            return PromoLink(
                source = code?.takeIf { it in sources } ?: "moneytalk_web",
                via = if (first("via") == "qr") "qr" else "open"
            )
        }
    }
}
