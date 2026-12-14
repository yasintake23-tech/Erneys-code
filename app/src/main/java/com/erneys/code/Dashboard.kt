package com.erneys.code

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale

@Composable
internal fun Dashboard(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val branch by vm.branch.collectAsStateWithLifecycle()
    val changed by vm.changedFiles.collectAsStateWithLifecycle()
    val projects by vm.projects.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val profile by vm.selected.collectAsStateWithLifecycle()
    val account by vm.gitAccount.collectAsStateWithLifecycle()
    val verified by vm.gitVerified.collectAsStateWithLifecycle()
    val build by vm.buildSummary.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val open by vm.tabs.collectAsStateWithLifecycle()
    val busy by vm.working.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(t("Workspace", "Çalışma alanı"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(9.dp))
            Block {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Build, null, tint = mint, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(9.dp))
                    Text(project.ifBlank { t("No project open", "Açık proje yok") }, modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (branch.isNotBlank()) Text(branch, fontFamily = mono, color = muted, style = MaterialTheme.typography.labelSmall)
                }
                changed?.let { Text(t("$it pending changes", "$it bekleyen değişiklik"), color = muted) }
                if (project.isBlank()) Text(t("Open a local project or clone a GitHub repository.", "Yerel bir proje açın veya bir GitHub deposunu klonlayın."), color = muted)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    FilledTonalButton(onClick = { vm.page.value = Page.PROJECTS }) { Text(t("Open project", "Proje aç")) }
                    TextButton(onClick = { vm.page.value = Page.FILES }) { Text(t("Browse files", "Dosyalara göz at")) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.conversation() }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)); Text(t("New chat", "Yeni sohbet"))
                }
                FilledTonalButton(onClick = {
                    vm.composerMode.value = AgentMode.AGENT
                    vm.page.value = Page.CHAT
                }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)); Text(t("Agent task", "Ajan görevi"))
                }
            }
        }
        item {
            Block {
                Text(t("Connections", "Bağlantılar"), style = MaterialTheme.typography.titleMedium)
                StatusDot(profile?.settings?.model?.isNotBlank() == true, profile?.let { "${it.name} · ${it.settings.model}" }
                    ?: t("AI provider not configured", "Yapay zekâ sağlayıcısı ayarlanmadı"))
                StatusDot(verified, account?.let {
                    if (verified) "GitHub · ${it.login}" else t("GitHub · ${it.login} last confirmed", "GitHub · Son doğrulanan: ${it.login}")
                } ?: t("GitHub not connected", "GitHub bağlı değil"))
                Text(t("Recorded spend", "Kaydedilen harcama") + " · " + String.format(Locale.US, "\$%.4f", usage.sumOf { it.usd ?: 0.0 }), color = muted)
                Row {
                    TextButton(onClick = { vm.page.value = Page.SETTINGS }) { Text(t("Providers", "Sağlayıcılar")) }
                    TextButton(onClick = { vm.page.value = Page.ACTIONS }) { Text(t("Check builds", "Derlemelere bak")) }
                }
                build?.let { Text(listOf(it.str("name"), it.str("head_branch"), it.str("conclusion").ifBlank { it.str("status") })
                    .filter(String::isNotBlank).joinToString(" · "), color = muted, style = MaterialTheme.typography.labelMedium) }
            }
        }
        if (projects.isNotEmpty()) {
            item { Text(t("Projects", "Projeler"), style = MaterialTheme.typography.titleMedium) }
            items(projects.take(4), key = { "project-$it" }) { name ->
                ListItem(headlineContent = { Text(name) }, leadingContent = { Icon(Icons.Outlined.List, null, tint = muted) },
                    modifier = Modifier.clickable { vm.openProject(name) }, colors = ListItemDefaults.colors(containerColor = surface))
            }
        }
        if (open.isNotEmpty()) item {
            TextButton(onClick = { vm.currentTab.value = open.last().path; vm.page.value = Page.EDITOR }) {
                Text(t("Open recent file", "Son dosyayı aç") + " · " + open.last().path.substringAfterLast('/'), maxLines = 1)
            }
        }
        item { Text(t("Recent conversations", "Son sohbetler"), style = MaterialTheme.typography.titleMedium) }
        val latest = conversations.filterNot(Conversation::archived).take(4)
        if (latest.isEmpty()) item { Text(t("Your conversations will appear here.", "Sohbetleriniz burada görünür."), color = muted) }
        items(latest, key = { it.id }) { thread ->
            ListItem(headlineContent = { Text(thread.title, maxLines = 1) },
                supportingContent = thread.project?.let { { Text(it) } },
                leadingContent = { Icon(Icons.Outlined.Face, null, tint = muted) },
                modifier = Modifier.clickable(enabled = !busy) { vm.active.value = thread; vm.page.value = Page.CHAT },
                colors = ListItemDefaults.colors(containerColor = surface))
        }
    }
}
