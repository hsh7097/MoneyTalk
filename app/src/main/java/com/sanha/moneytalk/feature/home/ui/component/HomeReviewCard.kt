package com.sanha.moneytalk.feature.home.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.home.ui.theme.HomeColors

@Composable
internal fun HomeReviewCard(
    count: Int,
    transferCandidates: Int,
    linkedTransfers: Int,
    hasTransfers: Boolean,
    hasRefunds: Boolean,
    allowScan: Boolean,
    empty: Boolean,
    onReview: () -> Unit
) {
    val pending = count > 0 || transferCandidates > 0
    val accent = when {
        !pending -> HomeColors.mintTintContent
        HomeColors.isDark -> Color(0xFFFFD8A3)
        else -> Color(0xFF814411)
    }
    val background = when {
        !pending -> HomeColors.mintTint
        HomeColors.isDark -> Color(0xFF3D3021)
        else -> Color(0xFFFFF0D9)
    }
    val title = when {
        hasTransfers -> stringResource(R.string.review_title)
        pending -> stringResource(R.string.home_review_pending, count)
        !allowScan -> stringResource(R.string.home_review_refunds)
        empty -> stringResource(R.string.home_review_empty)
        hasRefunds -> stringResource(R.string.home_review_action)
        else -> stringResource(R.string.home_review_label)
    }
    val subtitle = when {
        pending -> R.string.home_review_subtitle
        !allowScan -> R.string.home_review_only
        empty -> R.string.home_review_empty_hint
        else -> R.string.home_review_period
    }
    Surface(
        onClick = onReview,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().testTag("home-message-review"),
        color = background,
        contentColor = accent
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (hasTransfers) {
                    if (transferCandidates > 0) {
                        Text(stringResource(R.string.transfer_candidates, transferCandidates), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (linkedTransfers > 0) {
                        Text(stringResource(R.string.transfer_grouped, linkedTransfers), style = MaterialTheme.typography.bodySmall)
                    }
                    if (transferCandidates == 0 && linkedTransfers == 0) {
                        Text(stringResource(R.string.transfer_dismissed), style = MaterialTheme.typography.bodySmall)
                    }
                    if (count > 0) {
                        Text(stringResource(R.string.home_review_pending, count), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text(stringResource(subtitle), style = MaterialTheme.typography.bodySmall)
                }
                if ((pending || hasTransfers) && allowScan) {
                    Text(
                        stringResource(R.string.home_review_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}
