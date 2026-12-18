package com.erneys.code

import kotlinx.serialization.json.*

/** Tracks actual delivered source, not requested ranges. No source bodies retained. */
internal class SourceCoverage {
    private data class Location(val path: String, val line: Int)
    private val seen = LinkedHashMap<Location, String>()
    private val content = LinkedHashMap<Pair<String, String>, Unit>()
    private var generation = 0
    fun invalidate() { seen.clear(); content.clear(); generation++ }
    data class Stats(val fresh: Int, val repeated: Int)
    private fun markContent(path: String, text: String): Boolean {
        val key = path to changeFingerprint(text)
        val repeated = key in content
        content.remove(key)
        if (content.size >= 24_000) content.remove(content.keys.first())
        content[key] = Unit
        return repeated
    }
    fun markText(path: String, text: String): Stats {
        var fresh = 0
        var repeated = 0
        text.lineSequence().filter(String::isNotEmpty).forEach { line ->
            if (markContent(path, line)) repeated++ else fresh++
        }
        return Stats(fresh, repeated)
    }
    fun mark(path: String, page: JsonObject): Stats {
        var fresh = 0
        var repeated = 0
        for (value in page.arr("lines")) {
            val row = value as? JsonObject ?: continue
            if (row["truncated"]?.jsonPrimitive?.booleanOrNull == true) continue
            val number = row["line"]?.jsonPrimitive?.intOrNull ?: continue
            val text = row.str("text")
            val key = Location(path, number)
            val hash = changeFingerprint(text)
            val sameLocation = seen[key] == hash
            val sameContent = text.isNotEmpty() && markContent(path, text)
            if (sameLocation || sameContent) repeated++ else fresh++
            seen.remove(key)
            if (seen.size >= 12_000) seen.remove(seen.keys.first())
            seen[key] = hash
        }
        return Stats(fresh, repeated)
    }
    fun decorate(path: String, page: JsonObject): JsonObject {
        val stats = mark(path, page)
        return buildJsonObject {
            page.forEach { (key, value) -> put(key, value) }
            put("path", path); put("source_generation", generation)
            put("new_lines", stats.fresh); put("repeated_lines", stats.repeated)
            if (stats.repeated > 0 && stats.fresh == 0)
                put("coverage_note", "These exact lines were already delivered in this task. Use the latest visible copy; read a different missing range only if needed.")
        }
    }
}

internal enum class WorkStage { DISCOVER, FOCUS, IMPLEMENT, VERIFY, DELIVER }
/** Guidance, not authority: never forces writes, suppresses required verification or caps model requests. */
internal class WorkProgress {
    private var reads = 0
    private var noProgress = 0
    private var stage = WorkStage.DISCOVER
    fun observe(tool: String, result: String): JsonObject {
        when (tool) {
            in sourceDiscoveryTools -> {
                reads++
                val payload = runCatching { json.parseToJsonElement(result) as? JsonObject }.getOrNull()
                val pages = if (payload == null) emptyList() else listOf(payload) +
                    payload.arr("ranges").mapNotNull { it as? JsonObject } +
                    payload.arr("files").mapNotNull { it as? JsonObject } +
                    payload.arr("declarations").mapNotNull { (it as? JsonObject)?.get("source") as? JsonObject }
                val novel = pages.sumOf { (it["new_lines"]?.jsonPrimitive?.longOrNull ?: 0L) + (it["new_bytes"]?.jsonPrimitive?.longOrNull ?: 0L) }
                val repeated = pages.sumOf { (it["repeated_lines"]?.jsonPrimitive?.longOrNull ?: 0L) + (it["repeated_bytes"]?.jsonPrimitive?.longOrNull ?: 0L) }
                val empty = payload != null && listOf("items", "declarations", "lines").any { key ->
                    payload[key] is JsonArray && payload.arr(key).isEmpty()
                }
                val repetitionDominates = repeated >= 20 && repeated > novel
                if (empty || repetitionDominates || novel == 0L && repeated > 0) noProgress++ else if (novel > 0) noProgress = 0
                if (stage in setOf(WorkStage.DISCOVER, WorkStage.FOCUS) && (reads >= 8 || noProgress >= 2)) stage = WorkStage.FOCUS
            }
            "create_file", "write_file", "replace_text", "apply_patch", "edit_files_batch", "propose_file" -> {
                stage = WorkStage.IMPLEMENT; reads = 0; noProgress = 0
            }
            "git_diff", "github_workflow_jobs", "github_workflow_runs", "github_job_logs" ->
                if (stage != WorkStage.DELIVER && stage != WorkStage.DISCOVER) stage = WorkStage.VERIFY
            "git_commit", "git_push", "git_deliver" -> stage = WorkStage.DELIVER
        }
        return buildJsonObject {
            put("stage", stage.name.lowercase()); put("discovery_calls", reads); put("stagnant_reads", noProgress)
            if (stage == WorkStage.FOCUS) put("next_action",
                "If implementation was requested, use already visible exact source to make the smallest justified edit. Otherwise finish the analysis. For genuinely missing evidence use one read_lines_batch or inspect_source. Do not keep switching read tools or rereading overlapping ranges. Never guess or skip necessary validation.")
        }
    }
}

internal val sourceDiscoveryTools = setOf("read_file", "read_file_range", "read_lines", "read_lines_batch",
    "read_files_batch", "read_file_cached", "search_symbols", "source_outline", "inspect_source",
    "search_matches", "search_code", "search_files", "list_tree", "list_files")

/** A declaration query may contain a kind prefix, e.g. 'class IdeViewModel'. */
internal fun symbolSearchTerm(query: String): String = query.trim()
    .replace(Regex("^(?i:class|fun|def|interface|object|struct|enum|record|typealias)\\s+"), "")
    .substringBefore('(').trim().take(128)

internal data class SourceLineRange(val path: String, val start: Int, val end: Int)
internal fun mergeSourceRanges(ranges: List<SourceLineRange>): List<SourceLineRange> {
    val result = mutableListOf<SourceLineRange>()
    for (range in ranges.sortedWith(compareBy<SourceLineRange> { it.path }.thenBy { it.start })) {
        val previous = result.lastOrNull()
        if (previous != null && previous.path == range.path && range.start <= previous.end + 1 && maxOf(previous.end, range.end) - previous.start < 200)
            result[result.lastIndex] = previous.copy(end = maxOf(previous.end, range.end))
        else result += range
    }
    return result
}
