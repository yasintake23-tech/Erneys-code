package com.erneys.code

import kotlinx.serialization.json.*

/** Structured project commands only; never launch a process or interpret shell syntax. */
internal data class TerminalCommand(val tool: String, val args: JsonObject = buildJsonObject {})

internal fun parseProjectCommand(command: String, fallback: String = "", cursor: String = ""): TerminalCommand {
    require(command.length <= 2048 && command.none { it in listOf('\n', '\r', '\u0000', ';', '|', '&', '<', '>', '`', '$') }) {
        "Shell operators are not supported in the scoped project terminal"
    }
    val cmd = command.trim()
    fun arg(value: String): String {
        val trimmed = value.trim()
        return if (trimmed.length >= 2 && trimmed.first() == trimmed.last() && trimmed.first() in listOf('\'', '"'))
            trimmed.substring(1, trimmed.length - 1) else trimmed
    }
    fun pathAfter(prefix: String) = arg(cmd.removePrefix(prefix).trim()).ifBlank { fallback }
    fun request(tool: String, vararg fields: Pair<String, String>) = TerminalCommand(tool, buildJsonObject {
        fields.forEach { (key, value) -> put(key, value) }
        if (cursor.isNotBlank()) put("cursor", cursor)
    })
    return when {
        cmd == "help" -> request("terminal_help")
        cmd == "pwd" -> request("terminal_pwd")
        cmd == "git rev-parse HEAD" -> request("terminal_head")
        cmd == "git branch" || cmd == "git branch --show-current" -> request("git_branch")
        cmd == "git status" || cmd == "git status --short" -> request("git_status")
        cmd == "git log" || cmd == "git log --oneline" -> request("git_log")
        cmd == "git diff" || cmd.startsWith("git diff ") -> request("git_diff", "path" to pathAfter("git diff").removePrefix("-- "))
        cmd.startsWith("git checkout ") || cmd.startsWith("git switch ") -> request("git_checkout", "branch" to arg(cmd.substringAfter(' ').substringAfter(' ')))
        cmd == "ls" || cmd.startsWith("ls ") -> request("list_files", "path" to pathAfter("ls"))
        cmd == "tree" || cmd.startsWith("tree ") -> request("list_tree", "path" to pathAfter("tree"))
        cmd == "cat" || cmd.startsWith("cat ") -> request("read_file", "path" to pathAfter("cat"))
        cmd.startsWith("stat ") -> request("file_info", "path" to pathAfter("stat"))
        cmd == "find" || cmd.startsWith("find ") -> request("search_files", "query" to pathAfter("find"))
        cmd.startsWith("grep ") || cmd.startsWith("rg ") -> request("search_matches", "query" to arg(cmd.substringAfter(' ')))
        cmd.startsWith("lines ") -> {
            val parts = cmd.removePrefix("lines ").split(' ', limit = 3)
            require(parts.size == 3) { "Usage: lines START COUNT PATH" }
            request("read_lines", "start" to parts[0], "count" to parts[1], "path" to arg(parts[2]))
        }
        else -> error("Unsupported command. Type help. Full isolated Linux shell is not installed.")
    }
}

internal const val PROJECT_TERMINAL_HELP = "pwd | ls [path] | tree [path] | cat path | stat path | find name | grep text | rg text | lines START COUNT PATH | git status | git diff [path] | git log | git branch | git rev-parse HEAD | git checkout BRANCH (agent approval). Scoped broker, not Bash."
