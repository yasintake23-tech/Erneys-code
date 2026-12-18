# Agent Intelligence & Performance V2

## Implemented in source; CI/device validation pending
- [x] Classify native request cap exhaustion as a resumable pause; retain the hard cap.
- [x] Private atomic admitted-model-request counter; live and archived report; journal usage. Physical retries remain separate.
- [x] Near-cap delivery advisory (not a hard stage quota).
- [x] Scoped directory walks; bounded per-task source search cache with mutation invalidation.
- [x] Repeated identical search/list result guidance.
- [x] Reuse bounded read worker pool.
- [x] Context-aware byte cap on listing/search results; advancing pagination.
- [x] Native wire compaction deduplicates medium-sized repeated read results and reserves output space.
- [x] Exact Git status/log/branch/fetch/pull/push commands avoid inference; existing scoped broker and remote verification remain mandatory.
- [x] Regression fixtures for budget classification, bounded listing, cache invalidation, direct route and native compaction.

## Remaining
- [ ] Complete durable logical request/physical retry/spend ledger across process death, hard stage reservations and automatic safe continuation under original limits.
- [ ] Persistent incremental AST/symbol/FTS index and dependency graph.
- [ ] Model-specific tokenizers and calibrated fallback; actual serialized request token accounting.
- [ ] Multi-level structured memory and native cross-turn compaction, receipt invalidation and provider-aware caching.
- [ ] AgentOrchestrator state machine and full no-progress recovery.
- [ ] General deterministic CI pipeline, safe ambiguity reconciliation for all side effects, adaptive polling.
- [ ] Compose/Room pagination and profiling, TTFT/throughput/cache metrics.
- [ ] Kotlin/native CI, physical device, controlled remote and live provider benchmarks; do not claim measured performance gains without results.

No policy bypass or force push. The direct Git mutation fast path requires saved scoped autonomous policy and clean tree for pull/push. No automatic replay. Current cache is per-task and metadata validated, not an authoritative persistent code index.
