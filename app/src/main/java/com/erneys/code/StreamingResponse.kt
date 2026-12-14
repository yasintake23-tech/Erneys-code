package com.erneys.code

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.delay

/** Bounded reveal, never split a UTF-16 surrogate pair. Large bursts catch up without delaying RPC. */
internal fun revealEnd(text: String, start: Int, maxLetters: Int): Int {
    require(start in 0..text.length && maxLetters > 0)
    val count = minOf(maxLetters, text.codePointCount(start, text.length))
    return text.offsetByCodePoints(start, count)
}

internal fun revealBatch(backlog: Int): Int = when {
    backlog > 2000 -> 48
    backlog > 500 -> 16
    backlog > 100 -> 5
    backlog > 20 -> 2
    else -> 1
}

/** Presentation-only effect. Old messages and saved source/Markdown stay untouched. */
@Composable internal fun StreamingResponseBody(text: String, live: Boolean, finished: @Composable (String) -> Unit) {
    var shown by remember { mutableIntStateOf(if (live) 0 else text.length) }
    var presenting by remember { mutableStateOf(live) }
    // Only the last few revealed glyphs need per-glyph alpha; older text is one opaque span.
    val births = remember { mutableMapOf<Int, Long>() }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(text, live) {
        if (!live && !presenting) {
            shown = text.length
            return@LaunchedEffect
        }
        presenting = true
        if (shown > text.length) {
            shown = 0
            births.clear()
        }
        while (shown < text.length || births.isNotEmpty()) {
            val now = System.nanoTime() / 1_000_000L
            val end = revealEnd(text, shown, revealBatch(text.length - shown))
            var at = shown
            while (at < end) {
                births[at] = now
                at += Character.charCount(text.codePointAt(at))
            }
            shown = end
            births.entries.removeAll { now - it.value >= 180L }
            tick = now
            delay(30L)
        }
        if (!live) presenting = false
    }
    if (live || presenting) {
        val color = ink
        val end = shown.coerceAtMost(text.length)
        val frame = tick
        val annotated = buildAnnotatedString {
            val first = (births.keys.minOrNull() ?: end).coerceAtMost(end)
            append(text.substring(0, first))
            var at = first
            while (at < end) {
                val next = minOf(end, at + Character.charCount(text.codePointAt(at)))
                val alpha = births[at]?.let { (0.10f + 0.90f * ((frame - it) / 180f).coerceIn(0f, 1f)) } ?: 1f
                withStyle(SpanStyle(color = color.copy(alpha = alpha))) { append(text.substring(at, next)) }
                at = next
            }
        }
        SelectionContainer {
            Text(annotated, Modifier.fillMaxWidth(), color = color, style = MaterialTheme.typography.bodyLarge)
        }
    } else finished(text)
}
