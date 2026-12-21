package com.sanha.moneytalk.feature.spendingalert

import android.content.Context
import com.sanha.moneytalk.R
import java.text.NumberFormat
import java.util.Locale

/** 이번 결제 금액은 유지하고 월 누적 표시만 사용자의 선택에 맞춘다. */
internal class SpendingTallyText(private val context: Context, private val metrics: SpendingMetrics) {
    private val numbers = NumberFormat.getIntegerInstance(Locale.KOREA)

    fun amount(value: Number): String = context.getString(R.string.spending_alert_amount, numbers.format(value))

    fun headline(value: SpendingTally): String = when (metrics) {
        SpendingMetrics.AMOUNT -> cumulative(value)
        else -> context.getString(R.string.spending_alert_nth, numbers.format(value.count))
    }

    fun subtitle(value: SpendingTally): String? =
        if (metrics == SpendingMetrics.BOTH) cumulative(value) else null

    fun summary(value: SpendingTally): String = when (metrics) {
        SpendingMetrics.COUNT -> context.getString(R.string.spending_alert_count, numbers.format(value.count))
        SpendingMetrics.AMOUNT -> amount(value.amount)
        SpendingMetrics.BOTH -> context.getString(
            R.string.spending_alert_tally, numbers.format(value.count), amount(value.amount)
        )
    }

    private fun cumulative(value: SpendingTally) =
        context.getString(R.string.spending_alert_cumulative, amount(value.amount))
}
