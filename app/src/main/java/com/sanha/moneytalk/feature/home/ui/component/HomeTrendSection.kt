package com.sanha.moneytalk.feature.home.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.ui.component.chart.CumulativeChartLine
import com.sanha.moneytalk.core.ui.component.chart.CumulativeInspectionGeometry
import com.sanha.moneytalk.core.ui.component.chart.CumulativeInspectionReadout
import com.sanha.moneytalk.core.ui.component.chart.SpendingTrendInfo
import com.sanha.moneytalk.core.ui.component.chart.cumulativeChartInspection
import com.sanha.moneytalk.core.ui.component.chart.cumulativeInspectionGesture
import com.sanha.moneytalk.core.ui.component.chart.lastInspectableDay
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** 기본 화면에는 두 회계월만 노출한다. 평균과 예산은 범례에서 선택한다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeTrendSection(info: SpendingTrendInfo, start: LocalDate, active: Boolean) {
    val options = info.toggleableLines
    var selected by remember(start, active) { mutableStateOf<Int?>(null) }
    var checked by remember(start, options.map { it.line.label }) {
        mutableStateOf(options.map { it.initialChecked })
    }
    val lines = options.filterIndexed { index, _ -> checked[index] }.map { it.line }
    val previous = options.firstOrNull { it.initialChecked }?.line
    val inspection = cumulativeChartInspection(
        selected, start, info.primaryLine, lines, info.daysInMonth, info.todayDayIndex
    )
    Column(Modifier.fillMaxWidth()) {
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = 32.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                info.title,
                // SpaceBetween만 쓰면 두 항목이 간신히 들어가는 폭에서 여백이 사라진다.
                Modifier.align(Alignment.CenterVertically).padding(end = if (options.isEmpty()) 0.dp else 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (options.isNotEmpty()) {
                var expanded by remember(start) { mutableStateOf(false) }
                Box(Modifier.align(Alignment.CenterVertically)) {
                    Row(
                        Modifier.clickable(onClickLabel = stringResource(R.string.home_chart_lines)) { expanded = true }
                            .heightIn(min = 32.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val single = lines.singleOrNull()
                        Text(
                            when {
                                single == null -> stringResource(R.string.home_chart_lines)
                                single == previous -> stringResource(R.string.home_previous_actual)
                                else -> single.label
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = single?.color ?: MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                        options.forEachIndexed { index, option ->
                            DropdownMenuItem(
                                text = { Text(option.line.label, color = option.line.color) },
                                leadingIcon = { Checkbox(checked[index], onCheckedChange = null) },
                                onClick = {
                                    checked = checked.toMutableList().apply { this[index] = !this[index] }
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            }
        }
        Text(
            info.comparisonText, fontSize = if (info.isOverSpending == null) 17.sp else 21.sp,
            fontWeight = FontWeight.Bold,
            color = when (info.isOverSpending) {
                true -> MaterialTheme.colorScheme.error
                false -> info.primaryLine.color
                null -> MaterialTheme.colorScheme.onSurface
            }
        )
        MonthlyPlot(info, start, lines, previous, inspection?.dayIndex, active) { selected = it }
        if (inspection != null) CumulativeInspectionReadout(inspection) { selected = null }
    }
}

@Composable
private fun MonthlyPlot(
    info: SpendingTrendInfo,
    start: LocalDate,
    others: List<CumulativeChartLine>,
    previous: CumulativeChartLine?,
    selection: Int?,
    active: Boolean,
    select: (Int?) -> Unit
) {
    val primary = info.primaryLine
    val days = info.daysInMonth
    if (days < 2) return
    val today = info.todayDayIndex.takeIf { it in 1..days }
    val end = minOf(today ?: days, primary.points.lastIndex)
    val last = lastInspectableDay(primary, others, days, info.todayDayIndex)
    val geometry = remember(start) { CumulativeInspectionGeometry() }
    val max = maxOf(primary.points.getOrNull(end) ?: 0L, others.maxOfOrNull { it.points.lastOrNull() ?: 0L } ?: 0L)
    val step = 10.0.pow(floor(log10(max.coerceAtLeast(1L).toDouble()))).toLong()
    val unit = maxOf(step, 2L)
    val ceiling = ((max + unit - 1) / unit * unit).coerceAtLeast(2L)
    val tenThousand = stringResource(R.string.home_axis_ten_thousand)
    val hundredMillion = stringResource(R.string.home_axis_hundred_million)
    val formatter = remember { DateTimeFormatter.ofPattern("M.d") }
    fun date(day: Int) = start.plusDays(day - 1L).format(formatter)
    val todayText = today?.let { stringResource(R.string.home_axis_today, date(it)) }
    val measurer = rememberTextMeasurer()
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val paper = MaterialTheme.colorScheme.surfaceVariant
    val accent = primary.color
    val style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, color = ink)
    val hint = stringResource(R.string.chart_inspection_hint)
    val amounts = (listOf(primary) + others).map { line ->
        val amount = line.points.getOrNull(minOf(line.points.lastIndex, today ?: line.points.lastIndex)) ?: 0L
        stringResource(R.string.home_chart_total, line.label, NumberFormat.getNumberInstance().format(amount))
    }.joinToString(", ")
    val description = stringResource(R.string.home_chart_summary, todayText ?: info.title, amounts)
    val plotHeight = when {
        LocalDensity.current.fontScale > 1.3f -> 154.dp
        else -> 120.dp
    }
    Canvas(
        Modifier.fillMaxWidth().height(plotHeight).testTag("cumulative-inspection-chart")
            .semantics {
                contentDescription = description
                if (active) onClick(hint) { select(end); true }
            }
            .then(if (active) Modifier.cumulativeInspectionGesture(start to last) { pos ->
                select(geometry.dayAt(pos.x, pos.y, last))
            } else Modifier)
    ) {
        fun axis(value: Long) = when {
            value >= 100_000_000L && value % 100_000_000 == 0L -> (value / 100_000_000).toString() + hundredMillion
            value >= 10_000L && value % 10_000 == 0L -> (value / 10_000).toString() + tenThousand
            else -> value.toString()
        }
        val labels = listOf(0L, ceiling / 2, ceiling).map { measurer.measure(axis(it), style) }
        val top = maxOf(14.dp.toPx(), labels.last().size.height / 2f)
        val bottom = size.height - labels.first().size.height - 12.dp.toPx()
        val left = labels.maxOf { it.size.width } + 10.dp.toPx()
        val right = size.width - 6.dp.toPx()
        if (right <= left || bottom <= top) return@Canvas
        // points[0]은 합산용 0원이다. 첫 날짜와 첫 포인트 모두 index 1에 놓는다.
        val dx = (right - left) / (maxOf(days, others.maxOfOrNull { it.points.lastIndex } ?: 0) - 1)
        fun x(day: Int) = left + (day - 1) * dx
        fun point(line: CumulativeChartLine, day: Int) =
            Offset(x(day), bottom - (bottom - top) * (line.points[day].toDouble() / ceiling).toFloat())
        geometry.left = left - dx / 2
        geometry.right = x(days) + dx / 2
        geometry.top = 0f
        geometry.bottom = size.height
        geometry.dayWidth = dx
        geometry.originX = left - dx
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        labels.forEachIndexed { i, label ->
            val y = bottom - (bottom - top) * i / 2f
            drawText(label, topLeft = Offset(left - 10.dp.toPx() - label.size.width, y - label.size.height / 2f))
            drawLine(ink.copy(alpha = 0.18f), Offset(left, y), Offset(right, y), 1.dp.toPx(),
                pathEffect = if (i == 0) null else dash)
        }
        today?.let { drawLine(accent.copy(alpha = 0.55f), Offset(x(it), top), Offset(x(it), bottom),
            1.dp.toPx(), pathEffect = dash) }
        fun series(line: CumulativeChartLine, until: Int, width: Float) {
            fun segment(first: Int, last: Int, alpha: Float) {
                if (last <= first) return
                val path = Path()
                val from = point(line, first)
                path.moveTo(from.x, from.y)
                for (day in first + 1..last) {
                    val next = point(line, day)
                    path.lineTo(next.x, next.y)
                }
                drawPath(path, line.color, alpha = alpha,
                    style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val split = if (line == previous && today != null) minOf(today, until) else until
            segment(1, split, 1f)
            if (split < until) {
                segment(split, until, 0.4f)
                drawCircle(line.color.copy(alpha = 0.55f), 2.5.dp.toPx(), point(line, until))
            }
        }
        others.forEach { line ->
            series(line, line.points.lastIndex, 2.dp.toPx())
            val marker = minOf(today ?: line.points.lastIndex, line.points.lastIndex)
            if (marker > 0) {
                drawCircle(paper, 5.dp.toPx(), point(line, marker))
                drawCircle(line.color, 4.dp.toPx(), point(line, marker))
            }
        }
        series(primary, end, 2.8.dp.toPx())
        if (end > 0) {
            val center = point(primary, end)
            val radius = 5.dp.toPx()
            drawCircle(paper, radius + 1.dp.toPx(), center)
            drawRoundRect(accent, center - Offset(radius, radius), Size(radius * 2, radius * 2), CornerRadius(2.dp.toPx()))
        }
        selection?.let { day ->
            drawLine(ink, Offset(x(day), top), Offset(x(day), bottom), 1.dp.toPx())
            (others + primary).forEach { line ->
                if (day <= line.points.lastIndex && (line != primary || day <= end)) {
                    drawCircle(paper, 6.dp.toPx(), point(line, day))
                    drawCircle(line.color, 4.dp.toPx(), point(line, day))
                }
            }
        }
        val occupied = mutableListOf<ClosedFloatingPointRange<Float>>()
        for (day in listOfNotNull(today, 1, days, (days + 1) / 2).distinct()) {
            val label = if (day == today && todayText != null) {
                measurer.measure(todayText, style.copy(color = accent, fontWeight = FontWeight.Bold))
            } else measurer.measure(date(day), style)
            val inset = if (day == today) 5.dp.toPx() else 0f
            val pos = (x(day) - label.size.width / 2f)
                .coerceIn(inset, (size.width - label.size.width - inset).coerceAtLeast(inset))
            val range = (pos - 7.dp.toPx())..(pos + label.size.width + 7.dp.toPx())
            if (occupied.any { range.start < it.endInclusive && range.endInclusive > it.start }) continue
            occupied.add(range)
            if (day == today) {
                drawRoundRect(accent.copy(alpha = 0.1f), Offset(pos - inset, bottom + 6.dp.toPx()),
                    Size(label.size.width + inset * 2, label.size.height + 4.dp.toPx()), CornerRadius(12.dp.toPx()))
            }
            drawText(label, topLeft = Offset(pos, bottom + 8.dp.toPx()))
        }
    }
}
