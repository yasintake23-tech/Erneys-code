package com.erneys.code

import java.security.MessageDigest

/** Content-addressed page receipts. A caller must explicitly provide a receipt it already has. */
internal class ReadReceipts(private val maxEntries: Int = 128) {
    private val receipts = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > maxEntries
    }
    fun fingerprint(scope: String, text: String): String = MessageDigest.getInstance("SHA-256")
        .digest((scope + "\u0000" + text).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun unchanged(scope: String, text: String, known: String?): Pair<String, Boolean> {
        val hash = fingerprint(scope, text)
        val hit = known != null && known == hash && receipts[scope] == hash
        receipts[scope] = hash
        return hash to hit
    }
}

internal fun skipGeneratedDirectory(name: String): Boolean =
    name.lowercase(java.util.Locale.ROOT) in setOf(".git", ".gradle", "node_modules", "library", "temp", "obj", "build", "dist", ".idea", "__pycache__")
