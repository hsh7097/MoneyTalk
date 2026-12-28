package com.sanha.moneytalk.feature.spendingalert

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.sanha.moneytalk.MainActivity
import com.sanha.moneytalk.MainViewModel
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.firebase.ForceUpdateState
import com.sanha.moneytalk.core.notification.NotificationAccessHelper
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 업데이트한 기존 사용자의 홈에서만 두 종류의 알림을 한 번 안내한다. */
internal class PaymentAlertGuide private constructor(private val activity: MainActivity) :
    DefaultLifecycleObserver {
    private val settings = activity.settingsDataStore
    private val dialog = Dialog(activity).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(R.layout.dialog_payment_guide)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setOnDismissListener { activity.lifecycle.removeObserver(this@PaymentAlertGuide) }
    }
    private val notification = dialog.findViewById<Button>(R.id.btn_payment_guide_notification)
    private val fullscreen = dialog.findViewById<Button>(R.id.btn_payment_guide_fullscreen)

    private fun show() {
        notification.setOnClickListener { enableNotification() }
        dialog.findViewById<Button>(R.id.btn_payment_guide_close).setOnClickListener { dialog.dismiss() }
        dialog.show()
        val metrics = activity.resources.displayMetrics
        val width = minOf(metrics.widthPixels - (32 * metrics.density).toInt(), (412 * metrics.density).toInt())
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        activity.lifecycle.addObserver(this)
    }

    // 설정 화면에서 돌아오면 실제 기기 권한과 앱 내 선택을 다시 확인한다.
    override fun onResume(owner: LifecycleOwner) {
        activity.lifecycleScope.launch {
            val allowed = NotificationAccessHelper.canPostTransactions(activity)
            val enabled = allowed && settings.isNotificationEnabled()
            val fullEnabled = settings.spendingAlerts.read().enabled && Settings.canDrawOverlays(activity)
            notification.isEnabled = !enabled
            notification.setText(
                when {
                    !allowed -> R.string.payment_guide_system_settings
                    enabled -> R.string.payment_guide_notification_on
                    else -> R.string.payment_guide_notification_enable
                }
            )
            fullscreen.setText(
                if (fullEnabled) R.string.payment_guide_fullscreen_on else R.string.payment_guide_fullscreen_open
            )
            fullscreen.setOnClickListener {
                if (fullEnabled) SpendingAlertSettingsActivity.open(activity) else {
                    dialog.dismiss()
                    SpendingAlertTrialActivity.open(activity)
                }
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        dialog.dismiss()
    }

    private fun enableNotification() {
        if (!NotificationAccessHelper.canPostTransactions(activity)) {
            NotificationAccessHelper.openTransactionNotificationSettings(activity)
            return
        }
        notification.isEnabled = false
        activity.lifecycleScope.launch {
            try {
                settings.saveNotificationEnabled(true)
                notification.setText(R.string.payment_guide_notification_on)
            } catch (_: IOException) {
                notification.isEnabled = true
                showError()
            }
        }
    }

    private fun showError() = Toast.makeText(activity, R.string.spending_alert_error, Toast.LENGTH_SHORT).show()

    companion object {
        const val EXTRA_OFFER = "com.sanha.moneytalk.OFFER_PAYMENT_ALERT_GUIDE"

        /** 홈 기본 가이드가 먼저라면 다음 일반 실행으로 미룬다. */
        fun defer(context: Context) {
            (context as? MainActivity)?.intent?.removeExtra(EXTRA_OFFER)
        }

        suspend fun showTrialCard(context: Context): Boolean {
            val activity = context as? MainActivity ?: return false
            val settings = activity.settingsDataStore
            // 기존 사용자에게 비교 안내를 보여주는 실행에서는 카드를 함께 띄우지 않는다.
            return settings.hasSeenScreenOnboardingFlow(SettingsDataStore.PAYMENT_ALERT_GUIDE).first() &&
                !settings.spendingAlerts.isCardDismissed() &&
                !(settings.spendingAlerts.read().enabled && Settings.canDrawOverlays(activity))
        }

        fun dismissTrialCard(context: Context) {
            val activity = context as? MainActivity ?: return
            defer(activity)
            activity.lifecycleScope.launch { activity.settingsDataStore.spendingAlerts.dismissCard() }
        }

        suspend fun offer(context: Context, main: MainViewModel, highlightCard: () -> Boolean) {
            val activity = context as? MainActivity ?: return
            if (!activity.intent.getBooleanExtra(EXTRA_OFFER, false)) return
            val settings = activity.settingsDataStore
            val introduced = settings.hasSeenScreenOnboardingFlow(SettingsDataStore.PAYMENT_ALERT_GUIDE).first()
            if (introduced && settings.hasSeenScreenOnboardingFlow(SettingsDataStore.SPENDING_ALERT_HINT).first()) {
                defer(activity)
                return
            }
            if (settings.isNotificationEnabled() && NotificationAccessHelper.canPostTransactions(activity) &&
                settings.spendingAlerts.read().enabled && Settings.canDrawOverlays(activity)
            ) {
                settings.markPaymentGuidanceSeen()
                defer(activity)
                return
            }
            // 홈을 떠나거나 다른 코치마크가 먼저 시작되면 호출 측의 effect와 함께 취소된다.
            delay(650)
            main.dialogUiState.first { !it.showSyncDialog && !it.showEngineSummary && !it.showFullSyncAdDialog }
            if (activity.forceUpdateChecker.forceUpdateRequired.first() is ForceUpdateState.Required) return
            if (settings.spendingAlerts.waitingIds().isNotEmpty()) return
            activity.lifecycle.withResumed {
                if (!activity.intent.getBooleanExtra(EXTRA_OFFER, false)) return@withResumed
                if (activity.isFinishing || !activity.spendingAlerts.canShowGuide()) return@withResumed
                if (introduced) {
                    if (!highlightCard()) return@withResumed
                } else {
                    PaymentAlertGuide(activity).show()
                }
                defer(activity)
                activity.lifecycleScope.launch { settings.markPaymentGuidanceSeen() }
            }
        }
    }
}
