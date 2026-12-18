package com.erneys.code

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val ide = (application as ErneysApplication).ide
        setContent { ErneysTheme { Ide(ide) } }
    }

    override fun onResume() {
        super.onResume()
        (application as ErneysApplication).ide.setForeground(true)
    }

    override fun onPause() {
        (application as ErneysApplication).ide.setForeground(false)
        super.onPause()
    }
}

private data class Destination(val page: Page, val icon: ImageVector, val en: String, val turkish: String)
private val primary = listOf(
    Destination(Page.HOME, Icons.Outlined.Home, "Home", "Ana Sayfa"),
    Destination(Page.PROJECTS, Icons.Outlined.List, "Projects", "Projeler"),
    Destination(Page.EDITOR, Icons.Outlined.Edit, "Editor", "Editör"),
    Destination(Page.CHAT, Icons.Outlined.Face, "AI", "Yapay Zekâ"),
    Destination(Page.ACTIONS, Icons.Outlined.DateRange, "Activity", "Etkinlik")
)
private val secondary = listOf(
    Destination(Page.FILES, Icons.Outlined.List, "File explorer", "Dosya gezgini"),
    Destination(Page.GIT, Icons.Outlined.Build, "Source control", "Kaynak kontrolü"),
    Destination(Page.ACTIONS, Icons.Outlined.PlayArrow, "GitHub Actions", "GitHub Actions"),
    Destination(Page.SETTINGS, Icons.Outlined.Settings, "Settings & providers", "Ayarlar ve sağlayıcılar"),
    Destination(Page.GITHUB, Icons.Outlined.AccountCircle, "GitHub connection", "GitHub bağlantısı"),
    Destination(Page.USAGE, Icons.Outlined.Info, "Usage", "Kullanım")
)
private fun mainPage(page: Page) = when (page) {
    Page.AGENT -> Page.CHAT
    Page.FILES, Page.REPOSITORIES -> Page.PROJECTS
    Page.GIT, Page.USAGE -> Page.ACTIONS
    else -> page
}

@Composable
private fun Ide(vm: IdeModel) {
    val page by vm.page.collectAsStateWithLifecycle()
    val project by vm.project.collectAsStateWithLifecycle()
    val busy by vm.reading.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val branch by vm.branch.collectAsStateWithLifecycle()
    val account by vm.gitAccount.collectAsStateWithLifecycle()
    val recent by vm.projects.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbars = remember { SnackbarHostState() }
    val holder = rememberSaveableStateHolder()
    val toolApproval by vm.toolApproval.collectAsStateWithLifecycle()
    toolApproval?.let { AgentApprovalDialog(it) { accepted -> vm.resolveToolApproval(it.id, accepted) } }
    val writePermission by vm.writePermission.collectAsStateWithLifecycle()
    writePermission?.let { WritePermissionDialog(it, vm::resolveWritePermission) }

    LaunchedEffect(status) {
        if (status.isNotBlank()) {
            snackbars.showSnackbar(status, withDismissAction = true)
            if (vm.status.value == status) vm.notice("")
        }
    }
    BackHandler(drawer.isOpen || page != Page.HOME) {
        when {
            drawer.isOpen -> scope.launch { drawer.close() }
            page == Page.EDITOR -> vm.page.value = Page.FILES
            page == Page.FILES -> vm.page.value = Page.PROJECTS
            else -> vm.page.value = Page.HOME
        }
    }

    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet(drawerContainerColor = panel) {
            Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text("ERNEYS CODE", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("ERNEYS STUDIO", color = muted, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(18.dp))
                (primary + secondary).distinctBy { it.page }.forEach { entry ->
                    NavigationDrawerItem(label = { Text(t(entry.en, entry.turkish)) },
                        icon = { Icon(entry.icon, null) }, selected = page == entry.page,
                        onClick = { vm.page.value = entry.page; scope.launch { drawer.close() } })
                }
                if (recent.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(t("Workspaces", "Çalışma alanları"), color = muted, style = MaterialTheme.typography.labelMedium)
                    recent.take(5).forEach { name ->
                        NavigationDrawerItem(label = { Text(name, maxLines = 1) }, selected = project == name,
                            onClick = { vm.openProject(name); scope.launch { drawer.close() } })
                    }
                }
            }
        }
    }) {
        val chatPage = mainPage(page) == Page.CHAT
        val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).background(background)) {
            val wide = maxWidth >= 840.dp
            var split by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            Row(Modifier.fillMaxSize()) {
                if (wide) NavigationRail(containerColor = panel, modifier = Modifier.fillMaxHeight()) {
                    IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Outlined.Menu, t("Menu", "Menü")) }
                    Spacer(Modifier.height(12.dp))
                    primary.forEach { entry ->
                        NavigationRailItem(selected = mainPage(page) == entry.page, onClick = { vm.page.value = entry.page },
                            icon = { Icon(entry.icon, null) }, label = { Text(t(entry.en, entry.turkish), maxLines = 1) })
                    }
                }
                Scaffold(modifier = Modifier.weight(1f), containerColor = background,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = { SnackbarHost(snackbars) },
                    topBar = {
                        if (!chatPage || !keyboardVisible) Column {
                            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!wide) IconButton(onClick = { scope.launch { drawer.open() } }) {
                                    Icon(Icons.Outlined.Menu, t("Menu", "Menü"))
                                } else Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(if (page == Page.HOME) "ERNEYS CODE" else
                                        ((secondary + primary).firstOrNull { it.page == page } ?: (secondary + primary).firstOrNull { it.page == mainPage(page) })?.let { t(it.en, it.turkish) }.orEmpty(),
                                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    if (project.isNotBlank() && !chatPage) Text(listOf(project, branch).filter(String::isNotBlank).joinToString(" / "),
                                        color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                                if (wide && page == Page.EDITOR) TextButton(onClick = { split = !split }) {
                                    Text(if (split) t("Close split", "Bölünmüş görünümü kapat") else t("Split view", "Bölünmüş görünüm"))
                                }
                                if (!chatPage) IconButton(onClick = { vm.page.value = Page.GITHUB }) {
                                    Icon(Icons.Outlined.AccountCircle, t("GitHub connection", "GitHub bağlantısı"), tint = if (account != null) mint else muted)
                                }
                                IconButton(onClick = { vm.page.value = Page.SETTINGS }) { Icon(Icons.Outlined.Settings, t("Settings", "Ayarlar")) }
                            }
                            AnimatedVisibility(busy) { LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) }
                            if (working && mainPage(page) != Page.CHAT) {
                                TextButton(onClick = { vm.page.value = Page.CHAT }) { Text(t("AI task running · Open", "Yapay zekâ görevi sürüyor · Aç")) }
                            }
                            HorizontalDivider(color = border)
                        }
                    },
                    bottomBar = {
                        if (!wide && !chatPage && !keyboardVisible) NavigationBar(containerColor = panel, modifier = Modifier.heightIn(min = 60.dp),
                            windowInsets = WindowInsets(0, 0, 0, 0)) {
                            primary.forEach { entry ->
                                NavigationBarItem(selected = mainPage(page) == entry.page, onClick = { vm.page.value = entry.page },
                                    icon = { Icon(entry.icon, null, Modifier.size(21.dp)) },
                                    label = { Text(t(entry.en, entry.turkish), maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                    colors = NavigationBarItemDefaults.colors(indicatorColor = raised, selectedIconColor = mint, selectedTextColor = ink))
                            }
                        }
                    }) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        val key = if (page == Page.AGENT) Page.CHAT else page
                        holder.SaveableStateProvider(key.name) {
                            when (page) {
                                Page.HOME -> Dashboard(vm)
                                Page.PROJECTS -> Projects(vm)
                                Page.FILES -> Files(vm)
                                Page.EDITOR -> if (wide && split) Row(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1.15f)) { Editor(vm) }
                                    VerticalDivider(color = border)
                                    Box(Modifier.weight(1f)) { holder.SaveableStateProvider(Page.CHAT.name) { AiWorkspace(vm) } }
                                } else Editor(vm)
                                Page.CHAT, Page.AGENT -> AiWorkspace(vm)
                                Page.GIT -> SourceControl(vm)
                                Page.ACTIONS -> Actions(vm)
                                Page.SETTINGS -> Settings(vm)
                                Page.GITHUB -> GitHubConnection(vm)
                                Page.REPOSITORIES -> RepositoryPicker(vm)
                                Page.USAGE -> UsageScreen(vm)
                            }
                        }
                    }
                }
            }
        }
    }
}
