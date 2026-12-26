package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.IncomeEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DepositIngestionTest {
    private val time = 1_798_000_000_000L
    private val receipt = "[카카오뱅크]\n12/21 12:34\n입금 500,000원\n가상회사 → 입출금통장(1234)\n잔액 870,000원"
    private val sms = deposit("15993333", "[Web발신]\n$receipt")
    private val app = deposit("app:com.kakaobank.channel", receipt, time + 2_000L)

    @After
    fun clearLinks() = DeletedSmsTracker.clear()

    @Test
    fun oneDepositInEitherOrderRemainsOneAfterRetriesAndPreservesEdits() = runBlocking {
        for ((first, second) in listOf(sms to app, app to sms)) {
            DeletedSmsTracker.clear()
            val dao = RecordingIncomeDao()
            val id = requireNotNull(dao.insertIngested(first))
            val original = dao.rows.getValue(id).copy(memo = "보존", category = "직접 지정")
            dao.rows[id] = original
            assertNull(dao.insertIngested(second))
            assertEquals(listOf(original), dao.rows.values.toList())
            assertEquals(setOf(second.smsId), DeletedSmsTracker.linkedSources(requireNotNull(first.smsId)))
            assertNull(dao.insertIngested(first))
            assertNull(dao.insertIngested(second))
            assertEquals(1, dao.rows.size)
            DeletedSmsTracker.markDeleted(requireNotNull(first.smsId))
            dao.rows.clear()
            assertTrue(DeletedSmsTracker.isDeleted(requireNotNull(second.smsId)))
            assertNull(dao.insertIngested(second))
            assertTrue(dao.rows.isEmpty())
        }
    }

    @Test
    fun amountAndTimeAreInsufficientAndDifferentReceiptsRemainSeparate() = runBlocking {
        val alternatives = listOf(
            deposit("app:com.kakaobank.channel", receipt.replace("870,000", "980,000")),
            deposit("app:com.kakaobank.channel", receipt.replace("가상회사", "별도회사")),
            deposit("app:com.kakaobank.channel", receipt.replace("1234", "7890")),
            deposit("app:com.kbstar.kbbank", receipt.replace("카카오뱅크", "국민은행")),
            deposit("app:com.kakaobank.channel", receipt, time + 61_000L),
            deposit("app:com.kakaobank.channel", "[카카오뱅크] 입금 500,000원"),
            deposit("15993333", receipt, time + 30_000L),
            app.copy(smsId = null)
        )
        for (other in alternatives) {
            val dao = RecordingIncomeDao()
            dao.insertIngested(sms)
            dao.insertIngested(other)
            assertEquals(other.toString(), 2, dao.rows.size)
            assertTrue(DeletedSmsTracker.linkedSources(requireNotNull(sms.smsId)).isEmpty())
        }
    }

    @Test
    fun rejectedReceiptsNeverReserveTheIdentityOfAValidDeposit() = runBlocking {
        val dao = RecordingIncomeDao()
        assertNull(dao.insertIngested(app.copy(type = "환불")))
        assertNull(dao.insertIngested(app.copy(originalSms = "입금 취소 500,000원")))
        assertEquals(1L, dao.insertIngested(app))
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun receiptClockAndCalendarDateAloneCannotLinkDifferentDeposits() = runBlocking {
        val common = "[카카오뱅크] 12-21 12:34\n입금 500,000원\n가상회사\n잔액 870,000원"
        val first = deposit("15993333", common).copy(source = "가상회사")
        val second = deposit("app:com.kakaobank.channel", common.replace("잔액", "잔액:")).copy(source = "가상회사")
        val later = deposit("app:com.kakaobank.channel", receipt, time + 180_000L).copy(dateTime = time)
        val samples = listOf(first to second, sms to later, sms to app.copy(smsId = "unverified"))
        for ((left, right) in samples) {
            val dao = RecordingIncomeDao()
            dao.insertIngested(left)
            dao.insertIngested(right)
            assertEquals(right.smsId, 2, dao.rows.size)
        }
    }

    @Test
    fun twoIndependentDepositsCanEachHaveTheirOwnAppNotification() = runBlocking {
        val dao = RecordingIncomeDao()
        val anotherSms = deposit("15993333", receipt, time + 20_000L)
        val anotherApp = deposit("app:com.kakaobank.channel", receipt, time + 21_000L)
        listOf(sms, app, anotherApp, anotherSms).forEach { dao.insertIngested(it) }
        assertEquals(2, dao.rows.size)
        DeletedSmsTracker.markDeleted(requireNotNull(app.smsId))
        assertTrue(DeletedSmsTracker.isDeleted(requireNotNull(sms.smsId)))
        assertFalse(DeletedSmsTracker.isDeleted(requireNotNull(anotherSms.smsId)))
        assertEquals(setOf(anotherApp.smsId), DeletedSmsTracker.linkedSources(requireNotNull(anotherSms.smsId)))
    }

    @Test
    fun sameAccountSourceAndBalanceSurviveFormattingDifferences() = runBlocking {
        val dao = RecordingIncomeDao()
        val differentlyFormatted = deposit(
            "app:com.kakaobank.channel",
            "카카오뱅크\n입금 500,000원\n가상회사 → 입출금통장(1234)\n잔액: 870000원",
            time + 1_000L
        )
        assertEquals("가상회사", differentlyFormatted.source)
        dao.insertIngested(sms)
        dao.insertIngested(differentlyFormatted)
        assertEquals(1, dao.rows.size)
    }

    private fun deposit(address: String, text: String, at: Long = time): IncomeEntity = IncomeEntity(
        smsId = SmsInput.key(address, text, at), senderAddress = address, originalSms = text,
        amount = SmsIncomeParser.extractIncomeAmount(text), type = SmsIncomeParser.extractIncomeType(text),
        source = SmsIncomeParser.extractIncomeSource(text), dateTime = at, description = "입금", isRecurring = false
    )
}
