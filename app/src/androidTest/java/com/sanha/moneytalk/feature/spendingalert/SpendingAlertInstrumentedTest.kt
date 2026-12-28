package com.sanha.moneytalk.feature.spendingalert

import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.MainActivity
import com.sanha.moneytalk.MoneyTalkApplication
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import com.sanha.moneytalk.core.notification.SmsNotificationManager
import com.sanha.moneytalk.core.sms.SmsInstantProcessor
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListActivity
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListItem
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListViewModel
import com.sanha.moneytalk.receiver.NotificationTransactionService
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.format.DateTimeFormatter

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class SpendingAlertInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val dependencies by lazy {
        EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java)
    }
    private val processor by lazy {
        EntryPointAccessors.fromApplication(context, NotificationTransactionService.ServiceEntryPoint::class.java)
            .instantProcessor()
    }
    private val settings get() = dependencies.settings()
    private val dao get() = dependencies.database().expenseDao()
    private val inserted = mutableListOf<Long>()
    private var before: SpendingAlertOptions? = null
    private var top = false

    @Before fun prepare() {
        assumeTrue(Build.MODEL.contains("sdk_gphone") || Build.FINGERPRINT.contains("generic"))
        runBlocking {
            before = settings.spendingAlerts.read()
            top = settings.isNotificationEnabled()
            settings.saveNotificationEnabled(false)
            settings.spendingAlerts.save(SpendingAlertOptions())
        }
    }

    @After fun restore() {
        val saved = before ?: return
        instrumentation.runOnMainSync { find(R.id.btn_spending_close)?.performClick() }
        runBlocking {
            settings.spendingAlerts.save(saved)
            settings.saveNotificationEnabled(top)
            inserted.forEach { dao.deleteById(it) }
        }
    }

    private fun find(id: Int): View? = WindowInspector.getGlobalWindowViews()
        .asReversed().firstNotNullOfOrNull { it.findViewById<View>(id) }

    private fun waitFor(timeout: Long = 4_000, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < until) {
            var ok = false
            instrumentation.runOnMainSync { ok = condition() }
            if (ok) return
            SystemClock.sleep(40)
        }
        throw AssertionError("Spending alert window did not reach the expected state")
    }

    private fun tap(id: Int) {
        instrumentation.runOnMainSync { assertTrue(requireNotNull(find(id)).performClick()) }
    }

    private suspend fun awaitAcknowledgement() {
        withTimeout(4_000) {
            while (settings.spendingAlerts.waitingIds().isNotEmpty()) delay(40)
        }
        waitFor { find(R.id.tv_spending_group) == null }
    }

    @Test fun classifiedReceiptOpensMissedPopupOrRefreshesOnlyThePendingWindow() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        val controller = (context.applicationContext as MoneyTalkApplication).spendingAlerts
        val now = System.currentTimeMillis()
        val row = ExpenseEntity(amount = 18_721, storeName = "가상오솔길", cardName = "가상카드",
            category = "미분류", dateTime = now, originalSms = "", smsId = "test-popup-$now")
        val id = dao.insert(row)
        inserted += id
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true, categories = setOf("식비"), animated = false))
        var missed = 0
        assertFalse(controller.showIfEligible(id, now) { missed++ })
        assertEquals(1, missed)
        assertTrue(settings.spendingAlerts.waitingIds().isEmpty())
        // Simulate the committed, fake model result. Use the production post-classification popup check.
        dao.updateCategoryById(id, "식비")
        assertTrue(controller.onReceiptClassified(id, missedAt = now))
        waitFor { (find(R.id.tv_spending_group) as? TextView)?.text?.contains("식비") == true }
        tap(R.id.btn_spending_close)
        awaitAcknowledgement()
        assertEquals(1, missed)

        val second = dao.insert(row.copy(smsId = "test-popup-all-$now"))
        inserted += second
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true, animated = false))
        assertTrue(controller.showIfEligible(second, now) { missed++ })
        waitFor { (find(R.id.tv_spending_category) as? TextView)?.text?.toString() == "미분류" }
        lateinit var initialWindow: View
        instrumentation.runOnMainSync { initialWindow = requireNotNull(find(R.id.tv_spending_group)).rootView }
        dao.updateCategoryById(second, "식비")
        assertTrue(controller.onReceiptClassified(second, missedAt = 0L))
        waitFor {
            val heading = find(R.id.tv_spending_group) as? TextView
            heading != null && heading.rootView === initialWindow && heading.text.contains("식비") &&
                (find(R.id.tv_spending_category) as? TextView)?.text?.toString() == "식비" &&
                (find(R.id.tv_spending_total) as? TextView)?.text?.contains("37,442") == true
        }
        tap(R.id.btn_spending_confirm)
        awaitAcknowledgement()
        assertEquals("식비", dao.getExpenseById(second)?.category)
        assertFalse(controller.onReceiptClassified(second, missedAt = 0L))
        assertTrue(settings.spendingAlerts.waitingIds().isEmpty())
        waitFor { find(R.id.tv_spending_group) == null }
        assertEquals(1, missed)
    }

    @Test fun previewPlaysOnceCyclesFourExamplesAndClosesWithoutEnabling() {
        ActivityScenario.launch(SpendingAlertSettingsActivity::class.java).use {
            waitFor { find(R.id.btn_spending_preview) != null }
            val examples = mapOf(
                R.string.spending_alert_demo_scooter to "배달",
                R.string.spending_alert_demo_shop to "온라인쇼핑",
                R.string.spending_alert_demo_cup to "카페/간식",
                R.string.spending_alert_demo_default to "문화/여가"
            )
            for ((button, title) in examples) {
                onView(withText(button)).perform(click())
                waitFor {
                    val heading = (find(R.id.tv_spending_group) as? TextView)?.text?.toString().orEmpty()
                    val image = (find(R.id.iv_spending_scene) as? ImageView)?.drawable
                    title in heading && image is AnimatedImageDrawable && image.repeatCount == 0
                }
                if (title == "배달") {
                    waitFor { ((find(R.id.iv_spending_scene) as ImageView).drawable as AnimatedImageDrawable).isRunning }
                    waitFor(6_000) { !((find(R.id.iv_spending_scene) as ImageView).drawable as AnimatedImageDrawable).isRunning }
                }
                tap(R.id.btn_spending_confirm)
                waitFor { find(R.id.tv_spending_group) == null }
            }
            onView(withText(R.string.spending_alert_locked_demo)).perform(click())
            waitFor { (find(R.id.tv_spending_bundle_amount) as? TextView)?.text?.contains("61,900") == true }
            tap(R.id.btn_spending_close)
            waitFor { find(R.id.tv_spending_group) == null }
        }
        assertFalse(runBlocking { settings.spendingAlerts.read().enabled })
    }

    @Test fun monthlyDisplaySelectionControlsSingleAndGroupedPreviews() = runBlocking {
        val modes = mapOf(
            R.string.spending_alert_metrics_count to SpendingMetrics.COUNT,
            R.string.spending_alert_metrics_amount to SpendingMetrics.AMOUNT,
            R.string.spending_alert_metrics_both to SpendingMetrics.BOTH
        )
        ActivityScenario.launch(SpendingAlertSettingsActivity::class.java).use { scenario ->
            for ((label, mode) in modes) {
                waitFor { find(R.id.btn_spending_preview) != null }
                onView(withText(label)).perform(scrollTo(), click())
                withTimeout(4_000) { while (settings.spendingAlerts.read().metrics != mode) delay(40) }
                scenario.recreate()
                waitFor { find(R.id.btn_spending_preview) != null }
                tap(R.id.btn_spending_preview)
                waitFor { (find(R.id.tv_spending_amount) as? TextView)?.text?.contains("24,500") == true }
                instrumentation.runOnMainSync {
                    val count = find(R.id.tv_spending_count) as TextView
                    val total = find(R.id.tv_spending_total) as TextView
                    val previous = (find(R.id.tv_spending_previous) as TextView).text.toString()
                    assertEquals(mode != SpendingMetrics.AMOUNT, count.isShown)
                    assertEquals(mode != SpendingMetrics.COUNT, total.isShown)
                    if (count.isShown) assertTrue("7" in count.text)
                    if (total.isShown) assertTrue("154,300" in total.text)
                    assertEquals(mode == SpendingMetrics.BOTH, find(R.id.view_spending_metrics_divider)?.isShown)
                    assertEquals(mode != SpendingMetrics.COUNT, previous.contains("117,600"))
                }
                tap(R.id.btn_spending_close)
                waitFor { find(R.id.tv_spending_count) == null }
                onView(withText(R.string.spending_alert_locked_demo)).perform(scrollTo(), click())
                waitFor { find(R.id.btn_payment_history) != null }
                instrumentation.runOnMainSync {
                    val line = (find(R.id.btn_payment_history) as TextView).text.toString()
                    assertEquals(mode != SpendingMetrics.COUNT, line.contains("154,300"))
                    assertEquals(mode != SpendingMetrics.AMOUNT, line.contains("7"))
                    assertTrue("24,500" in (find(R.id.tv_payment_amount) as TextView).text)
                }
                tap(R.id.btn_spending_close)
                waitFor { find(R.id.tv_spending_count) == null }
            }
        }
        assertFalse(settings.spendingAlerts.read().enabled)
    }

    @Test fun savedMerchantSettingsAndCategoryTargetsAreIndependent() = runBlocking {
        val original = SpendingAlertOptions(categories = setOf("식비"), merchants = setOf("쿠팡", "배달의민족"))
        settings.spendingAlerts.save(original)
        settings.spendingAlerts.save(original.copy(basis = SpendingBasis.MERCHANT))
        assertEquals(original.merchants, settings.spendingAlerts.read().selection)
        settings.spendingAlerts.save(settings.spendingAlerts.read().copy(basis = SpendingBasis.CATEGORY))
        assertEquals(original, settings.spendingAlerts.read())
    }

    @Test fun monthlyHistoryOpensOnlyThePaymentsBehindTheDisplayedTotal() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        val now = System.currentTimeMillis()
        val sample = ExpenseEntity(
            amount = 4_000, storeName = "예시 약국", category = "의료/건강", cardName = "체크",
            dateTime = now, originalSms = "", smsId = "unused"
        )
        suspend fun insert(row: ExpenseEntity): Long {
            val id = dao.insert(row.copy(smsId = "qa_${System.nanoTime()}"))
            inserted += id
            return id
        }
        val earlier = insert(sample)
        insert(sample.copy(category = "식비"))
        insert(sample.copy(isFixed = true))
        insert(sample.copy(isExcludedFromStats = true))
        val purchase = insert(sample.copy(storeName = "예시 병원", amount = 30_000))
        insert(sample.copy(storeName = "뒤에 저장된 결제"))
        val store = settings.spendingAlerts
        store.save(SpendingAlertOptions(enabled = true, minimumAmount = 10_000, excludeFixed = true))
        store.queue(purchase)
        (context.applicationContext as MoneyTalkApplication).spendingAlerts.restorePending()
        waitFor { find(R.id.btn_spending_history) != null }
        instrumentation.runOnMainSync {
            assertTrue("의료/건강" in (find(R.id.btn_spending_history) as TextView).text)
            assertTrue("34,000" in (find(R.id.tv_spending_total) as TextView).text)
        }
        val monitor = instrumentation.addMonitor(TransactionDetailListActivity::class.java.name, null, false)
        try {
            tap(R.id.btn_spending_history)
            // The monthly detail opens after the home Activity has resumed and selected its home tab.
            val screen = requireNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 60_000))
            try {
                val activity = screen as TransactionDetailListActivity
                waitFor(8_000) {
                    !ViewModelProvider(activity)[TransactionDetailListViewModel::class.java].uiState.value.isLoading
                }
                instrumentation.runOnMainSync {
                    val state = ViewModelProvider(activity)[TransactionDetailListViewModel::class.java].uiState.value
                    assertEquals("의료/건강", state.spendingGroup)
                    assertEquals(listOf(purchase, earlier), state.items.map {
                        (it as TransactionDetailListItem.Expense).expense.id
                    })
                }
                awaitAcknowledgement()
            } finally {
                instrumentation.runOnMainSync { screen.finish() }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun realParserDoesNotShowFilteredOrReplayedTransactions() = runBlocking {
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true, categories = setOf("온라인쇼핑")))
        post(14_123)
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true))
        post(17_350, live = false)
        post(13_456, time = System.currentTimeMillis() - 300_000)
        instrumentation.runOnMainSync { assertTrue(find(R.id.tv_spending_group) == null) }
    }

    @Test fun livePaymentHonorsOverlayPermissionAndNeverDependsOnTopNotification() = runBlocking {
        val earlier = ExpenseEntity(
            amount = 7_000, storeName = "가상 배달상점", category = "식비", cardName = "SSGPAY",
            dateTime = System.currentTimeMillis() - 1_000, originalSms = "", smsId = "qa_${System.nanoTime()}"
        )
        inserted += dao.insert(earlier)
        settings.spendingAlerts.save(
            SpendingAlertOptions(enabled = true, basis = SpendingBasis.MERCHANT, merchants = setOf("가상배달상점"))
        )
        val time = System.currentTimeMillis()
        val saved = post(24_500, time)
        if (Settings.canDrawOverlays(context)) {
            waitFor { find(R.id.tv_spending_group) != null }
            instrumentation.runOnMainSync {
                val heading = (find(R.id.tv_spending_group) as TextView).text
                assertTrue(heading.toString(), "가상배달상점" in heading)
                assertTrue("2" in (find(R.id.tv_spending_count) as TextView).text)
                assertTrue("31,500" in (find(R.id.tv_spending_total) as TextView).text)
                assertEquals(View.GONE, find(R.id.tv_spending_preview)?.visibility)
            }
            tap(R.id.btn_spending_confirm)
            awaitAcknowledgement()
        }
        val repeat = processor.processAppNotificationAndSave(
            "com.example.wallet", "SSGPAY", notice(24_500, time), time
        )
        assertTrue(repeat is SmsInstantProcessor.Result.Skipped)
        instrumentation.runOnMainSync { assertTrue(find(R.id.tv_spending_group) == null) }
        assertNotNull(dao.getExpenseById(saved.id))
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun overlayFillsDisplayButActionsAvoidSystemBars() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true))
        post(19_830)
        waitFor { find(R.id.iv_spending_background)?.isLaidOut == true }
        instrumentation.runOnMainSync {
            val background = requireNotNull(find(R.id.iv_spending_background))
            val metrics = background.context.getSystemService(WindowManager::class.java).currentWindowMetrics
            val bounds = metrics.bounds
            val safe = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val location = IntArray(2)
            background.getLocationOnScreen(location)
            assertEquals(bounds.left, location[0])
            assertEquals(bounds.top, location[1])
            assertEquals(bounds.width(), background.width)
            assertEquals(bounds.height(), background.height)
            for (id in listOf(R.id.btn_spending_close, R.id.btn_spending_confirm, R.id.btn_spending_secondary)) {
                val button = requireNotNull(find(id))
                button.getLocationOnScreen(location)
                assertTrue(location[0] >= bounds.left + safe.left)
                assertTrue(location[1] >= bounds.top + safe.top)
                assertTrue(location[0] + button.width <= bounds.right - safe.right)
                assertTrue(location[1] + button.height <= bounds.bottom - safe.bottom)
            }
        }
        tap(R.id.btn_spending_confirm)
        awaitAcknowledgement()
    }

    @Test fun staysUntilActionAndKeepsConsecutivePaymentsTogether() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true))
        val saved = post(19_520)
        waitFor { find(R.id.btn_spending_close) != null }
        delay(10_000)
        instrumentation.runOnMainSync { assertNotNull(find(R.id.btn_spending_confirm)) }
        val second = post(35_210)
        waitFor { (find(R.id.tv_spending_bundle_amount) as? TextView)?.text?.contains("54,730") == true }
        assertEquals(setOf(saved.id, second.id), settings.spendingAlerts.waitingIds())
        delay(16_000)
        instrumentation.runOnMainSync {
            assertEquals(2, (find(R.id.ll_spending_grouped) as android.view.ViewGroup).childCount)
        }
        tap(R.id.btn_spending_confirm)
        awaitAcknowledgement()
        assertEquals(saved.amount, dao.getExpenseById(saved.id)?.amount)
        assertEquals(second.amount, dao.getExpenseById(second.id)?.amount)
    }

    @Test fun incomingCallKeepsTheSamePaymentWindowAndMergesNewPaymentsAfterLastCall() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        val controller = (context.applicationContext as MoneyTalkApplication).spendingAlerts
        val store = settings.spendingAlerts
        store.save(SpendingAlertOptions(enabled = true))
        val first = post(10_820)
        waitFor { find(R.id.btn_spending_confirm)?.hasWindowFocus() == true }
        lateinit var original: View
        instrumentation.runOnMainSync {
            original = requireNotNull(find(R.id.btn_spending_confirm))
            val params = original.rootView.layoutParams as WindowManager.LayoutParams
            assertTrue(params.type in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..
                WindowManager.LayoutParams.LAST_APPLICATION_WINDOW)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
        fun call(active: Boolean) = instrumentation.runOnMainSync { controller.callNotification(active) }
        try {
            call(true)
            instrumentation.runOnMainSync { assertSame(original, find(R.id.btn_spending_confirm)) }
            call(false)
            delay(1_800)
            instrumentation.runOnMainSync { assertSame(original, find(R.id.btn_spending_confirm)) }
            call(true)
            val second = post(22_640)
            controller.restorePending()
            assertEquals(setOf(first.id, second.id), store.waitingIds())
            call(false)
            delay(300)
            call(true)
            delay(1_700)
            instrumentation.runOnMainSync { assertSame(original, find(R.id.btn_spending_confirm)) }
            call(false)
            waitFor { (find(R.id.tv_spending_bundle_amount) as? TextView)?.text?.contains("33,460") == true }
            instrumentation.runOnMainSync {
                assertSame(original.context, find(R.id.btn_spending_confirm)?.context)
            }
            tap(R.id.btn_spending_confirm)
            awaitAcknowledgement()
            assertEquals(first.amount, dao.getExpenseById(first.id)?.amount)
            assertEquals(second.amount, dao.getExpenseById(second.id)?.amount)
        } finally {
            call(false)
        }
    }

    @Test fun skippingAnAlertDuringACallDoesNotReshowOrDeleteTheExpense() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        val controller = (context.applicationContext as MoneyTalkApplication).spendingAlerts
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true))
        instrumentation.runOnMainSync { controller.callNotification(true) }
        try {
            val saved = post(25_780)
            assertEquals(setOf(saved.id), settings.spendingAlerts.waitingIds())
            instrumentation.runOnMainSync { assertTrue(find(R.id.tv_spending_group) == null) }
            controller.skipWaiting()
            awaitAcknowledgement()
            assertEquals(saved.amount, dao.getExpenseById(saved.id)?.amount)
        } finally {
            instrumentation.runOnMainSync { controller.callNotification(false) }
        }
        controller.restorePending()
        delay(1_750)
        instrumentation.runOnMainSync { assertTrue(find(R.id.tv_spending_group) == null) }
    }

    @Test fun confirmingOverlayLeavesTopNotificationsUntilAppEntry() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true))
        settings.saveNotificationEnabled(true)
        val other = post(18_910, live = false)
        val notifications = SmsNotificationManager(context)
        notifications.showExpenseNotification(other.id, other.amount, other.storeName)
        val manager = context.getSystemService(NotificationManager::class.java)
        fun has(id: Long) = manager.activeNotifications.any { it.tag == "expense:$id" }
        try {
            val saved = post(20_510)
            waitFor { has(saved.id) && has(other.id) }
            tap(R.id.btn_spending_confirm)
            awaitAcknowledgement()
            assertTrue(has(saved.id) && has(other.id))
        } finally {
            notifications.clearTransactionNotifications()
        }
    }

    @Test fun enteringHomeKeepsTheUnansweredOverlay() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        settings.spendingAlerts.save(SpendingAlertOptions(enabled = true))
        settings.saveNotificationEnabled(true)
        val saved = post(20_610)
        val manager = context.getSystemService(NotificationManager::class.java)
        fun hasTopNotice() = manager.activeNotifications.any { it.tag == "expense:${saved.id}" }
        waitFor { hasTopNotice() && find(R.id.btn_spending_confirm) != null }
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                // Restoration can run for seven seconds after the home window takes focus.
                waitFor(timeout = 9_000) { !hasTopNotice() && find(R.id.btn_spending_confirm)?.hasWindowFocus() == true }
            } catch (failure: AssertionError) {
                var focused = false
                instrumentation.runOnMainSync { focused = find(R.id.btn_spending_confirm)?.hasWindowFocus() == true }
                throw AssertionError("Home entry: top notice=${hasTopNotice()}, popup focused=$focused", failure)
            }
            assertEquals(setOf(saved.id), settings.spendingAlerts.waitingIds())
            tap(R.id.btn_spending_confirm)
            awaitAcknowledgement()
            assertNotNull(dao.getExpenseById(saved.id))
        }
    }

    @Test fun pendingPaymentsAreRecheckedAndConsumedOnceAfterUnlock() = runBlocking {
        assumeTrue(Settings.canDrawOverlays(context))
        val store = settings.spendingAlerts
        val controller = (context.applicationContext as MoneyTalkApplication).spendingAlerts
        val options = SpendingAlertOptions(enabled = true)
        store.save(options)
        val first = post(12_000, live = false)
        val second = post(34_520, live = false)
        val removed = post(35_105, live = false)
        for (id in listOf(first.id, second.id, removed.id, first.id)) store.queue(id)
        assertEquals(setOf(first.id, second.id, removed.id), store.waitingIds())
        dao.deleteById(removed.id)
        controller.restorePending()
        controller.restorePending()
        waitFor { (find(R.id.tv_spending_bundle_amount) as? TextView)?.text?.contains("46,520") == true }
        instrumentation.runOnMainSync {
            assertEquals(2, (find(R.id.ll_spending_grouped) as android.view.ViewGroup).childCount)
            if (Build.VERSION.SDK_INT >= 33) {
                val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
                if (!locales.isEmpty) {
                    val localized = context.createConfigurationContext(Configuration().apply { setLocales(locales) })
                    assertEquals(
                        localized.getString(R.string.spending_alert_locked_count, "2"),
                        (find(R.id.tv_spending_bundle_title) as TextView).text.toString()
                    )
                }
            }
        }
        assertEquals(setOf(first.id, second.id), store.waitingIds())
        tap(R.id.btn_spending_close)
        awaitAcknowledgement()
        controller.restorePending()
        delay(500)
        instrumentation.runOnMainSync { assertTrue(find(R.id.tv_spending_group) == null) }
        assertNotNull(dao.getExpenseById(first.id))
        assertNotNull(dao.getExpenseById(second.id))
        store.queue(first.id)
        store.save(options.copy(enabled = false))
        assertTrue(store.waitingIds().isEmpty())
    }

    @Test fun copiedIssuerNoticesAcrossMinuteBoundaryKeepOnePaymentForEitherArrivalOrder() = runBlocking {
        val minute = (System.currentTimeMillis() / 60_000 - 10) * 60_000
        val printed = java.time.Instant.ofEpochMilli(minute).atZone(java.time.ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        val examples = listOf(
            Triple("15881688", "가상달빛서점", "KB국민체크1234\n승인\n28,321원\n가상달빛서점\n고객명\n홍*동님\n승인시각\n$printed"),
            Triple("15881688", "가상하늘서점", "KB국민체크1234\n승인\n28,322원\n가상하늘서점\n고객명\n홍*동님\n승인시각\n$printed"),
            Triple("15993333", "가상별빛서점", "[카카오뱅크]\n홍*동(1234)\n$printed\n출금 28,323원\n가상별빛서점\n잔액 300,000원")
        )
        for ((index, example) in examples.withIndex()) {
            val (sender, merchant, body) = example
            suspend fun receive(push: Boolean, timestamp: Long): SmsInstantProcessor.Result {
                val result = if (push) {
                    processor.processAppNotificationAndSave("com.example.wallet", "가상지갑", body, timestamp, false)
                } else {
                    processor.processAndSave(sender, body, timestamp, showUserNotification = false)
                }
                if (result is SmsInstantProcessor.Result.Expense) inserted += result.entity.id
                return result
            }
            val pushFirst = index == 1
            val first = receive(pushFirst, minute + 59_000)
            assertTrue("First receipt for $merchant", first is SmsInstantProcessor.Result.Expense)
            val original = (first as SmsInstantProcessor.Result.Expense).entity
            val next = receive(!pushFirst, minute + 61_000)
            assertEquals("Duplicate for $merchant", index + 1, inserted.distinct().size)
            assertEquals(merchant, original.storeName)
            assertEquals(minute, original.dateTime)
            if (pushFirst) {
                assertTrue(original.senderAddress.startsWith("app:"))
                assertTrue(next is SmsInstantProcessor.Result.Expense)
                assertEquals(original.id, (next as SmsInstantProcessor.Result.Expense).entity.id)
            } else {
                assertTrue("Duplicate push should be skipped", next is SmsInstantProcessor.Result.Skipped)
            }
            assertEquals(sender, dao.getExpenseById(original.id)?.senderAddress)
        }
    }

    private fun notice(amount: Int, time: Long): String {
        val whenPaid = java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        return "[결제 알림]\n일시: $whenPaid\n금액: ${"%,d".format(java.util.Locale.KOREA, amount)}원\n가맹점: 가상배달상점\nSSGPAY"
    }

    private suspend fun post(amount: Int, time: Long = System.currentTimeMillis(), live: Boolean = true): ExpenseEntity {
        val parsed = processor.processAppNotificationAndSave(
            "com.example.wallet", "SSGPAY", notice(amount, time), time, showUserNotification = live
        )
        assertTrue("Expected inserted test expense", parsed is SmsInstantProcessor.Result.Expense)
        val saved = (parsed as SmsInstantProcessor.Result.Expense).entity
        inserted += saved.id
        return saved
    }
}
