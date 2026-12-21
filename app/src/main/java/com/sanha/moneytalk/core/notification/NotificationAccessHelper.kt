package com.sanha.moneytalk.core.notification

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import com.sanha.moneytalk.R

object NotificationAccessHelper {

    private const val ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"

    /** 외부 알림을 읽는 권한과 별개로 앱과 상단 거래 알림 채널을 모두 확인한다. */
    fun canPostTransactions(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(SmsNotificationManager.CHANNEL_ID)
        return manager.areNotificationsEnabled() && channel != null &&
            channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun openTransactionNotificationSettings(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val intent = if (manager.areNotificationsEnabled()) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, SmsNotificationManager.CHANNEL_ID)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        try {
            context.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.payment_guide_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun isNotificationListenerEnabled(
        context: Context,
        listenerServiceClass: Class<*>
    ): Boolean {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            ENABLED_NOTIFICATION_LISTENERS
        ).orEmpty()
        if (enabledListeners.isBlank()) return false

        val targetComponent = ComponentName(context, listenerServiceClass).flattenToString()
        return enabledListeners
            .split(':')
            .any { it == targetComponent }
    }

    fun openNotificationListenerSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(intent)
        }.onFailure {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }
}
