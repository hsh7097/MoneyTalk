package com.sanha.moneytalk.feature.spendingalert

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Animatable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.sanha.moneytalk.R
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal fun View.dip(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun View.rounded(color: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dip(radius).toFloat()
    if (outline != null) setStroke(dip(1), outline)
}

internal fun View.actionBackground(color: Int, radius: Int) = RippleDrawable(
    ColorStateList.valueOf(context.getColor(R.color.spending_line)), rounded(color, radius), null
)

/** 미리 보기와 실제 창이 같은 레이아웃을 사용한다. 닫기와 확인은 거래를 변경하지 않는다. */
internal class SpendingAlertView(context: Context, metrics: SpendingMetrics) : FrameLayout(context) {
    private val tally = SpendingTallyText(context, metrics)
    private val content: View
    private val hero: ImageView
    private val backdrop: ImageView
    private val compact = resources.configuration.let { it.screenHeightDp < 720 || it.fontScale >= 1.2f }
    private var onClose: () -> Unit = {}
    private var animation: Animatable? = null

    init {
        inflate(context, R.layout.view_spending_alert, this)
        content = findViewById(R.id.ll_spending_content)
        hero = findViewById(R.id.iv_spending_scene)
        backdrop = findViewById(R.id.iv_spending_background)
        if (compact) {
            findViewById<View>(R.id.ll_spending_receipt).updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dip(12) }
            findViewById<View>(R.id.ll_spending_grouped).updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dip(10) }
        }
        findViewById<View>(R.id.ll_spending_count).isVisible = metrics != SpendingMetrics.AMOUNT
        findViewById<View>(R.id.ll_spending_total).isVisible = metrics != SpendingMetrics.COUNT
        findViewById<View>(R.id.view_spending_metrics_divider).isVisible = metrics == SpendingMetrics.BOTH
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safe = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(dip(22) + safe.left, safe.top, dip(22) + safe.right, safe.bottom)
            insets
        }
        findViewById<View>(R.id.tv_spending_preview).background = rounded(color(R.color.spending_glass), 16)
        findViewById<View>(R.id.ll_spending_receipt).background =
            rounded(color(R.color.spending_receipt), 24, color(R.color.spending_line))
        findViewById<View>(R.id.btn_spending_confirm).background = actionBackground(color(R.color.spending_lime), 18)
        findViewById<View>(R.id.btn_spending_secondary).background = actionBackground(color(R.color.spending_glass), 18)
        findViewById<View>(R.id.btn_spending_history).background = actionBackground(color(R.color.spending_glass), 24)
        findViewById<View>(R.id.btn_spending_close).setOnClickListener { onClose() }
        findViewById<View>(R.id.btn_spending_confirm).setOnClickListener { onClose() }
    }

    private fun color(id: Int) = context.getColor(id)

    fun bind(
        notice: SpendingNotice,
        art: SpendingArtwork,
        preview: Boolean,
        close: () -> Unit,
        open: (history: SpendingAlert?) -> Unit
    ) {
        onClose = close
        findViewById<TextView>(R.id.tv_spending_preview).apply {
            isVisible = preview || (notice.fromLock && notice.entries.size == 1)
            setText(if (preview) R.string.spending_alert_sample else R.string.spending_alert_locked_label)
        }
        findViewById<View>(R.id.btn_spending_secondary).setOnClickListener { open(null) }
        val grouped = notice.entries.size > 1
        findViewById<View>(R.id.ll_spending_bundle_header).isVisible = grouped
        findViewById<View>(R.id.ll_spending_grouped).isVisible = grouped
        findViewById<View>(R.id.ll_spending_single).isVisible = !grouped
        findViewById<View>(R.id.ll_spending_receipt).isVisible = !grouped
        findViewById<View>(R.id.btn_spending_history).isVisible = !grouped
        if (grouped) bindBundle(notice, open) else bindSingle(notice.entries.first(), notice.fromLock, open)
        drawScene(art, grouped)
    }

    private fun text(id: Int, value: String) {
        findViewById<TextView>(id).text = value
    }

    private fun bindSingle(alert: SpendingAlert, fromLock: Boolean, open: (SpendingAlert) -> Unit) {
        val zone = ZoneId.systemDefault()
        val dates = DateTimeFormatter.ofPattern("M.dd", Locale.KOREA).withZone(zone)
        fun date(time: Long) = dates.format(Instant.ofEpochMilli(time))

        val title = if (alert.store.isBlank()) context.getString(R.string.spending_alert_store_unknown)
            else context.getString(R.string.spending_alert_payment_at, alert.store)
        text(R.id.tv_spending_store, title)
        text(R.id.tv_spending_amount, tally.amount(alert.amount))
        findViewById<TextView>(R.id.tv_spending_category).apply {
            isVisible = fromLock || alert.category != alert.group
            text = if (fromLock) {
                val time = DateTimeFormatter.ofPattern("M.dd HH:mm", Locale.KOREA).withZone(zone)
                context.getString(R.string.spending_alert_locked_time, time.format(Instant.ofEpochMilli(alert.paidAt)), alert.category)
            } else alert.category
        }
        text(R.id.tv_spending_group, context.getString(R.string.spending_alert_demo_title, alert.group))
        text(R.id.tv_spending_count, tally.nth(alert.current))
        text(R.id.tv_spending_total, tally.amount(alert.current.amount))
        text(R.id.tv_spending_period, context.getString(
            R.string.spending_alert_period, date(alert.period.start), date(alert.period.through)
        ))
        findViewById<View>(R.id.view_spending_divider).isVisible = alert.previous.count > 0
        findViewById<View>(R.id.ll_spending_previous).isVisible = alert.previous.count > 0
        text(R.id.tv_spending_previous, tally.summary(alert.previous))
        findViewById<TextView>(R.id.btn_spending_history).apply {
            text = context.getString(R.string.spending_alert_history, alert.group)
            setOnClickListener { open(alert) }
        }
    }

    private fun bindBundle(notice: SpendingNotice, open: (SpendingAlert) -> Unit) {
        val numbers = NumberFormat.getIntegerInstance(Locale.KOREA)
        text(R.id.tv_spending_bundle_title, context.getString(
            R.string.spending_alert_locked_count, numbers.format(notice.entries.size)
        ))
        text(R.id.tv_spending_bundle_amount, tally.amount(notice.total))
        val list = findViewById<LinearLayout>(R.id.ll_spending_grouped)
        list.background = rounded(color(R.color.spending_receipt), 24, color(R.color.spending_line))
        list.removeAllViews()
        val zone = ZoneId.systemDefault()
        val locale = resources.configuration.locales[0]
        val dates = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)
        val times = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREA)
        val inflater = LayoutInflater.from(context)
        var lastDay: LocalDate? = null
        for (entry in notice.entries) {
            val item = inflater.inflate(R.layout.item_spending_alert_payment, list, false)
            val paid = Instant.ofEpochMilli(entry.paidAt).atZone(zone)
            val day = paid.toLocalDate()
            item.findViewById<View>(R.id.view_payment_divider).isVisible = lastDay != null
            item.findViewById<TextView>(R.id.tv_payment_date).apply {
                isVisible = day != lastDay
                if (isVisible) text = dates.format(day)
            }
            lastDay = day
            item.findViewById<TextView>(R.id.tv_payment_time).text = times.format(paid)
            item.findViewById<TextView>(R.id.tv_payment_merchant).text =
                entry.store.ifBlank { context.getString(R.string.spending_alert_store_unknown) }
            item.findViewById<TextView>(R.id.tv_payment_amount).text = tally.amount(entry.amount)
            item.findViewById<TextView>(R.id.btn_payment_history).apply {
                text = tally.monthly(entry)
                contentDescription = context.getString(R.string.spending_alert_history_description, text, entry.group)
                setOnClickListener { open(entry) }
            }
            list.addView(item)
        }
    }

    private fun drawScene(art: SpendingArtwork, grouped: Boolean) {
        animation?.stop()
        animation = art.drawable as? Animatable
        val bundleHero = findViewById<ImageView>(R.id.iv_spending_bundle_scene)
        bundleHero.isVisible = grouped && !art.fullBleed
        bundleHero.setImageDrawable(art.drawable.takeIf { grouped && !art.fullBleed })
        hero.setImageDrawable(art.drawable.takeUnless { grouped || art.fullBleed })
        backdrop.setImageDrawable(art.drawable.takeIf { art.fullBleed })
        val colors = if (art.fullBleed) {
            intArrayOf(
                color(R.color.spending_scrim_top), color(R.color.spending_scrim_clear),
                color(R.color.spending_scrim_bottom), color(R.color.spending_scrim_bottom)
            )
        } else {
            intArrayOf(color(R.color.spending_glow), color(R.color.spending_forest))
        }
        backdrop.foreground = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            if (!art.fullBleed) {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                setGradientCenter(0.5f, 0.3f)
                gradientRadius = dip(350).toFloat()
            }
        }
        if (isAttachedToWindow) animation?.start()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        content.layoutParams.width = minOf(w, dip(510))
        val fraction = if (compact) 7 else 4
        hero.layoutParams.height = minOf(dip(220), h / fraction, w * 3 / 5)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animation?.start()
    }

    override fun onDetachedFromWindow() {
        animation?.stop()
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onClose()
        return true
    }
}
