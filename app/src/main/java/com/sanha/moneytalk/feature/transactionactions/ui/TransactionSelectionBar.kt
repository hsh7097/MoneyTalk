package com.sanha.moneytalk.feature.transactionactions.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.moneyTalkColors
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection

/** Keep changes to the selection next to the list, separate from changes to the ledger. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransactionSelectionBar(
    selection: SplitBillSelection,
    summary: String,
    onSelectAll: () -> Unit,
    onBulkActions: () -> Unit
) {
    val ready = !selection.isLoading && !selection.isSaving
    val hasSelection = ready && selection.rows.isNotEmpty()
    val colors = MaterialTheme.colorScheme
    Surface {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.55f).dp)
                .verticalScroll(rememberScrollState())
        ) {
            HorizontalDivider(color = MaterialTheme.moneyTalkColors.divider)
            if (!selection.isLoading) {
                selection.reviewNotice?.let {
                    Text(
                        stringResource(it),
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.moneyTalkColors.navyDark
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp)) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        when {
                            selection.isLoading -> stringResource(R.string.split_selection_loading, selection.rows.size)
                            selection.isSaving -> stringResource(R.string.bulk_saving)
                            else -> summary
                        },
                        modifier = Modifier.align(Alignment.CenterVertically).padding(vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.width(IntrinsicSize.Max)) {
                        val controls = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)
                        TextButton(onClick = onSelectAll, enabled = ready, colors = controls,
                            modifier = Modifier.weight(1f, fill = false)) {
                            Text(stringResource(R.string.bulk_select_all))
                        }
                        VerticalDivider(Modifier.height(14.dp), color = MaterialTheme.moneyTalkColors.divider)
                        TextButton(onClick = selection::clearChecked, enabled = hasSelection, colors = controls,
                            modifier = Modifier.weight(1f, fill = false)) {
                            Text(stringResource(R.string.bulk_clear_all))
                        }
                    }
                }
                IconButton(onClick = selection::cancel, enabled = !selection.isSaving) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.common_cancel))
                }
            }
            if (ready && selection.rows.size > selection.expenses.size) {
                Text(stringResource(R.string.split_selection_ineligible),
                    modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val shape = RoundedCornerShape(14.dp)
                val button = Modifier.weight(1f).heightIn(min = 48.dp)
                FilledTonalButton(
                    onClick = onBulkActions, enabled = hasSelection, modifier = button, shape = shape,
                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.surfaceVariant, contentColor = colors.onSurface)
                ) {
                    Text(stringResource(R.string.bulk_actions), style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center)
                }
                Button(
                    onClick = selection::edit, enabled = selection.canSplit, modifier = button, shape = shape,
                    contentPadding = ButtonDefaults.TextButtonContentPadding
                ) {
                    Text(stringResource(R.string.split_bill_title), style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center)
                }
            }
        }
    }
}
