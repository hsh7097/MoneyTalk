package com.sanha.moneytalk.feature.spendingalert

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import com.sanha.moneytalk.core.sms.SmsInput
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * On a disposable emulator with RECEIVE_SMS and overlay access, run this class with
 * `am instrument -e syntheticInboundSms true`. Android telephony delivers one local SMS-DELIVER
 * fixture to the real receiver. The test removes its ledger row; the emulator inbox keeps the SMS.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class SpendingAlertInboundSmsTest {
    @Test fun inboundReceiptStoresAndDisplaysOneSubscription() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("syntheticInboundSms") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.RECEIVE_SMS))
        assertTrue("Grant overlay access on the synthetic emulator", Settings.canDrawOverlays(context))
        val dependencies = EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java)
        val settings = dependencies.settings()
        val dao = dependencies.database().expenseDao()
        val previous = settings.spendingAlerts.read()
        val topNotification = settings.isNotificationEnabled()
        assertTrue("Run when the synthetic popup queue is empty", settings.spendingAlerts.waitingIds().isEmpty())
        val now = Instant.now()
        val printed = DateTimeFormatter.ofPattern("MM/dd HH:mm", Locale.ROOT)
            .withZone(ZoneId.systemDefault()).format(now)
        val body = "KB국민체크1234\n승인\n18,721원\nNETFLIX\n고객명\n홍*동님\n승인시각\n$printed"
        val arrival = AtomicReference<Pair<Long, String>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val time = SystemClock.elapsedRealtime()
                val sms = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.singleOrNull() ?: return
                if (sms.displayOriginatingAddress == "15881688" && sms.displayMessageBody == body) {
                    arrival.compareAndSet(null, time to SmsInput.key("15881688", body, sms.timestampMillis))
                }
            }
        }
        fun fixtureWindow() = WindowInspector.getGlobalWindowViews().asReversed().firstOrNull {
            it.findViewById<TextView>(R.id.tv_spending_store)?.text?.toString() ==
                it.context.getString(R.string.spending_alert_payment_at, "NETFLIX") &&
                it.findViewById<TextView>(R.id.tv_spending_amount)?.text?.contains("18,721") == true
        }

        // Register an independent clock at broadcast delivery; production SmsReceiver handles the payment.
        ContextCompat.registerReceiver(context, receiver,
            IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply { priority = IntentFilter.SYSTEM_HIGH_PRIORITY },
            Manifest.permission.BROADCAST_SMS, null, ContextCompat.RECEIVER_EXPORTED)
        try {
            settings.saveNotificationEnabled(false)
            settings.spendingAlerts.save(SpendingAlertOptions(enabled = true, categories = setOf("구독")))
            val pdu = inboundPdu(body, now)
            val decoded = requireNotNull(SmsMessage.createFromPdu(pdu, "3gpp"))
            assertEquals(SmsMessage.MessageClass.CLASS_1, decoded.messageClass)
            assertEquals("15881688", decoded.originatingAddress)
            assertEquals(body, decoded.messageBody)
            val automation = instrumentation.uiAutomation
            automation.adoptShellPermissionIdentity(Manifest.permission.MODIFY_PHONE_STATE)
            try {
                @Suppress("DEPRECATION") // Context.getSystemService(SmsManager::class.java) requires API 31.
                SmsManager.getDefault().injectSmsPdu(pdu, "3gpp", null)
            } finally {
                automation.dropShellPermissionIdentity()
            }
            var storedAt: Long? = null
            var visibleAt: Long? = null
            var heading: String? = null
            val (receivedAt, key) = withTimeout(60_000) {
                while (arrival.get() == null) delay(20)
                requireNotNull(arrival.get())
            }
            withTimeout(15_000) {
                while (storedAt == null || visibleAt == null) {
                    if (storedAt == null) dao.getExpenseBySmsId(key)?.let { row ->
                        storedAt = SystemClock.elapsedRealtime()
                        assertEquals("NETFLIX", row.storeName)
                        assertEquals(18721, row.amount)
                        assertEquals("구독", row.category)
                    }
                    if (visibleAt == null) instrumentation.runOnMainSync {
                        val view = fixtureWindow() ?: return@runOnMainSync
                        val title = view.findViewById<TextView>(R.id.tv_spending_group)
                        if (title.isShown) {
                            heading = title.text.toString()
                            assertEquals(view.context.getString(R.string.spending_alert_demo_title, "구독"), heading)
                            visibleAt = SystemClock.elapsedRealtime()
                        }
                    }
                    if (storedAt == null || visibleAt == null) delay(20)
                }
            }
            val result = "stored=구독 popup=$heading receipt_to_first_db_observation_ms=${storedAt!! - receivedAt} " +
                "receipt_to_first_visible_observation_ms=${visibleAt!! - receivedAt}"
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", result) })
        } finally {
            context.unregisterReceiver(receiver)
            instrumentation.runOnMainSync {
                fixtureWindow()?.findViewById<android.view.View>(R.id.btn_spending_confirm)?.performClick()
            }
            settings.spendingAlerts.save(previous)
            settings.saveNotificationEnabled(topNotification)
            arrival.get()?.second?.let { key -> dao.getExpenseBySmsId(key)?.let { dao.deleteById(it.id) } }
        }
        Unit
    }

    /** Single-segment 3GPP SMS-DELIVER with a class-1 UCS-2 payload and a UTC service timestamp. */
    private fun inboundPdu(body: String, now: Instant): ByteArray {
        fun semiOctets(digits: String): ByteArray =
            digits.chunked(2).map { it.reversed().toInt(16).toByte() }.toByteArray()

        val sender = "15881688"
        val timestamp = DateTimeFormatter.ofPattern("yyMMddHHmmss", Locale.ROOT).withZone(ZoneOffset.UTC)
        val payload = body.toByteArray(Charsets.UTF_16BE)
        require(payload.size <= 140)
        val address = byteArrayOf(sender.length.toByte(), 0x81.toByte()) + semiOctets(sender)
        return byteArrayOf(0, 4) + address + byteArrayOf(0, 0x19) +
            semiOctets(timestamp.format(now) + "00") + byteArrayOf(payload.size.toByte()) + payload
    }
}
