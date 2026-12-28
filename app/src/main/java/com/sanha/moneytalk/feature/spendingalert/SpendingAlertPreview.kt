package com.sanha.moneytalk.feature.spendingalert

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.model.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SpendingExample(val title: Int, val still: Int) {
    DELIVERY(R.string.spending_alert_demo_scooter, R.drawable.spending_delivery_still),
    SHOPPING(R.string.spending_alert_demo_shop, R.drawable.spending_shopping_still),
    CAFE(R.string.spending_alert_demo_cup, R.drawable.spending_cafe_still),
    WALLET(R.string.spending_alert_demo_default, R.drawable.spending_wallet_still),
    GROUP(R.string.spending_alert_locked_demo, R.drawable.spending_wallet_still);

    fun sample(context: Context, options: SpendingAlertOptions, startDay: Int): SpendingNotice {
        val now = System.currentTimeMillis()
        fun example(
            storeId: Int, category: Category, amount: Int, count: Int, total: Long,
            previous: Int, lastTotal: Long, minutes: Int = 0
        ): SpendingAlert {
            val merchant = context.getString(storeId)
            val label = when {
                options.basis == SpendingBasis.MERCHANT -> merchant
                category == Category.DELIVERY && category.displayName !in options.categories &&
                    Category.FOOD.displayName in options.categories ->
                    Category.FOOD.displayName
                else -> category.displayName
            }
            return SpendingAlert(
                0L, merchant, category.displayName, amount, options.basis, label,
                AlertPeriod.at(now - minutes * 60_000L, startDay),
                SpendingTally(count, total), SpendingTally(previous, lastTotal)
            )
        }
        val foodApp = when (options.merchants.singleOrNull().takeIf { options.basis == SpendingBasis.MERCHANT }) {
            "쿠팡이츠" -> R.string.spending_alert_demo_merchant_alt
            "요기요" -> R.string.spending_alert_demo_yogiyo
            else -> R.string.spending_alert_demo_delivery
        }
        val delivery = example(foodApp, Category.DELIVERY, 24_500, 7, 154_300, 5, 117_600)
        val shopping = example(R.string.spending_alert_demo_shopping, Category.ONLINE_SHOPPING, 32_900, 9, 231_500, 11, 274_200, 23)
        val cafe = example(R.string.spending_alert_demo_cafe, Category.CAFE_SNACK, 4_500, 12, 63_700, 8, 41_800, 52)
        return when (this) {
            DELIVERY -> SpendingNotice(listOf(delivery))
            SHOPPING -> SpendingNotice(listOf(shopping))
            CAFE -> SpendingNotice(listOf(cafe))
            WALLET -> SpendingNotice(listOf(example(R.string.spending_alert_demo_wallet, Category.CULTURE, 16_200, 3, 48_400, 2, 37_000)))
            GROUP -> SpendingNotice(listOf(delivery, shopping, cafe), fromLock = true)
        }
    }

    companion object {
        fun first(options: SpendingAlertOptions): SpendingExample {
            if (options.selection.isEmpty()) return DELIVERY
            val stores = if (options.basis == SpendingBasis.MERCHANT) options.merchants else emptySet()
            val categories = if (options.basis == SpendingBasis.CATEGORY) options.categories else emptySet()
            return when {
                Category.FOOD.displayName in categories || Category.DELIVERY.displayName in categories ||
                    stores.any { AlertMerchant.scene(it, "") == WalletScene.DELIVERY } -> DELIVERY
                Category.ONLINE_SHOPPING.displayName in categories || stores.contains("쿠팡") -> SHOPPING
                Category.CAFE_SNACK.displayName in categories -> CAFE
                else -> WALLET
            }
        }
    }
}

/** 예시 값만 사용한다. 실제 거래를 열거나 변경하지 않는다. */
internal class SpendingAlertPreview(
    context: Context,
    private val scope: LifecycleCoroutineScope,
    private val options: SpendingAlertOptions,
    private val sample: SpendingNotice
) : Dialog(context, android.R.style.Theme_Material_NoActionBar) {
    private val screen = SpendingAlertView(context, options.metrics)
    private var pending: Job? = null

    init {
        window?.let { previewWindow ->
            WindowCompat.setDecorFitsSystemWindows(previewWindow, false)
            previewWindow.attributes = previewWindow.attributes.apply { extendSpendingBackground() }
            if (Build.VERSION.SDK_INT < 35) {
                @Suppress("DEPRECATION")
                previewWindow.statusBarColor = Color.TRANSPARENT
                @Suppress("DEPRECATION")
                previewWindow.navigationBarColor = Color.TRANSPARENT
            }
        }
        setContentView(screen)
        window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        setOnDismissListener { pending?.cancel() }
    }

    override fun onStart() {
        super.onStart()
        pending = scope.launch {
            screen.bindPreview(sample, options, ::dismiss) { history ->
                dismiss()
                val hint = if (history == null) R.string.spending_alert_demo_bar_hint else R.string.spending_alert_history_demo
                Toast.makeText(context, hint, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

internal suspend fun SpendingAlertView.bindPreview(
    sample: SpendingNotice,
    options: SpendingAlertOptions,
    close: () -> Unit,
    open: (SpendingAlert?) -> Unit
) {
    val art = withContext(Dispatchers.IO) { SpendingArtwork.load(context, sample.scene, options.animated) }
    bind(sample, art, preview = true, close = close, open = open)
}
