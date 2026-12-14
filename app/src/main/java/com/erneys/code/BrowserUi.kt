package com.erneys.code

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.FileProvider

@Composable internal fun BrowserPanel(vm: IdeModel) {
    val page by vm.browserPage.collectAsStateWithLifecycle()
    val downloads by vm.webDownloads.collectAsStateWithLifecycle()
    val busy by vm.reading.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var filename by rememberSaveable { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var showText by rememberSaveable { mutableStateOf(true) }
    SheetColumn(t("Web workspace", "Web çalışma alanı")) {
        Input(query, { query = it }, t("Search or enter public HTTPS URL", "Ara veya HTTPS adresi gir"))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { vm.browseWeb(query) }, enabled = !busy && !working && query.isNotBlank()) { Text(t("Open / search", "Aç / ara")) }
            OutlinedButton(onClick = { downloading = true }, enabled = !busy && !working && query.startsWith("https://")) { Text(t("Download", "İndir")) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(t("Public text reader. No login, cookies, scripts or private network access. Agent web access can be enabled in workspace permissions.",
            "Herkese açık metin tarayıcısı. Giriş, çerez, betik ve özel ağ erişimi yok. Ajan web erişimini çalışma alanı izinlerinden açabilirsin."), color = muted)
        page?.let { result ->
            Block {
                Text(result.title, style = MaterialTheme.typography.titleMedium, color = mint)
                SelectionContainer { Text(result.url, color = muted, style = MaterialTheme.typography.labelSmall) }
                TextButton(onClick = { showText = !showText }) { Text(if (showText) t("Hide page text", "Sayfa metnini gizle") else t("Read page text", "Sayfa metnini oku")) }
                if (showText) SelectionContainer { Text(result.text.take(12000), style = MaterialTheme.typography.bodySmall) }
                result.links.take(20).forEach { link ->
                    HorizontalDivider(color = border)
                    TextButton(onClick = { query = link.url; vm.browseWeb(link.url) }, enabled = !busy && !working) { Text(link.title) }
                    Text(link.url.take(180), style = MaterialTheme.typography.labelSmall, color = muted)
                }
            }
        }
        if (downloads.isNotEmpty()) Title(t("Downloads", "İndirilenler"))
        downloads.asReversed().forEach { download ->
            Block {
                Text(download.name)
                Text("${download.file.length()} bytes", color = muted, style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = {
                    runCatching {
                        val uri = FileProvider.getUriForFile(context, "com.erneys.code.downloads", download.file)
                        val intent = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(intent, download.name))
                    }.onFailure { vm.notice("File sharing unavailable") }
                }, enabled = download.file.isFile) { Text(t("Share / save", "Paylaş / kaydet")) }
            }
        }
    }
    if (downloading) AlertDialog(onDismissRequest = { downloading = false }, title = { Text(t("Download file", "Dosya indir")) },
        text = { Column {
            Text(query, color = muted)
            Input(filename, { filename = it }, t("Filename with extension", "Uzantısıyla dosya adı"))
            Text(t("Up to 25 MB. Saved in app cache; never executed.", "En fazla 25 MB. Uygulama önbelleğine kaydedilir, çalıştırılmaz."), color = muted)
        } }, confirmButton = { Button(onClick = { downloading = false; vm.downloadWeb(query, filename) }, enabled = safeDownloadName(filename)) { Text(t("Download", "İndir")) } },
        dismissButton = { TextButton(onClick = { downloading = false }) { Text(t("Cancel", "İptal")) } })
}
