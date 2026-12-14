package com.erneys.code

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

@Composable
internal fun GitHubConnection(vm: IdeModel) {
    val account by vm.gitAccount.collectAsStateWithLifecycle()
    val verified by vm.gitVerified.collectAsStateWithLifecycle()
    val busy by vm.reading.collectAsStateWithLifecycle()
    var token by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val browser = LocalUriHandler.current
    ScrollPage {
        Title(t("Connect GitHub", "GitHub’a bağlan"), t("Use a fine-grained personal access token.", "Kısıtlı yetkili bir kişisel erişim belirteci kullanın."))
        Block {
            val current = account
            if (current != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GitHubAvatar(current.avatar)
                Column(Modifier.weight(1f)) {
                    Text("@${current.login}", style = MaterialTheme.typography.titleMedium)
                    StatusDot(verified, if (verified) t("Account verified", "Hesap doğrulandı") else t("Last verified account", "Son doğrulanan hesap"))
                }
            } else StatusDot(false, t("Not connected", "Bağlı değil"))
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(t("Personal access token", "Kişisel erişim belirteci")) },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) t("Hide", "Gizle") else t("Show", "Göster")) } })
            Row {
                TextButton(onClick = { token = clipboard.getText()?.text.orEmpty(); visible = false }) { Text(t("Paste", "Yapıştır")) }
                TextButton(onClick = { browser.openUri("https://github.com/settings/personal-access-tokens/new") }) { Text(t("Create token", "Belirteç oluştur")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.saveGithub(token); token = ""; visible = false }, enabled = !busy && token.isNotBlank()) {
                    Text(if (current == null) t("Connect", "Bağlan") else t("Replace token", "Belirteci değiştir"))
                }
                if (current != null) TextButton(onClick = vm::testGithub, enabled = !busy) { Text(t("Test connection", "Bağlantıyı sına")) }
            }
            if (current != null) TextButton(onClick = vm::disconnectGithub, enabled = !busy) { Text(t("Disconnect", "Bağlantıyı kes"), color = MaterialTheme.colorScheme.error) }
        }
        Block {
            Text(t("Repository access", "Depo erişimi"), style = MaterialTheme.typography.titleMedium)
            Text(t("Select the repository owner and only the repositories you need. Grant Contents read for clone and browse, Contents write for push, and Actions read for jobs and artifacts.",
                "Depo sahibini ve yalnızca ihtiyacınız olan depoları seçin. Klonlama ve görüntüleme için Contents okuma, push için Contents yazma, görevler ve dosyalar için Actions okuma izni verin."), color = muted)
            if (account != null) TextButton(onClick = { vm.page.value = Page.REPOSITORIES }) { Text(t("List accessible repositories", "Erişilebilir depoları listele")) }
        }
    }
}

@Composable
internal fun GitHubAvatar(url: String) {
    val image by produceState<android.graphics.Bitmap?>(null, url) {
        value = withContext(Dispatchers.IO) { runCatching {
            val parsed = url.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == "avatars.githubusercontent.com" } ?: return@runCatching null
            safeHttp().newCall(Request.Builder().url(parsed).build()).execute().use { response ->
                if (!response.isSuccessful) null else {
                    val bytes = response.body?.byteStream()?.let { bounded(it, 256 * 1024) } ?: return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
                }
            }
        }.getOrNull() }
    }
    image?.let { Image(it.asImageBitmap(), t("GitHub account avatar", "GitHub hesap görseli"), Modifier.size(40.dp).clip(CircleShape)) }
        ?: Icon(Icons.Outlined.AccountCircle, null, Modifier.size(40.dp), tint = mint)
}
