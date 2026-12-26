package com.sanha.moneytalk.feature.transactionedit.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillScreen
import kotlinx.coroutines.launch

/** A one-payment session overlays the saved detail form and returns directly to that form. */
@Composable
internal fun TransactionDetailSplitBillHost(
    viewModel: TransactionEditViewModel,
    uiState: TransactionEditUiState,
    detail: @Composable (open: () -> Unit, checking: Boolean, notice: Int?) -> Unit
) {
    var original by rememberSaveable { mutableStateOf<SplitBillExpense?>(null) }
    var notice by rememberSaveable { mutableStateOf<Int?>(null) }
    var opening by remember { mutableStateOf(false) }
    var verified by remember { mutableStateOf(false) }
    val detailState = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalContext.current as? Activity
    var resumeGeneration by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumeGeneration++ }
    val source = original

    if (source == null) {
        detailState.SaveableStateProvider("detail") {
            detail({
                if (!opening) {
                    opening = true
                    val generationAtTap = resumeGeneration
                    scope.launch {
                        try {
                            val fresh = viewModel.readSplitBillExpense()
                            if (generationAtTap == resumeGeneration && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                activity?.isFinishing != true && activity?.isDestroyed != true
                            ) {
                                notice = if (fresh == null) R.string.transaction_split_recheck else null
                                verified = fresh != null
                                original = fresh
                            }
                        } finally {
                            opening = false
                        }
                    }
                }
            }, opening, notice)
        }
        return
    }

    fun returnToDetail(@StringRes message: Int? = null) {
        notice = message
        verified = false
        original = null
    }

    // After Activity recreation, verify the saved source before restoring the editor or preview.
    // If the form acquired unsaved edits, it must also be reviewed before sharing.
    val clean = viewModel.canStartSplitBill(uiState)
    LaunchedEffect(source, uiState.isLoading, clean) {
        if (!uiState.isLoading) {
            if (!clean || (!verified && viewModel.readSplitBillExpense() != source)) {
                returnToDetail(R.string.transaction_split_recheck)
            } else verified = true
        }
    }
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).imePadding(),
        contentAlignment = Alignment.Center
    ) {
        if (uiState.isLoading || !verified || !clean) {
            BackHandler { returnToDetail() }
            CircularProgressIndicator()
        } else {
            SplitBillScreen(
                transactions = listOf(source),
                onBack = { returnToDetail() },
                onApply = {
                    if (original == source) {
                        returnToDetail()
                        viewModel.changeSplit(it)
                    }
                },
                validateForShare = {
                    val generationAtTap = resumeGeneration
                    val fresh = viewModel.readSplitBillExpense()
                    val current = generationAtTap == resumeGeneration && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        activity?.isFinishing != true && activity?.isDestroyed != true
                    val valid = original == source && fresh == source && current
                    if (!valid && current && original == source) returnToDetail(R.string.transaction_split_recheck)
                    valid
                }
            )
        }
    }
}

@Composable
internal fun TransactionDetailSplitAction(
    showAction: Boolean,
    enabled: Boolean,
    @StringRes notice: Int?,
    onClick: () -> Unit,
    applied: Boolean,
    canUndo: Boolean,
    onUndo: () -> Unit
) {
    var confirmUndo by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showAction) {
            OutlinedButton(
                onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("detail_split_bill")
            ) { Text(stringResource(if (applied) R.string.split_recalculate else R.string.transaction_split_action)) }
        }
        if (applied) {
            TextButton(
                onClick = { confirmUndo = true }, enabled = canUndo,
                modifier = Modifier.fillMaxWidth().testTag("detail_split_undo")
            ) { Text(stringResource(R.string.split_undo)) }
            if (confirmUndo && canUndo) {
                AlertDialog(
                    onDismissRequest = { confirmUndo = false },
                    title = { Text(stringResource(R.string.split_undo_title)) },
                    text = { Text(stringResource(R.string.split_undo_note)) },
                    confirmButton = {
                        TextButton(onClick = { confirmUndo = false; onUndo() }) { Text(stringResource(R.string.split_restore)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmUndo = false }) { Text(stringResource(R.string.common_cancel)) }
                    }
                )
            }
        }
        notice?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}
