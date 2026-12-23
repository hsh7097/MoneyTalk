package com.sanha.moneytalk

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.firebase.AnalyticsHelper
import com.sanha.moneytalk.core.firebase.ForceUpdateChecker
import com.sanha.moneytalk.core.firebase.ForceUpdateState
import com.sanha.moneytalk.core.notification.SmsNotificationManager
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import com.sanha.moneytalk.core.ui.AppSnackbarBus
import com.sanha.moneytalk.core.ui.ForceUpdateDialog
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertController
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListActivity
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var snackbarBus: AppSnackbarBus
    @Inject
    lateinit var settingsDataStore: SettingsDataStore
    @Inject
    lateinit var forceUpdateChecker: ForceUpdateChecker
    @Inject
    lateinit var analyticsHelper: AnalyticsHelper
    @Inject
    lateinit var smsNotificationManager: SmsNotificationManager
    @Inject
    lateinit var spendingAlerts: SpendingAlertController

    /** Activity-scoped MainViewModel (동기화/권한/광고 통합 관리) */
    private val mainViewModel: MainViewModel by viewModels()

    private var pendingAlert by mutableStateOf<Bundle?>(null)
    private var lastAlertRequest = 0L
    private var restoreAlertOnFocus = false

    /** SMS 권한 요청 후 콜백 (권한 획득 시 호출) */
    private var pendingPermissionCallback: (() -> Unit)? = null

    private val smsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            Toast.makeText(this, getString(R.string.permission_sms_granted), Toast.LENGTH_SHORT).show()
            pendingPermissionCallback?.invoke()
        } else {
            Toast.makeText(this, getString(R.string.permission_sms_denied), Toast.LENGTH_LONG).show()
        }
        pendingPermissionCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            lastAlertRequest = savedInstanceState.getLong(ALERT_REQUEST)
            pendingAlert = savedInstanceState.getBundle(ALERT_DESTINATION)
        }
        readAlertIntent(intent, restoring = savedInstanceState != null)
        enableEdgeToEdge()

        setContent {
            val themeModeStr by settingsDataStore.themeModeFlow.collectAsStateWithLifecycle(initialValue = "SYSTEM")
            val themeMode = try {
                ThemeMode.valueOf(themeModeStr)
            } catch (_: Exception) {
                ThemeMode.SYSTEM
            }

            MoneyTalkTheme(themeMode = themeMode) {
                // 강제 업데이트 체크 (앱 사용 중 RTDB 변경 시 실시간 대응)
                val forceUpdateState by forceUpdateChecker.forceUpdateRequired
                    .collectAsStateWithLifecycle(initialValue = ForceUpdateState.NotRequired)

                if (forceUpdateState is ForceUpdateState.Required) {
                    ForceUpdateDialog(
                        state = forceUpdateState as ForceUpdateState.Required,
                        onUpdate = {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
                            )
                            startActivity(intent)
                        },
                        onExit = { finish() }
                    )
                }

                MoneyTalkApp(
                    alertRequest = pendingAlert?.let { lastAlertRequest },
                    onAlertHomeShown = ::openPendingAlert,
                    onRequestSmsPermission = { onGranted ->
                        checkAndRequestSmsPermission(onGranted)
                    },
                    onExitApp = { finish() },
                    snackbarBus = snackbarBus,
                    analyticsHelper = analyticsHelper
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readAlertIntent(intent, restoring = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(ALERT_REQUEST, lastAlertRequest)
        outState.putBundle(ALERT_DESTINATION, pendingAlert)
    }

    private fun readAlertIntent(incoming: Intent, restoring: Boolean) {
        if (incoming.action != ACTION_ALERT_HOME) return
        val request = incoming.getLongExtra(ALERT_REQUEST, 0L)
        val destination = incoming.getBundleExtra(ALERT_DESTINATION)
        val ids = destination?.getLongArray(ALERT_IDS)
        // Saved state owns restoration; a recreated Activity may receive its original launch Intent.
        setIntent(Intent(incoming).apply {
            action = null
            removeExtra(ALERT_REQUEST)
            removeExtra(ALERT_DESTINATION)
        })
        if (restoring || request == 0L || request == lastAlertRequest || ids == null ||
            ids.isEmpty() || ids.any { it <= 0L }
        ) return
        lastAlertRequest = request
        restoreAlertOnFocus = false
        pendingAlert = destination
    }

    private fun openPendingAlert(request: Long) {
        val destination = pendingAlert ?: return
        val ids = requireNotNull(destination.getLongArray(ALERT_IDS))
        val history = destination.getBundle(ALERT_HISTORY_SCOPE)
        if (request != lastAlertRequest || isFinishing || isDestroyed) return
        pendingAlert = null
        val detail = if (ids.size == 1 && history == null) {
            TransactionEditActivity.createIntent(this, expenseId = ids.single())
        } else {
            TransactionDetailListActivity.spendingIntent(this, ids).apply { if (history != null) putExtras(history) }
        }
        // Launch from MainActivity so Android places the detail above this home in its task.
        startActivity(detail)
    }

    override fun onResume() {
        super.onResume()
        smsNotificationManager.clearTransactionNotifications()
        restoreAlertOnFocus = pendingAlert == null
        if (hasWindowFocus()) restoreAlertIfFocused()
        mainViewModel.onAppResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) restoreAlertIfFocused()
    }

    private fun restoreAlertIfFocused() {
        if (!restoreAlertOnFocus) return
        // During onResume the old popup may still own focus. Wait until home actually takes it.
        restoreAlertOnFocus = false
        if (pendingAlert == null) spendingAlerts.restorePending(fromHome = true)
    }

    override fun onPause() {
        restoreAlertOnFocus = false
        super.onPause()
    }

    private fun checkAndRequestSmsPermission(onGranted: () -> Unit) {
        val allGranted = SMS_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (allGranted) {
            onGranted()
        } else {
            pendingPermissionCallback = onGranted
            smsPermissionLauncher.launch(SMS_PERMISSIONS)
        }
    }

    companion object {
        private const val ACTION_ALERT_HOME = "com.sanha.moneytalk.action.SPENDING_ALERT_HOME"
        private const val ALERT_REQUEST = "spending_alert_request"
        private const val ALERT_IDS = "spending_alert_expense_ids"
        private const val ALERT_DESTINATION = "spending_alert_destination"
        private const val ALERT_HISTORY_SCOPE = "spending_alert_history_scope"

        internal fun spendingAlertHomeIntent(context: Context, ids: LongArray, history: Bundle?): Intent =
            Intent(context, MainActivity::class.java).apply {
                action = ACTION_ALERT_HOME
                putExtra(ALERT_REQUEST, SystemClock.elapsedRealtimeNanos())
                putExtra(ALERT_DESTINATION, Bundle().apply {
                    putLongArray(ALERT_IDS, ids)
                    if (history != null) putBundle(ALERT_HISTORY_SCOPE, history)
                })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }

        private val SMS_PERMISSIONS = arrayOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS
        )
    }
}
