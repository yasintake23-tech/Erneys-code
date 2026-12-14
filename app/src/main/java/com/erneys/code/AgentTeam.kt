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
