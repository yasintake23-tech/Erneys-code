package com.erneys.code

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val MAX_EDITOR_BYTES = 1_000_000L
internal const val MAX_BROKER_FILE_BYTES = 8_000_000L

@Serializable
data class Change(val path: String, val before: String?, val after: String?)
@Serializable
data class Checkpoint(val id: String, val changes: List<Change>)

class Workspace(private val projects: File, private val privateDir: File) {
    init { projects.mkdirs(); privateDir.mkdirs() }

    fun names() = projects.listFiles().orEmpty().filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
        .map(File::getName).sorted()
    fun root(project: String): File {
        require(project.matches(Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}._ -]{0,79}"))) { "Invalid project name" }
        return File(projects, project).also { require(!Files.isSymbolicLink(it.toPath())) }
    }
    fun create(project: String) { check(root(project).mkdir()) { "Project already exists" } }
    fun resolve(project: String, relative: String): File {
        val root = root(project)
        require(root.isDirectory) { "Project does not exist" }
        if (relative.isEmpty()) return root
        require(relative.length <= 1024 && !relative.contains('\\') && !relative.contains('\u0000')) { "Invalid path" }
        var file = root
        relative.split('/').forEach { part ->
            require(part.isNotBlank() && part != "." && part != ".." && !part.equals(".git", true)) { "Path is outside the workspace or reserved" }
            file = File(file, part)
            require(!Files.isSymbolicLink(file.toPath())) { "Symbolic links are excluded" }
        }
        return file
    }
    fun children(project: String, path: String) = resolve(project, path).listFiles().orEmpty()
        .filter { !it.name.equals(".git", true) && !Files.isSymbolicLink(it.toPath()) }
        .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })

    fun read(project: String, path: String, maxBytes: Long = MAX_EDITOR_BYTES): String {
        val file = resolve(project, path)
        require(file.isFile && file.length() <= maxBytes.coerceAtMost(MAX_BROKER_FILE_BYTES)) { "Select a text file within the editable size limit" }
        val bytes = file.readBytes()
        require(bytes.none { it == 0.toByte() }) { "Binary file" }
        return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }
    @Synchronized
    fun write(project: String, path: String, expected: String?, value: String) {
        require(path.isNotEmpty())
        val file = resolve(project, path)
        val previous = if (file.exists()) read(project, path) else null
        check(previous == expected) { "File changed since it was opened. Reopen it before applying changes." }
        require(previous?.startsWith("version https://git-lfs.github.com/spec/v1") != true || previous == value) {
            "Git LFS pointer editing is disabled"
        }
        require(value.toByteArray().size <= MAX_EDITOR_BYTES) { "File exceeds 1 MB" }
        atomic(file, value)
    }
    fun mkdir(project: String, path: String) { require(path.isNotEmpty()); check(resolve(project, path).mkdirs()) }
    @Synchronized
    fun remove(project: String, path: String) {
        require(path.isNotEmpty())
        check(resolve(project, path).deleteRecursively()) { "Delete failed" }
    }
    @Synchronized
    fun move(project: String, from: String, to: String, copy: Boolean) {
        require(from.isNotEmpty() && to.isNotEmpty() && !to.startsWith("$from/"))
        val source = resolve(project, from)
        val target = resolve(project, to)
        require(source.exists() && !target.exists())
        target.parentFile?.mkdirs()
        if (copy) {
            require(source.isFile) { "Select a file to copy" }
            Files.copy(source.toPath(), target.toPath())
        } else Files.move(source.toPath(), target.toPath())
    }
    fun scan(project: String, limit: Int = 12_000, skipGenerated: Boolean = false, relativeRoot: String = ""): Sequence<File> {
        val projectRoot = root(project)
        val start = if (relativeRoot.isBlank()) projectRoot else resolve(project, relativeRoot)
        require(start.isDirectory) { "Search root must be a directory" }
        if (relativeRoot.isNotBlank() && relativeRoot.split('/').any {
                it.equals(".git", true) || skipGenerated && skipGeneratedDirectory(it)
            }) return emptySequence()
        return start.walkTopDown()
            .onEnter { (it == start || !it.name.equals(".git", true) && (!skipGenerated || !skipGeneratedDirectory(it.name))) && !Files.isSymbolicLink(it.toPath()) }
            .drop(1).filter { !Files.isSymbolicLink(it.toPath()) && !it.name.equals(".git", true) }.take(limit)
    }

    fun search(project: String, query: String, content: Boolean): List<String> {
        require(query.isNotBlank())
        val root = root(project)
        return scan(project).filter { file ->
            file.isFile && if (content) file.length() <= 120_000 &&
                runCatching { file.useLines { lines -> lines.any { it.contains(query, true) } } }.getOrDefault(false)
            else file.name.contains(query, true)
        }.take(150).map { it.relativeTo(root).invariantSeparatorsPath }.toList()
    }

    private fun metadata(project: String): File = File(privateDir, root(project).name)
    internal fun symbolIndexFile(project: String): File =
        File(metadata(project), "symbol-index-v1.sqlite").also { it.parentFile?.mkdirs() }
    fun memory(project: String) = File(metadata(project), "memory.md").takeIf(File::isFile)?.readText().orEmpty()
    fun saveMemory(project: String, value: String) = atomic(File(metadata(project), "memory.md"), value.take(40_000))
    private fun draft(project: String, path: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(metadata(project), "drafts/$hash.json")
    }
    fun saveDraft(project: String, change: Change) = atomic(draft(project, change.path), json.encodeToString(change))
    fun loadDraft(project: String, path: String): Change? = draft(project, path).takeIf(File::isFile)
        ?.let { json.decodeFromString<Change>(it.readText()) }
    fun clearDraft(project: String, path: String) { draft(project, path).delete() }

    @Synchronized
    fun apply(project: String, changes: List<Change>, maxBytes: Long = MAX_EDITOR_BYTES): Checkpoint {
        require(changes.isNotEmpty() && changes.size <= 20 && changes.map { it.path }.distinct().size == changes.size)
        val targets = changes.associateWith { change ->
            require(change.path.isNotEmpty())
            val file = resolve(project, change.path)
            val current = if (file.exists()) read(project, change.path, maxBytes) else null
            check(current == change.before) { "Changed on disk: ${change.path}" }
            require(current?.startsWith("version https://git-lfs.github.com/spec/v1") != true)
            require((change.after?.toByteArray()?.size ?: 0) <= maxBytes.coerceAtMost(MAX_BROKER_FILE_BYTES))
            file
        }
        val checkpoint = Checkpoint(id(), changes)
        atomic(File(metadata(project), "checkpoints/${checkpoint.id}.json"), json.encodeToString(checkpoint))
        val applied = mutableListOf<Change>()
        try {
            changes.forEach { change ->
                val target = targets.getValue(change)
                if (change.after == null) check(target.delete()) else atomic(target, change.after)
                applied += change
            }
        } catch (failure: Exception) {
            applied.asReversed().forEach { change ->
                runCatching {
                    val file = targets.getValue(change)
                    if (change.before == null) check(file.delete()) else atomic(file, change.before)
                }.onFailure(failure::addSuppressed)
            }
            throw failure
        }
        return checkpoint
    }

    fun auditText(project: String): String {
        val log = File(metadata(project), "agent-audit.log")
        if (!log.isFile) return ""
        return java.io.RandomAccessFile(log, "r").use {
            val start = (it.length() - 24_000L).coerceAtLeast(0L)
            it.seek(start)
            ByteArray((it.length() - start).toInt()).also(it::readFully).decodeToString()
        }
    }

    fun recoveryBytes(project: String): Long = File(metadata(project), "checkpoints").listFiles()
        .orEmpty().sumOf(File::length)

    @Synchronized
    fun audit(project: String, entry: String) {
        val log = File(metadata(project), "agent-audit.log")
        log.parentFile?.mkdirs()
        if (log.length() > 2_000_000) {
            Files.move(log.toPath(), File(log.parentFile, "agent-audit.previous.log").toPath(), REPLACE_EXISTING)
        }
        log.appendText("${System.currentTimeMillis()} $entry\n")
    }

    fun checkpoints(project: String): List<Checkpoint> = File(metadata(project), "checkpoints").listFiles()
        .orEmpty().filter { it.extension == "json" }.sortedByDescending(File::lastModified).take(50)
        .map { json.decodeFromString(it.readText()) }

    @Synchronized
    fun restore(project: String, checkpoint: Checkpoint): Checkpoint {
        val reverse = checkpoint.changes.map { change ->
            val current = resolve(project, change.path).takeIf(File::exists)?.let { read(project, change.path, MAX_BROKER_FILE_BYTES) }
            check(current == change.before || current == change.after) { "File changed after checkpoint: ${change.path}" }
            Change(change.path, current, change.before)
        }.filter { it.before != it.after }
        check(reverse.isNotEmpty()) { "Checkpoint state is already restored" }
        return apply(project, reverse, MAX_BROKER_FILE_BYTES)
    }

    fun importZip(project: String, input: InputStream) {
        create(project)
        try {
            ZipInputStream(input).use { zip ->
                var entries = 0
                var bytes = 0L
                while (true) {
                    val entry = zip.nextEntry ?: break
                    check(++entries <= 30_000) { "Too many archive entries" }
                    val file = resolve(project, entry.name.trimEnd('/'))
                    if (entry.isDirectory) file.mkdirs() else {
                        check(!file.exists()) { "Duplicate archive entry" }
                        file.parentFile?.mkdirs()
                        file.outputStream().use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count == -1) break
                                bytes += count
                                check(bytes <= 512L * 1024 * 1024) { "Archive exceeds 512 MB" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
        } catch (failure: Exception) {
            root(project).deleteRecursively()
            throw failure
        }
    }

    fun exportZip(project: String, output: OutputStream) = ZipOutputStream(output).use { zip ->
        val root = root(project)
        scan(project, Int.MAX_VALUE).forEach { file ->
            val name = file.relativeTo(root).invariantSeparatorsPath
            zip.putNextEntry(ZipEntry(if (file.isDirectory) "$name/" else name))
            if (file.isFile) file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    private fun atomic(file: File, value: String) {
        file.parentFile?.mkdirs()
        val temp = Files.createTempFile(file.parentFile!!.toPath(), ".erneys", ".tmp")
        try {
            Files.write(temp, value.toByteArray())
            if (file.canExecute()) temp.toFile().setExecutable(true)
            Files.move(temp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }
}
