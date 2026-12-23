package com.sanha.moneytalk.feature.spendingalert

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.annotation.MainThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference

/** 배경은 화면 끝까지 그리고, 시스템 바와 카메라 영역의 여백은 SpendingAlertView의 내용에만 준다. */
internal fun WindowManager.LayoutParams.extendSpendingBackground() {
    if (Build.VERSION.SDK_INT >= 30) {
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    } else if (Build.VERSION.SDK_INT >= 28) {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
}

/** 거래 정보는 Intent와 저장 상태에 넣지 않고, 확인한 ID만 대기열에서 지운다. */
internal class SpendingAlertWindow(private val app: Context, private val calls: SpendingCallGuard) {
    internal class Content(
        val notice: SpendingNotice,
        val artwork: SpendingArtwork,
        val metrics: SpendingMetrics,
        val onHandled: () -> Unit
    ) {
        val ids = notice.entries.map { it.expenseId }.toSet()
        var stale = false
    }

    private var content: Content? = null
    private var owner: WeakReference<SpendingAlertActivity>? = null
    private var launch: CompletableDeferred<Boolean>? = null
    private val activity get() = owner?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    @MainThread
    fun isShowing() = activity != null || launch != null

    @MainThread
    fun matches(ids: Set<Long>) = activity != null && content?.let { !it.stale && it.ids == ids } == true

    // 통화 중에 갱신이 보류돼도 다음 표시 때 같은 ID로 이전 분류를 재사용하지 않는다.
    @MainThread
    fun invalidateCategory(id: Long): Content? =
        content?.takeIf { id in it.ids }?.also { it.stale = true }

    fun locked() = !app.getSystemService(PowerManager::class.java).isInteractive ||
        app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun allowed(): Boolean {
        if (!Settings.canDrawOverlays(app)) return false
        return when (app.getSystemService(NotificationManager::class.java).currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> true
            else -> false
        }
    }

    @MainThread
    fun hideIfLocked() {
        if (locked() && content != null) {
            if (allowed()) SpendingUnlockService.start(app)
            dismiss()
        }
    }

    @MainThread
    fun dismissIfShowing(id: Long) {
        if (content?.ids?.contains(id) == true) dismiss()
    }

    @MainThread
    suspend fun show(
        notice: SpendingNotice,
        artwork: SpendingArtwork,
        metrics: SpendingMetrics,
        requestFocus: Boolean,
        refreshing: Content? = null,
        onHandled: () -> Unit
    ): Boolean {
        if (locked() || !allowed() || calls.shouldWait()) return false
        // 집계나 이미지 준비 중 닫힌 창을 다시 띄우거나 다른 결제의 창을 바꾸지 않는다.
        if (refreshing != null && refreshing !== content) return false
        val next = Content(notice, artwork, metrics, onHandled)
        content = next
        val current = activity
        current?.display(next)
        if (refreshing != null || (current != null && !requestFocus)) return true
        return bringForward()
    }

    @MainThread
    suspend fun bringForward(): Boolean {
        if (locked() || !allowed() || calls.shouldWait()) return false
        if (activity?.hasWindowFocus() == true) return true
        // 시작 요청이 예외 없이 차단될 수도 있다. 실제 화면이 열려야 상단 알림을 조용히 보낸다.
        val result = CompletableDeferred<Boolean>()
        launch = result
        try {
            app.startActivity(Intent(app, SpendingAlertActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
            ))
            return withTimeoutOrNull(1_500L) { result.await() } == true
        } finally {
            if (launch === result) {
                launch = null
                if (activity == null) content = null
            }
        }
    }

    fun attach(screen: SpendingAlertActivity): Boolean {
        val current = content ?: return false
        if (locked() || !allowed() || (launch != null && calls.shouldWait())) {
            launch?.complete(false)
            return false
        }
        owner = WeakReference(screen)
        screen.display(current)
        return true
    }

    fun resumed(screen: SpendingAlertActivity) {
        if (screen !== activity) return
        when {
            locked() -> hideIfLocked()
            !allowed() -> dismiss()
            else -> launch?.complete(true)
        }
    }

    fun detach(screen: SpendingAlertActivity) {
        if (owner?.get() !== screen) return
        owner = null
        if (!screen.isChangingConfigurations) content = null
    }

    fun handle(screen: SpendingAlertActivity) {
        if (screen !== activity) return
        val handled = content?.onHandled
        dismiss()
        handled?.invoke()
    }

    @MainThread
    fun dismiss() {
        val current = activity
        owner = null
        content = null
        launch?.complete(false)
        current?.finishAndRemoveTask()
    }
}
