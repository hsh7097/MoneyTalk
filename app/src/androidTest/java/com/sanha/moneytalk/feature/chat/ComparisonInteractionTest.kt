package com.sanha.moneytalk.feature.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import com.sanha.moneytalk.feature.chat.analysis.AnalysisContent
import com.sanha.moneytalk.feature.chat.analysis.AnalysisState
import com.sanha.moneytalk.feature.chat.analysis.SpendingAnalysis
import org.junit.Assert.assertEquals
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
    fun equalSpendingShowsOneComparisonWithoutArchivedEntries() {
        val original = SpendingAnalysis.build(
            listOf(payment, payment.copy(dateTime = 1L, smsId = "before", category = "식비")),
            listOf(refund), current, previous
        )
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) {
                AnalysisContent(
                    AnalysisState(current = current, previous = previous, analysis = original), true, {}, {}
                )
            }
        }
        compose.onNodeWithTag("analysis-refunds").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.analysis_same_spend)).assertIsDisplayed()
        compose.onNodeWithTag("analysis-period-PREVIOUS").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("analysis-period-CURRENT").performScrollTo().assertIsDisplayed()
        assertEquals(54_000L, original.total)
        assertEquals(0L, original.income)
    }
}
