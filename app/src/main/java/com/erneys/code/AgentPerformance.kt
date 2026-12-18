package com.erneys.code

import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

/** Bounds are byte budgets, not provider-reported token measurements. */
data class SourceReadBudget(val defaultBytes: Int, val maxBytes: Int, val batchBytes: Int, val listing: Int) {
    fun perFile(count: Int): Int = minOf(maxBytes, batchBytes / count.coerceIn(1, 8))
    // Limit serialized listing rows separately from full source read pages.
    val listingBytes: Int get() = (batchBytes / 2).coerceIn(2048, 65_536)
    companion object {
        fun forContext(context: Int, output: Int): SourceReadBudget {
            val room = (context - output).coerceAtLeast(512)
            // Reserve system instructions, tools and prior evidence; maximize useful source
            // rather than imposing a fixed tiny per-file page. Bytes are heuristic, not tokens.
            val usable = (room - maxOf(2048, room / 3)).coerceAtLeast(512)
            val batch = (usable.toLong() * 2).coerceIn(2048L, 512_000L).toInt()
            return SourceReadBudget(batch, batch, batch, (room / 400).coerceIn(16, 100))
        }
    }
}

/** Bounded independent reads; the calling broker holds its exclusive task lock until
 * all results are collected. Workers must not mutate broker maps or Git. */
private val sourceReadPool = Executors.newFixedThreadPool(4) { work ->
    Thread(work, "erneys-source-reader").apply { isDaemon = true }
}

internal fun <T, R> parallelReadPages(items: List<T>, context: CoroutineContext, read: (T) -> R): List<R> {
    context.ensureActive()
    if (items.size <= 1) return items.map(read)
    val futures = items.map { item -> sourceReadPool.submit(Callable {
        context.ensureActive()
        read(item).also { context.ensureActive() }
    }) }
    try {
        return futures.map { future ->
            while (true) {
                context.ensureActive()
                try {
                    val value = future.get(100, java.util.concurrent.TimeUnit.MILLISECONDS)
                    return@map value
                } catch (_: java.util.concurrent.TimeoutException) {
                    // Poll only for cancellation; no successful operation is delayed.
                } catch (failure: ExecutionException) { throw (failure.cause ?: failure) }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    } finally {
        futures.forEach { if (!it.isDone) it.cancel(true) }
    }
}

@Serializable
data class AgentTiming(val modelMillis: Long = 0, val toolMillis: Long = 0,
                       val retryMillis: Long = 0, val otherMillis: Long = 0)

internal enum class AgentPhase { OTHER, MODEL, TOOL, RETRY }

/** Monotonic non-overlapping wall intervals, not a claim about remote server CPU time. */
internal class AgentPhaseTimer(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var phase = AgentPhase.OTHER
    private var since = now()
    private val totals = LongArray(AgentPhase.entries.size)
    @Synchronized fun move(next: AgentPhase) {
        val instant = now()
        totals[phase.ordinal] += (instant - since).coerceAtLeast(0)
        since = instant
        phase = next
    }
    @Synchronized fun snapshot(): AgentTiming {
        val copy = totals.copyOf()
        copy[phase.ordinal] += (now() - since).coerceAtLeast(0)
        return AgentTiming(copy[AgentPhase.MODEL.ordinal], copy[AgentPhase.TOOL.ordinal],
            copy[AgentPhase.RETRY.ordinal], copy[AgentPhase.OTHER.ordinal])
    }
}

/** A small path-only map inspired by budgeted repo maps; no source bodies or extra API calls. */
internal fun rankedRepositoryPaths(paths: Sequence<String>, goal: String, maxChars: Int): List<String> {
    val terms = Regex("[\\p{L}\\p{N}_]{4,}").findAll(goal.lowercase(java.util.Locale.ROOT))
        .map { it.value }.distinct().take(24).toList()
    val manifests = setOf("readme.md", "agents.md", "package.json", "index.html", "build.gradle.kts",
        "cargo.toml", "pyproject.toml", "androidmanifest.xml", "projectsettings.asset")
    val entries = paths.filter { it.length <= 512 && allowedPath(it, false) && it.none(Char::isISOControl) }
        .distinct().take(4000).map { path ->
            val lower = path.lowercase(java.util.Locale.ROOT)
            val rank = terms.count { lower.contains(it) } * 10 + if (lower.substringAfterLast('/') in manifests) 5 else 0
            path to rank
        }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.count { c -> c == '/' } }.thenBy { it.first })
        .take(60).toList()
    var remaining = maxChars.coerceIn(0, 6000)
    return entries.mapNotNull { (path, _) ->
        if (path.length + 4 > remaining) null else { remaining -= path.length + 4; path }
    }
}


/** Narrow local intent recognition. It must not turn questions, negated requests,
 * review requests or ambiguous follow-ups into write authorization. */
internal fun standaloneDemoRequest(prompt: String): Boolean {
    val text = prompt.trim().lowercase(java.util.Locale.forLanguageTag("tr"))
    if (text.length !in 8..4000 || text.contains('?')) return false
    if (Regex("""\b(nasıl|neden|sence|örnek ver|how|why|could|can you explain|plan|incele|analiz|review|explain|yapma|oluşturma|kodlama|dont|don't|do not|sil|delete|mevcut|existing|devam|continue)\b""").containsMatchIn(text)) return false
    val kind = Regex("""\b(demo\p{L}*|prototip\p{L}*|prototype\p{L}*|mockup\p{L}*)\b""").containsMatchIn(text)
    val action = Regex("""\b(yap|yapmanı|yapabilir misin|oluştur|hazırla|kodla|build|create|implement|make)\b""").containsMatchIn(text)
    return kind && action
}

/** Empty means no user files, hidden files or directories; inaccessible listing fails closed.
 * An initialized Git directory is allowed only when its index/worktree has no changes.
 * Do not traverse an existing project just to decide whether it is empty. */
internal fun freshDemoWorkspace(root: java.io.File): Boolean {
    if (!root.isDirectory || java.nio.file.Files.isSymbolicLink(root.toPath())) return false
    val children = root.listFiles() ?: return false
    if (children.isEmpty()) return true
    if (children.size != 1 || children[0].name != ".git" ||
        java.nio.file.Files.isSymbolicLink(children[0].toPath())) return false
    return runCatching { LocalGit(root).dirtyPaths().isEmpty() }.getOrDefault(false)
}

internal fun fastDemoEligible(prompt: String, root: java.io.File, mode: AgentMode,
                             continuing: Boolean, attachmentCount: Int, hasPriorUser: Boolean): Boolean =
    mode == AgentMode.AGENT && !continuing && attachmentCount == 0 && !hasPriorUser &&
        standaloneDemoRequest(prompt) && freshDemoWorkspace(root)

internal fun fastDemoInstructions(policy: WorkspacePolicy, delivery: Boolean): String = buildString {
    append("FAST START: The Android host checked that this is a fresh empty workspace. ")
    append("Create the requested working demo directly; no preliminary plan, permission probe, directory listing or source read is needed for new files. ")
    append("Use the simplest architecture satisfying the actual request. For a self-contained static web demo, prefer one complete index.html with embedded CSS and JavaScript when suitable; do not force this on other platforms or requested architectures. ")
    append("Use one create_file call per long file or one small structured edit_files_batch for independent short new files. Do not create placeholder files just to read and rewrite them. If a call is rejected, correct the exact argument or use a simpler supported call. ")
    append("The ordinary broker still checks paths, collisions, credentials, permissions and checkpoints. Never overwrite existing files without inspecting them. ")
    if (policy.mode == DevelopmentPolicy.MANUAL) append("Manual mode queues proposals; state this accurately. ")
    else append("Successful create receipts confirm the writes; do not re-read unchanged files solely to prove that they exist. ")
    append("Perform necessary validation using available tools; distinguish source inspection from actual executed tests. Do not repeatedly poll or claim unrun browser tests. ")
    if (delivery) append("The user requests Git delivery; use git_deliver only if the actual scoped permissions allow it and verify the receipt. ")
    else append("Do not commit, push or start CI unless requested or genuinely required. ")
    append("Finish with a brief factual summary and verification limitations after implementation. Do not skip requested features to save tokens.")
}


/** Reserve most of the request window for instructions, conversation, tools and generation.
 * Budget measured against the actual serialized snapshot, using the app's conservative estimator. */
internal fun startupContextBudget(context: Int, output: Int, existingPromptTokens: Long): Long =
    minOf(1800L, ((context - output).toLong() - existingPromptTokens - 3500L).coerceAtLeast(0L) / 2,
        (context - output).coerceAtLeast(0).toLong() / 3)

/** Dirty files first, then task matches and common project entry points. On small projects
 * consider all ordinary source files; on large projects never preload unrelated bodies. */
internal fun startupSourcePaths(paths: List<String>, dirty: Set<String>, goal: String, small: Boolean): List<String> {
    val terms = Regex("[\\p{L}\\p{N}_]{4,}").findAll(goal.lowercase(java.util.Locale.ROOT))
        .map { it.value }.distinct().take(24).toList()
    val entry = setOf("agents.md", "readme.md", "package.json", "index.html", "style.css", "app.js",
        "main.js", "build.gradle.kts", "cargo.toml", "pyproject.toml", "androidmanifest.xml")
    val extensions = setOf("html", "css", "js", "mjs", "cjs", "ts", "tsx", "jsx", "json", "md", "kt", "kts",
        "java", "cs", "rs", "py", "toml", "xml", "yaml", "yml", "go", "c", "cpp", "h", "vue", "svelte")
    return paths.asSequence().filter { path ->
        allowedPath(path, false) && allowedPath(path, true) &&
            path.split('/').none { it.startsWith('.') } && path.substringAfterLast('.').lowercase() in extensions &&
            !path.substringAfterLast('/').lowercase().let { it.endsWith(".lock") || it in setOf("package-lock.json", "credentials.json", "secrets.json") }
    }.map { path ->
        val lower = path.lowercase(java.util.Locale.ROOT)
        val score = (if (path in dirty) 100 else 0) + terms.count { lower.contains(it) } * 10 +
            (if (lower.substringAfterLast('/') in entry) 5 else 0)
        path to score
    }.filter { small || it.second >= 10 || it.first.substringAfterLast('/').equals("AGENTS.md", true) }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.first.substringAfterLast('/').equals("AGENTS.md", true) }
            .thenByDescending { it.second }.thenBy { it.first.count { c -> c == '/' } }.thenBy { it.first })
        .take(if (small) 12 else 2).map { it.first }.toList()
}
