package com.sanha.moneytalk.feature.splitbill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.ui.component.FittedText
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import com.sanha.moneytalk.feature.splitbill.model.formatSplitWon

@Composable
internal fun SplitBillSummary(result: SplitBillResult) {
    val type = MaterialTheme.typography
    Surface(color = FriendlyMoneyColors.controlSurface, shape = MaterialTheme.shapes.extraLarge) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!result.canApply) {
                val reason = if (result.receivable > 0) R.string.split_over_limit else R.string.split_no_change
                Text(stringResource(reason), style = type.bodyLarge)
                return@Column
            }
            Text(stringResource(R.string.split_after_label), style = type.titleSmall)
            Column(Modifier.testTag("split_spending")) {
                FittedText(
                    formatSplitWon(result.spendingAfterSplit),
                    type.headlineLarge.copy(color = FriendlyMoneyColors.action, fontWeight = FontWeight.Bold),
                    TextAlign.Start
                )
            }
            if (result.hasAdjustedAmounts) {
                Text(
                    stringResource(
                        R.string.split_partial_cost,
                        formatSplitWon(result.spendingAfterSplit - result.selfShare),
                        formatSplitWon(result.selfShare)
                    ),
                    style = type.bodyMedium
                )
            }
            Text(
                stringResource(R.string.split_receivable_value, formatSplitWon(result.receivable)),
                color = FriendlyMoneyColors.textSecondary, style = type.bodyLarge
            )
        }
    }
}
