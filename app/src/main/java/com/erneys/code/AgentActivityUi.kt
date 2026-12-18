package com.erneys.code

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun WritePermissionDialog(request: WritePermissionRequest, answer: (WriteDecision) -> Unit) {
    AlertDialog(onDismissRequest = { answer(WriteDecision.DENY) },
        title = { Text(t("Workspace write permission", "Çalışma alanı yazma izni")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOf(request.project, request.repository, request.branch).filter(String::isNotBlank).joinToString(" / "), color = mint)
                Text(t("Allow direct file edits with checkpoints.", "Kontrol noktalarıyla doğrudan dosya düzenlemeye izin ver."))
                if (request.policy.allowCommit) Text(t("Commit task-owned changes.", "Göreve ait değişiklikleri commit et."))
                if (request.policy.allowPush) Text(t("Push only to this authorized branch.", "Yalnızca bu yetkili dala push et."))
                if (request.policy.allowDefaultPush) Text(t("Includes the default branch; no force push or protection bypass.", "Varsayılan dal dahil; force push veya koruma aşma yok."))
                if (request.policy.allowDelete) Text(t("Delete regular files with recovery checkpoints.", "Normal dosyaları kurtarma noktasıyla sil."))
                if (request.policy.allowExistingChanges) Text(t("Adopt task-related saved changes.", "Görevle ilgili kaydedilmiş değişiklikleri devral."))
                if (request.remoteNote.isNotBlank()) Text(request.remoteNote, color = muted)
                Text(t("Always applies only to this project, repository, branch and account. Protected operations still need review. Revoke in workspace permissions.",
                    "Sürekli izin yalnızca bu proje, depo, dal ve hesap için geçerlidir. Hassas işlemler yine inceleme ister. Çalışma alanı izinlerinden kaldırılabilir."), color = muted)
            }
        }, confirmButton = {
            Column {
                Button(onClick = { answer(WriteDecision.ALWAYS) }) { Text(t("Always allow for this scope", "Bu kapsam için sürekli izin ver")) }
                TextButton(onClick = { answer(WriteDecision.ONCE) }) { Text(t("Allow this task", "Bu görev için izin ver")) }
            }
        }, dismissButton = { TextButton(onClick = { answer(WriteDecision.DENY) }) { Text(t("Deny", "Reddet")) } })
}

@Composable internal fun AgentApprovalDialog(request: AgentApproval, answer: (Boolean) -> Unit) {
    AlertDialog(onDismissRequest = { answer(false) }, title = { Text(t("Agent requests permission", "Ajan izin istiyor")) },
        text = {
            Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(request.title, style = MaterialTheme.typography.titleMedium, color = mint)
                Text(request.scope, color = muted)
                SelectionContainer { Text(request.detail) }
                request.before?.let {
                    Text(t("Before", "Önce"), color = muted)
                    SelectionContainer { Text(it, fontFamily = mono, style = MaterialTheme.typography.bodySmall) }
                }
                request.after?.let {
                    Text(t("Exact proposed content", "Önerilen içeriğin tamamı"), color = mint)
                    SelectionContainer { Text(it, fontFamily = mono, style = MaterialTheme.typography.bodySmall) }
                }
                Text(t("Approve only if you trust the exact operation. No permanent permission is granted.",
                    "Yalnızca bu işlemi güvenilir buluyorsanız onaylayın. Kalıcı izin verilmez."), color = muted)
            }
        }, confirmButton = { Button(onClick = { answer(true) }) { Text(t("Allow once", "Bu işlem için izin ver")) } },
        dismissButton = { TextButton(onClick = { answer(false) }) { Text(t("Deny", "Reddet")) } })
}

@Composable internal fun activityLabel(tool: String): String = when (tool) {
    "read_files_batch" -> t("Reading related files", "Dosyalar toplu okunuyor")
    "edit_files_batch" -> t("Applying grouped edits", "Dosyalar toplu düzenleniyor")
    "tool_catalog" -> t("Selecting additional tools", "Ek araçlar seçiliyor")
    "read_file_cached", "read_lines", "read_file", "read_file_range" -> t("Reading file", "Dosya okunuyor")
    "list_files", "list_tree" -> t("Exploring project", "Proje taranıyor")
    "search_code", "search_files" -> t("Searching workspace", "Projede arama")
    "create_file", "write_file", "replace_text", "apply_patch" -> t("Editing code", "Kod düzenleme")
    "git_checkout" -> t("Switch branch", "Dal değiştiriliyor")
    "terminal" -> t("Terminal", "Terminal")
    "git_stage" -> t("Preparing commit", "Commit hazırlanıyor")
    "git_commit" -> "Git commit"
    "git_deliver" -> t("Delivering changes to GitHub", "Değişiklikler GitHub'a gönderiliyor")
    "git_push" -> "Git push"
    "github_dispatch" -> t("Starting build", "Derleme başlatma")
    "github_download_apk" -> t("Downloading APK", "APK indirme")
    "github_job_logs" -> t("Reading build logs", "Derleme günlüğü okuma")
    "web_search" -> t("Searching the web", "Web’de araştırma")
    "web_open" -> t("Reading a web page", "Web sayfası okuma")
    "web_download" -> t("Downloading a file", "Dosya indirme")
    else -> tool.replace('_', ' ')
}

@Composable internal fun SavedAgentReport(report: AgentReport, download: () -> Unit, continueTask: (() -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(color = raised, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(top = 5.dp)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val title = when (report.state) {
                "completed" -> t("Task activity", "Görev kaydı")
                "unverified" -> t("Push not verified", "Push doğrulanmadı")
                "cancelled" -> t("Task cancelled", "Görev iptal edildi")
                "recovery_pending" -> t("Task interrupted · recovery pending", "Görev kesildi · kurtarma bekleniyor")
                "budget_paused" -> t("Task paused · model request budget", "Görev duraklatıldı · model istek bütçesi")
                "timed_out" -> t("Task time limit reached", "Görev süre sınırı doldu")
                else -> t("Task failed", "Görev başarısız")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { open = !open }) { Text(if (open) t("Hide", "Gizle") else t("Details", "Ayrıntılar")) }
            }
            Text(t("${report.activities.size} recorded tools · ${report.elapsed / 1000}s", "${report.activities.size} kayıtlı araç · ${report.elapsed / 1000} sn"), color = muted, style = MaterialTheme.typography.labelSmall)
            if (report.input != null) Text(t("${report.input} input / ${report.output ?: 0} output tokens", "${report.input} girdi / ${report.output ?: 0} çıktı tokenı"), color = muted, style = MaterialTheme.typography.labelSmall)
            report.requests?.let { progress -> Text(if (progress.unlimited) t("Model requests: ${progress.used} · unlimited", "Model istekleri: ${progress.used} · sınırsız")
                else t("Model requests: ${progress.used}/${progress.limit}", "Model istekleri: ${progress.used}/${progress.limit}"),
                color = muted, style = MaterialTheme.typography.labelSmall) }
            TextButton(onClick = download) { Text(t("Download task log", "Görev günlüğünü indir")) }
            if (continueTask != null) TextButton(onClick = continueTask) { Text(t("Continue saved task", "Kayıtlı görevden devam et")) }
            if (report.traceIncomplete) Text(t("Some log entries were truncated or could not be saved.", "Bazı günlük kayıtları kısaltıldı veya kaydedilemedi."), color = MaterialTheme.colorScheme.error)
            if (open) {
                if (report.error.isNotBlank()) SelectionContainer { Text(report.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                report.timing?.let { times -> Text(t("Model/transport: ${times.modelMillis} ms · tools: ${times.toolMillis} ms · retry: ${times.retryMillis} ms",
                    "Model/ağ: ${times.modelMillis} ms · araçlar: ${times.toolMillis} ms · hata beklemesi: ${times.retryMillis} ms"), color = muted, style = MaterialTheme.typography.labelSmall) }
                report.receipts.forEach { Text(it, color = mint, style = MaterialTheme.typography.labelSmall) }
                report.activities.forEach { activity -> key(activity.id) { ActivityRow(activity) } }
            }
        }
    }
}

@Composable internal fun ActivityRow(activity: AgentActivity) {
    if (activity.tool == "agent_update") {
        if (activity.detail.isNotBlank()) Markdown(activity.detail)
        return
    }
    var opened by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth().clickable { opened = !opened }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(if (activity.status == "running") "•" else if (activity.status == "completed") "✓" else "×",
                color = if (activity.status == "failed") MaterialTheme.colorScheme.error else muted)
            Text(activityLabel(activity.tool), style = MaterialTheme.typography.bodySmall, color = muted)
            Text(activity.target.ifBlank { activity.summary }, modifier = Modifier.weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = muted)
            Text(if (opened) "⌃" else "⌄", color = muted)
        }
        if (opened) {
            if (activity.target.isNotBlank()) Text(activity.target, color = muted, style = MaterialTheme.typography.labelSmall)
            if (activity.elapsed > 0) Text(t("${activity.elapsed} ms · local tool duration", "${activity.elapsed} ms · yerel araç süresi"), color = muted, style = MaterialTheme.typography.labelSmall)
            if (activity.summary.isNotBlank() && !activity.detail.startsWith(activity.summary)) Text(activity.summary, style = MaterialTheme.typography.bodySmall)
            if (activity.detail.isNotBlank()) SelectionContainer { Text(activity.detail, fontFamily = mono, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
