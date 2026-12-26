package com.sanha.moneytalk.feature.home.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.ui.component.FittedText
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.ui.theme.HomeColors
import java.text.NumberFormat
import java.util.Locale

/** 월 이동과 해당 회계월의 지출·수입. */
@Composable
fun MonthlyOverviewSection(
    year: Int,
    month: Int,
    monthStartDay: Int,
    periodLabel: String,
    income: Long,
    expense: Long,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
) {
    val (effYear, effMonth) = DateUtils.getEffectiveCurrentMonth(monthStartDay)
    val isCurrentMonth = year > effYear || (year == effYear && month >= effMonth)

    Column(
        modifier = Modifier.fillMaxWidth().testTag("home-monthly-overview"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 월 네비게이션 — 큰 화살표 + 중앙 정렬
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onPreviousMonth,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.home_previous_month),
                    modifier = Modifier.size(32.dp)
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
            ) {
                FittedText(
                    text = DateUtils.formatCustomYearMonth(year, month, monthStartDay),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
                if (periodLabel.isNotBlank()) {
                    Text(
                        text = periodLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            IconButton(
                onClick = onNextMonth,
                enabled = !isCurrentMonth,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.home_next_month),
                    modifier = Modifier.size(32.dp),
                    tint = if (isCurrentMonth) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        MonthlySummary(expense, income)
    }
}

@Composable
private fun MonthlySummary(expense: Long, income: Long) {
    val numberFormat = remember { NumberFormat.getNumberInstance(Locale.KOREA) }
    val incomeText = stringResource(R.string.home_income_badge, numberFormat.format(income))
    val detailStyle = MaterialTheme.typography.bodyMedium
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(HomeColors.Forest, HomeColors.Sea)))
            .drawBehind {
                val center = Offset(size.width * 0.97f, size.height * 0.05f)
                drawCircle(
                    Brush.radialGradient(
                        listOf(HomeColors.Lime.copy(alpha = 0.29f), Color.Transparent),
                        center, radius = size.width * 0.46f
                    ),
                    radius = size.width * 0.46f,
                    center = center
                )
                drawCircle(Color.White.copy(alpha = 0.12f), size.width * 0.26f, center, style = Stroke(1.dp.toPx()))
                drawCircle(Color.White.copy(alpha = 0.08f), size.width * 0.33f, center, style = Stroke(1.dp.toPx()))
            }
            .padding(horizontal = 22.dp, vertical = 20.dp)
    ) {
        Text(
            stringResource(R.string.home_expense),
            color = HomeColors.Lime, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        FittedText(
            text = stringResource(R.string.common_won, numberFormat.format(expense)),
            style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, color = Color.White),
            align = TextAlign.Start
        )
        Spacer(Modifier.height(8.dp))
        FittedText(
            text = incomeText,
            style = detailStyle.copy(color = Color.White.copy(alpha = 0.8f)),
            align = TextAlign.Start
        )
    }
}
