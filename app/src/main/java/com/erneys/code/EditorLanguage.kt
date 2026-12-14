package com.erneys.code

import android.content.Context
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.widget.CodeEditor
import org.eclipse.tm4e.core.registry.IGrammarSource
import org.eclipse.tm4e.core.registry.IThemeSource

internal fun CodeEditor.highlight(context: Context, path: String) {
    val type = when (path.substringAfterLast('.', "").lowercase()) {
        "cs", "kt", "kts", "java", "js", "jsx", "ts", "tsx", "css", "c", "cc", "cpp", "h", "hpp",
        "shader", "hlsl", "cginc", "glsl", "compute" -> "code"
        "py", "sh", "bash", "zsh" -> "script"
        "json", "yml", "yaml", "toml" -> "data"
        "html", "xml", "svg", "xaml" -> "markup"
        "md", "markdown" -> "markdown"
        else -> return
    }
    val assets = context.assets
    val grammarName = "$type.tmLanguage.json"
    val themeName = "erneys.tmTheme.json"
    assets.open("editor/$grammarName").use { grammar ->
        assets.open("editor/$themeName").use { theme ->
            assets.open("editor/language-configuration.json").bufferedReader().use { configuration ->
                val themeSource = IThemeSource.fromInputStream(theme, themeName, Charsets.UTF_8)
                val grammarSource = IGrammarSource.fromInputStream(grammar, grammarName, Charsets.UTF_8)
                setEditorLanguage(TextMateLanguage.create(grammarSource, configuration, themeSource))
            }
        }
    }
    assets.open("editor/$themeName").use { theme ->
        setColorScheme(TextMateColorScheme.create(IThemeSource.fromInputStream(theme, themeName, Charsets.UTF_8)))
    }
}
