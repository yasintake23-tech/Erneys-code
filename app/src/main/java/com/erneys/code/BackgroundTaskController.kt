package com.erneys.code

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID
import kotlinx.serialization.encodeToString

internal data class BackgroundLease(
    val id: String,
    val project: String,
    val branch: String,
    val conversation: String,
    val started: Long,
    val ready: CompletableDeferred<Boolean> = CompletableDeferred()
)

/** Single task lease and durable interruption marker. No prompts, tokens or credentials are stored. */
internal class BackgroundTaskController(private val context: Context) {
    private val store = context.getSharedPreferences("background-task-v1", Context.MODE_PRIVATE)
    private val continuationStore = context.getSharedPreferences("agent-continuation-v1", Context.MODE_PRIVATE)
    private val gate = Any()
    val active = MutableStateFlow<BackgroundLease?>(null)
    private fun readJournal(): TaskJournal? {
        val id = store.getString("active_id", null) ?: return null
        return runCatching { store.getString("journal", null)?.let { json.decodeFromString<TaskJournal>(it) } }.getOrNull()
            ?: TaskJournal(id, store.getString("project", "").orEmpty(), store.getString("branch", "").orEmpty(),
                store.getString("conversation", "").orEmpty(), store.getLong("started", 0L))
    }
    val recovery = MutableStateFlow(readJournal())
    private var currentJournal: TaskJournal? = null

    fun start(project: String, branch: String, conversation: String, automatic: TaskJournal? = null): BackgroundLease {
        val lease = synchronized(gate) {
            check(active.value == null) { "Another background task is active" }
            // Do not erase evidence of an interrupted task without an explicit review.
            check(if (automatic == null) recovery.value == null else recovery.value?.id == automatic.id) {
                "Review the interrupted task in Settings before starting again"
            }
            BackgroundLease(UUID.randomUUID().toString(), project, branch, conversation, System.currentTimeMillis()).also {
                active.value = it
            }
        }
        try {
            ContextCompat.startForegroundService(context, Intent(context, AgentForegroundService::class.java)
                .putExtra(AgentForegroundService.EXTRA_ID, lease.id))
            return lease
        } catch (e: Exception) {
            release(lease)
            throw e
        }
    }

    // Called on the worker before any provider request or native tool is started.
    fun persist(lease: BackgroundLease, automatic: TaskJournal? = null): Boolean = synchronized(gate) {
        if (active.value?.id != lease.id) return@synchronized false
        if (automatic != null && recovery.value?.id != automatic.id) return@synchronized false
        val journal = automatic?.copy(id = lease.id, phase = "running", autoRestarts = automatic.autoRestarts + 1)
            ?: TaskJournal(lease.id, lease.project, lease.branch, lease.conversation, lease.started)
        val saved = store.edit().putString("active_id", lease.id)
            .putString("project", lease.project).putString("branch", lease.branch)
            .putString("conversation", lease.conversation).putLong("started", lease.started)
            .putString("journal", json.encodeToString(journal)).commit()
        if (saved) {
            currentJournal = journal
            if (automatic != null) recovery.value = null
        }
        saved
    }

    fun checkpoint(update: (TaskJournal) -> TaskJournal): Boolean = synchronized(gate) {
        val previous = currentJournal ?: return@synchronized false
        if (active.value?.id != previous.id) return@synchronized false
        val next = update(previous)
        check(next.id == previous.id)
        val saved = store.edit().putString("journal", json.encodeToString(next)).commit()
        if (saved) currentJournal = next
        saved
    }

    private fun continuation(conversation: String): TaskJournal? = runCatching {
        val scoped = continuationStore.getString("conversation-$conversation", null)
        (scoped ?: continuationStore.getString("last", null))?.let { json.decodeFromString<TaskJournal>(it) }
            ?.takeIf { it.conversation == conversation }
    }.getOrNull()

    private fun saveContinuation(record: TaskJournal): Boolean =
        continuationStore.edit().putString("conversation-${record.conversation}", json.encodeToString(record)).commit()

    fun resumeFor(project: String, conversation: String, repository: String, branch: String,
                  profileId: String, destination: String, model: String, account: String): TaskJournal? = synchronized(gate) {
        continuation(conversation)?.takeIf { it.matchesContinuation(project, conversation, repository, branch, profileId, destination, model, account) }
    }

    fun hasUnconfirmedOperation(): Boolean = synchronized(gate) { currentJournal?.pendingOperation?.isNotBlank() == true }

    fun retainInterruption() = synchronized(gate) {
        currentJournal?.let { recovery.value = it.copy(phase = "interrupted") }
    }

    fun release(lease: BackgroundLease) = synchronized(gate) {
        if (active.value?.id != lease.id) return@synchronized
        currentJournal?.takeIf { it.pendingOperation.isNotBlank() }?.let { recovery.value = it.copy(phase = "interrupted") }
        currentJournal?.let { record ->
            if (record.phase == "resumable" && recovery.value == null) {
                if (!saveContinuation(record)) recovery.value = record.copy(phase = "interrupted")
            } else if (record.phase == "completed") {
                val edit = continuationStore.edit().remove("conversation-${record.conversation}")
                if (continuationStore.getString("last", null)?.let { runCatching { json.decodeFromString<TaskJournal>(it).conversation }.getOrNull() } == record.conversation)
                    edit.remove("last")
                edit.commit()
            }
        }
        if (store.getString("active_id", null) == lease.id && recovery.value == null) {
            if (!store.edit().clear().commit()) recovery.value = currentJournal ?: readJournal()
        }
        currentJournal = null
        active.value = null
    }

    fun acknowledgeRecovery(): Boolean = synchronized(gate) {
        if (active.value != null) return@synchronized false
        val reviewed = recovery.value
        if (reviewed != null && !saveContinuation(reviewed.copy(phase = "interrupted"))) return@synchronized false
        if (!store.edit().clear().commit()) return@synchronized false
        recovery.value = null
        true
    }
}
