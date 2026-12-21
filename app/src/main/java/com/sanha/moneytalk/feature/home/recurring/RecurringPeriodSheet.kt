package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sanha.moneytalk.R
import kotlin.math.roundToInt

/** 창 전체가 목록의 다음 드래그를 가로채지 않도록 손잡이만 이동 입력을 받는다. */
@Composable
internal fun RecurringPeriodSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val title = stringResource(R.string.home_fixed_title)
        val threshold = with(LocalDensity.current) { 72.dp.toPx() }
        var offset by remember(Unit) { mutableFloatStateOf(0f) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Spacer(Modifier.matchParentSize().pointerInput(onDismiss) {
                detectTapGestures { onDismiss() }
            })
            Surface(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize().padding(top = 12.dp)
                    .offset { IntOffset(0, offset.roundToInt()) }
                    .semantics { paneTitle = title },
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(Modifier.navigationBarsPadding()) {
                    Box(
                        Modifier.fillMaxWidth().height(48.dp).testTag("fixed-period-handle")
                            .semantics {
                                dismiss {
                                    onDismiss()
                                    true
                                }
                            }
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { delta ->
                                    offset = (offset + delta).coerceAtLeast(0f)
                                },
                                onDragStopped = {
                                    if (offset >= threshold) onDismiss()
                                    else animate(offset, 0f) { value, _ -> offset = value.coerceAtLeast(0f) }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Spacer(
                            Modifier.size(32.dp, 4.dp)
                                .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp))
                        )
                    }
                    content()
                }
            }
        }
    }
}
