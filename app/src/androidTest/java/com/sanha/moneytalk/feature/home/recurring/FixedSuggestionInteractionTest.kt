package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.recurring.FixedChargePattern
import com.sanha.moneytalk.core.recurring.FixedPhraseRule
import com.sanha.moneytalk.core.recurring.RecurringEvidence
import com.sanha.moneytalk.core.recurring.RecurringSuggestion
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FixedSuggestionInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val actions = mutableListOf<FixedReviewAction>()
    private val candidate = RecurringSuggestion(
        FixedPhraseRule("test", "KT ••••1234", "테스트카드", 6, null), FixedChargePattern.Kind.TELECOM,
        (12 downTo 10).map { RecurringEvidence(it.toLong(), LocalDate.of(2026, it, 6), 32000 + it, false) },
        null, null
    )

    private fun node(id: Int, vararg args: Any) = compose.onNodeWithText(context.getString(id, *args))

    @Test
    fun noImplicitChangesAndOnlyThePickedRowIsRegistered() {
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                FixedSuggestionEntry(listOf(candidate), FixedReviewState(canUseAi = true)) { actions.add(it) }
            }
        }
        node(R.string.fixed_review_count, 1).performClick()
        node(R.string.fixed_review_open).performClick()
        node(R.string.fixed_review_save, 0).assertIsNotEnabled()
        node(R.string.fixed_review_all).assertIsOff()
        node(R.string.fixed_review_date, 12, 6).performScrollTo().performClick().assertIsOn()
        node(R.string.fixed_review_allow_rule).performScrollTo().assertIsOff()
        node(R.string.fixed_review_save, 1).performClick()
        compose.runOnIdle {
            assertEquals(listOf(FixedReviewAction.Confirm(candidate, setOf(12L), false)), actions)
        }
    }

    @Test
    fun darkLargeTextAllowsSelectingAllAndOptingInSeparately() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MoneyTalkTheme(ThemeMode.DARK) {
                    FixedSelectionDialog(candidate, {}) { actions.add(it) }
                }
            }
        }
        node(R.string.fixed_review_all).performScrollTo().performClick().assertIsOn()
        node(R.string.fixed_review_allow_rule).performScrollTo().assertIsOff().performClick().assertIsOn()
        node(R.string.fixed_review_save, 3).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf(FixedReviewAction.Confirm(candidate, candidate.pendingIds, true)), actions)
        }
    }

    @Test
    fun onlyExplicitConsentEnablesAutomaticReview() {
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                Column {
                    FixedSuggestionList(listOf(candidate), FixedReviewState(canUseAi = true), {}) { actions.add(it) }
                }
            }
        }
        node(R.string.fixed_review_ai).performClick()
        node(R.string.fixed_review_consent_body).assertIsDisplayed()
        node(R.string.fixed_review_later).performClick()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        node(R.string.fixed_review_ai).performClick()
        node(R.string.fixed_review_agree).performClick()
        compose.runOnIdle { assertEquals(listOf(FixedReviewAction.AutoCheck(true)), actions) }
    }

    @Test
    fun insuranceHeaderExpandsToTwoDifferentOriginalPayments() {
        val a = RecurringPayment(1L, "삼성화11111", "예시카드", "보험", LocalDate.of(2026, 12, 8),
            31_000, PaymentStatus.PAID)
        val b = a.copy(sourceExpenseId = 2L, storeName = "삼성화22222", amount = 42_000)
        val group = PaymentGroup(listOf(a, b), "삼성화", 1)
        val clicks = mutableListOf<Long>()
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                val expanded = remember(group) { mutableStateOf(false) }
                Column(Modifier.width(320.dp)) {
                    InsurancePayments(group, true, expanded.value, { expanded.value = !expanded.value }) {
                        clicks.add(it)
                    }
                }
            }
        }
        node(R.string.fixed_group_matches, 1).assertIsDisplayed()
        compose.onNodeWithText(a.storeName).assertDoesNotExist()
        node(R.string.fixed_group_show).performClick()
        compose.onNodeWithText(a.storeName).performClick()
        compose.onNodeWithText(b.storeName).performClick()
        node(R.string.fixed_group_hide).performClick()
        compose.onNodeWithText(b.storeName).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(1L, 2L), clicks) }
    }
}
