package com.erneys.code

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

@Serializable
data class AgentReport(val state: String, val elapsed: Long, val input: Long?, val output: Long?,
    val proposals: Int, val activities: List<AgentActivity>, val receipts: List<String>, val timing: AgentTiming? = null,
    val requests: NativeRequestProgress? = null)

internal class AgentReportStore(private val directory: File) {
    private fun folder(conversation: String) = File(directory, changeFingerprint(conversation))
    private fun target(message: Message) = File(folder(message.conversationId), "${message.sequence}-${message.created}.json")
    @Synchronized fun save(message: Message, report: AgentReport) {
        require(message.sequence > 0 && message.role == "assistant")
        val file = target(message)
        file.parentFile?.mkdirs()
        val temp = File.createTempFile("report-", ".tmp", file.parentFile)
        try {
            temp.writeText(json.encodeToString(report))
            check(temp.renameTo(file))
        } finally { temp.delete() }
        // Bound the local archive independently from the chat database.
        file.parentFile?.listFiles()?.filter { it.extension == "json" }?.sortedByDescending(File::lastModified)
            ?.drop(100)?.forEach { it.delete() }
    }
    @Synchronized fun read(message: Message): AgentReport? = runCatching {
        val file = target(message)
        if (!file.isFile || file.length() > 1_000_000L) null else json.decodeFromString<AgentReport>(file.readText())
    }.getOrNull()
    @Synchronized fun remove(conversation: String) { folder(conversation).deleteRecursively() }
}

// Large provider chunks are progressively presented; small native token deltas are untouched.
// Code point boundaries avoid breaking emoji or supplementary characters.
internal fun streamSlices(text: String): List<String> {
    if (text.length <= 48) return listOf(text)
    val size = maxOf(16, (text.length + 74) / 75)
    val result = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(text.length, start + size)
        if (end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end++
        result += text.substring(start, end)
        start = end
    }
    return result
}

/** Separate provider-reported summary parts, never invent content between streaming deltas. */
internal fun appendReasoningSummary(current: String, delta: String, newPart: Boolean): String {
    if (delta.isEmpty()) return current
    val separator = if (newPart && current.isNotBlank()) "\n\n" else ""
    return (current + separator + delta).takeLast(24_000)
}
