package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RecurringPeriodGestureTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val list get() = compose.onNodeWithTag("fixed-period-list")
    private val handle get() = compose.onNodeWithTag("fixed-period-handle")

    private fun open() {
        val today = LocalDate.of(2026, 12, 16)
        val payments = (1L..46L).map { id ->
            val name = if (id in 11L..13L) "삼성화$id" else "정기 결제 $id"
            RecurringPayment(id, name, "예시 카드", "보험", today, 10_000L + id, PaymentStatus.PAID)
        }
        val period = RecurringExpensePeriod(today.withDayOfMonth(1), today.withDayOfMonth(31), payments)
        val forecast = RecurringExpenseForecast(today, today.plusDays(30), emptyList(), period)
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) { RecurringExpenseForecastCard(forecast, {}) }
        }
        compose.onNode(hasText(context.getString(R.string.home_remaining_fixed)) and hasClickAction())
            .assertIsDisplayed()
            .performClick()
        compose.waitUntil { list.isDisplayed() }
        handle.assertIsDisplayed()
    }

    @Test
    fun smallFirstMoveAfterScrollStillGoesToTheListInBothDirections() {
        open()
        list.performScrollToIndex(19)
        compose.mainClock.autoAdvance = false
        try {
            for (sign in listOf(-1f, 1f)) {
                val dy = list.fetchSemanticsNode().size.height * 0.1f * sign
                list.performTouchInput {
                    down(center)
                    repeat(8) { moveBy(Offset(0f, -dy / 8), delayMillis = 16) }
                    moveBy(Offset.Zero, delayMillis = 170)
                    up()
                }
                compose.mainClock.advanceTimeBy(160)
                val node = list.fetchSemanticsNode()
                val start = node.config[SemanticsProperties.VerticalScrollAxisRange].value()
                val top = node.positionInWindow.y
                // 첫 이동이 터치 슬롭보다 작아야 창이 목록의 입력을 먼저 받는 회귀를 검출한다.
                list.performTouchInput {
                    down(center)
                    moveBy(Offset(0f, dy / 100), delayMillis = 8)
                    repeat(8) { moveBy(Offset(0f, dy * 0.99f / 8), delayMillis = 16) }
                }
                compose.mainClock.advanceTimeBy(32)
                val moved = list.fetchSemanticsNode()
                assertEquals(top, moved.positionInWindow.y, 1f)
                assertTrue((start - moved.config[SemanticsProperties.VerticalScrollAxisRange].value()) * sign > 0)
                list.performTouchInput { cancel() }
                compose.mainClock.advanceTimeBy(500)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun insuranceStaysExpandedWhenRowsAreRecycledAndFiltersChange() {
        open()
        val collapse = compose.onNodeWithText(context.getString(R.string.fixed_group_hide))
        list.performScrollToIndex(12)
        compose.onNodeWithText(context.getString(R.string.fixed_group_show)).performClick()
        collapse.assertIsDisplayed()
        list.performScrollToIndex(34)
        collapse.assertDoesNotExist()
        list.performScrollToIndex(12)
        collapse.assertIsDisplayed()
        list.performScrollToIndex(0)
        val paid = context.getString(R.string.home_fixed_count, context.getString(R.string.home_fixed_paid), 46)
        compose.onNodeWithText(paid).performClick()
        list.performScrollToIndex(12)
        collapse.assertIsDisplayed()
        collapse.performClick()
        compose.onNodeWithText(context.getString(R.string.fixed_group_show)).assertIsDisplayed()
    }

    @Test
    fun onlyTheHandleDismissesOnDrag() {
        open()
        val distance = list.fetchSemanticsNode().size.height * 0.45f
        list.performTouchInput { swipe(center, center + Offset(0f, distance)) }
        list.assertIsDisplayed()
        handle.performTouchInput { swipe(center, center + Offset(0f, distance)) }
        list.assertDoesNotExist()
    }
}
