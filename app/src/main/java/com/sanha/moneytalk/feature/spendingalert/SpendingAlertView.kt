package com.sanha.moneytalk.feature.spendingalert

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Animatable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
    private var grouped = false

    init {
        inflate(context, R.layout.view_spending_alert, this)
        content = findViewById(R.id.ll_spending_content)
        hero = findViewById(R.id.iv_spending_scene)
        backdrop = findViewById(R.id.iv_spending_background)
        if (compact) {
            findViewById<View>(R.id.tv_spending_group).updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dip(6) }
            findViewById<View>(R.id.ll_spending_receipt).updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dip(12) }
            findViewById<View>(R.id.ll_spending_grouped).updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dip(10) }
        }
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
        grouped = notice.entries.size > 1
        findViewById<View>(R.id.ll_spending_receipt).isVisible = !grouped
        val list = findViewById<LinearLayout>(R.id.ll_spending_grouped)
        list.isVisible = grouped
        val alert = notice.entries.first()
        val numbers = NumberFormat.getIntegerInstance(Locale.KOREA)
        val dates = DateTimeFormatter.ofPattern("M.dd", Locale.KOREA).withZone(ZoneId.systemDefault())
        val time = DateTimeFormatter.ofPattern("M.dd HH:mm", Locale.KOREA).withZone(ZoneId.systemDefault())
        fun date(time: Long) = dates.format(Instant.ofEpochMilli(time))
        fun text(id: Int, value: String) {
            findViewById<TextView>(id).text = value
        }
        findViewById<View>(R.id.tv_spending_period).isVisible = !grouped
        findViewById<TextView>(R.id.btn_spending_history).apply {
            isVisible = !grouped
            text = context.getString(R.string.spending_alert_history, alert.group)
            setOnClickListener { open(alert) }
        }
        findViewById<TextView>(R.id.tv_spending_total).apply {
            text = if (grouped) null else tally.subtitle(alert.current)
            isVisible = text.isNotEmpty()
        }
        if (grouped) {
            text(R.id.tv_spending_group, context.getString(
                R.string.spending_alert_locked_count, numbers.format(notice.entries.size)
            ))
            text(R.id.tv_spending_count, tally.amount(notice.total))
            list.background = rounded(color(R.color.spending_receipt), 24, color(R.color.spending_line))
            list.removeAllViews()
            for (entry in notice.entries) {
                val item = LayoutInflater.from(context).inflate(R.layout.item_spending_alert_payment, list, false)
                if (compact) item.setPadding(0, dip(5), 0, dip(5))
                item.findViewById<TextView>(R.id.tv_payment_merchant).text =
                    entry.store.ifBlank { context.getString(R.string.spending_alert_store_unknown) }
                item.findViewById<TextView>(R.id.tv_payment_amount).text = tally.amount(entry.amount)
                val line = context.getString(
                    R.string.spending_alert_locked_row, time.format(Instant.ofEpochMilli(entry.paidAt)),
                    entry.group
                )
                item.findViewById<TextView>(R.id.tv_payment_line).text =
                    if (entry.refundApplied) context.getString(R.string.spending_alert_locked_net, line) else line
                item.findViewById<TextView>(R.id.btn_payment_history).apply {
                    text = context.getString(R.string.spending_alert_locked_summary, tally.summary(entry.current))
                    contentDescription = context.getString(R.string.spending_alert_history_description, text, entry.group)
                    setOnClickListener { open(entry) }
                }
                list.addView(item)
            }
            drawScene(art)
            return
        }
        text(R.id.tv_spending_group, context.getString(R.string.spending_alert_demo_title, alert.group))
        text(R.id.tv_spending_count, tally.headline(alert.current))
        text(R.id.tv_spending_store, alert.store.ifBlank { context.getString(R.string.spending_alert_store_unknown) })
        val category = if (alert.refundApplied) {
            context.getString(R.string.spending_alert_locked_net, alert.category)
        } else alert.category
        text(R.id.tv_spending_category, if (notice.fromLock) {
            context.getString(R.string.spending_alert_locked_time, time.format(Instant.ofEpochMilli(alert.paidAt)), category)
        } else category)
        text(R.id.tv_spending_amount, tally.amount(alert.amount))
        text(R.id.tv_spending_period, context.getString(
            R.string.spending_alert_period, date(alert.period.start), date(alert.period.through)
        ))
        findViewById<View>(R.id.view_spending_divider).isVisible = alert.previous.count > 0
        findViewById<View>(R.id.ll_spending_previous).isVisible = alert.previous.count > 0
        text(R.id.tv_spending_previous, tally.summary(alert.previous))
        drawScene(art)
    }

    private fun drawScene(art: SpendingArtwork) {
        animation?.stop()
        animation = art.drawable as? Animatable
        hero.setImageDrawable(art.drawable.takeUnless { art.fullBleed })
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
        val bodyWidth = minOf(w, dip(510))
        val fraction = when {
            compact && grouped -> 9
            compact -> 7
            grouped -> 6
            else -> 4
        }
        content.layoutParams.width = bodyWidth
        hero.layoutParams.height = minOf(dip(220), h / fraction, w * 3 / 5)
        val amount = findViewById<TextView>(R.id.tv_spending_amount)
        if (amount.maxWidth != bodyWidth / 2) amount.maxWidth = bodyWidth / 2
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
