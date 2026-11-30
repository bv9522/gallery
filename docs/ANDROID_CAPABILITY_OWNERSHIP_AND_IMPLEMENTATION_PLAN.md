# Android MCP — Master Project Roadmap and Progress Ledger

> **Roadmap authority:** This section is the end-to-end project tracker. The capability ownership
> matrix, Termux:API disposition, detailed provider contracts, and wave-specific notes below remain
> the technical source of truth. If a legacy status below conflicts with this ledger, update both;
> this ledger states the current project sequence and readiness.
>
> **Last reconciled:** 2026-11-30. Phase 4 source implementation exit is recorded; the current Phase 5 consolidation head is `b7bf9fc55a148d25929ebb49130087e125a481b1`. No current-head validation is claimed. Brian confirmed successful local compilation of both `:app:assembleShizukuDebugAndroidTest` and `:app:assembleShizukuDebug` on the active M6 branch. S21 installation/acceptance remains pending. The project direction has pivoted to a native-first, model-optional Android automation assistant; the phased workflow is recorded below. Existing execution, capability, security, and result-integrity infrastructure is to be reused unless the audit proves a gap.  
> **Repository:** [bv9522/gallery](https://github.com/bv9522/gallery)  
> **Current implementation branch:** `phase-10j-authoritative-ui-and-model-baseline`  
> **Current change:** [PR #65 — reopen Stage 2A M6 and baseline Gemma E2B behavior](https://github.com/bv9522/gallery/pull/65), stacked on PR #64 and prior capability/progressive-disclosure work.  
> **Overall state:** Existing capability, execution, security, and result-integrity architecture is substantially in place. Current M6 APKs compile locally; installation/device acceptance remains outstanding. Phase 5 consolidation is now underway: reconcile the implementation inventory, native-command discovery, acceptance evidence, and release gates before deleting or narrowing any legacy path. Legacy feature acceptance, optional model evaluation, stacked-PR integration, and release gates remain separately tracked. TERMUX_RISH binary artifact output remains deliberately unavailable pending proof.

## How to read and maintain this roadmap

- **DONE** — implementation and the stated local validation are confirmed; does not imply merged or device-accepted.
- **CODE / VALIDATION PENDING** — implementation exists in a draft PR/branch; local tests/build have not been confirmed.
- **IN PROGRESS** — active slice being implemented or awaiting immediate validation.
- **PLANNED** — not implemented yet.
- **DEFERRED / NOT EXPOSED** — intentionally excluded until its permission, policy, safety, or reliability conditions are met.
- **DEVICE ACCEPTANCE PENDING** — must be tested on the target Galaxy S21 during the consolidated acceptance pass.
- **COMPLETE** — all required implementation, local validation, device acceptance, documentation, and integration gates for that workstream have passed.

A PR being open, a commit existing, or code compiling is never by itself proof of device acceptance. All implementation PRs
remain draft/open/unmerged until explicitly approved for integration. No PR is to be merged or closed without the owner's
explicit approval.

**Owner-directed validation sequencing (updated 2026-11-28):** Brian confirmed `:app:testShizukuDebugUnitTest` passed on code head `d4964e7f3de7573ae246462f392de030dbf7b3e7` (17m 12s; 43 actionable tasks, 13 executed, 30 up-to-date) and `:app:assembleShizukuDebug` passed (5m 59s; 50 actionable tasks, 4 executed, 46 up-to-date). GitHub Actions workflow #248 succeeded for the same head. This confirms local test/debug assembly and CI, not device acceptance; release assembly and S21 acceptance remain outstanding. Proceed with staged S21 acceptance using [ANDROID_MCP_FEATURE_TEST_ROADMAP.md](ANDROID_MCP_FEATURE_TEST_ROADMAP.md); do not wipe app data or uninstall as routine setup. Execution order remains implementation/validation → Stage 8 → Stage 9.

**Progress-update rule:** after every implementation slice, update (1) this ledger, (2) the capability row/status in the
ownership matrix, (3) the provider matrix if ownership/readiness changed, and (4) the relevant PR description. Record the
branch, PR, head SHA, tests/build actually run, and device evidence. Never upgrade a status based on expectation or inference.
If a capability is deliberately deferred or found unsupported, record the reason and its revisit condition.

## Project destination

Deliver a dependable, local-first, native-first Android automation assistant in Gallery on the unrooted Samsung Galaxy S21. Deterministic application code must be able to understand supported requests, select registered capabilities, enforce permissions/approvals, execute operations, preserve exact results, and present clean native UI without requiring an LLM. Reuse the existing agent/coordinator/tool registry, unified execution runtime, native Kotlin adapters, Shizuku, Termux/Termux:API, SAF, and AccessibilityService where their current contracts fit. Gemma is optional and limited to natural-language interpretation, explanation, and synthesis; it is never the authority for operation authorization, execution state, or source facts.

The finished system must have:
- one model-facing operation per useful capability and exactly one selected provider owner;
- explicit execution identity/backend selection, reliable tool-call parsing and result delivery;
- bounded inputs, outputs, timeouts, cancellation, cleanup, and typed results;
- scoped approvals for sensitive reads and mutations, with Android permissions requested only when needed;
- no root, no Knox-sensitive modification, no arbitrary model-generated code execution, and no device-specific hacks;
- useful coverage of system, connectivity, media, privacy-sensitive, storage, removable-storage, and UI capabilities;
- documented capability availability and honest failure states when Android or user-granted access prevents an operation;
- acceptable latency, memory, battery, thermal behavior, and storage footprint on the target phone.

## End-to-end roadmap

### Stage 0 — Project definition and architecture decisions
- [x] Establish local-first Android assistant goal and Gallery fork as the app base.
- [x] Establish no-root / preserve Knox constraint and avoid Termux-hosted Ollama or llama.cpp.
- [x] Decide the model should use a universal shell route for general commands instead of a large collection of shell wrappers.
- [x] Establish the ownership principle: shell when reliable, reusable native adapter for Android APIs, Termux:API where it is the right bounded provider.
- [x] Retain discontinued local-MCP/cloud-tunnel experiments as historical branches/PRs; they are not on the critical path.
- [x] Establish one owner per capability, observational discovery, scoped approvals, fail-closed behavior, and bounded contracts.

**Exit gate:** architecture and non-goals documented; no competing provider routes or hidden privilege escalation.

### Stage 1 — Unified execution foundation
- [x] Define the unified execution request, backend identities, router, and common result contract.
- [x] Implement TERMUX, SHIZUKU, and TERMUX_RISH execution paths.
- [x] Integrate Shizuku UserService/Binder execution and the Rish bridge without requiring root.
- [x] Add the common approval policy and execution identity to requests.
- [x] Add process supervision, timeout/cancellation propagation, bounded output, and cleanup.
- [x] Integrate Termux RUN_COMMAND as a supervised execution transport.
- [x] Keep execution transport separate from capability ownership.
- [ ] Final consolidated backend acceptance on the S21: permissions, UID/backend identity, cancellation, timeout, process cleanup, and repeatability.

**Historical PR trail:** PRs #2 and #4–#11 (unified runtime, discovery/runtime integration, reliability, and mutation hardening). PR #11's
84-test result and build were previously user-confirmed. Later capability PRs are stacked and have not been merged.

### Stage 2 — Local model and agent tool execution
- [x] Integrate the LiteRT-LM / Gallery agent model path and AgentCoordinator lifecycle.
- [x] Add the shared AgentToolRegistry and native capability dispatch boundary.
- [x] Connect agent chat to the unified shell execution route.
- [x] Add model tool-call recovery, bounded context/results, and authoritative native-result handling.
- [x] Preserve explicit backend selection; do not silently fall back to a different execution identity.
- [ ] Consolidated Gemma 4 E2B real-device tool-call acceptance: natural-language request → structured tool call → approval → execution → truthful result.
- [ ] Verify malformed/literal JSON recovery, repeated tool calls, denial, cancellation, timeout, and no duplicate execution.
- [ ] Verify Agent Skills/model-selection UI lifecycle and resolve any remaining white-screen or chat integration regressions.

**Exit gate:** local model can reliably invoke the common tool runtime, not merely emit tool-call-looking text.

### Stage 2A — Authoritative tool-result integrity (M1–M5)

**Status:** M1–M5 implementation and local unit-test/debug-build validation confirmed on code head `d4964e7f3de7573ae246462f392de030dbf7b3e7`. CI workflow #248 succeeded. S21 device acceptance remains outstanding.  
**Current implementation head:** `phase-10i-native-capability-groups` / PR #64. No device acceptance claimed.

- [x] M1 — Inspect execution pipeline and define authoritative result contract.
- [x] M2 — Shared authoritative result layer captures bounded per-run tool results, provenance, success state, and typed structured values.
- [x] M3 — Deterministic renderer preserves typed values, numeric lexemes, nested paths, arrays, and provenance; excludes failed and non-allowlisted results. The top-level-array path regression was fixed in commit `2c4891ba`; Brian confirmed the unit-test suite passed.
- [x] M4 — Assemble authoritative source facts before model-written explanation; validate numeric claims against eligible captured results and flag unsupported claims without silently rewriting prose. Brian confirmed unit tests and debug APK build passed after fixing the `mV` suffix tokenization bug.
- [x] M5 — Expanded regression matrix: units, nested arrays/signed decimals, numeric strings in JSON, null/missing, conflicts, multiple tools, allowlist/failure filtering, bounds/truncation, and turn isolation. Includes independent assembly-call isolation and structured-value validation hardening; owner confirmed unit tests and debug APK build passed on code head `fafc0c95` (2026-11-27).
- [ ] Follow-up integration seam — an injectable native-conversation adapter and three model-level group-switch tests now exercise successful replay/swap, factory failure retention, and candidate token-validation cleanup. Current-head validation is pending CI/local build.
- [ ] M5 device acceptance — On Galaxy S21, compare direct Android/ADB observations with authoritative facts/model narration for battery, temperature, voltage, identity, provider status, and shell results; verify bounds/truncation and per-turn isolation.

**M4 implementation commits:** `6dc11511` (assembler), `d62931cc` (tests), `441fb287` (runtime integration), `551bb5a0` (acceptance documentation).  
**Scope/limitations:** numeric validation is conservative consistency checking, not semantic or unit proof. The authoritative block is source-backed; model text remains explicitly marked interpretation and is never auto-corrected. See [Phase 3D-D acceptance](PHASE_3D_D_AUTHORITATIVE_RESPONSE_VALIDATION.md).

## Decision checkpoint — Authoritative UI and E2B behavioral baseline (2026-11-28)

**Decision:** Do not reopen runtime architecture without evidence of an actual defect. Reopen Stage 2A specifically for M6; the existing source-of-truth infrastructure is retained. Native UI presentation must be independently authoritative, not facts prepended to model prose. Finish the S21 acceptance suite and establish an E2B baseline before comparing E4B.

### Workstream A — Stage 2A M6: Model-independent authoritative result presentation
- [x] Audit the PR #64 presentation path: native transaction cards already consume retained results and persist display-only messages; however, structured values were retained but not rendered as explicit field/value rows. The initial M6 implementation adds deterministic typed fact rows and a copy-facts action to the native card; validation is pending.
- [x] Add focused regressions: deterministic typed-fact formatting/copy, Compose instrumentation for facts/raw output/copy plus shell failure metadata and exact stdout/stderr copy, and coordinator callback ordering/source integrity when model narration contradicts or fails after a tool result. The instrumentation test assertion was changed from unavailable `assertExists()` to Compose's `fetchSemanticsNode()` API; compile/runtime validation remains pending.
- [x] Implement authoritative native chat result transactions/cards (from PR #64) with typed source facts and raw bounded tool output independently accessible when model commentary is wrong, empty, malformed, refused, or unavailable.
- [x] Keep model commentary visually and semantically separate; it cannot reconstruct, correct, or suppress deterministic values.
- [x] Preserve transaction identity/order, typed outcomes, shell backend/exit/timeout/truncation/stdout/stderr fields, retained payload, privacy boundaries, copy fidelity, and existing budgets in the existing result-card path.
- [x] Add focused formatter and coordinator regressions. No second executor/result store and no model-specific prompt patch.
- [ ] Owner local validation of the unit tests, debug build, and instrumentation APK compilation on this updated head.
- [ ] Finish S21 device acceptance: current battery telemetry and device-identity runs are initial observations (see feature test roadmap); execute remaining provider/backend, exact shell output, contradiction, turn-isolation, and bounds/truncation cases using native result presentation. Record evidence and classify every case.

### Workstream B — Repeatable Gemma 4 E2B behavioral baseline (pre-E4B)
- [ ] Create and execute a fixed baseline covering both tool and non-tool work: instruction following, factual QA, reasoning, arithmetic, summarization, extraction, translation, context retention, creative task, multimodal/image understanding when supported, safety/refusal, tool-call fidelity, and deterministic result transcription.
- [ ] Freeze prompts, expected answers/rubrics, model/runtime version, system prompt, decoding settings, device/build, and test order; repeat selected cases to measure consistency.
- [ ] Record task accuracy/score, instruction adherence, unsupported claims, tool-call correctness, latency, context/token budget, memory/RAM, and battery/thermal impact where practical.
- [ ] Keep the E2B dataset and scoring sheet reusable verbatim for E4B. Do not change prompts or rubrics between model comparisons; note unsupported modalities/cases as N/A rather than failures.- [ ] E4B evaluation is gated on completion of Workstream A device acceptance and the E2B baseline.
**Detailed protocols:** [S21 feature acceptance roadmap](ANDROID_MCP_FEATURE_TEST_ROADMAP.md) and [Gemma 4 E2B behavioral baseline](GEMMA_4_E2B_BEHAVIORAL_BASELINE.md).

## Decision checkpoint — Native-first, model-optional product direction (2026-11-28)

**Decision:** Pursue product direction A: a native Android automation assistant whose core workflows operate reliably without an LLM. This is an architectural pivot, not a rewrite. Preserve existing working infrastructure and change ownership boundaries only where needed to remove model dependency.

### Reuse-first architecture audit

- **Retain:** unified execution/runtime and backend identities; Shizuku UserService/Binder and Termux/Rish transports; native Android capability adapters; capability catalog/registry and single-provider ownership; MCP discovery/schema infrastructure; approval, permission, timeout, cancellation, output bounds, and cleanup policies; authoritative result capture/provenance/validation; transaction persistence and diagnostics.
- **Adapt:** decouple supported operation selection and parameter validation from Gemma; make deterministic routing the default consumer of the capability registry; present results through clean native UI with normal, expandable operation-detail, and developer-diagnostic levels; make model integration optional and downstream of verified execution results.
- **Build only where absent:** a deterministic intent/command catalog with aliases, typed parameter extraction, ambiguity/unsupported-request handling, and safe operation dispatch; native-first command/search/result interaction; explicit model adapter boundaries and comparative model-free/model-assisted tests.
- **Do not:** replace the unified runtime, create a second executor/result store, duplicate provider ownership, permit arbitrary model-generated code, or rewrite capability adapters merely to remove Gemma from the critical path.
- **Architecture invariant:** policy and deterministic application code own operation selection, validation, authorization, execution, and result state. The LLM may suggest intent and provide optional explanations/summaries, but cannot authorize actions, alter results, suppress failures, or become a required dependency.

**Phase 0 result (2026-11-28):** Source-level audit completed. Existing unified runtime, three shell transports, five capability owners, tool registry/groups, Gallery legacy tool providers, approval boundaries, authoritative results, and native result renderer are reusable. The principal gap is deterministic request-to-operation resolution plus a model-independent dispatch entry point. Additional gaps: cross-inventory completeness, model-independent initialization, and native no-LLM lifecycle. Full findings and inspected paths are in [NATIVE_FIRST_PHASE_0_ARCHITECTURE_AUDIT.md](NATIVE_FIRST_PHASE_0_ARCHITECTURE_AUDIT.md).

### Native-first migration workflow

1. **Phase 0 — Baseline and complete inventory.** Audit current source paths from user input through intent/tool selection, policy, coordinator, runtime, retained result, and UI. Map reusable classes/contracts, Gemma-coupled seams, existing native navigation/command surfaces, and test coverage. Record concrete gaps; no implementation rewrite. Establish a reconciled inventory across every registered tool call/name and schema, capability/operation ID, capability owner/provider, backend identity and transport, legacy/MCP/skill/provider route, and relevant UI-only workflow. Every entry must have an explicit disposition — routed, intentionally UI-only, deferred, or unsupported — with its owner, rationale, prerequisites, and validation status. Identify unmapped, duplicate, orphaned, and overlapping entries; do not infer completeness from any one registry or enum.
2. **Phase 1 — Deterministic capability routing.** Establish and continuously reconcile the cross-inventory ledger before broad routing. Add a model-independent intent/command layer over the existing capability registry and shared executor. Start with a small set of read-only, high-confidence operations (battery/device identity/storage). Add aliases, typed arguments, explicit ambiguity handling, unsupported-intent responses, and deterministic tests. Keep the existing runtime and approval boundary. Preserve and account for every existing tool call, backend/transport (including TERMUX, SHIZUKU, TERMUX_RISH), capability owner/provider, and execution route; nothing is silently dropped, flattened, duplicated, or reassigned during migration. The initial inventory baseline and fixed native/legacy registry checks are documented in [Native-first migration inventory](NATIVE_FIRST_MIGRATION_INVENTORY.md); operation-level parity tests for Termux:API, SAF, Accessibility, media sessions, sharing, artifacts, and shell backends remain required before declaring inventory reconciliation complete.
3. **Phase 2 — Native-first interaction and results.** Make command discovery, operation status, verified facts, raw bounded output, and copy/details available through native UI. Remove dependence on model-authored tool-call syntax or narration for successful task completion. Preserve transaction identity, history, privacy, and accessibility. **Progress / Phase 2 implementation exit:** this work is specifically in dedicated Agent Chat (`LLM_AGENT_CHAT`), not Standard Chat. Native command discovery exposes exact deterministic battery/device-info prompts, starts expanded in a fresh chat, collapses immediately on selection, and remains reopenable. The prompt uses the existing user transaction path and deterministic resolver/dispatcher; unsupported requests fall through to the model, whose initialization is lazy. Ambiguous requests terminate with a clarification rather than dispatch. The existing authoritative result-card path provides operation identity/status, source facts, bounded raw output, expandable details, and copy actions without a second UI/store. The catalog intentionally stays read-only and limited to two pilot operations. **Phase 2 implementation is complete by source review; updated-head local validation and device acceptance are explicitly pending.** Phase 3 will expand deterministic coverage capability-by-capability only after per-operation inventory, parameter validation, authorization, cancellation, timeout, and failure tests. All existing capabilities/providers/backends remain in the migration scope; Phase 2 does not mark them migrated.
4. **Phase 3 — Safe action coverage.** Expand deterministic routing only for audited operations with typed arguments, bounds, explicit approvals/permissions, and preserved provider identity; unknown or ambiguous requests fail closed to existing fallback. **Implementation exit reached for the bounded deterministic first wave:** read-only Android device/audio/display/wake-lock and provider-status queries; Gallery download status; bounded Termux:API status, battery/volume, sensor list, camera information, IR frequencies, explicit Wi-Fi connection/scan, one-time location, NFC read/write; and approved controls for flashlight, vibration, wake-lock acquire/release, numeric brightness/explicit-stream volume, Wi-Fi settings, validated HTTP(S) URL opening, bounded speech, and qualified-package app launch. Remaining operations are classified as deferred on their existing provider/UI paths until privacy, fresh-handle, dynamic-argument, approval, cancellation, timeout, and failure contracts are audited. Phase 3 source implementation is complete for this bounded scope; consolidated validation remains owner-deferred.
5. **Phase 4 — Optional LLM adapter.** Put Gemma behind a narrow optional interface for request interpretation, clarification suggestions, explanations, and summaries. LLM unavailability or incorrect output must not block or corrupt deterministic operation. Compare model-assisted and model-free task success, latency, resource cost, and error rates.
6. **Phase 5 — Consolidation and release acceptance.** Remove obsolete model-required paths only after equivalent native workflows and regression coverage exist. Complete S21 acceptance, performance/resource checks, documentation, and integration gates.

### Phase 3 progress — deterministic first-wave implementation exit

- [x] Exact-alias catalog and Agent Chat suggestions cover read-only Android device identity, battery, volume, audio devices, brightness, Gallery wake-lock status, native provider/capability availability, active Gallery downloads, Termux:API availability/status, battery/volume, sensor inventory, camera-hardware information, infrared-frequency discovery, explicit one-time location, scoped Wi-Fi connection/scan reads, and NFC read/write.
- [x] Explicit mutation coverage: brightness accepts strict numeric forms (0–100% converted to 0–255, or explicit level 0–255); volume requires explicit stream family and numeric level (native provider validates the actual maximum); flashlight on/off use typed booleans; brief vibration is fixed at 250ms; Gallery wake-lock acquire is limited to 1–300 seconds and release uses `held=false`; Wi-Fi settings opens Android UI without toggling; URL opening is restricted to explicit HTTP(S) with host/no userinfo/bounded length; speech is exact-text and capped at 1,000 characters with approval; app launch requires a qualified package and provider launchability check; Termux volume/flashlight/NFC actions retain scoped authorization.
- [x] Resolver regressions cover typed arguments, numeric bounds, duration/percentage conversion, URL/package validation, speech/NFC text bounds, and provider identity. Native-command catalog tests assert each visible prompt maps to its declared operation.
- [x] Source consistency review: 33 unique deterministic route IDs, 33 unique visible suggestions, 30 underlying provider operations, 39 unique resolver test methods, no duplicate operation IDs/suggestions/aliases/test methods. This is static source review—not a test run.
- [x] Remaining operations explicitly deferred with existing ownership: app/telephony inventory reads; clipboard read/write and wallpaper; sensor streaming and IR transmission; Bluetooth/GATT/USB; communications/notifications; keystore/biometric; media sessions/search/capture; download cancellation (fresh handle); SAF/document-tree and Accessibility; artifact workflows; shell transports; dynamic MCP/skills/JavaScript/intent providers. Their parameter, privacy, fresh-handle, consent, lifecycle, and cancellation contracts must be audited before deterministic aliases.
- [x] Phase 3 implementation exit reached for this bounded first-wave scope. This does **not** mean all capabilities are migrated or that runtime validation has passed.
- [ ] Updated-head unit tests, debug build, instrumentation compilation, and S21 acceptance remain deferred by owner direction until implementation phases are complete.

**Phase 3 exit:** deterministic first-wave coverage and explicit deferred dispositions are recorded. Phase 4 (optional LLM adapter boundary) has now started; comprehensive validation remains a separate final gate.

### Phase 4 progress — optional model boundary (IMPLEMENTATION EXIT REACHED; VALIDATION PENDING)

- [x] Source audit confirmed the model-neutral `AgentModel` generation interface and structured `FinalAnswer`/`ToolCall` protocol. The coordinator remains the only model-loop tool executor; tool policy/provider authorization and authoritative capture remain runtime-owned.
- [x] Deterministic dispatch precedes model engine/session initialization; exact supported requests can run model-free.
- [x] Added `OptionalAgentModelSession` lifecycle contract: generation, visible-tool names, token-count diagnostics, capability-group selection, interruption, and teardown.
- [x] Added typed `OptionalAgentModelSessionRequest` plus injectable `OptionalAgentModelSessionFactory`. `NativeAgentRuntimeExecutor` uses the factory seam; the default LiteRT implementation adapts the existing helper. `LiteRtLmAgentModel` now implements the session contract.
- [x] Added typed unavailable/initialization exceptions and user-safe messages; engine/session initialization failures surface as errors, and cancellation is preserved. No model-failure retry or alternate execution backend is introduced.
- [x] Added focused source tests for a fake session through `AgentCoordinator`, typed failure messages, and cause preservation (not run).
- [x] Source audit confirms tool-call eligibility, provider approval, sequential execution, authoritative capture before model handoff, callback ordering, cancellation rollback, and native result assembly remain on the existing coordinator/runtime paths. Source tests now cover failure recovery, cancellation, hidden-tool rejection, source-fact callback order, retained results when later inference fails, malformed protocol fail-closed behavior, duplicate/invalid call IDs, and privacy-safe exception handling.
- [x] Source regression coverage added for injected-factory unavailable/initialization/cancellation behavior; malformed native tool-marker and channel-only output fail-closed paths; duplicate, blank, and oversized tool-call IDs; hidden-tool rejection; cancellation; and provider exception-message privacy. These source tests are not executed.
- [ ] Direct runtime integration coverage with a counting factory for deterministic model bypass and unavailable-provider behavior; failure after session creation/cleanup; runtime lifecycle/teardown acceptance.
- [x] Drafted and froze the paired M0 (model-free/unavailable) vs. M1 (model-enabled) evaluation protocol in `docs/GEMMA_4_E2B_BEHAVIORAL_BASELINE.md`, covering deterministic bypass, unsupported requests, tool-boundary rejection, authoritative result fidelity, cancellation, invocation counts, latency, context, resource, and thermal metrics. Execution remains deferred.
- [ ] Complete advisory-only output/result-integrity acceptance and run the protocol during consolidated validation.
- [ ] Validation remains owner-deferred: tests/build/APK/instrumentation/device acceptance are not run until all implementation phases are complete.

## Phase 5 — Consolidation workstream (started; implementation/acceptance pending)

**Objective:** reconcile what is implemented against the migration inventory and acceptance evidence, then close only demonstrably obsolete or duplicate paths. This is not a license to remove capability coverage, provider ownership, backend identity, or fallback paths based on source assumptions.

### Phase 5 slices
- [x] **5A — Source-of-truth reconciliation:** reviewed the current NativeCommandCatalog (33 curated suggestions), deterministic resolver/dispatcher, runtime entrypoint, migration inventory, master roadmap, feature acceptance roadmap, and frozen E2B baseline. Corrected stale documentation that still described only the initial battery/device pilot and updated the current head reference. Strengthened NativeCommandCatalogTest source to require nonblank prompts/labels/operation IDs and unique operation IDs, labels, and prompts.
- [ ] **5B — Runtime-entry and transaction parity:** source review traced catalog submission → resolver → shared AgentToolExecutor → provider → authoritative ToolResult → terminal response → UI mapping/history persistence. Existing tests cover dispatcher success/failure/ambiguous/unsupported behavior, result identity, and protobuf round-trip. Still missing: a direct runtime counting-factory integration test proving zero optional-model factory calls for deterministic and ambiguous routes. Review also identified the non-journaled interruption boundary after provider completion but before event consumption/persistence; do not claim atomic durability until addressed/tested.
- [ ] **5C — Migration coverage / disposition audit (in progress):** inventory now classifies the 33 catalog routes as deterministic; remaining fixed native capabilities as retained model-assisted/specialized; shell as explicit-backend model-assisted; SAF and Accessibility as specialized user-grant/handle-bound flows; media/share/artifacts as retained service/provider workflows; Termux:API as bounded with selected deterministic routes; MCP/skills/JS/intent providers as dynamic retained legacy providers; and AICore as separate fallback. No obsolete capability identified. Strengthened the catalog regression to assert the exact expected provider tool and operation for all 33 routes (not merely an owner-prefix check). Finish schema/approval parity checks and evidence links; test execution is deferred.
- [x] **5D — Obsolete-path removal review (no removals):** reviewed dedicated Agent Chat/native runtime vs Standard Chat/AICore, dynamic legacy MCP/skills/JS/intent providers, specialized SAF/Accessibility/media/share/artifact workflows, and existing diagnostic/management UI. These paths have distinct runtime, policy, user-consent, or provider ownership; no safe duplicate/obsolete removal candidate was established. Preserve all paths; revisit only with equivalence tests, permission/approval parity, result fidelity, and rollback plan.
- [ ] **5E — Consolidated validation and release acceptance (checklist prepared):** updated-head unit tests, debug + instrumentation APK compilation, selected instrumentation/device acceptance, backend/permission/approval/cancellation/timeout/cleanup tests, M6 UI acceptance, E2B baseline execution, resource/thermal checks, and stacked-PR integration review. A Phase 5 acceptance addendum now includes deterministic model-bypass, catalog/provider parity, immediate result persistence, interruption-boundary, provider policy, dynamic legacy inventory, and UI-path retention checks. Device/app-data destructive actions remain separately approved.

**Phase 5 guardrails:** retain the deterministic exact-alias/parameter-pattern resolver (no fuzzy action routing); deterministic routes may dispatch only through the shared AgentToolExecutor and existing provider authorization; model narration never replaces authoritative facts; unsupported requests stay explicit; no backend fallback; no PR merge or device changes without approval.

**Current Phase 5 implementation state:** 5A, 5C, and 5D source-review exits complete; 5B implementation exit reached with immediate non-cancellable ToolResult persistence, but direct runtime counting-factory integration remains an acceptance gap and the provider/event interruption window remains documented; 5E checklist prepared, validation not started. Phase 5 source implementation is complete enough to hand off to validation, not accepted/release-complete. Source-only review; tests/build/APK/instrumentation/device acceptance not run during Phase 5. Source-only review; tests/build/APK/instrumentation/device acceptance not run during Phase 5.

