package com.sanha.moneytalk.receiver

import android.app.Notification
import android.content.ComponentName
import android.net.Uri
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.sanha.moneytalk.core.notification.FinancialAppDiscoveryRepository
import com.sanha.moneytalk.core.sms.SmsInstantProcessor
import com.sanha.moneytalk.core.sms.SmsFallbackScheduler
import com.sanha.moneytalk.core.sms.SmsInput
import com.sanha.moneytalk.core.sms.SmsReaderV2
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * 알림을 트리거로 사용해 거래 후보를 즉시 처리한다.
 *
 * SMS는 기존 BroadcastReceiver가 주 경로이고,
 * 메시지 앱 알림은 앱 프로세스가 죽어 있을 때 놓치던 RCS/비즈메시지 실시간 처리를 보완한다.
 * 금융 앱 알림은 SMS provider row가 없으므로 알림 본문 자체를 직접 처리한다.
 */
class NotificationTransactionService : NotificationListenerService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ServiceEntryPoint {
        fun instantProcessor(): SmsInstantProcessor
        fun dataRefreshEvent(): DataRefreshEvent
        fun smsReaderV2(): SmsReaderV2
        fun financialAppDiscoveryRepository(): FinancialAppDiscoveryRepository
        fun fallbackScheduler(): SmsFallbackScheduler
        fun spendingAlerts(): SpendingAlertController
    }

    companion object {
        private val SMS_URI = Uri.parse("content://sms/inbox")
        private val MMS_URI = Uri.parse("content://mms/inbox")
        private val RCS_URI = Uri.parse("content://im/chat")

        private const val DEDUP_TTL_MS = 5 * 60 * 1000L
        private const val LOOKBACK_MS = 2 * 60 * 1000L
        private const val RECENT_MESSAGE_LOOKUP_LIMIT = 20
        private val PROVIDER_RECHECK_DELAYS_MS = longArrayOf(500L, 1_500L, 3_000L)
    }

    private data class ProviderMessage(
        val address: String,
        val body: String,
        val timestamp: Long,
        val channel: String,
        val sentAt: Long? = null,
        val previousRcsId: String? = null
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val processedNotifications = ConcurrentHashMap<String, Long>()
    // 메인 스레드에서 수신·통화 중 알림만 추적한다. 알림 내용이나 발신자는 읽지 않는다.
    private val callKeys = mutableSetOf<String>()

    private val entryPoint: ServiceEntryPoint by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            ServiceEntryPoint::class.java
        )
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationContentParser.selfPackageName = applicationContext.packageName
        MoneyTalkLogger.i("[NotiService] 알림 리스너 연결")

        val current = runCatching { activeNotifications.toList() }.getOrElse { e ->
            MoneyTalkLogger.w("[NotiService] 활성 알림 조회 실패: ${e.message}")
            emptyList()
        }
        callKeys.clear()
        current.filter { it.notification.category == Notification.CATEGORY_CALL }.mapTo(callKeys) { it.key }
        entryPoint.spendingAlerts().callNotification(callKeys.isNotEmpty())
        scope.launch { processActiveNotifications(current) }
        scope.launch { entryPoint.financialAppDiscoveryRepository().refreshRemoteAppsIfNeeded() }
    }

    override fun onListenerDisconnected() {
        clearCalls()
        super.onListenerDisconnected()
        MoneyTalkLogger.w("[NotiService] 알림 리스너 연결 해제 → 재바인드 요청")
        val componentName = ComponentName(
            applicationContext,
            NotificationTransactionService::class.java
        )
        runCatching {
            requestRebind(componentName)
        }.onFailure { e ->
            MoneyTalkLogger.w("[NotiService] 알림 리스너 재바인드 요청 실패: ${e.message}")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.notification.category == Notification.CATEGORY_CALL) {
            if (callKeys.add(sbn.key)) entryPoint.spendingAlerts().callNotification(true)
            return
        }
        // 일부 전화 앱은 같은 키의 수신 알림을 부재중 알림으로 교체한다.
        removeCall(sbn.key)

        scope.launch {
            try {
                processNotification(sbn)
            } catch (e: Exception) {
                MoneyTalkLogger.e("[NotiService] 알림 처리 예외: ${e.message}")
            }
        }
    }

    private suspend fun processActiveNotifications(notifications: List<StatusBarNotification>) {
        if (notifications.isEmpty()) return

        MoneyTalkLogger.i("[NotiService] 활성 알림 재검사: ${notifications.size}건")
        notifications.forEach { sbn ->
            if (sbn.notification.category == Notification.CATEGORY_CALL) return@forEach
            runCatching {
                // 리스너 재연결은 기존 알림을 다시 보여주는 경로이므로 저장만 보강한다.
                processNotification(
                    sbn = sbn,
                    showUserNotification = false
                )
            }.onFailure { e ->
                MoneyTalkLogger.w("[NotiService] 활성 알림 처리 실패: ${e.message}")
            }
        }
    }

    private suspend fun processNotification(
        sbn: StatusBarNotification,
        showUserNotification: Boolean = true
    ) {
        val fallbackToken = entryPoint.fallbackScheduler().captureRequest()
        val parsed = NotificationContentParser.parse(
            sbn = sbn,
            requireSupportedPackage = false
        ) ?: return
        if (!NotificationContentParser.looksLikeFinancialMessage(parsed)) return

        val dedupKey = "${sbn.key}_${parsed.body.hashCode()}"
        cleanExpiredEntries()
        if (processedNotifications.putIfAbsent(dedupKey, System.currentTimeMillis()) != null) {
            return
        }

        val financialAppDiscoveryRepository = entryPoint.financialAppDiscoveryRepository()
        var isKnownFinancialApp = financialAppDiscoveryRepository
            .isSupportedFinancialApp(parsed.packageName)
        if (!isKnownFinancialApp && !NotificationContentParser.isMessagePackage(parsed.packageName)) {
            financialAppDiscoveryRepository.refreshRemoteAppsIfNeeded()
            isKnownFinancialApp = financialAppDiscoveryRepository
                .isSupportedFinancialApp(parsed.packageName)
        }
        if (isKnownFinancialApp) {
            processFinancialAppNotification(
                parsed = parsed,
                showUserNotification = showUserNotification
            )
            return
        }

        if (!NotificationContentParser.isMessagePackage(parsed.packageName)) {
            financialAppDiscoveryRepository.handleUnknownFinancialCandidate(
                packageName = parsed.packageName,
                displayName = resolveAppLabel(parsed.packageName)
            )
            return
        }

        val providerMessage = awaitRecentProviderMessage(parsed)
        if (providerMessage == null) {
            MoneyTalkLogger.w(
                "[NotiService] 최근 provider row 미발견: " +
                    "pkg=${parsed.packageName}, bodyLength=${parsed.body.length}"
            )
            return
        }

        processProviderMessage(
            message = providerMessage,
            showUserNotification = showUserNotification,
            fallbackToken = fallbackToken
        )
    }

    private suspend fun processFinancialAppNotification(
        parsed: NotificationContentParser.ParsedNotification,
        showUserNotification: Boolean
    ) {
        val instantProcessor = entryPoint.instantProcessor()
        val dataRefreshEvent = entryPoint.dataRefreshEvent()
        val appLabel = resolveAppLabel(parsed.packageName)

        when (val result = instantProcessor.processAppNotificationAndSave(
            packageName = parsed.packageName,
            appLabel = appLabel,
            body = parsed.body,
            timestampMillis = parsed.timestamp,
            showUserNotification = showUserNotification
        )) {
            is SmsInstantProcessor.Result.Expense -> {
                MoneyTalkLogger.i(
                    "[NotiService] 앱 알림 즉시 지출 저장: " +
                        "pkg=${parsed.packageName}, " +
                        "${result.entity.storeName} ${result.entity.amount}원"
                )
                dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            }

            is SmsInstantProcessor.Result.Income -> {
                MoneyTalkLogger.i(
                    "[NotiService] 앱 알림 즉시 수입 저장: " +
                        "pkg=${parsed.packageName}, ${result.entity.amount}원"
                )
                dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            }

            is SmsInstantProcessor.Result.Deferred -> {
                // Deferred is only produced for SMS provider financial candidates.
            }
            is SmsInstantProcessor.Result.Skipped -> {
                MoneyTalkLogger.i(
                    "[NotiService] 앱 알림 즉시 처리 스킵: " +
                        "pkg=${parsed.packageName}, body=${parsed.body.take(80)}"
                )
            }

            is SmsInstantProcessor.Result.Error -> {
                MoneyTalkLogger.w(
                    "[NotiService] 앱 알림 즉시 처리 실패: " +
                        "pkg=${parsed.packageName}, ${result.message}"
                )
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let { removeCall(it.key) }
    }

    private fun removeCall(key: String) {
        if (callKeys.remove(key) && callKeys.isEmpty()) entryPoint.spendingAlerts().callNotification(false)
    }

    private fun clearCalls() {
        if (callKeys.isEmpty()) return
        callKeys.clear()
        entryPoint.spendingAlerts().callNotification(false)
    }

    override fun onDestroy() {
        clearCalls()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun awaitRecentProviderMessage(
        parsed: NotificationContentParser.ParsedNotification
    ): ProviderMessage? {
        findRecentProviderMessage(parsed)?.let { return it }

        for (delayMs in PROVIDER_RECHECK_DELAYS_MS) {
            delay(delayMs)
            findRecentProviderMessage(parsed)?.let { return it }
        }

        return null
    }

    private fun findRecentProviderMessage(
        parsed: NotificationContentParser.ParsedNotification
    ): ProviderMessage? {
        val start = parsed.timestamp - LOOKBACK_MS
        val end = parsed.timestamp + LOOKBACK_MS
        return listOfNotNull(
            findRecentSms(parsed.candidateBodies, start, end),
            findRecentMms(parsed.candidateBodies, start, end),
            findRecentRcs(parsed.candidateBodies, start, end)
        ).minByOrNull { message ->
            abs(message.timestamp - parsed.timestamp)
        }
    }

    private fun findRecentSms(
        candidateBodies: Set<String>,
        start: Long,
        end: Long
    ): ProviderMessage? {
        return try {
            applicationContext.contentResolver.query(
                SMS_URI,
                arrayOf(
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.DATE_SENT
                ),
                "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} <= ?",
                arrayOf(start.toString(), end.toString()),
                "${Telephony.Sms.DATE} DESC LIMIT $RECENT_MESSAGE_LOOKUP_LIMIT"
            )?.use { cursor ->
                val addressIndex = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIndex = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIndex = cursor.getColumnIndex(Telephony.Sms.DATE)
                val sentAtIndex = cursor.getColumnIndex(Telephony.Sms.DATE_SENT)

                while (cursor.moveToNext()) {
                    val address = cursor.getString(addressIndex) ?: continue
                    val body = cursor.getString(bodyIndex) ?: continue
                    val timestamp = cursor.getLong(dateIndex)
                    if (matchesCandidateBody(body, candidateBodies)) {
                        return ProviderMessage(
                            address = address,
                            body = body,
                            timestamp = timestamp,
                            channel = "sms_inbox",
                            sentAt = if (sentAtIndex >= 0) cursor.getLong(sentAtIndex) else 0L
                        )
                    }
                }
                null
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("[NotiService] SMS provider 조회 실패: ${e.message}")
            null
        }
    }

    private fun findRecentMms(
        candidateBodies: Set<String>,
        start: Long,
        end: Long
    ): ProviderMessage? {
        val startSec = start / 1000L
        val endSec = end / 1000L
        return try {
            val smsReaderV2 = entryPoint.smsReaderV2()
            applicationContext.contentResolver.query(
                MMS_URI,
                arrayOf("_id", "date"),
                "date >= ? AND date <= ?",
                arrayOf(startSec.toString(), endSec.toString()),
                "date DESC LIMIT $RECENT_MESSAGE_LOOKUP_LIMIT"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex("_id")
                val dateIndex = cursor.getColumnIndex("date")

                while (cursor.moveToNext()) {
                    val mmsId = cursor.getString(idIndex) ?: continue
                    val timestamp = cursor.getLong(dateIndex) * 1000L
                    val body = smsReaderV2.getMmsTextBody(applicationContext.contentResolver, mmsId)
                        ?: continue
                    if (!matchesCandidateBody(body, candidateBodies)) continue

                    val address = smsReaderV2.getMmsAddress(applicationContext.contentResolver, mmsId)
                    if (address == "unknown" || address.isBlank()) continue
                    return ProviderMessage(
                        address = address,
                        body = body,
                        timestamp = timestamp,
                        channel = "mms_inbox"
                    )
                }
                null
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("[NotiService] MMS provider 조회 실패: ${e.message}")
            null
        }
    }

    private fun findRecentRcs(
        candidateBodies: Set<String>,
        start: Long,
        end: Long
    ): ProviderMessage? {
        return try {
            val smsReaderV2 = entryPoint.smsReaderV2()
            applicationContext.contentResolver.query(
                RCS_URI,
                arrayOf("address", "body", "date"),
                "date >= ? AND date <= ?",
                arrayOf(start.toString(), end.toString()),
                "date DESC LIMIT $RECENT_MESSAGE_LOOKUP_LIMIT"
            )?.use { cursor ->
                val addressIndex = cursor.getColumnIndex("address")
                val bodyIndex = cursor.getColumnIndex("body")
                val dateIndex = cursor.getColumnIndex("date")

                while (cursor.moveToNext()) {
                    val address = cursor.getString(addressIndex) ?: continue
                    val rawBody = cursor.getString(bodyIndex) ?: continue
                    val body = smsReaderV2.extractRcsText(rawBody)
                    val timestamp = cursor.getLong(dateIndex)
                    if (matchesCandidateBody(body, candidateBodies)) {
                        return ProviderMessage(
                            address = address,
                            body = body,
                            timestamp = timestamp,
                            channel = "rcs_im_chat",
                            previousRcsId = smsReaderV2.previousRcsId(address, rawBody, body, timestamp)
                        )
                    }
                }
                null
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("[NotiService] RCS provider 조회 실패: ${e.message}")
            null
        }
    }

    private suspend fun processProviderMessage(
        message: ProviderMessage,
        showUserNotification: Boolean,
        fallbackToken: SmsFallbackScheduler.RequestToken?
    ) {
        val instantProcessor = entryPoint.instantProcessor()
        val dataRefreshEvent = entryPoint.dataRefreshEvent()

        try {
            // 알림과 가까운 행은 수신 시각으로 찾고, 저장 키는 직접 수신·일괄 동기화와 맞춘다.
            val input = message.sentAt?.let {
                SmsInput.fromInbox(message.address, message.body, message.timestamp, it)
            }
            val previous = message.previousRcsId ?: input?.previousId
            if (previous != null && instantProcessor.alreadyHandled(previous)) return
            val timestamp = input?.date ?: message.timestamp
            when (val result = instantProcessor.processAndSave(
                address = message.address,
                body = message.body,
                timestampMillis = timestamp,
                showUserNotification = showUserNotification
            )) {
                is SmsInstantProcessor.Result.Expense -> {
                    MoneyTalkLogger.i(
                        "[NotiService] ${message.channel} 즉시 지출 저장: " +
                            "${result.entity.storeName} ${result.entity.amount}원"
                    )
                    dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
                }

                is SmsInstantProcessor.Result.Income -> {
                    MoneyTalkLogger.i(
                        "[NotiService] ${message.channel} 즉시 수입 저장: ${result.entity.amount}원"
                    )
                    dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
                }

                is SmsInstantProcessor.Result.Deferred -> {
                    entryPoint.fallbackScheduler().enqueue(
                        message.address, message.body, timestamp, fallbackToken
                    )
                    dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.SMS_RECEIVED)
                }
                is SmsInstantProcessor.Result.Skipped -> {
                    if (shouldRequestBatchRefresh(message.channel)) {
                        MoneyTalkLogger.i(
                            "[NotiService] ${message.channel} 즉시 처리 스킵 → 배치 동기화 대기"
                        )
                        dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.SMS_RECEIVED)
                    } else {
                        MoneyTalkLogger.i(
                            "[NotiService] ${message.channel} 즉시 처리 스킵"
                        )
                    }
                }

                is SmsInstantProcessor.Result.Error -> {
                    MoneyTalkLogger.w(
                        "[NotiService] ${message.channel} 즉시 처리 실패: ${result.message}"
                    )
                    if (shouldRequestBatchRefresh(message.channel)) {
                        dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.SMS_RECEIVED)
                    }
                }
            }
        } catch (e: Exception) {
            MoneyTalkLogger.e("[NotiService] provider 메시지 처리 예외: ${e.message}")
            if (shouldRequestBatchRefresh(message.channel)) {
                dataRefreshEvent.emitSuspend(DataRefreshEvent.RefreshType.SMS_RECEIVED)
            }
        }
    }

    /**
     * sms_inbox는 [SmsReceiver]가 주 경로이므로 알림 보조 경로 실패 시에도
     * 추가 배치 동기화를 강제하지 않는다.
     *
     * MMS/RCS는 알림 보조 경로가 사실상 실시간 복구 역할을 하므로,
     * 즉시 파싱 실패 시 배치 동기화로 한 번 더 태운다.
     */
    private fun shouldRequestBatchRefresh(channel: String): Boolean {
        return channel == "mms_inbox" || channel == "rcs_im_chat"
    }

    private fun matchesCandidateBody(
        body: String,
        candidateBodies: Set<String>
    ): Boolean {
        val normalizedBody = normalizeWhitespace(body)
        if (normalizedBody.length < 8) return false

        return candidateBodies.any { candidate ->
            normalizedBody == candidate ||
                normalizedBody.contains(candidate) ||
                candidate.contains(normalizedBody)
        }
    }

    private fun normalizeWhitespace(text: String): String =
        text.replace(Regex("""\s+"""), " ").trim()

    private fun cleanExpiredEntries() {
        val now = System.currentTimeMillis()
        processedNotifications.entries.removeIf { now - it.value > DEDUP_TTL_MS }
    }

    @Suppress("DEPRECATION")
    private fun resolveAppLabel(packageName: String): String {
        return runCatching {
            val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(applicationInfo).toString()
        }.getOrElse {
            packageName.substringAfterLast('.')
        }
    }
}
