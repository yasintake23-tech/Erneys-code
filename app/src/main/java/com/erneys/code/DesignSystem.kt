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

@Composable internal fun Title(title: String, details: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        details?.let { Text(it, color = muted, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable internal fun Block(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = surface) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun Controls(content: @Composable RowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) { content() }
}

@Composable internal fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable internal fun Input(value: String, update: (String) -> Unit, label: String, multiline: Boolean = false) {
    OutlinedTextField(value, update, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = !multiline,
        minLines = if (multiline) 2 else 1, maxLines = if (multiline) 10 else 1)
}

@Composable internal fun ScrollPage(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable internal fun Confirm(message: String, dismiss: () -> Unit, action: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Confirm action") }, text = { Text(message) },
        confirmButton = { Button({ action(); dismiss() }) { Text("Confirm") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

private data class DiffLine(val old: Int?, val new: Int?, val text: String, val type: Char)

@Composable internal fun DiffText(before: String, after: String) {
    var context by remember(before, after) { mutableStateOf(false) }
    val lines = remember(before, after, context) {
        val left = org.eclipse.jgit.diff.RawText(before.toByteArray())
        val right = org.eclipse.jgit.diff.RawText(after.toByteArray())
        val edits = org.eclipse.jgit.diff.HistogramDiff().diff(org.eclipse.jgit.diff.RawTextComparator.DEFAULT, left, right)
        buildList {
            for (edit in edits.take(40)) {
                if (context) for (line in (edit.beginA - 2).coerceAtLeast(0) until edit.beginA) {
                    add(DiffLine(line + 1, edit.beginB - edit.beginA + line + 1, left.getString(line), ' '))
                }
                for (line in edit.beginA until edit.endA) {
                    if (size >= 180) break
                    add(DiffLine(line + 1, null, left.getString(line), '-'))
                }
                for (line in edit.beginB until edit.endB) {
                    if (size >= 180) break
                    add(DiffLine(null, line + 1, right.getString(line), '+'))
                }
            }
        }.take(180)
    }
    Column {
        TextButton(onClick = { context = !context }) {
            Text(if (context) t("Hide unchanged context", "Değişmeyen bağlamı gizle") else t("Show unchanged context", "Değişmeyen bağlamı göster"))
        }
        SelectionContainer {
            BoxWithConstraints {
                val sideBySide = maxWidth > 650.dp
                if (sideBySide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { lines.filter { it.type != '+' }.forEach { DiffRow(it) } }
                    Column(Modifier.weight(1f)) { lines.filter { it.type != '-' }.forEach { DiffRow(it) } }
                } else Column { lines.forEach { DiffRow(it) } }
            }
        }
    }
}

@Composable private fun DiffRow(line: DiffLine) {
    val tone = when (line.type) {
        '+' -> mint
        '-' -> MaterialTheme.colorScheme.error
        else -> muted
    }
    Row(Modifier.fillMaxWidth().background(tone.copy(alpha = if (line.type == ' ') .03f else .08f)).padding(horizontal = 5.dp)) {
        Text((line.old ?: line.new)?.toString().orEmpty(), color = muted, fontFamily = mono,
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(35.dp))
        Text("${line.type} ${line.text.take(350)}", color = tone, fontFamily = mono, style = MaterialTheme.typography.bodySmall)
    }
}

internal val background = Color(0xFF0B0D10)
internal val panel = Color(0xFF11151A)
internal val raised = Color(0xFF20262E)
internal val mint = Color(0xFF35D7A0)
internal val muted = Color(0xFF929BA8)
internal val ink = Color(0xFFF1F5F9)
internal val border = Color(0xFF29313A)
internal val surface = Color(0xFF181D24)
internal val mono = FontFamily(androidx.compose.ui.text.font.Font(R.font.jetbrains_mono))

@Composable internal fun t(english: String, turkish: String): String =
    if (androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.language == "tr") turkish else english

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
@Composable internal fun ErneysTheme(content: @Composable () -> Unit) {
    val family = remember {
        fun font(weight: FontWeight) = androidx.compose.ui.text.font.Font(R.font.inter, weight,
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(weight.weight)))
        FontFamily(font(FontWeight.Normal), font(FontWeight.Medium), font(FontWeight.SemiBold), font(FontWeight.Bold), font(FontWeight.Black))
    }
    val defaults = Typography()
    val type = Typography(
        displayLarge = defaults.displayLarge.copy(fontFamily = family), displayMedium = defaults.displayMedium.copy(fontFamily = family),
        displaySmall = defaults.displaySmall.copy(fontFamily = family), headlineLarge = defaults.headlineLarge.copy(fontFamily = family),
        headlineMedium = defaults.headlineMedium.copy(fontFamily = family), headlineSmall = defaults.headlineSmall.copy(fontFamily = family),
        titleLarge = defaults.titleLarge.copy(fontFamily = family), titleMedium = defaults.titleMedium.copy(fontFamily = family),
        titleSmall = defaults.titleSmall.copy(fontFamily = family), bodyLarge = defaults.bodyLarge.copy(fontFamily = family),
        bodyMedium = defaults.bodyMedium.copy(fontFamily = family), bodySmall = defaults.bodySmall.copy(fontFamily = family),
        labelLarge = defaults.labelLarge.copy(fontFamily = family), labelMedium = defaults.labelMedium.copy(fontFamily = family),
        labelSmall = defaults.labelSmall.copy(fontFamily = family)
    )
    MaterialTheme(colorScheme = darkColorScheme(
        primary = mint, onPrimary = Color(0xFF05251C), secondary = muted,
        background = background, onBackground = ink, surface = surface, onSurface = ink,
        surfaceVariant = raised, onSurfaceVariant = muted, outline = border,
        error = Color(0xFFF87171), secondaryContainer = raised
    ), typography = type, content = content)
}

@Composable internal fun StatusDot(active: Boolean, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(7.dp).background(if (active) mint else muted, RoundedCornerShape(50)))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) ink else muted)
    }
}
