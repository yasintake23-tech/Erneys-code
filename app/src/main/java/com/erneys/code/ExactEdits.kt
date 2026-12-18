package com.erneys.code

import kotlinx.serialization.json.*

internal fun normalizeWorkspaceArguments(tool: String, args: JsonObject): JsonObject = buildJsonObject {
    args.forEach { (key, value) -> put(key, value) }
    fun alias(key: String, vararg aliases: String) {
        if (args[key] != null) return
        val values = aliases.mapNotNull { args[it] }.distinct()
        if (values.size == 1) put(key, values.single())
    }
    alias("path", "file_path", "filePath")
    if (tool in setOf("write_file", "create_file", "propose_file")) alias("text", "content", "new_content")
    if (tool == "replace_text") { alias("old", "old_text", "oldText"); alias("text", "new_text", "newText", "replacement") }
    if (tool == "apply_patch") alias("patch", "diff")
    for (key in listOf("offset", "bytes", "start", "count", "cursor", "wait_seconds", "workflow", "run", "job", "artifact")) {
        val value = args[key] as? JsonPrimitive ?: continue
        if (!value.isString && value.longOrNull != null) put(key, value.content)
    }
    if (tool == "tool_catalog" && args["names"] is JsonArray) {
        put("names", (args["names"] as JsonArray).mapNotNull { (it as? JsonPrimitive)?.takeIf { v -> v.isString }?.content }.joinToString(","))
    }
    for (key in listOf("edits", "requests", "paths", "ranges")) {
        val value = args[key]
        if (value is JsonArray) put(key, value.toString())
    }
}

private fun lineEnding(text: String): String = if (text.contains("\r\n") && !text.replace("\r\n", "").contains('\n')) "\r\n" else "\n"

internal fun exactReplacement(original: String, old: String, replacement: String): String {
    require(old.isNotEmpty()) { "Exact replacement requires nonempty old text" }
    val eol = lineEnding(original)
    fun normalize(value: String) = if (eol == "\r\n") value.replace("\r\n", "\n").replace("\n", "\r\n") else value
    val needle = normalize(old)
    val position = original.indexOf(needle)
    require(position >= 0) { "Old text was not found; read the file and copy exact text, including spaces" }
    require(position == original.lastIndexOf(needle)) { "Old text matches more than once; include more surrounding context" }
    return original.replaceRange(position, position + needle.length, normalize(replacement))
}

/** Exact single-file patch. No fuzzy whitespace, guessed edits or multi-file wrappers. */
internal fun applyExactPatch(original: String, patch: String, expectedPath: String? = null): String {
    require(patch.length <= 1_000_000) { "Patch exceeds 1 MB" }
    val eol = lineEnding(original)
    val normalized = original.replace("\r\n", "\n")
    require(!normalized.contains('\r')) { "Unsupported line endings; use exact replace_text" }
    val source = normalized.split('\n').toMutableList()
    val input = patch.replace("\r\n", "\n").trimEnd('\n').split('\n')
    val wrapped = input.any { it.startsWith("*** ") }
    val lines = if (wrapped) {
        require(input.firstOrNull() == "*** Begin Patch" && input.lastOrNull() == "*** End Patch") { "Use a complete Codex patch wrapper" }
        val updates = input.filter { it.startsWith("*** Update File: ") }
        require(updates.size == 1 && input.count { it.startsWith("*** ") && it !in setOf("*** Begin Patch", "*** End Patch") } == 1) { "Only one Update File is allowed; use edit_files_batch for multiple files" }
        require(expectedPath != null && updates.single().removePrefix("*** Update File: ") == expectedPath) { "Patch path does not match requested file" }
        input.drop(2).dropLast(1)
    } else input.dropWhile { !it.startsWith("@@") }
    require(lines.isNotEmpty() && lines.first().startsWith("@@")) { "Missing @@ patch hunk. Supply a unified diff or use replace_text(path,old,text)" }
    val header = Regex("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*$")
    var cursor = 0
    var minimum = 0
    var delta = 0
    while (cursor < lines.size) {
        val heading = lines[cursor++]
        val numbers = header.matchEntire(heading)
        require(numbers != null || heading == "@@" || heading.startsWith("@@ ") && !heading.startsWith("@@ -")) { "Invalid unified hunk header: $heading" }
        val before = mutableListOf<String>()
        val after = mutableListOf<String>()
        while (cursor < lines.size && !lines[cursor].startsWith("@@")) {
            val line = lines[cursor++]
            when (line.firstOrNull()) {
                ' ' -> { before += line.drop(1); after += line.drop(1) }
                '-' -> before += line.drop(1)
                '+' -> after += line.drop(1)
                else -> error("Invalid patch record. Each line must start with space, + or -; use replace_text for other formats")
            }
        }
        if (numbers != null) {
            require(before.size == numbers.groupValues[2].ifBlank { "1" }.toInt() &&
                after.size == numbers.groupValues[4].ifBlank { "1" }.toInt()) { "Patch hunk line counts do not match actual +/-/context lines" }
        }
        fun matches(at: Int) = at >= minimum && at <= source.size - before.size && before.indices.all { source[at + it] == before[it] }
        val nominal = numbers?.groupValues?.get(1)?.toInt()?.let { it - if (before.isEmpty()) 0 else 1 }?.plus(delta)
        val at = if (nominal != null && matches(nominal)) nominal else {
            require(before.isNotEmpty()) { "Insertion without context requires a valid unified line number" }
            val candidates = (minimum..(source.size - before.size)).asSequence().filter { matches(it) }.take(2).toList()
            require(candidates.size == 1) { if (candidates.isEmpty()) "Patch context not found; read current source and use exact replace_text" else "Patch context ambiguous; add more surrounding lines" }
            candidates.single()
        }
        repeat(before.size) { source.removeAt(at) }
        source.addAll(at, after)
        minimum = at + after.size
        delta += after.size - before.size
    }
    return source.joinToString(eol)
}

/** Advertise native arrays; normalization still accepts older providers' JSON strings. */
internal fun workspaceArgumentSchema(field: String): JsonObject = buildJsonObject {
    if (field !in setOf("requests", "edits", "paths", "ranges")) {
        put("type", "string")
    } else {
        put("type", "array")
        put("minItems", 1)
        put("maxItems", when (field) { "requests", "ranges" -> 8; "edits" -> 12; else -> 20 })
        putJsonObject("items") {
            if (field == "paths") put("type", "string")
            else {
                put("type", "object")
                put("additionalProperties", false)
                val properties = when (field) {
                    "requests" -> listOf("path", "offset", "bytes", "known_receipt")
                    "ranges" -> listOf("path", "start", "count")
                    else -> listOf("path", "op", "old", "text", "patch")
                }
                putJsonObject("properties") {
                    properties.forEach { key -> putJsonObject(key) {
                        put("type", if (key in setOf("offset", "bytes", "start", "count")) "integer" else "string")
                        if (key == "op") putJsonArray("enum") { listOf("create", "replace", "patch").forEach { add(it) } }
                    } }
                }
                putJsonArray("required") { add("path"); if (field == "edits") add("op"); if (field == "ranges") add("start") }
            }
        }
    }
}

/** Never repair a mutating payload. Only a single missing closing delimiter on a valid
 * read-only list can be recovered. */
internal fun parseWorkspaceBatch(raw: String, field: String, allowReadClosure: Boolean = false): JsonArray {
    val value = raw.trim()
    val parsed = runCatching { json.parseToJsonElement(value) as? JsonArray }.getOrNull()
        ?: if (allowReadClosure && field == "requests" && value.startsWith("[") && value.endsWith("}"))
            runCatching { json.parseToJsonElement(value + "]") as? JsonArray }.getOrNull() else null
    return requireNotNull(parsed) { "Invalid structured JSON array for '$field'. Send an array, not nested quoted JSON. No content was applied." }
}

/** Decoder exception messages may contain source excerpts; do not return them to UI/model. */
internal fun safeWorkspaceToolError(error: Throwable): String =
    if (error is kotlinx.serialization.SerializationException) "Invalid JSON arguments; regenerate a valid structured payload"
    else error.message.orEmpty().substringBefore("JSON input:").take(320)
