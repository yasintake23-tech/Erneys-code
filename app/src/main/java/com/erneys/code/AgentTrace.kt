package com.erneys.code

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Private, append-only task diagnostics; independent of the bounded live timeline.
 * The only export path is a deliberate user action. Never record request headers or raw hidden reasoning.
 */
internal class AgentTraceStore(private val directory: File) {
    private fun file(id: String): File? = if (id.matches(Regex("[a-f0-9-]{36}")))
        File(directory, "$id.jsonl") else null

    fun begin(redaction: (String) -> String): AgentTrace {
        directory.mkdirs()
        val id = UUID.randomUUID().toString()
        return AgentTrace(id, checkNotNull(file(id)), redaction)
    }

    fun metricsFile(id: String): File = checkNotNull(file(id)).resolveSibling("$id.network.jsonl")

    fun latest(): String? = directory.listFiles()?.filter { it.isFile && it.extension == "jsonl" && !it.name.endsWith(".network.jsonl") }
        ?.maxByOrNull { it.lastModified() }?.nameWithoutExtension

    fun export(id: String, out: OutputStream): Boolean {
        val source = file(id)?.takeIf(File::isFile) ?: return false
        // The export is a point-in-time snapshot even if an active run appends more events.
        var remaining = source.length()
        source.inputStream().use { input ->
            val buffer = ByteArray(32_768)
            while (remaining > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (n <= 0) break
                out.write(buffer, 0, n)
                remaining -= n
            }
        }
        if (remaining != 0L) return false
        val metrics = metricsFile(id)
        if (metrics.isFile) {
            // Native metrics contain counts and durations only; no URLs, headers or response bodies.
            // Limit the snapshot to complete lines and bounded storage.
            metrics.bufferedReader().useLines { lines ->
                lines.take(20_000).forEach { line ->
                    if (line.length <= 2048 && runCatching { json.parseToJsonElement(line) }.isSuccess)
                        out.write((line + "\n").toByteArray(Charsets.UTF_8))
                }
            }
        }
        return true
    }
}

internal class AgentTrace(val id: String, private val file: File, private val redact: (String) -> String) {
    @Volatile var incomplete = false
        private set
    private var capped = false

    internal fun safeDetail(detail: String): String = redactDiagnostic(redact(detail))

    @Synchronized fun event(kind: String, detail: String) {
        if (capped) return
        try {
            val safe = redactDiagnostic(redact(detail))
            val clipped = safe.length > 500_000
            val line = json.encodeToString(buildJsonObject {
                put("at", System.currentTimeMillis())
                put("event", kind)
                put("detail", safe.take(500_000))
                if (clipped) put("truncated", true)
            }) + "\n"
            if (clipped) incomplete = true
            val bytes = line.toByteArray(Charsets.UTF_8)
            if (file.length() + bytes.size > 64L * 1024 * 1024) {
                incomplete = true; capped = true
                FileOutputStream(file, true).use { stream ->
                    stream.write("{\"event\":\"trace_limit\",\"detail\":\"64 MiB trace limit reached; further events not archived\"}\n".toByteArray())
                    stream.fd.sync()
                }
                return
            }
            FileOutputStream(file, true).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
        } catch (_: Exception) { incomplete = true }
    }
}

/** Extra generic secret scrubbing. Private source may still be present: inspect before sharing. */
internal fun redactDiagnostic(text: String): String = text
    .replace(Regex("(?is)-----BEGIN [^-]*PRIVATE KEY-----.*?-----END [^-]*PRIVATE KEY-----"), "[redacted private key]")
    .replace(Regex("(?i)(Bearer|Basic)\\s+[A-Za-z0-9._+/=-]{12,}"), "$1 [redacted]")
    .replace(Regex("(?i)(github_pat_|gh[pousr]_|sk-(?:ant-)?|ABS)[A-Za-z0-9_+/=-]{12,}"), "[redacted]")
    .replace(Regex("(?i)([?&](?:token|api_key|key|signature|sig|access_token)=)[^&\\s]+"), "$1[redacted]")

internal fun diagnosticError(error: Throwable): String =
    generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(5)
        .joinToString(" -> ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
