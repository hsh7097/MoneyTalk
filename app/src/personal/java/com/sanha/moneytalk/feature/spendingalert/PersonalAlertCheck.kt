package com.sanha.moneytalk.feature.spendingalert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.provider.Telephony
import com.sanha.moneytalk.MoneyTalkApplication
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.sms.SmsFilter
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.security.MessageDigest
import javax.inject.Inject

private const val CHECK_PREFS = "personal_alert_check"
private const val EXPIRES = "expires"
private const val TARGET = "target"
private const val VALID_MS = 30 * 60_000L

/** 셸에서 등록하는 값은 발신번호와 일회용 문구를 함께 해시한 값 두 개뿐이다. */
@AndroidEntryPoint
class PersonalAlertCheckSetup : BroadcastReceiver() {
    @Inject lateinit var settings: SettingsDataStore
    @Inject lateinit var expenses: ExpenseRepository

    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(CHECK_PREFS, Context.MODE_PRIVATE)
        if (intent.action == "com.sanha.moneytalk.END_ALERT_CHECK") {
            prefs.edit().clear().apply()
            return
        }
        if (intent.action != "com.sanha.moneytalk.START_ALERT_CHECK") return
        val keys = listOfNotNull(intent.getStringExtra("first"), intent.getStringExtra("second")).toSet()
        if (keys.size != 2 || keys.any { !it.matches(Regex("[a-f0-9]{64}")) }) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = settings.spendingAlerts
                val options = store.read()
                if (!options.enabled || !Settings.canDrawOverlays(context) || store.waitingIds().isNotEmpty()) {
                    pending.resultCode = 2
                    return@launch
                }
                val latest = expenses.getRecentExpenses(200).firstOrNull {
                    val bank = SmsFilter.bankSender(it.senderAddress)
                    (bank == "15881688" || bank in SmsFilter.kbBankSenders) &&
                        SpendingAlertPolicy.group(it, options) != null
                }
                if (latest == null) {
                    pending.resultCode = 3
                    return@launch
                }
                prefs.edit().clear().putLong(TARGET, latest.id)
                    .putLong(EXPIRES, System.currentTimeMillis() + VALID_MS)
                    .apply { keys.forEach { putBoolean(it, true) } }.apply()
                pending.resultCode = 1
            } finally {
                pending.finish()
            }
        }
    }
}

/** 금융 문자 파서를 우회해 거래를 저장하지 않는다. 기존 결제 ID만 전면 알림에 재사용한다. */
@AndroidEntryPoint
class PersonalAlertCheckSms : BroadcastReceiver() {
    @Inject lateinit var settings: SettingsDataStore

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val prefs = context.getSharedPreferences(CHECK_PREFS, Context.MODE_PRIVATE)
        val id = prefs.getLong(TARGET, -1L)
        if (id <= 0) return
        if (prefs.getLong(EXPIRES, 0L) - System.currentTimeMillis() !in 1..VALID_MS) {
            prefs.edit().clear().apply()
            return
        }
        val sms = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.singleOrNull() ?: return
        val body = sms.displayMessageBody?.trim() ?: return
        if (!body.matches(Regex("MoneyTalk-Test[12]-[a-f0-9]{20}"))) return
        val sender = SmsFilter.normalizeAddress(sms.displayOriginatingAddress ?: return)
        val key = MessageDigest.getInstance("SHA-256").digest("$sender|$body".toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (!prefs.getBoolean(key, false)) return
        prefs.edit().remove(key).apply()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = settings.spendingAlerts
                if (store.waitingIds().isNotEmpty() || !Settings.canDrawOverlays(context)) return@launch
                store.queue(id)
                (context.applicationContext as MoneyTalkApplication).spendingAlerts.restorePending()
            } finally {
                pending.finish()
            }
        }
    }
}
