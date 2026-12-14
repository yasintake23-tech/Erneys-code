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

## V1.1 handoff

V1.1 keeps the pinned Codex source tree and CI native cache configuration. The packaged workflow still requires binary architecture verification for both ABIs, APK signature verification and emulator instrumentation. The APK is named ERNEYS-CODE-V1.1.apk. The workflow also collects emulator screenshots in ERNEYS-CODE-V1.1-SCREENSHOTS.

- The V1.0 Groq conversation and device installation were user-reported. V1.1 does not use those observations as verification for other providers or the redesigned app.
- PAT header construction and GitHub error mapping are exercised by HTTP fixtures. No user PAT was available to diagnose the original 401 from the physical device. GitHub device authorization is still unavailable without a registered OAuth or GitHub App client.
- The app shell and primary redesigned flows support English and Turkish. Some lower-level validation, provider diagnostics and legacy command output remain English. GitHub service data and source code retain their original language.
- PDF attachments support text extraction and do not OCR scanned pages. Vision payloads are implemented for supported Ask protocols, opt-in per model, and not independently live-verified. Agent attachments are text context only.
- Agent activity is live while the app process is running. The transcript and execution mode persist. Full historical tool output, detailed timings, automatic memory retrieval and automatic context summarization are not part of this update.
- The Compose screenshot test covers the dashboard, projects, file explorer, editor, unified AI, attachments, provider setup, GitHub, settings and activity. A screenshot of an interactive, live Codex run requires a configured model.
- The GitHub Actions job supports a persistent signing identity from authorized secrets. Without the same signing certificate as V1.0, Android will reject an in-place upgrade. No repository signing secrets were added during this update.

### V1.1 verification

- Local Gradle validation passed 14 unit tests, Android lint, debug APK assembly and instrumentation test compilation. The final incremental Gradle invocation took 53 seconds. CPU acceleration for the Android emulator was unavailable in the local executor, so runtime instrumentation and screenshot capture are delegated to CI.
- The local debug APK was verified with apksigner and aapt. It uses com.erneys.code, version code 2 and version name 1.1.0. Its ARM64 and x86-64 Codex payloads match the verified archive contents from workflow run 49225029151 byte-for-byte. Local validation did not rebuild the native binaries.
- Native tree 8cdc11470edaab09966307ab2fff2d1b6b45d375 remains unchanged. The V1.1 workflow duration and signing-certificate compatibility with the physical device were not measured locally.

## V1.2 handoff

The Groq rejection came from mutable JSON indexing in the Android Chat Completions adapter. On a previous user or tool message, indexing a missing property inserted a null tool_calls even when the branch failed to find an array. The adapter now uses a role check and non-inserting access, preserves tool-result order, and pairs interrupted historical calls with an explicit failure result. Responses retain the pinned upstream wire implementation; Anthropic Messages uses its separate tool-use/result translation.

Auto classifies obvious requests locally and uses a bounded model classifier for ambiguous project intent. It requires a remembered provider authorization before sharing relevant conversation, workspace, attachments, or enabled CI context. Native sessions are scoped by project, conversation, account profile, endpoint and model. Crossing from one project’s conversation into another selects the associated workspace.

The broker exposes real JGit and GitHub reads, checkpointed file mutations, a task-owned index and lease-checked pushes. Branch checkout confirms the authorized current branch. It does not switch branches on the agent’s authority. Default/protected branch pushes, repository automation and credential file edits, pre-existing workspace changes and force pushes remain outside autonomous scope. Files and Git mutations are audited. CI has bounded per-query polling and a configurable per-task push limit. It does not run a persistent background build daemon.

Range reads are paginated; exact unified patches and checkpoint recovery support UTF-8 files up to 8 MB with the Trusted or Autonomous policy. Exact recent turns and relevant bookmarked or matching earlier messages supplement native session history. V1.2 does not ship a durable background execution service, full incremental semantic indexing, or provider-agnostic summarization and lossless output continuation.

The native revision stays pinned. The modified native content invalidates the V1.1 binary cache as intended. Host Rust regression testing uses the pinned upstream codex-api crate. The Android integration fixture uses a strict mock HTTPS provider, the genuine native binary, and a temporary Git remote. Live Groq credentials were not used.

The successful V1.1 CI APK reported signing certificate SHA-256 47a1ffdd128d10162f9279b2b44b1dd596c2cef87db079c7ae920b3a9e2d79df. The locally generated V1.1 debug APK had a different certificate. The CI private key was not available in the artifacts. The active GitHub integration returned HTTP 403 on the repository Actions Secrets public-key endpoint, so no persistent signing key was provisioned or uploaded in this session. The publication job now fails closed. Use the README provisioner with authorized access, or configure the original matching signing key if it is available. Until then, GitHub can build and cache the native binaries but will not publish an APK or run the signing-dependent emulator job.

### V1.2 verification

- Local Gradle validation passed all 18 unit tests, Android lint, and instrumentation test compilation. The final validation invocation took 36 seconds. The JGit test staged, committed and pushed task-owned changes to a separate local bare repository.
- The pinned upstream `codex-api` host regression suite passed all four targeted tests, including full outbound message history, interrupted calls, and fragmented streaming arguments. This was a host execution of the native adapter tests.
- The Android end-to-end fixture compiled. Android emulator execution, both Android ABI builds, APK signature validation, data-preserving installation and live Groq agent execution remain unverified for V1.2. No V1.2 APK was published locally.


## V1.3 provider catalog and transport reliability

- Per-connection persistent catalog, model search/favorites, direct chat model selection, key-format suggestions and metadata-based capability labels. Ambiguous key formats require manual provider selection. The list is not a live inference-access test.
- Model discovery supports standard model endpoints, OpenRouter's user catalog, Anthropic and Gemini pagination. Bedrock control-plane access and non-listing custom APIs may still require manual IDs.
- Groq GPT OSS quota-friendly mode is enabled by default; it uses smaller runtime context/output, concise native instructions, and paginated smaller file reads. Paid/higher-quota users can opt out. Advertised model capacity remains separate.
- Native transport honors a bounded Retry-After for one pre-stream HTTP 429 retry without rerunning tools, and does not retry long cooldowns or clear permanent quota errors. Explicit spending caps disable this extra native retry.
- Retry UI remembers a short provider/model cooldown and keeps the original conversation scoped; Agent retries do not append duplicate user messages.
- Git clone supports anonymous public reads, authenticated retry, shallow-specific depth fallback, branch validation, progress and safe localized failure categories. Exact cause of the original device TransportException is unverified.
- Native cache invalidates once because of the new transport retry patch; permanent signing remains mandatory. New Android unit and Rust regression tests are included; live Groq, live GitHub cloning, APK update and CI results must be verified separately.

Follow-up: read-only Agent retries retain the native mode; direct chat retries at most one pre-stream rate-limit rejection, and explicit spending caps prevent extra attempts. Model switching clears stale limits/prices; model catalogs refresh on open when older than a day. Repository search spans accessible pages and branch reuse verifies the current checkout. Tests are included but final CI and physical-device results remain pending.
