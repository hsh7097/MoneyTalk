package com.sanha.moneytalk.feature.spendingalert

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.sanha.moneytalk.MoneyTalkApplication
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.dao.ExpenseDao
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.notification.NotificationAccessHelper
import com.sanha.moneytalk.receiver.NotificationTransactionService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

@AndroidEntryPoint
class SpendingAlertSettingsActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsDataStore
    @Inject lateinit var categoryProvider: CategoryProvider
    @Inject lateinit var expenseDao: ExpenseDao

    private var options = SpendingAlertOptions()
    private var panel: SpendingSettingsPanel? = null
    private var preview: SpendingAlertPreview? = null
    private var startDay = 1
    private lateinit var initialization: Job

    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        lifecycleScope.launch {
            // 시스템 설정을 여는 동안 앱 프로세스가 교체되어도 기존 대상과 조건을 유지한다.
            initialization.join()
            if (panel == null) return@launch
            val allowed = Settings.canDrawOverlays(this@SpendingAlertSettingsActivity)
            if (!allowed) message(R.string.spending_alert_permission_missing)
            update(options.copy(enabled = allowed))
        }
    }

    private val gif = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || Build.VERSION.SDK_INT < 28) return@registerForActivityResult
        lifecycleScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) { SpendingArtwork.importGif(applicationContext, uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            initialization.join()
            if (saved) update(options.copy(animated = true)) else message(R.string.spending_alert_art_fail)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialization = lifecycleScope.launch {
            try {
                val dark = when (settings.themeModeFlow.first()) {
                    "LIGHT" -> false
                    "DARK" -> true
                    else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                        Configuration.UI_MODE_NIGHT_YES
                }
                if (dark) setTheme(android.R.style.Theme_Material_NoActionBar)
                WindowCompat.setDecorFitsSystemWindows(window, false)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
                startDay = settings.getMonthStartDay()
                options = settings.spendingAlerts.read()
                setContentView(R.layout.activity_spending_alert_settings)
                panel = SpendingSettingsPanel(
                    this@SpendingAlertSettingsActivity, dark,
                    change = ::update, enable = ::enableAlerts, targets = ::chooseTargets,
                    notificationAccess = { NotificationAccessHelper.openNotificationListenerSettings(this@SpendingAlertSettingsActivity) },
                    preview = ::showPreview, pickGif = ::chooseGif, clearGif = ::clearGif
                )
                refresh()
            } catch (_: IOException) {
                message(R.string.spending_alert_error)
                finish()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (panel != null) refresh()
    }

    override fun onDestroy() {
        preview?.dismiss()
        super.onDestroy()
    }

    private fun refresh() {
        if (options.enabled && !Settings.canDrawOverlays(this)) {
            message(R.string.spending_alert_permission_missing)
            update(options.copy(enabled = false))
        } else {
            render()
        }
    }

    private fun render() {
        panel?.render(
            options, SpendingArtwork.customFile(this).isFile,
            NotificationAccessHelper.isNotificationListenerEnabled(this, NotificationTransactionService::class.java)
        )
    }

    private fun update(next: SpendingAlertOptions) {
        options = next
        render()
        lifecycleScope.launch {
            try {
                settings.spendingAlerts.save(next)
                if (!next.enabled) (application as MoneyTalkApplication).spendingAlerts.restorePending()
            } catch (_: IOException) {
                message(R.string.spending_alert_error)
                finish()
            }
        }
    }

    private fun enableAlerts() {
        if (options.enabled || Settings.canDrawOverlays(this)) {
            update(options.copy(enabled = !options.enabled))
            return
        }
        requestSpendingOverlay { permission.launch(it) }
    }

    private fun chooseTargets() {
        val snapshot = options
        lifecycleScope.launch {
            val byStore = snapshot.basis == SpendingBasis.MERCHANT
            val available = withContext(Dispatchers.IO) {
                if (byStore) {
                    (snapshot.merchants + expenseDao.getMerchantNamesForEmbedding())
                        .map(AlertMerchant::display).filter(String::isNotBlank).distinctBy(AlertMerchant::key)
                } else {
                    categoryProvider.getExpenseDisplayNames()
                }
            }
            if (isFinishing || options.basis != snapshot.basis) return@launch
            showSpendingTargets(snapshot, available) { selected ->
                update(if (byStore) options.copy(merchants = selected) else options.copy(categories = selected))
            }
        }
    }

    private fun showPreview(scene: SpendingExample) {
        if (preview?.isShowing == true) return
        val example = scene.sample(this, options, startDay)
        preview = SpendingAlertPreview(this, lifecycleScope, options, example).also { it.show() }
    }

    private fun chooseGif() {
        try {
            gif.launch(arrayOf("image/gif"))
        } catch (_: RuntimeException) {
            message(R.string.spending_alert_art_fail)
        }
    }

    private fun clearGif() {
        val file = SpendingArtwork.customFile(this)
        if (file.exists() && !file.delete()) message(R.string.spending_alert_error)
        refresh()
    }

    private fun message(id: Int) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, SpendingAlertSettingsActivity::class.java))
        }
    }
}

internal fun ComponentActivity.requestSpendingOverlay(launch: (Intent) -> Unit) {
    AlertDialog.Builder(this)
        .setTitle(R.string.spending_alert_permission_title)
        .setMessage(R.string.spending_alert_permission_body)
        .setNegativeButton(R.string.common_cancel, null)
        .setPositiveButton(R.string.spending_alert_permission_go) { _, _ ->
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            try {
                launch(intent)
            } catch (_: RuntimeException) {
                Toast.makeText(this, R.string.spending_alert_permission_fail, Toast.LENGTH_SHORT).show()
            }
        }
        .show()
}
