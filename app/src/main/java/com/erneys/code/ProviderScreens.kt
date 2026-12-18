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

@Composable internal fun Settings(vm: IdeModel) {
    val profiles by vm.allProfiles.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val roleProfiles by vm.roleProfiles.collectAsStateWithLifecycle()
    val fallback by vm.fallbackProfile.collectAsStateWithLifecycle()
    val catalogBusy by vm.reading.collectAsStateWithLifecycle()
    var edited by remember { mutableStateOf<ProviderProfile?>(null) }
    var deleting by remember { mutableStateOf<ProviderProfile?>(null) }
    var showModels by remember { mutableStateOf<ProviderProfile?>(null) }
    var verifyModel by remember { mutableStateOf<ProviderProfile?>(null) }
    var notices by remember { mutableStateOf(false) }
    var quickAdd by remember { mutableStateOf(false) }
    var advancedSettings by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    edited?.let { current ->
        androidx.activity.compose.BackHandler { edited = null }
        ProfileForm(current, { edited = null }) { profile, key, headers ->
            vm.saveProfile(profile, key, headers)
            edited = null
            if (key != null || headers != null || profile.settings.model.isBlank() || profiles.none { it.id == profile.id }) showModels = profile
        }
        return
    }
    ScrollPage {
        Title(stringResource(R.string.settings), t("AI connections, credentials and language", "Yapay zekâ bağlantıları, erişim bilgileri ve dil"))
        Block {
            Text(t("AI connections", "Yapay zekâ bağlantıları"), style = MaterialTheme.typography.titleLarge)
            Button({ quickAdd = true }, enabled = !catalogBusy) { Text(t("Add provider profile", "+ API ekle")) }
            Text(t("Paste a key; the app discovers the provider and models.", "Anahtarı yapıştır; uygulama sağlayıcıyı ve modelleri bulsun."), color = muted)
            profiles.sortedWith(compareByDescending<ProviderProfile> { it.id == selected?.id }.thenByDescending { it.favorite }.thenBy { it.settings.provider.name }).forEach { profile ->
                Column {
                    Text((if (profile.favorite) "★ " else "") + profile.name + if (selected?.id == profile.id) "  ·  Active" else "",
                        style = MaterialTheme.typography.titleMedium, color = mint)
                    Text(profile.settings.provider.name + " / " + profile.settings.protocol.name + " / " + profile.settings.model, color = muted)
                    Text(t("${profile.catalog.size} cached models", "${profile.catalog.size} kayıtlı model"), color = muted, style = MaterialTheme.typography.labelSmall)
                    Text(when {
                        profile.agentVerified -> t("Limited Agent Support · tool call verified", "Sınırlı ajan desteği · araç çağrısı doğrulandı")
                        CodexRuntime.compatible(profile.settings) -> t("Unverified · Codex protocol available", "Doğrulanmadı · Codex protokolü kullanılabilir")
                        else -> t("Chat Only", "Yalnızca sohbet")
                    }, color = muted)
                    Controls {
                        if (profile.settings.model.isNotBlank()) SuggestionChip(onClick = { vm.testProvider(profile) },
                            label = { Text(t("Chat test", "Sohbet testi")) })
                        if (profile.settings.imageInputEnabled) SuggestionChip(onClick = { edited = profile },
                            label = { Text(t("Vision configured", "Görsel girişi ayarlı")) })
                        if (profile.settings.reasoningOptions().isNotEmpty()) SuggestionChip(onClick = { edited = profile },
                            label = { Text(t("Reasoning", "Akıl yürütme")) })
                    }
                    var profileMenu by remember(profile.id) { mutableStateOf(false) }
                    Row {
                        TextButton(onClick = { vm.selectProfile(profile) }) { Text(t("Select", "Seç")) }
                        TextButton(onClick = { edited = profile }) { Text(t("Edit", "Düzenle")) }
                        TextButton(onClick = { showModels = profile; if (profile.catalog.isEmpty()) vm.models(profile) }) { Text(t("Models", "Modeller")) }
                        Box {
                            TextButton(onClick = { profileMenu = true }) { Text(t("More", "Diğer")) }
                            DropdownMenu(profileMenu, { profileMenu = false }) {
                                val copy = t("copy", "kopya")
                                DropdownMenuItem(text = { Text(t("Duplicate", "Kopyala")) }, onClick = {
                                    profileMenu = false; edited = profile.copy(id = id(), name = "${profile.name} $copy")
                                })
                                DropdownMenuItem(text = { Text(t("Test connection", "Bağlantıyı sına")) }, onClick = { profileMenu = false; vm.testProvider(profile) })
                                DropdownMenuItem(text = { Text(t("Discover models", "Modelleri keşfet")) }, onClick = { profileMenu = false; showModels = profile; vm.models(profile) })
                                if (CodexRuntime.compatible(profile.settings)) DropdownMenuItem(text = { Text(t("Verify tool calling", "Araç çağrısını doğrula")) },
                                    onClick = { profileMenu = false; verifyModel = profile })
                                DropdownMenuItem(text = { Text(t("Delete", "Sil")) }, onClick = { profileMenu = false; deleting = profile })
                            }
                        }
                    }
                }
                HorizontalDivider(color = border)
            }
            TextButton({ edited = ProviderProfile() }) { Text(t("Manual setup", "Elle kurulum")) }
        }
        BackgroundTaskSettings(vm)
        TextButton(onClick = { advancedSettings = !advancedSettings }) { Text(if (advancedSettings) t("Hide advanced settings", "Gelişmiş ayarları gizle") else t("Advanced settings", "Gelişmiş ayarlar")) }
        if (advancedSettings && profiles.isNotEmpty()) Block {
            Text("Task models and fallback", style = MaterialTheme.typography.titleLarge)
            listOf(AgentMode.PLAN, AgentMode.AGENT, AgentMode.REVIEW).forEach { mode ->
                ProfileChoice(mode.label(),
                    profiles.filter { CodexRuntime.compatible(it.settings) }, roleProfiles[mode].orEmpty()) {
                    vm.useRoleProfile(mode, it)
                }
            }
            ProfileChoice(t("Automatic fallback on quota (different provider)", "Kotada otomatik yedek (farklı sağlayıcı)"), profiles, fallback, vm::setFallback)
        }
        Block {
            Title("GitHub")
            FilledTonalButton(onClick = { vm.page.value = Page.GITHUB }) { Text(t("Manage connection", "Bağlantıyı yönet")) }
        }
        Block {
            Text("Language / Dil", style = MaterialTheme.typography.titleLarge)
            Controls {
                OutlinedButton({ AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }) { Text("English") }
                OutlinedButton({ AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("tr")) }) { Text("Türkçe") }
            }
        }
        Block {
            Text("ERNEYS CODE · 1.4.2", style = MaterialTheme.typography.titleLarge)
            Text("An independent Erneys Studio application incorporating the open-source OpenAI Codex engine.", color = muted)
            TextButton({ notices = true }) { Text("Open-source notices") }
        }
    }
    if (quickAdd) QuickProviderDialog({ quickAdd = false }, { quickAdd = false; edited = it }, { profile, key ->
        quickAdd = false
        vm.saveProfile(profile, key, null)
        showModels = profile
    })
    if (notices) AlertDialog(onDismissRequest = { notices = false }, title = { Text("Codex license and notices") },
        text = {
            val text = remember {
                listOf("NOTICE", "LICENSE", "licenses/inter.txt", "licenses/jetbrains_mono.txt").joinToString("\n\n") { name ->
                    context.assets.open(name).bufferedReader().use { it.readText() }
                }
            }
            SelectionContainer { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) }
        }, confirmButton = { TextButton({ notices = false }) { Text("Close") } })
    showModels?.let { requested ->
        val current = profiles.firstOrNull { it.id == requested.id }
        AlertDialog(onDismissRequest = { showModels = null }, title = { Text(t("Provider models", "Sağlayıcı modelleri")) },
            text = {
                if (current == null) {
                    if (catalogBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else Text(t("Save the provider first.", "Önce sağlayıcıyı kaydedin."))
                } else ModelCatalogList(current, catalogBusy, { vm.models(current) },
                    { model -> vm.chooseModel(current, model); showModels = null },
                    { model -> vm.favoriteModel(current, model) })
            }, confirmButton = { TextButton({ showModels = null }) { Text(t("Close", "Kapat")) } })
    }
    verifyModel?.let { model ->
        Confirm("Run a real, billed tool-calling check on ${model.name} without providing workspace files?",
            { verifyModel = null }) { vm.verifyAgentProfile(model) }
    }
    deleting?.let { profile -> Confirm("Remove ${profile.name} and its stored credentials?", { deleting = null }) { vm.deleteProfile(profile) } }
}

@Composable private fun QuickProviderDialog(dismiss: () -> Unit, manual: (ProviderProfile) -> Unit,
    save: (ProviderProfile, String) -> Unit) {
    var key by remember { mutableStateOf("") }
    var explicit by remember { mutableStateOf<Provider?>(null) }
    var choose by remember { mutableStateOf(false) }
    val inferred = suggestedProvider(normalizeProviderKey(key))
    val provider = explicit ?: inferred
    AlertDialog(onDismissRequest = dismiss, title = { Text(t("Provider setup", "API ekle")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(key, { key = it; explicit = null }, Modifier.fillMaxWidth(),
                label = { Text(t("Paste API key", "API anahtarını yapıştır")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            if (provider != null) {
                Text(t("Detected / selected: ", "Algılanan / seçilen: ") + provider.name.replace('_', ' '), color = mint)
                Text(runCatching { quickProviderSettings(provider).base().host }.getOrDefault(""), color = muted)
            } else if (key.isNotBlank()) Text(t("This key has no unique provider prefix. Choose its provider; we never test a secret on unrelated services.",
                "Bu anahtarın ayırt edici ön eki yok. Sağlayıcısını seç; anahtar başka servislere gönderilmez."), color = muted)
            Box {
                TextButton(onClick = { choose = true }) { Text(t("Choose provider", "Sağlayıcı seç") + " ▾") }
                DropdownMenu(choose, { choose = false }) {
                    Provider.entries.filter { it !in setOf(Provider.CUSTOM, Provider.OLLAMA, Provider.LM_STUDIO) }.forEach { item ->
                        DropdownMenuItem(text = { Text(item.name.replace('_', ' ')) }, onClick = { explicit = item; choose = false })
                    }
                }
            }
            Text(t("Models are fetched after connecting. No paid inference test is sent automatically.",
                "Bağlantı sonrası modeller listelenir. Otomatik ücretli sohbet testi yapılmaz."), color = muted)
            TextButton(onClick = { manual(ProviderProfile(settings = provider?.let(::quickProviderSettings) ?: ProviderSettings())) }) {
                Text(t("Custom endpoint / advanced", "Özel adres / gelişmiş"))
            }
        }
    }, confirmButton = {
        Button(onClick = {
            val selected = provider ?: return@Button
            save(ProviderProfile(name = selected.name.replace('_', ' '), settings = quickProviderSettings(selected)), normalizeProviderKey(key))
        }, enabled = provider != null && normalizeProviderKey(key).isNotBlank()) { Text(t("Connect", "Bağlan")) }
    }, dismissButton = { TextButton(dismiss) { Text(t("Cancel", "İptal")) } })
}

@Composable private fun ProfileChoice(label: String, profiles: List<ProviderProfile>, id: String,
                                      choice: (ProviderProfile?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }) {
            Text("$label: ${profiles.firstOrNull { it.id == id }?.name ?: t("Use active profile", "Etkin profili kullan")} ▾")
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
    val detected = suggestedProvider(normalizeProviderKey(key))
    var expanded by remember { mutableStateOf(false) }
    var protocolMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var max by remember { mutableStateOf(configuration.maxTokens.toString()) }
    var context by remember { mutableStateOf(configuration.context.toString()) }
    var timeout by remember { mutableStateOf(configuration.timeout.toString()) }
    var temp by remember { mutableStateOf(configuration.temperature?.toString().orEmpty()) }
    val effectivePreview = runCatching { configuration.copy(context = context.toInt(), maxTokens = max.toInt()).requestLimits() }.getOrNull()

    var inputPrice by remember { mutableStateOf(configuration.inputPrice?.toString().orEmpty()) }
    var outputPrice by remember { mutableStateOf(configuration.outputPrice?.toString().orEmpty()) }
    var balance by remember { mutableStateOf(configuration.startingCredit?.toString().orEmpty()) }
    var request by remember { mutableStateOf(configuration.requestLimit?.toString().orEmpty()) }
    var session by remember { mutableStateOf(configuration.sessionLimit?.toString().orEmpty()) }
    var daily by remember { mutableStateOf(configuration.dailyLimit?.toString().orEmpty()) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    ScrollPage {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = dismiss) { Text(t("Back", "Geri")) }
            Title(t("Provider setup", "Sağlayıcı kurulumu"))
        }
        Text(t("Connection", "Bağlantı"), style = MaterialTheme.typography.titleMedium)
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Input(name, { name = it }, t("Profile name", "Profil adı"))
                Row {
                    Box {
                        TextButton({ expanded = true }) { Text(configuration.provider.name + " ▾") }
                        DropdownMenu(expanded, { expanded = false }) {
                            Provider.entries.forEach { provider ->
                                DropdownMenuItem(text = { Text(provider.name.replace('_', ' ')) }, onClick = {
                                    configuration = configuration.copy(provider = provider, endpoint = "", model = "", discoveredContext = null, discoveredOutput = null)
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
                                    configuration = configuration.copy(protocol = protocol, discoveredContext = null, discoveredOutput = null, reasoning = ""); protocolMenu = false
                                })
                            }
                        }
                    }
                }
                if (configuration.provider == Provider.BEDROCK) Input(configuration.region, { configuration = configuration.copy(region = it) }, t("AWS region", "AWS bölgesi"))
                Input(configuration.endpoint, { configuration = configuration.copy(endpoint = it, discoveredContext = null, discoveredOutput = null, tokenizer = "auto") }, t("HTTPS API base URL", "HTTPS API temel adresi"))
                Input(configuration.model, { value ->
                    if (value != configuration.model) configuration = configuration.copy(model = value, discoveredContext = null,
                        discoveredOutput = null, imageInputEnabled = false, reasoning = "", tokenizer = "auto")
                }, t("Model ID", "Model kimliği"))
                OutlinedTextField(key, { value ->
                    key = value
                    val inferred = suggestedProvider(normalizeProviderKey(value))
                    if (inferred != null && configuration.endpoint.isBlank() && configuration.model.isBlank() &&
                        configuration.provider != inferred && profile.catalog.isEmpty() && profile.settings.model.isBlank()) {
                        if (name == "Amazon Bedrock" || name == configuration.provider.name) name = inferred.name
                        configuration = configuration.copy(provider = inferred, endpoint = "", model = "", discoveredContext = null, discoveredOutput = null)
                        configuration = configuration.copy(protocol = configuration.protocols().first())
                    }
                }, Modifier.fillMaxWidth(), label = { Text(t("API key", "API anahtarı")) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                detected?.let { Text(t("Detected key format: ${it.name}. Verify the selected provider before saving.", "Algılanan anahtar biçimi: ${it.name}. Kaydetmeden önce sağlayıcıyı kontrol edin."), color = mint) }
                Text(t("Save the connection to discover available models automatically.", "Bağlantıyı kaydedince erişilebilir modeller otomatik keşfedilir."), color = muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(removeKey, { removeKey = it }); Text("Remove stored API key")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(configuration.imageInputEnabled, { configuration = configuration.copy(imageInputEnabled = it) })
                    Text(t("Enable images for this vision model", "Bu görsel destekli modelde fotoğrafları etkinleştir"))
                }
                Text(t("Vision capability is confirmed by you. Test with an image before relying on it.",
                    "Görsel desteğini siz onaylarsınız. Kullanımdan önce bir fotoğrafla sınayın."), color = muted)
                TextButton(onClick = { advanced = !advanced }) {
                    Text(if (advanced) t("Hide advanced settings", "Gelişmiş ayarları gizle") else t("Advanced settings", "Gelişmiş ayarlar"))
                }
                if (advanced) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(configuration.quotaFriendly, { configuration = configuration.copy(quotaFriendly = it) })
                    Text(t("Economical automatic context and output limits", "Ekonomik otomatik bağlam ve çıktı sınırları"))
                }
                Text(t("Automatic limits use up to 32K context / 4096 output tokens (Groq GPT-OSS: 8000 / 1536). Turn off for full discovered capacity; manual limits remain available.", "Otomatik sınırlar en fazla 32K bağlam / 4096 çıktı tokenı kullanır (Groq GPT-OSS: 8000 / 1536). Keşfedilen tam kapasite için kapat; manuel sınırlar kullanılabilir."), color = muted)
                OutlinedTextField(rawHeaders, { rawHeaders = it }, Modifier.fillMaxWidth(),
                    label = { Text("Custom headers, one Name: value per line") }, visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(removeHeaders, { removeHeaders = it }); Text("Remove stored custom headers")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(configuration.autoContext, { configuration = configuration.copy(autoContext = it) })
                    Text(t("Use documented or discovered context window", "Belgelenen veya keşfedilen bağlam penceresini kullan"))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(configuration.autoOutput, { configuration = configuration.copy(autoOutput = it) })
                    Text(t("Use documented or discovered output limit", "Belgelenen veya keşfedilen çıktı sınırını kullan"))
                }
                Text(t("Local tokenizer", "Yerel tokenizer"), style = MaterialTheme.typography.labelLarge)
                listOf("auto", "estimate", "o200k_base", "cl100k_base", "p50k_base", "r50k_base").forEach { encoding ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = configuration.tokenizer == encoding,
                            onClick = { configuration = configuration.copy(tokenizer = encoding) })
                        Text(when (encoding) {
                            "auto" -> t("Automatic (known model families)", "Otomatik (bilinen model aileleri)")
                            "estimate" -> t("Conservative estimate", "Temkinli tahmin")
                            else -> encoding
                        })
                    }
                }
                Text(t("For a custom endpoint choose a BPE encoding only if its provider documents it. Text counts exclude provider framing, tools and images.",
                    "Özel API için yalnızca sağlayıcının belgelediği BPE kodlamasını seçin. Metin sayımı sağlayıcı mesaj şablonu, araçlar ve görselleri kapsamaz."), color = muted)
                OutlinedButton(onClick = {
                    configuration = configuration.copy(quotaFriendly = false, autoContext = true, autoOutput = true)
                }) { Text(t("Use maximum documented model capacity", "Modelin belgelenen maksimum kapasitesini kullan")) }
                Text(t("When the endpoint does not publish limits, enter its actual context and output limits below. Maximum mode does not invent model capabilities.",
                    "API sınırlarını bildirmiyorsa gerçek bağlam ve çıktı sınırlarını aşağıya girin. Maksimum mod bilinmeyen model kapasitesini varsaymaz."), color = muted)
                Input(context, { context = it }, t("Context window", "Bağlam penceresi"))
                effectivePreview?.let { limits -> Text(t("Configured: $context context / $max output. Effective request limits: ${limits.context} / ${limits.maxTokens}.", "Girilen: $context bağlam / $max çıktı. Efektif istek sınırları: ${limits.context} / ${limits.maxTokens}."), color = muted, style = MaterialTheme.typography.labelSmall) }
                if ((configuration.autoContext && configuration.discoveredContext == null) || (configuration.autoOutput && configuration.discoveredOutput == null))
                    Text(t("The provider did not report every capacity. Automatic mode keeps the configured value; it cannot verify or infer the model maximum.", "Sağlayıcı tüm kapasite değerlerini bildirmedi. Otomatik mod girilen değeri korur; model maksimumunu doğrulayamaz veya tahmin edemez."), color = muted, style = MaterialTheme.typography.labelSmall)

                Input(max, { max = it }, t("Maximum output tokens", "En fazla çıktı tokenı"))
                Input(timeout, { timeout = it }, t("Timeout (seconds)", "Zaman aşımı (saniye)"))
                Input(temp, { temp = it }, t("Temperature (optional)", "Sıcaklık (isteğe bağlı)"))
                Input(configuration.reasoning, { configuration = configuration.copy(reasoning = it) }, t("Reasoning effort (optional)", "Akıl yürütme düzeyi (isteğe bağlı)"))
                Input(inputPrice, { inputPrice = it }, t("Input USD per million tokens", "Milyon girdi tokenı başına USD"))
                Input(outputPrice, { outputPrice = it }, t("Output USD per million tokens", "Milyon çıktı tokenı başına USD"))
                Input(balance, { balance = it }, t("Manual starting credit (USD)", "Başlangıç kredisi (USD)"))
                Input(request, { request = it }, t("Request limit (USD)", "İstek sınırı (USD)"))
                Input(session, { session = it }, t("Session limit (USD)", "Oturum sınırı (USD)"))
                Input(daily, { daily = it }, t("Daily limit (USD)", "Günlük sınır (USD)"))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(favorite, { favorite = it }); Text("Favorite")
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
        Button({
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
        }, enabled = name.isNotBlank()) { Text("Save") }
    }
}
