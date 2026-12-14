package com.erneys.code

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class ProviderProfile(
    val id: String = id(),
    val name: String = "Amazon Bedrock",
    val settings: ProviderSettings = ProviderSettings(),
    val favorite: Boolean = false,
    val agentVerified: Boolean = false
)

@Serializable
data class ProfileSecret(val key: String = "", val headers: Map<String, String> = emptyMap())

internal fun ProviderProfile.destination(): String {
    val identity = "${settings.provider}|${settings.base()}"
    return java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(24)
}

fun validateHeaders(headers: Map<String, String>) {
    val reserved = setOf("authorization", "host", "connection", "cookie", "content-length", "content-type",
        "transfer-encoding", "x-api-key", "x-goog-api-key", "anthropic-version", "proxy-authorization",
        "upgrade", "te", "trailer", "expect", "accept", "accept-encoding")
    require(headers.size <= 30 && headers.keys.distinctBy { it.lowercase() }.size == headers.size)
    headers.forEach { (name, value) ->
        require(name.matches(Regex("[A-Za-z0-9_.-]{1,80}")) && name.lowercase() !in reserved &&
            value.length <= 4000 && value.all { it in ' '..'~' }) { "Invalid or reserved custom HTTP header" }
    }
}

class Profiles(private val prefs: Preferences, private val vault: Vault) {
    private val mutex = Mutex()
    suspend fun list(): List<ProviderProfile> = prefs.get("profiles").ifBlank { "[]" }.let(json::decodeFromString)
    fun secret(profile: ProviderProfile): ProfileSecret =
        vault.get("provider-${profile.id}").ifBlank { "{}" }.let(json::decodeFromString)

    suspend fun save(profile: ProviderProfile, key: String?, headers: Map<String, String>?) = mutex.withLock {
        require(profile.name.isNotBlank() && profile.name.length <= 100)
        profile.settings.validate(requireModel = false)
        val list = list()
        val previous = list.firstOrNull { it.id == profile.id }
        val sameDestination = previous?.settings?.let {
            it.provider == profile.settings.provider && it.base() == profile.settings.base()
        } == true
        val existing = if (sameDestination) secret(profile) else ProfileSecret()
        val next = ProfileSecret(key?.trim() ?: existing.key, headers ?: existing.headers)
        validateHeaders(next.headers)
        vault.put("provider-${profile.id}", json.encodeToString(next))
        prefs.save("profiles", json.encodeToString(list.filterNot { it.id == profile.id } + profile.copy(agentVerified = false)))
    }

    suspend fun markVerified(profile: ProviderProfile) = mutex.withLock {
        val profiles = list()
        require(profiles.any { it.id == profile.id && it.settings == profile.settings })
        prefs.save("profiles", json.encodeToString(profiles.map {
            if (it.id == profile.id) it.copy(agentVerified = true) else it
        }))
    }

    suspend fun delete(profile: ProviderProfile) = mutex.withLock {
        vault.remove("provider-${profile.id}")
        prefs.save("profiles", json.encodeToString(list().filterNot { it.id == profile.id }))
    }
}
