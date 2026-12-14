package com.erneys.code

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

internal data class OrbitIdea(val title: String, val prompt: String)
internal fun orbitIdeas(project: String, turkish: Boolean): List<OrbitIdea> {
    val pairs = if (turkish) listOf(
        "Akıllı hata avcısı" to "Projede hataları gerçek kanıtlarla incele ve regresyon testi öner.",
        "Hızlı başlangıç" to "Uygulamanın başlangıç hızını ve yükleme performansını incele.",
        "Yeni arayüz" to "Mevcut tasarımı koruyarak özgün ve erişilebilir bir arayüz özelliği öner.",
        "Test laboratuvarı" to "Proje için otomatik birim ve entegrasyon test planı oluştur.",
        "Bellek optimizasyonu" to "Bellek tüketimini azaltabilecek güvenli optimizasyonları araştır.",
        "Akıllı arama" to "Projeye akıllı arama ve hızlı gezinme özelliği tasarla.",
        "Çevrimdışı mod" to "Proje için güvenli çevrimdışı çalışma stratejisi öner.",
        "Hata kurtarma" to "Kesintilere karşı veri ve görev kurtarma sistemi tasarla.",
        "Geliştirici paneli" to "Ölçülebilir performans ve hata göstergeleri içeren panel tasarla.",
        "Erişilebilirlik" to "Erişilebilirlik ve mobil kullanım için geliştirme fırsatlarını incele.",
        "Sürüm otomasyonu" to "Güvenli sürüm ve derleme otomasyonu için plan hazırla.",
        "Yaratıcı özellik" to "Projenin amacına uygun yenilikçi bir özellik tasarla."
    ) else listOf(
        "Bug hunter" to "Inspect likely bugs and propose regression tests with evidence.",
        "Fast startup" to "Inspect startup and loading performance.",
        "New interface" to "Design an accessible interface feature that preserves the existing visual style.",
        "Test laboratory" to "Create a unit and integration test plan.",
        "Memory tuning" to "Investigate safe memory optimizations.",
        "Smart search" to "Design search and fast navigation.",
        "Offline mode" to "Propose safe offline operation.",
        "Recovery" to "Design task and data recovery.",
        "Developer panel" to "Design measurable diagnostics and performance metrics.",
        "Accessibility" to "Review mobile accessibility improvements.",
        "Release automation" to "Plan safe release and build automation.",
        "Creative feature" to "Design a novel feature suited to this project."
    )
    return pairs.map { (title, prompt) -> OrbitIdea(title, if (project.isBlank()) prompt else "$project: $prompt") }
}

internal fun replacementIdea(pool: List<OrbitIdea>, current: List<OrbitIdea>, cursor: Int): Pair<OrbitIdea, Int> {
    require(pool.size > current.size)
    for (offset in pool.indices) {
        val next = Math.floorMod(cursor + offset, pool.size)
        if (pool[next] !in current) return pool[next] to ((next + 1) % pool.size)
    }
    error("No replacement idea")
}

@Composable internal fun IdeaOrbitDialog(state: IdeaGeneration, model: String, onRefill: (List<String>) -> Unit, onClose: () -> Unit, onChoose: (String) -> Unit) {
    val ideas = remember { mutableStateListOf<OrbitIdea>() }
    val used = remember { mutableStateListOf<String>() }
    var waitingIndex by remember { mutableIntStateOf(-1) }
    LaunchedEffect(state.ideas) {
        if (ideas.isEmpty() && state.ideas.size >= 3) {
            ideas.addAll(state.ideas.take(3))
            used.addAll(ideas.map { it.title })
        } else if (waitingIndex >= 0) {
            val fresh = state.ideas.firstOrNull { it.title !in used }
            if (fresh != null) { ideas[waitingIndex] = fresh; used.add(fresh.title); waitingIndex = -1 }
        }
    }
    val popping = remember { mutableStateListOf(false, false, false) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dismissLabel = t("Close all ideas", "Tüm fikirleri kapat")
    val replaceLabel = t("Replace idea", "Fikri değiştir")
    fun closeAll() {
        if (closing) return
        closing = true
        scope.launch { delay(280L); onClose() }
    }
    val orbit = rememberInfiniteTransition(label = "idea-orbit")
    val rotation by orbit.animateFloat(0f, 360f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "orbit")
    Dialog(onDismissRequest = { closeAll() }) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = panel) {
            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("✦ Fresh ideas", "✦ Yeni fikirler"), Modifier.weight(1f), color = mint, style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { closeAll() }, enabled = !closing, modifier = Modifier.semantics { contentDescription = dismissLabel }) { Text("×", fontSize = 24.sp) }
                }
                if (ideas.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        if (state.loading) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = mint)
                            Text(t("AI is generating project ideas…", "AI projeye özel fikirler üretiyor…"), color = muted)
                        } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.error.ifBlank { t("No ideas yet", "Henüz fikir yok") }, textAlign = TextAlign.Center)
                            TextButton(onClick = { onRefill(used.toList()) }) { Text(t("Retry", "Tekrar dene")) }
                        }
                    }
                } else BoxWithConstraints(Modifier.fillMaxWidth().height(310.dp), contentAlignment = Alignment.Center) {
                    val diameter = minOf(106.dp, maxWidth / 3.05f)
                    val radius = minOf((maxWidth - diameter) / 2, 99.dp).coerceAtLeast(0.dp)
                    Box(Modifier.size(radius * 2).border(1.dp, mint.copy(alpha = .18f), CircleShape))
                    ideas.forEachIndexed { index, idea ->
                        val angle = Math.toRadians((rotation + index * 120f - 90f).toDouble())
                        val bursting = popping[index] || closing
                        val progress by animateFloatAsState(if (bursting) 1f else 0f, tween(250, easing = FastOutSlowInEasing), label = "burst-$index")
                        val scale = 1f + .34f * progress
                        val alpha = 1f - progress
                        Box(Modifier.offset(radius * cos(angle).toFloat(), radius * sin(angle).toFloat()).size(diameter), contentAlignment = Alignment.Center) {
                            if (bursting) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val spread = size.minDimension * (.35f + .55f * progress)
                                    repeat(12) { i ->
                                        val a = Math.toRadians((i * 30).toDouble())
                                        drawCircle(mint.copy(alpha = .9f * (1f - progress)), radius = (3.5f - 2.4f * progress).dp.toPx(),
                                            center = androidx.compose.ui.geometry.Offset(center.x + spread * cos(a).toFloat(), center.y + spread * sin(a).toFloat()))
                                    }
                                }
                            }
                            Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
                                .clip(CircleShape).background(Brush.radialGradient(listOf(mint.copy(alpha = .25f), panel)))
                                .border(1.dp, mint.copy(alpha = .75f), CircleShape).testTag("idea-bubble-$index")
                                .clickable(enabled = !bursting) { onChoose(idea.prompt) }, contentAlignment = Alignment.Center) {
                                Text(idea.title, Modifier.padding(horizontal = 9.dp, vertical = 17.dp), textAlign = TextAlign.Center,
                                    color = ink, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 3)
                                Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(26.dp).clip(CircleShape)
                                    .background(panel).testTag("replace-idea-$index").semantics { contentDescription = "$replaceLabel: ${idea.title}" }
                                    .clickable(enabled = !bursting && !state.loading && waitingIndex < 0) {
                                        popping[index] = true
                                        scope.launch {
                                            delay(260L)
                                            val next = state.ideas.firstOrNull { it.title !in used }
                                            if (next != null) { ideas[index] = next; used.add(next.title) }
                                            else { waitingIndex = index; onRefill(used.toList()) }
                                            popping[index] = false
                                        }
                                    }, contentAlignment = Alignment.Center) { Text("×", color = mint, fontSize = 18.sp) }
                            }
                        }
                    }
                    FilledTonalIconButton(onClick = { closeAll() }, enabled = !closing, modifier = Modifier.size(42.dp)
                        .testTag("close-idea-orbit").semantics { contentDescription = dismissLabel }) { Text("×", fontSize = 23.sp) }
                }
                Text(t("Tap an idea to use it · × replaces one bubble", "Fikre dokun ve kullan · × ile tek balonu değiştir"), color = muted, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                if (state.loading && ideas.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth(), color = mint)
                if (state.error.isNotBlank() && ideas.isNotEmpty()) {
                    Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = { onRefill(used.toList()) }, enabled = !state.loading) { Text(t("Retry", "Tekrar dene")) }
                }
                Text(t("Generated by $model · uses API credits", "$model tarafından üretildi · API kredisi kullanır"), color = muted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
