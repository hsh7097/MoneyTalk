package com.sanha.moneytalk.core.ui.component

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/** 금액·월·탭처럼 나누면 뜻을 읽기 어려운 짧은 문구만 실제 폭에 맞춘다. */
@Composable
internal fun FittedText(text: String, style: TextStyle, align: TextAlign = TextAlign.Center) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val available = (constraints.maxWidth - 1).coerceAtLeast(1)
        fun width(candidate: TextStyle) =
            measurer.measure(text, style = candidate, softWrap = false, maxLines = 1).size.width

        val preferred = width(style)
        var fitted = style
        if (preferred > available) {
            fitted = style.copy(fontSize = style.fontSize * (available.toFloat() / preferred))
            // 큰 글자에서 sp와 px가 비례하지 않아 계산한 값도 다시 확인한다.
            while (fitted.fontSize.value > 1f && width(fitted) > available) {
                fitted = fitted.copy(fontSize = (fitted.fontSize.value - 0.5f).coerceAtLeast(1f).sp)
            }
        }
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth(),
            style = fitted,
            textAlign = align,
            maxLines = 1,
            softWrap = false
        )
    }
}
