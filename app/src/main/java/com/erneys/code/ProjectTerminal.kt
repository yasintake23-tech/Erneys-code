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
        cmd == "git branch" || cmd == "git branch -a" || cmd == "git branch --show-current" -> request("git_branch")
        cmd == "git fetch" || cmd == "git fetch origin" -> request("git_fetch")
        cmd == "git pull" || cmd == "git pull --ff-only" -> request("git_pull")
        cmd == "git add ." || cmd == "git add -A" || cmd == "git add --all" -> request("git_stage_all")
        cmd.startsWith("git add ") -> request("git_stage", "path" to arg(cmd.removePrefix("git add ").removePrefix("-- ")))
        cmd.startsWith("git commit -m ") -> request("git_commit", "message" to pathAfter("git commit -m "))
        cmd == "git push" || cmd == "git push origin" -> request("git_push")
        cmd.startsWith("mkdir -p ") -> request("create_directory", "path" to pathAfter("mkdir -p "))
        cmd.startsWith("mkdir ") -> request("create_directory", "path" to pathAfter("mkdir "))
        cmd.startsWith("git rm ") || cmd.startsWith("rm ") -> {
            val rest = if (cmd.startsWith("git rm ")) cmd.removePrefix("git rm ") else cmd.removePrefix("rm ")
            val path = arg(rest.removePrefix("-- "))
            require(path.isNotBlank() && !path.startsWith("-") && path !in setOf(".", "..", "/") && path.none { it in "*?[]" }) {
                "Recursive/root/glob deletion is not a regular-file command. Select explicit files with delete_files_batch."
            }
            request(if (cmd.startsWith("git rm ")) "terminal_git_rm" else "delete_file", "path" to path)
        }
        cmd == "git status" || cmd == "git status --short" -> request("git_status")
        cmd == "git log" || cmd == "git log --oneline" -> request("git_log")
        cmd == "git diff" || cmd.startsWith("git diff ") -> request("git_diff", "path" to pathAfter("git diff").removePrefix("-- "))
        cmd.startsWith("git checkout ") || cmd.startsWith("git switch ") -> request("git_checkout", "branch" to arg(cmd.substringAfter(' ').substringAfter(' ')))
        cmd == "ls" || cmd.startsWith("ls ") -> request("list_files", "path" to pathAfter("ls"))
        cmd == "tree" || cmd.startsWith("tree ") -> request("list_tree", "path" to pathAfter("tree"))
        cmd == "cat" || cmd.startsWith("cat ") -> request("read_file", "path" to pathAfter("cat"))
        cmd.startsWith("stat ") -> request("file_info", "path" to pathAfter("stat"))
        cmd in setOf("find . -type f", "find . -type f -not -path './.git/*'", "find . -type f -not -path \"./.git/*\"") ->
            request("terminal_find_files", "path" to "")
        cmd == "find" || cmd.startsWith("find ") -> {
            val query = pathAfter("find")
            require(query.isNotBlank() && !query.startsWith("-") && !query.contains(" -")) {
                "Use find NAME, find . -type f, or tree; arbitrary find expressions are not supported."
            }
            request("search_files", "query" to query)
        }
        cmd.startsWith("grep ") || cmd.startsWith("rg ") -> request("search_matches", "query" to arg(cmd.substringAfter(' ')))
        cmd.startsWith("lines ") -> {
            val parts = cmd.removePrefix("lines ").split(' ', limit = 3)
            require(parts.size == 3) { "Usage: lines START COUNT PATH" }
            request("read_lines", "start" to parts[0], "count" to parts[1], "path" to arg(parts[2]))
        }
        else -> error("Unsupported command. Type help. Full isolated Linux shell is not installed.")
    }
}

internal const val PROJECT_TERMINAL_HELP = "pwd | ls [path] | tree [path] | cat path | stat path | find name | grep text | rg text | lines START COUNT PATH | git status | git diff [path] | git log | git branch | git rev-parse HEAD | mkdir [-p] PATH | rm PATH | git rm PATH | git add PATH | git add . (task-owned only) | git commit -m MESSAGE | git fetch | git pull --ff-only | git push | git checkout BRANCH (branch approval). Saved scope applies. For bulk delete use delete_files_batch; for true Linux execution use isolated runner or SSH. Not Bash."
