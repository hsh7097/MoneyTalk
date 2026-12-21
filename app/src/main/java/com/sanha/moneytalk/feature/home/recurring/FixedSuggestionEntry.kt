package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.recurring.FixedPhraseRule
import com.sanha.moneytalk.core.recurring.RecurringSuggestion
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FixedSuggestionEntry(
    items: List<RecurringSuggestion>,
    state: FixedReviewState,
    onAction: (FixedReviewAction) -> Unit
) {
    var showing by remember(Unit) { mutableStateOf(false) }
    val visible = state.options.visible(items)
    if (visible.isEmpty()) {
        TextButton(onClick = { showing = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.fixed_review_manage))
        }
    } else {
        Column(
            Modifier.fillMaxWidth().background(FriendlyMoneyColors.cardBackground, RoundedCornerShape(18.dp))
                .clickable(role = Role.Button) { showing = true }.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(stringResource(R.string.fixed_review_title), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.fixed_review_subtitle), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.fixed_review_count, visible.size), color = FriendlyMoneyColors.action,
                style = MaterialTheme.typography.labelLarge)
        }
    }
    if (!showing) return
    ModalBottomSheet(
        onDismissRequest = { showing = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        FixedSuggestionList(visible, state, { showing = false }, onAction)
    }
}

@Composable
internal fun FixedSuggestionList(
    suggestions: List<RecurringSuggestion>,
    state: FixedReviewState,
    onClose: () -> Unit,
    onAction: (FixedReviewAction) -> Unit
) {
    var askConsent by remember(Unit) { mutableStateOf(false) }
    var review by remember(Unit) { mutableStateOf<RecurringSuggestion?>(null) }
    val options = state.options
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.fixed_review_title), Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        TextButton(onClick = onClose) { Text(stringResource(R.string.common_close)) }
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                stringResource(if (suggestions.isEmpty()) R.string.fixed_review_empty else R.string.fixed_review_subtitle),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        item {
            if (options.aiEnabled || state.canUseAi) {
                TextButton(
                    onClick = {
                        if (options.aiEnabled) onAction(FixedReviewAction.AutoCheck(false)) else askConsent = true
                    }
                ) {
                    Text(stringResource(if (options.aiEnabled) R.string.fixed_review_ai_off else R.string.fixed_review_ai))
                }
            } else {
                Text(stringResource(R.string.fixed_review_ai_needed), style = MaterialTheme.typography.bodySmall)
            }
        }
        items(suggestions, key = { it.rule.id }) { item ->
            Column(
                Modifier.fillMaxWidth().background(FriendlyMoneyColors.cardBackground, RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { review = item }.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FixedPhraseHeader(item.rule)
                val decision = options.decision(item)
                val note = when {
                    decision == Category.ETC.displayName -> stringResource(R.string.fixed_review_ai_unsure)
                    !decision.isNullOrEmpty() -> stringResource(R.string.fixed_review_ai_result, decision)
                    state.checking && item.reviewName != null -> stringResource(R.string.fixed_review_ai_busy)
                    decision != null -> stringResource(R.string.fixed_review_ai_wait)
                    else -> stringResource(R.string.fixed_review_local)
                }
                Text(note, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.fixed_review_open), color = FriendlyMoneyColors.action,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
        if (options.rules.isNotEmpty()) {
            item { Text(stringResource(R.string.fixed_review_active), fontWeight = FontWeight.Bold) }
            items(options.rules, key = { "active-" + it.rule.id }) { entry ->
                Column {
                    FixedPhraseHeader(entry.rule)
                    TextButton(onClick = { onAction(FixedReviewAction.StopRule(entry.rule.id)) }) {
                        Text(stringResource(R.string.fixed_review_stop))
                    }
                }
            }
        }
        if (options.hidden.isNotEmpty()) item {
            TextButton(onClick = { onAction(FixedReviewAction.Hide(null)) }) {
                Text(stringResource(R.string.fixed_review_recover, options.hidden.size))
            }
        }
    }
    review?.let { item ->
        FixedSelectionDialog(item, onCancel = { review = null }) { action ->
            review = null
            onAction(action)
        }
    }
    if (askConsent) {
        AlertDialog(
            onDismissRequest = { askConsent = false },
            title = { Text(stringResource(R.string.fixed_review_consent_title)) },
            text = { Text(stringResource(R.string.fixed_review_consent_body)) },
            confirmButton = {
                TextButton(onClick = {
                    askConsent = false
                    onAction(FixedReviewAction.AutoCheck(true))
                }) { Text(stringResource(R.string.fixed_review_agree)) }
            },
            dismissButton = {
                TextButton(onClick = { askConsent = false }) { Text(stringResource(R.string.fixed_review_later)) }
            }
        )
    }
}

@Composable
internal fun FixedPhraseHeader(rule: FixedPhraseRule) {
    Text(stringResource(R.string.fixed_review_header, rule.label, rule.card),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    val amount = rule.amount?.let { recurringAmount(it.toLong()) }
    val condition = when {
        rule.day == 31 && amount != null -> stringResource(R.string.fixed_review_month_end_amount, amount)
        rule.day == 31 -> stringResource(R.string.fixed_review_month_end)
        amount == null -> stringResource(R.string.fixed_review_variable, rule.day)
        else -> stringResource(R.string.fixed_review_amount, rule.day, amount)
    }
    Text(condition, style = MaterialTheme.typography.bodyMedium)
}
