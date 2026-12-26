package com.sanha.moneytalk.feature.review

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.sms.SmsReviewResult
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MessageReviewInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun previousMonthRequiresCoverageAndCannotMoveToTheFuture() {
        var previous = false
        compose.setContent {
            MoneyTalkTheme(ThemeMode.LIGHT) {
                ReviewList(
                    ReviewPeriod(0L, 60_000L, allowScan = false), ReviewState(busy = false),
                    onCheck = {}, onScan = {}, onPermission = null, onManual = {},
                    onPrevious = { previous = true }
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.review_limit)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.review_scan)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.home_next_month)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(context.getString(R.string.home_previous_month)).performClick()
        compose.runOnIdle { assertEquals(true, previous) }
    }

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
                    onCheck = {}, onScan = { rescanned++ },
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
}
