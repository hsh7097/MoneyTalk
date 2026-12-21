package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.SmsRegexRuleRepository
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** 최초 수신도 로컬 룰 저장까지만 기다린다. 원격 변경은 다음 매칭부터 반영한다. */
@Singleton
class SmsRegexRuleSyncService @Inject constructor(
    private val repository: SmsRegexRuleRepository,
    private val assetLoader: SmsRegexRuleAssetLoader,
    private val remoteLoader: SmsRegexRemoteRuleLoader
) {
    private val seedLock = Mutex()
    private var assetSeeded = false
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastAttemptAt = 0L

    suspend fun prepareRules(refreshRemote: Boolean) {
        seedLock.withLock {
            if (!assetSeeded) {
                try {
                    val rules = assetLoader.loadRules()
                    if (rules.isEmpty()) return
                    repository.seedAssetRules(rules)
                    assetSeeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MoneyTalkLogger.w("기본 문자 규칙 준비 실패: ${e.javaClass.simpleName}")
                    return
                }
            }
            val now = System.currentTimeMillis()
            if (!refreshRemote || now - lastAttemptAt in 0 until REMOTE_SYNC_MIN_INTERVAL_MS) return
            lastAttemptAt = now
            refreshScope.launch {
                try {
                    val remote = withTimeoutOrNull(REMOTE_TIMEOUT_MS) { remoteLoader.loadRules() }
                    if (!remote.isNullOrEmpty()) repository.mergeRemoteRules(remote)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MoneyTalkLogger.w("원격 문자 규칙 갱신 실패: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    private companion object {
        const val REMOTE_SYNC_MIN_INTERVAL_MS = 10L * 60L * 1000L
        const val REMOTE_TIMEOUT_MS = 5_000L
    }
}
