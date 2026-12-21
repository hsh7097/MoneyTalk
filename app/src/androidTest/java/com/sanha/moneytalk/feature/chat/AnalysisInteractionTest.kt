package com.sanha.moneytalk.feature.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
import com.sanha.moneytalk.feature.chat.data.ChatChange
import com.sanha.moneytalk.feature.chat.data.ChatChangePlan
import com.sanha.moneytalk.feature.chat.ui.ChatChangeDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AnalysisInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val payment = ExpenseEntity(
        id = 12, storeName = "햇살마켓", amount = 10_080, category = "생활",
        cardName = "카카오뱅크", smsId = "qa-demo", originalSms = "", dateTime = 800L
    )
    private val refund = IncomeEntity(
        id = 15, description = "부분취소", amount = 2_100, isRecurring = false, type = "환불",
        dateTime = 900L, refundExpenseSmsId = payment.smsId
    )
    private val state = AnalysisState(
        current = 500L..999L, previous = 0L..499L,
        analysis = SpendingAnalysis.build(
            listOf(payment), listOf(refund), RefundLedger(listOf(RefundRecord(refund, payment))),
            500L..999L, 0L..499L
        )
    )

    @Test
    fun dashboardNeverOpensChatByItselfAndLinksToPaymentAndRefundEvidence() {
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                AnalysisContent(state, true, { error("unexpected history") }, { error("unexpected chat") })
            }
        }
        compose.onNodeWithText(context.getString(R.string.analysis_missing)).assertIsDisplayed()
        compose.onNode(
            hasText(context.getString(R.string.home_net_spending)) and
                hasText(context.getString(R.string.review_money, 7_980))
        ).performClick()
        compose.onNodeWithText(context.getString(R.string.analysis_refund, payment.storeName)).assertIsDisplayed()
        compose.onNodeWithText(payment.storeName).assertIsDisplayed()
    }

    @Test
    fun historyAndNewQuestionAreSeparateChoices() {
        var history = 0
        var ask = 0
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) {
                AnalysisContent(state, false, { history++ }, { ask++ })
            }
        }
        compose.onNodeWithText(context.getString(R.string.analysis_history)).performClick()
        compose.runOnIdle {
            assertEquals(1, history)
            assertEquals(0, ask)
        }
        val label = context.getString(R.string.analysis_ask)
        compose.onNodeWithTag("spending-analysis").performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
        compose.runOnIdle { assertEquals(1, ask) }
    }

    private val plan = ChatChangePlan(
        emptyList(),
        listOf(ChatChange.Payment(payment, null), ChatChange.Keyword("미리보기", true)),
        createdAt = 1000L
    )

    @Test
    fun destructiveChangesBeginUncheckedAndConfirmOnlySelectedRows() {
        var selected: Set<Int>? = null
        compose.setContent {
            MoneyTalkTheme { ChatChangeDialog(plan, false) { selected = it } }
        }
        compose.onNodeWithText(context.getString(R.string.change_selected, 0)).assertIsNotEnabled()
        compose.onAllNodes(isToggleable())[0].assertIsOff()
        compose.onAllNodes(isToggleable())[1].assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(context.getString(R.string.change_selected, 1)).performClick()
        compose.runOnIdle { assertEquals(setOf(1), selected) }
    }

    @Test
    fun cancellingAfterSelectionNeverConfirmsAChange() {
        val selected = mutableListOf<Set<Int>>()
        compose.setContent {
            MoneyTalkTheme { ChatChangeDialog(plan, false) { selected.add(it) } }
        }
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.onNodeWithText(context.getString(R.string.common_cancel)).performClick()
        compose.runOnIdle { assertTrue(selected.single().isEmpty()) }
    }
}
