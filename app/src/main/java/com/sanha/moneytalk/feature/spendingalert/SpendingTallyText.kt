package com.sanha.moneytalk.feature.spendingalert

import android.content.Context
import com.sanha.moneytalk.R
import java.text.NumberFormat
import java.util.Locale

/** 이번 결제 금액은 유지하고 월 누적 표시만 사용자의 선택에 맞춘다. */
internal class SpendingTallyText(private val context: Context, private val metrics: SpendingMetrics) {
    private val numbers = NumberFormat.getIntegerInstance(Locale.KOREA)

    fun amount(value: Number): String = context.getString(R.string.spending_alert_amount, numbers.format(value))

    fun nth(value: SpendingTally): String =
        context.getString(R.string.spending_alert_nth, numbers.format(value.count))

    fun monthly(entry: SpendingAlert): String = context.getString(
        R.string.spending_alert_locked_summary, entry.group,
        summary(entry.current, context.getString(R.string.spending_alert_cumulative, amount(entry.current.amount)))
    )

    fun summary(value: SpendingTally, total: String = amount(value.amount)): String = when (metrics) {
        SpendingMetrics.COUNT -> context.getString(R.string.spending_alert_count, numbers.format(value.count))
        SpendingMetrics.AMOUNT -> total
        SpendingMetrics.BOTH -> context.getString(R.string.spending_alert_tally, numbers.format(value.count), total)
    }
}
