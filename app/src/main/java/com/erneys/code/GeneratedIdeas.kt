package com.erneys.code

import kotlinx.serialization.json.*

internal data class IdeaGeneration(val ideas: List<OrbitIdea> = emptyList(), val loading: Boolean = false, val error: String = "")

internal fun parseGeneratedIdeas(text: String, excluded: List<String> = emptyList()): List<OrbitIdea> {
    val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val entries = json.parseToJsonElement(clean).jsonArray
    val seen = excluded.map { it.trim().lowercase(java.util.Locale.ROOT) }.toMutableSet()
    return entries.mapNotNull { entry ->
        val obj = entry as? JsonObject ?: return@mapNotNull null
        val title = (obj["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        val prompt = (obj["prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (title.length !in 3..60 || prompt.length !in 12..650 || !seen.add(title.lowercase(java.util.Locale.ROOT))) null
        else OrbitIdea(title, prompt)
    }.take(8)
}
