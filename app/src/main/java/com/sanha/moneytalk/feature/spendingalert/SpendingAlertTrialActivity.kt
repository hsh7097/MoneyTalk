package com.sanha.moneytalk.feature.spendingalert

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewStub
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.children
import androidx.lifecycle.lifecycleScope
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 앱 안에서 예시만 렌더링한다. 실제 알림 창이나 거래 처리 경로를 거치지 않는다. */
@AndroidEntryPoint
class SpendingAlertTrialActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsDataStore

    private var preview: Job? = null
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(this)) enable() else {
            message(R.string.spending_alert_permission_missing)
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        lifecycleScope.launch {
            try {
                settings.markPaymentGuidanceSeen()
                showExamples(settings.spendingAlerts.read(), settings.getMonthStartDay())
            } catch (_: IOException) {
                message(R.string.spending_alert_error)
                finish()
            }
        }
    }

    private fun showExamples(options: SpendingAlertOptions, startDay: Int) {
        val screen = SpendingAlertView(this, options.metrics)
        val choices = screen.findViewById<ViewStub>(R.id.stub_spending_examples).inflate() as RadioGroup
        val confirm = screen.findViewById<Button>(R.id.btn_spending_confirm)
        val later = screen.findViewById<Button>(R.id.btn_spending_secondary)
        val active = options.enabled && Settings.canDrawOverlays(this)
        confirm.isEnabled = false
        later.setText(R.string.payment_trial_later)
        later.visibility = if (active) View.GONE else View.VISIBLE
        confirm.setText(if (active) R.string.common_confirm else R.string.payment_trial_enable)
        confirm.setOnClickListener {
            when {
                active -> finish()
                Settings.canDrawOverlays(this) -> enable()
                else -> requestSpendingOverlay { permission.launch(it) }
            }
        }
        choices.setOnCheckedChangeListener { group, checkedId ->
            group.children.filterIsInstance<RadioButton>().forEach { button ->
                val selected = button.id == checkedId
                button.setTextColor(if (selected) getColor(R.color.spending_forest) else Color.WHITE)
                val fill = if (selected) R.color.spending_highlight else R.color.spending_glass
                button.background = button.actionBackground(getColor(fill), 16)
            }
            val example = when (checkedId) {
                R.id.rb_example_delivery -> SpendingExample.DELIVERY
                R.id.rb_example_shopping -> SpendingExample.SHOPPING
                else -> SpendingExample.CAFE
            }
            preview?.cancel()
            preview = lifecycleScope.launch {
                val sample = example.sample(this@SpendingAlertTrialActivity, options, startDay)
                screen.bindPreview(sample, options, ::finish) { finish() }
                screen.findViewById<View>(R.id.btn_spending_history).visibility = View.GONE
                confirm.isEnabled = true
            }
        }
        choices.check(R.id.rb_example_cafe)
        setContentView(screen)
    }

    private fun enable() {
        findViewById<Button>(R.id.btn_spending_confirm)?.isEnabled = false
        lifecycleScope.launch {
            try {
                settings.spendingAlerts.enableFromTrial()
                message(R.string.payment_trial_enabled)
            } catch (_: IOException) {
                message(R.string.spending_alert_error)
            }
            finish()
        }
    }

    private fun message(id: Int) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, SpendingAlertTrialActivity::class.java))
        }
    }
}
