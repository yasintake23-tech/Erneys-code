package com.erneys.code

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.*
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.Reader
import java.io.Writer
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class RpcFailure(val code: Int, message: String) : Exception(message)
data class RpcEvent(val method: String, val params: JsonObject)
private fun JsonObject.params() = this["params"] as? JsonObject ?: buildJsonObject {}
internal fun JsonObject.child(name: String) = this[name] as? JsonObject ?: buildJsonObject {}

class CodexRpc(
    reader: Reader,
    private val writer: Writer,
    parent: CoroutineScope,
    private val onRequest: suspend (String, JsonObject) -> JsonObject
) : Closeable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + Dispatchers.IO)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val counter = AtomicLong()
    private val events = MutableSharedFlow<RpcEvent>(extraBufferCapacity = 64)
    val notifications = events.asSharedFlow()
    private val closed = AtomicBoolean(false)
    private val source = reader.buffered()
    private val reading = scope.launch {
        try {
            while (isActive) {
                val line = source.readLine() ?: break
                require(line.length <= 12_000_000) { "Codex protocol message exceeds limit" }
                val packet = json.parseToJsonElement(line).jsonObject
                val method = packet.str("method")
                val id = packet["id"]
                when {
                    method.isNotBlank() && id != null -> launch {
                        val reply = runCatching { onRequest(method, packet.params()) }
                        send(buildJsonObject {
                            put("id", id)
                            reply.fold({ put("result", it) }, {
                                putJsonObject("error") { put("code", -32602); put("message", "Request denied by Android host") }
                            })
                        })
                    }
                    method.isNotBlank() -> events.emit(RpcEvent(method, packet.params()))
                    id != null -> {
                        val key = (id as? JsonPrimitive)?.longOrNull ?: continue
                        val waiter = pending.remove(key) ?: continue
                        val error = packet["error"] as? JsonObject
                        if (error == null) waiter.complete(packet["result"] as? JsonObject ?: buildJsonObject {})
                        else {
                            val code = (error["code"] as? JsonPrimitive)?.intOrNull ?: -1
                            waiter.completeExceptionally(RpcFailure(code, "Codex rejected the request ($code)"))
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // Android process teardown can interrupt a blocking pipe read.
            // Report disconnect through pending RPCs, not an uncaught coroutine exception.
        } finally {
            closed.set(true)
            pending.values.forEach { it.completeExceptionally(RpcFailure(-1, "Codex App Server disconnected")) }
        }
    }

    @Synchronized
    private fun send(message: JsonObject) {
        check(!closed.get()) { "Codex App Server disconnected" }
        writer.write(message.toString())
        writer.write("\n")
        writer.flush()
    }

    suspend fun call(method: String, params: JsonObject = buildJsonObject {}): JsonObject = withContext(Dispatchers.IO) {
        val id = counter.incrementAndGet()
        val result = CompletableDeferred<JsonObject>()
        pending[id] = result
        try {
            if (closed.get()) throw RpcFailure(-1, "Codex App Server disconnected")
            send(buildJsonObject { put("id", id); put("method", method); put("params", params) })
            withTimeout(35_000) { result.await() }
        } finally { pending.remove(id) }
    }

    suspend fun initialize(): JsonObject {
        val response = call("initialize", buildJsonObject {
            putJsonObject("clientInfo") {
                put("name", "erneys_code"); put("title", "ERNEYS CODE"); put("version", "1.0.0")
            }
            putJsonObject("capabilities") { put("experimentalApi", true) }
        })
        withContext(Dispatchers.IO) { send(buildJsonObject { put("method", "initialized") }) }
        return response
    }

    override fun close() {
        closed.set(true)
        pending.values.forEach { it.cancel() }
        reading.cancel()
        scope.cancel()
        runCatching { writer.close() }
    }
}

enum class AgentMode { ASK, PLAN, AGENT, REVIEW }

class CodexRuntime private constructor(
    private val process: Process,
    val rpc: CodexRpc,
    private val runtimeWorkspace: File
) : Closeable {
    suspend fun thread(saved: String?, settings: ProviderSettings, tools: JsonArray, ephemeral: Boolean = false): JsonObject {
        val params = buildJsonObject {
            put("cwd", runtimeWorkspace.path)
            put("model", settings.model)
            put("modelProvider", "erneys")
            put("sandbox", "read-only")
            put("approvalPolicy", "on-request")
            put("persistExtendedHistory", true)
            if (saved == null) {
                put("dynamicTools", tools)
                if (ephemeral) put("ephemeral", true)
            } else put("threadId", saved)
        }
        return rpc.call(if (saved == null) "thread/start" else "thread/resume", params).child("thread")
    }

    override fun close() {
        rpc.close()
        process.destroyForcibly()
    }

    companion object {
        fun executable(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libcodex_app_server.so")
        fun compatible(settings: ProviderSettings) = settings.protocol in setOf(Protocol.RESPONSES, Protocol.CHAT, Protocol.MESSAGES)
        fun start(context: Context, scope: CoroutineScope, profile: ProviderProfile, secret: ProfileSecret,
                  requestLimit: Int = 13, onRequest: suspend (String, JsonObject) -> JsonObject): CodexRuntime {
            val binary = executable(context)
            check(binary.isFile && binary.canExecute()) { "Codex ARM64 executable is missing from this build" }
            val settings = profile.settings
            settings.validate()
            check(compatible(settings)) { "This Codex build requires a Responses, Chat Completions or Messages profile" }
            check(secret.key.isNotBlank() || settings.provider.optionalKey) { "Save an API key first" }
            validateHeaders(secret.headers)
            val home = File(context.noBackupFilesDir, "codex/${profile.id}-${profile.destination()}").apply { mkdirs() }
            val sandbox = File(home, "empty-workspace").apply { mkdirs() }
            val temp = File(home, "tmp").apply { mkdirs() }
            val roots = File(home, "system-ca.pem")
            val ca = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            roots.bufferedWriter().use { file ->
                ca.aliases().toList().filter { it.startsWith("system:") }.forEach { alias ->
                    val bytes = ca.getCertificate(alias)?.encoded ?: return@forEach
                    file.appendLine("-----BEGIN CERTIFICATE-----")
                    file.appendLine(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP).chunked(64).joinToString("\n"))
                    file.appendLine("-----END CERTIFICATE-----")
                }
            }
            check(roots.length() > 0) { "Android system CA certificates are unavailable" }
            fun quoted(s: String) = JsonPrimitive(s).toString()
            File(home, "config.toml").writeText(buildString {
                appendLine("model = ${quoted(settings.model)}")
                appendLine("model_provider = \"erneys\"")
                appendLine("model_context_window = ${settings.context}")
                if (settings.reasoning.isNotBlank()) appendLine("model_reasoning_effort = ${quoted(settings.reasoning)}")
                appendLine("web_search = \"disabled\"")
                appendLine("sandbox_mode = \"read-only\"")
                appendLine("cli_auth_credentials_store = \"file\"")
                appendLine("[analytics]")
                appendLine("enabled = false")
                appendLine("[model_providers.erneys]")
                appendLine("name = \"ERNEYS CODE\"")
                appendLine("base_url = ${quoted(settings.base().toString())}")
                appendLine("wire_api = \"responses\"")
                appendLine("requires_openai_auth = false")
                appendLine("supports_websockets = false")
                appendLine("request_max_retries = 0")
                appendLine("stream_max_retries = 0")
                appendLine("stream_idle_timeout_ms = ${settings.timeout * 1000}")
                if (secret.key.isNotBlank() && settings.protocol != Protocol.MESSAGES) appendLine("env_key = \"ERNEYS_PROVIDER_KEY\"")
                if (settings.protocol == Protocol.MESSAGES) {
                    appendLine("[model_providers.erneys.http_headers]")
                    appendLine("anthropic-version = \"2023-06-01\"")
                }
                if (secret.headers.isNotEmpty() || settings.protocol == Protocol.MESSAGES) {
                    appendLine("[model_providers.erneys.env_http_headers]")
                    if (settings.protocol == Protocol.MESSAGES) appendLine("x-api-key = \"ERNEYS_PROVIDER_KEY\"")
                    secret.headers.keys.forEachIndexed { index, name ->
                        appendLine("${quoted(name)} = \"ERNEYS_HEADER_$index\"")
                    }
                }
            })
            val process = ProcessBuilder(binary.path).directory(sandbox)
                .redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).apply {
                    environment().clear()
                    environment()["HOME"] = home.path
                    environment()["CODEX_HOME"] = home.path
                    environment()["CODEX_CA_CERTIFICATE"] = roots.path
                    environment()["TMPDIR"] = temp.path
                    environment()["PATH"] = "/nonexistent"
                    environment()["ERNEYS_PROVIDER_KEY"] = secret.key
                    environment()["ERNEYS_REQUEST_LIMIT"] = requestLimit.coerceIn(1, 13).toString()
                    environment()["ERNEYS_MAX_OUTPUT_TOKENS"] = settings.maxTokens.toString()
                    if (settings.protocol == Protocol.CHAT) {
                        environment()["ERNEYS_CHAT_COMPLETIONS"] = "1"
                        if (settings.provider == Provider.OPENAI) environment()["ERNEYS_CHAT_MAX_COMPLETION_TOKENS"] = "1"
                        if (settings.provider in setOf(Provider.OPENAI, Provider.BEDROCK, Provider.OPENROUTER)) {
                            environment()["ERNEYS_CHAT_USAGE"] = "1"
                        }
                        if (settings.reasoning.isNotBlank()) environment()["ERNEYS_CHAT_REASONING"] = settings.reasoning
                        settings.temperature?.let { environment()["ERNEYS_CHAT_TEMPERATURE"] = it.toString() }
                    }
                    if (settings.protocol == Protocol.MESSAGES) {
                        environment()["ERNEYS_ANTHROPIC_MESSAGES"] = "1"
                        settings.temperature?.let { environment()["ERNEYS_CHAT_TEMPERATURE"] = it.toString() }
                    }
                    secret.headers.values.forEachIndexed { index, value -> environment()["ERNEYS_HEADER_$index"] = value }
                }.start()
            return CodexRuntime(process, CodexRpc(process.inputStream.reader(), process.outputStream.writer(), scope, onRequest), sandbox)
        }
    }
}

class WorkspaceTools(private val workspace: Workspace, private val project: String, private val knownSecrets: List<String>) {
    var mode: AgentMode = AgentMode.ASK
    var steps = 0
    val proposals = linkedMapOf<String, Change>()
    fun schema() = buildJsonArray {
        fun tool(name: String, description: String, fields: List<String>, required: List<String>) = addJsonObject {
            put("name", name)
            put("description", description)
            putJsonObject("inputSchema") {
                put("type", "object")
                put("additionalProperties", false)
                putJsonObject("properties") { fields.forEach { field -> putJsonObject(field) { put("type", "string") } } }
                putJsonArray("required") { required.forEach { add(it) } }
            }
        }
        tool("list_files", "List a project folder using a workspace-relative path. Use an empty path for the root.", listOf("path"), listOf("path"))
        tool("read_file", "Read a workspace text file. Output is capped at 12000 characters.", listOf("path"), listOf("path"))
        tool("search_code", "Find files containing a case-insensitive literal string.", listOf("query"), listOf("query"))
        tool("git_status", "Describe changes in the local project Git repository.", emptyList(), emptyList())
        tool("git_diff", "Read a bounded unstaged Git diff, optionally filtered by project-relative file.", listOf("path"), listOf("path"))
        tool("propose_file", "Propose a complete text replacement or new file for user review. This tool cannot write files.", listOf("path", "text"), listOf("path", "text"))
    }

    private fun protect(text: String): String {
        var value = text
        knownSecrets.filter { it.length >= 4 }.forEach { value = value.replace(it, "[redacted]") }
        return value.replace(Regex("(?i)(github_pat_|gh[pousr]_|sk-(?:ant-)?|ABS)[A-Za-z0-9_+/=-]{12,}"), "[redacted]")
    }

    @Synchronized
    fun handle(method: String, params: JsonObject): JsonObject {
        if (method.endsWith("/requestApproval")) {
            return buildJsonObject { put("decision", "decline") }
        }
        require(method == "item/tool/call")
        val outcome = runCatching {
            check(++steps <= 12) { "Tool budget reached" }
            val args = params.child("arguments")
            fun arg(name: String) = (args[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: error("Expected string parameter: $name")
            fun path(): String {
                val value = arg("path")
                require(value.split('/').none { it.startsWith(".env", true) || it.endsWith(".pem", true) ||
                    it.endsWith(".keystore", true) || it.endsWith(".jks", true) || it.equals("credentials", true) }) {
                    "Credential file excluded"
                }
                workspace.resolve(project, value)
                return value
            }
            when (params.str("tool")) {
                "list_files" -> workspace.children(project, path()).take(200).joinToString("\n") { it.name + if (it.isDirectory) "/" else "" }
                "read_file" -> workspace.read(project, path()).take(12_000)
                "search_code" -> workspace.search(project, arg("query").take(250), true).take(50).joinToString("\n")
                "git_status" -> LocalGit(workspace.root(project)).status().joinToString("\n")
                "git_diff" -> LocalGit(workspace.root(project)).diff(path(), false).take(12_000)
                "propose_file" -> {
                    check(mode == AgentMode.AGENT) { "File proposals require Agent mode" }
                    val relative = path()
                    require(relative.isNotBlank() && proposals.size < 20)
                    val replacement = arg("text")
                    require(replacement.length <= 50_000 && protect(replacement) == replacement) { "Invalid or sensitive replacement" }
                    val before = workspace.resolve(project, relative).takeIf(File::exists)?.let { workspace.read(project, relative) }
                    check(before?.startsWith("version https://git-lfs.github.com/spec/v1") != true)
                    proposals[relative] = Change(relative, before, replacement)
                    "Change added to the review queue. The workspace has not been written."
                }
                else -> error("Unsupported tool")
            }
        }
        return buildJsonObject {
            put("success", outcome.isSuccess)
            putJsonArray("contentItems") { addJsonObject {
                put("type", "inputText")
                put("text", protect(outcome.getOrElse { "Tool failed: ${it.message.orEmpty().take(160)}" }).take(12_000))
            } }
        }
    }
}
