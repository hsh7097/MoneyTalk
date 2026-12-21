package com.sanha.moneytalk.feature.spendingalert

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import com.sanha.moneytalk.MoneyTalkApplication
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListActivity

/** 전화 팝업과 전체 통화 화면이 이 일반 앱 창을 덮을 수 있도록 별도 태스크에서 표시한다. */
class SpendingAlertActivity : ComponentActivity() {
    private val alerts get() = (application as MoneyTalkApplication).spendingAlerts.window

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.attributes = window.attributes.apply { extendSpendingBackground() }
        onBackPressedDispatcher.addCallback(this) { alerts.handle(this@SpendingAlertActivity) }
        if (!alerts.attach(this)) finishAndRemoveTask()
    }

    override fun onResume() {
        super.onResume()
        alerts.resumed(this)
    }

    override fun onDestroy() {
        alerts.detach(this)
        super.onDestroy()
    }

    internal fun display(content: SpendingAlertWindow.Content) {
        val view = SpendingAlertView(this, content.metrics)
        val notice = content.notice
        view.bind(notice, content.artwork, preview = false, close = { alerts.handle(this) }) { history ->
            if (isFinishing || isDestroyed) return@bind
            try {
                if (!alerts.locked() && alerts.allowed()) {
                    val single = notice.entries.singleOrNull()
                    val detail = when {
                        history != null -> TransactionDetailListActivity.monthlySpendingIntent(this, history)
                        single != null -> TransactionEditActivity.createIntent(this, expenseId = single.expenseId)
                        else -> TransactionDetailListActivity.spendingIntent(
                            this, notice.entries.map { it.expenseId }.toLongArray()
                        )
                    }
                    startActivity(detail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } catch (e: RuntimeException) {
                MoneyTalkLogger.w("[SpendingAlert] edit skipped: " + e.javaClass.simpleName)
            } finally {
                alerts.handle(this)
            }
        }
        setContentView(view)
    }
}
