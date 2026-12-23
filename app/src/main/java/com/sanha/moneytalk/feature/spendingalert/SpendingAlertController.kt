package com.sanha.moneytalk.feature.spendingalert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** 실시간 신규 지출만 받는다. 사용자가 응답할 때까지 거래 ID만 보관한다. */
@Singleton
class SpendingAlertController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsDataStore,
    private val expenses: ExpenseRepository,
    private val incomes: IncomeRepository,
    private val exclusions: SmsExclusionRepository,
    private val cards: OwnedCardRepository
) {
    private val calls = SpendingCallGuard(context) { restorePending() }
    internal val window = SpendingAlertWindow(context, calls)
    // 다음 결제를 조회하는 도중 기존 창을 닫을 수 있다. 메인 스레드에서만 접근한다.
    private val closing = mutableSetOf<Long>()

    internal fun canShowGuide() = !window.locked() && !window.isShowing()

    private val store get() = settings.spendingAlerts
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var listening = false
    // mutex 안에서만 접근한다. 통화 대기 중에도 새 결제·홈 진입의 전면 표시 요청을 보존한다.
    private var foregroundRequested = false
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                window.hideIfLocked()
                return
            }
            if (intent.action != Intent.ACTION_USER_PRESENT && intent.action != Intent.ACTION_SCREEN_ON) return
            val result = goAsync()
            scope.launch {
                try {
                    // 화면이 먼저 켜진 경우에만 잠금 상태가 갱신될 시간을 준다.
                    if (intent.action == Intent.ACTION_SCREEN_ON) delay(250)
                    guarded(timeoutMillis = 7_000) { flush() }
                } finally {
                    result.finish()
                }
            }
        }
    }

    fun restorePending(fromHome: Boolean = false) {
        scope.launch {
            guarded(timeoutMillis = 7_000) {
                flush(fromHome = fromHome)
            }
        }
    }

    @MainThread
    internal fun callNotification(active: Boolean) = calls.callNotification(active)

    @MainThread
    fun openedFromNotification(id: Long) {
        window.dismissIfShowing(id)
        acknowledge(setOf(id))
    }

    internal fun skipWaiting() {
        scope.launch {
            guarded {
                val ids = store.waitingIds()
                withContext(Dispatchers.Main.immediate) { ids.forEach(window::dismissIfShowing) }
                finishPending(ids)
                true
            }
        }
    }

    suspend fun showIfEligible(id: Long, receivedAt: Long, onCategoryMismatch: () -> Unit = {}): Boolean = guarded {
        val options = store.read()
        if (!options.enabled || !window.allowed()) return@guarded false
        // 저장 중 고정 규칙이 적용될 수 있으므로 저장 후 행을 사용한다.
        val row = expenses.getExpenseById(id) ?: return@guarded false
        if (!SpendingAlertPolicy.fresh(receivedAt, row.dateTime, System.currentTimeMillis())) return@guarded false
        if (SpendingAlertPolicy.group(row, options, onCategoryMismatch) == null) return@guarded false
        val visible = VisibleTransactions.load(exclusions, cards)
        if (visible.expenses(listOf(row)).isEmpty()) return@guarded false
        store.queue(id)
        flush(incoming = id)
    }

    /** 분류 필터로 놓친 결제만 새로 알린다. 이미 표시한 결제는 같은 창 안에서만 갱신한다. */
    suspend fun onReceiptClassified(id: Long, missedAt: Long): Boolean {
        if (missedAt > 0L) return showIfEligible(id, missedAt)
        return guarded(timeoutMillis = 7_000) {
            if (id !in store.waitingIds()) return@guarded false
            val shown = withContext(Dispatchers.Main.immediate) { window.invalidateCategory(id) }
                ?: return@guarded false
            flush(refreshing = shown)
        }
    }

    private fun listen() {
        if (listening) return
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // USER_PRESENT는 별도 UID인 SystemUI가 보낸다. 시스템 보호 신호만 받고 실 잠금 여부를 재확인한다.
        ContextCompat.registerReceiver(context, unlock, filter, ContextCompat.RECEIVER_EXPORTED)
        listening = true
    }

    private suspend fun flush(
        incoming: Long? = null,
        fromHome: Boolean = false,
        refreshing: SpendingAlertWindow.Content? = null
    ): Boolean {
        val ids = store.waitingIds()
        if (ids.isEmpty()) {
            stopListening()
            return false
        }
        listen()
        if (incoming != null || fromHome) foregroundRequested = true
        if (waitIfBlocked()) return incoming != null && incoming in ids
        val options = store.read()
        val content = if (options.enabled && window.allowed()) {
            // 전화만 왔다 간 경우에는 기존 화면의 포커스와 애니메이션을 건드리지 않는다.
            if (withContext(Dispatchers.Main.immediate) { window.matches(ids) }) {
                if (!foregroundRequested) return true
                val shown = withContext(Dispatchers.Main.immediate) { window.bringForward() }
                if (shown) foregroundRequested = false
                return shown
            }
            val visible = VisibleTransactions.load(exclusions, cards)
            val selected = visible.expenses(expenses.getExpensesByIds(ids)).filter {
                SpendingAlertPolicy.group(it, options) != null
            }
            prepare(selected, options, visible, fromLock = refreshing?.notice?.fromLock ?: (incoming == null))
        } else null
        if (waitIfBlocked()) return incoming != null && incoming in ids
        val eligible = content?.entries.orEmpty().map { it.expenseId }.toSet()
        if (eligible != ids) finishPending(ids - eligible)
        if (content == null) return false
        val shown = present(content, options, bringForward = foregroundRequested, refreshing = refreshing)
        if (shown && refreshing == null) foregroundRequested = false
        return (shown || waitIfBlocked()) && (incoming == null || incoming in eligible)
    }

    private suspend fun waitIfBlocked(): Boolean = withContext(Dispatchers.Main.immediate) {
        val locked = window.locked()
        if (locked) calls.stop()
        if (locked || calls.shouldWait()) {
            if (window.allowed() && (locked || !window.isShowing())) SpendingUnlockService.start(context)
            true
        } else {
            SpendingUnlockService.stop(context)
            false
        }
    }

    private suspend fun finishPending(ids: Set<Long>) {
        store.remove(ids)
        if (store.waitingIds().isEmpty()) stopListening()
    }

    private suspend fun stopListening() {
        foregroundRequested = false
        withContext(Dispatchers.Main.immediate) {
            window.dismiss()
            calls.stop()
            SpendingUnlockService.stop(context)
        }
        if (!listening) return
        context.unregisterReceiver(unlock)
        listening = false
    }

    @MainThread
    private fun acknowledge(ids: Set<Long>) {
        closing.addAll(ids)
        scope.launch {
            try {
                mutex.withLock { finishPending(ids) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MoneyTalkLogger.w("[SpendingAlert] acknowledgement failed: " + e.javaClass.simpleName)
            } finally {
                withContext(Dispatchers.Main.immediate) { closing.removeAll(ids) }
            }
        }
    }

    private suspend fun prepare(
        purchases: List<ExpenseEntity>,
        options: SpendingAlertOptions,
        visible: VisibleTransactions,
        fromLock: Boolean
    ): SpendingNotice? {
        if (purchases.isEmpty()) return null
        val startDay = settings.getMonthStartDay()
        val periods = purchases.associateWith { AlertPeriod.at(it.dateTime, startDay) }
        val from = periods.values.minOf { it.previousStart }
        val to = periods.values.maxOf { it.through }
        val rows = visible.expenses(expenses.getExpensesByDateRangeOnce(from, to))
        val returned = incomes.returnedByPurchase(rows, visible::incomes)
        val alerts = purchases.mapNotNull { purchase ->
            SpendingAlertPolicy.summarize(purchase, rows, returned, options, periods.getValue(purchase))
        }
        if (alerts.isEmpty()) return null
        return SpendingNotice(alerts, fromLock)
    }

    private suspend fun present(
        content: SpendingNotice,
        options: SpendingAlertOptions,
        bringForward: Boolean,
        refreshing: SpendingAlertWindow.Content?
    ): Boolean {
        val art = SpendingArtwork.load(context, content.scene, options.animated)
        if (store.read() != options) return false
        return withContext(Dispatchers.Main.immediate) {
            val unread = content.entries.filterNot { it.expenseId in closing }
            if (unread.isEmpty()) return@withContext false
            // 이미지 준비 도중 수신된 전화도 창을 붙이기 직전에 한 번 더 검사한다.
            if (calls.shouldWait()) return@withContext false
            window.show(content.copy(entries = unread), art, options.metrics, bringForward, refreshing) {
                acknowledge(unread.map { it.expenseId }.toSet())
            }
        }
    }

    private suspend fun guarded(timeoutMillis: Long = 3_000, block: suspend () -> Boolean): Boolean = try {
        withTimeoutOrNull(timeoutMillis) { withContext(Dispatchers.IO) { mutex.withLock { block() } } } ?: false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MoneyTalkLogger.w("[SpendingAlert] display skipped: " + e.javaClass.simpleName)
        false
    }
}
