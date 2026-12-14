package com.erneys.code

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import okhttp3.Response
import java.io.IOException

@Serializable
data class GitHubAccount(val login: String, val avatar: String, val expiration: String = "")

enum class GitHubProblem { CREDENTIAL, EXPIRED, PERMISSION, NOT_FOUND, RATE_LIMIT, SERVICE }

class GitHubFailure(val status: Int, val problem: GitHubProblem) : IOException("GitHub HTTP $status")

internal fun normalizeGitHubToken(input: String): String {
    val pasted = input.trim().removeSurrounding("\"").removeSurrounding("'").trim()
    val token = pasted.replaceFirst(Regex("^(Authorization:\\s*)?(Bearer|token)\\s+", RegexOption.IGNORE_CASE), "").trim()
    require(token.isNotEmpty() && token.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' })
    return token
}

internal fun gitHubProblem(response: Response): GitHubProblem {
    val expiration = response.header("GitHub-Authentication-Token-Expiration")
    val expired = expiration?.let { header ->
        runCatching {
            java.time.OffsetDateTime.parse(header.replaceFirst(" ", "T").replace(" UTC", " +00:00"), java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss XXX"))
                .toInstant().isBefore(java.time.Instant.now())
        }.getOrDefault(false)
    } == true
    val retry = response.header("Retry-After") != null || response.header("X-RateLimit-Remaining") == "0"
    val secondary = response.code == 403 && runCatching {
        json.parseToJsonElement(response.peekBody(8192).string()).jsonObject.str("message")
            .contains("rate limit", ignoreCase = true)
    }.getOrDefault(false)
    return when {
        response.code == 401 && expired -> GitHubProblem.EXPIRED
        response.code == 401 -> GitHubProblem.CREDENTIAL
        response.code == 429 || response.code == 403 && (retry || secondary) -> GitHubProblem.RATE_LIMIT
        response.code == 403 -> GitHubProblem.PERMISSION
        response.code == 404 -> GitHubProblem.NOT_FOUND
        else -> GitHubProblem.SERVICE
    }
}

internal fun checkGitHub(response: Response) {
    if (!response.isSuccessful) throw GitHubFailure(response.code, gitHubProblem(response))
}
