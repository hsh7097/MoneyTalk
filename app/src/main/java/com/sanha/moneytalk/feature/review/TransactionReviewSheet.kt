package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.sms.SmsReviewItem
import com.sanha.moneytalk.core.transfer.OwnTransferPair
import com.sanha.moneytalk.core.transfer.TransferAction
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionReviewSheet(
    period: ReviewPeriod,
    onDismiss: () -> Unit,
    onRequestSmsPermission: ((onGranted: () -> Unit) -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    viewModel: TransactionReviewViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var candidate by remember(period) { mutableStateOf<SmsReviewItem?>(null) }
    // 원문과 결제 후보는 시트가 열려 있는 동안에만 유지한다.
    DisposableEffect(period, viewModel) {
        viewModel.open(period)
        onDispose { viewModel.clear() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            Modifier.fillMaxHeight(0.93f).imePadding().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val entry = candidate
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (entry != null) {
                    TextButton(onClick = { candidate = null }, enabled = !state.busy) {
                        Text(stringResource(R.string.review_back))
                    }
                }
                val title = when {
                    entry != null -> R.string.review_check
                    else -> R.string.review_title
                }
                Text(stringResource(title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
            }
            state.message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.primary) }
            when {
                state.busy -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    ReviewHint(stringResource(R.string.review_saving))
                }
                entry != null -> Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MessageEntry(entry)
                    Button(
                        onClick = { candidate = null; viewModel.restore(entry) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.review_add)) }
                }
                else -> ReviewList(
                    period, state, onCheck = { candidate = it },
                    onScan = viewModel::scan,
                    onTransfer = viewModel::changeTransfer,
                    onPrevious = onPrevious, onNext = onNext,
                    onPermission = onRequestSmsPermission?.let { request -> { request(viewModel::scan) } },
                    onManual = { onDismiss(); TransactionEditActivity.open(context) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewList(
    period: ReviewPeriod,
    state: ReviewState,
    onCheck: (SmsReviewItem) -> Unit,
    onScan: () -> Unit,
    onPermission: (() -> Unit)?,
    onManual: () -> Unit,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onTransfer: (OwnTransferPair, TransferAction) -> Unit = { _, _ -> },
) {
    val result = state.result
    val (ready, other) = remember(result) { result?.items.orEmpty().partition { it.canSave } }
    var showOther by remember(period) { mutableStateOf(false) }
    var showCandidates by remember(period) { mutableStateOf(true) }
    var showLinked by remember(period) { mutableStateOf(false) }
    var showDismissed by remember(period) { mutableStateOf(false) }
    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            val dates = stringResource(
                R.string.review_period, DateUtils.formatDateTime(period.start).take(10),
                DateUtils.formatDateTime(period.end).take(10)
            )
            if (onPrevious == null && onNext == null) {
                ReviewHint(dates)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = onPrevious != null, onClick = { onPrevious?.invoke() }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.home_previous_month))
                    }
                    Text(dates, Modifier.weight(1f), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium)
                    IconButton(enabled = onNext != null, onClick = { onNext?.invoke() }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.home_next_month))
                    }
                }
            }
        }
        if (!state.transfers.isEmpty) {
            transferEntries(
                state.transfers, showCandidates, showLinked, showDismissed,
                toggleCandidates = { showCandidates = !showCandidates },
                toggleLinked = { showLinked = !showLinked }, toggleDismissed = { showDismissed = !showDismissed },
                onTransfer = onTransfer
            )
        }
        if (period.allowScan) {
            item {
                when {
                    state.permissionMissing -> ReviewHint(stringResource(R.string.review_no_permission))
                    result == null -> ReviewHint(stringResource(R.string.review_local))
                    !result.smsReadSucceeded -> Text(
                        stringResource(R.string.review_read_error), color = MaterialTheme.colorScheme.error
                    )
                    else -> {
                        ReviewHeader(stringResource(R.string.review_candidate, ready.size))
                        if (ready.isEmpty()) ReviewHint(stringResource(R.string.review_empty))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!state.permissionMissing) {
                        TextButton(onClick = onScan) {
                            Text(stringResource(if (result == null) R.string.review_scan else R.string.review_scan_again))
                        }
                    } else if (onPermission != null) {
                        Button(onClick = onPermission) { Text(stringResource(R.string.review_permission)) }
                    }
                    TextButton(onClick = onManual) { Text(stringResource(R.string.review_manual)) }
                }
            }
            items(ready, key = { it.input.id }) { item -> MessageEntry(item) { onCheck(item) } }
        } else {
            item { ReviewHint(stringResource(R.string.review_limit)) }
        }
        if (other.isNotEmpty()) {
            item {
                OutlinedButton(onClick = { showOther = !showOther }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (showOther) R.string.review_collapse else R.string.review_uncertain, other.size))
                }
                if (showOther) ReviewHint(stringResource(R.string.review_notes))
            }
            if (showOther) items(other, key = { it.input.id }) { MessageEntry(it) }
        }
        if (period.allowScan && result != null) item { ReviewHint(stringResource(R.string.review_local)) }
    }
}
