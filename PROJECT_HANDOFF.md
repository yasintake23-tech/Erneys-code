# Project handoff

The development branch provides local workspaces, searchable files, Sora editing and recovery, JGit, GitHub REST actions, secure multi-account profiles, local conversations and a genuine Codex App Server integration path. Treat the initial version as incomplete until the native and live acceptance checks pass.

- Native Codex connects directly to Responses profiles and includes a native Chat Completions adapter for text, function calls, function results and token usage when reported. Anthropic Messages also has a tool-capable native translator. Gemini and Converse currently support the separate chat interface. Tool-capable adapters for those protocols and model-specific live capability verification remain open.
- Users can configure task-specific profiles and an optional manual fallback. Automatic fallback, attachment workflows and per-model capability probes are open.
- GitHub supports a fine-grained token. Device flow, selective remote synchronization, real LFS object transfer, advanced merge workflows and structured build-fix ingestion are open.
- Turkish localization covers navigation and the language selector. The remaining screen copy uses English.
- Enhanced editor folding, complete language grammars, conversation text search, multimodal chat, agent session management and richer memory indexing remain open.
- The database starts at schema version 1. Migration tests become applicable when the schema first changes. Live provider testing requires user-authorized credentials.
- A Gradle-only APK contains Codex only when a native build populated the ABI directory before assembly. The artifact workflow gates publication on binary packaging and instrumentation.
