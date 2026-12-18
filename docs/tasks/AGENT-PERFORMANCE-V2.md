# Agent Intelligence & Performance V2

## Implemented in source — CI and device validation pending
- [x] Classify native request cap exhaustion as a resumable pause; retain the hard cap.
- [x] Native atomic admitted-model-request ledger; live and archived report; process-death persistence before network dispatch.
- [x] Near-cap delivery advisory; original request and time budgets preserved on eligible automatic recovery.
- [x] Detect native process disconnect instead of hanging until task timeout.
- [x] Foreground automatic recovery with original goal, verified prior process exit, matching profile/settings/account/branch, saved policy and sharing grant, workspace/index/dirty-content fingerprint, no pending ambiguous mutation, max three restarts; opt-out in Settings.
- [x] Preserve push count on automatic recovery; ambiguous mutation failures remain reviewable; never blindly replay push/dispatch.
- [x] Scoped directory walks; bounded source cache, mutation invalidation, repeat guidance, shared read worker pool.
- [x] Persistent on-device Tree-sitter Kotlin/Java/Python syntax declarations and imports, SQLite symbol index, optional FTS5 prefix search, literal fallback, content fingerprints, incremental bounded scans and stale-row filtering.
- [x] Expose search_symbols and source_outline, use exact read_lines before edits; other grammars fall back to literal search.
- [x] JTokkit local BPE token counter for known OpenAI families; explicit encoding choice for custom APIs; conservative unknown fallback; direct chat and agent prompt/history budgeting integrated.
- [x] Context-aware byte cap on listings/search, advancing pagination, native wire duplicate pruning and output reservation.
- [x] Exact Git status/log/branch/fetch/pull/push avoid inference; scoped broker and remote verification retained.
- [x] Unit regression fixtures for budgets, cache, tokenizer, routing and recovery eligibility, native compaction fixtures, Android syntax-index instrumentation and feature-branch emulator job.

## Limits / work still open
- [ ] Prove compile, lint, Rust build, emulator, physical device and paired live API benchmarks on this exact commit. No speedup claim until measured.
- [ ] Automatic recovery with configured monetary caps requires durable cross-process cost reconciliation; ambiguous writes, one-time permissions, changed state, attachments or unsupported local/non-Git snapshots require review. Android force-stop cannot be bypassed. An exhausted hard cap cannot automatically grant a new one.
- [ ] Exact proprietary tokenizers require their provider's documented encoding; chat/tool/image framing and full serialized native request accounting remain estimates where provider usage is unavailable.
- [ ] Extend grammar coverage and resolve dependency/reference graph beyond import hints. FTS5 availability varies by Android SQLite version.
- [ ] Hard stage budgets, full AgentOrchestrator state machine, structured cross-turn memory and native compaction with receipt-aware eviction, provider-aware prompt caching.
- [ ] General deterministic CI pipeline, adaptive polling and all-side-effect reconciliation.
- [ ] Compose/Room pagination, profiling and TTFT/throughput/cache telemetry.

No policy bypass, force push, automatic quota reset, or unsupported performance claims. Existing release signing and default-branch publication remain unchanged.

## CI run #56 follow-up
Kotlin checks, Rust regressions and both native ABI builds passed. The Android symbol-index assertion failed; the old workflow skipped APK on the feature branch. The follow-up keeps tests enabled, improves Kotlin AST error recovery and diagnostic assertions, and permits a signed, architecture-verified development APK candidate before emulator smoke. Candidate is not proof that device tests pass.

## CI run #57 follow-up
Android unit/lint, native regressions, both native ABI builds, symbol-index device test and signed APK assembly passed. The full emulator suite reported 8/9 passing: V11UiTest.captureCoreScreens could not find the Provider setup dialog after clicking Add provider profile. Keep provider setup above background settings and explicitly scroll to the enabled button before clicking; wait for and assert the actual dialog and key input. No test is disabled. Candidate APK was uploaded before the failed smoke test; it is not a fully verified release.

## Device feedback follow-up — optional request limit, diagnostics and delivery
- [x] Explicit unlimited request setting (0) in workspace agent settings, with time, monetary and permission controls retained. No automatic quota reset.
- [x] Private per-task append-only JSONL diagnostics, export in timeline/history/settings, tool arguments and results, failures, usage, receipts, visible provider summaries, bounded retention per trace and redaction. Inspect logs for private source before sharing.
- [x] Passive connectivity snapshot and native serialized request bytes/time-to-stream-headers for both native Responses and adapter streams. Header wait includes provider processing and is not pure network RTT. No TLS bypass or automatic grant of external access.
- [x] Explicit saved-task continuation after interruption, preserving confirmed operations and scoped ownership. Unknown mutation outcomes require review.
- [x] Smaller startup snapshot, combined symbol lookup and source reading, bounded line pagination, read reuse and safe older receipt pruning.
- [x] Live branch/commit/CI queries, remote source pinned to SHA, safe preflight, clean fast-forward and conflict-free task merge; no force push.
- [ ] Verify complete CI and device behavior on this exact revision, including live provider timing and remote divergence. No measured speedup claim.

## V3 — observed device trace follow-up
A user-provided cancelled run had 54 tool calls, 56 admitted model requests and no edits. The trace shows repeated overlapping source ranges and an out-of-range count of 240. Two inspect_source calls had empty AST results. Implemented actual numbered source coverage (including terminal aliases), batched/merged line reads, clamped count and literal-source fallback; a broker progress state records discovery/focus/implementation/verification/delivery, and the native request prunes overlap only when an identical row of the same generation remains visible. Exact raw file output and mutation receipts remain intact. Shallow history repair uses unshallow only when ancestry is inconclusive; unrelated history is distinguished from divergence. Unlimited requests and all permission controls remain intact. A fresh paired device trace and full CI are still required; no measured improvement claimed.

## V4 — byte pagination follow-up
Explicit EOF, byte extent and remaining size; independent batch errors; shared capacity allocation; exact repeated byte page tracking; larger context-dependent read budget and native retention; maximum documented provider capacity preset. Manual unknown endpoint limits remain authoritative. Regression fixtures added; CI/device validation required. Full persistent byte-range coverage and additional web AST grammars remain open.
