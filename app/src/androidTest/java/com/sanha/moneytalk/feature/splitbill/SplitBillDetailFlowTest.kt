package com.sanha.moneytalk.feature.splitbill

import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import dagger.hilt.android.EntryPointAccessors
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real detail Activity using one disposable, uniquely identified synthetic expense. */
@RunWith(AndroidJUnit4::class)
class SplitBillDetailFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var db: AppDatabase
    private lateinit var row: ExpenseEntity
    private var scenario: ActivityScenario<TransactionEditActivity>? = null

    @Before fun openSyntheticExpense() {
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone"))
        val dependencies = EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java)
        db = dependencies.database()
        val seed = ExpenseEntity(
            amount = 80_000, storeName = "합성 식당", category = "식비", cardName = "합성카드",
            dateTime = 1_722_340_000_000, originalSms = "PRIVATE SMS", memo = "PRIVATE memo",
            smsId = "qa-detail-split-${UUID.randomUUID()}"
        )
        row = runBlocking {
            dependencies.settings().setScreenOnboardingSeen("transaction_edit")
            seed.copy(id = db.expenseDao().insert(seed))
        }
        scenario = ActivityScenario.launch(TransactionEditActivity.createIntent(context, expenseId = row.id))
        awaitTag("detail_split_bill")
    }

    @After fun closeFixture() {
        scenario?.close()
        if (::row.isInitialized) runBlocking { db.expenseDao().deleteById(row.id) }
    }

    @Test fun unsavedEditBlocksEntryAndRestoredPreviewReturnsToTheOriginalExpense() {
        compose.onNodeWithText(row.storeName).performTextReplacement("미저장 식당")
        compose.onNodeWithTag("detail_split_bill").assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.transaction_split_save_first)).assertExists()
        compose.onNodeWithText("미저장 식당").performTextReplacement(row.storeName)
        openPreview()
        requireNotNull(scenario).recreate()
        awaitTag("split_bill_message")
        val message = compose.onNodeWithTag("split_bill_message").fetchSemanticsNode()
            .config[SemanticsProperties.Text].single().text
        assertTrue(message.contains("합성 식당 80,000원 (2명)"))
        assertTrue(message.contains("총 받을 금액 40,000원"))
        assertFalse(message.contains("PRIVATE"))
        repeat(2) { compose.onNodeWithContentDescription(context.getString(R.string.action_back)).performClick() }
        awaitTag("detail_split_bill")
        assertEquals(row, runBlocking { db.expenseDao().getExpenseById(row.id) })
    }

    @Test fun changedSourceAtPreviewCannotSendOrOverwriteTheNewAmount() {
        openPreview()
        val changed = row.copy(amount = 70_000)
        runBlocking { db.expenseDao().update(changed) }
        val attempts = AtomicInteger()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_CHOOSER)) return null
                attempts.incrementAndGet()
                return Instrumentation.ActivityResult(0, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            compose.onNodeWithText(context.getString(R.string.split_bill_share_kakao)).performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("split_bill_preview")).fetchSemanticsNodes().isEmpty() }
            assertEquals(0, attempts.get())
            assertEquals(changed, runBlocking { db.expenseDao().getExpenseById(row.id) })
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun openPreview() {
        compose.onNodeWithTag("detail_split_bill").performClick()
        awaitTag("split_bill_editor")
        compose.onNodeWithText(context.getString(R.string.split_bill_preview)).performClick()
        awaitTag("split_bill_message")
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }
}
