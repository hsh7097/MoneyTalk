package com.sanha.moneytalk.feature.home.recurring

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RecurringPeriodInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val today = LocalDate.of(2026, 12, 16)
    private val check = RecurringPayment(1, "한빛 통신", "국민카드", "통신", today.minusDays(5), 32_000, PaymentStatus.CHECK)
    private val due = RecurringPayment(2, "영화 구독", "카카오뱅크", "문화", today.plusDays(4), 13_000, PaymentStatus.EXPECTED)
    private val paid = RecurringPayment(3, "청솔 보험", "국민카드", "보험", today.minusDays(9), 105_000, PaymentStatus.PAID)
    private val period = RecurringExpensePeriod(today.minusDays(21), today.plusDays(8), listOf(check, due, paid))
    private val future = RecurringExpenseForecastItem(
        3, "다음 주기 보험", "국민카드", "보험", today.plusDays(22), 105_000, paid.date, 3
    )
    private val forecast = RecurringExpenseForecast(today, today.plusDays(30), listOf(future), period)
    private val list get() = compose.onNodeWithTag("fixed-period-list")

    private fun amount(value: Long) = context.getString(
        R.string.home_recurring_amount, NumberFormat.getNumberInstance().format(value)
    )

    private fun show(text: String) {
        list.performScrollToNode(hasText(text))
        compose.onNode(hasAnyAncestor(hasTestTag("fixed-period-list")) and hasText(text)).assertIsDisplayed()
    }

    private fun selectTab(id: Int, count: Int) {
        val title = context.getString(R.string.home_fixed_count, context.getString(id), count)
        show(title)
        compose.onNodeWithText(title).performClick().assertIsSelected()
    }

    private fun captureFixture() {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            File(requireNotNull(context.getExternalFilesDir(null)), "fixed-period-fixture.png")
                .outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            image.recycle()
        }
    }

    @Test
    fun periodHasSeparateTotalsAndOnlyUsesRealTransactionIds() {
        val clicked = mutableListOf<Long>()
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                Column {
                    RecurringPeriodDetails(forecast, onClose = {}, onTransactionClick = { clicked.add(it) })
                }
            }
        }
        val label = context.getString(
            R.string.home_fixed_period, context.getString(R.string.home_recurring_date, 11, 25),
            context.getString(R.string.home_recurring_date, 12, 24)
        )
        val header = compose.onNodeWithText(label).assertIsDisplayed()
        assertTrue(header.getUnclippedBoundsInRoot().bottom <= list.getUnclippedBoundsInRoot().top)
        if (InstrumentationRegistry.getArguments().getString("captureFixture") == "true") captureFixture()
        show(context.getString(R.string.home_fixed_unconfirmed, 1))
        show(context.getString(R.string.home_fixed_status_check, context.getString(R.string.home_recurring_date, 12, 11)))
        selectTab(R.string.home_fixed_paid, 1)
        show(paid.storeName)
        compose.onNodeWithText(check.storeName).assertDoesNotExist()
        compose.onNodeWithText(paid.storeName).performClick()
        selectTab(R.string.home_fixed_remaining, 1)
        show(due.storeName)
        compose.onNodeWithText(paid.storeName).assertDoesNotExist()
        compose.onNodeWithText(check.storeName).assertDoesNotExist()
        compose.onNodeWithText(due.storeName).performClick()
        selectTab(R.string.home_fixed_all, 2)
        compose.onNodeWithText(future.storeName).assertDoesNotExist()
        val next = context.getString(R.string.home_fixed_show_next, 1)
        show(next)
        compose.onNodeWithText(next).performClick()
        show(future.storeName)
        compose.runOnIdle { assertEquals(listOf(3L, 2L), clicked) }
    }

    @Test
    fun oneUpcomingPaymentOpensPeriodWithoutMixingNextCycleIntoTheTotal() {
        var clicked: Long? = null
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                RecurringExpenseForecastCard(forecast, onTransactionClick = { clicked = it })
            }
        }
        compose.onNodeWithText(context.getString(R.string.home_remaining_fixed)).assertIsDisplayed().performClick()
        compose.onNode(hasText(context.getString(R.string.home_fixed_title)) and hasAnyAncestor(isDialog()))
            .assertIsDisplayed()
        list.assertIsDisplayed()
        selectTab(R.string.home_fixed_remaining, 1)
        compose.onNodeWithText(check.storeName).assertDoesNotExist()
        selectTab(R.string.home_fixed_all, 2)
        show(check.storeName)
        compose.onNodeWithText(check.storeName).performClick()
        compose.runOnIdle { assertEquals(check.sourceExpenseId, clicked) }
        compose.onNodeWithTag("fixed-period-list").assertDoesNotExist()
    }

    @Test
    fun summaryIncludesPaidAndEstimatedBillsAndDetailKeepsVariableLabel() {
        val bill = due.copy(storeName = "예시 관리비", category = "주거", isVariableAmount = true)
        val variable = RecurringExpenseForecastItem(
            bill.sourceExpenseId, bill.storeName, bill.cardName, bill.category, bill.date, bill.amount,
            bill.date.minusMonths(1), 3, isVariableAmount = bill.isVariableAmount
        )
        val model = forecast.copy(
            items = listOf(variable, future),
            period = period.copy(payments = listOf(bill, paid))
        )
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) { RecurringExpenseForecastCard(model, {}) }
        }
        compose.onNodeWithText(amount(118_000)).assertIsDisplayed()
        compose.onNodeWithText(amount(105_000)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_expected_total, amount(13_000))).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_recurring_variable_evidence, 3)).assertIsDisplayed()
        compose.onNodeWithText(bill.storeName).assertIsDisplayed()
        compose.onNodeWithText(future.storeName).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.home_remaining_fixed)).performClick()
        selectTab(R.string.home_fixed_remaining, 1)
        show(context.getString(R.string.home_fixed_variable_estimate))
        val inDetails = hasAnyAncestor(hasTestTag("fixed-period-list"))
        compose.onNode(inDetails and hasText(variable.storeName)).assertIsDisplayed()
        compose.onNode(inDetails and hasText(future.storeName)).assertDoesNotExist()
    }

    @Test
    fun homeShowsThreeNearestDatesButCountsEveryRemainingPaymentAndOpensAllFour() {
        val first = due.copy(sourceExpenseId = 4, storeName = "오늘 결제", date = today, amount = 8_900)
        val third = due.copy(sourceExpenseId = 5, storeName = "음악 구독", date = due.date.plusDays(1), amount = 6_500)
        val last = due.copy(sourceExpenseId = 6, storeName = "마지막 날", date = period.endInclusive, amount = 54_000)
        val model = forecast.copy(period = period.copy(payments = listOf(check, first, due, third, last, paid)))
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) { RecurringExpenseForecastCard(model, {}, Modifier.width(328.dp)) }
        }
        compose.onNodeWithText(amount(187_400)).assertIsDisplayed()
        compose.onNodeWithText(amount(105_000)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_expected_total, amount(82_400))).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_fixed_preview_count, 4, 3)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_fixed_unconfirmed, 1)).assertIsDisplayed()
        fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val rows = listOf(first, due, third).map { payment ->
            val date = context.getString(
                R.string.home_recurring_expected_date, context.getString(R.string.home_recurring_date, 12, payment.date.dayOfMonth)
            )
            val name = bounds(payment.storeName)
            val dateBounds = bounds(date)
            val value = bounds(amount(payment.amount))
            assertTrue(name.bottom <= dateBounds.top)
            assertTrue(dateBounds.right < value.left && dateBounds.top == value.top)
            name
        }
        assertTrue(rows.zipWithNext().all { (a, b) -> a.bottom < b.top })
        listOf(check, paid, last).forEach { compose.onNodeWithText(it.storeName).assertDoesNotExist() }
        compose.onNodeWithText(future.storeName).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.home_recurring_show_all)).assertIsDisplayed().performClick()
        selectTab(R.string.home_fixed_remaining, 4)
        show(last.storeName)
    }

    @Test
    fun shortPreviewUsesOnlyAvailableRowsAndHidesTheSectionWhenNoneRemain() {
        val second = due.copy(sourceExpenseId = 4, storeName = "기간 말", date = period.endInclusive)
        val state = mutableStateOf(forecast.copy(period = period.copy(payments = listOf(due, second))))
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) { RecurringExpenseForecastCard(state.value, {}) }
        }
        compose.onNodeWithText(due.storeName).assertIsDisplayed()
        compose.onNodeWithText(second.storeName).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_fixed_upcoming)).assertIsDisplayed()
        compose.onNodeWithText(future.storeName).assertDoesNotExist()
        compose.runOnIdle { state.value = forecast.copy(period = period.copy(payments = listOf(check))) }
        compose.onNodeWithText(context.getString(R.string.home_fixed_unconfirmed, 1)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_fixed_upcoming)).assertDoesNotExist()
        compose.runOnIdle { state.value = forecast.copy(period = period.copy(payments = emptyList())) }
        compose.onNodeWithText(context.getString(R.string.home_fixed_all)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_fixed_upcoming)).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(items = emptyList()) }
        compose.onNodeWithText(context.getString(R.string.home_fixed_all)).assertDoesNotExist()
    }

    @Test
    fun sameLengthPaymentBarsAndAutoMatchExplainTheActualTransaction() {
        val matched = paid.copy(matchedFrom = "청솔 보험_")
        val comparison = RecurringPaidComparison(
            PaidWindow(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 15), 120_000),
            PaidWindow(period.start, today, paid.amount)
        )
        val summary = period.copy(payments = listOf(due, matched), comparison = comparison)
        var opened: Long? = null
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                Column {
                    RecurringPeriodDetails(
                        forecast.copy(period = summary), onClose = {}, onTransactionClick = { opened = it },
                        canCompare = true
                    )
                }
            }
        }
        show(context.getString(R.string.home_fixed_compare))
        show(context.getString(R.string.home_fixed_compare_less, context.getString(R.string.home_recurring_amount, "15,000")))
        show(context.getString(R.string.home_fixed_matched, "청솔 보험_"))
        compose.onNodeWithText(matched.storeName).performClick()
        compose.runOnIdle { assertEquals(paid.sourceExpenseId, opened) }
        selectTab(R.string.home_fixed_remaining, 1)
        compose.onNodeWithText(context.getString(R.string.home_fixed_compare)).assertDoesNotExist()
    }

    @Test
    fun unconfirmedBillShowsRecordedAmountsWithoutClaimingLowerPayments() {
        val summary = period.copy(
            comparison = RecurringPaidComparison(
                PaidWindow(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 15), paid.amount + check.amount),
                PaidWindow(period.start, today, paid.amount)
            )
        )
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                Column {
                    RecurringPeriodDetails(
                        forecast.copy(period = summary), onClose = {}, onTransactionClick = {}, canCompare = true
                    )
                }
            }
        }
        show(context.getString(R.string.home_fixed_compare))
        show(context.getString(R.string.home_fixed_compare_unconfirmed))
        val missing = context.getString(R.string.home_recurring_amount, "32,000")
        compose.onNodeWithText(context.getString(R.string.home_fixed_compare_less, missing)).assertDoesNotExist()
        show(context.getString(R.string.home_fixed_unconfirmed, 1))
        selectTab(R.string.home_fixed_remaining, 1)
        show(due.storeName)
        compose.onNodeWithText(check.storeName).assertDoesNotExist()
    }

    @Test
    fun incompleteHistoryDoesNotClaimSavingsAndPastDueIsNotRemaining() {
        val summary = period.copy(
            payments = listOf(check),
            comparison = RecurringPaidComparison(
                PaidWindow(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 15), 120_000),
                PaidWindow(period.start, today, 0)
            )
        )
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) {
                Column {
                    RecurringPeriodDetails(forecast.copy(period = summary), onClose = {}, onTransactionClick = {})
                }
            }
        }
        show(context.getString(R.string.home_fixed_compare_unavailable))
        compose.onNodeWithText(context.getString(R.string.home_fixed_compare)).assertDoesNotExist()
        show(check.storeName)
        selectTab(R.string.home_fixed_remaining, 0)
        show(context.getString(R.string.home_fixed_empty_remaining))
        compose.onNodeWithText(check.storeName).assertDoesNotExist()
    }

    @Test
    fun paidOnlyCanOpenDetailsAndReadTheEmptyRemainingViewInLargeText() {
        val paidOnly = forecast.copy(items = emptyList(), period = period.copy(payments = listOf(paid)))
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    RecurringExpenseForecastCard(paidOnly, {}, Modifier.width(320.dp))
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.home_fixed_upcoming)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.home_remaining_fixed)).performClick()
        selectTab(R.string.home_fixed_remaining, 0)
        show(context.getString(R.string.home_fixed_empty_remaining))
        compose.onNodeWithText(context.getString(R.string.common_close)).performClick()
        compose.onNodeWithTag("fixed-period-list").assertDoesNotExist()
    }
}
