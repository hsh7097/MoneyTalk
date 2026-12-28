package com.sanha.moneytalk.feature.spendingalert

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class SpendingAlertLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val numbers = NumberFormat.getIntegerInstance(Locale.KOREA)

    private fun period(day: Int, time: String): AlertPeriod {
        val local = LocalDateTime.parse("2026-12-${day}T$time")
        return AlertPeriod.at(local.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 1)
    }

    private fun payment(id: Long, time: String, store: String, group: String, amount: Int, count: Int, sum: Long) =
        SpendingAlert(
            id, store, group, amount, SpendingBasis.CATEGORY, group, period(29, time),
            SpendingTally(count, sum), SpendingTally(0, 0)
        )

    private val payments = listOf(
        payment(5, "18:42", "배달의민족", "배달", 24_500, 7, 154_300),
        payment(4, "18:19", "쿠팡", "온라인쇼핑", 32_900, 9, 231_500),
        payment(3, "17:50", "동네 커피", "카페/간식", 4_500, 12, 63_700),
        payment(2, "17:28", "동네 서점", "문화/여가", 16_200, 3, 48_400),
        payment(1, "17:02", "동네 베이커리", "카페/간식", 3_800, 11, 59_200)
    )

    private fun View.label(id: Int) = findViewById<TextView>(id).text.toString()
    private fun amount(value: Number) = context.getString(R.string.spending_alert_amount, numbers.format(value))

    @Test fun bundleKeepsIndividualPaymentsAndTheirOwnMonthlyHistory() = instrumentation.runOnMainSync {
        val screen = SpendingAlertView(context, SpendingMetrics.BOTH)
        val art = SpendingArtwork.load(context, WalletScene.WALLET, animated = false)
        val opened = mutableListOf<SpendingAlert?>()
        screen.bind(SpendingNotice(payments, fromLock = true), art, preview = false, close = {}) { opened += it }
        assertEquals(context.getString(R.string.spending_alert_locked_count, "5"), screen.label(R.id.tv_spending_bundle_title))
        assertEquals(amount(81_900), screen.label(R.id.tv_spending_bundle_amount))
        val list = screen.findViewById<LinearLayout>(R.id.ll_spending_grouped)
        assertEquals(5, list.childCount)
        payments.forEachIndexed { index, entry ->
            val row = list.getChildAt(index)
            assertEquals(index == 0, row.findViewById<View>(R.id.tv_payment_date).isVisible)
            assertEquals(entry.store, row.label(R.id.tv_payment_merchant))
            assertEquals(amount(entry.amount), row.label(R.id.tv_payment_amount))
            val history = row.findViewById<TextView>(R.id.btn_payment_history)
            val tally = context.getString(
                R.string.spending_alert_tally, entry.current.count.toString(),
                context.getString(R.string.spending_alert_cumulative, amount(entry.current.amount))
            )
            assertTrue(entry.group in history.text)
            assertTrue(tally in history.text)
            assertTrue(history.performClick())
        }
        assertTrue(screen.findViewById<View>(R.id.btn_spending_secondary).performClick())
        assertEquals(payments + listOf(null), opened)
    }

    @Test fun dateHeadersFollowLocalMidnightAndSingleRebindRestoresMonthlySummary() = instrumentation.runOnMainSync {
        val times = listOf("08:42", "07:19", "21:50", "21:28")
        val entries = times.mapIndexed { index, time ->
            val period = period(if (index < 2) 30 else 29, time)
            payments[index].copy(period = period, paidAt = period.through)
        }
        val screen = SpendingAlertView(context, SpendingMetrics.BOTH)
        val art = SpendingArtwork.load(context, WalletScene.WALLET, animated = false)
        screen.bind(SpendingNotice(entries), art, preview = false, close = {}, open = {})
        val list = screen.findViewById<LinearLayout>(R.id.ll_spending_grouped)
        assertEquals(4, list.childCount)
        assertEquals(amount(78_100), screen.label(R.id.tv_spending_bundle_amount))
        times.forEachIndexed { index, time ->
            val row = list.getChildAt(index)
            val date = row.findViewById<TextView>(R.id.tv_payment_date)
            assertEquals(index == 0 || index == 2, date.isVisible)
            if (date.isVisible) assertTrue((if (index == 0) "30" else "29") in date.text)
            assertEquals(time, row.label(R.id.tv_payment_time))
        }

        val cafe = entries[2]
        val opened = mutableListOf<SpendingAlert?>()
        screen.bind(SpendingNotice(listOf(cafe)), art, preview = false, close = {}) { opened += it }
        assertFalse(list.isVisible)
        assertEquals(context.getString(R.string.spending_alert_payment_at, cafe.store), screen.label(R.id.tv_spending_store))
        assertEquals(amount(4_500), screen.label(R.id.tv_spending_amount))
        assertTrue("12" in screen.label(R.id.tv_spending_count))
        assertTrue(amount(63_700) in screen.label(R.id.tv_spending_total))
        assertTrue("29" in screen.label(R.id.tv_spending_period))
        assertTrue(screen.findViewById<View>(R.id.btn_spending_history).performClick())
        assertEquals(listOf(cafe), opened)
    }
}
