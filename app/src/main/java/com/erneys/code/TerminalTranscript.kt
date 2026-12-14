package com.erneys.code

/** Bounded plain-text PTY stream; consumes ANSI sequences across read boundaries.
 * Handles carriage return, backspace, erase-line and clear-display. Not a full VT emulator. */
internal class TerminalTranscript(private val limit: Int = 64_000) {
    private val text = StringBuilder()
    private val sequence = StringBuilder()
    private var state = 0
    private var column = 0
    private var lineStart = 0

    fun append(chunk: String): String {
        for (c in chunk) when (state) {
            1 -> when (c) {
                '[' -> { sequence.clear(); state = 2 }
                ']', 'P', '^', '_' -> state = 3
                else -> state = 0
            }
            2 -> {
                if (c in '@'..'~') {
                    when (c) {
                        'K' -> when (sequence.toString().toIntOrNull() ?: 0) {
                            0 -> text.delete(minOf(lineStart + column, text.length), text.length)
                            2 -> { text.delete(lineStart, text.length); column = 0 }
                        }
                        'J' -> if (sequence.toString() in setOf("2", "3")) {
                            text.clear(); lineStart = 0; column = 0
                        }
                    }
                    sequence.clear(); state = 0
                } else if (sequence.length < 64) sequence.append(c)
            }
            3 -> when (c) {
                '\u0007' -> state = 0
                '\u001b' -> state = 4
            }
            4 -> state = if (c == '\\') 0 else 3
            else -> when (c) {
                '\u001b' -> state = 1
                '\r' -> column = 0
                '\b' -> column = (column - 1).coerceAtLeast(0)
                '\n' -> { text.append('\n'); lineStart = text.length; column = 0 }
                '\t' -> repeat(4 - column % 4) { write(' ') }
                else -> if (!c.isISOControl()) write(c)
            }
        }
        if (text.length > limit) {
            var trim = text.length - limit
            if (trim < text.length && Character.isLowSurrogate(text[trim])) trim++
            text.delete(0, trim)
            val removedFromLine = (trim - lineStart).coerceAtLeast(0)
            lineStart = (lineStart - trim).coerceAtLeast(0)
            column = (column - removedFromLine).coerceIn(0, text.length - lineStart)
        }
        return text.toString()
    }

    private fun write(c: Char) {
        val index = lineStart + column
        if (index < text.length) text.setCharAt(index, c) else text.append(c)
        column++
    }
}
