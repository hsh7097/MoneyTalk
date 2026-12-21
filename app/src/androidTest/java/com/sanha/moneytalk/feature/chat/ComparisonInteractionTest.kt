package com.sanha.moneytalk.feature.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import com.sanha.moneytalk.feature.chat.analysis.AnalysisContent
import com.sanha.moneytalk.feature.chat.analysis.AnalysisState
import com.sanha.moneytalk.feature.chat.analysis.SpendingAnalysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ComparisonInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val payment = ExpenseEntity(
        amount = 54_000, category = "쇼핑", storeName = "운동화", cardName = "카카오뱅크",
        dateTime = 800L, smsId = "shoe", originalSms = ""
    )
    private val refund = IncomeEntity(
        id = 6, type = "환불", amount = 48_000, dateTime = 900L, isRecurring = false,
        description = "운동화 환불", refundExpenseSmsId = "shoe"
    )
    private val current = 500L..999L
    private val previous = 0L..499L
    private val root get() = compose.onNodeWithTag("spending-analysis")

    @Test
    fun switchingBasisLeavesLedgerUntouchedAndShowsEqualPayments() {
        val original = SpendingAnalysis.build(
            listOf(payment, payment.copy(dateTime = 1L, smsId = "before")),
            listOf(refund), RefundLedger(listOf(RefundRecord(refund, payment))), current, previous
        )
        val showRefunds = mutableStateOf(true)
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) {
                val data = if (showRefunds.value) original else original.paymentsOnly()
                AnalysisContent(
                    AnalysisState(current = current, previous = previous, analysis = data), true, {}, {},
                    onIncludeRefunds = { showRefunds.value = it }
                )
            }
        }
        val control = compose.onNodeWithTag("analysis-refunds")
        control.assertIsOn()
        val reduction = context.getString(R.string.analysis_refund_down, context.getString(R.string.review_money, 48_000))
        compose.onNodeWithText(reduction, substring = true).assertIsDisplayed()
        compose.onNodeWithTag("analysis-period-PREVIOUS").assertIsDisplayed()
        compose.onNodeWithTag("analysis-period-CURRENT").assertIsDisplayed()
        control.performClick().assertIsOff()
        compose.onNodeWithText(context.getString(R.string.analysis_same_paid)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.analysis_unchanged)).assertIsDisplayed()
        control.performClick().assertIsOn()
        compose.onNodeWithText(reduction, substring = true).assertIsDisplayed()
        assertEquals(48_000, original.ledger.linkedAmount)
    }

    @Test
    fun selectedCategoryStaysExpandedWhenRefundToggleMovesItBelowFirstThree() {
        val other = listOf("식비", "문화생활", "교통").mapIndexed { i, category ->
            payment.copy(amount = 30_000 - i * 5_000, category = category, smsId = category)
        }
        val net = SpendingAnalysis.build(
            listOf(payment, payment.copy(dateTime = 1L, smsId = "before")) + other,
            listOf(refund), RefundLedger(listOf(RefundRecord(refund, payment))), current, previous
        )
        val include = mutableStateOf(true)
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                val model = if (include.value) net else net.paymentsOnly()
                AnalysisContent(
                    AnalysisState(current = current, previous = previous, analysis = model), true, {}, {},
                    onIncludeRefunds = { include.value = it }
                )
            }
        }
        val before = compose.onNodeWithTag("analysis-period-PREVIOUS").fetchSemanticsNode().boundsInRoot
        val after = compose.onNodeWithTag("analysis-period-CURRENT").fetchSemanticsNode().boundsInRoot
        if (before.right <= after.left) {
            assertEquals(before.top, after.top, 1f)
            assertEquals(before.bottom, after.bottom, 1f)
        } else {
            assertTrue(before.bottom <= after.top)
        }
        compose.onNodeWithTag("analysis-refunds").performClick()
        compose.onNodeWithTag("category-difference-쇼핑").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("analysis-period-CURRENT").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.analysis_unchanged)).assertExists()
    }

    @Test
    fun dismissedLastRefundCanBeFoundAndRestoredAtLargeText() {
        val pending = refund.copy(refundExpenseSmsId = null, source = "서점")
        val row = mutableStateOf(pending)
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    val model = SpendingAnalysis.build(
                        listOf(payment), listOf(row.value),
                        RefundLedger(listOf(RefundRecord(row.value, null))), current, previous
                    )
                    AnalysisContent(
                        AnalysisState(current = current, previous = previous, analysis = model), false, {}, {},
                        onChangeReview = { row.value = it.refund.copy(refundReviewDismissed = !it.isDismissed) }
                    )
                }
            }
        }
        val tag = "refund-review-6"
        root.performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
        compose.runOnIdle { assertEquals(true, row.value.refundReviewDismissed) }
        val hiddenLabel = context.getString(R.string.review_queue_hidden, 1)
        root.performScrollToNode(hasText(hiddenLabel))
        compose.onNodeWithText(hiddenLabel).performClick()
        root.performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(pending, row.value) }
        val pendingLabel = context.getString(R.string.review_queue_pending, 1)
        root.performScrollToNode(hasText(pendingLabel))
        compose.onNodeWithText(pendingLabel).performClick()
        root.performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }
}
