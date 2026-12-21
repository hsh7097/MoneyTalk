package com.sanha.moneytalk.feature.chat.analysis

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sanha.moneytalk.MainViewModel
import com.sanha.moneytalk.R
import com.sanha.moneytalk.ScreenSyncUiState
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.review.RefundQueueRow
import com.sanha.moneytalk.feature.review.RefundQueueTabs
import com.sanha.moneytalk.feature.review.ReviewPeriod
import com.sanha.moneytalk.feature.review.TransactionReviewSheet
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import kotlin.math.abs

@Composable
internal fun AnalysisDashboard(
    onHistory: () -> Unit,
    onAsk: () -> Unit,
    viewModel: AnalysisViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val main: MainViewModel = hiltViewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val sync by main.screenSyncUiState.collectAsStateWithLifecycle(initialValue = ScreenSyncUiState())
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val comparable = remember(state.period, state.startDay, sync) {
        sync.hasSmsPermission && !sync.isSyncing && listOf(state.period, state.period.minusMonths(1)).all {
            main.isMonthSynced(it.year, it.monthValue) && !main.isPagePartiallyCovered(it.year, it.monthValue)
        }
    }
    val app = LocalContext.current.applicationContext
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message -> Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }
    AnalysisContent(state, comparable, onHistory, onAsk, viewModel::includeRefunds, viewModel::changeRefundReview)
}

@Composable
internal fun AnalysisContent(
    state: AnalysisState,
    comparable: Boolean,
    onHistory: () -> Unit,
    onAsk: () -> Unit,
    onIncludeRefunds: (Boolean) -> Unit = {},
    onChangeReview: (RefundRecord) -> Unit = {}
) {
    var evidence by remember(state.period) { mutableStateOf<EvidenceSelection?>(null) }
    var review by remember(state.period) { mutableStateOf<ReviewPeriod?>(null) }
    val data = state.analysis
    val canCompare = comparable && data?.hasPrevious == true
    val context = LocalContext.current
    val openEntry: (SpendingEntry) -> Unit = { entry ->
        if (entry.refund == null) TransactionEditActivity.open(context, expenseId = entry.payment.id)
        else review = ReviewPeriod.forRefund(entry.refund, state.startDay)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("spending-analysis"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.analysis_title), modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onHistory) { Text(stringResource(R.string.analysis_history)) }
            }
        }
        if (data == null) {
            item {
                if (!state.failed) LinearProgressIndicator(Modifier.fillMaxWidth())
                AnalysisNote(stringResource(if (state.failed) R.string.review_error else R.string.analysis_load))
            }
        } else {
            item {
                AnalysisSummary(data, state, canCompare, onIncludeRefunds) { evidence = EvidenceSelection.All }
            }
            if (canCompare) {
                item {
                    AnalysisChanges(state, data, openEntry) { evidence = EvidenceSelection.Category(it) }
                }
            }
            if (data.ledger.reviewCount + data.ledger.dismissedCount > 0) {
                item {
                    var dismissed by remember(state.period) { mutableStateOf(false) }
                    val rows = remember(data.ledger, dismissed) { data.ledger.reviewItems(dismissed) }
                    AnalysisCard {
                        Text(stringResource(R.string.review_queue_title), fontWeight = FontWeight.Bold)
                        RefundQueueTabs(data.ledger, dismissed) { dismissed = it }
                        rows.take(3).forEach { record ->
                            RefundQueueRow(
                                record = record, onChange = onChangeReview,
                                onSelect = { review = ReviewPeriod.forRefund(it.refund, state.startDay) }
                            )
                        }
                        if (rows.size > 3) {
                            TextButton(onClick = {
                                review = ReviewPeriod(
                                    state.current.first, state.current.last, allowScan = false,
                                    refundsOnly = true, showDismissedRefunds = dismissed
                                )
                            }) { Text(stringResource(R.string.review_queue_more, rows.size)) }
                        }
                    }
                }
            }
            if (data.unclassified.isNotEmpty() || data.duplicates.isNotEmpty() || state.transferCount > 0) {
                item {
                    AnalysisCard {
                        Text(stringResource(R.string.analysis_organize), fontWeight = FontWeight.Bold)
                        if (data.unclassified.isNotEmpty()) {
                            AnalysisRow(
                                stringResource(R.string.analysis_unclassified),
                                stringResource(R.string.analysis_counter, data.unclassified.size)
                            ) { evidence = EvidenceSelection.Unclassified }
                        }
                        if (data.duplicates.isNotEmpty()) {
                            AnalysisRow(
                                stringResource(R.string.analysis_duplicates),
                                stringResource(R.string.analysis_pairs, data.duplicates.size)
                            ) { evidence = EvidenceSelection.Duplicates }
                        }
                        if (state.transferCount > 0) {
                            AnalysisRow(
                                stringResource(R.string.transfer_label),
                                stringResource(R.string.analysis_counter, state.transferCount)
                            ) { review = ReviewPeriod(state.current.first, state.current.last, allowScan = false) }
                        }
                    }
                }
            }
        }
        item {
            Button(
                onClick = onAsk,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = FriendlyMoneyColors.action,
                    contentColor = FriendlyMoneyColors.onAction
                )
            ) {
                Text(stringResource(R.string.analysis_ask), modifier = Modifier.padding(vertical = 4.dp))
            }
            AnalysisNote(stringResource(R.string.analysis_offline))
        }
        if (data != null && data.categories.isNotEmpty()) {
            item {
                AnalysisCard {
                    Text(
                        stringResource(if (data.includeRefunds) R.string.analysis_category else R.string.analysis_payment_by_category),
                        fontWeight = FontWeight.Bold
                    )
                    val max = data.categories.maxOf { abs(it.total) }.coerceAtLeast(1L)
                    data.categories.forEach { row ->
                        AnalysisRow(row.category, won(row.total)) { evidence = EvidenceSelection.Category(row.category) }
                        Box(Modifier.fillMaxWidth().height(5.dp).background(FriendlyMoneyColors.mintTint, RoundedCornerShape(4.dp))) {
                            Box(
                                Modifier.fillMaxWidth(abs(row.total).toFloat() / max)
                                    .height(5.dp).background(FriendlyMoneyColors.Mint, RoundedCornerShape(4.dp))
                            )
                        }
                    }
                }
            }
        }
    }
    if (data != null) evidence?.let { filter ->
        AnalysisEvidence(
            selection = filter,
            state = state,
            data = data,
            compare = canCompare,
            onRefund = { refund ->
                evidence = null
                review = ReviewPeriod.forRefund(refund, state.startDay)
            },
            onDismiss = { evidence = null }
        )
    }
    review?.let { TransactionReviewSheet(it, onDismiss = { review = null }) }
}

@Composable
internal fun AnalysisCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun AnalysisRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (value.isNotEmpty()) Text(value, fontWeight = FontWeight.Bold)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
internal fun AnalysisNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun periodText(range: LongRange) = stringResource(
    R.string.analysis_scope, DateUtils.formatDateTime(range.first).take(10), DateUtils.formatDateTime(range.last).take(10)
)

@Composable
internal fun won(amount: Long) = stringResource(R.string.review_money, amount)
