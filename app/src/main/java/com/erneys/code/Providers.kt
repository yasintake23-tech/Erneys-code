package com.erneys.code

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

enum class Provider(val chatBase: String = "") {
    BEDROCK, OPENAI, ANTHROPIC, GEMINI, CUSTOM, OPENROUTER("https://openrouter.ai/api/v1"),
    GROQ("https://api.groq.com/openai/v1"),
    HUGGING_FACE("https://router.huggingface.co/v1"),
    DEEPSEEK("https://api.deepseek.com/v1"),
    MISTRAL("https://api.mistral.ai/v1"),
    CEREBRAS("https://api.cerebras.ai/v1"),
    TOGETHER("https://api.together.xyz/v1"),
    NVIDIA_NIM("https://integrate.api.nvidia.com/v1"),
    FIREWORKS("https://api.fireworks.ai/inference/v1"),
    SAMBANOVA("https://api.sambanova.ai/v1"),
    XAI("https://api.x.ai/v1"),
    OLLAMA, LM_STUDIO;

    val optionalKey get() = this == OLLAMA || this == LM_STUDIO
}
enum class Protocol { RESPONSES, CHAT, MESSAGES, CONVERSE, GEMINI }

@Serializable
data class ProviderSettings(
    val provider: Provider = Provider.BEDROCK,
    val imageInputEnabled: Boolean = false,
    val autoContext: Boolean = false,
    val autoOutput: Boolean = false,
    val discoveredContext: Int? = null,
    val discoveredOutput: Int? = null,
    val protocol: Protocol = Protocol.RESPONSES,
    val region: String = "us-east-1",
    val endpoint: String = "",
    val model: String = "",
    val maxTokens: Int = 2048,
    val temperature: Double? = null,
    val reasoning: String = "",
    val timeout: Int = 90,
    val context: Int = 16000,
    val inputPrice: Double? = null,
    val outputPrice: Double? = null,
    val startingCredit: Double? = null,
    val requestLimit: Double? = null,
    val sessionLimit: Double? = null,
    val dailyLimit: Double? = null,
    val quotaFriendly: Boolean = true,
    val tokenizer: String = "auto"
) {
    fun protocols(): List<Protocol> = when (provider) {
        Provider.BEDROCK -> listOf(Protocol.RESPONSES, Protocol.CHAT, Protocol.MESSAGES, Protocol.CONVERSE)
        Provider.OPENAI, Provider.CUSTOM -> listOf(Protocol.RESPONSES, Protocol.CHAT)
        Provider.XAI, Provider.OLLAMA, Provider.LM_STUDIO -> listOf(Protocol.CHAT, Protocol.RESPONSES)
        Provider.ANTHROPIC -> listOf(Protocol.MESSAGES)
        Provider.GEMINI -> listOf(Protocol.GEMINI)
        else -> listOf(Protocol.CHAT)
    }

    fun base(): HttpUrl {
        require(protocol in protocols()) { "Unsupported provider protocol" }
        if (provider == Provider.BEDROCK) {
            require(region.matches(Regex("[a-z]{2}(-[a-z]+)+-[0-9]+"))) { "Invalid AWS region" }
        }
        val default = when (provider) {
            Provider.BEDROCK -> when (protocol) {
                Protocol.RESPONSES, Protocol.CHAT -> "https://bedrock-runtime.$region.amazonaws.com/openai/v1"
                Protocol.MESSAGES -> "https://bedrock-runtime.$region.amazonaws.com/anthropic/v1"
                else -> "https://bedrock-runtime.$region.amazonaws.com"
            }
            Provider.OPENAI -> "https://api.openai.com/v1"
            Provider.ANTHROPIC -> "https://api.anthropic.com/v1"
            Provider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
            else -> provider.chatBase
        }
        val base = endpoint.trim().ifEmpty { default }
        require(base.isNotBlank()) { "Enter the HTTPS API base URL" }
        val url = base.trimEnd('/').toHttpUrl()
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
            "Use an HTTPS API base URL without credentials, a query or a fragment"
        }
        if (provider == Provider.BEDROCK) {
            require(url.host == "bedrock-runtime.$region.amazonaws.com" || url.host == "bedrock-mantle.$region.api.aws") {
                "Endpoint must match the selected AWS region"
            }
            require(protocol != Protocol.CONVERSE || url.host.startsWith("bedrock-runtime.")) { "Converse requires Bedrock Runtime" }
        }
        return url
    }

    fun validate(requireModel: Boolean = true) {
        base()
        require((!requireModel || model.isNotBlank()) && model.length <= 512 && model.none(Char::isISOControl)) { "Enter a documented model ID" }
        require(maxTokens in 1..262144 && timeout in 5..600 && context in 512..2000000)
        require(tokenizer in setOf("auto", "estimate", "o200k_base", "cl100k_base", "p50k_base", "r50k_base")) {
            "Unknown tokenizer selection"
        }
        require(temperature == null || temperature.isFinite() && temperature in 0.0..2.0 &&
            (protocol !in listOf(Protocol.MESSAGES, Protocol.CONVERSE) || temperature <= 1.0))
        require(reasoning in listOf("", "none", "minimal", "low", "medium", "high", "xhigh"))
        require(reasoning.isBlank() || protocol in listOf(Protocol.RESPONSES, Protocol.CHAT))
        require(listOfNotNull(inputPrice, outputPrice, startingCredit, requestLimit, sessionLimit, dailyLimit)
            .all { it.isFinite() && it >= 0 })
    }
}

@Serializable
data class Turn(val role: String, val text: String, val images: List<PromptImage> = emptyList())

// Groq publishes these limits for its hosted GPT OSS models. An arbitrary model
// ID does not imply a window or an output allowance.
internal fun ProviderSettings.effectiveLimits(): ProviderSettings {
    val documented = provider == Provider.GROQ && model in setOf("openai/gpt-oss-120b", "openai/gpt-oss-20b")
    val window = if (autoContext) discoveredContext ?: if (documented) 131_072 else context else context
    val advertised = if (autoOutput) discoveredOutput ?: if (documented) 65_536 else maxTokens else maxTokens
    val output = if (autoOutput) minOf(advertised, (window - 256).coerceAtLeast(1)) else advertised
    return copy(context = window, maxTokens = output)
}

internal fun ProviderSettings.canAttachImages() = imageInputEnabled
internal fun ProviderSettings.isJarvisResponses(): Boolean = provider == Provider.CUSTOM &&
    protocol == Protocol.RESPONSES && runCatching { base().host == "jarvisai.to" && base().encodedPath.trimEnd('/') == "/v1" }.getOrDefault(false)

internal fun ProviderSettings.reasoningOptions(): List<String> = when {
    isJarvisResponses() && model == "gpt-6.3-astra" -> listOf("low", "medium", "high", "xhigh")
    // Sol/older Astra and other custom deployments: experimental user choice, not a verified capability.
    provider == Provider.CUSTOM && protocol in setOf(Protocol.RESPONSES, Protocol.CHAT) -> listOf("low", "medium", "high", "xhigh")
    provider == Provider.GROQ && model.startsWith("openai/gpt-oss-") && protocol == Protocol.CHAT ->
        listOf("low", "medium", "high")
    provider == Provider.OPENAI && (model.matches(Regex("o[134](-.*)?")) || model.startsWith("gpt-5")) &&
        protocol in setOf(Protocol.RESPONSES, Protocol.CHAT) ->
        if (model.startsWith("gpt-5.2") || model.startsWith("gpt-5.3") || model.startsWith("gpt-5.4"))
            listOf("low", "medium", "high", "xhigh") else listOf("low", "medium", "high")
    else -> emptyList()
}
data class Tokens(val input: Long? = null, val output: Long? = null, val cached: Long? = null, val reasoning: Long? = null) {
    fun merge(other: Tokens) = Tokens(other.input ?: input, other.output ?: output, other.cached ?: cached, other.reasoning ?: reasoning)
}
sealed interface InferenceEvent {
    data class Text(val value: String) : InferenceEvent
    data class Count(val value: Tokens) : InferenceEvent
}
class ProviderFailure(message: String, val status: Int? = null, val retryAfterSeconds: Long? = null,
                      val retryableRateLimit: Boolean = false) : IOException(message)

internal fun normalizeProviderKey(value: String): String = value.trim().removeSurrounding("\"").removeSurrounding("'").trim()
    .replaceFirst(Regex("^(Authorization:\\s*)?Bearer\\s+", RegexOption.IGNORE_CASE), "").trim()

internal fun ProviderFailure.rateRetryDelay(): Long? {
    if (status in setOf(502, 503, 504)) return (retryAfterSeconds ?: 3L).takeIf { it in 1..30 }
    if (status != 429 || !retryableRateLimit) return null
    return (retryAfterSeconds ?: 60L).takeIf { it in 1..90 }?.plus(1)
}

internal fun suggestedProvider(key: String): Provider? = when {
    key.startsWith("csk-") -> Provider.CEREBRAS
    key.startsWith("gsk_") -> Provider.GROQ
    key.startsWith("hf_") -> Provider.HUGGING_FACE
    key.startsWith("sk-ant-") -> Provider.ANTHROPIC
    key.startsWith("sk-or-") -> Provider.OPENROUTER
    key.startsWith("sk-proj-") || key.startsWith("sk-svcacct-") -> Provider.OPENAI
    key.startsWith("AIza") -> Provider.GEMINI
    key.startsWith("nvapi-") -> Provider.NVIDIA_NIM
    key.startsWith("xai-") -> Provider.XAI
    key.startsWith("ABSK") -> Provider.BEDROCK
    else -> null // Generic sk- keys are ambiguous. Never guess their destination.
}

internal fun quickProviderSettings(provider: Provider): ProviderSettings {
    val base = ProviderSettings(provider = provider, timeout = 180, autoContext = true, autoOutput = true)
    return base.copy(protocol = base.protocols().first())
}

internal fun ProviderSettings.usesQuotaGuard() = quotaFriendly && provider == Provider.GROQ &&
    model in setOf("openai/gpt-oss-120b", "openai/gpt-oss-20b") && base().host == "api.groq.com"

/** Documented capability rules are scoped to the actual first-party endpoint.
 * Unknown/custom deployments keep their explicitly selected parameters. */
internal fun ProviderSettings.safeWireSettings(): ProviderSettings {
    val host = runCatching { base().host }.getOrNull()
    val groqOss = provider == Provider.GROQ && host == "api.groq.com" &&
        model in setOf("openai/gpt-oss-120b", "openai/gpt-oss-20b") && protocol == Protocol.CHAT
    if (groqOss) return copy(reasoning = reasoning.takeIf { it in setOf("low", "medium", "high") }.orEmpty())
    val openAiReasoning = provider == Provider.OPENAI && host == "api.openai.com" &&
        protocol in setOf(Protocol.CHAT, Protocol.RESPONSES) &&
        (model.matches(Regex("o[134](-.*)?")) || model.matches(Regex("gpt-5(?:\\.\\d+)?(?:-(?:mini|nano|pro|codex|\\d{4}-\\d{2}-\\d{2}))*"))) &&
        reasoning != "none"
    return if (openAiReasoning) copy(temperature = null) else this
}

internal fun ProviderSettings.requestLimits(): ProviderSettings {
    val effective = effectiveLimits().safeWireSettings()
    if (!effective.quotaFriendly) return effective
    if (effective.usesQuotaGuard()) {
        // The provider's advertised model window is not its free-tier throughput quota.
        return effective.copy(context = minOf(effective.context, 8000),
            maxTokens = minOf(effective.maxTokens, 1536),
            reasoning = effective.reasoning.ifBlank { "low" })
    }
    // Auto-discovery gives capacity, not the budget needed for every request.
    // Preserve manual limits and the user's explicit opt-out from economical mode.
    val window = if (effective.autoContext) minOf(effective.context, 32_768) else effective.context
    val output = if (effective.autoOutput) minOf(effective.maxTokens, 4096, (window - 256).coerceAtLeast(1))
        else effective.maxTokens
    return effective.copy(context = window, maxTokens = output)
}

internal fun isRateLimited(error: Throwable): Boolean =
    (error as? ProviderFailure)?.status == 429 ||
        error.message.orEmpty().contains(Regex("\\b429\\b|rate limit|too many requests", RegexOption.IGNORE_CASE))

internal fun retryAfterSeconds(value: String?): Long? =
    value?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it <= 86400 }
        ?.let { kotlin.math.ceil(it).toLong().coerceAtLeast(1) }


fun roughTokens(text: String): Long = (text.toByteArray().size.toLong() + 2) / 3
fun estimate(settings: ProviderSettings, input: Long, output: Long): Double? {
    val inPrice = settings.inputPrice ?: return null
    val outPrice = settings.outputPrice ?: return null
    return (input * inPrice + output * outPrice) / 1_000_000
}
fun enforceBudget(settings: ProviderSettings, input: Long, session: Double, daily: Double): Double? {
    val predicted = estimate(settings, input, settings.maxTokens.toLong())
    val limited = listOf(settings.requestLimit, settings.sessionLimit, settings.dailyLimit).any { it != null }
    require(!limited || predicted != null) { "Set both model prices to enforce spending limits" }
    if (predicted != null) {
        require(settings.requestLimit == null || predicted <= settings.requestLimit) { "Request spending limit reached" }
        require(settings.sessionLimit == null || predicted + session <= settings.sessionLimit) { "Session spending limit reached" }
        require(settings.dailyLimit == null || predicted + daily <= settings.dailyLimit) { "Daily spending limit reached" }
    }
    return predicted
}

private fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.arr(key: String) = (this[key] as? JsonArray).orEmpty()
private fun JsonObject.num(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonElement?.objectOrEmpty() = this as? JsonObject ?: JsonObject(emptyMap())
internal val media = "application/json".toMediaType()
internal fun safeHttp() = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).build()

@Serializable
data class DiscoveredModel(
    val id: String, val contextWindow: Int?, val outputLimit: Int? = null,
    val name: String = "", val chatUsable: Boolean? = null,
    val vision: Boolean? = null, val tools: Boolean? = null, val reasoning: Boolean? = null
)

internal fun parseDiscoveredModel(provider: Provider, model: JsonObject): DiscoveredModel? {
    val name = model.str("id").ifBlank { model.str("name").removePrefix("models/") }
    if (name.isBlank() || name.length > 512 || name.any(Char::isISOControl)) return null
    fun positive(obj: JsonObject, keys: List<String>, limit: Int): Int? =
        keys.firstNotNullOfOrNull { key -> obj.num(key)?.takeIf { it in 1..limit.toLong() }?.toInt() }
    fun strings(obj: JsonObject, key: String) =
        obj.arr(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val architecture = model.obj("architecture")
    val inputs = strings(architecture, "input_modalities")
    val outputs = strings(architecture, "output_modalities")
    val parameters = strings(model, "supported_parameters")
    val methods = strings(model, "supportedGenerationMethods")
    val active = (model["active"] as? JsonPrimitive)?.booleanOrNull
    val documentedOss = provider == Provider.GROQ && name in setOf("openai/gpt-oss-120b", "openai/gpt-oss-20b")
    val chat = when {
        active == false -> false
        methods.isNotEmpty() -> "generateContent" in methods
        outputs.isNotEmpty() -> "text" in outputs
        documentedOss -> true
        else -> null
    }
    return DiscoveredModel(name,
        positive(model, listOf("context_length", "context_window", "inputTokenLimit", "max_context_length", "max_input_tokens"), 2_000_000)
            ?: if (documentedOss) 131_072 else null,
        positive(model, listOf("max_output_tokens", "outputTokenLimit", "max_completion_tokens"), 262_144)
            ?: positive(model.obj("top_provider"), listOf("max_completion_tokens"), 262_144)
            ?: if (documentedOss) 65_536 else null,
        model.str("displayName").ifBlank { model.str("display_name") }.ifBlank {
            if (model.str("id").isNotBlank()) model.str("name") else ""
        }.take(160),
        chat,
        if (inputs.isNotEmpty()) "image" in inputs else if (documentedOss) false else null,
        if (parameters.isNotEmpty()) "tools" in parameters else if (documentedOss) true else null,
        if (parameters.isNotEmpty()) "reasoning" in parameters || "reasoning_effort" in parameters else if (documentedOss) true else null)
}

internal fun ProviderSettings.withDiscoveredModel(model: DiscoveredModel): ProviderSettings {
    require(model.chatUsable != false) { "This model does not support the current chat protocol" }
    val same = this.model == model.id
    return copy(model = model.id,
        context = if (same) context else 16000,
        maxTokens = if (same) maxTokens else 2048,
        temperature = if (same) temperature else null,
        discoveredContext = model.contextWindow?.takeIf { it >= 512 },
        discoveredOutput = model.outputLimit,
        autoContext = true, autoOutput = true,
        imageInputEnabled = model.vision ?: if (same) imageInputEnabled else false,
        reasoning = if (same) reasoning else "",
        // Model-specific manual prices must not be inherited by a different model.
        inputPrice = if (same) inputPrice else null,
        outputPrice = if (same) outputPrice else null)
}


class Inference(private val http: OkHttpClient = safeHttp()) {
    private fun auth(s: ProviderSettings, key: String, headers: Map<String, String>): Request.Builder {
        require(key.isNotBlank() || s.provider.optionalKey) { "Save an API key first" }
        validateHeaders(headers)
        return Request.Builder().apply {
            if (key.isNotBlank()) when (s.protocol) {
                Protocol.MESSAGES -> header("x-api-key", key).header("anthropic-version", "2023-06-01")
                Protocol.GEMINI -> header("x-goog-api-key", key)
                else -> header("Authorization", "Bearer $key")
            }
            headers.forEach { (name, value) -> header(name, value) }
        }
    }

    fun request(s: ProviderSettings, key: String, turns: List<Turn>, stream: Boolean, headers: Map<String, String> = emptyMap()): Request {
        s.validate()
        val wire = s.safeWireSettings()
        val endpoint = s.base().newBuilder()
        when (s.protocol) {
            Protocol.RESPONSES -> endpoint.addPathSegment("responses")
            Protocol.CHAT -> endpoint.addPathSegments("chat/completions")
            Protocol.MESSAGES -> endpoint.addPathSegment("messages")
            Protocol.CONVERSE -> endpoint.addPathSegment("model").addPathSegment(s.model)
                .addPathSegment(if (stream) "converse-stream" else "converse")
            Protocol.GEMINI -> {
                endpoint.addPathSegment("models").addPathSegment(s.model.removePrefix("models/") +
                    if (stream) ":streamGenerateContent" else ":generateContent")
                if (stream) endpoint.addQueryParameter("alt", "sse")
            }
        }
        val system = turns.filter { it.role == "system" }.joinToString("\n\n") { it.text }
        val ordinary = turns.filter { it.role != "system" }
        require(turns.none { it.images.isNotEmpty() && (it.role != "user" || !s.canAttachImages()) }) {
            "Image input is not enabled for this model"
        }
        fun plain(messages: List<Turn>) = buildJsonArray {
            messages.forEach { turn -> addJsonObject {
                put("role", turn.role)
                if (turn.images.isEmpty()) put("content", turn.text) else putJsonArray("content") {
                    addJsonObject { put("type", if (s.protocol == Protocol.RESPONSES) "input_text" else "text"); put("text", turn.text) }
                    turn.images.forEach { image -> addJsonObject {
                        val url = "data:${image.mime};base64,${image.base64}"
                        when (s.protocol) {
                            Protocol.RESPONSES -> { put("type", "input_image"); put("image_url", url) }
                            Protocol.CHAT -> { put("type", "image_url"); putJsonObject("image_url") { put("url", url) } }
                            Protocol.MESSAGES -> {
                                put("type", "image")
                                putJsonObject("source") { put("type", "base64"); put("media_type", image.mime); put("data", image.base64) }
                            }
                            else -> error("Unsupported image protocol")
                        }
                    } }
                }
            } }
        }
        val body = buildJsonObject {
            when (s.protocol) {
                Protocol.RESPONSES -> {
                    put("model", s.model); put("input", plain(turns)); put("max_output_tokens", s.maxTokens)
                    put("store", false); put("stream", stream)
                    wire.temperature?.let { put("temperature", it) }
                    if (wire.reasoning.isNotBlank()) putJsonObject("reasoning") { put("effort", wire.reasoning) }
                }
                Protocol.CHAT -> {
                    put("model", s.model); put("messages", plain(turns)); put("stream", stream)
                    put(if (s.provider in setOf(Provider.OPENAI, Provider.GROQ)) "max_completion_tokens" else "max_tokens", s.maxTokens)
                    if (stream && s.provider in listOf(Provider.OPENAI, Provider.BEDROCK, Provider.OPENROUTER)) putJsonObject("stream_options") { put("include_usage", true) }
                    wire.temperature?.let { put("temperature", it) }
                    if (wire.reasoning.isNotBlank()) put("reasoning_effort", wire.reasoning)
                }
                Protocol.MESSAGES -> {
                    put("model", s.model); put("messages", plain(ordinary)); put("stream", stream)
                    put("max_tokens", s.maxTokens)
                    if (system.isNotBlank()) put("system", system)
                    wire.temperature?.let { put("temperature", it) }
                }
                Protocol.CONVERSE -> {
                    putJsonArray("messages") {
                        ordinary.forEach { turn -> addJsonObject {
                            put("role", turn.role)
                            putJsonArray("content") {
                                addJsonObject { put("text", turn.text) }
                                turn.images.forEach { image -> addJsonObject {
                                    putJsonObject("image") {
                                        put("format", image.mime.substringAfter('/'))
                                        putJsonObject("source") { put("bytes", image.base64) }
                                    }
                                } }
                            }
                        } }
                    }
                    if (system.isNotBlank()) putJsonArray("system") { addJsonObject { put("text", system) } }
                    putJsonObject("inferenceConfig") {
                        put("maxTokens", s.maxTokens)
                        wire.temperature?.let { put("temperature", it) }
                    }
                }
                Protocol.GEMINI -> {
                    putJsonArray("contents") {
                        ordinary.forEach { turn -> addJsonObject {
                            put("role", if (turn.role == "assistant") "model" else "user")
                            putJsonArray("parts") {
                                addJsonObject { put("text", turn.text) }
                                turn.images.forEach { image -> addJsonObject {
                                    putJsonObject("inline_data") { put("mime_type", image.mime); put("data", image.base64) }
                                } }
                            }
                        } }
                    }
                    if (system.isNotBlank()) putJsonObject("systemInstruction") {
                        putJsonArray("parts") { addJsonObject { put("text", system) } }
                    }
                    putJsonObject("generationConfig") {
                        put("maxOutputTokens", s.maxTokens)
                        wire.temperature?.let { put("temperature", it) }
                    }
                }
            }
        }
        return auth(s, key, headers).url(endpoint.build()).post(body.toString().toRequestBody(media)).build()
    }

    fun discover(s: ProviderSettings, key: String, headers: Map<String, String> = emptyMap()): List<DiscoveredModel> {
        require(s.protocol != Protocol.CONVERSE) { "Converse bearer keys do not list control-plane models. Enter a model ID." }
        val base = s.base()
        val endpoint = base.newBuilder().addPathSegment("models").apply {
            if (s.provider == Provider.OPENROUTER && base.host == "openrouter.ai") addPathSegment("user")
        }.build()
        val discovered = linkedMapOf<String, DiscoveredModel>()
        val seen = hashSetOf<String>()
        var cursor: String? = null
        val client = http.newBuilder().readTimeout(s.timeout.toLong(), TimeUnit.SECONDS).callTimeout(s.timeout.toLong(), TimeUnit.SECONDS).build()
        repeat(100) {
            val url = endpoint.newBuilder().apply {
                if (s.protocol == Protocol.GEMINI) {
                    addQueryParameter("pageSize", "100")
                    cursor?.let { addQueryParameter("pageToken", it) }
                } else if (s.protocol == Protocol.MESSAGES && s.provider == Provider.ANTHROPIC) {
                    addQueryParameter("limit", "100")
                    cursor?.let { addQueryParameter("after_id", it) }
                }
            }.build()
            val body = client.newCall(auth(s, key, headers).url(url).build()).execute().use { response ->
                checkResponse(response)
                json.parseToJsonElement(response.body!!.string()).jsonObject
            }
            (body.arr("data") + body.arr("models")).forEach {
                parseDiscoveredModel(s.provider, it.objectOrEmpty())?.let { model -> discovered[model.id] = model }
            }
            cursor = when {
                s.protocol == Protocol.GEMINI -> body.str("nextPageToken").ifBlank { null }
                s.provider == Provider.ANTHROPIC && (body["has_more"] as? JsonPrimitive)?.booleanOrNull == true ->
                    body.str("last_id").ifBlank { error("Model listing did not provide a next cursor") }
                else -> null
            }
            if (cursor == null) return discovered.values.sortedBy { it.id.lowercase() }
            check(seen.add(cursor!!)) { "Provider repeated a model-list cursor" }
        }
        error("Model catalog exceeded the pagination safety budget; retry or select a model manually.")
    }

    fun stream(s: ProviderSettings, key: String, turns: List<Turn>, stream: Boolean = true,
               headers: Map<String, String> = emptyMap(), retryRateLimit: Boolean = false,
               onRateWait: (Long) -> Unit = {}) = callbackFlow<InferenceEvent> {
        val call = http.newBuilder().readTimeout(s.timeout.toLong(), TimeUnit.SECONDS)
            .callTimeout(if (stream) minOf(1200L, s.timeout.toLong() * 2) else s.timeout.toLong(), TimeUnit.SECONDS).build()
            .newCall(request(s, key, turns, stream, headers))
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { result ->
                        checkResponse(result)
                        val source = result.body!!.source()
                        fun emit(event: InferenceEvent) {
                            if (trySend(event).isFailure) {
                                if (call.isCanceled()) return
                                kotlinx.coroutines.runBlocking { send(event) }
                            }
                        }
                        when {
                            !stream -> events(s.protocol, json.parseToJsonElement(source.readUtf8()).jsonObject, "", false).forEach(::emit)
                            s.protocol == Protocol.CONVERSE -> awsEvents(source) { type, data ->
                                events(s.protocol, data, type, true).forEach(::emit)
                            }
                            else -> sse(source) { type, data -> events(s.protocol, data, type, true).forEach(::emit) }
                        }
                    }
                    close()
                } catch (error: Exception) { close(error) }
            }
        })
        awaitClose { call.cancel() }
    }.retryWhen { cause, attempt ->
        val wait = (cause as? ProviderFailure)?.rateRetryDelay()
        if (!retryRateLimit || attempt != 0L || wait == null ||
            listOf(s.requestLimit, s.sessionLimit, s.dailyLimit).any { it != null }) false
        else {
            // Typed HTTP failures happen before the response stream; never replay emitted text.
            onRateWait(wait)
            delay(wait * 1000)
            true
        }
    }
}

internal fun checkResponse(response: Response) {
    if (response.isSuccessful) return
    val body = runCatching { json.parseToJsonElement(response.peekBody(16384).string()).jsonObject }.getOrNull()
    val type = listOf(body?.str("__type"), body?.str("code"), body?.obj("error")?.str("type"), body?.obj("error")?.str("code"))
        .filterNotNull().joinToString(" ")
    val description = when {
        type.contains("ValidationException") -> "AWS validation failed. Check region, model ID and parameters."
        type.contains("AccessDeniedException") || response.code == 403 -> "Access denied. Check model access, account verification and credential permissions."
        type.contains("quota", ignoreCase = true) || response.code == 402 -> "Provider quota or billing limit reached."
        response.code == 401 -> "Authentication failed. Check the key and its expiration."
        response.code == 404 -> "Endpoint or model is unavailable."
        response.code == 429 -> "Provider rate limit reached."
        response.code == 400 -> "Request rejected. Check the model and supported parameters."
        response.code >= 500 -> "Provider service error."
        else -> "API request rejected."
    }
    val detail = listOf(body?.str("message"), body?.obj("error")?.str("message"), type).filterNotNull().joinToString(" ").lowercase()
    val header = response.header("Retry-After")
    val seconds = retryAfterSeconds(header)
    val retryable = response.code == 429 && (header == null || seconds != null) &&
        listOf("request too large", "reduce your message", "insufficient_quota", "daily limit").none { it in detail }
    throw ProviderFailure("HTTP ${response.code}. $description", response.code, seconds, retryable)
}

internal fun sse(source: BufferedSource, emit: (String, JsonObject) -> Unit) {
    var type = ""
    val data = mutableListOf<String>()
    fun flush() {
        val payload = data.joinToString("\n")
        if (payload.isNotBlank() && payload != "[DONE]") emit(type, json.parseToJsonElement(payload).jsonObject)
        data.clear()
        type = ""
    }
    while (!source.exhausted()) {
        val line = source.readUtf8LineStrict(2_000_000)
        when {
            line.isEmpty() -> flush()
            line.startsWith("event:") -> type = line.substringAfter(':').trimStart()
            line.startsWith("data:") -> data += line.substringAfter(':').trimStart()
        }
    }
    flush()
}

internal fun awsEvents(source: BufferedSource, emit: (String, JsonObject) -> Unit) {
    fun crc(bytes: ByteArray, offset: Int, count: Int) = CRC32().apply { update(bytes, offset, count) }.value.toInt()
    while (!source.exhausted()) {
        val prelude = source.readByteArray(12)
        val buffer = java.nio.ByteBuffer.wrap(prelude)
        val length = buffer.int
        val headerLength = buffer.int
        require(length in 16..2_000_000 && headerLength in 0..length - 16 && buffer.int == crc(prelude, 0, 8)) {
            "Invalid Bedrock event prelude"
        }
        val frame = prelude + source.readByteArray((length - 12).toLong())
        val expected = java.nio.ByteBuffer.wrap(frame, length - 4, 4).int
        require(expected == crc(frame, 0, length - 4)) { "Invalid Bedrock event checksum" }
        val headers = java.nio.ByteBuffer.wrap(frame, 12, headerLength).slice()
        val values = mutableMapOf<String, String>()
        while (headers.hasRemaining()) {
            val name = ByteArray(headers.get().toInt() and 255).also { headers.get(it) }.decodeToString()
            require(headers.get().toInt() == 7) { "Invalid Bedrock event header" }
            values[name] = ByteArray(headers.short.toInt() and 65535).also { headers.get(it) }.decodeToString()
        }
        if (values[":message-type"] != "event") throw ProviderFailure("Bedrock streaming request failed.")
        val type = values[":event-type"].orEmpty()
        val payload = frame.decodeToString(12 + headerLength, length - 4)
        emit(type, json.parseToJsonElement(payload).jsonObject)
    }
}

internal fun events(protocol: Protocol, chunk: JsonObject, name: String, stream: Boolean): List<InferenceEvent> = buildList {
    val type = chunk.str("type").ifBlank { name }
    if ("error" in chunk || type in setOf("error", "response.failed", "response.incomplete")) {
        // Do not expose provider payloads; they can echo credentials or source code.
        val error = chunk.obj("error")
        val diagnostic = listOf(error.str("code"), error.str("type"), error.str("message"), chunk.str("message")).joinToString(" ").lowercase()
        val reason = when {
            listOf("rate_limit", "rate limit", "too many requests", "429").any { it in diagnostic } -> "Provider rate limit (429)."
            listOf("quota", "billing", "credit", "402").any { it in diagnostic } -> "Provider quota or billing limit."
            listOf("tool_use", "tool_call", "function call", "failed_generation").any { it in diagnostic } -> "Provider rejected a tool call. Try a different model or lower reasoning."
            listOf("context_length", "context window", "too many tokens", "request too large").any { it in diagnostic } -> "Provider context limit. Reduce input or output."
            listOf("overload", "unavailable", "503").any { it in diagnostic } -> "Provider unavailable (503)."
            else -> "The provider could not complete this response."
        }
        // This is already inside a stream. Never retry it automatically.
        throw ProviderFailure(reason)
    }
    fun text(value: String) { if (value.isNotEmpty()) add(InferenceEvent.Text(value)) }
    fun tokens(value: Tokens) { if (value != Tokens()) add(InferenceEvent.Count(value)) }
    when (protocol) {
        Protocol.RESPONSES -> {
            if (type == "response.output_text.delta") text(chunk.str("delta"))
            if (!stream) chunk.arr("output").forEach { item ->
                item.objectOrEmpty().arr("content").forEach { text(it.objectOrEmpty().str("text")) }
            }
            val usage = if (stream) chunk.obj("response").obj("usage") else chunk.obj("usage")
            tokens(Tokens(usage.num("input_tokens"), usage.num("output_tokens"), usage.obj("input_tokens_details").num("cached_tokens"),
                usage.obj("output_tokens_details").num("reasoning_tokens")))
        }
        Protocol.CHAT -> {
            chunk.arr("choices").firstOrNull()?.objectOrEmpty()?.let { text(it.obj(if (stream) "delta" else "message").str("content")) }
            val usage = chunk.obj("usage")
            tokens(Tokens(usage.num("prompt_tokens"), usage.num("completion_tokens"), usage.obj("prompt_tokens_details").num("cached_tokens") ?: usage.num("prompt_cache_hit_tokens"),
                usage.obj("completion_tokens_details").num("reasoning_tokens")))
        }
        Protocol.MESSAGES -> {
            if (type == "content_block_delta") text(chunk.obj("delta").str("text"))
            if (!stream) chunk.arr("content").forEach { text(it.objectOrEmpty().str("text")) }
            val usage = if (type == "message_start") chunk.obj("message").obj("usage") else chunk.obj("usage")
            tokens(Tokens(usage.num("input_tokens")?.let { it + (usage.num("cache_read_input_tokens") ?: 0) +
                (usage.num("cache_creation_input_tokens") ?: 0) }, usage.num("output_tokens"), usage.num("cache_read_input_tokens")))
        }
        Protocol.CONVERSE -> {
            if (type == "contentBlockDelta") text(chunk.obj("delta").str("text"))
            if (!stream) chunk.obj("output").obj("message").arr("content").forEach { text(it.objectOrEmpty().str("text")) }
            val usage = chunk.obj("usage")
            tokens(Tokens(usage.num("inputTokens"), usage.num("outputTokens"), usage.num("cacheReadInputTokens")))
        }
        Protocol.GEMINI -> {
            val candidate = chunk.arr("candidates").firstOrNull().objectOrEmpty()
            candidate.obj("content").arr("parts").forEach { part ->
                val data = part.objectOrEmpty()
                if (data.str("thought") != "true") text(data.str("text"))
            }
            val usage = chunk.obj("usageMetadata")
            tokens(Tokens(usage.num("promptTokenCount"), usage.num("candidatesTokenCount")?.let {
                it + (usage.num("thoughtsTokenCount") ?: 0)
            }, usage.num("cachedContentTokenCount"), usage.num("thoughtsTokenCount")))
        }
    }
}

/** Verified first-party endpoints and documented families only; unknown gateways opt out.
 * The caller must also enforce a read-only broker mode. */
internal fun ProviderSettings.supportsParallelReadCalls(): Boolean {
    val host = runCatching { base().host }.getOrNull()
    return when {
        provider == Provider.OPENAI && host == "api.openai.com" &&
            protocol in setOf(Protocol.RESPONSES, Protocol.CHAT) ->
            model.startsWith("gpt-4o") || model.startsWith("gpt-4.1") || model.startsWith("gpt-5")
        provider == Provider.GROQ && host == "api.groq.com" && protocol == Protocol.CHAT ->
            model in setOf("qwen/qwen3.8-27b", "minimaxai/minimax-m2.7", "meta-models/muse-spark-open",
                "llama-3.3-70b-versatile", "llama-3.1-8b-instant")
        else -> false
    }
}
