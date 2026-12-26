package com.sanha.moneytalk.feature.splitbill.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import com.sanha.moneytalk.feature.splitbill.model.formatSplitWon
import kotlinx.coroutines.launch

@Composable
internal fun SplitBillApplyButton(
    result: SplitBillResult?,
    validateSource: suspend () -> Boolean,
    onApply: (SplitBillResult) -> Unit
) {
    var confirming by remember(result) { mutableStateOf(false) }
    Button(
        enabled = result?.canApply == true,
        onClick = { confirming = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
            .heightIn(min = 54.dp).testTag("split_apply"),
        colors = ButtonDefaults.buttonColors(
            containerColor = FriendlyMoneyColors.action, contentColor = FriendlyMoneyColors.onAction
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Text(stringResource(R.string.split_apply), style = MaterialTheme.typography.titleMedium)
    }
    if (!confirming || result == null) return

    // The check belongs to this confirmation, and is cancelled on dismissal or a new draft.
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var checking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.split_confirm_title, result.charges.size)) },
        text = {
            Text(
                stringResource(
                    R.string.split_confirm_note,
                    formatSplitWon(result.charges.sumOf { it.line.expense.originalAmount }),
                    formatSplitWon(result.spendingAfterSplit)
                )
            )
        },
        confirmButton = {
            TextButton(
                enabled = !checking,
                modifier = Modifier.testTag("split_confirm"),
                onClick = {
                    if (checking) return@TextButton
                    checking = true
                    scope.launch {
                        try {
                            if (validateSource() && confirming && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                confirming = false
                                onApply(result)
                            }
                        } finally {
                            checking = false
                        }
                    }
                }
            ) { Text(stringResource(R.string.split_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
