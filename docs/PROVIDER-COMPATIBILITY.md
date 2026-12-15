# Provider compatibility — first audit (2026-12-15)

This is a partial, source-backed audit, not a claim of live testing. The current provider enum has 18 entries. Existing provider-specific protocol and authentication code stays intact. No keys or paid requests were used.

## Verified first-party rules

- Groq: GPT-OSS 20B and 120B support local tool calls, but not parallel tool calls. Supported reasoning effort is low/medium/high; medium is the service default. Do not send reasoning_format. Keep serial tool calls and use broker batches. Economical mode uses low unless the user selects a valid effort. Current 8,000/1,536 application budget is an app guard, not a provider/model limit. Official references: https://console.groq.com/docs/tool-use/overview ; https://console.groq.com/docs/reasoning ; https://console.groq.com/docs/api-reference ; https://console.groq.com/docs/model/openai/gpt-oss-20b ; https://console.groq.com/docs/model/openai/gpt-oss-120b .
- OpenAI: reasoning models do not accept some sampling parameters when reasoning is enabled. The GPT-5.4 guide explicitly limits temperature to reasoning none. Omit temperature conservatively for recognized first-party reasoning families unless effort is none; do not apply a rule solely because a custom model name resembles an OpenAI model. Sources: https://developers.openai.com/api/docs/guides/deployment-checklist ; https://developers.openai.com/api/docs/guides/latest-model?model=gpt-5.4 ; https://developers.openai.com/api/docs/guides/reasoning .
- OpenRouter: model discovery exposes context_length, top_provider.max_completion_tokens and supported_parameters. Existing model catalog parser uses these fields; no capability is invented when metadata is missing. Source: https://openrouter.ai/docs/api/api-reference/models/get-models . Per-provider routes can differ; further audit needed.

## Local request budgets (not vendor limits)

Automatic capacity discovery remains separate from economical request limits. With economical mode enabled, auto context is capped at 32,768 and auto output at 4,096 (existing Groq GPT-OSS guard 8,000/1,536). Manual limits are preserved outside that existing Groq guard. Disable economical mode for full automatic capacity. This does not guarantee actual token or latency savings. It reduces the possible context/output budget. Wire normalization is shared by HTTP and native Codex paths.

## Remaining audit

Bedrock, Anthropic, Gemini, Hugging Face, DeepSeek, Mistral, Cerebras, Together, NVIDIA NIM, Fireworks, SambaNova, xAI, Ollama, LM Studio and Custom endpoint: independently verify official documentation, model capabilities, exact authentication and endpoint, discovery, reasoning, tool schemas, stream/usage, caching, rate limits and retry. Unknown capabilities remain unknown; no live provider verification has yet been performed. Full native tool support for Gemini/Converse is still open. Do not enable undocumented features or forward a key to another provider.

## Tests

Added synthetic request/body and limit fixtures to ProviderV13Test.kt; CI pending. Real provider test requires an authorized API key and explicit paid test.

### Jarvis custom Responses (checked 2026-12-15)
- https://jarvisai.to/guide/ documents streaming Responses at https://jarvisai.to/v1, model gpt-6.1-sol, and low through persistent for gpt-6.3-astra (requires a newer Codex for persistent). Sol effort levels not explicitly documented; expose low/medium/high/xhigh only as user-selected experimental choices, keep default unchanged. No persistent level advertised by this client. Jarvis reports long histories increase latency; no live benchmark or key used. https://jarvisai.to/legal/data describes data processing and commercial licensing; do not send confidential code.

### Parallel tool calls (checked 2026-12-15)
- OpenAI https://developers.openai.com/api/docs/guides/function-calling?strict-mode=disabled : supports parallel function calls on compatible models. Enable for read-only workspace turns on known first-party GPT families; not all variants verified live.
- Groq https://console.groq.com/docs/tool-use/overview : parallel support listed for qwen/qwen3.8-27b, minimaxai/minimax-m2.7, meta-models/muse-spark-open, llama-3.3-70b-versatile, llama-3.1-8b-instant; GPT-OSS 20B/120B explicitly unsupported. Use exact ID and first-party CHAT host. Unknown/custom endpoints remain unchanged rather than assuming capability.
- Batch local file reads are independent of provider support. No external calls used to test capability; native end-to-end scheduling remains unverified.
