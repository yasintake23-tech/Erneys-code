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

@Composable
internal fun ModelCatalogList(profile: ProviderProfile, busy: Boolean, refresh: () -> Unit,
                              choose: (DiscoveredModel) -> Unit, favorite: (DiscoveredModel) -> Unit) {
    var query by rememberSaveable(profile.id) { mutableStateOf("") }
    var onlyFavorites by rememberSaveable(profile.id) { mutableStateOf(false) }
    val catalog = profile.catalog
    LaunchedEffect(profile.id, profile.catalogUpdatedAt) {
        if (!busy && System.currentTimeMillis() - profile.catalogUpdatedAt > 24L * 60 * 60 * 1000) refresh()
    }
    val matches = remember(catalog, query, onlyFavorites, profile.favoriteModels) {
        catalog.filter {
            (query.isBlank() || it.id.contains(query.trim(), true) || it.name.contains(query.trim(), true)) &&
                (!onlyFavorites || it.id in profile.favoriteModels)
        }.sortedWith(compareByDescending<DiscoveredModel> { it.id == profile.settings.model }.thenByDescending { it.id in profile.favoriteModels }.thenByDescending { it.tools == true }.thenBy { it.id.lowercase() })
    }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Input(query, { query = it }, t("Search model ID or name", "Model adı veya kimliği ara"))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("${catalog.size} listed models", "${catalog.size} listelenen model"), modifier = Modifier.weight(1f), color = muted)
            TextButton(onClick = refresh, enabled = !busy) { Text(t("Refresh", "Yenile")) }
        }
        FilterChip(selected = onlyFavorites, onClick = { onlyFavorites = !onlyFavorites },
            label = { Text(t("Favorites", "Favoriler")) })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (catalog.isEmpty()) Text(t("No cached catalog. Refresh or enter a model ID manually. Some providers do not expose a model-list API.",
            "Kayıtlı model listesi yok. Yenileyin veya model kimliğini elle girin. Bazı sağlayıcılar listeleme API'si sunmaz."), color = muted)
        else if (matches.isEmpty()) Text(t("No matching models", "Eşleşen model yok"), color = muted)
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(matches, key = { it.id }) { model ->
                Surface(color = if (profile.settings.model == model.id) raised else surface, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(model.name.ifBlank { model.id }, style = MaterialTheme.typography.titleSmall)
                                if (model.name.isNotBlank() && model.name != model.id) Text(model.id, color = muted, style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { favorite(model) }, enabled = !busy) { Text(if (model.id in profile.favoriteModels) "★" else "☆") }
                        }
                        Text(buildList {
                            model.contextWindow?.let { add(t("$it context", "$it bağlam")) }
                            model.outputLimit?.let { add(t("$it output", "$it çıktı")) }
                            if (model.vision == true) add(t("Vision", "Görsel"))
                            if (model.tools == true) add(t("Tools", "Araçlar"))
                            if (model.reasoning == true) add(t("Reasoning", "Düşünme"))
                            if (isEmpty()) add(t("Capabilities not reported", "Yetenek bilgisi bildirilmedi"))
                        }.joinToString(" · "), color = muted, style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = { choose(model) }, enabled = !busy && model.chatUsable != false && profile.settings.model != model.id) {
                            Text(when {
                                model.chatUsable == false -> t("Not a chat model", "Sohbet modeli değil")
                                profile.settings.model == model.id -> t("Selected", "Seçili")
                                else -> t("Use model", "Modeli kullan")
                            })
                        }
                    }
                }
            }
        }
        Text(t("Listed models and capabilities are provider metadata, not a guarantee of account access or verified Agent support.",
            "Liste ve yetenekler sağlayıcı bilgisidir; hesap erişimi veya doğrulanmış Ajan desteği garantisi değildir."), color = muted, style = MaterialTheme.typography.labelSmall)
    }
}
