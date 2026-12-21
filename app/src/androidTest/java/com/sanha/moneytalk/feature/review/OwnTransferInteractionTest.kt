package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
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
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import com.sanha.moneytalk.core.transfer.OwnTransferPair
import com.sanha.moneytalk.core.transfer.TransferAction
import com.sanha.moneytalk.core.transfer.TransferReview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OwnTransferInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val withdrawal = ExpenseEntity(
        id = 8, amount = 23_000, storeName = "이체 상대", category = "이체", cardName = "은행",
        dateTime = 1_797_360_000_000, smsId = "out", senderAddress = "15993333", originalSms = "출금 원문"
    )
    private val deposit = IncomeEntity(
        id = 9, amount = withdrawal.amount, type = "입금", description = "계좌 입금", source = "예시",
        dateTime = withdrawal.dateTime, smsId = "in", senderAddress = "16449999", originalSms = "입금 원문",
        isRecurring = false
    )
    private val pair = OwnTransferPair(withdrawal, deposit, 2_000)
    private val actions = mutableListOf<Pair<OwnTransferPair, TransferAction>>()

    private fun show(review: TransferReview, fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MoneyTalkTheme(ThemeMode.LIGHT) {
                    var candidates by remember(review) { mutableStateOf(true) }
                    var linked by remember(review) { mutableStateOf(false) }
                    var dismissed by remember(review) { mutableStateOf(false) }
                    LazyColumn(Modifier.testTag("transfers")) {
                        transferEntries(
                            review, candidates, linked, dismissed,
                            { candidates = !candidates }, { linked = !linked }, { dismissed = !dismissed }
                        ) { selection, event -> actions += selection to event }
                    }
                }
            }
        }
    }

    private fun tap(text: String) {
        compose.onNodeWithTag("transfers").performScrollToNode(hasText(text))
        compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
    }

    @Test
    fun viewingBothMessagesDoesNotApplyAnythingAndExplicitClickTargetsBothRows() {
        show(TransferReview(candidates = listOf(pair)))
        compose.onNodeWithText(context.getString(R.string.history_search_kakao)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.history_search_kb_bank)).assertIsDisplayed()
        tap(context.getString(R.string.transfer_read_sms))
        compose.onNodeWithText(withdrawal.originalSms).assertIsDisplayed()
        compose.onNodeWithText(deposit.originalSms.orEmpty()).assertIsDisplayed()
        assertTrue(actions.isEmpty())
        tap(context.getString(R.string.transfer_link))
        assertEquals(listOf(pair to TransferAction.LINK), actions)
    }

    @Test
    fun ambiguousChoiceNeedsConfirmationAndCancelDoesNothing() {
        val choice = pair.copy(
            ambiguous = true, withdrawalSmsTime = withdrawal.dateTime, depositSmsTime = deposit.dateTime + 1_000
        )
        val alternative = choice.copy(deposit = deposit.copy(id = 21, smsId = "other", source = "다른 계좌"))
        show(TransferReview(candidates = listOf(choice, alternative)))
        fun select() = compose.onNodeWithTag("transfer-8-9")
        val button = hasText(context.getString(R.string.transfer_select)) and
            hasAnyAncestor(androidx.compose.ui.test.hasTestTag("transfer-8-9"))
        select().assertIsDisplayed()
        val title = context.getString(R.string.transfer_candidates, 1)
        tap(title)
        select().assertDoesNotExist()
        tap(title)
        compose.onNode(button).performScrollTo().performClick()
        tapDialog(R.string.common_cancel)
        assertTrue(actions.isEmpty())
        compose.onNode(button).performScrollTo().performClick()
        tapDialog(R.string.transfer_link)
        assertEquals(listOf(choice to TransferAction.LINK), actions)
    }

    private fun tapDialog(res: Int) {
        compose.onNode(hasText(context.getString(res)) and hasAnyAncestor(isDialog())).performClick()
    }

    @Test
    fun linkedAndDismissedRowsCanBeRecoveredAtLargeFontSize() {
        val linked = pair.copy(
            withdrawal = withdrawal.copy(transferPeerSmsId = deposit.smsId),
            deposit = deposit.copy(transferPeerSmsId = withdrawal.smsId)
        )
        val ignored = pair.copy(withdrawal = withdrawal.copy(id = 11), deposit = deposit.copy(id = 12))
        show(TransferReview(linked = listOf(linked), dismissed = listOf(ignored)), fontScale = 1.5f)
        tap(context.getString(R.string.transfer_grouped, 1))
        tap(context.getString(R.string.transfer_unlink))
        tap(context.getString(R.string.transfer_dismissed))
        tap(context.getString(R.string.transfer_restore))
        assertEquals(listOf(linked to TransferAction.UNLINK, ignored to TransferAction.SHOW_AGAIN), actions)
    }
}
