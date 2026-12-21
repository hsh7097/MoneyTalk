package com.sanha.moneytalk.core.ui.component.chart

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisGuidelineComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberBottomAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberStartAxis
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.core.cartesian.Zoom
import com.patrykandpatrick.vico.core.cartesian.data.AxisValueOverrider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import com.sanha.moneytalk.R
import java.util.Locale

/**
 * Vico 기반 누적 곡선 차트.
 *
 * Canvas 기반 [CumulativeChartCompose]를 대체하는 금융앱 스타일 차트.
 * 디자인 5대 포인트: 선 두께 3dp, 그리드 10% 투명도, 현재 위치 Dot,
 * 영역 아래 그라디언트, 숫자는 차트 위(타이틀 영역)에 배치.
 *
 * @param primaryLine 메인 곡선 (이번 달 누적)
 * @param comparisonLines 토글 활성화된 비교 곡선 리스트
 * @param comparisonAlphas 각 비교 곡선의 알파값 (0f=투명, 1f=불투명). 토글 애니메이션용
 * @param daysInMonth 해당 월 총 일수
 * @param todayDayIndex 오늘까지의 경과 일수. 0은 시작 전 기준점, N은 N일차, -1은 과거 기간.
 * @param yAxisMax 호출부가 선택한 Y축 최대값
 * @param modifier 외부 Modifier
 * @param inspection 선택된 날짜와 원본 금액. null이면 선택 가이드를 숨긴다.
 */
@Composable
fun VicoCumulativeChart(
    primaryLine: CumulativeChartLine,
    comparisonLines: List<CumulativeChartLine>,
    comparisonAlphas: List<Float> = emptyList(),
    daysInMonth: Int,
    todayDayIndex: Int,
    yAxisMax: Long,
    modifier: Modifier = Modifier,
    inspectionEnabled: Boolean = false,
    inspectionLastDay: Int = 0,
    inspection: CumulativeChartInspection? = null,
    onInspectionDaySelected: (Int?) -> Unit = {},
    inspectionKey: Any? = null
) {
    val modelProducer = remember { CartesianChartModelProducer() }
    val geometry = remember(inspectionKey) { CumulativeInspectionGeometry() }
    val inspectionState = rememberUpdatedState(inspection)
    val onSelectDay by rememberUpdatedState(onInspectionDaySelected)
    val guideColor = rememberUpdatedState(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f).toArgb())
    val pointBackground = rememberUpdatedState(MaterialTheme.colorScheme.surface.toArgb())
    val inspectionDecoration = remember(geometry) {
        CumulativeInspectionDecoration(geometry, inspectionState, guideColor, pointBackground)
    }

    // index 0은 기간 시작의 0원, index N은 N일차 누적이므로 말일까지 포함한다.
    val xAxisMax = daysInMonth.coerceAtLeast(1)
    // 이전 달 결제가 이달에 환불되면 누적 순지출이 음수가 될 수 있다.
    val visiblePoints = remember(primaryLine.points, todayDayIndex) {
        if (todayDayIndex >= 0) primaryLine.points.take(todayDayIndex + 1) else primaryLine.points
    }
    val yAxisMin = minOf(
        0L,
        visiblePoints.minOrNull() ?: 0L,
        comparisonLines.mapIndexedNotNull { index, line ->
            if (comparisonAlphas.getOrElse(index) { 1f } > 0f) line.points.minOrNull() else null
        }.minOrNull() ?: 0L
    )

    // 데이터 변경 시 모델 업데이트
    LaunchedEffect(primaryLine, comparisonLines, daysInMonth, todayDayIndex) {
        modelProducer.runTransaction {
            lineSeries {
                // 메인 곡선: 실선일 때 오늘까지만 표시
                if (visiblePoints.isNotEmpty()) {
                    series(y = visiblePoints.map { it.toDouble() })
                }

                // 비교 곡선들
                comparisonLines.forEach { line ->
                    if (line.points.isNotEmpty()) {
                        series(y = line.points.map { it.toDouble() })
                    }
                }
            }
        }
    }

    val onSurfaceColor = MaterialTheme.colorScheme.onSurface

    // 라인 스타일: 메인 곡선 (두꺼운 선 + 영역 그라디언트)
    val primaryVicoLine = rememberLine(
        thickness = 3.dp,
        fill = remember(primaryLine.color) {
            LineCartesianLayer.LineFill.single(fill(primaryLine.color))
        },
        areaFill = remember(primaryLine.color) {
            LineCartesianLayer.AreaFill.single(
                fill(primaryLine.color.copy(alpha = 0.15f))
            )
        },
    )

    // 비교 곡선 스타일들 (호출부에서 시리즈 개수를 고정하므로 rememberLine 호출 수 안정)
    val comparisonVicoLines = comparisonLines.mapIndexed { index, line ->
        val alpha = comparisonAlphas.getOrElse(index) { 1f }
        val lineColor = line.color.copy(alpha = alpha)
        rememberLine(
            thickness = 2.dp,
            fill = remember(lineColor) {
                LineCartesianLayer.LineFill.single(fill(lineColor))
            },
            areaFill = null,
        )
    }

    val allVicoLines = buildList {
        add(primaryVicoLine)
        addAll(comparisonVicoLines)
    }

    val lineProvider = LineCartesianLayer.LineProvider.series(allVicoLines)

    val density = LocalDensity.current
    val bottomAxisLabelTextSize = with(density) { 12.dp.toSp() }

    // X축 라벨 포매터
    val bottomValueFormatter = remember(daysInMonth) {
        CartesianValueFormatter { x, _, _ ->
            val day = x.toInt()
            if (day <= 0 || day >= daysInMonth) {
                ""
            } else {
                "$day"
            }
        }
    }

    // Y축 라벨 포매터
    val thousand = stringResource(R.string.chart_axis_thousand)
    val isKorean = LocalConfiguration.current.locales[0].language == Locale.KOREAN.language
    val tenThousand = if (isKorean) stringResource(R.string.chart_axis_ten_thousand) else null
    val startValueFormatter = remember(thousand, tenThousand) {
        CartesianValueFormatter { y, _, _ ->
            formatCompactAmountSimple(y.toLong(), thousand, tenThousand)
        }
    }

    val guidelineColor = onSurfaceColor.copy(alpha = 0.08f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    // 스크롤/줌 비활성화 — 차트 전체를 화면 폭에 맞춤
    val scrollState = rememberVicoScrollState(scrollEnabled = false)
    val zoomState = rememberVicoZoomState(
        zoomEnabled = false,
        initialZoom = Zoom.Content,
    )

    CartesianChartHost(
        chart = rememberCartesianChart(
            rememberLineCartesianLayer(
                lineProvider = lineProvider,
                axisValueOverrider = remember(yAxisMin, yAxisMax, xAxisMax) {
                    AxisValueOverrider.fixed(
                        minX = 0.0,
                        maxX = xAxisMax.toDouble(),
                        minY = yAxisMin.toDouble(),
                        maxY = yAxisMax.toDouble(),
                    )
                },
            ),
            startAxis = rememberStartAxis(
                label = rememberAxisLabelComponent(
                    color = labelColor,
                ),
                tick = null,
                guideline = rememberAxisGuidelineComponent(
                    color = guidelineColor,
                    thickness = 0.5.dp,
                ),
                line = null,
                valueFormatter = startValueFormatter,
            ),
            bottomAxis = rememberBottomAxis(
                label = rememberAxisLabelComponent(
                    color = labelColor,
                    textSize = bottomAxisLabelTextSize,
                ),
                tick = null,
                guideline = null,
                line = null,
                valueFormatter = bottomValueFormatter,
                itemPlacer = remember {
                    HorizontalAxis.ItemPlacer.default(
                        spacing = 5,
                        addExtremeLabelPadding = false,
                    )
                },
            ),
            decorations = if (inspectionEnabled) listOf(inspectionDecoration) else emptyList(),
        ),
        modelProducer = modelProducer,
        scrollState = scrollState,
        zoomState = zoomState,
        modifier = modifier.then(
            if (inspectionEnabled) Modifier.testTag("cumulative-inspection-chart")
                .cumulativeInspectionGesture(inspectionKey to inspectionLastDay) { position ->
                    onSelectDay(geometry.dayAt(position.x, position.y, inspectionLastDay))
                }
            else Modifier
        ),
    )
}

/**
 * 금액을 간결하게 표시 (만원/천원 단위).
 */
internal fun formatCompactAmountSimple(value: Long, thousand: String, tenThousand: String?): String =
    when {
        tenThousand != null && value !in -9_999L..9_999L -> "${value / 10_000}$tenThousand"
        value !in -999L..999L -> "${value / 1_000}$thousand"
        else -> value.toString()
    }
