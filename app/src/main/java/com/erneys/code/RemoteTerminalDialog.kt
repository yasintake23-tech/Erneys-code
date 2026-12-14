package com.erneys.code

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable internal fun RemoteTerminalDialog(onClose: () -> Unit) {
    var client by remember { mutableStateOf(RemotePty()) }
    val status by client.status.collectAsStateWithLifecycle()
    val transcript by client.transcript.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var user by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    DisposableEffect(client) { onDispose { client.disconnect() } }
    LaunchedEffect(transcript.length) { scroll.scrollTo(scroll.maxValue) }
    fun send(value: String) {
        val target = client
        scope.launch(Dispatchers.IO) { target.send(value) }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(15.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row {
                    Text(t("Remote interactive terminal", "Uzak interaktif terminal"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onClose) { Text("×") }
                }
                Text(t("Connect only to your authorized SSH server. Credentials are not saved or shared with AI. Basic PTY transcript, not a full ANSI emulator.", "Yalnızca yetkili olduğunuz SSH sunucusuna bağlanın. Parola kaydedilmez veya AI ile paylaşılmaz. Temel PTY çıktısı; tam ANSI emülatörü değil."), color = muted)
                if (status != "connected" && status != "connecting") {
                    Input(host, { host = it }, "SSH host")
                    Input(port, { port = it }, "Port")
                    Input(user, { user = it }, t("Username", "Kullanıcı adı"))
                    OutlinedTextField(key, { key = it }, label = { Text("Verified known_hosts entry") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it }, label = { Text(t("Password", "Parola")) },
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        val next = RemotePty()
                        client = next
                        val secret = password.toByteArray(); password = ""
                        val h = host.trim(); val p = port.toInt(); val u = user.trim(); val k = key
                        scope.launch(Dispatchers.IO) { next.connect(h, p, u, k, secret) }
                    }, enabled = host.isNotBlank() && port.toIntOrNull() in 1..65535 && user.isNotBlank() && key.isNotBlank() && password.isNotEmpty()) { Text(t("Connect", "Bağlan")) }
                } else {
                    if (status == "connecting") LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status == "connected") {
                        SelectionContainer {
                            Text(transcript.ifBlank { "…" }, Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 280.dp).verticalScroll(scroll),
                                fontFamily = mono, style = MaterialTheme.typography.bodySmall)
                        }
                        Input(input, { input = it }, t("Command / input", "Komut / girdi"))
                        Controls {
                            Button(onClick = { send(input + "\r"); input = "" }) { Text(t("Send", "Gönder")) }
                            TextButton(onClick = { send("\u0003") }) { Text("Ctrl+C") }
                            TextButton(onClick = { send("\u0004") }) { Text("Ctrl+D") }
                            TextButton(onClick = { send("\t") }) { Text("Tab") }
                            TextButton(onClick = { send("\u001b[A") }) { Text("↑") }
                            TextButton(onClick = { send("\u001b[B") }) { Text("↓") }
                        }
                    }
                    TextButton(onClick = { client.disconnect() }) { Text(t("Disconnect", "Bağlantıyı kes")) }
                }
                Text(status, color = mint, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
