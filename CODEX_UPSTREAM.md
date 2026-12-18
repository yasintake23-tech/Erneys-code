# Codex upstream

Official Codex rust-v0.115.0 is pinned at f028679abb30051cec2434e624cd99975986b41b. The build verifies the source archive digest. The revision provides App Server v2 and host-mediated dynamic tools, and predates the V8 build dependency in the current Termux recipe. The latest release at inspection was rust-v0.177.4 at 50c90d2e9294930c2a5ee77eb106498f1e2a096e. [Source and protocol definitions](https://github.com/openai/codex/tree/f028679abb30051cec2434e624cd99975986b41b)

- StateMeta's Apache-2.0 port contained an older direct NDK/Termux adaptation and checked-in binaries. Its most recent visible push was August 2025. [StateMeta](https://github.com/StateMeta/codex_android)
- AnyClaw's MIT application packaged an older official musl CLI, a Termux-derived userland and a Node/WebView stdio bridge. Its most recent visible push was February 2026. [AnyClaw](https://github.com/vsevolobo/codex-app-android)
- Aarstad's MIT installer used a static official musl binary with a DNS proxy and described disabling Codex's Linux sandbox in Termux. Its most recent visible push was October 2026. [Aarstad](https://github.com/Aarstad/codex-termux)
- The current Termux recipe used recent Rust for Bionic file locking and V8, helper and Termux library changes for 0.177.4. It informed the Rust toolchain choice. No third-party port source or binary is incorporated. [Termux package](https://github.com/termux/termux-packages/tree/195119620aec13f05561776f6a5fb3f0e7723632/packages/codex)

## Provider documentation

- [AWS bearer key](https://docs.aws.amazon.com/bedrock/latest/userguide/api-keys-use.html), [AWS endpoints](https://docs.aws.amazon.com/bedrock/latest/userguide/endpoints.html), [Responses](https://docs.aws.amazon.com/bedrock/latest/userguide/inference-responses-api.html), [Messages](https://docs.aws.amazon.com/bedrock/latest/userguide/inference-messages-api.html), [ConverseStream](https://docs.aws.amazon.com/bedrock/latest/APIReference/API_runtime_ConverseStream.html)
- [OpenAI](https://platform.openai.com/docs/api-reference/responses), [Anthropic](https://platform.claude.com/docs/en/api/messages), [Gemini](https://ai.google.dev/api/generate-content), [Groq](https://console.groq.com/docs/openai), [Hugging Face](https://huggingface.co/docs/inference-providers/en/index), [OpenRouter](https://openrouter.ai/docs/api-reference/overview)
- [DeepSeek](https://api-docs.deepseek.com/), [Mistral](https://docs.mistral.ai/api/), [Cerebras](https://inference-docs.cerebras.ai/), [Together](https://docs.together.ai/docs/openai-api-compatibility), [NVIDIA](https://docs.api.nvidia.com/nim/reference), [Fireworks](https://docs.fireworks.ai/api-reference/post-chatcompletions), [SambaNova](https://docs.sambanova.ai/cloud/), [xAI](https://docs.x.ai/developers/rest-api-reference), [Ollama](https://docs.ollama.com/api/openai-compatibility), [LM Studio](https://lmstudio.ai/docs/developer/openai-compat)

Some provider documentation requests returned HTTP 403 in the development environment. Presets do not imply that a particular model, price, account entitlement or agent capability is available.

Agent Performance V2: patch 0003 records admitted native model requests in a private atomic counter and adds a near-limit advisory. Hard configured limit, pinned upstream revision, protocol and broker policy unchanged. Native build and device verification pending.

Recovery ledger: Android patch 0003 admits requests against an initial persisted count, syncs the private count before network dispatch and records native PID. Persistent tasks disable transport-level hidden retry; host recovery must respect the original hard cap.
