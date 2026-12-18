package com.erneys.code

import kotlinx.serialization.Serializable

@Serializable
internal data class ContinuationOwnership(val head: String = "", val files: Map<String, String> = emptyMap(),
    val baseHead: String = "", val taskCommit: String = "")

/** Private recovery metadata only. No keys, raw prompts, source text, or approval replay. */
@Serializable
internal data class TaskJournal(
    val id: String,
    val project: String,
    val branch: String,
    val conversation: String,
    val started: Long,
    val repository: String = "",
    val profileId: String = "",
    val mode: String = "",
    val baseline: String = "",
    val expiresAt: Long = 0,
    val requestsLimit: Int = 0,
    val steps: Int = 0,
    val input: Long? = null,
    val output: Long? = null,
    val pendingOperation: String = "",
    val receipts: List<String> = emptyList(),
    val phase: String = "starting",
    val destination: String = "",
    val model: String = "",
    val account: String = "",
    val goalSequence: Long = 0,
    val ownership: ContinuationOwnership = ContinuationOwnership(),
    val requestsUsed: Int = 0,
    val counterName: String = "",
    val policyHash: String = "",
    val settingsHash: String = "",
    val workspaceFingerprint: String = "",
    val autoRestarts: Int = 0,
    val autoEligible: Boolean = false,
    val pushesUsed: Int = 0,
    val traceId: String = ""
) {
    fun before(tool: String): TaskJournal = copy(pendingOperation = pendingOperation.ifBlank { tool }, phase = "executing",
        autoEligible = autoEligible && pendingOperation.isBlank())
    fun after(tool: String, ok: Boolean, receipt: String?, definiteNoPush: Boolean = false): TaskJournal = copy(
        steps = steps + 1,
        pendingOperation = if ((pendingOperation == tool || pendingOperation == "terminal") &&
            (ok || definiteNoPush || !requiresMutationReview(tool))) "" else pendingOperation,
        phase = if ((pendingOperation.isBlank() || pendingOperation == tool || pendingOperation == "terminal") &&
            (ok || definiteNoPush || !requiresMutationReview(tool))) "running" else "interrupted",
        autoEligible = autoEligible && (ok || definiteNoPush || !requiresMutationReview(tool)),
        receipts = if (ok && receipt != null) (receipts + ("$tool · " + receipt.take(700))).takeLast(12) else receipts
    )
    fun timeLeft(now: Long): Long = if (expiresAt > now) expiresAt - now else 0L
    fun canAutoResume(now: Long, counter: NativeRequestProgress): Boolean =
        autoEligible && phase in setOf("running", "interrupted") && pendingOperation.isBlank() &&
            autoRestarts in 0..2 && timeLeft(now) >= 5_000L && requestsLimit == counter.limit &&
            counter.used >= requestsUsed && counter.remaining > 0 &&
            policyHash.isNotBlank() && settingsHash.isNotBlank() && workspaceFingerprint.isNotBlank() &&
            goalSequence > 0 && counterName.matches(Regex("requests-[a-zA-Z0-9-]+[.]count"))
    fun matchesContinuation(project: String, conversation: String, repository: String, branch: String,
                            profileId: String, destination: String, model: String, account: String): Boolean =
        this.project == project && this.conversation == conversation && this.repository == repository && this.branch == branch &&
            this.profileId == profileId && this.destination.isNotBlank() && this.destination == destination &&
            this.model == model && this.account == account && phase in setOf("resumable", "interrupted")
}

/** Bounded thread reuse; policy and scope are part of the stored key. */
internal fun canReuseNativeThread(reuseRequested: Boolean, previousTurns: Int): Boolean =
    reuseRequested && previousTurns in 1..3

internal fun journalMutation(tool: String): Boolean = tool in setOf(
    "create_file", "write_file", "replace_text", "apply_patch", "edit_files_batch", "propose_file", "create_directory",
    "delete_file", "delete_files_batch", "move_file", "rename_file", "git_checkout", "git_pull", "git_fetch", "git_stage", "git_stage_all",
    "git_commit", "git_push", "git_deliver", "github_dispatch", "github_cancel_run", "github_rerun_failed",
    "github_terminal_run", "github_download_apk", "web_download", "terminal", "terminal_git_rm"
)

/** A failed remote operation can have committed side effects before returning an error. */
internal fun requiresMutationReview(tool: String): Boolean = tool in setOf("git_checkout", "git_pull", "git_fetch", "git_stage", "git_stage_all",
    "git_commit", "git_push", "git_deliver", "github_dispatch", "github_cancel_run", "github_rerun_failed",
    "github_terminal_run", "github_download_apk", "web_download", "terminal", "terminal_git_rm", "delete_file", "delete_files_batch", "rename_file", "move_file")
