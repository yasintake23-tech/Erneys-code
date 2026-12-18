package com.erneys.code

import java.io.File
import java.io.RandomAccessFile
import kotlinx.serialization.json.*

/** Explicit byte extent, independent of whether the full file fit in a single page. */
internal data class ByteReadPage(val text: String, val offset: Long, val end: Long, val size: Long) {
    val eof get() = end == size
    val complete get() = offset == 0L && eof
    fun metadata() = buildJsonObject {
        put("offset", offset); put("end_offset", end); put("size", size)
        put("bytes_read", end - offset); put("remaining_bytes", size - end)
        put("eof", eof); put("complete", complete)
        if (!eof) put("next_offset", end)
    }
}
internal fun readBytePage(file: File, offset: Long, count: Int): ByteReadPage {
    require(file.isFile) { "Not a regular file" }
    return RandomAccessFile(file, "r").use { input ->
        val size = input.length()
        require(offset in 0..size) { "Offset $offset outside file of $size bytes" }
        input.seek(offset)
        val bytes = ByteArray(minOf(count.toLong() + 3, size - offset).toInt())
        input.readFully(bytes)
        check(input.length() == size) { "File size changed while reading; retry this file only" }
        decodeBytePage(bytes, offset, count, size)
    }
}
internal fun textBytePage(text: String, offset: Long, count: Int): ByteReadPage {
    val bytes = text.toByteArray()
    require(offset in 0..bytes.size.toLong()) { "Offset $offset outside file of ${bytes.size} bytes" }
    return decodeBytePage(bytes.copyOfRange(offset.toInt(), minOf(bytes.size.toLong(), offset + count + 3).toInt()), offset, count, bytes.size.toLong())
}
private fun decodeBytePage(bytes: ByteArray, offset: Long, count: Int, size: Long): ByteReadPage {
    require(count > 0 && bytes.none { it == 0.toByte() }) { "Binary file or invalid page size" }
    var end = minOf(bytes.size, count)
    // Extend at most three bytes to complete the final UTF-8 character.
    while (end < bytes.size && bytes[end].toInt() and 0xC0 == 0x80) end++
    val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes, 0, end)).toString()
    return ByteReadPage(text, offset, offset + end, size)
}

/** Water-fill shared capacity, giving unused capacity from small files to larger ones.
 * Every valid item receives its minimum share; invalid/EOF items demand zero. */
internal fun allocateReadBytes(demands: List<Int>, budget: Int): List<Int> {
    val allocated = MutableList(demands.size) { 0 }
    var remaining = budget.coerceAtLeast(0)
    val active = demands.indices.filter { demands[it] > 0 }.toMutableList()
    while (remaining > 0 && active.isNotEmpty()) {
        val share = maxOf(1, remaining / active.size)
        val iterator = active.iterator()
        while (iterator.hasNext() && remaining > 0) {
            val i = iterator.next()
            val amount = minOf(share, remaining, demands[i] - allocated[i])
            allocated[i] += amount; remaining -= amount
            if (allocated[i] == demands[i]) iterator.remove()
        }
    }
    return allocated
}

/** Bounded per-task coverage. Exact page digests avoid claiming overlapping different versions are identical. */
internal class ByteCoverage {
    private data class Key(val path: String, val offset: Long, val end: Long, val size: Long)
    private val seen = LinkedHashMap<Key, String>()
    fun clear() = seen.clear()
    fun mark(path: String, page: ByteReadPage, safeText: String): Pair<Long, Long> {
        val key = Key(path, page.offset, page.end, page.size)
        val hash = changeFingerprint(safeText)
        val count = page.end - page.offset
        val repeated = seen[key] == hash
        seen.remove(key)
        if (seen.size >= 2048) seen.remove(seen.keys.first())
        seen[key] = hash
        return if (repeated) 0L to count else count to 0L
    }
}
