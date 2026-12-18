package com.erneys.code

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable internal fun BackgroundTaskSettings(vm: IdeModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val power = context.getSystemService(PowerManager::class.java)
    var exempt by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    DisposableEffect(lifecycle, power) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) exempt = power.isIgnoringBatteryOptimizations(context.packageName)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val recoveryFlow = vm.backgroundRecovery
    Block {
        Text(t("Background coding", "Arka planda kodlama"), style = MaterialTheme.typography.titleLarge)
        Text(if (exempt) t("Battery optimization exemption enabled", "Pil optimizasyonu muafiyeti açık")
            else t("Battery optimization enabled", "Pil optimizasyonu etkin"), color = muted)
        val autoRecover by vm.autoRecoveryEnabled.collectAsStateWithLifecycle()
        androidx.compose.foundation.layout.Row {
            Text(t("Recover interrupted tasks automatically when app is visible", "Uygulama açıkken kesilen görevi otomatik kurtar"), modifier = androidx.compose.ui.Modifier.weight(1f))
            Switch(checked = autoRecover, onCheckedChange = vm::setAutoRecoveryEnabled)
        }
        Text(t("Tasks use a visible notification. Android may still stop work; force stop cannot be bypassed.",
            "Görevler görünür bildirimle çalışır. Android yine de işi durdurabilir; zorla durdurma aşılamaz."), color = muted)
        OutlinedButton(onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                .onFailure { vm.notice("Battery settings unavailable") }
        }) { Text(t("Battery settings", "Pil ayarları")) }
        if (Build.VERSION.SDK_INT >= 33) OutlinedButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text(t("Allow task notifications", "Görev bildirimlerine izin ver"))
        }
        OutlinedButton(onClick = { vm.downloadAgentTrace() }) { Text(t("Download latest agent log", "Son ajan günlüğünü indir")) }
        if (recoveryFlow != null) {
            val interrupted by recoveryFlow.collectAsStateWithLifecycle()
            interrupted?.let { record ->
                Text(t("Interrupted task: ", "Kesilen görev: ") + "${record.project} / ${record.branch}")
                Text("ID: ${record.id.take(12)} · ${record.phase} · ${record.steps} tools", color = muted)
                if (record.repository.isNotBlank()) Text(record.repository + " · " + record.baseline.take(12), color = muted)
                if (record.pendingOperation.isNotBlank()) Text(t("Unconfirmed operation: ", "Doğrulanmamış işlem: ") + record.pendingOperation, color = MaterialTheme.colorScheme.error)
                if (record.expiresAt > 0) Text(t("Original budget left: ", "Eski bütçeden kalan: ") + "${record.timeLeft(System.currentTimeMillis()) / 1000}s", color = muted)
                if (record.input != null) Text("${record.input} input / ${record.output ?: 0} output tokens", color = muted)
                record.receipts.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(t("Review the local diff and remote HEAD before retrying. No operations were replayed automatically.",
                    "Yeniden denemeden önce yerel farkları ve uzak HEAD'i inceleyin. Hiçbir işlem otomatik tekrar edilmedi."), color = muted)
                OutlinedButton(onClick = { vm.page.value = Page.GIT }) { Text(t("Inspect Git", "Git durumunu incele")) }
                OutlinedButton(onClick = { vm.acknowledgeBackgroundRecovery() }) {
                    Text(t("I reviewed the interruption", "Kesilen görevi inceledim"))
                }
            }
        }
    }
}
