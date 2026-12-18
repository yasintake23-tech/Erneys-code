package com.erneys.code

import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.serialization.json.*
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.dircache.DirCacheIterator
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.filter.PathFilter
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.coroutines.CoroutineContext

class GitHub(private val http: OkHttpClient = safeHttp(), private val api: HttpUrl = "https://api.github.com/".toHttpUrl()) {
    private fun target(path: String) = api.newBuilder().addPathSegments(path.trimStart('/'))
    private fun request(url: HttpUrl, token: String, method: String, body: JsonObject?): Request =
        Request.Builder().url(url).header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28").apply {
                if (token.isNotBlank()) header("Authorization", "Bearer ${normalizeGitHubToken(token)}")
                method(method, body?.toString()?.toRequestBody(media) ?: if (method == "POST") "{}".toRequestBody(media) else null)
            }.build()

    fun get(path: String, token: String, page: Int? = null, query: Map<String, String> = emptyMap()): JsonElement {
        val url = target(path)
        if (page != null) url.addQueryParameter("page", page.toString()).addQueryParameter("per_page", "30")
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        return http.newCall(request(url.build(), token, "GET", null)).execute().use {
            checkGitHub(it)
            json.parseToJsonElement(it.body!!.string())
        }
    }

    fun account(token: String): GitHubAccount {
        val request = request(target("user").build(), normalizeGitHubToken(token), "GET", null)
        return http.newCall(request).execute().use { response ->
            checkGitHub(response)
            val account = json.parseToJsonElement(response.body!!.string()).jsonObject
            val login = account.str("login")
            check(login.isNotBlank()) { "GitHub account could not be identified" }
            GitHubAccount(login, account.str("avatar_url"), response.header("GitHub-Authentication-Token-Expiration").orEmpty())
        }
    }

    fun branchInfo(repoName: String, branch: String, token: String): JsonObject {
        val url = target("repos/${repo(repoName)}/branches").addPathSegment(branch).build()
        return http.newCall(request(url, token, "GET", null)).execute().use {
            checkGitHub(it)
            json.parseToJsonElement(it.body!!.string()).jsonObject
        }
    }

    fun post(path: String, token: String, body: JsonObject = buildJsonObject {}): JsonElement? =
        http.newCall(request(target(path).build(), token, "POST", body)).execute().use {
            checkGitHub(it)
            it.body?.string()?.takeIf(String::isNotBlank)?.let(json::parseToJsonElement)
        }

    fun repo(value: String): String {
        val name = value.trim().removePrefix("https://github.com/").removeSuffix(".git").trimEnd('/')
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}")) &&
            name.substringAfter('/') !in setOf(".", "..")) { "Use a GitHub owner/repository name" }
        return name
    }

    fun archive(path: String, token: String): Response {
        val first = http.newCall(request(target(path).build(), token, "GET", null)).execute()
        val url = first.use {
            if (it.code >= 400) checkGitHub(it)
            require(it.code in setOf(301, 302, 303, 307, 308)) { "GitHub download unavailable (HTTP ${it.code})" }
            it.header("Location")?.toHttpUrl() ?: error("GitHub returned no download location")
        }
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            (url.host == "codeload.github.com" || url.host.endsWith(".githubusercontent.com") ||
                url.host.endsWith(".blob.core.windows.net") || url.host.endsWith(".actions.githubusercontent.com"))) {
            "Unexpected GitHub download host"
        }
        return http.newCall(Request.Builder().url(url).build()).execute().also {
            if (!it.isSuccessful) it.use(::checkGitHub)
        }
    }

    fun jobLog(repo: String, job: Long, token: String): String = archive("repos/${repo(repo)}/actions/jobs/$job/logs", token)
        .use { it.body!!.source().let { source -> source.request(96_000); source.buffer.readUtf8(minOf(source.buffer.size, 96_000)) } }

    fun extractApk(repo: String, artifact: Long, token: String, dir: File): File {
        dir.mkdirs()
        val target = File.createTempFile("erneys-artifact-", ".apk", dir)
        try {
            archive("repos/${repo(repo)}/actions/artifacts/$artifact/zip", token).use { response ->
                ZipInputStream(response.body!!.byteStream()).use { zip ->
                    repeat(500) {
                        val item = zip.nextEntry ?: error("The artifact has no APK")
                        if (!item.isDirectory && item.name.endsWith(".apk", true)) {
                            target.outputStream().use { output ->
                                val buffer = ByteArray(32768)
                                var total = 0L
                                while (true) {
                                    val n = zip.read(buffer)
                                    if (n == -1) break
                                    total += n
                                    check(total <= 512L * 1024 * 1024) { "APK exceeds 512 MB" }
                                    output.write(buffer, 0, n)
                                }
                            }
                            check(target.length() > 0) { "Empty APK" }
                            return target
                        }
                        require(item.size in 0..4_000_000) { "Unexpected archive entry size" }
                    }
                    error("Too many artifact entries")
                }
            }
        } catch (failure: Exception) {
            target.delete()
            throw failure
        }
    }
}

internal enum class CloneProblem { AUTH, NOT_FOUND, SHALLOW, NETWORK, TLS, OTHER }
internal class CloneFailure(val problem: CloneProblem) : java.io.IOException("Git clone failed: ${problem.name}")
internal fun cloneProblem(error: Throwable): CloneProblem {
    val details = generateSequence(error) { it.cause }.take(8).map { it.message.orEmpty().lowercase() }.joinToString(" ")
    return when {
        "certificate" in details || "sslhandshake" in details || "pkix" in details || "trust anchor" in details -> CloneProblem.TLS
        "401" in details || "403" in details || "not authorized" in details || "authentication" in details || "permission denied" in details -> CloneProblem.AUTH
        "404" in details || "not found" in details || "does not exist" in details || "not advertised" in details -> CloneProblem.NOT_FOUND
        "shallow" in details || "unshallow" in details || "deepen" in details -> CloneProblem.SHALLOW
        listOf("timed out", "timeout", "connection reset", "broken pipe", "unexpected end", "early eof", "unable to resolve", "connection refused", "503", "502", "429").any { it in details } -> CloneProblem.NETWORK
        else -> CloneProblem.OTHER
    }
}

internal class GitDeliveryBlocked(message: String) : IllegalStateException(message)

class LocalGit(private val root: File, private val controlledRemote: File? = null) {
    private fun open() = Git.open(root)
    fun currentBranch(): String = open().use { it.repository.branch.orEmpty() }
    fun head(): String = open().use { it.repository.resolve("HEAD")?.name().orEmpty() }
    fun origin(): String = open().use { it.repository.config.getString("remote", "origin", "url").orEmpty() }
    internal fun indexFingerprint(): String = open().use { git ->
        val cache = git.repository.readDirCache()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        for (i in 0 until cache.entryCount) {
            val entry = cache.getEntry(i)
            digest.update("${entry.pathString}\u0000${entry.objectId.name()}\u0000${entry.rawMode}\u0000${entry.stage}\n".toByteArray(Charsets.UTF_8))
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun isAncestor(ancestor: String, descendant: String): Boolean = open().use { git ->
        RevWalk(git.repository).use { walk ->
            val a = git.repository.resolve(ancestor) ?: return@use false
            val b = git.repository.resolve(descendant) ?: return@use false
            walk.isMergedInto(walk.parseCommit(a), walk.parseCommit(b))
        }
    }
    fun dirtyPaths(): Set<String> = open().use {
        val status = it.status().call()
        status.untracked + status.modified + status.missing + status.changed + status.added + status.removed + status.conflicting
    }
    fun stagedPaths(): Set<String> = open().use {
        val status = it.status().call()
        check(status.conflicting.isEmpty()) { "Resolve conflicts before committing" }
        status.changed + status.added + status.removed
    }
    fun branches() = open().use { git -> git.branchList().call().map { it.name.removePrefix("refs/heads/") } }
    fun trackingBranches(): List<String> = open().use { git ->
        git.branchList().setListMode(org.eclipse.jgit.api.ListBranchCommand.ListMode.REMOTE).call()
            .map { it.name.removePrefix("refs/remotes/") }.filter { it != "origin/HEAD" }.sorted()
    }
    /** Targeted fetch updates only origin tracking refs; never the current working tree. */
    internal fun fetchBranch(token: String, branch: String, ctx: CoroutineContext, deepen: Boolean = false): String = open().use { git ->
        require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$branch"))
        remote(git)
        ctx.ensureActive()
        val command = git.fetch().setRemote("origin")
            .setRefSpecs(org.eclipse.jgit.transport.RefSpec("+refs/heads/$branch:refs/remotes/origin/$branch"))
            .setTimeout(30).setProgressMonitor(monitor(ctx))
        if (token.isNotBlank()) command.setCredentialsProvider(credentials(token))
        // A fixed depth can leave the relevant common ancestor outside both histories.
        // Explicit deepening is used only after ancestry is inconclusive, with the existing cancellation monitor.
        if (deepen && File(git.repository.directory, "shallow").isFile && controlledRemote == null)
            command.setUnshallow(true)
        command.call()
        ctx.ensureActive()
        git.repository.resolve("refs/remotes/origin/$branch")?.name().orEmpty()
    }
    internal fun remoteRelation(local: String, remote: String): String = when {
        local.isBlank() || remote.isBlank() -> "unknown"
        local == remote -> "equal"
        runCatching { isAncestor(remote, local) }.getOrDefault(false) -> "ahead"
        runCatching { isAncestor(local, remote) }.getOrDefault(false) -> "behind"
        else -> open().use { git ->
            if (File(git.repository.directory, "shallow").isFile) "diverged_or_shallow"
            else if (git.repository.resolve(local) == null || git.repository.resolve(remote) == null) "unknown"
            else org.eclipse.jgit.revwalk.RevWalk(git.repository).use { walk ->
                runCatching {
                    walk.revFilter = org.eclipse.jgit.revwalk.filter.RevFilter.MERGE_BASE
                    walk.markStart(walk.parseCommit(org.eclipse.jgit.lib.ObjectId.fromString(local)))
                    walk.markStart(walk.parseCommit(org.eclipse.jgit.lib.ObjectId.fromString(remote)))
                    if (walk.next() == null) "unrelated_history" else "diverged"
                }.getOrDefault("unknown")
            }
        }
    }
    internal fun fastForwardTo(expectedLocal: String, remote: String, ctx: CoroutineContext): String = open().use { git ->
        ctx.ensureActive()
        check(git.status().call().isClean && head() == expectedLocal && isAncestor(expectedLocal, remote)) {
            "Fast-forward refused: local changes or unrelated commits"
        }
        val result = git.merge().include(org.eclipse.jgit.lib.ObjectId.fromString(remote))
            .setFastForward(org.eclipse.jgit.api.MergeCommand.FastForwardMode.FF_ONLY).call()
        check(result.mergeStatus.isSuccessful && head() == remote) { "Fast-forward failed: ${result.mergeStatus}" }
        remote
    }
    /** Only a clean tree and an in-core, conflict-free merge may be automatically combined.
     * No reset, stash, rebase or force-push. Both commit histories remain reachable. */
    internal fun mergeTaskCommit(local: String, remote: String, base: String, name: String, email: String,
                                 ctx: CoroutineContext): String = open().use { git ->
        ctx.ensureActive()
        if (head() != local || !git.status().call().isClean || base.isBlank() ||
            !runCatching { isAncestor(base, local) && isAncestor(base, remote) }.getOrDefault(false))
            throw GitDeliveryBlocked("Local commit $local retained. Remote $remote diverged or shallow history is insufficient; review before merge.")
        val a = org.eclipse.jgit.lib.ObjectId.fromString(local)
        val b = org.eclipse.jgit.lib.ObjectId.fromString(remote)
        val preview = org.eclipse.jgit.merge.MergeStrategy.RECURSIVE.newMerger(git.repository, true)
        if (!preview.merge(a, b)) throw GitDeliveryBlocked("Local commit $local retained; remote $remote has merge conflicts. No push attempted.")
        ctx.ensureActive()
        check(head() == local && git.status().call().isClean) { "Working tree changed during merge preflight" }
        val actual = git.merge().include(b)
            .setFastForward(org.eclipse.jgit.api.MergeCommand.FastForwardMode.NO_FF)
            .setCommit(false).call()
        check(actual.mergeStatus.name == "MERGED_NOT_COMMITTED") {
            "Merge needs review: ${actual.mergeStatus}; local history retained, no push attempted"
        }
        ctx.ensureActive()
        val merged = git.commit().setMessage("Merge latest authorized remote branch before task delivery")
            .setAuthor(name, email).setCommitter(name, email).call().name
        check(isAncestor(local, merged) && isAncestor(remote, merged) && git.status().call().isClean) {
            "Merged commit requires review; no push attempted"
        }
        merged
    }
    internal fun synchronizeCleanBranch(token: String, branch: String, ctx: CoroutineContext): String {
        check(currentBranch() == branch) { "Selected branch changed" }
        val local = head()
        val remote = remoteHead(token, branch, ctx)
        if (local == remote && local.isNotBlank()) return "equal · $local"
        if (remote.isBlank()) return "remote branch unavailable; local files retained"
        var fetched = fetchBranch(token, branch, ctx)
        var relation = remoteRelation(local, fetched)
        if (relation == "diverged_or_shallow") {
            fetched = fetchBranch(token, branch, ctx, deepen = true)
            relation = remoteRelation(local, fetched)
        }
        return if (relation == "behind" && dirtyPaths().isEmpty()) {
            fastForwardTo(local, fetched, ctx)
            "fast_forwarded · $local → $fetched"
        } else "$relation · local=$local · remote=$fetched · worktree retained"
    }
    fun status() = open().use { git ->
        val status = git.status().call()
        listOf("Untracked" to status.untracked, "Modified" to status.modified, "Staged" to status.added + status.changed,
            "Missing" to status.missing, "Removed" to status.removed, "Conflicts" to status.conflicting)
            .flatMap { (kind, paths) -> paths.sorted().map { "$kind  $it" } }.take(500)
    }
    fun log() = open().use { git -> git.log().setMaxCount(50).call().map { "${it.name.take(8)}  ${it.shortMessage}" } }
    fun diff(path: String, staged: Boolean): String = open().use { git ->
        val output = BoundedDiff()
        DiffFormatter(output).use { formatter ->
            val repository = git.repository
            formatter.setRepository(repository)
            formatter.setBinaryFileThreshold(200_000)
            if (path.isNotBlank()) formatter.pathFilter = PathFilter.create(path)
            val index = DirCacheIterator(repository.readDirCache())
            val entries = if (staged) {
                val head = repository.resolve("HEAD")
                val before = if (head == null) EmptyTreeIterator() else {
                    RevWalk(repository).use { walk ->
                        repository.newObjectReader().use { reader ->
                            CanonicalTreeParser().apply { reset(reader, walk.parseCommit(head).tree) }
                        }
                    }
                }
                formatter.scan(before, index)
            } else {
                formatter.scan(index, FileTreeIterator(repository))
            }
            entries.asSequence().take(100).takeWhile { output.size() < 160_000 }.forEach(formatter::format)
        }
        output.toString(Charsets.UTF_8.name())
    }
    fun stage(path: String) = stagePaths(listOf(path))
    fun stagePaths(paths: List<String>) = open().use { git ->
        require(paths.isNotEmpty() && paths.none { it.isBlank() || it == "." })
        val update = git.add().setUpdate(true)
        paths.forEach { update.addFilepattern(it) }
        update.call()
        val add = git.add()
        paths.forEach { add.addFilepattern(it) }
        add.call()
    }
    fun unstage(path: String) = open().use { it.reset().addPath(path).call() }
    fun branch(name: String, create: Boolean) = open().use {
        require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$name")) { "Invalid branch name" }
        it.checkout().setCreateBranch(create).setName(name).call()
    }
    fun checkoutExisting(name: String, token: String, context: CoroutineContext) = open().use { git ->
        require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$name")) { "Invalid branch name" }
        check(git.status().call().isClean) { "Save or commit local changes before switching branches" }
        context.ensureActive()
        if (git.repository.exactRef("refs/heads/$name") != null) {
            git.checkout().setName(name).call()
        } else {
            remote(git)
            git.fetch().setRemote("origin").setCredentialsProvider(credentials(token))
                .setRefSpecs(org.eclipse.jgit.transport.RefSpec("refs/heads/$name:refs/remotes/origin/$name"))
                .setProgressMonitor(monitor(context)).call()
            context.ensureActive()
            check(git.repository.exactRef("refs/remotes/origin/$name") != null) { "Remote branch not found" }
            git.checkout().setCreateBranch(true).setName(name).setStartPoint("refs/remotes/origin/$name")
                .setUpstreamMode(org.eclipse.jgit.api.CreateBranchCommand.SetupUpstreamMode.TRACK).call()
        }
        check(git.repository.branch == name)
    }
    fun commit(message: String, name: String, email: String): String = open().use {
        require(message.isNotBlank() && name.isNotBlank() && '@' in email)
        check(it.status().call().conflicting.isEmpty()) { "Resolve conflicts before committing" }
        it.commit().setMessage(message).setAuthor(name, email).setCommitter(name, email).call().name
    }
    private fun credentials(token: String) = UsernamePasswordCredentialsProvider("x-access-token", token)
    private fun remote(git: Git) {
        val origin = git.repository.config.getString("remote", "origin", "url").orEmpty()
        if (controlledRemote != null && origin == controlledRemote.canonicalFile.toURI().toString()) return
        require(origin == "https://github.com/${GitHub().repo(origin)}.git") { "Only HTTPS GitHub remotes are supported" }
    }
    fun fetch(token: String, ctx: CoroutineContext): String = fetchBranch(token, currentBranch(), ctx)
    fun pull(token: String, ctx: CoroutineContext): String {
        check(dirtyPaths().isEmpty()) { "Pull requires a clean tree; local edits retained" }
        val result = synchronizeCleanBranch(token, currentBranch(), ctx)
        check(result.startsWith("equal") || result.startsWith("fast_forwarded") || result.startsWith("ahead")) {
            "Cannot fast-forward: $result. No files discarded."
        }
        return result
    }
    fun remoteHead(token: String, branch: String, ctx: CoroutineContext): String = open().use { git ->
        remote(git)
        Git.lsRemoteRepository().setRemote(origin()).setHeads(true).setCredentialsProvider(credentials(token))
            .setTimeout(20).call().firstOrNull { it.name == "refs/heads/$branch" }?.objectId?.name().orEmpty()
            .also { ctx.ensureActive() }
    }
    fun push(token: String, ctx: CoroutineContext, expectedRemote: String? = null): String = open().use { git ->
        remote(git)
        val branch = git.repository.fullBranch
        require(branch.startsWith("refs/heads/")) { "Checkout a local branch first" }
        val refSpec = org.eclipse.jgit.transport.RefSpec("$branch:$branch")
        val command = git.push().setRemote("origin").setRefSpecs(refSpec)
            .setCredentialsProvider(credentials(token)).setProgressMonitor(monitor(ctx))
        if (expectedRemote != null) {
            val remoteHead = remoteHead(token, branch.removePrefix("refs/heads/"), ctx)
            check(remoteHead == expectedRemote) { "Remote branch changed; synchronize before pushing" }
            // The push remains non-forced. A racing update also fails the remote lease.
            command.setRefLeaseSpecs(org.eclipse.jgit.transport.RefLeaseSpec(branch, expectedRemote.ifEmpty { org.eclipse.jgit.lib.ObjectId.zeroId().name() }))
        }
        val updates = command.call().flatMap { it.remoteUpdates }
        check(updates.isNotEmpty() && updates.all { it.status.name in setOf("OK", "UP_TO_DATE") }) {
            "Push rejected: ${updates.joinToString { it.status.name }}"
        }
        updates.joinToString { "${it.remoteName} ${it.status}" }
    }

    companion object {
        fun clone(repo: String, target: File, token: String, ctx: CoroutineContext, branch: String? = null,
                  onProgress: (String) -> Unit = {}, publicRepository: Boolean = false) {
            val name = GitHub().repo(repo)
            require(!target.exists()) { "Clone target already exists" }
            val ref = branch?.takeIf(String::isNotBlank)?.let { "refs/heads/$it" }
            require(ref == null || org.eclipse.jgit.lib.Repository.isValidRefName(ref)) { "Invalid branch name" }
            val normalized = if (token.isBlank()) "" else normalizeGitHubToken(token)
            var auth = if (publicRepository) "" else normalized
            var depth = 1
            repeat(3) { attempt ->
                ctx.ensureActive()
                try {
                    val cmd = Git.cloneRepository().setURI("https://github.com/$name.git").setDirectory(target)
                        .setNoTags().setCloneAllBranches(false).setDepth(depth).setTimeout(60)
                        .setProgressMonitor(monitor(ctx, onProgress))
                    if (ref != null) cmd.setBranch(ref).setBranchesToClone(listOf(ref))
                    if (auth.isNotBlank()) cmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", auth))
                    cmd.call().use { git ->
                        check(git.repository.resolve("HEAD") != null) { "Repository has no checked-out commit" }
                        check(ref == null || git.repository.fullBranch == ref) { "Selected branch was not checked out" }
                    }
                    ctx.ensureActive()
                    return
                } catch (failure: Exception) {
                    if (failure is java.util.concurrent.CancellationException) throw failure
                    ctx.ensureActive()
                    val problem = cloneProblem(failure)
                    check(!target.exists() || target.deleteRecursively()) { "Cannot clean the incomplete clone" }
                    if (attempt == 2) throw CloneFailure(problem)
                    when {
                        publicRepository && auth.isBlank() && normalized.isNotBlank() &&
                            problem in setOf(CloneProblem.AUTH, CloneProblem.NOT_FOUND, CloneProblem.NETWORK, CloneProblem.OTHER) -> auth = normalized
                        problem == CloneProblem.SHALLOW && depth == 1 -> depth = 10
                        problem in setOf(CloneProblem.NETWORK, CloneProblem.OTHER) && attempt == 0 -> Unit
                        else -> throw CloneFailure(problem)
                    }
                    onProgress("Retry ${attempt + 2}/3")
                    repeat(4) { ctx.ensureActive(); Thread.sleep(250) }
                }
            }
        }
    }
}

private class BoundedDiff : ByteArrayOutputStream() {
    override fun write(b: Int) { if (size() < 160_000) super.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { super.write(b, off, minOf(len, 160_000 - size())) }
}
private fun monitor(ctx: CoroutineContext, onProgress: (String) -> Unit = {}) = object : ProgressMonitor {
    private var task = ""
    private var total = 0
    private var count = 0
    private var last = 0L
    override fun start(totalTasks: Int) = Unit
    override fun beginTask(title: String, totalWork: Int) {
        task = title
        total = totalWork
        count = 0
        onProgress(title)
    }
    override fun update(completed: Int) {
        ctx.ensureActive()
        count += completed
        val now = System.currentTimeMillis()
        if (now - last > 400) {
            last = now
            onProgress(if (total > 0) "$task · $count/$total" else "$task · $count")
        }
    }
    override fun endTask() = Unit
    override fun isCancelled() = runCatching { ctx.ensureActive() }.isFailure
    override fun showDuration(enabled: Boolean) = Unit
}
