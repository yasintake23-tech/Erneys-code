package com.erneys.code

import kotlinx.serialization.json.*

internal fun actionsQuery(branch: String, commit: String = ""): Map<String, String> {
    require(branch.isNotBlank() && branch.length <= 255 && branch.none { it.isWhitespace() || it.isISOControl() }) {
        "Select a valid branch"
    }
    require(commit.isEmpty() || commit.matches(Regex("[a-fA-F0-9]{40}"))) { "Expected a full 40-character commit SHA" }
    return buildMap {
        put("branch", branch)
        if (commit.isNotEmpty()) put("head_sha", commit.lowercase())
    }
}

internal fun orderedActionRuns(items: List<JsonObject>, branch: String? = null, commit: String? = null): List<JsonObject> =
    items.filter { (branch == null || it.str("head_branch") == branch) &&
        (commit == null || it.str("head_sha").equals(commit, ignoreCase = true)) }
        .sortedWith(compareByDescending<JsonObject> { it.str("created_at") }
            .thenByDescending { it.str("id").toLongOrNull() ?: 0L }
            .thenByDescending { it.str("run_attempt").toLongOrNull() ?: 0L })
        .distinctBy { it.str("id") }

internal fun activeActionRun(run: JsonObject): Boolean =
    run.str("status") != "completed"

internal fun successfulActionRun(run: JsonObject): Boolean =
    run.str("status") == "completed" && run.str("conclusion") == "success"

internal fun actionRunReceipt(run: JsonObject): JsonObject = buildJsonObject {
    listOf("id", "name", "status", "conclusion", "head_sha", "head_branch", "html_url",
        "created_at", "updated_at", "run_started_at", "run_number", "run_attempt", "workflow_id").forEach { key ->
        run[key]?.let { put(key, it) }
    }
}
