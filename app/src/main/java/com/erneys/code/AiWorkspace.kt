package com.erneys.code

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class AiSheet { HISTORY, ATTACH, MODE, MODEL, THINK, ARTIFACTS, MEMORY, PROJECT, PERMISSIONS, BROWSER }
internal fun AgentMode.isCodexMode() = this != AgentMode.ASK && this != AgentMode.AUTO
@Composable internal fun AgentMode.label() = when (this) {
    AgentMode.AUTO -> t("Auto", "Otomatik")
    AgentMode.ASK -> t("Ask", "Sor")
    AgentMode.PLAN -> t("Plan", "Planla")
    AgentMode.AGENT -> t("Agent", "Ajan")
    AgentMode.REVIEW -> t("Review", "İncele")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AiWorkspace(vm: IdeModel) {
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val conversation by vm.active.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val profiles by vm.allProfiles.collectAsStateWithLifecycle()
    val activeProfile by vm.selected.collectAsStateWithLifecycle()
    val catalogBusy by vm.reading.collectAsStateWithLifecycle()
    val cooldowns by vm.rateCooldowns.collectAsStateWithLifecycle()
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cooldowns) {
        do {
            clock = System.currentTimeMillis()
            if (cooldowns.values.none { it > clock }) break
            delay(1000)
        } while (true)
    }
    val roles by vm.roleProfiles.collectAsStateWithLifecycle()
    val fallback by vm.fallbackProfile.collectAsStateWithLifecycle()
    val project by vm.project.collectAsStateWithLifecycle()
    val prompt by vm.composer.collectAsStateWithLifecycle()
    val mode by vm.composerMode.collectAsStateWithLifecycle()
    val attachments by vm.pendingAttachments.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    val routing by vm.routing.collectAsStateWithLifecycle()
    val busy = working || routing
    val permission by vm.projectPolicy.collectAsStateWithLifecycle()
    val request by vm.authorization.collectAsStateWithLifecycle()
    val detected by vm.autoAction.collectAsStateWithLifecycle()
    val projects by vm.projects.collectAsStateWithLifecycle()
    val failed by vm.lastRequestFailed.collectAsStateWithLifecycle()
    val lastAgentState by vm.agentState.collectAsStateWithLifecycle()
    val agent by vm.agentConversation.collectAsStateWithLifecycle()
    val liveAgent by vm.agentLive.collectAsStateWithLifecycle()
    val streamed by vm.response.collectAsStateWithLifecycle()
    val streamSequence by vm.streamingSequence.collectAsStateWithLifecycle()
    val reportRevision by vm.reportRevision.collectAsStateWithLifecycle()
    val phase by vm.requestPhase.collectAsStateWithLifecycle()
    val agentText by vm.agentText.collectAsStateWithLifecycle()
    val changes by vm.changes.collectAsStateWithLifecycle()
    val checkpoints by vm.checkpointList.collectAsStateWithLifecycle()
    val audit by vm.projectAudit.collectAsStateWithLifecycle()
    val logs by vm.textOutput.collectAsStateWithLifecycle()
    var overrideProfile by rememberSaveable { mutableStateOf("") }
    val profile = profiles.firstOrNull { it.id == overrideProfile }
        ?: (if (mode.isCodexMode()) profiles.firstOrNull { it.id == roles[mode] } else null) ?: activeProfile
    val cooldown = (((profile?.let { cooldowns[vm.rateKey(it)] } ?: 0L) - clock + 999) / 1000).coerceAtLeast(0)
    var sheet by rememberSaveable { mutableStateOf<AiSheet?>(null) }
    var ideasOpen by remember { mutableStateOf(false) }
    val generatedIdeas by vm.ideaGeneration.collectAsStateWithLifecycle()
    var ideaProfile by remember { mutableStateOf<ProviderProfile?>(null) }
    var teamConfirm by remember { mutableStateOf(false) }
    val team by vm.teamProgress.collectAsStateWithLifecycle()
    if (ideasOpen && request == null) IdeaOrbitDialog(generatedIdeas, ideaProfile?.settings?.model.orEmpty(),
        onRefill = { excluded -> vm.generateIdeas(ideaProfile, excluded) },
        onClose = { ideasOpen = false; vm.clearIdeas() }, onChoose = { idea ->
            vm.changeComposer(idea); ideasOpen = false; vm.clearIdeas()
        })
    if (teamConfirm) AlertDialog(onDismissRequest = { teamConfirm = false }, title = { Text(t("Agent team", "Ajan ekibi")) },
        text = { Text(t("Run three independent model requests with Architect, Reviewer and Tester. Uses your provider credits; no automatic writes.", "Mimar, İnceleme ve Test ajanları üç ayrı model isteği çalıştırır. Sağlayıcı kredisi kullanılır; otomatik yazma yapılmaz.")) },
        confirmButton = { Button(onClick = { teamConfirm = false; vm.runAgentTeam(prompt, profile) }) { Text(t("Start team", "Ekibi başlat")) } },
        dismissButton = { TextButton(onClick = { teamConfirm = false }) { Text(t("Cancel", "İptal")) } })
    var menu by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var archive by rememberSaveable { mutableStateOf(false) }
    var moments by rememberSaveable { mutableStateOf(false) }
    var rename by remember { mutableStateOf<String?>(null) }
    var think by rememberSaveable { mutableStateOf<String?>(null) }
    var edit by rememberSaveable { mutableStateOf<Long?>(null) }
    var image by remember { mutableStateOf<Attachment?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentMessages = messages.filter { it.conversationId == conversation?.id }
    val visible = if (moments) currentMessages.filter(Message::bookmarked) else currentMessages
    val showingAgent = liveAgent && agent == conversation?.id && agent.isNotBlank() && !moments
    var followLatest by remember(conversation?.id) { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) followLatest = false }
    LaunchedEffect(list.canScrollForward, dragged) { if (!list.canScrollForward && !dragged) followLatest = true }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::attach) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::attach) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        vm.finishCamera(success, cameraUri.takeIf(String::isNotBlank)?.let(Uri::parse)); cameraUri = ""
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importConversation) }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) conversation?.let { vm.exportConversation(it, uri, false) }
    }
    val exportMd = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) conversation?.let { vm.exportConversation(it, uri, true) }
    }
    val missingVision = attachments.any(Attachment::image) && (profile?.settings?.canAttachImages() != true || mode.isCodexMode())
    val canImport = mode == AgentMode.AUTO && routeObvious(prompt, project.isNotBlank(), null) == AutoAction.IMPORT
    val supported = canImport || profile != null && profile.settings.model.isNotBlank() &&
        (!mode.isCodexMode() || project.isNotBlank() && CodexRuntime.compatible(profile.settings))
    val readyFallback = profile?.let { vm.availableFallback(it, mode.isCodexMode() || mode == AgentMode.AUTO && project.isNotBlank(), attachments.any(Attachment::image), clock) }
    val levels = profile?.settings?.reasoningOptions().orEmpty()
    LaunchedEffect(profile?.id, profile?.settings?.model) { think = null }
    LaunchedEffect(conversation?.id, visible.size, visible.lastOrNull()?.body?.length, showingAgent, agentText.length, streamed.length, busy, followLatest, reportRevision) {
        if (followLatest && !dragged) {
            withFrameNanos { }
            val end = list.layoutInfo.totalItemsCount - 1
            if (end >= 0) list.scrollToItem(end)
        }
    }

    fun send(value: String, revision: Long? = null, existing: Boolean = false, extras: List<Attachment> = attachments) {
        val effort = think?.takeIf { it in levels }.orEmpty()
        val configured = if (think == null) profile else profile?.let { it.copy(settings = it.settings.copy(reasoning = effort)) }
        followLatest = true
        moments = false
        vm.submit(value, mode, configured, extras, revision, existing)
        edit = null
    }

    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Column(Modifier.fillMaxSize()) {
        if (!keyboardVisible) Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { sheet = AiSheet.HISTORY }) { Icon(Icons.Outlined.List, t("Conversation history", "Sohbet geçmişi")) }
            Column(Modifier.weight(1f)) {
                Text(conversation?.title ?: t("New conversation", "Yeni sohbet"), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(listOf(project, profile?.settings?.model.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
                    .ifBlank { t("Choose a provider to start", "Başlamak için sağlayıcı seçin") },
                    color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            IconButton(onClick = { vm.conversation() }, enabled = !busy) { Icon(Icons.Outlined.Add, t("New conversation", "Yeni sohbet")) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, t("Conversation actions", "Sohbet işlemleri")) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(t("Web research & downloads", "Web araştırma ve indirmeler")) }, onClick = { menu = false; sheet = AiSheet.BROWSER })
                    DropdownMenuItem(text = { Text(t("Import conversation", "Sohbeti içe aktar")) }, onClick = {
                        menu = false; importer.launch(arrayOf("application/json", "text/plain"))
                    }, enabled = !busy)
                    DropdownMenuItem(text = { Text(if (moments) t("All messages", "Tüm mesajlar") else t("Important moments", "Önemli anlar")) },
                        onClick = { menu = false; moments = !moments })
                    DropdownMenuItem(text = { Text(t("Memory & summaries", "Bellek ve özetler")) }, onClick = { menu = false; sheet = AiSheet.MEMORY })
                    if (mode.isCodexMode() && prompt.isNotBlank() && attachments.isEmpty() && supported) {
                        val resume = t("Resume a prior Codex session", "Önceki Codex oturumunu sürdür")
                        val question = t("Resume the saved workspace session on ${profile?.name.orEmpty()}?", "${profile?.name.orEmpty()} sağlayıcısındaki kayıtlı çalışma alanı oturumu sürdürülsün mü?")
                        DropdownMenuItem(text = { Text(resume) }, enabled = !busy, onClick = {
                            menu = false
                            confirm = question to { vm.resumeAgent(prompt, mode, profile) }
                        })
                    }
                    val current = conversation
                    if (current != null) {
                        DropdownMenuItem(text = { Text(t("Rename", "Yeniden adlandır")) }, onClick = { menu = false; rename = current.title }, enabled = !busy)
                        DropdownMenuItem(text = { Text(if (current.pinned) t("Unpin", "Sabitlemeyi kaldır") else t("Pin conversation", "Sohbeti sabitle")) },
                            onClick = { menu = false; vm.editConversation(current.copy(pinned = !current.pinned)) }, enabled = !busy)
                        DropdownMenuItem(text = { Text(if (current.archived) t("Unarchive", "Arşivden çıkar") else t("Archive", "Arşivle")) },
                            onClick = { menu = false; vm.editConversation(current.copy(archived = !current.archived)) }, enabled = !busy)
                        DropdownMenuItem(text = { Text(t("Export JSON", "JSON dışa aktar")) }, onClick = { menu = false; exportJson.launch("conversation.json") })
                        DropdownMenuItem(text = { Text(t("Export Markdown", "Markdown dışa aktar")) }, onClick = { menu = false; exportMd.launch("conversation.md") })
                        val question = t("Permanently delete this conversation?", "Bu sohbet kalıcı olarak silinsin mi?")
                        DropdownMenuItem(text = { Text(t("Delete", "Sil"), color = MaterialTheme.colorScheme.error) }, onClick = {
                            menu = false; confirm = question to { vm.deleteConversation(current) }
                        }, enabled = !busy)
                    }
                }
            }
        }
        if (!keyboardVisible) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { sheet = AiSheet.PROJECT }, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text(project.ifBlank { t("Choose project", "Proje seç") } + " ▾", maxLines = 1)
            }
            TextButton(onClick = { sheet = AiSheet.PERMISSIONS }, enabled = !busy) { Text(permission.mode.label()) }
            if (mode == AgentMode.AUTO && detected != null) Text(detected?.label().orEmpty(), color = muted,
                style = MaterialTheme.typography.labelSmall)
        }
        if (!keyboardVisible) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { ideaProfile = profile; ideasOpen = true; vm.generateIdeas(profile, reset = true) }, enabled = !busy && profile != null) { Text(t("✦ Suggest", "✦ Öner")) }
            TextButton(onClick = { teamConfirm = true }, enabled = !busy && prompt.isNotBlank() && profile != null) { Text(t("Agent team", "Ajan ekibi")) }
        }
        if (team.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            team.forEach { worker ->
                Column(Modifier.weight(1f)) {
                    Text(t(worker.role.en, worker.role.tr), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    Text(worker.status, color = mint, style = MaterialTheme.typography.labelSmall)
                    if (worker.status == "running") LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        HorizontalDivider(color = border)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (visible.isEmpty() && !busy) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(color = surface, shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Outlined.Face, null, tint = mint, modifier = Modifier.padding(13.dp).size(26.dp))
                }
                Text(if (moments) t("No bookmarked messages", "Yer işaretli mesaj yok") else t("What are you working on?", "Ne üzerinde çalışıyorsunuz?"),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(if (moments) t("Bookmark a message from its menu.", "Mesaj menüsünden yer işareti ekleyin.")
                    else t("Ask a question or hand a task to Codex.", "Bir soru sorun veya Codex’e görev verin."), color = muted)
                if (profile == null && !moments) FilledTonalButton(onClick = { vm.page.value = Page.SETTINGS }) {
                    Text(t("Set up provider", "Sağlayıcı ayarla"))
                }
            }
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                items(visible, key = { it.sequence }) { item ->
                    if (item.role == "assistant" && item.execution.isNotBlank()) {
                        val report by produceState<AgentReport?>(null, item.sequence, reportRevision) { value = vm.reportFor(item) }
                        report?.let { saved ->
                            val canContinue = !busy && item == visible.lastOrNull() &&
                                saved.state in setOf("cancelled", "failed", "budget_paused", "timed_out", "unverified", "recovery_pending")
                            val resumeMode = runCatching { AgentMode.valueOf(item.execution) }.getOrDefault(AgentMode.AGENT)
                            SavedAgentReport(saved, download = { vm.downloadAgentTrace(saved) },
                                continueTask = if (canContinue) ({ vm.resumeAgent("devam", resumeMode) }) else null)
                        }
                    }
                    MessageRow(item, { image = it }, { vm.bookmark(item) }, {
                        vm.changeComposer(item.body); vm.composerMode.value = AgentMode.ASK; edit = item.sequence
                    }, {
                        val last = messages.lastOrNull { it.sequence < item.sequence && it.role == "user" }
                        if (last != null) send(last.body, item.sequence, true, attachmentList(last.attachments))
                    }, busy, item.role == "assistant" && item == visible.lastOrNull() && item.execution.isBlank() && mode in setOf(AgentMode.ASK, AgentMode.AUTO) && profile != null,
                        liveText = streamed.takeIf { item.sequence == streamSequence && it.isNotEmpty() })
                }
                if (showingAgent) item("live-timeline") {
                    AgentTimeline(vm) { sheet = AiSheet.ARTIFACTS }
                    if (agentText.isNotBlank()) StreamingResponseBody(agentText, live = true) { ResponseBody(it) }
                }
                else if (busy && !moments && streamed.isBlank()) item("thinking") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                        Text(if (phase == "routing") t("Understanding request…", "İstek değerlendiriliyor…") else t("Thinking · preparing a response…", "Düşünüyor · yanıt hazırlanıyor…"), color = muted)
                    }
                }
                item("conversation-end") { Spacer(Modifier.height(1.dp)) }
            }
            if (list.canScrollForward) SmallFloatingActionButton(onClick = {
                followLatest = true
                scope.launch { val end = list.layoutInfo.totalItemsCount - 1; if (end >= 0) list.scrollToItem(end) }
            }, modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp), containerColor = raised) {
                Icon(Icons.Outlined.KeyboardArrowDown, t("Jump to latest", "Son mesaja git"))
            }
        }
        AnimatedVisibility(!busy && changes.isNotEmpty() && project.isNotBlank()) {
            TextButton(onClick = { sheet = AiSheet.ARTIFACTS }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(t("Review ${changes.size} pending changes", "${changes.size} bekleyen değişikliği incele"))
            }
        }
        AnimatedVisibility(failed && !busy) {
            TextButton(onClick = vm::retryLast, enabled = cooldown == 0L || readyFallback != null, modifier = Modifier.padding(horizontal = 12.dp)) { Text(if (lastAgentState == "budget_paused") t("Continue with new request budget", "Yeni istek bütçesiyle devam et") else t("Retry last request", "Son isteği yeniden dene")) }
        }
        if (!keyboardVisible && visible.isEmpty() && !busy) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            TextButton(onClick = { sheet = AiSheet.BROWSER }) { Text(t("Web research", "Web araştırma")) }
            if (project.isNotBlank()) TextButton(onClick = { sheet = AiSheet.PERMISSIONS }) { Text(t("Agent permissions", "Ajan izinleri")) }
        }
        if (cooldown > 0 && !canImport) Text(if (readyFallback != null) t("Next request uses fallback: ${readyFallback.name}", "Sonraki istek yedek sağlayıcıyı kullanır: ${readyFallback.name}") else t("Provider rate limit · retry in ${cooldown}s or switch models", "Sağlayıcı kotası · ${cooldown} sn sonra deneyin veya model değiştirin"),
            color = mint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp))
        Composer(prompt, vm::changeComposer, mode, busy, supported && !catalogBusy && (cooldown == 0L || canImport || readyFallback != null) && !missingVision && (prompt.isNotBlank() || attachments.isNotEmpty()),
            think, levels.isNotEmpty(), profile?.settings?.model.orEmpty(), attachments, { sheet = AiSheet.ATTACH }, { sheet = AiSheet.MODE },
            { sheet = AiSheet.MODEL }, { sheet = AiSheet.THINK }, vm::removeAttachment, { image = it }, vm::stop,
            { send(prompt.ifBlank { if (attachments.any(Attachment::image)) "Describe the attached image." else "Review the attached context." }, edit) })
        if (missingVision) Text(t("Photos need Ask mode and a vision-enabled profile.", "Fotoğraflar için Sor modu ve görsel destekli profil gerekir."),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp))
        else if (mode.isCodexMode() && !supported) Text(t("Choose a Codex-compatible profile and open a project.", "Codex uyumlu bir profil seçip proje açın."),
            color = muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp))
        if (edit != null) TextButton(onClick = { edit = null; vm.changeComposer("") }) { Text(t("Cancel editing", "Düzenlemeyi iptal et")) }
    }

    sheet?.let { state -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = surface) {
        when (state) {
            AiSheet.PROJECT -> SheetColumn(t("Projects", "Projeler")) {
                projects.forEach { name ->
                    SheetChoice(name, null, project == name) { vm.openProject(name, Page.CHAT); sheet = null }
                }
                TextButton(onClick = { vm.page.value = Page.REPOSITORIES; sheet = null }) { Text(t("Open a GitHub repository", "GitHub deposu aç")) }
            }
            AiSheet.PERMISSIONS -> PolicyEditor(vm, project, permission) { sheet = null }
            AiSheet.BROWSER -> BrowserPanel(vm)
            AiSheet.HISTORY -> Column(Modifier.padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Title(t("Conversation history", "Sohbet geçmişi")) }
                    TextButton(onClick = { vm.conversation(); sheet = null }, enabled = !busy) { Text(t("+ New", "+ Yeni")) }
                }
                Input(search, { search = it }, t("Search conversations", "Sohbetlerde ara"))
                TextButton(onClick = { archive = !archive }) { Text(if (archive) t("Show active", "Etkin sohbetleri göster") else t("Show archived", "Arşivi göster")) }
                LazyColumn(Modifier.heightIn(max = 415.dp)) {
                    items(conversations.filter { it.archived == archive && (it.title.contains(search, true) || it.project.orEmpty().contains(search, true)) }, key = { it.id }) { entry ->
                        ListItem(headlineContent = { Text(entry.title) }, supportingContent = { Text(entry.project ?: t("General chat", "Genel sohbet"), color = muted) },
                            leadingContent = if (entry.pinned) ({ Icon(Icons.Outlined.Star, null, tint = mint) }) else null,
                            modifier = Modifier.clickable(enabled = !busy) { vm.selectConversation(entry); sheet = null })
                    }
                }
            }
            AiSheet.MODE -> SheetColumn(t("Mode", "Mod")) {
                AgentMode.entries.forEach { choice ->
                    val details = when (choice) {
                        AgentMode.AUTO -> t("Route the request automatically", "İsteği otomatik yönlendir")
                        AgentMode.ASK -> t("Questions and explanations", "Sorular ve açıklamalar")
                        AgentMode.PLAN -> t("Inspect and draft a plan", "İncele ve plan hazırla")
                        AgentMode.AGENT -> t("Run Codex tools and propose changes", "Codex araçlarını çalıştır ve değişiklik öner")
                        AgentMode.REVIEW -> t("Review source and Git changes", "Kaynak kodu ve Git değişikliklerini incele")
                    }
                    SheetChoice(choice.label(), details, mode == choice) { vm.composerMode.value = choice; sheet = null }
                }
            }
            AiSheet.MODEL -> SheetColumn(t("Provider and model", "Sağlayıcı ve model")) {
                var browsing by rememberSaveable { mutableStateOf(profile?.id.orEmpty()) }
                val entry = profiles.firstOrNull { it.id == browsing } ?: profile ?: profiles.firstOrNull()
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    profiles.sortedByDescending { it.id == profile?.id }.forEach { provider ->
                        FilterChip(selected = provider.id == entry?.id, onClick = {
                            browsing = provider.id
                            if (provider.catalog.isEmpty() && !catalogBusy) vm.models(provider)
                        }, label = { Text(provider.name, maxLines = 1) })
                    }
                }
                entry?.let { current ->
                    if (current.settings.model.isNotBlank()) TextButton(onClick = {
                        overrideProfile = current.id; sheet = null
                    }, enabled = !catalogBusy) { Text(t("Use current: ${current.settings.model}", "Mevcut modeli kullan: ${current.settings.model}")) }
                    ModelCatalogList(current, catalogBusy, { vm.models(current) },
                        { model -> vm.chooseModel(current, model); overrideProfile = current.id; sheet = null },
                        { model -> vm.favoriteModel(current, model) })
                }
                TextButton(onClick = { sheet = null; vm.page.value = Page.SETTINGS }) { Text(t("Manage providers", "Sağlayıcıları yönet")) }
            }
            AiSheet.THINK -> SheetColumn(t("Reasoning effort", "Akıl yürütme düzeyi")) {
                if (profile?.settings?.provider == Provider.CUSTOM) Text(t("Custom endpoint: levels are experimental unless documented by the provider. Default uses the profile setting.", "Özel adres: sağlayıcı belgelememişse seviyeler deneyseldir. Varsayılan, profil ayarını kullanır."), color = muted)
                SheetChoice(t("Use profile setting", "Profil ayarını kullan"), null, think == null) { think = null; sheet = null }
                (listOf("") + levels).forEach { level ->
                    val caption = when (level) {
                        "low" -> t("Low", "Düşük")
                        "medium" -> t("Medium", "Orta")
                        "high" -> t("High", "Yüksek")
                        "xhigh" -> t("Extra high", "Çok yüksek")
                        else -> t("Automatic (omit parameter)", "Otomatik (parametre gönderme)")
                    }
                    SheetChoice(caption, null, think == level) { think = level; sheet = null }
                }
            }
            AiSheet.ATTACH -> {
                val cameraFailure = t("A camera app is unavailable.", "Kamera uygulaması kullanılamıyor.")
                AttachmentPicker(vm, project, logs,
                    openGallery = { sheet = null; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    openCamera = {
                        sheet = null
                        runCatching { val uri = vm.captureUri(); cameraUri = uri.toString(); camera.launch(uri) }.onFailure { vm.notice(cameraFailure) }
                    }, openFile = { sheet = null; document.launch(arrayOf("*/*")) }, close = { sheet = null })
            }
            AiSheet.ARTIFACTS -> SheetColumn(t("Proposed changes", "Önerilen değişiklikler")) {
                val applyAll = t("Apply all proposed files with checkpoints?", "Önerilen tüm dosyalar kontrol noktasıyla uygulansın mı?")
                Row {
                    TextButton(onClick = { confirm = applyAll to { vm.applyChanges(changes) } }, enabled = changes.isNotEmpty() && !busy) { Text(t("Accept all", "Tümünü kabul et")) }
                    TextButton(onClick = { vm.reject(changes) }, enabled = changes.isNotEmpty() && !busy) { Text(t("Reject all", "Tümünü reddet")) }
                }
                changes.forEach { change ->
                    var expanded by remember(change.path) { mutableStateOf(false) }
                    val approve = t("Apply changes to ${change.path}?", "${change.path} dosyasına değişiklikler uygulansın mı?")
                    Block {
                        Text(change.path, fontFamily = mono)
                        AnimatedVisibility(expanded) { DiffText(change.before.orEmpty(), change.after.orEmpty()) }
                        Row {
                            TextButton(onClick = { expanded = !expanded }) { Text(t("Diff", "Fark")) }
                            TextButton(onClick = { confirm = approve to { vm.applyChanges(listOf(change)) } }, enabled = !busy) { Text(t("Accept", "Kabul et")) }
                            TextButton(onClick = { vm.reject(listOf(change)) }, enabled = !busy) { Text(t("Reject", "Reddet")) }
                        }
                    }
                }
                TextButton(onClick = vm::loadProjectAudit, enabled = project.isNotBlank() && !busy) {
                    Text(t("Load task audit log", "Görev denetim günlüğünü yükle"))
                }
                if (audit.isNotBlank()) SelectionContainer {
                    Text(audit, fontFamily = mono, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = vm::checkpoints, enabled = project.isNotBlank()) { Text(t("Load checkpoints", "Kontrol noktalarını yükle")) }
                checkpoints.forEach { checkpoint ->
                    val question = t("Restore this checkpoint?", "Bu kontrol noktası geri yüklensin mi?")
                    TextButton(onClick = { confirm = question to { vm.restore(checkpoint) } }) { Text(t("Restore", "Geri yükle") + " " + checkpoint.id.take(8)) }
                }
            }
            AiSheet.MEMORY -> {
                val summary = t("Summarize this conversation. Separate decisions, completed tasks and unresolved issues.",
                    "Bu sohbeti özetle. Kararları, tamamlanan işleri ve açık konuları ayır.")
                val handoff = t("Write a project handoff with requirements, relevant files and next steps.",
                    "Gereksinimler, ilgili dosyalar ve sonraki adımlarla bir proje devir notu hazırla.")
                SheetColumn(t("Memory & summaries", "Bellek ve özetler")) {
                    Text(t("Summary requests use API tokens. Review a draft before saving it.", "Özet istekleri API kotası kullanır. Taslağı kaydetmeden önce inceleyin."), color = muted)
                    TextButton(onClick = { vm.changeComposer(summary); vm.composerMode.value = AgentMode.ASK; sheet = null }) { Text(t("Draft summary", "Özet taslağı hazırla")) }
                    TextButton(onClick = { vm.changeComposer(handoff); vm.composerMode.value = AgentMode.ASK; sheet = null }) { Text(t("Draft handoff", "Devir notu taslağı hazırla")) }
                    if (project.isNotBlank()) {
                        var memory by rememberSaveable { mutableStateOf("") }
                        val loaded by vm.projectMemory.collectAsStateWithLifecycle()
                        LaunchedEffect(project) { vm.loadProjectMemory() }
                        LaunchedEffect(loaded) { memory = loaded }
                        Input(memory, { memory = it }, t("Project memory", "Proje belleği"), multiline = true)
                        TextButton(onClick = { memory = messages.lastOrNull { it.role == "assistant" }?.body.orEmpty() }) { Text(t("Use last answer as draft", "Son yanıtı taslak olarak al")) }
                        Button(onClick = { vm.memory(memory); sheet = null }) { Text(t("Save to project memory", "Proje belleğine kaydet")) }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(12.dp))
    } }
    rename?.let { name ->
        AlertDialog(onDismissRequest = { rename = null }, title = { Text(t("Rename conversation", "Sohbeti yeniden adlandır")) },
            text = { Input(name, { rename = it }, t("Title", "Başlık")) },
            confirmButton = { Button(onClick = { conversation?.let { vm.editConversation(it.copy(title = name.trim().take(200))) }; rename = null },
                enabled = name.isNotBlank()) { Text(t("Save", "Kaydet")) } })
    }
    image?.let { PhotoPreview(vm.attachmentStore.file(it), it.name) { image = null } }
    request?.let { needed ->
        val scopes = needed.scopes.map { scope -> when (scope) {
            SharingData.CHAT -> t("messages", "mesajlar")
            SharingData.WORKSPACE -> t("workspace files and task context", "çalışma alanı dosyaları ve görev bağlamı")
            SharingData.ATTACHMENTS -> t("selected attachments", "seçili ekler")
            SharingData.CI -> t("GitHub Actions logs", "GitHub Actions günlükleri")
        } }.joinToString(", ")
        AlertDialog(onDismissRequest = { vm.resolveSharing(null) },
            title = { Text(t("Authorize ${needed.provider}", "${needed.provider} için izin ver")) },
            text = {
                Column {
                    Text(t("Allow sharing $scopes with this provider?", "$scopes bu sağlayıcıyla paylaşılsın mı?"))
                    TextButton(onClick = { vm.resolveSharing(SharingScope.EACH_REQUEST) }) { Text(t("Allow this request", "Yalnızca bu isteğe izin ver")) }
                    if (project.isNotBlank()) TextButton(onClick = { vm.resolveSharing(SharingScope.PROJECT) }) { Text(t("Always allow for this project/provider", "Bu proje ve sağlayıcı için sürekli izin ver")) }
                }
            },
            confirmButton = { Button(onClick = { vm.resolveSharing(SharingScope.CONVERSATION) }) { Text(t("Trust conversation", "Bu sohbete güven")) } },
            dismissButton = { TextButton(onClick = { vm.resolveSharing(null) }) { Text(t("Cancel", "İptal")) } })
    }
    confirm?.let { (text, action) -> Confirm(text, { confirm = null }, action) }
}

@Composable private fun Composer(prompt: String, update: (String) -> Unit, mode: AgentMode, busy: Boolean, ready: Boolean,
    think: String?, canThink: Boolean, modelName: String, attachments: List<Attachment>, onAttach: () -> Unit, onMode: () -> Unit, onModel: () -> Unit,
    onThink: () -> Unit, onRemove: (Attachment) -> Unit, onPreview: (Attachment) -> Unit, onStop: () -> Unit, onSend: () -> Unit) {
    Surface(color = surface, shape = RoundedCornerShape(19.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
        Column(Modifier.animateContentSize().padding(start = 10.dp, end = 9.dp, top = 10.dp, bottom = 3.dp)) {
            AnimatedVisibility(attachments.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(attachments, key = { it.id }) { entry ->
                        InputChip(selected = false, onClick = { if (entry.image) onPreview(entry) },
                            label = { Text("${entry.name.take(20)} · ${(entry.bytes + 1023) / 1024} KB", maxLines = 1) },
                            trailingIcon = { Icon(Icons.Outlined.Close, t("Remove attachment", "Eki kaldır"), Modifier.size(22.dp).clickable { onRemove(entry) }) })
                    }
                }
            }
            BasicTextField(prompt, update, Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink), minLines = 1, maxLines = 5,
                cursorBrush = SolidColor(mint), decorationBox = { inner ->
                    Box { if (prompt.isBlank()) Text(t("Write a message", "Mesaj yazın"), color = muted, style = MaterialTheme.typography.bodyLarge); inner() }
                })
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onAttach, enabled = !busy, modifier = Modifier.size(41.dp)) {
                    Icon(Icons.Outlined.Add, t("Attach or add project context", "Ek veya proje bağlamı ekle"), tint = muted)
                }
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onMode, enabled = !busy, contentPadding = PaddingValues(horizontal = 5.dp)) { Text(mode.label() + " ▾") }
                    TextButton(onClick = onModel, enabled = !busy, contentPadding = PaddingValues(horizontal = 5.dp)) {
                        Text(modelName.substringAfterLast('/').ifBlank { t("Model", "Model") }.take(24) + " ▾", maxLines = 1)
                    }
                    if (canThink) TextButton(onClick = onThink, enabled = !busy, contentPadding = PaddingValues(horizontal = 5.dp)) {
                        Text(when (think) {
                            "low" -> t("Low", "Düşük")
                            "medium" -> t("Medium", "Orta")
                            "high" -> t("High", "Yüksek")
                            "xhigh" -> t("Extra high", "Çok yüksek")
                            else -> t("Think", "Düşün")
                        } + " ▾", maxLines = 1)
                    }
                }
                FilledIconButton(onClick = if (busy) onStop else onSend, enabled = busy || ready, modifier = Modifier.size(40.dp)) {
                    AnimatedContent(targetState = busy, label = "send-stop") { working ->
                        Icon(if (working) Icons.Outlined.Close else Icons.Outlined.Send, if (working) t("Stop", "Durdur") else t("Send", "Gönder"), Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable private fun MessageRow(item: Message, onPreview: (Attachment) -> Unit, bookmark: () -> Unit,
    edit: () -> Unit, regenerate: () -> Unit, busy: Boolean, canRegenerate: Boolean, liveText: String? = null) {
    val user = item.role == "user"
    var menu by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!user) Text(item.execution.takeIf(String::isNotBlank)?.let { runCatching { AgentMode.valueOf(it) }.getOrNull()?.label() }
                ?: t("Assistant", "Asistan"), color = muted, style = MaterialTheme.typography.labelMedium)
            if (item.bookmarked) Icon(Icons.Outlined.Star, null, Modifier.size(15.dp), tint = mint)
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.MoreVert, t("Message actions", "Mesaj işlemleri"), Modifier.size(16.dp), tint = muted)
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(t("Copy message", "Mesajı kopyala")) }, onClick = { menu = false; clipboard.setText(AnnotatedString(item.body)) })
                    DropdownMenuItem(text = { Text(if (item.bookmarked) t("Remove bookmark", "Yer işaretini kaldır") else t("Bookmark", "Yer işareti ekle")) },
                        onClick = { menu = false; bookmark() }, enabled = !busy)
                    if (user && item.execution.isBlank()) DropdownMenuItem(text = { Text(t("Edit and resend", "Düzenle ve yeniden gönder")) },
                        onClick = { menu = false; edit() }, enabled = !busy)
                    if (canRegenerate) DropdownMenuItem(text = { Text(t("Regenerate", "Yeniden oluştur")) }, onClick = { menu = false; regenerate() }, enabled = !busy)
                }
            }
        }
        if (user) Surface(color = raised, shape = RoundedCornerShape(15.dp)) {
            SelectionContainer { Text(item.body, Modifier.padding(11.dp), style = MaterialTheme.typography.bodyMedium) }
        } else StreamingResponseBody(liveText ?: item.body, live = liveText != null) { ResponseBody(it) }
        val files = remember(item.attachments) { attachmentList(item.attachments) }
        files.forEach { entry ->
            TextButton(onClick = { onPreview(entry) }, enabled = entry.image) {
                Text("${entry.name} · ${entry.mime} · ${(entry.bytes + 1023) / 1024} KB", style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable private fun ResponseBody(text: String) {
    val fence = 96.toChar().toString().repeat(3)
    val segments = remember(text) { text.split(fence) }
    val clipboard = LocalClipboardManager.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEachIndexed { index, segment ->
            if (index % 2 == 0) { if (segment.isNotBlank()) Markdown(segment) }
            else {
                val language = segment.substringBefore('\n').take(24)
                val code = segment.substringAfter('\n', segment).trimEnd()
                var expanded by remember(code) { mutableStateOf(false) }
                val hasExtra = remember(code) { code.lineSequence().take(13).count() > 12 }
                Block {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(language.ifBlank { t("Code", "Kod") }, color = mint, fontFamily = mono, modifier = Modifier.weight(1f))
                        TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text(t("Copy code", "Kodu kopyala")) }
                    }
                    val excerpt = if (expanded) code.take(60_000) else code.lineSequence().take(12).joinToString("\n")
                    val formatted = remember(excerpt) { highlightCode(excerpt) }
                    SelectionContainer { Text(formatted, fontFamily = mono, style = MaterialTheme.typography.bodySmall) }
                    if (hasExtra) TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) t("Show less", "Daha az göster") else t("Expand code", "Kodu genişlet"))
                    }
                }
            }
        }
    }
}

@Composable internal fun SheetColumn(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) { Title(title); content() }
}

@Composable private fun SheetChoice(label: String, details: String?, selected: Boolean, select: () -> Unit) {
    ListItem(headlineContent = { Text(label) }, supportingContent = details?.let { { Text(it) } },
        trailingContent = if (selected) ({ Icon(Icons.Outlined.Check, null, tint = mint) }) else null,
        colors = ListItemDefaults.colors(containerColor = if (selected) raised else surface), modifier = Modifier.clickable(onClick = select))
}

@Composable private fun AttachmentPicker(vm: IdeModel, project: String, logs: String,
    openGallery: () -> Unit, openCamera: () -> Unit, openFile: () -> Unit, close: () -> Unit) {
    var path by rememberSaveable { mutableStateOf("") }
    var snippet by rememberSaveable { mutableStateOf("") }
    SheetColumn(t("Add to message", "Mesaja ekle")) {
        SheetChoice(t("Photo gallery", "Fotoğraf galerisi"), "PNG · JPEG · WebP", false, openGallery)
        SheetChoice(t("Camera", "Kamera"), null, false, openCamera)
        SheetChoice(t("Choose a file", "Dosya seç"), t("Text, data and source files", "Metin, veri ve kaynak dosyaları"), false, openFile)
        if (project.isNotBlank()) {
            Input(path, { path = it }, t("Project-relative path", "Projeye göre dosya yolu"))
            Row {
                TextButton(onClick = { vm.attachProjectFile(path, false); close() }, enabled = path.isNotBlank()) { Text(t("Attach file", "Dosya ekle")) }
                TextButton(onClick = { vm.attachProjectFile(path, true); close() }) { Text(t("Folder listing", "Klasör listesi")) }
                TextButton(onClick = { vm.attachDiff(); close() }) { Text(t("Git diff", "Git farkı")) }
            }
        }
        Input(snippet, { snippet = it }, t("Paste code snippet", "Kod parçası yapıştır"), multiline = true)
        TextButton(onClick = { vm.attachText("snippet.txt", snippet); close() }, enabled = snippet.isNotBlank()) { Text(t("Attach snippet", "Kod parçasını ekle")) }
        if (logs.isNotBlank()) TextButton(onClick = { vm.attachText("build-context.txt", logs.take(28_000)); close() }) {
            Text(t("Attach loaded activity output", "Yüklü etkinlik çıktısını ekle"))
        }
    }
}

@Composable private fun PhotoPreview(file: File, title: String, dismiss: () -> Unit) {
    val photo by produceState<android.graphics.Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { if (file.isFile) BitmapFactory.decodeFile(file.path) else null }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        photo?.let { Image(it.asImageBitmap(), title, Modifier.fillMaxWidth().heightIn(max = 420.dp)) }
            ?: Text(t("Photo unavailable", "Fotoğrafa erişilemiyor"))
    }, confirmButton = { TextButton(onClick = dismiss) { Text(t("Close", "Kapat")) } })
}

@Composable private fun AgentTimeline(vm: IdeModel, onChanges: () -> Unit) {
    val state by vm.agentState.collectAsStateWithLifecycle()
    val steps by vm.toolHistory.collectAsStateWithLifecycle()
    val activities by vm.agentActivities.collectAsStateWithLifecycle()
    val traceId by vm.agentTraceId.collectAsStateWithLifecycle()
    val approval by vm.toolApproval.collectAsStateWithLifecycle()
    val apk by vm.downloaded.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val receipts by vm.verifiedGit.collectAsStateWithLifecycle()
    val reasoning by vm.reasoning.collectAsStateWithLifecycle()
    val proposals by vm.changes.collectAsStateWithLifecycle()
    val usage by vm.agentUsage.collectAsStateWithLifecycle()
    val timing by vm.agentTiming.collectAsStateWithLifecycle()
    val requests by vm.agentRequests.collectAsStateWithLifecycle()
    val started by vm.agentStart.collectAsStateWithLifecycle()
    val phase by vm.requestPhase.collectAsStateWithLifecycle()
    val lastToolEnd by vm.lastToolFinishedAt.collectAsStateWithLifecycle()
    val narrative by vm.executionNarrative.collectAsStateWithLifecycle()
    val remaining by vm.timeRemaining.collectAsStateWithLifecycle()
    val steering by vm.steering.collectAsStateWithLifecycle()
    var steerDialog by remember { mutableStateOf(false) }
    var instruction by remember { mutableStateOf("") }
    if (steerDialog) AlertDialog(onDismissRequest = { steerDialog = false }, title = { Text(t("Add instruction to current task", "Çalışan göreve talimat ekle")) },
        text = { OutlinedTextField(value = instruction, onValueChange = { instruction = it.take(4000) }, minLines = 3) },
        confirmButton = { Button(onClick = { vm.steerCurrentTask(instruction); steerDialog = false; instruction = "" },
            enabled = instruction.isNotBlank() && !steering) { Text(t("Send instruction", "Talimat gönder")) } },
        dismissButton = { TextButton(onClick = { steerDialog = false }) { Text(t("Cancel", "İptal")) } })
    var expanded by rememberSaveable(started) { mutableStateOf(true) }
    var seconds by remember(started) { mutableLongStateOf(0) }
    LaunchedEffect(started, state) {
        do {
            seconds = ((System.currentTimeMillis() - started) / 1000).coerceAtLeast(0)
            if (state != "running") break
            delay(1000)
        } while (true)
    }
    if (state.isNotBlank()) Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val title = when (state) {
            "running" -> if (activities.isEmpty()) t("Thinking · planning the task", "Düşünüyor · görev planlanıyor") else t("Codex task running", "Codex görevi sürüyor")
            "completed" -> t("Codex response completed", "Codex yanıtı tamamlandı")
            "unverified" -> t("Push not verified", "Push doğrulanmadı")
            "cancelled" -> t("Codex task cancelled", "Codex görevi iptal edildi")
            "recovery_pending" -> t("Native process interrupted · recovery pending", "Native süreç kesildi · kurtarma bekleniyor")
            "budget_paused" -> t("Model request budget reached · paused", "Model istek bütçesi doldu · duraklatıldı")
            "timed_out" -> t("Task time limit reached", "Görev süre sınırı doldu")
            else -> t("Codex task failed", "Codex görevi başarısız")
        }
        StatusDot(state == "running" || state == "completed", if (approval != null) t("Waiting for your approval", "Onayınız bekleniyor") else title)
        requests?.let { progress ->
            Text(if (progress.unlimited) t("Model requests: ${progress.used} · unlimited", "Model istekleri: ${progress.used} · sınırsız")
                else t("Model requests: ${progress.used}/${progress.limit} · ${progress.remaining} remaining",
                "Model istekleri: ${progress.used}/${progress.limit} · ${progress.remaining} kaldı"),
                color = muted, style = MaterialTheme.typography.labelSmall)
        }
        if (state == "running" && approval == null && phase == "model_wait" && lastToolEnd > 0L) {
            val waitSeconds = ((started + seconds * 1000 - lastToolEnd) / 1000).coerceAtLeast(0)
            Text(t("Waiting for the next model decision · ${waitSeconds}s", "Modelin sonraki kararını bekliyor · ${waitSeconds} sn"),
                color = muted, style = MaterialTheme.typography.labelSmall)
        }
        if (state == "running" && phase == "retry_wait") Text(t("API retry backoff", "API hata beklemesi"), color = muted)
        timing?.let { times -> Text(t("Model/transport: ${times.modelMillis / 1000}s · tools: ${times.toolMillis / 1000}s · retry: ${times.retryMillis / 1000}s",
            "Model/ağ: ${times.modelMillis / 1000} sn · araçlar: ${times.toolMillis / 1000} sn · hata beklemesi: ${times.retryMillis / 1000} sn"), color = muted, style = MaterialTheme.typography.labelSmall) }
        if (state == "running" && narrative.isNotBlank()) {
            Text(narrative, color = mint, style = MaterialTheme.typography.bodySmall, maxLines = 3)
        }
        val completed = activities.count { it.tool != "agent_update" && it.status == "completed" }
        val failed = activities.count { it.tool != "agent_update" && it.status == "failed" }
        if (activities.isNotEmpty()) Text(t("$completed completed · $failed failed", "$completed tamamlandı · $failed başarısız"), color = muted, style = MaterialTheme.typography.labelSmall)
        activities.lastOrNull()?.let { latest ->
            Text(activityLabel(latest.tool), color = mint, style = MaterialTheme.typography.titleSmall)
            if (latest.target.isNotBlank()) Text(latest.target, color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            if (latest.status == "running") LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Text(t("${steps.size} tools · ${proposals.size} proposals · ${seconds}s", "${steps.size} araç · ${proposals.size} öneri · ${seconds} sn"),
            color = muted, style = MaterialTheme.typography.labelSmall)
        if (state == "running") {
            remaining?.let { left ->
                Text(t("Remaining: ${left / 60_000}m ${left / 1000 % 60}s", "Kalan: ${left / 60_000} dk ${left / 1000 % 60} sn"),
                    color = if (left < 120_000) MaterialTheme.colorScheme.error else muted)
            }
            Row {
                TextButton(onClick = vm::extendCurrentTask) { Text(t("+15 min", "+15 dk")) }
                TextButton(onClick = { steerDialog = true }, enabled = !steering && approval == null) { Text(t("Add instruction", "Talimat ekle")) }
            }
        }
        if (usage.input != null) Text(t("${usage.input} input / ${usage.output} output tokens · ${usage.cached ?: 0} cached · reasoning ${usage.reasoning?.toString() ?: "—"}", "${usage.input} girdi / ${usage.output} çıktı tokenı · ${usage.cached ?: 0} önbellek · düşünme ${usage.reasoning?.toString() ?: "—"}"),
            color = muted, style = MaterialTheme.typography.labelSmall)
        Row {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) t("Hide timeline", "Zaman çizelgesini gizle") else t("Show timeline", "Zaman çizelgesini göster")) }
            if (state != "running") TextButton(onClick = onChanges) { Text(t("Changes", "Değişiklikler")) }
        }
        if (traceId.isNotBlank()) TextButton(onClick = { vm.downloadAgentTrace() }) { Text(t("Download task log", "Görev günlüğünü indir")) }
        receipts.forEach { Text(it, color = mint, fontFamily = mono, style = MaterialTheme.typography.labelSmall) }
        if (apk != null && receipts.any { it.startsWith("github_download_apk") }) TextButton(onClick = {
            val file = apk ?: return@TextButton
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "com.erneys.code.downloads", file)
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { context.startActivity(android.content.Intent.createChooser(intent, "APK")) }.onFailure { vm.notice("APK sharing unavailable") }
        }) { Text(t("Share downloaded APK", "İndirilen APK’yı paylaş")) }
        if (steps.any { " · failed:" in it } && !expanded) Text(t("Some tools failed. Open timeline for details.", "Bazı araçlar başarısız. Nedenleri zaman çizelgesinden gör."), color = muted)
        AnimatedVisibility(expanded) { Column {
            if (activities.isEmpty()) steps.forEach { Text(it, fontFamily = mono, style = MaterialTheme.typography.labelSmall) }
            else activities.forEach { activity -> key(activity.id) { ActivityRow(activity) } }
            if (reasoning.isNotBlank()) {
                Text(t("Provider reasoning summary", "Sağlayıcının akıl yürütme özeti"), color = muted)
                Markdown(reasoning)
            }
        } }
    }
}

private val keyword = Regex("\\b(class|fun|let|val|var|def|return|import|if|else|when|while|public|private|function|const|true|false|null)\\b")
private fun highlightCode(code: String) = buildAnnotatedString {
    var offset = 0
    for (token in keyword.findAll(code)) {
        append(code.substring(offset, token.range.first))
        withStyle(SpanStyle(color = mint)) { append(token.value) }
        offset = token.range.last + 1
    }
    append(code.substring(offset))
}
