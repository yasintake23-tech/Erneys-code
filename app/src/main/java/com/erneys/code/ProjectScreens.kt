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

@Composable internal fun Projects(vm: IdeModel) {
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
            Title(stringResource(R.string.projects), t("Local workspaces and GitHub repositories", "Yerel çalışma alanları ve GitHub depoları"))
            FilledTonalButton(onClick = { vm.page.value = Page.REPOSITORIES }) {
                Text(t("GitHub repositories", "GitHub depoları"))
            }

            Spacer(Modifier.height(12.dp))
            Input(name, { name = it }, t("Project name", "Proje adı"))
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
            Input(repo, { repo = it }, t("GitHub owner/repository", "GitHub sahip/depo"))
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
                Text(t("Page $page", "Sayfa $page"), color = muted)
            }
        }
        if (view) items(rows.filter { it.str("full_name").isNotBlank() }) { item ->
            val slug = item.str("full_name")
            ListItem(headlineContent = { Text(slug) }, supportingContent = { Text(item.str("description")) },
                modifier = Modifier.clickable { repo = slug; name = item.str("name") })
        }
    }
}

@Composable internal fun Files(vm: IdeModel) {
    val project by vm.project.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val expanded by vm.expandedFolders.collectAsStateWithLifecycle()
    val recent by vm.recentFiles.collectAsStateWithLifecycle()
    val favorites by vm.favoriteFiles.collectAsStateWithLifecycle()
    val markers by vm.gitMarkers.collectAsStateWithLifecycle()
    val tree = remember(files, expanded) {
        buildList {
            fun append(entries: List<Pair<String, Boolean>>, depth: Int) {
                if (depth > 16) return
                entries.forEach { (relative, directory) ->
                    add(Triple(relative, directory, depth))
                    if (directory) expanded[relative]?.let { append(it, depth + 1) }
                }
            }
            append(files, 0)
        }
    }
    var path by rememberSaveable { mutableStateOf("") }
    var menuPath by rememberSaveable { mutableStateOf("") }
    var actionMenu by rememberSaveable { mutableStateOf(false) }
    var menuDirectory by rememberSaveable { mutableStateOf(false) }
    var target by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    if (project.isBlank()) {
        ScrollPage { Title(t("Files", "Dosyalar"), t("Open a project to browse its workspace.", "Çalışma alanına göz atmak için proje açın.")); Button({ vm.page.value = Page.PROJECTS }) { Text("Projects") } }
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Title(stringResource(R.string.files), folder.ifBlank { project })
            Controls { TextButton({ vm.browse(folder.substringBeforeLast('/', "")) }) { Text("↑ Parent") }
                TextButton({ vm.browse("") }) { Text("Root") }; TextButton({ vm.browse(folder) }) { Text("Refresh") } }
            Input(query, { query = it }, t("Search project", "Projede ara"))
            Controls {
                OutlinedButton({ vm.find(query, false) }, enabled = query.isNotBlank()) { Text("File names") }
                OutlinedButton({ vm.find(query, true) }, enabled = query.isNotBlank()) { Text("File content") }
            }
        }
        if (favorites.isNotEmpty() || recent.isNotEmpty()) item {
            Strip {
                (favorites.take(4) + recent.take(3)).distinct().forEach { file ->
                    AssistChip(onClick = { vm.openFile(file) }, label = {
                        Text((if (file in favorites) "★ " else "") + file.substringAfterLast('/'), maxLines = 1)
                    })
                }
            }
        }
        items(tree, key = { it.first }) { (relative, directory, depth) ->
            ListItem(headlineContent = { Text(relative.substringAfterLast('/'), fontFamily = mono, maxLines = 1) },
                leadingContent = {
                    val icon = if (directory) { if (relative in expanded) "▾" else "▸" }
                    else relative.substringAfterLast('.', "·").take(4).uppercase()
                    Text(icon, color = if (directory) mint else muted, fontFamily = mono, style = MaterialTheme.typography.labelSmall)
                }, trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        markers[relative]?.let { Text(it, color = mint, fontFamily = mono) }
                        TextButton(onClick = { menuPath = relative; path = relative; menuDirectory = directory; actionMenu = true }) { Text("⋯") }
                    }
                }, colors = ListItemDefaults.colors(containerColor = background),
                modifier = Modifier.padding(start = (depth.coerceAtMost(8) * 10).dp).clickable {
                    path = relative
                    if (directory) vm.toggleFolder(relative) else vm.openFile(relative)
                })
        }
        item {
            HorizontalDivider(color = border)
            Input(path, { path = it }, t("Workspace-relative path", "Çalışma alanına göre yol"))
            Controls {
                OutlinedButton({ vm.createPath(path, false) }, enabled = path.isNotBlank()) { Text("New file") }
                OutlinedButton({ vm.createPath(path, true) }, enabled = path.isNotBlank()) { Text("New folder") }
                TextButton({ confirm = true }, enabled = path.isNotBlank()) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
            Input(target, { target = it }, t("Destination path", "Hedef yol"))
            Controls {
                TextButton({ vm.move(path, target, false) }, enabled = target.isNotBlank() && path.isNotBlank()) { Text("Move / rename") }
                TextButton({ vm.move(path, target, true) }, enabled = target.isNotBlank() && path.isNotBlank()) { Text("Copy file") }
            }
        }
    }
    if (confirm) Confirm(t("Delete $path from the local workspace?", "$path yerel çalışma alanından silinsin mi?"), { confirm = false }) { vm.remove(path) }
    FileActions(vm, menuPath, menuDirectory, menuPath in favorites, actionMenu, { actionMenu = false }, { confirm = true }, target, { target = it })

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun FileActions(vm: IdeModel, path: String, directory: Boolean, favorite: Boolean, visible: Boolean, hide: () -> Unit,
                                    delete: () -> Unit, destination: String, onDestination: (String) -> Unit) {
    if (!visible) return
    ModalBottomSheet(onDismissRequest = hide, containerColor = surface) {
        SheetColumn(path) {
            Input(destination, onDestination, t("Destination path", "Hedef yol"))
            TextButton(onClick = { vm.move(path, destination, false); hide() }, enabled = destination.isNotBlank()) { Text(t("Move or rename", "Taşı veya yeniden adlandır")) }
            TextButton(onClick = { vm.move(path, destination, true); hide() }, enabled = destination.isNotBlank()) { Text(t("Copy file", "Dosyayı kopyala")) }
            TextButton(onClick = { vm.attachProjectFile(path, directory); vm.page.value = Page.CHAT; hide() }) { Text(t("Send context to AI", "Bağlamı yapay zekâya gönder")) }
            if (!directory) TextButton(onClick = { vm.toggleFavorite(path); hide() }) {
                Text(if (favorite) t("Remove favorite", "Favoriden çıkar") else t("Add favorite", "Favorilere ekle"))
            }
            TextButton(onClick = { hide(); delete() }) { Text(t("Delete", "Sil"), color = MaterialTheme.colorScheme.error) }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable internal fun Editor(vm: IdeModel) {
    val tabs by vm.tabs.collectAsStateWithLifecycle()
    val path by vm.currentTab.collectAsStateWithLifecycle()
    val item = tabs.firstOrNull { it.path == path }
    if (item == null) {
        ScrollPage { Title(stringResource(R.string.editor), t("Open a workspace file to edit it.", "Düzenlemek için çalışma alanından bir dosya açın.")); Button({ vm.page.value = Page.FILES }) { Text("Browse files") } }
        return
    }
    var editor by remember(path) { mutableStateOf<CodeEditor?>(null) }
    var controls by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var replace by rememberSaveable { mutableStateOf("") }
    var line by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableFloatStateOf(14f) }
    var wrap by rememberSaveable { mutableStateOf(false) }
    var aiMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Text(path.replace("/", "  /  "), modifier = Modifier.padding(start = 12.dp, top = 8.dp),
            fontFamily = mono, color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Strip {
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
            Box {
                TextButton(onClick = { aiMenu = true }) { Text(t("Selection AI", "Seçim için yapay zekâ")) }
                DropdownMenu(aiMenu, { aiMenu = false }) {
                    listOf(t("Explain selection", "Seçimi açıkla"), t("Fix selection", "Seçimi düzelt"),
                        t("Refactor selection", "Seçimi yeniden düzenle"), t("Optimize selection", "Seçimi iyileştir"),
                        t("Add documentation", "Belgele")).forEach { action ->
                        val empty = t("Select code in the editor first.", "Önce editörde kod seçin.")
                        DropdownMenuItem(text = { Text(action) }, onClick = {
                            aiMenu = false
                            val view = editor
                            if (view != null && view.isTextSelected) {
                                vm.useEditorSelection(action, view.text.toString().substring(view.cursor.left, view.cursor.right))
                            } else vm.notice(empty)
                        })
                    }
                }
            }
            TextButton({ controls = !controls }) { Text("Find / settings") }
            TextButton({ vm.closeTab(path) }) { Text("Close tab") }
        }
        if (controls) Column(Modifier.padding(horizontal = 12.dp)) {
            Input(query, { query = it; if (it.isBlank()) editor?.searcher?.stopSearch()
                else editor?.searcher?.search(it, EditorSearcher.SearchOptions(false, false)) }, t("Find", "Bul"))
            Input(replace, { replace = it }, t("Replace with", "Şununla değiştir"))
            Controls {
                TextButton({ editor?.searcher?.gotoPrevious() }) { Text("Previous") }
                TextButton({ editor?.searcher?.gotoNext() }) { Text("Next") }
                TextButton({ editor?.searcher?.replaceCurrentMatch(replace) }) { Text("Replace") }
                TextButton({ editor?.searcher?.replaceAll(replace) }) { Text("Replace all") }
            }
            Input(line, { line = it }, t("Line number", "Satır numarası"))
            Controls {
                TextButton({ editor?.let { view -> line.toIntOrNull()?.let { view.setSelection((it - 1).coerceIn(0, view.text.lineCount - 1), 0) } } }) { Text("Go to line") }
                TextButton({ size = (size - 1).coerceAtLeast(9f) }) { Text("A−") }
                TextButton({ size = (size + 1).coerceAtMost(30f) }) { Text("A+") }
                TextButton({ wrap = !wrap }) { Text(if (wrap) t("Unwrap", "Satır kaydırmayı kapat") else t("Wrap", "Satırları kaydır")) }
            }
        }
        key(path) {
            AndroidView(factory = { context ->
                CodeEditor(context).apply {
                    setTypefaceText(androidx.core.content.res.ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE)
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
        Strip {
            listOf("{", "}", "(", ")", "[", "]", "<", ">", "=", "/", "\\", "_", ":", ";", "\"").forEach { symbol ->
                TextButton({ editor?.insertText(symbol, symbol.length) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                    Text(symbol, fontFamily = mono)
                }
            }
        }
    }
}
