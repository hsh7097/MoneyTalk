package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundChoice
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.sms.SmsReviewResult
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class RefundDetailsInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val kb = ExpenseEntity(
        id = 12, storeName = "책방", amount = 30_000, category = "문화", cardName = "KB은행",
        senderAddress = "16449999", smsId = "kb", originalSms = "", dateTime = 800L
    )
    private val kakao = kb.copy(
        id = 13, storeName = "(주)책방", amount = 7_500, cardName = "카카오뱅크",
        senderAddress = "15993333", smsId = "kakao"
    )
    private val record = RefundRecord(
        IncomeEntity(
            id = 15, description = "부분취소", amount = 5_000, isRecurring = false,
            type = "환불", source = "책방", dateTime = 900L
        ),
        purchase = null
    )
    private val state = ReviewState(
        busy = false, selected = record,
        choices = listOf(RefundChoice(kb, 25_000, true), RefundChoice(kakao, 7_500, false))
    )

    @Test
    fun onlySuccessfulInboxScanShowsZeroAndManualEntryIsAlwaysWithinReach() {
        val screen = mutableStateOf(ReviewState(busy = false, permissionMissing = true))
        var manual = 0
        var requested = 0
        var rescanned = 0
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                ReviewList(
                    ReviewPeriod(0L, 60_000L, allowScan = true), screen.value,
                    onSelect = {}, onCheck = {}, onScan = { rescanned++ },
                    onPermission = { requested++ }, onManual = { manual++ }
                )
            }
        }
        val zero = context.getString(R.string.review_candidate, 0)
        compose.onNodeWithText(zero).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.review_permission)).performClick()
        compose.onNodeWithText(context.getString(R.string.review_manual)).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, requested)
            assertEquals(1, manual)
            screen.value = ReviewState(busy = false)
        }
        compose.onNodeWithText(zero).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.review_scan)).performClick()
        compose.runOnIdle { screen.value = screen.value.copy(result = SmsReviewResult(emptyList(), false)) }
        compose.onNodeWithText(zero).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.review_read_error)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.review_scan_again)).performClick()
        compose.runOnIdle {
            assertEquals(2, rescanned)
            screen.value = screen.value.copy(result = SmsReviewResult(emptyList(), true))
        }
        compose.onNodeWithText(zero).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.review_empty)).assertIsDisplayed()
    }

    private fun render(onLink: (RefundChoice) -> Unit = { error("unexpected link") }) {
        compose.setContent {
            MoneyTalkTheme(ThemeMode.DARK) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    RefundDetails(
                        state, record, onLink, { error("unexpected unlink") }, { error("unexpected correction") },
                        { error("unexpected edit") }, Modifier.width(320.dp).testTag("details")
                    )
                }
            }
        }
    }

    @Test
    fun missingMerchantStartsEmptyAndChangingSearchHidesPreviousResults() {
        val unknown = record.copy(refund = record.refund.copy(source = ""))
        val view = mutableStateOf(state.copy(selected = unknown, choices = emptyList(), manualStore = ""))
        val result = state.choices.first().copy(manualStore = kb.storeName)
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                RefundDetails(
                    view.value, unknown, { error("must confirm") }, {}, {}, {},
                    modifier = Modifier.width(320.dp).testTag("details"),
                    onFindStore = { name ->
                        assertEquals(kb.storeName, name)
                        view.value = view.value.copy(manualStore = name, choices = listOf(result))
                    }
                )
            }
        }
        val list = compose.onNodeWithTag("details")
        list.performScrollToNode(hasSetTextAction())
        compose.onNodeWithText(context.getString(R.string.review_link_action)).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement(kb.storeName)
        val find = context.getString(R.string.review_find_store)
        list.performScrollToNode(hasText(find))
        compose.onNodeWithText(find).performClick()
        list.performScrollToNode(hasText(context.getString(R.string.review_link_action)))
        compose.onNodeWithText(context.getString(R.string.review_link_action)).assertIsDisplayed()
        list.performScrollToNode(hasText(context.getString(R.string.review_store_name)))
        compose.onNode(hasSetTextAction() and hasText(kb.storeName)).performTextReplacement("다른 가게")
        compose.onNodeWithText(context.getString(R.string.review_possible, 1)).assertDoesNotExist()
    }

    private fun search(text: String, name: String) {
        val list = compose.onNodeWithTag("details")
        list.performScrollToNode(hasSetTextAction())
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        list.performScrollToNode(hasText(context.getString(R.string.review_possible, 1)))
        list.performScrollToNode(hasText(name))
        compose.onNodeWithText(name).assertIsDisplayed()
    }

    @Test
    fun searchesByIssuerAndRemainingAmountInLargeType() {
        render()
        search("국민은행", kb.storeName)
        search("카뱅", kakao.storeName)
        search("25,000원", kb.storeName)
    }

    @Test
    fun partialRefundShowsBothAdjustmentsAndNeverAppliesBeforeConfirmation() {
        var selected: RefundChoice? = null
        render { selected = it }
        search("30,000", kb.storeName)
        compose.onNodeWithText(kb.storeName).performClick()
        val before = context.getString(R.string.review_money, 5_000)
        val after = context.getString(R.string.review_money, 20_000)
        compose.onNodeWithText(context.getString(R.string.review_previously_returned, before))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.review_after, after)).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertNull(selected) }
        compose.onNode(hasText(context.getString(R.string.common_cancel)) and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertNull(selected) }
        compose.onNodeWithText(kb.storeName).performClick()
        compose.onNode(hasText(context.getString(R.string.review_link_action)) and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(state.choices.first(), selected) }
    }
}
