package com.erneys.code

internal data class TeamRole(val id: String, val en: String, val tr: String, val instructions: String)
internal val teamRoles = listOf(
    TeamRole("architect", "Architect", "Mimar", "Analyze architecture, dependencies, implementation sequence and tradeoffs."),
    TeamRole("reviewer", "Reviewer", "İnceleme ajanı", "Independently identify bugs, security and compatibility risks, and ways to verify assumptions."),
    TeamRole("tester", "Test engineer", "Test ajanı", "Design concrete regression tests, acceptance criteria and performance checks.")
)
internal data class TeamProgress(val role: TeamRole, val status: String = "waiting")
internal data class TeamResult(val role: TeamRole, val text: String, val ok: Boolean)

internal fun teamReport(results: List<TeamResult>, turkish: Boolean): String = buildString {
    append(if (turkish) "## Ajan ekibi raporu\n\n" else "## Agent team report\n\n")
    append(if (turkish) "Bağımsız, salt okunur incelemeler. Henüz dosya değiştirilmedi veya test çalıştırılmadı.\n\n" else
        "Independent read-only analyses. No files were edited and no tests were executed.\n\n")
    results.forEach { result ->
        append("### ").append(if (turkish) result.role.tr else result.role.en).append('\n')
        append(if (result.ok) result.text else if (turkish) "Ajan sonucu doğrulanamadı." else "Agent result unavailable.").append("\n\n")
    }
}

internal fun teamSourceRank(path: String, prompt: String): Int {
    val lower = path.lowercase(java.util.Locale.ROOT)
    val terms = Regex("[\\p{L}\\p{N}_]{4,}").findAll(prompt.lowercase(java.util.Locale.ROOT))
        .map { it.value }.distinct().take(24).toList()
    val exact = terms.count { lower.contains(it) }
    val manifest = lower.substringAfterLast('/') in setOf("readme.md", "package.json", "build.gradle.kts", "cargo.toml",
        "pyproject.toml", "androidmanifest.xml", "projectsettings.asset")
    return exact * 10 + if (manifest) 4 else 0
}

internal fun teamSourceContext(workspace: Workspace, name: String, prompt: String, maxChars: Int,
    redactText: (String) -> String, checkActive: () -> Unit = {}): String {
    if (maxChars < 256) return ""
    val root = workspace.root(name)
    val extensions = setOf("kt", "java", "cs", "rs", "py", "ts", "tsx", "js", "jsx", "cpp", "c", "h", "go", "md", "toml", "json", "xml", "kts")
    val candidates = workspace.scan(name, 3500, skipGenerated = true).filter {
        checkActive()
        it.isFile && it.length() in 1..96_000L && it.extension.lowercase(java.util.Locale.ROOT) in extensions &&
            allowedPath(it.relativeTo(root).invariantSeparatorsPath, false)
    }.map { it.relativeTo(root).invariantSeparatorsPath }
        .map { it to teamSourceRank(it, prompt) }.filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }).take(6).toList()
    return buildString {
        for ((relative, _) in candidates) {
            checkActive()
            val content = runCatching { workspace.read(name, relative, 96_000L) }.getOrNull() ?: continue
            val safe = redactText(content)
            if (safe != content) continue
            val prefix = "\n--- $relative (bounded excerpt) ---\n"
            val room = maxChars - length - prefix.length
            if (room < 150) break
            append(prefix).append(safe.take(minOf(room, 1800)))
        }
    }
}
