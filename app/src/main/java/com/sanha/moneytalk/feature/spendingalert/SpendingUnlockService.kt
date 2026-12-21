package com.sanha.moneytalk.feature.spendingalert

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.annotation.MainThread
import androidx.core.app.NotificationCompat
import com.sanha.moneytalk.MoneyTalkApplication
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.util.MoneyTalkLogger

/** 미확인 결제가 있을 때만 잠금 해제와 통화 종료를 기다린다. */
class SpendingUnlockService : Service() {
    companion object {
        private const val CHANNEL = "spending_unlock"
        private const val NOTICE_ID = 16042
        private const val SKIP = "com.sanha.moneytalk.action.SKIP_WAITING_ALERT"
        private var requested = false
        private var running = false

        @MainThread
        internal fun start(context: Context) {
            if (requested) return
            try {
                context.startForegroundService(Intent(context, SpendingUnlockService::class.java))
                requested = true
            } catch (e: RuntimeException) {
                // 백그라운드 시작이 제한되더라도 대기 ID와 상단 알림을 유지한다.
                MoneyTalkLogger.w("[SpendingAlert] unlock wait unavailable: " + e.javaClass.simpleName)
            }
        }

        @MainThread
        internal fun stop(context: Context) {
            requested = false
            if (running) context.stopService(Intent(context, SpendingUnlockService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = (application as MoneyTalkApplication).spendingAlerts
        if (intent?.action == SKIP) {
            if (requested) controller.skipWaiting()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.spending_alert_wait_channel), NotificationManager.IMPORTANCE_LOW)
            )
            val skip = PendingIntent.getService(
                this, 0, Intent(this, SpendingUnlockService::class.java).setAction(SKIP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notice = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.spending_alert_wait_body))
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setOngoing(true)
                .setSilent(true)
                .setShowWhen(false)
                .addAction(0, getString(R.string.spending_alert_wait_skip), skip)
                .build()
            startForeground(NOTICE_ID, notice)
            running = true
            // 시작 요청과 서비스 생성 사이에 잠금이 풀리거나 대기 건이 취소될 수 있다.
            if (!requested) stopSelf(startId) else controller.restorePending()
        } catch (e: RuntimeException) {
            MoneyTalkLogger.w("[SpendingAlert] unlock wait failed: " + e.javaClass.simpleName)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        requested = false
        super.onDestroy()
    }
}
