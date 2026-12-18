package com.erneys.code

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

/** A missing, unreadable or still-live previous native process is not safe to replay. */
internal object RecoveryLedger {
    private fun directory(root: File) = File(root, "agent-request-ledgers").apply { mkdirs() }
    fun create(root: File): File = File.createTempFile("requests-", ".count", directory(root)).apply {
        FileOutputStream(this).use { stream -> stream.write('0'.code); stream.fd.sync() }
    }
    fun file(root: File, name: String): File? =
        if (name.matches(Regex("requests-[a-zA-Z0-9-]+[.]count"))) File(directory(root), name) else null
    fun previousProcessExited(file: File): Boolean {
        val pid = runCatching { File(file.parentFile, file.nameWithoutExtension + ".pid").readText().trim().toInt() }.getOrNull()
            ?.takeIf { it > 1 } ?: return false
        return try { Os.kill(pid, 0); false }
        catch (error: ErrnoException) { error.errno == OsConstants.ESRCH }
        catch (_: RuntimeException) { false }
    }
    fun remove(file: File) {
        file.delete()
        File(file.parentFile, file.nameWithoutExtension + ".pid").delete()
        File(file.parentFile, file.nameWithoutExtension + ".next").delete()
    }
}
internal fun recoveryPolicyHash(policy: WorkspacePolicy): String = changeFingerprint(json.encodeToString(policy))
internal fun recoverySettingsHash(settings: ProviderSettings): String = changeFingerprint(json.encodeToString(settings))
internal fun noSpendCaps(settings: ProviderSettings): Boolean =
    listOf(settings.requestLimit, settings.sessionLimit, settings.dailyLimit).all { it == null }

/** Hash current Git index and the complete bounded dirty workspace. No source is persisted. */
internal fun recoveryWorkspaceFingerprint(workspace: Workspace, project: String, context: CoroutineContext): String? {
    context.ensureActive()
    return try {
        val local = LocalGit(workspace.root(project))
        val head = local.head()
        if (head.isBlank()) return null
        val paths = local.dirtyPaths().sorted()
        if (paths.size > 128) return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun add(text: String) { digest.update(text.toByteArray(Charsets.UTF_8)); digest.update(0.toByte()) }
        val index = local.indexFingerprint()
        add(head); add(local.currentBranch()); add(local.origin()); add(index)
        var total = 0L
        for (path in paths) {
            context.ensureActive()
            if (!allowedPath(path, false)) return null
            val file = workspace.resolve(project, path)
            add(path)
            if (!file.exists()) { add("missing"); continue }
            if (!file.isFile) return null
            total += file.length()
            if (total > 16L * 1024 * 1024) return null
            val fileHash = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    context.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    fileHash.update(buffer, 0, n)
                }
            }
            digest.update(fileHash.digest())
        }
        if (local.head() != head || local.indexFingerprint() != index || local.dirtyPaths().sorted() != paths) return null
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled }
    catch (_: Exception) { null }
}
