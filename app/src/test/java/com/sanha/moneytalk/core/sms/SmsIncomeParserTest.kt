package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SmsIncomeParserTest {

    @Test
    fun noticesAreExcludedBeforeIncomeParsing() {
        val samples = listOf(
            "[Web발신]\n스마일카드 취소\n홍*길\n26,800원 일시불\n12/16 14:29\n온라인몰\n누적100,000원" to 26_800,
            "[Web발신]\n[삼성카드]취소\n10/29거래 2건\n가맹점\n-2,219,800원\n6개월" to 2_219_800,
            "[Web발신]\n복리후생관[취소]20230107/롯데 리조트/1박/1실/215000원" to 215_000
        )

        for ((body, _) in samples) {
            assertEquals(0, SmsIncomeParser.extractIncomeAmount(body))
            assertEquals(SmsType.SKIP, SmsIncomeFilter().classify(body).first)
        }
    }

    @Test
    fun `KB 숫자 단독 입금은 금액과 출처를 추출한다`() {
        val body = "[Web발신]\n[KB]07/14 13:08\n123456**789\nNICE(티켓결제)\n입금\n150,000\n잔액1,144,990"

        assertEquals(150_000, SmsIncomeParser.extractIncomeAmount(body))
        assertEquals("입금", SmsIncomeParser.extractIncomeType(body))
        assertEquals("NICE(티켓결제)", SmsIncomeParser.extractIncomeSource(body))
    }

    @Test
    fun `카카오뱅크 입금 알림은 금액이 아니라 송금인을 출처로 파싱한다`() {
        val body = "입금 100,000원\n하상현 → 입출금통장(9103)\n잔액 4,514,631원"

        val source = SmsIncomeParser.extractIncomeSource(body)

        assertEquals("하상현", source)
    }

    @Test
    fun `카카오뱅크 입금 알림은 금액 유형 출처 시간을 모두 파싱한다`() {
        val timestamp = timestamp(2026, 5, 22, 9, 35)
        val body = "입금 100,000원\n하상현 → 입출금통장(9103)\n잔액 4,514,631원"

        assertEquals(100000, SmsIncomeParser.extractIncomeAmount(body))
        assertEquals("입금", SmsIncomeParser.extractIncomeType(body))
        assertEquals("하상현", SmsIncomeParser.extractIncomeSource(body))
        assertEquals("2026-05-22 09:35", SmsIncomeParser.extractDateTime(body, timestamp))
    }

    @Test
    fun `한 줄 카카오뱅크 입금 알림도 송금인을 출처로 파싱한다`() {
        val body = "입금 100,000원 하상현 → 입출금통장(9103) 잔액 4,514,631원"

        val source = SmsIncomeParser.extractIncomeSource(body)

        assertEquals("하상현", source)
    }

    @Test
    fun `입금 뒤 금액은 송금인으로 사용하지 않는다`() {
        val body = "카카오톡 입금 50,000원 출금계좌 카카오뱅크"

        val source = SmsIncomeParser.extractIncomeSource(body)

        assertEquals("", source)
    }

    @Test
    fun `금액과 앱명은 저장된 수입 출처 보정 대상이다`() {
        assertTrue(SmsIncomeParser.isInvalidIncomeSource("100"))
        assertTrue(SmsIncomeParser.isInvalidIncomeSource("카카오톡"))
        assertTrue(SmsIncomeParser.isInvalidIncomeSource("50,000원"))
        assertFalse(SmsIncomeParser.isInvalidIncomeSource("하상현"))
    }

    private fun timestamp(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): Long {
        return Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
