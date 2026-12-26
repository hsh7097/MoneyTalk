package com.sanha.moneytalk.feature.splitbill.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import kotlinx.coroutines.launch

@Composable
internal fun SplitBillPreviewActions(
    message: String,
    result: SplitBillResult,
    validateForShare: suspend () -> Boolean,
    previewEnabled: Boolean
) {
    val context = LocalContext.current
    var showFallback by rememberSaveable { mutableStateOf(false) }
    var otherAppsUnavailable by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentMessage by rememberUpdatedState(message)
    val currentPreviewEnabled by rememberUpdatedState(previewEnabled)
    var checking by remember { mutableStateOf(false) }
    val currentResult by rememberUpdatedState(result)

    fun shareIfCurrent(action: () -> Unit) {
        if (checking) return
        val fromFallback = showFallback
        checking = true
        scope.launch {
            try {
                if (validateForShare() && message == currentMessage && currentPreviewEnabled &&
                    currentResult === result &&
                    fromFallback == showFallback && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) action()
            } finally {
                checking = false
            }
        }
    }

    Button(
        enabled = previewEnabled && !checking,
        onClick = {
            shareIfCurrent {
                otherAppsUnavailable = false
                showFallback = !context.openShareTarget(splitBillTextIntent(message).setPackage("com.kakao.talk"))
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.large, contentPadding = ButtonDefaults.TextButtonContentPadding
    ) { Text(stringResource(R.string.split_bill_share_kakao), style = MaterialTheme.typography.titleMedium) }
    if (showFallback) {
        AlertDialog(
            onDismissRequest = { showFallback = false },
            title = { Text(stringResource(R.string.split_bill_kakao_unavailable)) },
            text = {
                Text(stringResource(if (otherAppsUnavailable) R.string.split_bill_no_share_app else R.string.split_bill_fallback_choices))
            },
            confirmButton = {
                TextButton(onClick = {
                    shareIfCurrent {
                        val chooser = Intent.createChooser(splitBillTextIntent(message), context.getString(R.string.split_bill_other_app))
                        if (context.openShareTarget(chooser)) showFallback = false else otherAppsUnavailable = true
                    }
                }, enabled = !otherAppsUnavailable && !checking) { Text(stringResource(R.string.split_bill_other_app)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    shareIfCurrent {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.split_bill_title), message))
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            Toast.makeText(context, R.string.split_bill_copied, Toast.LENGTH_SHORT).show()
                        }
                        showFallback = false
                    }
                }) { Text(stringResource(R.string.split_bill_copy)) }
            }
        )
    }
}

private fun splitBillTextIntent(message: String) = Intent(Intent.ACTION_SEND)
    .setType("text/plain")
    .putExtra(Intent.EXTRA_TEXT, message)

// Launch directly so package visibility on Android 11+ doesn't hide an installed share target.
private fun Context.openShareTarget(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
