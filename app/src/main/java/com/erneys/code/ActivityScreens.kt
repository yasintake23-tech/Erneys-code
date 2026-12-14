package com.erneys.code

import android.os.Bundle
import android.content.Intent
import android.graphics.Typeface
import android.widget.TextView
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula
import io.noties.markwon.Markwon
import kotlinx.serialization.json.*
import java.util.Locale

@Composable internal fun SourceControl(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val branch by vm.branch.collectAsStateWithLifecycle()
    val changed by vm.changedFiles.collectAsStateWithLifecycle()
    val content by vm.textOutput.collectAsStateWithLifecycle()
    var value by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var command by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    ScrollPage {
        Title(stringResource(R.string.git), project.ifBlank { t("Open a Git workspace first", "Önce bir Git çalışma alanı açın") })
        if (project.isNotBlank()) {
            if (branch.isNotBlank()) StatusDot(true, "$branch · " + (changed?.let { t("$it changes", "$it değişiklik") }.orEmpty()))
            Controls { listOf("status", "log", "branches", "diff", "staged").forEach { action ->
                TextButton({ vm.git(action) }) { Text(action.replaceFirstChar(Char::uppercase)) }
            } }
            Input(value, { value = it }, t("File path, branch name, or commit message", "Dosya yolu, dal adı veya commit mesajı"))
            Controls {
                listOf("stage", "unstage", "checkout", "branch").forEach { action ->
                    OutlinedButton({ vm.git(action, value) }, enabled = value.isNotBlank()) { Text(action.replaceFirstChar(Char::uppercase)) }
                }
            }
            Input(author, { author = it }, t("Commit author name", "Commit yazarının adı"))
            Input(email, { email = it }, t("Commit author email", "Commit yazarının e-postası"))
            Controls {
                Button({ confirm = "commit" }, enabled = value.isNotBlank() && author.isNotBlank() && email.isNotBlank()) { Text("Commit") }
                OutlinedButton({ vm.git("fetch") }) { Text("Fetch") }
                OutlinedButton({ confirm = "pull" }) { Text("Pull fast-forward") }
                OutlinedButton({ confirm = "push" }) { Text("Push") }
            }
            Input(command, { command = it }, t("Workspace command (ls, cat, find, git status, git diff, git log)", "Çalışma alanı komutu (ls, cat, find, git status, git diff, git log)"))
            TextButton({
                val first = command.trim().substringBefore(' ')
                val arg = command.trim().substringAfter(' ', "").trim()
                when (first) {
                    "ls" -> { vm.browse(arg); vm.page.value = Page.FILES }
                    "cat" -> vm.openFile(arg)
                    "find" -> { vm.find(arg, false); vm.page.value = Page.FILES }
                    "git" -> when (arg) {
                        "status", "diff", "log" -> vm.git(arg)
                        else -> vm.notice("Unsupported Git command")
                    }
                    else -> vm.notice("Unsupported workspace command")
                }
            }, enabled = command.isNotBlank()) { Text("Run workspace command") }
        }
        if (content.isNotBlank()) Block { SelectionContainer {
            Column {
                content.lineSequence().take(400).forEach { line ->
                    Text(line.take(700), fontFamily = mono, color = when {
                        line.startsWith("+") -> mint; line.startsWith("-") -> MaterialTheme.colorScheme.error; else -> ink
                    })
                }
            }
        } }
    }
    if (confirm.isNotBlank()) Confirm("Run $confirm for $project?", { confirm = "" }) { vm.git(confirm, value, author, email) }
}

@Composable internal fun Actions(vm: IdeModel) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val output by vm.textOutput.collectAsStateWithLifecycle()
    val apk by vm.downloaded.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf("") }
    var repo by rememberSaveable { mutableStateOf("") }
    var collection by rememberSaveable { mutableStateOf("") }
    var workflow by rememberSaveable { mutableStateOf("") }
    var run by rememberSaveable { mutableStateOf("") }
    var branch by rememberSaveable { mutableStateOf("main") }
    var head by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var showOutput by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmText by remember { mutableStateOf("") }
    fun open(path: String, field: String?, kind: String) {
        runCatching { vm.github.repo(input) }.onSuccess {
            repo = it
            collection = kind
            showOutput = false
            vm.ghList("repos/$repo/$path", field)
        }.onFailure { vm.notice("Enter a GitHub owner/repository name") }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Title(stringResource(R.string.actions), t("Workflows, jobs and downloadable build artifacts", "İş akışları, görevler ve indirilebilir derleme dosyaları"))
            Input(input, { input = it }, t("GitHub owner/repository", "GitHub sahip/depo"))
            Controls {
                Button({ open("actions/runs", "workflow_runs", "runs") }) { Text("Runs") }
                OutlinedButton({ open("actions/workflows", "workflows", "workflows") }) { Text("Workflows") }
                OutlinedButton({ open("issues", null, "issues") }) { Text("Issues") }
                OutlinedButton({ open("contents", null, "contents") }) { Text("Repository files") }
            }
            if (apk != null) Button({
                val file = apk ?: return@Button
                val uri = FileProvider.getUriForFile(context, "com.erneys.code.downloads", file)
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { context.startActivity(intent) }.onFailure { vm.notice("Android package installer is unavailable") }
            }) { Text("Open Android APK installer") }
        }
        if (collection.isNotEmpty()) items(rows) { item ->
            val itemId = item.str("id")
            val itemName = item.str("name").ifBlank { item.str("title") }.ifBlank { item.str("path") }
            Block {
                Text(itemName.ifBlank { itemId }, style = MaterialTheme.typography.titleMedium)
                val state = listOf(item.str("status"), item.str("conclusion"), item.str("state")).filter(String::isNotBlank).joinToString(" · ")
                if (state.isNotBlank()) Text(localActivityStatus(state), color = if (state.contains("failure")) MaterialTheme.colorScheme.error else mint)
                if (collection == "runs") {
                    val meta = listOf(item.str("run_number").takeIf(String::isNotBlank)?.let { "#$it" }.orEmpty(),
                        item.str("head_branch"), item.str("head_sha").take(8)).filter(String::isNotBlank)
                    if (meta.isNotEmpty()) Text(meta.joinToString(" · "), fontFamily = mono, color = muted)
                }
                if (collection == "jobs") {
                    val seconds = runCatching { java.time.Duration.between(java.time.Instant.parse(item.str("started_at")),
                        java.time.Instant.parse(item.str("completed_at"))).seconds }.getOrNull()
                    seconds?.let { Text(t("Duration", "Süre") + " · ${it / 60}m ${it % 60}s", color = muted) }
                }
                when (collection) {
                    "runs" -> Controls {
                        TextButton({ run = itemId; open("actions/runs/$itemId/jobs", "jobs", "jobs") }) { Text("Jobs") }
                        TextButton({ run = itemId; open("actions/runs/$itemId/artifacts", "artifacts", "artifacts") }) { Text("Artifacts") }
                        TextButton({
                            val slug = repo
                            confirmText = "Rerun failed jobs for workflow run $itemId?"
                            confirm = { vm.ghWrite("repos/$slug/actions/runs/$itemId/rerun-failed-jobs", buildJsonObject {}) }
                        }) { Text("Rerun failed") }
                    }
                    "jobs" -> {
                        item.arr("steps").take(80).forEach { step -> (step as? JsonObject)?.let {
                            Text("${it.str("name")} · ${it.str("conclusion").ifBlank { it.str("status") }}", color = muted)
                        } }
                        TextButton({ itemId.toLongOrNull()?.let { vm.jobLog(repo, it); showOutput = true } }) { Text("Read log") }
                    }
                    "artifacts" -> TextButton({ itemId.toLongOrNull()?.let { vm.download(repo, it) } }) { Text("Download APK") }
                    "workflows" -> TextButton({ workflow = itemId }) { Text("Select workflow") }
                    "contents" -> if (item.str("type") == "dir") TextButton({
                        open("contents/" + item.str("path"), null, "contents")
                    }) { Text("Open directory") }
                }
            }
        }
        if (showOutput && output.isNotBlank()) item {
            Block {
                FilledTonalButton(onClick = vm::useBuildLog) { Text(t("Attach log to AI", "Günlüğü yapay zekâya ekle")) }
                SelectionContainer { Text(output.take(24_000), fontFamily = mono) }
            }
        }
        if (repo.isNotBlank()) item {
            Block {
                Input(workflow, { workflow = it }, t("Workflow ID", "İş akışı kimliği"))
                Input(branch, { branch = it }, t("Branch or base branch", "Dal veya hedef dal"))
                TextButton({
                    if (!workflow.matches(Regex("[0-9]+"))) { vm.notice("Select a numeric workflow ID"); return@TextButton }
                    val target = "repos/$repo/actions/workflows/$workflow/dispatches"
                    val ref = branch
                    confirmText = "Dispatch workflow $workflow on $ref in $repo?"
                    confirm = { vm.ghWrite(target, buildJsonObject { put("ref", ref) }) }
                }, enabled = workflow.isNotBlank() && branch.isNotBlank()) { Text("Dispatch workflow") }
                Input(head, { head = it }, t("Pull request head branch", "Pull request kaynak dalı"))
                Input(title, { title = it }, t("Pull request title", "Pull request başlığı"))
                TextButton({
                    val target = "repos/$repo/pulls"
                    val payload = buildJsonObject { put("head", head); put("base", branch); put("title", title) }
                    confirmText = "Create a pull request in $repo from $head into $branch?"
                    confirm = { vm.ghWrite(target, payload) }
                }, enabled = head.isNotBlank() && title.isNotBlank() && branch.isNotBlank()) { Text("Create pull request") }
            }
        }
    }
    confirm?.let { Confirm(confirmText, { confirm = null }, it) }
}

@Composable internal fun UsageScreen(vm: IdeModel) {
    val usage by vm.usage.collectAsStateWithLifecycle()
    val profile by vm.selected.collectAsStateWithLifecycle()
    val clock = java.time.ZoneId.systemDefault()
    val day = java.time.LocalDate.now().atStartOfDay(clock).toInstant().toEpochMilli()
    val month = java.time.LocalDate.now().withDayOfMonth(1).atStartOfDay(clock).toInstant().toEpochMilli()
    val profileSpending = usage.filter { it.profileId == profile?.id && it.profileId != null }.sumOf { it.usd ?: 0.0 }
    fun money(value: Double) = String.format(Locale.US, "\$%.5f", value)
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Title(stringResource(R.string.usage), t("Device-recorded estimates from configured prices", "Ayarlanan fiyatlara göre cihazda kaydedilen tahminler"))
            Block {
                Text("${usage.size} requests · ${usage.sumOf { it.input }} input · ${usage.sumOf { it.output }} output tokens")
                Text("${usage.sumOf { it.cached }} cached input · ${usage.sumOf { it.reasoning }} reasoning tokens reported")
                Text("Today ${money(usage.filter { it.timestamp >= day }.sumOf { it.usd ?: 0.0 })}")
                Text("This month ${money(usage.filter { it.timestamp >= month }.sumOf { it.usd ?: 0.0 })}")
                profile?.settings?.startingCredit?.let { Text("Estimated remaining manual credit ${money(it - profileSpending)}", color = mint) }
                Text("AWS billing balance is not queried.", color = muted)
            }
        }
        items(usage.groupBy { "${it.provider} / ${it.model}" }.entries.toList()) { (model, records) ->
            Block {
                Text(model, color = mint)
                Text("${records.size} requests · ${money(records.sumOf { it.usd ?: 0.0 })} estimated")
            }
        }
        items(usage.take(125), key = { it.id }) { value ->
            ListItem(headlineContent = { Text(value.model) }, supportingContent = {
                Text("${value.input} in / ${value.output} out · ${value.usd?.let(::money) ?: t("Pricing unavailable", "Fiyat bilgisi yok")}")
            })
        }
    }
}

@Composable private fun localActivityStatus(status: String): String = status.split(" · ").map {
    when (it) {
        "queued" -> t("Queued", "Sırada")
        "in_progress" -> t("Running", "Çalışıyor")
        "completed" -> t("Completed", "Tamamlandı")
        "success" -> t("Succeeded", "Başarılı")
        "failure" -> t("Failed", "Başarısız")
        "cancelled" -> t("Cancelled", "İptal edildi")
        else -> it
    }
}.joinToString(" · ")
