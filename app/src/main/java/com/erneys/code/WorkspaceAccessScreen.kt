package com.erneys.code

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable internal fun DevelopmentPolicy.label() = when (this) {
    DevelopmentPolicy.MANUAL -> t("Manual", "Elle onay")
    DevelopmentPolicy.TRUSTED -> t("Trusted", "Güvenilen")
    DevelopmentPolicy.AUTONOMOUS -> t("Autonomous", "Otonom")
}

@Composable internal fun AutoAction.label() = when (this) {
    AutoAction.ASK -> t("Ask", "Sor")
    AutoAction.INSPECT -> t("Inspect", "İncele")
    AutoAction.PLAN -> t("Plan", "Planla")
    AutoAction.AGENT -> t("Agent", "Ajan")
    AutoAction.REVIEW -> t("Review", "İnceleme")
    AutoAction.IMPORT -> t("Import", "İçe aktar")
}

@Composable internal fun PolicyEditor(vm: IdeModel, project: String, saved: WorkspacePolicy, close: () -> Unit) {
    val branch by vm.branch.collectAsStateWithLifecycle()
    val association by vm.association.collectAsStateWithLifecycle()
    var mode by rememberSaveable(saved) { mutableStateOf(saved.mode) }
    var allowDelete by rememberSaveable(saved) { mutableStateOf(saved.allowDelete) }
    var allowCommit by rememberSaveable(saved) { mutableStateOf(saved.allowCommit) }
    var allowPush by rememberSaveable(saved) { mutableStateOf(saved.allowPush) }
    var allowCi by rememberSaveable(saved) { mutableStateOf(saved.allowCi) }
    var allowWeb by rememberSaveable(saved) { mutableStateOf(saved.allowWeb) }
    var allowDefaultPush by rememberSaveable(saved) { mutableStateOf(saved.allowDefaultPush) }
    var allowExisting by rememberSaveable(saved) { mutableStateOf(saved.allowExistingChanges) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var requests by rememberSaveable(saved) { mutableStateOf(saved.inferenceRequests.toString()) }
    var minutes by rememberSaveable(saved) { mutableStateOf(saved.minutes.toString()) }
    var pushes by rememberSaveable(saved) { mutableStateOf(saved.pushes.toString()) }
    val slug = association?.slug.orEmpty()
    SheetColumn(t("Workspace permissions", "Çalışma alanı izinleri")) {
        if (project.isBlank()) Text(t("Open a project to change its execution policy.", "Yürütme politikasını değiştirmek için proje açın."))
        else {
            Text(listOf(project, slug, branch).filter(String::isNotBlank).joinToString(" · "), color = muted)
            Text(t("Saved policy applies to future Auto and Agent tasks on this scope.", "Kaydedilen izinler bu kapsamdaki sonraki Otomatik ve Ajan görevlerinde geçerlidir."), color = muted)
            TextButton(onClick = { mode = DevelopmentPolicy.TRUSTED; allowCommit = false; allowPush = false; allowDefaultPush = false }) {
                Text(t("Always allow local code edits", "Kod düzenlemeye sürekli izin ver"))
            }
            if (slug.isNotBlank() && branch.isNotBlank()) TextButton(onClick = {
                mode = DevelopmentPolicy.AUTONOMOUS; allowCommit = true; allowPush = true; allowCi = true
                allowDelete = true; allowDefaultPush = true; allowExisting = true
            }) { Text(t("Full scoped autonomy · edits, deletion, existing edits, commit and push", "Tam Otonom · yazma, silme, mevcut değişiklikler, commit ve push")) }
            if (slug.isNotBlank() && branch.isNotBlank()) Text(t("Only this repository, branch and connected account. No extra prompts for ordinary authorized edits. GitHub protection and unsaved editor changes still apply.", "Yalnızca bu depo, dal ve bağlı hesap. Normal yetkili işlemlerde ek onay yok. GitHub dal koruması ve kaydedilmemiş editör değişiklikleri korunur."), color = muted)
            DevelopmentPolicy.entries.forEach { value ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = value == mode, onClick = { mode = value },
                        enabled = value != DevelopmentPolicy.AUTONOMOUS || slug.isNotBlank() && branch.isNotBlank())
                    Text(value.label())
                }
            }
            if (mode == DevelopmentPolicy.MANUAL) Text(t("File changes remain proposals until approved.", "Dosya değişiklikleri onaylanana kadar öneri olarak kalır."))
            else {
                Text(t("Scoped edits are applied immediately with checkpoints.", "Kapsam içindeki düzenlemeler kontrol noktasıyla hemen uygulanır."))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowDelete, { allowDelete = it })
                    Text(t("Allow deletion and movement of regular files", "Normal dosyaların silinmesine ve taşınmasına izin ver"))
                }
            }
            if (mode == DevelopmentPolicy.AUTONOMOUS) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowCommit, { allowCommit = it; if (!it) allowPush = false })
                    Text(t("Commit task-owned changes", "Göreve ait değişiklikleri commit et"))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowPush, { allowPush = it }, enabled = allowCommit)
                    Text(t("Push to this unprotected branch", "Bu korumasız dala push et"))
                }
                if (allowCommit && allowPush) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowDefaultPush, { allowDefaultPush = it })
                    Text(t("Also authorize the default branch (no force push)", "Varsayılan dala da izin ver (force push yok)"))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowExisting, { allowExisting = it })
                    Text(t("Allow task-related saved existing edits to be adopted without per-file approval", "Görevle ilgili kaydedilmiş mevcut değişiklikleri dosya başına onaysız devral"))
                }
                if (saved.approvedChange != null) Text(t("Approved existing file: ", "Onaylı mevcut dosya: ") + saved.approvedChange.path, color = mint)
                TextButton(onClick = { vm.page.value = Page.GIT; close() }) { Text(t("Review and adopt existing edits", "Mevcut değişiklikleri incele ve devret")) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(allowCi, { allowCi = it }, enabled = slug.isNotBlank())
                Text(t("Allow GitHub repository, issues, pull requests and Actions inspection", "GitHub depo, issue, PR ve Actions incelemesine izin ver"))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(allowWeb, { allowWeb = it })
                Text(t("Web research (public HTTPS; search/URL approval)", "Web araştırması (herkese açık HTTPS; arama/adres onayı)"))
            }
            TextButton(onClick = { advanced = !advanced }) { Text(t("Task budgets / advanced", "Görev bütçeleri / gelişmiş")) }
            if (advanced) {
            if (mode == DevelopmentPolicy.AUTONOMOUS && allowPush) Input(pushes, { pushes = it }, t("Push budget per task", "Görev başına push bütçesi"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(requests == "0", { requests = if (it) "0" else "32" })
                Text(t("No model request limit", "Model istek sınırı olmasın"))
            }
            if (requests != "0") Input(requests, { requests = it }, t("Maximum inference requests", "En fazla model isteği"))
            Text(t("Unlimited requests can increase API cost. Time, spending, provider and security limits remain active. Set this before starting a task.",
                "Sınırsız istek API maliyetini artırabilir. Süre, harcama, sağlayıcı ve güvenlik sınırları geçerlidir. Göreve başlamadan ayarlayın."), color = muted)
            Input(minutes, { minutes = it }, t("Task time budget (1–120 minutes)", "Görev süre bütçesi (1–120 dakika)"))
            }
            Button(onClick = {
                vm.saveWorkspacePolicy(WorkspacePolicy(mode, slug, branch, allowDelete, mode == DevelopmentPolicy.AUTONOMOUS && allowCommit,
                    mode == DevelopmentPolicy.AUTONOMOUS && allowCommit && allowPush, requests.toInt(), minutes.toInt(), pushes.toInt(), allowCi,
                    allowDefaultPush = mode == DevelopmentPolicy.AUTONOMOUS && allowCommit && allowPush && allowDefaultPush,
                    approvedChange = saved.approvedChange, allowWeb = allowWeb,
                    allowExistingChanges = mode == DevelopmentPolicy.AUTONOMOUS && allowExisting))
                close()
            }, enabled = (requests.toIntOrNull() ?: -1) in 0..256 && (minutes.toIntOrNull() ?: 0) in 1..120 && (pushes.toIntOrNull() ?: 0) in 1..5) {
                Text(t("Save persistent permission for this scope", "Bu kapsam için sürekli izni kaydet"))
            }
        }
        TextButton(onClick = { vm.revokeSharing(); close() }) { Text(t("Revoke remembered provider sharing", "Kayıtlı sağlayıcı paylaşım izinlerini kaldır")) }
    }
}

@Composable internal fun RepositoryPicker(vm: IdeModel) {
    val repositories by vm.repositories.collectAsStateWithLifecycle()
    val local by vm.projectAssociations.collectAsStateWithLifecycle()
    val branches by vm.repositoryBranches.collectAsStateWithLifecycle()
    val working by vm.reading.collectAsStateWithLifecycle()
    val progress by vm.repositoryProgress.collectAsStateWithLifecycle()
    val account by vm.gitAccount.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf<RemoteRepository?>(null) }
    var selectedBranch by remember { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var globalSearch by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(account?.login) {
        if (account != null && repositories.isEmpty() && !working) vm.browseRepositories()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            Title(t("GitHub repositories", "GitHub depoları"),
                t("Open the default branch or choose a branch. Clones use shallow history; LFS files remain pointers.",
                    "Varsayılan dalı açın veya başka bir dal seçin. Sığ klonlama kullanılır, LFS dosyaları işaretçi olarak kalır."))
            Input(query, { query = it }, t("Search repositories or paste a GitHub link", "Depo arayın veya GitHub bağlantısı yapıştırın"))
            Controls {
                if (account == null) TextButton(onClick = { vm.page.value = Page.GITHUB }) { Text(t("Connect GitHub", "GitHub’a bağlan")) }
                TextButton(onClick = { globalSearch = false; query = ""; page = 1; vm.browseRepositories() }, enabled = !working) { Text(t("Refresh", "Yenile")) }
                TextButton(onClick = { globalSearch = true; vm.browseRepositories(query, 1) }, enabled = !working && query.isNotBlank() && !query.startsWith("https://")) { Text(t("Search all", "Tümünde ara")) }
                TextButton(onClick = { vm.browseRepositories("", --page) }, enabled = !globalSearch && page > 1 && !working) { Text(t("Previous", "Önceki")) }
                TextButton(onClick = { vm.browseRepositories("", ++page) }, enabled = !globalSearch && !working && repositories.size >= 30) { Text(t("Next", "Sonraki")) }
                if (query.startsWith("https://github.com/")) {
                    Button(onClick = { vm.importFromPrompt(query) }, enabled = !working) { Text(t("Open from link", "Bağlantıyı aç")) }
                }
            }
            if (progress.isNotBlank()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(progress, color = muted)
                TextButton(onClick = vm::cancelOperation) { Text(t("Cancel clone", "Klonlamayı iptal et")) }
            }
        }
        items(repositories.filter { query.isBlank() || it.slug.contains(query.trim(), true) || it.description.contains(query.trim(), true) },
            key = { it.slug }) { repo ->
            val existing = local.entries.firstOrNull { it.value.slug == repo.slug && it.value.branch == repo.defaultBranch }
            Block {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (repo.avatar.isNotBlank()) GitHubAvatar(repo.avatar)
                    Text(repo.slug, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(if (repo.privateRepository) t("Private", "Özel") else t("Public", "Herkese açık"), color = muted)
                }
                if (repo.description.isNotBlank()) Text(repo.description, color = muted)
                Text(listOf(repo.language, repo.defaultBranch, repo.updated.take(10)).filter(String::isNotBlank).joinToString(" · "), color = muted)
                Controls {
                    FilledTonalButton(onClick = { if (existing != null) vm.openProject(existing.key) else vm.importRepository(repo) },
                        enabled = !working) { Text(if (existing != null) t("Open local project", "Yerel projeyi aç") else t("Open project", "Projeyi aç")) }
                    TextButton(onClick = { chosen = repo; selectedBranch = repo.defaultBranch; vm.repositoryBranches(repo) },
                        enabled = !working) { Text(t("Choose branch", "Dal seç")) }
                }
            }
        }
    }
    chosen?.let { repo ->
        AlertDialog(onDismissRequest = { chosen = null }, title = { Text(repo.slug) }, text = {
            Column {
                Input(selectedBranch, { selectedBranch = it }, t("Branch name", "Dal adı"))
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items((listOf(repo.defaultBranch) + branches).filter(String::isNotBlank).distinct()) { branch ->
                        TextButton(onClick = { selectedBranch = branch }) { Text(branch) }
                    }
                }
            }
        }, confirmButton = {
            Button(onClick = { vm.importRepository(repo, selectedBranch); chosen = null }, enabled = selectedBranch.isNotBlank() && !working) {
                Text(t("Open project", "Projeyi aç"))
            }
        })
    }
}
