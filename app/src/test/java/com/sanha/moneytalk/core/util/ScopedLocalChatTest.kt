package com.sanha.moneytalk.core.util

import com.sanha.moneytalk.core.database.dao.LedgerSearchTerm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ScopedLocalChatTest {
    private val date = LocalDate.of(2026, 12, 14)

    @Test
    fun explicitMonthAndIssuerAreBothPreserved() {
        val question = "11월 국민카드 지출 내역 5건 보여줘"
        val query = requireNotNull(LocalChatQueryRouter.tryRoute(question, date)).queries.single()
        assertEquals(QueryType.EXPENSE_LIST, query.type)
        assertEquals("국민카드", query.cardName)
        assertEquals("2026-11-01", query.startDate)
        assertEquals("2026-11-30", query.endDate)
        assertEquals(5, query.limit)
        assertEquals(0, ChatCreditPolicy.estimate(question).cost)
    }

    @Test
    fun monthNumberIsNotAnEntryLimit() {
        val route = LocalChatQueryRouter.tryRoute("11월 총 지출 얼마야?", date)
        val query = requireNotNull(route).queries.single()
        assertEquals("2026-11-01", query.startDate)
        assertEquals("2026-11-30", query.endDate)
        assertNull(query.limit)
        assertEquals(QueryType.TOTAL_EXPENSE, query.type)
        val previous = LocalChatQueryRouter.tryRoute("12월 총 지출 얼마야?", date.withMonth(1))
        assertEquals("2025-12-01", previous?.queries?.single()?.startDate)
    }

    @Test
    fun currentCustomPeriodIsNotReplacedByCalendarMonth() {
        val query = LocalChatQueryRouter.tryRoute("이번 달 카카오뱅크 지출 얼마야?", date)?.queries?.single()
        assertEquals("카카오뱅크", query?.cardName)
        assertNull(query?.startDate)
        assertEquals(QueryType.TOTAL_EXPENSE, query?.type)
        val list = LocalChatQueryRouter.tryRoute("이번 달 국민카드 지출 내역 보여줘", date)?.queries?.single()
        assertEquals(QueryType.EXPENSE_LIST, list?.type)
        assertEquals("국민카드", list?.cardName)
        assertEquals(10, list?.limit)
    }

    @Test
    fun unsupportedScopesNeverReturnUnfilteredTotals() {
        for (message in listOf(
            "11월 1일 지출 얼마야?", "11월부터 12월까지 지출", "13월 총 지출 얼마야?",
            "국민은행 카카오뱅크 지출 얼마야?", "국민은행 입금 내역 보여줘", "이번 달 국민카드 이마트 지출 얼마야?",
            "11월 이마트 지출 얼마야?", "지난달 환불 얼마야?", "이번 달 푸른서점 환불 얼마야?",
            "오늘 환불 얼마야?", "11월 카카오뱅크 환불 5000원 이상 알려줘", "카페와 식비 합계"
        )) {
            val route = LocalChatQueryRouter.tryRoute(message, date)
            assertEquals(message, LocalChatQueryType.CLARIFY_SCOPE, route?.type)
            assertTrue(route?.queries.isNullOrEmpty())
        }
        assertNull(LocalChatQueryRouter.tryRoute("이번 달 국민카드 지출 삭제해줘", date))
    }

    @Test
    fun refundsStayFreeAndRespectCalendarMonthAndIssuer() {
        val local = LocalChatQueryRouter.tryRoute("이번 달 환불 얼마야?", date)
        assertEquals(LocalChatQueryType.REFUNDS, local?.type)
        assertEquals(RefundScope(null, null), local?.refundScope)
        assertEquals(0, ChatCreditPolicy.estimate("이번 달 환불 얼마야?").cost)
        val kb = LocalChatQueryRouter.tryRoute("11월 KB국민은행 출금취소 내역 보여줘", date)
        assertEquals(RefundScope("국민은행", java.time.YearMonth.of(2026, 11)), kb?.refundScope)
        val kakao = LocalChatQueryRouter.tryRoute("카카오뱅크 연결 대기 환불 몇 건이야?", date)
        assertEquals(RefundScope("카카오뱅크", null), kakao?.refundScope)
        assertNull(LocalChatQueryRouter.tryRoute("이 환불 삭제해줘", date))
    }

    @Test
    fun topStoresAndWeekdaysStayLocal() {
        val ranked = LocalChatQueryRouter.tryRoute("이번 달 가장 많이 쓴 가게 Top 5 보여줘", date)
        assertEquals("storeName", ranked?.queries?.single()?.groupBy)
        assertEquals(5, ranked?.queries?.single()?.topN)
        val weekday = LocalChatQueryRouter.tryRoute("요일별 지출 패턴 보여줘", date)
        assertEquals("dayOfWeek", weekday?.queries?.single()?.groupBy)
    }

    @Test
    fun searchNormalizesAmountsWithoutMatchingBalancesAndSeparatesBanks() {
        for (text in listOf("19,800원", "19800", "₩ 19,800")) assertEquals(19800, LedgerSearchTerm.parse(text).amount)
        assertNull(LedgerSearchTerm.parse("19,80원").amount)
        assertNull(LedgerSearchTerm.parse("쿠폰 19800").amount)
        val bank = LedgerSearchTerm.parse("국민은행")
        assertTrue(bank.matchesIssuer("KB", "16449999"))
        assertFalse(bank.matchesIssuer("KB국민카드", "15881688"))
        assertFalse(bank.matchesIssuer("카카오뱅크", "15993333"))
        assertTrue(LedgerSearchTerm.parse("국민카드").matchesIssuer("KB국민체크", ""))
    }
}
