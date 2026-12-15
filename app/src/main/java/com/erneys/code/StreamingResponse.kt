package com.erneys.code

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Render every received provider delta immediately. No character timers, no replay queue. */
@Composable internal fun StreamingResponseBody(text: String, live: Boolean, finished: @Composable (String) -> Unit) {
    if (live) SelectionContainer {
        Text(text, Modifier.fillMaxWidth(), color = ink, style = MaterialTheme.typography.bodyLarge)
    } else finished(text)
}
