package com.sanha.moneytalk.feature.spendingalert

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.sanha.moneytalk.R
import java.text.NumberFormat
import java.util.Locale

/** 설정 화면의 컨트롤만 갱신한다. 권한 요청이나 파일 접근은 Activity가 처리한다. */
internal class SpendingSettingsPanel(
    private val activity: Activity,
    private val dark: Boolean,
    private val change: (SpendingAlertOptions) -> Unit,
    enable: () -> Unit,
    notificationAccess: () -> Unit,
    targets: () -> Unit,
    preview: (SpendingExample) -> Unit,
    pickGif: () -> Unit,
    clearGif: () -> Unit
) {
    private fun color(light: Int, night: Int) = activity.getColor(if (dark) night else light)
    private val backgroundColor = color(R.color.spending_background_day, R.color.spending_background_night)
    private val surface = color(R.color.spending_surface_day, R.color.spending_surface_night)
    private val ink = color(R.color.spending_foreground_day, R.color.spending_foreground_night)
    private val muted = color(R.color.spending_secondary_day, R.color.spending_secondary_night)
    private val accent = color(R.color.spending_brand_day, R.color.spending_highlight)
    private val selected = color(R.color.spending_selected_day, R.color.spending_selected_night)
    private val sections = activity.findViewById<LinearLayout>(R.id.ll_spending_sections)
    private val narrow = activity.resources.configuration.let { it.screenWidthDp < 360 || it.fontScale >= 1.2f }
    private val sampleTitle = label(0, 16, activity.getColor(android.R.color.white), true)
    private val sampleAmount = label(0, if (narrow) 23 else 28, activity.getColor(R.color.spending_lime), true)
    private val sampleMonthly = label(0, 14, activity.getColor(R.color.spending_muted)).apply {
        breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
    }
    private val sampleImage = ImageView(activity)
    private val master: Switch
    private val access: TextView
    private val accessHint: TextView
    private val byCategory: Button
    private val byStore: Button
    private val metricButtons: Map<SpendingMetrics, Button>
    private val explanation: TextView
    private val selection: TextView
    private val skipFixed: Switch
    private val minimum: TextView
    private val animate: Switch
    private val artHint: TextView
    private val choose: Button
    private val reset: Button
    private var state = SpendingAlertOptions()
    private var rendering = false

    init {
        val root = activity.findViewById<View>(R.id.ll_spending_settings)
        root.setBackgroundColor(backgroundColor)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val width = minOf(root.dip(560), right - left - root.paddingLeft - root.paddingRight)
                root.findViewById<View>(R.id.ll_spending_bar).updateLayoutParams { this.width = width }
                root.findViewById<View>(R.id.sv_spending_settings).updateLayoutParams { this.width = width }
            }
        }
        root.findViewById<TextView>(R.id.tv_spending_title).setTextColor(ink)
        root.findViewById<ImageView>(R.id.btn_spending_back).apply {
            setColorFilter(ink)
            setOnClickListener { activity.finish() }
        }
        root.findViewById<Button>(R.id.btn_spending_preview).apply {
            setTextColor(accent)
            setOnClickListener { preview(SpendingExample.first(state)) }
        }
        val intro = row().apply {
            background = actionBackground(activity.getColor(R.color.spending_forest), 22)
            setPadding(dip(20), dip(8), dip(10), dip(8))
            setOnClickListener { preview(SpendingExample.first(state)) }
            val details = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(R.string.spending_alert_preview_hint, 13, activity.getColor(R.color.spending_muted)))
                addView(sampleTitle.apply {
                    setPadding(0, dip(6), 0, 0)
                })
                addView(sampleAmount)
                addView(sampleMonthly)
            }
            addView(details, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sampleImage.apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(dip(if (narrow) 88 else 106), dip(98)))
        }
        sections.addView(intro, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = root.dip(6) })
        val examples = row()
        for (item in SpendingExample.entries) {
            examples.action(item.title) { preview(item) }.apply {
                textSize = 14f
                background = actionBackground(surface, 14)
                setPadding(0, 0, 0, 0)
                stateListAnimator = null
                if (item.ordinal > 0) updateLayoutParams<LayoutParams> { marginStart = dip(6) }
            }
        }
        sections.addView(examples, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = root.dip(8) })
        val first = card()
        master = first.toggle(R.string.spending_alert_enable, enable)
        first.hint(R.string.spending_alert_enable_hint)
        access = first.link(R.string.spending_alert_listener, notificationAccess)
        accessHint = first.hint(0)

        val summary = card()
        val metrics = summary.segment(R.string.spending_alert_metrics_title)
        metricButtons = SpendingMetrics.entries.associateWith { mode ->
            val title = when (mode) {
                SpendingMetrics.COUNT -> R.string.spending_alert_metrics_count
                SpendingMetrics.AMOUNT -> R.string.spending_alert_metrics_amount
                SpendingMetrics.BOTH -> R.string.spending_alert_metrics_both
            }
            metrics.action(title) { change(state.copy(metrics = mode)) }.apply {
                setPadding(dip(2), 0, dip(2), 0)
                textSize = 14f
            }
        }
        summary.hint(R.string.spending_alert_metrics_hint).setPadding(0, root.dip(8), 0, 0)

        val basis = card()
        val segment = basis.segment(R.string.spending_alert_basis_title)
        byCategory = segment.action(R.string.spending_alert_by_category) { change(state.copy(basis = SpendingBasis.CATEGORY)) }
        byStore = segment.action(R.string.spending_alert_by_merchant) { change(state.copy(basis = SpendingBasis.MERCHANT)) }
        selection = basis.link(R.string.spending_alert_targets, targets)
        explanation = basis.hint(0)

        val conditions = card()
        skipFixed = conditions.toggle(R.string.spending_alert_skip_fixed) { change(state.copy(excludeFixed = !state.excludeFixed)) }
        minimum = conditions.link(R.string.spending_alert_min_title) {
            activity.showSpendingMinimum(state.minimumAmount) { change(state.copy(minimumAmount = it)) }
        }

        val art = card()
        animate = art.toggle(R.string.spending_alert_art_title) { change(state.copy(animated = !state.animated)) }
        artHint = art.hint(0)
        val actions = row()
        art.addView(actions, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = root.dip(12) })
        choose = actions.action(R.string.spending_alert_art_pick, pickGif)
        reset = actions.action(R.string.spending_alert_art_reset, clearGif)
        reset.updateLayoutParams<LayoutParams> { marginStart = root.dip(8) }
        if (Build.VERSION.SDK_INT >= 28) {
            art.hint(R.string.spending_alert_art_limits).setPadding(0, root.dip(10), 0, 0)
        } else {
            animate.isEnabled = false
            actions.isVisible = false
        }
    }

    fun render(options: SpendingAlertOptions, custom: Boolean, listenerAllowed: Boolean) {
        state = options
        rendering = true
        master.isChecked = state.enabled
        (access.parent as View).isVisible = state.enabled
        accessHint.isVisible = state.enabled
        access.setText(if (listenerAllowed) R.string.spending_alert_listener_on else R.string.spending_alert_permission_go)
        accessHint.setText(if (listenerAllowed) R.string.spending_alert_listener_info else R.string.spending_alert_listener_optional)
        val merchant = options.basis == SpendingBasis.MERCHANT
        val scene = SpendingExample.first(options)
        val example = scene.sample(activity, options, 1).entries.first()
        val tally = SpendingTallyText(activity, options.metrics)
        sampleTitle.text = activity.getString(R.string.spending_alert_payment_at, example.store)
        sampleAmount.text = tally.amount(example.amount)
        sampleMonthly.text = tally.monthly(example)
        sampleImage.setImageResource(scene.still)
        metricButtons.forEach { (mode, button) -> button.select(mode == options.metrics) }
        byStore.select(merchant)
        byCategory.select(!merchant)
        selection.text = when (val size = options.selection.size) {
            0 -> activity.getString(if (merchant) R.string.spending_alert_all_merchants else R.string.spending_alert_all_categories)
            1 -> options.selection.first()
            else -> activity.getString(R.string.spending_alert_targets_summary, options.selection.first(), size - 1)
        }
        explanation.setText(if (merchant) R.string.spending_alert_merchant_hint else R.string.spending_alert_category_hint)
        skipFixed.isChecked = options.excludeFixed
        minimum.text = if (options.minimumAmount == 0) activity.getString(R.string.spending_alert_min_any)
        else activity.getString(R.string.spending_alert_min_format, NumberFormat.getIntegerInstance(Locale.KOREA).format(options.minimumAmount))
        animate.isChecked = options.animated && Build.VERSION.SDK_INT >= 28
        artHint.setText(when {
            Build.VERSION.SDK_INT < 28 -> R.string.spending_alert_art_legacy
            !options.animated -> R.string.spending_alert_art_off
            custom -> R.string.spending_alert_art_custom
            else -> R.string.spending_alert_art_default
        })
        choose.setText(if (custom) R.string.spending_alert_art_replace else R.string.spending_alert_art_pick)
        reset.isVisible = custom
        rendering = false
    }

    private fun label(title: Int, size: Int, color: Int, bold: Boolean = false) = TextView(activity).apply {
        if (title != 0) setText(title)
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun row() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun card() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(surface, 20)
        setPadding(dip(18), dip(12), dip(18), dip(14))
        sections.addView(this, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = sections.dip(12) })
    }

    private fun LinearLayout.segment(title: Int): LinearLayout {
        addView(label(title, 16, ink, true))
        val buttons = row().apply {
            background = rounded(backgroundColor, 14)
            setPadding(dip(4), dip(4), dip(4), dip(4))
        }
        addView(buttons, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = buttons.dip(12) })
        return buttons
    }

    private fun Button.select(active: Boolean) {
        isSelected = active
        background = actionBackground(if (active) selected else backgroundColor, 11)
        setTextColor(if (active) accent else muted)
    }

    private fun LinearLayout.hint(title: Int) = label(title, 13, muted).also {
        it.setLineSpacing(it.dip(2).toFloat(), 1f)
        addView(it)
    }

    private fun LinearLayout.toggle(title: Int, action: () -> Unit): Switch {
        val control = Switch(activity).apply {
            setText(title)
            textSize = 16f
            setTextColor(ink)
            setTypeface(typeface, Typeface.BOLD)
            minHeight = dip(48)
            switchPadding = dip(12)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            switchMinWidth = dip(48)
            thumbTintList = ColorStateList(states, intArrayOf(accent, muted))
            trackTintList = ColorStateList(states, intArrayOf(activity.getColor(R.color.spending_track_on),
                activity.getColor(R.color.spending_track_off)))
            // 사용자가 권한을 승인하기 전에는 스위치 상태를 바꾸지 않는다.
            setOnCheckedChangeListener { _, requested ->
                if (rendering) return@setOnCheckedChangeListener
                isChecked = !requested
                action()
            }
        }
        addView(control, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return control
    }

    private fun LinearLayout.link(title: Int, action: () -> Unit): TextView {
        val value = label(0, 15, accent, true).apply {
            gravity = Gravity.END
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        addView(row().apply {
            minimumHeight = dip(50)
            setOnClickListener { action() }
            addView(label(title, 15, ink))
            addView(value, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dip(8) })
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_spending_next)
                setColorFilter(muted)
            }, LayoutParams(dip(20), dip(20)))
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return value
    }

    private fun LinearLayout.action(title: Int, action: () -> Unit) = Button(activity).apply {
        setText(title)
        isAllCaps = false
        textSize = 15f
        stateListAnimator = null
        minHeight = dip(48)
        setTextColor(accent)
        background = actionBackground(selected, 12)
        setOnClickListener { action() }
        this@action.addView(this, LayoutParams(0, WRAP_CONTENT, 1f))
    }
}
