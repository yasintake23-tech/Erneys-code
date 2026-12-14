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
    val adoption by vm.adoptionPreview.collectAsStateWithLifecycle()
    val terminal by vm.terminalOutput.collectAsStateWithLifecycle()
    val taskBusy by vm.working.collectAsStateWithLifecycle()
    var value by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var command by rememberSaveable { mutableStateOf("") }
    var remoteTerminal by remember { mutableStateOf(false) }
    if (remoteTerminal) RemoteTerminalDialog { remoteTerminal = false }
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
            OutlinedButton(onClick = { vm.reviewExistingChange(value.trim()) }, enabled = value.isNotBlank()) { Text(t("Review existing file for agent", "Mevcut dosyayı ajana devret")) }
            Input(author, { author = it }, t("Commit author name", "Commit yazarının adı"))
            Input(email, { email = it }, t("Commit author email", "Commit yazarının e-postası"))
            Controls {
                Button({ confirm = "commit" }, enabled = value.isNotBlank() && author.isNotBlank() && email.isNotBlank()) { Text("Commit") }
                OutlinedButton({ vm.git("fetch") }) { Text("Fetch") }
                OutlinedButton({ confirm = "pull" }) { Text("Pull fast-forward") }
                OutlinedButton({ confirm = "push" }) { Text("Push") }
            }
            Block {
                Text(t("Project terminal", "Proje terminali"), style = MaterialTheme.typography.titleMedium)
                Text(t("Scoped commands · type help · not a Linux shell", "Kapsamlı proje komutları · help yaz · Linux shell değil"), color = muted)
                Input(command, { command = it }, t("Command (e.g. rg GameManager)", "Komut (örn. rg GameManager)"))
                Controls {
                    Button(onClick = { vm.runProjectTerminal(command); command = "" }, enabled = command.isNotBlank() && !taskBusy) { Text(t("Run", "Çalıştır")) }
                    TextButton(onClick = { vm.runProjectTerminal("help") }, enabled = !taskBusy) { Text("Help") }
                    TextButton(onClick = vm::clearProjectTerminal) { Text(t("Clear", "Temizle")) }
                    TextButton(onClick = { remoteTerminal = true }, enabled = !taskBusy) { Text(t("SSH interactive", "SSH interaktif")) }
                }
                if (terminal.isNotBlank()) SelectionContainer {
                    Text(terminal, fontFamily = mono, style = MaterialTheme.typography.bodySmall)
                }
            }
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
    adoption?.let { preview -> AlertDialog(onDismissRequest = vm::dismissAdoption,
        title = { Text(t("Approve exact existing change", "Mevcut değişikliği onayla")) },
        text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            Text("${preview.project} / ${preview.branch} / ${preview.change.path}", color = mint)
            Text(t("Review the full diff. The agent may edit and commit this exact file snapshot only.", "Farkın tamamını incele. Ajan yalnızca bu dosyanın onaylanan sürümünü devralıp düzenleyebilir ve commit edebilir."), color = muted)
            SelectionContainer { Text(preview.diff, fontFamily = mono, style = MaterialTheme.typography.bodySmall) }
        } }, confirmButton = { Button(onClick = { vm.approveAdoption(preview) }) { Text(t("Approve file", "Dosyayı onayla")) } },
        dismissButton = { TextButton(vm::dismissAdoption) { Text(t("Cancel", "İptal")) } }) }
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
    var runsBranch by rememberSaveable { mutableStateOf("") }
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
            val query = if (kind == "runs" && runsBranch.isNotBlank()) actionsQuery(runsBranch.trim()) else emptyMap()
            vm.ghList("repos/$repo/$path", field, query = query)
        }.onFailure { vm.notice("Enter a GitHub owner/repository name") }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Title(stringResource(R.string.actions), t("Workflows, jobs and downloadable build artifacts", "İş akışları, görevler ve indirilebilir derleme dosyaları"))
            Input(input, { input = it }, t("GitHub owner/repository", "GitHub sahip/depo"))
            Input(runsBranch, { runsBranch = it }, t("Runs branch (blank: active workspace branch)", "Derleme dalı (boş: etkin çalışma dalı)"))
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
