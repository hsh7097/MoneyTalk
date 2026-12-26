package com.sanha.moneytalk.feature.home.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.ui.component.FittedText
import com.sanha.moneytalk.feature.home.ui.theme.HomeColors
import com.sanha.moneytalk.core.util.DateUtils
import java.text.NumberFormat
import java.util.Locale

/** 월 이동과 순지출, 결제·연결 환불·수입 내역. */
@Composable
fun MonthlyOverviewSection(
    year: Int,
    month: Int,
    monthStartDay: Int,
    periodLabel: String,
    income: Int,
    expense: Int,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    grossExpense: Int = expense,
    linkedAmount: Int = 0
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
        NetSpendingSummary(expense, income, grossExpense, linkedAmount)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetSpendingSummary(expense: Int, income: Int, grossExpense: Int, linkedAmount: Int) {
    val numberFormat = remember { NumberFormat.getNumberInstance(Locale.KOREA) }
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
            stringResource(R.string.home_net_spending),
            color = HomeColors.Lime, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        FittedText(
            text = stringResource(R.string.common_won, numberFormat.format(expense)),
            style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, color = Color.White),
            align = TextAlign.Start
        )
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                stringResource(R.string.home_paid_amount, numberFormat.format(grossExpense)),
                color = Color.White, style = MaterialTheme.typography.bodyMedium
            )
            Text(
                stringResource(R.string.home_linked_amount, numberFormat.format(linkedAmount)),
                color = HomeColors.Lime, style = MaterialTheme.typography.bodyMedium
            )
            val splitDiscount = grossExpense.toLong() - linkedAmount - expense
            if (splitDiscount > 0) {
                Text(
                    stringResource(R.string.split_home_deduction, numberFormat.format(splitDiscount)),
                    color = HomeColors.Lime, style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.home_income_badge, numberFormat.format(income)),
            color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium
        )
    }
}
