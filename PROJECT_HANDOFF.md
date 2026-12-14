# Project handoff

The development branch provides local workspaces, searchable files, Sora editing and recovery, JGit, GitHub REST actions, secure multi-account profiles, local conversations and a genuine Codex App Server integration path. Treat the initial version as incomplete until the native and live acceptance checks pass.

- Native Codex connects directly to Responses profiles and includes a native Chat Completions adapter for text, function calls, function results and token usage when reported. Anthropic Messages also has a tool-capable native translator. Gemini and Converse currently support the separate chat interface. Tool-capable adapters for those protocols and model-specific live capability verification remain open.
- Users can configure task-specific profiles and an optional manual fallback. Automatic fallback, attachment workflows and per-model capability probes are open.
- GitHub supports a fine-grained token. Device flow, selective remote synchronization, real LFS object transfer, advanced merge workflows and structured build-fix ingestion are open.
- Turkish localization covers navigation and the language selector. The remaining screen copy uses English.
- Enhanced editor folding, complete language grammars, conversation text search, multimodal chat, agent session management and richer memory indexing remain open.
- The Room schema exports versions 1 and 2. An instrumentation test checks that the migration preserves historical usage. Live provider testing requires user-authorized credentials.
- A Gradle-only APK contains Codex only when a native build populated the ABI directory before assembly. The artifact workflow gates publication on binary packaging and instrumentation.

## Verification at handoff

- The Android Gradle assemble task produced a signed local debug APK. That APK was built without the Codex native executable. Native packaging and emulator execution are tracked in GitHub Actions.
- The Android check job passed on commit a11ab60. Earlier failed runs identified the retired Android SDK tools package and an API 33-only file-reading call. Both issues were corrected.
- The last completed local Kotlin test suite passed 10 of 10 tests. It covers Bedrock request generation, header isolation, SSE and usage parsing, API error redaction, budget guards, GitHub REST, workspace safety, checkpoint restoration, Git operations and JSON-RPC. Emulator tests cover activity recreation, credential storage, Room persistence and migration, native engine initialization, and a mocked HTTPS tool-call and session restoration round trip.
- No live AWS credentials were used. Real Bedrock tool execution, Samsung Galaxy A56 5G testing and Android 17 runtime testing remain unverified.

GitHub Actions builds were left running. The branch's Actions view also includes the run started by the handoff commit.

- [All branch runs](https://github.com/yasintake23-tech/Erneys-code/actions?query=branch%3Acodex%2Ferneys-code-v1)
- [04cba0c · Anthropic Messages adapter and local diff fix](https://github.com/yasintake23-tech/Erneys-code/actions/runs/49224561324)
- [f97f095 · Model discovery and Git regression test](https://github.com/yasintake23-tech/Erneys-code/actions/runs/49224308322)
- [4e1f3ce · Tool capability probe and task profiles](https://github.com/yasintake23-tech/Erneys-code/actions/runs/49224000580)
- [a11ab60 · Chat Completions adapter](https://github.com/yasintake23-tech/Erneys-code/actions/runs/49223506179)
- [0a1d8ef · Android SDK package correction](https://github.com/yasintake23-tech/Erneys-code/actions/runs/49223163864)
