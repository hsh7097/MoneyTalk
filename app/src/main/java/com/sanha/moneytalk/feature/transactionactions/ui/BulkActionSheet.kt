package com.sanha.moneytalk.feature.transactionactions.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.moneyTalkColors
import com.sanha.moneytalk.feature.transactionactions.model.BulkCapabilities
import com.sanha.moneytalk.feature.transactionactions.model.BulkTransactionAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkActionSheet(
    summary: String,
    capabilities: BulkCapabilities,
    category: String?,
    loadingCategories: Boolean,
    fixed: Boolean?,
    included: Boolean?,
    onDismiss: () -> Unit,
    onCategory: () -> Unit,
    onChoose: (BulkTransactionAction) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        dragHandle = {
            Box(Modifier.padding(vertical = 12.dp).size(36.dp, 4.dp)
                .background(colors.onSurface.copy(alpha = 0.24f), RoundedCornerShape(2.dp)))
        }
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.bulk_actions), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.common_close), tint = colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(16.dp))
            val canCategorize = capabilities.categoryType != null
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .clickable(enabled = canCategorize && !loadingCategories, role = Role.Button, onClick = onCategory)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionLabel(
                    Icons.Outlined.Category, R.string.bulk_category, Modifier.weight(1f),
                    hint = when {
                        !canCategorize -> R.string.bulk_category_limit
                        loadingCategories -> R.string.bulk_loading_categories
                        else -> null
                    }
                )
                if (canCategorize) {
                    Text(category ?: stringResource(R.string.bulk_mixed),
                        modifier = Modifier.widthIn(max = 108.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp),
                        tint = colors.onSurfaceVariant)
                }
            }
            ChoiceRow(
                Icons.Outlined.PushPin, R.string.bulk_fixed, fixed,
                R.string.bulk_set, R.string.bulk_unset, R.string.bulk_fixed_on, R.string.bulk_fixed_off,
                unavailable = if (capabilities.canSetFixed) null else R.string.bulk_fixed_limit
            ) { onChoose(BulkTransactionAction.Fixed(it)) }
            ChoiceRow(
                Icons.Outlined.BarChart, R.string.bulk_statistics, included,
                R.string.bulk_include, R.string.bulk_exclude, R.string.bulk_stats_in, R.string.bulk_stats_out,
                unavailable = if (capabilities.canSetStats) null else R.string.bulk_stats_limit
            ) { onChoose(BulkTransactionAction.StatsExcluded(!it)) }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                color = MaterialTheme.moneyTalkColors.divider)
            ActionLabel(
                Icons.Outlined.DeleteOutline, R.string.bulk_delete,
                Modifier.fillMaxWidth().heightIn(min = 60.dp)
                    .clickable(enabled = capabilities.canDelete, role = Role.Button) {
                        onChoose(BulkTransactionAction.Delete)
                    }.padding(horizontal = 20.dp, vertical = 12.dp),
                color = if (capabilities.canDelete) bulkDeleteColor() else colors.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun bulkDeleteColor() = with(MaterialTheme.colorScheme) { lerp(error, onSurface, 0.25f) }

@Composable
private fun ActionLabel(
    icon: ImageVector,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    @StringRes hint: Int? = null,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.size(22.dp), tint = color)
        Column {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge,
                color = color, fontWeight = FontWeight.Medium)
            if (hint != null) {
                Text(stringResource(hint), modifier = Modifier.padding(top = 3.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(
    icon: ImageVector,
    @StringRes title: Int,
    current: Boolean?,
    @StringRes yes: Int,
    @StringRes no: Int,
    @StringRes yesAction: Int,
    @StringRes noAction: Int,
    @StringRes unavailable: Int?,
    onChoice: (Boolean) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val stacked = maxWidth < 270.dp * scale
        val colors = MaterialTheme.colorScheme
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionLabel(icon, title, Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                hint = unavailable ?: R.string.bulk_mixed.takeIf { current == null })
            if (unavailable == null) {
                Row(
                    Modifier.align(Alignment.CenterVertically)
                        .then(if (stacked) Modifier.fillMaxWidth() else Modifier.width(156.dp * scale))
                        .selectableGroup()
                        .background(if (colors.surface.luminance() < 0.5f) colors.background else colors.surfaceVariant,
                            RoundedCornerShape(14.dp))
                        .padding(horizontal = 4.dp)
                ) {
                    Choice(yes, yesAction, current == true) { onChoice(true) }
                    Choice(no, noAction, current == false) { onChoice(false) }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Choice(@StringRes label: Int, @StringRes action: Int, selected: Boolean, onClick: () -> Unit) {
    val description = stringResource(action)
    val tint = if (selected) MaterialTheme.moneyTalkColors.navyDark else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
            .selectable(selected, enabled = !selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(vertical = 4.dp)
            .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent, RoundedCornerShape(11.dp))
            .heightIn(min = 40.dp).padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)
    ) {
        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = tint)
        Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = tint,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}
