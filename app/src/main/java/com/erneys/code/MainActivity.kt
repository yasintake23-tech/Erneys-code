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

private val background = Color(0xFF0A0E0D)
private val panel = Color(0xFF131B18)
private val raised = Color(0xFF202D27)
private val mint = Color(0xFF70E9AF)
private val muted = Color(0xFFA4B8AD)
private val ink = Color(0xFFF0F7F2)
private val border = Color(0xFF30453A)
private val colors = darkColorScheme(primary = mint, onPrimary = Color(0xFF092418), secondary = muted,
    background = background, onBackground = ink, surface = panel, onSurface = ink, surfaceVariant = raised,
    onSurfaceVariant = muted, outline = border, error = Color(0xFFFFB5AB))

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = colors) { Ide(viewModel()) } }
    }
}

private val pageNames = mapOf(Page.HOME to R.string.home, Page.PROJECTS to R.string.projects,
    Page.FILES to R.string.files, Page.EDITOR to R.string.editor, Page.CHAT to R.string.chat,
    Page.AGENT to R.string.agent, Page.GIT to R.string.git, Page.ACTIONS to R.string.actions,
    Page.SETTINGS to R.string.settings, Page.USAGE to R.string.usage)

@Composable
private fun Ide(vm: IdeModel) {
    val page by vm.page.collectAsStateWithLifecycle()
    val project by vm.project.collectAsStateWithLifecycle()
    val busy by vm.reading.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var split by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth >= 850.dp
            Row(Modifier.fillMaxSize()) {
                if (wide) Column(Modifier.width(178.dp).fillMaxHeight().background(panel).padding(10.dp)) {
                    pageNames.forEach { (target, label) ->
                        NavButton(stringResource(label), target == page) { vm.page.value = target }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_erneys), null, Modifier.size(38.dp))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text("ERNEYS CODE", fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
                            Text(project.ifBlank { "ERNEYS STUDIO" }, color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        if (wide && page == Page.EDITOR) TextButton(onClick = { split = !split }) { Text(if (split) "Hide chat" else "Split view") }
                        if (!wide) Box {
                            TextButton(onClick = { menu = true }) { Text(stringResource(pageNames.getValue(page)) + "  ▾") }
                            DropdownMenu(menu, { menu = false }) {
                                pageNames.forEach { (target, label) ->
                                    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { vm.page.value = target; menu = false })
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = border)
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(Modifier.weight(1f))
                        TextButton(onClick = vm::cancelOperation) { Text("Cancel") }
                    }
                    if (status.isNotBlank()) Row(Modifier.fillMaxWidth().background(raised).padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(status, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.notice("") }) { Text("×") }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (page) {
                            Page.HOME -> Home(vm)
                            Page.PROJECTS -> Projects(vm)
                            Page.FILES -> Files(vm)
                            Page.EDITOR -> if (wide && split) Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1.2f)) { Editor(vm) }
                                VerticalDivider(color = border)
                                Box(Modifier.weight(1f)) { Chat(vm) }
                            } else Editor(vm)
                            Page.CHAT -> Chat(vm)
                            Page.AGENT -> Agent(vm)
                            Page.GIT -> SourceControl(vm)
                            Page.ACTIONS -> Actions(vm)
                            Page.SETTINGS -> Settings(vm)
                            Page.USAGE -> UsageScreen(vm)
                        }
                    }
                    if (!wide) Row(Modifier.fillMaxWidth().background(panel).padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly) {
                        listOf(Page.HOME, Page.FILES, Page.EDITOR, Page.CHAT, Page.AGENT).forEach { target ->
                            TextButton(onClick = { vm.page.value = target }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text(stringResource(pageNames.getValue(target)), color = if (target == page) mint else muted,
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun NavButton(label: String, selected: Boolean, action: () -> Unit) {
    TextButton(action, Modifier.fillMaxWidth(),
        colors = ButtonDefaults.textButtonColors(containerColor = if (selected) raised else Color.Transparent)) {
        Row(Modifier.fillMaxWidth()) { Text(label, color = if (selected) mint else muted) }
    }
}

@Composable private fun Title(title: String, details: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        details?.let { Text(it, color = muted, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable private fun Block(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = panel, border = BorderStroke(1.dp, border)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable private fun Controls(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable private fun Input(value: String, update: (String) -> Unit, label: String, multiline: Boolean = false) {
    OutlinedTextField(value, update, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = !multiline,
        minLines = if (multiline) 2 else 1, maxLines = if (multiline) 10 else 1)
}

@Composable private fun ScrollPage(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable private fun Confirm(message: String, dismiss: () -> Unit, action: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Confirm action") }, text = { Text(message) },
        confirmButton = { Button({ action(); dismiss() }) { Text("Confirm") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable private fun Home(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val profile by vm.selected.collectAsStateWithLifecycle()
    ScrollPage {
        Block {
            Text("ERNEYS STUDIO", color = mint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
            Title("Your development workspace", "Edit files, manage Git changes and work with AI from your Android device.")
            Button({ vm.page.value = Page.PROJECTS }) { Text("Open projects") }
        }
        Block {
            Text("WORKSPACE", color = muted, style = MaterialTheme.typography.labelMedium)
            Text(project.ifBlank { "No project open" }, style = MaterialTheme.typography.titleLarge)
            Controls {
                OutlinedButton({ vm.page.value = Page.FILES }) { Text("Browse files") }
                OutlinedButton({ vm.page.value = Page.GIT }) { Text("Source control") }
            }
        }
        Block {
            Text("AI PROVIDER", color = muted, style = MaterialTheme.typography.labelMedium)
            Text(profile?.name ?: "No profile configured", style = MaterialTheme.typography.titleLarge)
            profile?.let { Text(it.settings.model, color = muted) }
            Controls {
                OutlinedButton({ vm.page.value = Page.SETTINGS }) { Text("Configure provider") }
                OutlinedButton({ vm.page.value = Page.USAGE }) { Text("Usage") }
            }
        }
    }
}

@Composable private fun Projects(vm: IdeModel) {
    val projects by vm.projects.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var repo by rememberSaveable { mutableStateOf("") }
    var view by rememberSaveable { mutableStateOf(false) }
    var searchMode by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(1) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> vm.importProject(name, uri) } }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(vm::exportProject) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Title(stringResource(R.string.projects), "Local workspaces and GitHub repositories")
            Spacer(Modifier.height(12.dp))
            Input(name, { name = it }, "Project name")
            Controls {
                Button({ vm.createProject(name) }, enabled = name.isNotBlank()) { Text("Create") }
                OutlinedButton({ importer.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = name.isNotBlank()) { Text("Import ZIP") }
                OutlinedButton({ exporter.launch("erneys-project.zip") }) { Text("Export current ZIP") }
            }
        }
        items(projects, key = { it }) { project ->
            ListItem(headlineContent = { Text(project) }, supportingContent = { Text("Local workspace") },
                modifier = Modifier.clickable { vm.openProject(project) })
        }
        item {
            HorizontalDivider(color = border)
            Input(repo, { repo = it }, "GitHub owner/repository")
            Controls {
                Button({ vm.clone(name.ifBlank { repo.substringAfterLast('/').removeSuffix(".git") }, repo) }, enabled = repo.isNotBlank()) { Text("Clone shallow") }
                OutlinedButton({ view = true; searchMode = false; page = 1; vm.ghList("user/repos", page = page) }) { Text("My repositories") }
                OutlinedButton({
                    view = true; searchMode = true; page = 1
                    vm.ghList("search/repositories", "items", query = mapOf("q" to repo))
                }, enabled = repo.isNotBlank()) { Text("Search GitHub") }
            }
            if (view) Controls {
                fun load(number: Int) {
                    page = number
                    if (searchMode) vm.ghList("search/repositories", "items", page, mapOf("q" to repo))
                    else vm.ghList("user/repos", page = page)
                }
                TextButton({ if (page > 1) load(page - 1) }) { Text("Previous") }
                TextButton({ load(page + 1) }) { Text("Next") }
                Text("Page $page", color = muted)
            }
        }
        if (view) items(rows.filter { it.str("full_name").isNotBlank() }) { item ->
            val slug = item.str("full_name")
            ListItem(headlineContent = { Text(slug) }, supportingContent = { Text(item.str("description")) },
                modifier = Modifier.clickable { repo = slug; name = item.str("name") })
        }
    }
}

@Composable private fun Files(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    var path by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    if (project.isBlank()) {
        ScrollPage { Title("Files", "Open a project to browse its workspace."); Button({ vm.page.value = Page.PROJECTS }) { Text("Projects") } }
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Title(stringResource(R.string.files), folder.ifBlank { project })
            Controls { TextButton({ vm.browse(folder.substringBeforeLast('/', "")) }) { Text("↑ Parent") }
                TextButton({ vm.browse("") }) { Text("Root") }; TextButton({ vm.browse(folder) }) { Text("Refresh") } }
            Input(query, { query = it }, "Search project")
            Controls {
                OutlinedButton({ vm.find(query, false) }, enabled = query.isNotBlank()) { Text("File names") }
                OutlinedButton({ vm.find(query, true) }, enabled = query.isNotBlank()) { Text("File content") }
            }
        }
        items(files, key = { it.first }) { (relative, directory) ->
            ListItem(headlineContent = { Text(relative.substringAfterLast('/'), fontFamily = FontFamily.Monospace) },
                supportingContent = if (relative.contains('/')) {{ Text(relative, maxLines = 1) }} else null,
                leadingContent = { Text(if (directory) "▸" else "·", color = mint) },
                modifier = Modifier.clickable { path = relative; if (directory) vm.browse(relative) else vm.openFile(relative) })
        }
        item {
            HorizontalDivider(color = border)
            Input(path, { path = it }, "Workspace-relative path")
            Controls {
                OutlinedButton({ vm.createPath(path, false) }, enabled = path.isNotBlank()) { Text("New file") }
                OutlinedButton({ vm.createPath(path, true) }, enabled = path.isNotBlank()) { Text("New folder") }
                TextButton({ confirm = true }, enabled = path.isNotBlank()) { Text("Delete", color = colors.error) }
            }
            Input(target, { target = it }, "Destination path")
            Controls {
                TextButton({ vm.move(path, target, false) }, enabled = target.isNotBlank() && path.isNotBlank()) { Text("Move / rename") }
                TextButton({ vm.move(path, target, true) }, enabled = target.isNotBlank() && path.isNotBlank()) { Text("Copy file") }
            }
        }
    }
    if (confirm) Confirm("Delete $path from the local workspace?", { confirm = false }) { vm.remove(path) }
}

@Composable private fun Editor(vm: IdeModel) {
    val tabs by vm.tabs.collectAsStateWithLifecycle()
    val path by vm.currentTab.collectAsStateWithLifecycle()
    val item = tabs.firstOrNull { it.path == path }
    if (item == null) {
        ScrollPage { Title(stringResource(R.string.editor), "Open a workspace file to edit it."); Button({ vm.page.value = Page.FILES }) { Text("Browse files") } }
        return
    }
    var editor by remember(path) { mutableStateOf<CodeEditor?>(null) }
    var controls by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var replace by rememberSaveable { mutableStateOf("") }
    var line by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableFloatStateOf(14f) }
    var wrap by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Controls {
            tabs.forEach { tab ->
                TextButton({ vm.currentTab.value = tab.path }) {
                    Text((if (tab.original != tab.text) "● " else "") + tab.path.substringAfterLast('/'),
                        color = if (tab.path == path) mint else muted)
                }
            }
        }
        HorizontalDivider(color = border)
        Controls {
            TextButton({ vm.saveTab(path) }, enabled = item.original != item.text) { Text("Save") }
            TextButton({ editor?.undo() }) { Text("Undo") }
            TextButton({ editor?.redo() }) { Text("Redo") }
            TextButton({ controls = !controls }) { Text("Find / settings") }
            TextButton({ vm.closeTab(path) }) { Text("Close tab") }
        }
        if (controls) Column(Modifier.padding(horizontal = 12.dp)) {
            Input(query, { query = it; if (it.isBlank()) editor?.searcher?.stopSearch()
                else editor?.searcher?.search(it, EditorSearcher.SearchOptions(false, false)) }, "Find")
            Input(replace, { replace = it }, "Replace with")
            Controls {
                TextButton({ editor?.searcher?.gotoPrevious() }) { Text("Previous") }
                TextButton({ editor?.searcher?.gotoNext() }) { Text("Next") }
                TextButton({ editor?.searcher?.replaceCurrentMatch(replace) }) { Text("Replace") }
                TextButton({ editor?.searcher?.replaceAll(replace) }) { Text("Replace all") }
            }
            Input(line, { line = it }, "Line number")
            Controls {
                TextButton({ editor?.let { view -> line.toIntOrNull()?.let { view.setSelection((it - 1).coerceIn(0, view.text.lineCount - 1), 0) } } }) { Text("Go to line") }
                TextButton({ size = (size - 1).coerceAtLeast(9f) }) { Text("A−") }
                TextButton({ size = (size + 1).coerceAtMost(30f) }) { Text("A+") }
                TextButton({ wrap = !wrap }) { Text(if (wrap) "Unwrap" else "Wrap") }
            }
        }
        key(path) {
            AndroidView(factory = { context ->
                CodeEditor(context).apply {
                    setTypefaceText(Typeface.MONOSPACE)
                    setColorScheme(SchemeDarcula())
                    runCatching { highlight(context, path) }
                    setLineNumberEnabled(true)
                    setText(item.text)
                    subscribeAlways(ContentChangeEvent::class.java) { vm.edit(path, text.toString()) }
                    editor = this
                }
            }, modifier = Modifier.weight(1f).fillMaxWidth(), onReset = null, onRelease = { it.release() },
                update = { it.setWordwrap(wrap); it.setTextSize(size) })
        }
        Controls {
            listOf("{", "}", "(", ")", "[", "]", "<", ">", "=", "/", "\\", "_", ":", ";", "\"").forEach { symbol ->
                TextButton({ editor?.insertText(symbol, symbol.length) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                    Text(symbol, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable private fun Markdown(text: String) {
    val context = LocalContext.current
    val markwon = remember(context) { Markwon.create(context) }
    AndroidView(factory = {
        TextView(it).apply { setTextColor(ink.toArgb()); setTextIsSelectable(true); textSize = 15f }
    }, modifier = Modifier.fillMaxWidth(), update = { markwon.setMarkdown(it, text) })
}

@Composable private fun Chat(vm: IdeModel) {
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val conversation by vm.active.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val profile by vm.selected.collectAsStateWithLifecycle()
    val profiles by vm.allProfiles.collectAsStateWithLifecycle()
    val fallbackId by vm.fallbackProfile.collectAsStateWithLifecycle()
    val fallback = profiles.firstOrNull { it.id == fallbackId && it.id != profile?.id }
    val busy by vm.working.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var input by rememberSaveable { mutableStateOf("") }
    var rename by rememberSaveable { mutableStateOf("") }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var edits by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmText by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importConversation) }
    val jsonOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) conversation?.let { vm.exportConversation(it, uri, false) }
    }
    val mdOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) conversation?.let { vm.exportConversation(it, uri, true) }
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Title(conversation?.title ?: stringResource(R.string.chat), profile?.let { "${it.name} · ${it.settings.model}" })
        Controls {
            TextButton({ vm.conversation() }, enabled = !busy) { Text("New") }
            TextButton({ showHistory = !showHistory }) { Text("History") }
            Box {
                TextButton({ menu = true }, enabled = !busy) { Text("Model ▾") }
                DropdownMenu(menu, { menu = false }) {
                    profiles.forEach { option ->
                        DropdownMenuItem(text = { Text(option.name + " · " + option.settings.model) }, onClick = {
                            menu = false
                            confirmText = "Select ${option.name}? Future sends in this conversation can include earlier messages."
                            confirm = { vm.selectProfile(option) }
                        })
                    }
                }
            }
            fallback?.let { choice ->
                TextButton({
                    confirmText = "Switch to ${choice.name}? Existing conversation context may be sent there on the next request."
                    confirm = { vm.selectProfile(choice) }
                }, enabled = !busy) { Text("Use fallback") }
            }
            TextButton({ importer.launch(arrayOf("application/json", "text/plain")) }) { Text("Import JSON") }
            if (conversation != null) {
                TextButton({ jsonOut.launch("conversation.json") }) { Text("JSON") }
                TextButton({ mdOut.launch("conversation.md") }) { Text("Markdown") }
            }
        }
        if (showHistory) {
            Input(query, { query = it }, "Search conversations")
            Controls { TextButton({ archived = !archived }) { Text(if (archived) "Show active" else "Show archived") } }
            LazyColumn(Modifier.heightIn(max = 158.dp)) {
                items(conversations.filter { it.archived == archived && it.title.contains(query, true) }, key = { it.id }) { item ->
                    ListItem(headlineContent = { Text(item.title) }, modifier = Modifier.clickable(enabled = !busy) {
                        vm.active.value = item; rename = item.title; showHistory = false
                    })
                }
            }
            conversation?.let { selected ->
                Input(rename, { rename = it }, "Rename conversation")
                Controls {
                    TextButton({ vm.editConversation(selected.copy(title = rename.take(200))) }, enabled = rename.isNotBlank()) { Text("Rename") }
                    TextButton({ vm.editConversation(selected.copy(archived = !selected.archived)) }) { Text(if (selected.archived) "Unarchive" else "Archive") }
                    TextButton({ confirmText = "Permanently delete this conversation?"; confirm = { vm.deleteConversation(selected) } }, enabled = !busy) { Text("Delete") }
                }
            }
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(messages, key = { it.sequence }) { message ->
                Block {
                    Text(if (message.role == "assistant") "ASSISTANT" else "YOU", color = mint, style = MaterialTheme.typography.labelSmall)
                    Markdown(message.body)
                    Controls {
                        TextButton({ clipboard.setText(AnnotatedString(message.body)) }) { Text("Copy") }
                        if (!busy && message.role == "user") TextButton({ input = message.body; edits = message.sequence }) { Text("Edit & resend") }
                        if (!busy && message.role == "assistant" && message == messages.lastOrNull()) {
                            TextButton({
                                val last = messages.lastOrNull { it.sequence < message.sequence && it.role == "user" }
                                if (last != null && profile != null) {
                                    val destination = profile
                                    confirmText = "Send prior messages to ${destination?.name} to regenerate this response?"
                                    confirm = { vm.send(last.body, message.sequence, true, destination) }
                                }
                            }) { Text("Regenerate") }
                        }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Input(input, { input = it }, if (edits == null) "Message" else "Edit and resend", multiline = true)
        Controls {
            Button({
                val destination = profile
                val prompt = input
                val revision = edits
                confirmText = "Send this message and relevant earlier messages to ${destination?.name}?"
                confirm = { vm.send(prompt, revision, approved = destination); input = ""; edits = null }
            }, enabled = !busy && input.isNotBlank() && profile != null) { Text("Send") }
            if (busy) OutlinedButton(vm::stop) { Text("Stop") }
            if (edits != null) TextButton({ edits = null; input = "" }) { Text("Cancel edit") }
        }
    }
    confirm?.let { Confirm(confirmText, { confirm = null }, it) }
}

@Composable private fun Agent(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val text by vm.agentText.collectAsStateWithLifecycle()
    val summary by vm.reasoning.collectAsStateWithLifecycle()
    val tools by vm.toolHistory.collectAsStateWithLifecycle()
    val proposals by vm.changes.collectAsStateWithLifecycle()
    val checkpoints by vm.checkpointList.collectAsStateWithLifecycle()
    val busy by vm.working.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val roles by vm.roleProfiles.collectAsStateWithLifecycle()
    val profiles by vm.allProfiles.collectAsStateWithLifecycle()
    val output by vm.textOutput.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var memory by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(AgentMode.ASK) }
    val profile = profiles.firstOrNull { it.id == roles[mode] } ?: selected
    var detail by remember { mutableStateOf(false) }
    var reasoning by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmationText by remember { mutableStateOf("") }
    ScrollPage {
        Title(stringResource(R.string.agent), project.ifBlank { "Open a workspace to use Codex" })
        Text(if (profile?.settings?.let(CodexRuntime::compatible) == true) "OpenAI Codex App Server · ${profile?.settings?.protocol?.name.orEmpty()}"
            else "Select a Responses, Chat Completions or Messages profile for Codex sessions", color = muted)
        if (session.isNotBlank()) Text(session, color = muted, fontFamily = FontFamily.Monospace)
        Controls { AgentMode.entries.forEach { value ->
            FilterChip(selected = mode == value, onClick = { mode = value }, label = { Text(value.name) }, enabled = !busy)
        } }
        Input(input, { input = it }, "Development task", multiline = true)
        Controls {
            val enabled = !busy && input.isNotBlank() && project.isNotBlank() && profile?.settings?.let(CodexRuntime::compatible) == true
            Button({
                confirmationText = "Send this request and relevant workspace content to ${profile?.name}? File writes stay pending until accepted."
                confirmation = { vm.agent(input, mode, approved = profile) }
            }, enabled = enabled) { Text("Run Codex") }
            OutlinedButton({
                confirmationText = "Resume the saved session and share relevant local project context with ${profile?.name}?"
                confirmation = { vm.resumeAgent(input, mode, profile) }
            }, enabled = enabled) { Text("Resume") }
            if (busy) TextButton(vm::stop) { Text("Stop") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (text.isNotBlank()) Block { Markdown(text) }
        if (summary.isNotBlank()) {
            TextButton({ reasoning = !reasoning }) { Text(if (reasoning) "Hide reasoning summary" else "Show reasoning summary") }
            if (reasoning) Block { Markdown(summary) }
        }
        if (tools.isNotEmpty()) {
            TextButton({ detail = !detail }) { Text("Tool history (${tools.size})") }
            if (detail) Block { tools.forEach { Text(it, fontFamily = FontFamily.Monospace) } }
        }
        if (proposals.isNotEmpty()) {
            Controls {
                Button({
                    confirmationText = "Apply ${proposals.size} proposed file changes and create a checkpoint?"
                    confirmation = { vm.applyChanges(proposals) }
                }) { Text("Accept all") }
                OutlinedButton({ vm.reject(proposals) }) { Text("Reject all") }
            }
            proposals.forEach { change ->
                Block {
                    Text(change.path, color = mint, fontFamily = FontFamily.Monospace)
                    DiffText(change.before.orEmpty(), change.after.orEmpty())
                    Controls {
                        TextButton({
                            confirmationText = "Apply the proposed change to ${change.path}?"
                            confirmation = { vm.applyChanges(listOf(change)) }
                        }) { Text("Accept") }
                        TextButton({ vm.reject(listOf(change)) }) { Text("Reject") }
                    }
                }
            }
        }
        if (project.isNotBlank()) Block {
            Text("Checkpoints", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(vm::checkpoints) { Text("Load checkpoints") }
            checkpoints.forEach { checkpoint ->
                TextButton({
                    confirmationText = "Restore ${checkpoint.changes.size} files from checkpoint ${checkpoint.id.take(8)}?"
                    confirmation = { vm.restore(checkpoint) }
                }) { Text("Restore ${checkpoint.id.take(8)}") }
            }
            Text("Project memory", style = MaterialTheme.typography.titleMedium)
            Input(memory, { memory = it }, "Architecture, conventions and tasks", multiline = true)
            Controls {
                TextButton({ vm.memory(null) }) { Text("Read memory") }
                TextButton({ memory = output }) { Text("Edit loaded memory") }
                TextButton({ vm.memory(memory) }) { Text("Save memory") }
            }
        }
    }
    confirmation?.let { Confirm(confirmationText, { confirmation = null }, it) }
}

@Composable private fun DiffText(before: String, after: String) {
    val changes = remember(before, after) {
        val left = org.eclipse.jgit.diff.RawText(before.toByteArray())
        val right = org.eclipse.jgit.diff.RawText(after.toByteArray())
        org.eclipse.jgit.diff.HistogramDiff().diff(org.eclipse.jgit.diff.RawTextComparator.DEFAULT, left, right)
            .asSequence().flatMap { edit ->
                (edit.beginA until edit.endA).asSequence().map { "- " + left.getString(it) } +
                    (edit.beginB until edit.endB).asSequence().map { "+ " + right.getString(it) }
            }.take(150).toList()
    }
    SelectionContainer {
        Column {
            changes.forEach { line -> Text(line.take(500), color = if (line.startsWith("+")) mint else colors.error,
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable private fun Settings(vm: IdeModel) {
    val profiles by vm.allProfiles.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val roleProfiles by vm.roleProfiles.collectAsStateWithLifecycle()
    val fallback by vm.fallbackProfile.collectAsStateWithLifecycle()
    val models by vm.discoveredModels.collectAsStateWithLifecycle()
    var edited by remember { mutableStateOf<ProviderProfile?>(null) }
    var deleting by remember { mutableStateOf<ProviderProfile?>(null) }
    var token by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf<ProviderProfile?>(null) }
    var verifyModel by remember { mutableStateOf<ProviderProfile?>(null) }
    var notices by remember { mutableStateOf(false) }
    val context = LocalContext.current
    ScrollPage {
        Title(stringResource(R.string.settings), "AI connections, credentials and language")
        Block {
            Text("Provider profiles", style = MaterialTheme.typography.titleLarge)
            profiles.sortedByDescending { it.favorite }.forEach { profile ->
                Column {
                    Text((if (profile.favorite) "★ " else "") + profile.name + if (selected?.id == profile.id) "  ·  Active" else "",
                        style = MaterialTheme.typography.titleMedium, color = mint)
                    Text(profile.settings.provider.name + " / " + profile.settings.protocol.name + " / " + profile.settings.model, color = muted)
                    Text(when {
                        profile.agentVerified -> "Limited Agent Support · tool call verified"
                        CodexRuntime.compatible(profile.settings) -> "Unverified · Codex protocol available"
                        else -> "Chat Only"
                    }, color = muted)
                    Controls {
                        TextButton({ vm.selectProfile(profile) }) { Text("Select") }
                        TextButton({ edited = profile }) { Text("Edit") }
                        TextButton({ edited = profile.copy(id = id(), name = "${profile.name} copy") }) { Text("Duplicate") }
                        TextButton({ vm.testProvider(profile) }) { Text("Test connection") }
                        if (CodexRuntime.compatible(profile.settings)) {
                            TextButton({ verifyModel = profile }) { Text("Verify tool calling") }
                        }
                        TextButton({ showModels = profile; vm.models(profile) }) { Text("Discover models") }
                        TextButton({ deleting = profile }) { Text("Delete") }
                    }
                }
                HorizontalDivider(color = border)
            }
            Button({ edited = ProviderProfile() }) { Text("Add provider profile") }
        }
        if (profiles.isNotEmpty()) Block {
            Text("Task models and fallback", style = MaterialTheme.typography.titleLarge)
            listOf(AgentMode.PLAN, AgentMode.AGENT, AgentMode.REVIEW).forEach { mode ->
                ProfileChoice(mode.name.lowercase().replaceFirstChar(Char::uppercase),
                    profiles.filter { CodexRuntime.compatible(it.settings) }, roleProfiles[mode].orEmpty()) {
                    vm.useRoleProfile(mode, it)
                }
            }
            ProfileChoice("Manual fallback", profiles, fallback, vm::setFallback)
        }
        Block {
            Text("GitHub", style = MaterialTheme.typography.titleLarge)
            Text("Use a fine-grained token restricted to the repositories you intend to open. Grant Contents access for Git and Actions access for runs or artifacts.", color = muted)
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("GitHub token") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            Controls {
                Button({ vm.saveGithub(token); token = "" }, enabled = token.isNotBlank()) { Text("Connect account") }
                OutlinedButton(vm::disconnectGithub) { Text("Remove token") }
            }
        }
        Block {
            Text("Language / Dil", style = MaterialTheme.typography.titleLarge)
            Controls {
                OutlinedButton({ AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }) { Text("English") }
                OutlinedButton({ AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("tr")) }) { Text("Türkçe") }
            }
        }
        Block {
            Text("ERNEYS CODE · 1.0.0", style = MaterialTheme.typography.titleLarge)
            Text("An independent Erneys Studio application incorporating the open-source OpenAI Codex engine.", color = muted)
            TextButton({ notices = true }) { Text("Open-source notices") }
        }
    }
    if (notices) AlertDialog(onDismissRequest = { notices = false }, title = { Text("Codex license and notices") },
        text = {
            val text = remember {
                listOf("NOTICE", "LICENSE").joinToString("\n\n") { name ->
                    context.assets.open(name).bufferedReader().use { it.readText() }
                }
            }
            SelectionContainer { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) }
        }, confirmButton = { TextButton({ notices = false }) { Text("Close") } })
    showModels?.let { profile ->
        AlertDialog(onDismissRequest = { showModels = null }, title = { Text("Discovered models") },
            text = {
                if (models.isEmpty()) Text("Model listings depend on the selected endpoint and key.")
                else LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(models.distinctBy { it.id }, key = { it.id }) { model ->
                        ListItem(headlineContent = { Text(model.id, fontFamily = FontFamily.Monospace) },
                            supportingContent = { Text(model.contextWindow?.let { "$it context tokens" } ?: "Context length unreported") },
                            modifier = Modifier.clickable {
                                edited = profile.copy(settings = profile.settings.copy(model = model.id,
                                    context = model.contextWindow?.coerceIn(512, 200000) ?: profile.settings.context))
                                showModels = null
                            })
                    }
                }
            }, confirmButton = { TextButton({ showModels = null }) { Text("Close") } })
    }
    verifyModel?.let { model ->
        Confirm("Run a real, billed tool-calling check on ${model.name} without providing workspace files?",
            { verifyModel = null }) { vm.verifyAgentProfile(model) }
    }
    edited?.let { ProfileForm(it, { edited = null }) { profile, key, headers ->
        vm.saveProfile(profile, key, headers); edited = null
    } }
    deleting?.let { profile -> Confirm("Remove ${profile.name} and its stored credentials?", { deleting = null }) { vm.deleteProfile(profile) } }
}

@Composable private fun ProfileChoice(label: String, profiles: List<ProviderProfile>, id: String,
                                      choice: (ProviderProfile?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }) {
            Text("$label: ${profiles.firstOrNull { it.id == id }?.name ?: "Use active profile"} ▾")
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Clear selection") }, onClick = { expanded = false; choice(null) })
            profiles.forEach { profile ->
                DropdownMenuItem(text = { Text(profile.name) }, onClick = { expanded = false; choice(profile) })
            }
        }
    }
}

@Composable private fun ProfileForm(profile: ProviderProfile, dismiss: () -> Unit,
                                    save: (ProviderProfile, String?, Map<String, String>?) -> Unit) {
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var configuration by remember(profile.id) { mutableStateOf(profile.settings) }
    var key by remember { mutableStateOf("") }
    var rawHeaders by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var removeHeaders by remember { mutableStateOf(false) }
    var favorite by remember { mutableStateOf(profile.favorite) }
    var expanded by remember { mutableStateOf(false) }
    var protocolMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var max by remember { mutableStateOf(configuration.maxTokens.toString()) }
    var context by remember { mutableStateOf(configuration.context.toString()) }
    var timeout by remember { mutableStateOf(configuration.timeout.toString()) }
    var temp by remember { mutableStateOf(configuration.temperature?.toString().orEmpty()) }
    var inputPrice by remember { mutableStateOf(configuration.inputPrice?.toString().orEmpty()) }
    var outputPrice by remember { mutableStateOf(configuration.outputPrice?.toString().orEmpty()) }
    var balance by remember { mutableStateOf(configuration.startingCredit?.toString().orEmpty()) }
    var request by remember { mutableStateOf(configuration.requestLimit?.toString().orEmpty()) }
    var session by remember { mutableStateOf(configuration.sessionLimit?.toString().orEmpty()) }
    var daily by remember { mutableStateOf(configuration.dailyLimit?.toString().orEmpty()) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Provider profile") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Input(name, { name = it }, "Profile name")
                Row {
                    Box {
                        TextButton({ expanded = true }) { Text(configuration.provider.name + " ▾") }
                        DropdownMenu(expanded, { expanded = false }) {
                            Provider.entries.forEach { provider ->
                                DropdownMenuItem(text = { Text(provider.name.replace('_', ' ')) }, onClick = {
                                    configuration = configuration.copy(provider = provider, endpoint = "", model = "")
                                    configuration = configuration.copy(protocol = configuration.protocols().first())
                                    expanded = false
                                })
                            }
                        }
                    }
                    Box {
                        TextButton({ protocolMenu = true }) { Text(configuration.protocol.name + " ▾") }
                        DropdownMenu(protocolMenu, { protocolMenu = false }) {
                            configuration.protocols().forEach { protocol ->
                                DropdownMenuItem(text = { Text(protocol.name) }, onClick = {
                                    configuration = configuration.copy(protocol = protocol); protocolMenu = false
                                })
                            }
                        }
                    }
                }
                if (configuration.provider == Provider.BEDROCK) Input(configuration.region, { configuration = configuration.copy(region = it) }, "AWS region")
                Input(configuration.endpoint, { configuration = configuration.copy(endpoint = it) }, "HTTPS API base URL")
                Input(configuration.model, { configuration = configuration.copy(model = it) }, "Model ID")
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("New API key") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(removeKey, { removeKey = it }); Text("Remove stored API key")
                }
                OutlinedTextField(rawHeaders, { rawHeaders = it }, Modifier.fillMaxWidth(),
                    label = { Text("Custom headers, one Name: value per line") }, visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(removeHeaders, { removeHeaders = it }); Text("Remove stored custom headers")
                }
                Input(context, { context = it }, "Context window")
                Input(max, { max = it }, "Maximum output tokens")
                Input(timeout, { timeout = it }, "Timeout (seconds)")
                Input(temp, { temp = it }, "Temperature (optional)")
                Input(configuration.reasoning, { configuration = configuration.copy(reasoning = it) }, "Reasoning effort (optional)")
                Input(inputPrice, { inputPrice = it }, "Input USD per million tokens")
                Input(outputPrice, { outputPrice = it }, "Output USD per million tokens")
                Input(balance, { balance = it }, "Manual starting credit (USD)")
                Input(request, { request = it }, "Request limit (USD)")
                Input(session, { session = it }, "Session limit (USD)")
                Input(daily, { daily = it }, "Daily limit (USD)")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(favorite, { favorite = it }); Text("Favorite")
                }
                if (error.isNotBlank()) Text(error, color = colors.error)
            }
        },
        confirmButton = { Button({
            try {
                fun optional(value: String) = value.trim().takeIf(String::isNotEmpty)?.toDouble()
                val config = configuration.copy(maxTokens = max.toInt(), timeout = timeout.toInt(), context = context.toInt(),
                    temperature = optional(temp), inputPrice = optional(inputPrice), outputPrice = optional(outputPrice),
                    startingCredit = optional(balance), requestLimit = optional(request), sessionLimit = optional(session),
                    dailyLimit = optional(daily))
                config.validate(requireModel = false)
                val headers = if (removeHeaders) emptyMap() else rawHeaders.takeIf(String::isNotBlank)?.lineSequence()
                    ?.filter(String::isNotBlank)?.map { line ->
                        require(':' in line) { "Use Name: value for each header" }
                        line.substringBefore(':').trim() to line.substringAfter(':').trim()
                    }?.toMap()
                headers?.let(::validateHeaders)
                save(profile.copy(name = name.trim(), settings = config, favorite = favorite),
                    if (removeKey) "" else key.takeIf(String::isNotBlank), headers)
            } catch (invalid: IllegalArgumentException) { error = invalid.message.orEmpty().take(180) }
        }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable private fun SourceControl(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val content by vm.textOutput.collectAsStateWithLifecycle()
    var value by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var command by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    ScrollPage {
        Title(stringResource(R.string.git), project.ifBlank { "Open a Git workspace first" })
        if (project.isNotBlank()) {
            Controls { listOf("status", "log", "branches", "diff", "staged").forEach { action ->
                TextButton({ vm.git(action) }) { Text(action.replaceFirstChar(Char::uppercase)) }
            } }
            Input(value, { value = it }, "File path, branch name, or commit message")
            Controls {
                listOf("stage", "unstage", "checkout", "branch").forEach { action ->
                    OutlinedButton({ vm.git(action, value) }, enabled = value.isNotBlank()) { Text(action.replaceFirstChar(Char::uppercase)) }
                }
            }
            Input(author, { author = it }, "Commit author name")
            Input(email, { email = it }, "Commit author email")
            Controls {
                Button({ confirm = "commit" }, enabled = value.isNotBlank() && author.isNotBlank() && email.isNotBlank()) { Text("Commit") }
                OutlinedButton({ vm.git("fetch") }) { Text("Fetch") }
                OutlinedButton({ confirm = "pull" }) { Text("Pull fast-forward") }
                OutlinedButton({ confirm = "push" }) { Text("Push") }
            }
            Input(command, { command = it }, "Workspace command (ls, cat, find, git status, git diff, git log)")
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
                    Text(line.take(700), fontFamily = FontFamily.Monospace, color = when {
                        line.startsWith("+") -> mint; line.startsWith("-") -> colors.error; else -> ink
                    })
                }
            }
        } }
    }
    if (confirm.isNotBlank()) Confirm("Run $confirm for $project?", { confirm = "" }) { vm.git(confirm, value, author, email) }
}

@Composable private fun Actions(vm: IdeModel) {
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
            Title(stringResource(R.string.actions), "Workflows, jobs and downloadable build artifacts")
            Input(input, { input = it }, "GitHub owner/repository")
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
                if (state.isNotBlank()) Text(state, color = if (state.contains("failure")) colors.error else mint)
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
            Block { SelectionContainer { Text(output.take(24_000), fontFamily = FontFamily.Monospace) } }
        }
        if (repo.isNotBlank()) item {
            Block {
                Input(workflow, { workflow = it }, "Workflow ID")
                Input(branch, { branch = it }, "Branch or base branch")
                TextButton({
                    if (!workflow.matches(Regex("[0-9]+"))) { vm.notice("Select a numeric workflow ID"); return@TextButton }
                    val target = "repos/$repo/actions/workflows/$workflow/dispatches"
                    val ref = branch
                    confirmText = "Dispatch workflow $workflow on $ref in $repo?"
                    confirm = { vm.ghWrite(target, buildJsonObject { put("ref", ref) }) }
                }, enabled = workflow.isNotBlank() && branch.isNotBlank()) { Text("Dispatch workflow") }
                Input(head, { head = it }, "Pull request head branch")
                Input(title, { title = it }, "Pull request title")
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

@Composable private fun UsageScreen(vm: IdeModel) {
    val usage by vm.usage.collectAsStateWithLifecycle()
    val profile by vm.selected.collectAsStateWithLifecycle()
    val clock = java.time.ZoneId.systemDefault()
    val day = java.time.LocalDate.now().atStartOfDay(clock).toInstant().toEpochMilli()
    val month = java.time.LocalDate.now().withDayOfMonth(1).atStartOfDay(clock).toInstant().toEpochMilli()
    val profileSpending = usage.filter { it.profileId == profile?.id && it.profileId != null }.sumOf { it.usd ?: 0.0 }
    fun money(value: Double) = String.format(Locale.US, "\$%.5f", value)
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Title(stringResource(R.string.usage), "Device-recorded estimates from configured prices")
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
                Text("${value.input} in / ${value.output} out · ${value.usd?.let(::money) ?: "Pricing unavailable"}")
            })
        }
    }
}
