package com.erneys.code

import java.util.concurrent.TimeUnit

/** A single monotonic task deadline shared by runtime and tool broker. */
internal fun taskDeadline(minutes: Int, now: Long = System.nanoTime()): Long {
    require(minutes in 1..120)
    return now + TimeUnit.MINUTES.toNanos(minutes.toLong())
}

internal fun remainingTaskMillis(deadline: Long, now: Long = System.nanoTime()): Long {
    val remaining = deadline - now
    return if (remaining <= 0L) 0L else (remaining + 999_999L) / 1_000_000L
}
