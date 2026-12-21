package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsParserKeywordPriorityTest {

    @Test
    fun smartPrefixDoesNotTurnSpecialtyMerchantsIntoGroceryStores() {
        val expected = mapOf(
            "스마트약국" to "의료/건강",
            "스마트주유소" to "자동차",
            "스마트세탁소" to "생활",
            "스마트 약국" to "의료/건강",
            "스마트" to "미분류"
        )
        assertEquals(expected, expected.keys.associateWith { SmsParser.inferCategory(it, "") })
        assertEquals("의료/건강", SmsParser.inferCategory("", "스마트약국 12,300원 승인"))
        assertEquals("자동차", SmsParser.inferCategory("스마트주유소", "마트 할인 안내"))
    }

    @Test
    fun groceryKeywordsStillMatchBothStoresAndBody() {
        for (name in listOf("이마트24", "이마트", "동네마트", "롯데마트", "스마트동네마트")) {
            assertEquals(name, "식비", SmsParser.inferCategory(name, ""))
            assertEquals(name, "식비", SmsParser.inferCategory("", "$name 12,300원"))
        }
    }

    @Test
    fun separatesCoupangServicesFromShopping() {
        assertEquals("온라인쇼핑", SmsParser.inferCategory("쿠팡(주)", "결제"))
        assertEquals("온라인쇼핑", SmsParser.inferCategory("COUPANG", ""))
        assertEquals("배달", SmsParser.inferCategory("쿠팡  이츠-용산", ""))
        assertEquals("배달", SmsParser.inferCategory("Coupang Eats", ""))
        assertEquals("구독", SmsParser.inferCategory("쿠팡플레이", ""))
        assertEquals("구독", SmsParser.inferCategory("쿠팡 와우 멤버십", ""))
        assertEquals("구독", SmsParser.inferCategory("COUPANG PLAY", ""))
    }

    @Test
    fun specificKeywordsWinWithoutChangingOrdinaryMatches() {
        assertEquals("반려동물", SmsParser.inferCategory("늘봄동물병원", ""))
        assertEquals("의료/건강", SmsParser.inferCategory("늘봄병원", ""))
        assertEquals("자녀/육아", SmsParser.inferCategory("꿈 키즈 카페", ""))
        assertEquals("카페/간식", SmsParser.inferCategory("꿈 카페", ""))
        assertEquals("구독", SmsParser.inferCategory("OPENAI *CHATGPT", ""))
        assertEquals("운동", SmsParser.inferCategory("동네PT", ""))
    }

    @Test
    fun merchantBeatsUnrelatedPaymentAndMarketingText() {
        assertEquals("보험", SmsParser.inferCategory("메리츠화재", "자동결제 승인"))
        assertEquals("온라인쇼핑", SmsParser.inferCategory("쿠팡", "배달 할인 혜택"))
        assertEquals("의료/건강", SmsParser.inferCategory("동네약국", "GS25 적립 안내"))
    }

    @Test
    fun fallbackUsesBodyWithoutTreatingReservationAsMedicine() {
        assertEquals("배달", SmsParser.inferCategory("미상", "쿠팡 이츠 8,000원 결제"))
        assertEquals("구독", SmsParser.inferCategory("", "쿠팡 플레이 결제"))
        assertEquals("미분류", SmsParser.inferCategory("가맹점", "예약 완료 및 약관 안내"))
    }
}
