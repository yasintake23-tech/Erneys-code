package com.erneys.code

import kotlinx.serialization.Serializable

enum class DevelopmentPolicy { MANUAL, TRUSTED, AUTONOMOUS }
enum class SharingScope { EACH_REQUEST, CONVERSATION, PROJECT }
enum class SharingData { CHAT, WORKSPACE, ATTACHMENTS, CI }
enum class AutoAction { ASK, INSPECT, PLAN, AGENT, REVIEW, IMPORT }
enum class WriteDecision { DENY, ONCE, ALWAYS }
data class WritePermissionRequest(val project: String, val repository: String, val branch: String,
    val policy: WorkspacePolicy, val remoteNote: String = "")

/** A saved grant may never migrate to a different branch, origin or authenticated account. */
internal fun scopedExecutionPolicy(saved: WorkspacePolicy, repository: String, branch: String, account: String): WorkspacePolicy {
    val matches = saved.repository == repository && saved.branch == branch &&
        (saved.mode != DevelopmentPolicy.AUTONOMOUS || account.isNotBlank() && saved.account == account)
    if (matches) return saved
    return saved.copy(mode = DevelopmentPolicy.MANUAL, repository = repository, branch = branch,
        account = account, allowDelete = false, allowCommit = false, allowPush = false, allowExistingChanges = false,
        allowDefaultPush = false, allowCi = false, allowWeb = false, approvedChange = null)
}

internal fun permissionQuestion(prompt: String): Boolean {
    val text = prompt.trim().lowercase(java.util.Locale.forLanguageTag("tr"))
    return Regex("""(yazma (yetki[^ ]*|izni[^ ]*)|push (yetki[^ ]*|izni[^ ]*)|write (access|permission)|push permission).*(var mı|var mi|yok mu|kontrol|neden|\?)""").containsMatchIn(text)
}

internal fun explicitPush(prompt: String): Boolean = !permissionQuestion(prompt) &&
    Regex("""\bpush(?:la|layın|layabilir|la[rm]ısın)?\b|github[’' .a-z]*\s+(?:geri\s+)?(?:gönder|yükle)|(?:repo(?:ya|ya geri)|depoya)\s+(?:geri\s+)?(?:gönder|yükle)""", RegexOption.IGNORE_CASE).containsMatchIn(prompt)

/** Only exact commands bypass inference; natural-language tasks still use the agent. */
internal fun directGitTool(prompt: String, mode: AgentMode): String? {
    val command = prompt.trim().lowercase(java.util.Locale.ROOT)
    return when (command) {
        "git status" -> "git_status"
        "git log" -> "git_log"
        "git branch" -> "git_branch"
        "git fetch", "git pull", "git push" -> if (mode in setOf(AgentMode.AUTO, AgentMode.AGENT))
            command.replace(' ', '_') else null
        else -> null
    }
}

internal fun explicitGitWrite(prompt: String): Boolean = !permissionQuestion(prompt) &&
    (explicitPush(prompt) || Regex("""\bcommit\b""", RegexOption.IGNORE_CASE).containsMatchIn(prompt))

internal fun fullScopedPolicy(saved: WorkspacePolicy): WorkspacePolicy = saved.copy(
    mode = DevelopmentPolicy.AUTONOMOUS, allowDelete = true, allowCommit = true, allowPush = true,
    allowDefaultPush = true, allowCi = true, allowExistingChanges = true
)

internal fun explicitImplementation(prompt: String): Boolean {
    val text = prompt.trim().lowercase(java.util.Locale.forLanguageTag("tr"))
    // A capability question is inspection, not authorization to mutate.
    if (Regex("""(yazma (yetki[^ ]*|izni[^ ]*)|write (access|permission)).*(var mı|var mi|yok mu|kontrol|neden|\?)""").containsMatchIn(text)) return false
    return Regex("""\b(düzelt|geliştir|uygula|uygula[myı]|ekle|oluştur|değiştir|düzenle|kodla|tamamla|başla|sil|fix|implement|update|modify|edit|create|refactor|push|commit)\b|kaldığın yerden devam|geliştirmeye devam|kod yaz|github.a gönder|depoya gönder""").containsMatchIn(text)
}

@Serializable
data class WorkspacePolicy(
    val mode: DevelopmentPolicy = DevelopmentPolicy.MANUAL,
    val repository: String = "",
    val branch: String = "",
    val allowDelete: Boolean = false,
    val allowCommit: Boolean = false,
    val allowPush: Boolean = false,
    val inferenceRequests: Int = 32,
    val minutes: Int = 30,
    val pushes: Int = 2,
    val allowCi: Boolean = false,
    val account: String = "",
    val allowDefaultPush: Boolean = false,
    val approvedChange: ApprovedChange? = null,
    val allowWeb: Boolean = false,
    val allowExistingChanges: Boolean = false
) {
    fun validate() {
        require(inferenceRequests in 1..256 && minutes in 1..120 && pushes in 1..5)
        require(mode != DevelopmentPolicy.AUTONOMOUS || repository.isNotBlank() && branch.isNotBlank()) {
            "Select an explicit repository and branch for autonomous development"
        }
        require(!allowPush || mode == DevelopmentPolicy.AUTONOMOUS && allowCommit)
        require(!allowDefaultPush || allowPush)
    }
}

@Serializable
data class ApprovedChange(val path: String, val head: String, val fingerprint: String)
data class AgentApproval(val id: String, val title: String, val scope: String, val detail: String, val before: String? = null, val after: String? = null)
@Serializable
data class AgentActivity(val id: String, val tool: String, val target: String, val started: Long,
    val status: String = "running", val elapsed: Long = 0, val summary: String = "", val detail: String = "")
data class AdoptionPreview(val project: String, val branch: String, val change: ApprovedChange, val diff: String)

internal fun changeFingerprint(text: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

@Serializable
data class SharingGrant(val destination: String, val data: SharingData, val project: String?, val conversation: String?) {
    fun allows(candidate: SharingGrant): Boolean = destination == candidate.destination && data == candidate.data &&
        project == candidate.project && (conversation == null || conversation == candidate.conversation)
}

@Serializable
data class RepoAssociation(val slug: String, val defaultBranch: String, val branch: String)

internal fun routeObvious(prompt: String, hasProject: Boolean, previousMode: AgentMode?): AutoAction? {
    val text = prompt.trim().lowercase(java.util.Locale.forLanguageTag("tr"))
    if (text.isBlank()) return AutoAction.ASK
    if (Regex("^(hi|hello|hey|selam|merhaba|naber|nasılsın)[!?. ]*$").matches(text)) return AutoAction.ASK
    if (isAgentContinuation(prompt) || Regex("^(başla|go ahead|start)[!?. ]*$").matches(text)) {
        return when (previousMode) {
            AgentMode.PLAN, AgentMode.AGENT -> AutoAction.AGENT
            AgentMode.REVIEW -> AutoAction.REVIEW
            AgentMode.ASK -> AutoAction.ASK
            else -> null
        }
    }
    if (Regex("^https://github[.]com/[^/ ]+/[^/ ]+/?$").matches(text) ||
        Regex("(repo|depo|repository).*(çek|klonla|clone|import)|(clone|import).*(repo|depo|repository)").containsMatchIn(text)) {
        return AutoAction.IMPORT
    }
    if (Regex("(plan hazırla|geliştirme planı|implementation plan|make a plan)").containsMatchIn(text)) return AutoAction.PLAN
    if (hasProject && Regex("(yazma (yetki[^ ]*|izni[^ ]*)|write (access|permission)).*(var mı|var mi|yok mu|kontrol|neden|[?])").containsMatchIn(text)) return AutoAction.INSPECT
    if (hasProject && permissionQuestion(prompt)) return AutoAction.INSPECT
    if (hasProject && (explicitImplementation(prompt) || explicitGitWrite(prompt) || standaloneDemoRequest(prompt))) return AutoAction.AGENT
    if (Regex("(derleme|build|workflow).*(başarısız|fail|neden)|(neden|why).*(derleme|build|workflow)").containsMatchIn(text)) return AutoAction.REVIEW
    if (hasProject && Regex("(hangi (branch|dal|repo|depo|commit)|branch.e bakt|dala bakt|hangi dosya|which (branch|commit|repository)|git status|git log|git diff|branchleri|dalları|github.*(bak|incele)|kaynak kod|source code)").containsMatchIn(text)) return AutoAction.INSPECT
    if (hasProject && Regex("(bu kod|this code|which file|hangi dosya|nerede tanımlı|repo.*(ne hakkında|ne işe|analiz et|incele)|depo.*(ne hakkında|analiz et|incele)|projeyi (analiz et|incele)|proje ne hakkında|analyze (the )?(repo|project)|what is (this|the) (repo|project))").containsMatchIn(text)) return AutoAction.INSPECT
    return null
}

// Questions in an open project retain real read-only tools even when the classifier says ASK.
// Only an explicitly selected write mode or an AGENT classification enables mutations.
internal fun useWorkspaceEngine(hasProject: Boolean, compatible: Boolean, images: Boolean, execution: AgentMode, resume: Boolean): Boolean =
    resume || execution != AgentMode.ASK || hasProject && compatible && !images

internal fun boundedContextPart(message: Message, budget: Long, count: (String) -> Long = ::roughTokens): String? {
    if (budget <= 16L) return null
    val full = "${message.role}: ${message.body}"
    if (count(full) + 8 <= budget) return full
    // Retain both the request opening and its final requirements, rather than dropping a long turn.
    val marker = "\n[...middle omitted for context budget...]\n"
    var chars = minOf(message.body.length, (budget * 3).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    while (chars >= 16) {
        val candidate = "${message.role}: " + message.body.take(chars / 2) + marker + message.body.takeLast(chars - chars / 2)
        if (count(candidate) + 8 <= budget) return candidate
        chars = chars * 3 / 4
    }
    return null
}

internal fun selectContext(messages: List<Message>, capacity: Long, query: String = "", count: (String) -> Long = ::roughTokens): String {
    var remaining = capacity
    val recent = mutableListOf<Pair<Long, String>>()
    val terms = Regex("[\\p{L}\\p{N}_]{4,}").findAll(query.lowercase()).map { it.value }.distinct().take(20).toList()
    val recentBudget = capacity * 3 / 4
    for (message in messages.asReversed()) {
        val budget = remaining - (capacity - recentBudget)
        if (budget <= 16) break
        val part = boundedContextPart(message, budget, count) ?: continue
        val cost = count(part) + 8
        recent += message.sequence to part
        remaining -= cost
    }
    val present = recent.mapTo(hashSetOf()) { it.first }
    messages.asReversed().asSequence().filter { it.sequence !in present && (it.bookmarked ||
        terms.any { term -> it.body.contains(term, ignoreCase = true) }) }.forEach { message ->
        val part = "${message.role}: ${message.body}"
        val cost = count(part) + 8
        if (cost <= remaining) {
            recent += message.sequence to part
            remaining -= cost
        }
    }
    return recent.sortedBy { it.first }.joinToString("\n\n") { it.second }
}

data class SharingRequest(val provider: String, val scopes: Set<SharingData>)
data class RemoteRepository(val slug: String, val description: String, val defaultBranch: String,
                            val privateRepository: Boolean, val language: String, val updated: String, val avatar: String) {
    companion object {
        fun from(item: kotlinx.serialization.json.JsonObject) = RemoteRepository(
            item.str("full_name"), item.str("description"), item.str("default_branch"),
            item.str("private") == "true", item.str("language"), item.str("updated_at"), item.child("owner").str("avatar_url")
        )
    }
}
