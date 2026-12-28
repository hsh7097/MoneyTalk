package com.sanha.moneytalk.feature.spendingalert

import android.app.NotificationManager
import android.os.Build
import android.provider.Settings
import android.widget.TextView
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpendingAlertTrialTest {
    @Test fun activationChangesOnlyEnabledAndDismissalSurvivesSettingsChanges() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("trial", ".preferences_pb", context.cacheDir)
        val job = SupervisorJob()
        try {
            val data = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
            val alerts = SpendingAlertSettings(data)
            val original = SpendingAlertOptions(
                basis = SpendingBasis.MERCHANT, merchants = setOf("동네 커피"), categories = setOf("식비"),
                excludeFixed = true, minimumAmount = 5000, animated = false, metrics = SpendingMetrics.COUNT
            )
            alerts.save(original)
            assertFalse(alerts.isCardDismissed())
            alerts.dismissCard()
            assertEquals(original, alerts.read())
            alerts.enableFromTrial()
            assertEquals(original.copy(enabled = true), alerts.read())
            alerts.queue(12L)
            alerts.enableFromTrial()
            assertEquals(setOf(12L), alerts.waitingIds())
            assertTrue(SpendingAlertSettings(data).isCardDismissed())
        } finally {
            job.cancelAndJoin()
            file.delete()
        }
    }

    @Test fun switchingSamplesAndLeavingTrialPreservesLedgerAndAlerts() = runBlocking {
        assumeTrue(Build.MODEL.contains("sdk_gphone") || Build.FINGERPRINT.contains("generic"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dependencies = EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java)
        val settings = dependencies.settings()
        val database = dependencies.database()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val options = settings.spendingAlerts.read()
        val waiting = settings.spendingAlerts.waitingIds()
        val top = settings.isNotificationEnabled()
        val expenses = database.expenseDao().getExpenseCount()
        val incomes = database.incomeDao().getIncomeCount()
        val posted = notifications.activeNotifications.map { it.key }.toSet()

        ActivityScenario.launch(SpendingAlertTrialActivity::class.java).use { scenario ->
            suspend fun expectSample(amount: String) {
                val expected = context.getString(R.string.spending_alert_amount, amount)
                withTimeout(5_000) {
                    var actual: String? = null
                    while (actual != expected) {
                        scenario.onActivity {
                            actual = it.findViewById<TextView>(R.id.tv_spending_amount)?.text?.toString()
                        }
                        if (actual != expected) delay(40)
                    }
                }
                onView(withId(R.id.tv_spending_preview))
                    .check(matches(isDisplayed()))
                    .check(matches(withText(R.string.spending_alert_sample)))
            }

            expectSample("4,500")
            onView(withText(R.string.spending_alert_demo_scooter)).perform(click())
            expectSample("24,500")
            onView(withText(R.string.spending_alert_demo_shop)).perform(click())
            expectSample("32,900")
            onView(withText(R.string.spending_alert_demo_cup)).perform(click())
            expectSample("4,500")
            val active = options.enabled && Settings.canDrawOverlays(context)
            onView(withId(if (active) R.id.btn_spending_confirm else R.id.btn_spending_secondary)).perform(click())
            withTimeout(5_000) { while (scenario.state != Lifecycle.State.DESTROYED) delay(40) }
        }

        assertEquals(options, settings.spendingAlerts.read())
        assertEquals(waiting, settings.spendingAlerts.waitingIds())
        assertEquals(top, settings.isNotificationEnabled())
        assertEquals(expenses, database.expenseDao().getExpenseCount())
        assertEquals(incomes, database.incomeDao().getIncomeCount())
        assertEquals(posted, notifications.activeNotifications.map { it.key }.toSet())
    }
}
