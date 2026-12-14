package com.erneys.code

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private enum class UsageView { PROJECT, MODEL, CONVERSATION }
@Composable internal fun UsageScreen(vm: IdeModel) {
    val records by vm.usage.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    var range by rememberSaveable { mutableIntStateOf(7) }
    var view by rememberSaveable { mutableStateOf(UsageView.MODEL) }
    val clock = ZoneId.systemDefault()
    val today = LocalDate.now(clock)
    val first = when (range) { 0 -> today.withDayOfMonth(1); else -> today.minusDays((range - 1).toLong()) }
    val from = first.atStartOfDay(clock).toInstant().toEpochMilli()
    val selected = records.filter { it.timestamp >= from }
    val missingPrice = t("Pricing unavailable", "Fiyat bilgisi yok")
    fun price(data: List<Usage>): String = if (data.none { it.usd != null }) missingPrice
        else String.format(Locale.US, "\$%.4f", data.mapNotNull(Usage::usd).sum())
    val unassigned = t("Unassigned", "Atanmamış")
    val grouped = selected.groupBy {
        when (view) {
            UsageView.PROJECT -> it.projectName ?: unassigned
            UsageView.MODEL -> "${it.provider} · ${it.model}"
            UsageView.CONVERSATION -> conversations.firstOrNull { convo -> convo.id == it.conversation }?.title ?: unassigned
        }
    }.entries.sortedByDescending { it.value.sumOf { record -> record.input + record.output } }
    val days = selected.groupBy { Instant.ofEpochMilli(it.timestamp).atZone(clock).toLocalDate() }
        .mapValues { (_, entries) -> entries.sumOf { it.input + it.output } }
    val highest = days.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val reportDays = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            Title(t("Usage", "Kullanım"), t("API and agent activity recorded on this device.", "Bu cihazda kaydedilen API ve ajan etkinliği."))
            Controls {
                listOf(1 to t("Today", "Bugün"), 7 to t("7 days", "7 gün"), 0 to t("This month", "Bu ay")).forEach { (days, label) ->
                    FilterChip(selected = range == days, onClick = { range = days }, label = { Text(label) })
                }
            }
        }
        item {
            Block {
                val input = selected.sumOf(Usage::input)
                val output = selected.sumOf(Usage::output)
                val reasoning = selected.sumOf(Usage::reasoning)
                val cached = selected.sumOf(Usage::cached)
                Text(t("$input input · $output output", "$input girdi · $output çıktı"), style = MaterialTheme.typography.titleMedium)
                Text(t("$reasoning reasoning · $cached cached tokens", "$reasoning akıl yürütme · $cached önbellek tokenı"), color = muted)
                val success = selected.count { it.outcome == "success" }
                val failed = selected.count { it.outcome in setOf("failed", "rate_limit") }
                val estimated = selected.count { !it.measured }
                val limited = selected.count { it.outcome == "rate_limit" }
                Text(t("${selected.size} records · $success succeeded · $failed failed",
                    "${selected.size} kayıt · $success başarılı · $failed başarısız"))
                Text(t("$estimated estimated or legacy records · $limited rate limits",
                    "$estimated tahmini veya eski kayıt · $limited istek sınırı"), color = muted)
                Text(t("Estimated cost", "Tahmini maliyet") + " · " + price(selected), color = mint)
            }
        }
        item {
            Block {
                Text(t("Daily tokens", "Günlük tokenlar"), style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth().height(90.dp), verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    reportDays.forEach { day ->
                        val fraction = (days[day] ?: 0).toFloat() / highest
                        Spacer(Modifier.weight(1f).fillMaxHeight(fraction.coerceIn(0.02f, 1f)).background(if (fraction > 0) mint else border))
                    }
                }
                Text("$first · $today", color = muted)
            }
        }
        item {
            Controls {
                listOf(UsageView.PROJECT to t("Project", "Proje"), UsageView.MODEL to t("Model", "Model"),
                    UsageView.CONVERSATION to t("Conversation", "Sohbet")).forEach { (value, label) ->
                    FilterChip(selected = view == value, onClick = { view = value }, label = { Text(label) })
                }
            }
        }
        items(grouped) { (name, data) ->
            Block {
                Text(name, fontFamily = mono)
                val tokens = data.sumOf { it.input + it.output }
                Text(t("$tokens tokens", "$tokens token") + " · " + price(data), color = muted)
            }
        }
    }
}
