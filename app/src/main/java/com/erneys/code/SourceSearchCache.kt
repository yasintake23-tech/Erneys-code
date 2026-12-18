package com.erneys.code

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

/** Bounded per-task source search cache. Metadata is a hint; exact edits still inspect current source. */
internal class SourceSearchCache(private val maxBytes: Long = 4L * 1024 * 1024) {
    private data class Stamp(val size: Long, val modified: java.nio.file.attribute.FileTime, val key: Any?)
    private data class Entry(val stamp: Stamp, val lines: List<String>, val bytes: Long)
    private val entries = LinkedHashMap<String, Entry>(16, .75f, true)
    private var retainedBytes = 0L
    private fun stamp(file: File): Stamp? = runCatching {
        val a = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!a.isRegularFile) null else Stamp(a.size(), a.lastModifiedTime(), a.fileKey())
    }.getOrNull()

    fun clear() { entries.clear(); retainedBytes = 0 }
    fun matches(file: File, relative: String, query: String, context: CoroutineContext): List<String> {
        context.ensureActive()
        val version = stamp(file) ?: return emptyList()
        if (version.size > 1_000_000) return emptyList()
        val old = entries[relative]
        if (old != null && old.stamp != version) {
            retainedBytes -= old.bytes
            entries.remove(relative)
        }
        val lines = entries[relative]?.lines ?: if (version.size <= 128 * 1024) {
            val loaded = file.bufferedReader().useLines { sequence ->
                sequence.take(4097).map { context.ensureActive(); it }.toList()
            }
            if (loaded.size <= 4096 && stamp(file) == version) {
                val bytes = loaded.sumOf { it.length.toLong() * 2 + 48 }.coerceAtLeast(128)
                if (bytes <= maxBytes) {
                    while ((retainedBytes + bytes > maxBytes || entries.size >= 512) && entries.isNotEmpty()) {
                        val key = entries.keys.first()
                        retainedBytes -= entries.remove(key)!!.bytes
                    }
                    entries[relative] = Entry(version, loaded, bytes)
                    retainedBytes += bytes
                }
                loaded
            } else null
        } else null
        fun collect(source: Sequence<String>): List<String> {
            val hits = ArrayList<String>()
            for ((index, line) in source.withIndex()) {
                context.ensureActive()
                if (!line.contains('\u0000') && line.contains(query, true)) {
                    hits += "$relative:${index + 1}: ${line.take(500)}"
                    if (hits.size == 100) break
                }
            }
            return hits
        }
        return if (lines != null) collect(lines.asSequence()) else file.bufferedReader().useLines(::collect)
    }
}
