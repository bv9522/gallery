
## Cloud LLM implementation validation policy

**Historical user-directed hold (2026-12-05; superseded 2026-12-07):** While Cloud LLM source implementation was in progress, builds, tests, code-review passes, CI checks, and device validation were intentionally held. Phases 2–5 are now recorded as source-implementation complete. Brian subsequently authorized consolidated PC validation and the narrowly scoped 11-method S21 instrumentation run documented below. This does **not** authorize live Gemini/OpenRouter requests, credential setup, Paid/Unknown model use, or additional device-side actions; those remain separate explicit approval gates.

# Android MCP — Feature-by-Feature Test Roadmap

## Cloud Model Registry, Resolver, and Registry UI — owner-approved implementation sequence (2026-12-10)

**Decision:** Build the Cloud Model Registry as the canonical, durable model-metadata layer, then build its catalog resolver, then build the Registry UI. Deep AI may complete multiple items from the earlier nine-step development sequence within each post. The three posts below are the implementation boundaries; they are not a one-step-per-post restriction.

**Integration branch:** `phase-10j-authoritative-ui-and-model-baseline`. The Cloud model picker/filter/chat refinement work from `feature/cloud-model-picker-chunk-01` has been merged into this branch by PR #66 (merge commit `a9f2504b4b17b20d801fcac1108f7d4be04cfdb8`). The two 10j-only Cloud Model inventory/enrichment commits and the 29-commit Chunk 01 line are now preserved together. Deep AI must pull this branch and inspect its actual current HEAD before implementation; do not switch to `main` or continue work on the old feature branch.

### Source artifacts to consolidate in Post 1

The following eight committed research artifacts are the migration inputs and audit sources:

1. `docs/CLOUD_MODEL_MASTER_INVENTORY.md`
2. `docs/CLOUD_MODEL_MASTER_INVENTORY.csv`
3. `docs/CLOUD_MODEL_MASTER_INVENTORY_REVIEW.md`
4. `docs/CLOUD_MODEL_METADATA_ENRICHMENT.md`
5. `docs/CLOUD_MODEL_METADATA_ENRICHMENT.csv`
6. `docs/CLOUD_MODEL_METADATA_ENRICHMENT_REVIEW.md`
7. `docs/CLOUD_MODEL_METADATA_ENRICHMENT_CHANGELOG.md`
8. `docs/CLOUD_MODEL_METADATA_RECONCILIATION.md`

Keep these source artifacts intact as historical/research evidence. They are not to be replaced by a lossy export of the new registry.

### Post 1 — Build the canonical Cloud Model Registry

Create and integrate the durable runtime Model Registry by combining **all** information in the eight artifacts above. Do not merely add another parallel inventory or flatten the research into the existing `CloudModel` picker DTO.

Required baseline and migration invariants:

- Migrate the exact 503 provider-scoped records: 68 Gemini Developer API and 435 OpenRouter. Identity is the pair `(provider, exact provider model ID)`; never fuzzy-match, rewrite IDs, or deduplicate across providers.
- Preserve the complete original provider catalog object for every record, with its source, capture timestamp, and provider identity. The original `original_snapshot_json` payloads must remain recoverable and round-trip exactly.
- Preserve all enrichment values, per-field evidence, source URLs, confidence/status/notes, review flags, and historical lifecycle/pricing qualifications.
- Preserve all five inherited experience decisions and their rationale/evidence for all 503 records (2,515 decisions/evidence entries). Do not silently recalculate or rewrite the inherited values during migration.
- Preserve all 130 original human-review cases and all 184 enrichment rows with one or more unresolved fields. Unknown, missing, not found, unreported, and ambiguous remain distinct from unsupported, unavailable, free, or zero-cost.
- Keep the proposed experience corrections in the reconciliation document as proposals only; do not apply them as an unreviewed baseline rewrite.
- Preserve provider boundaries, exact IDs, alias/redirect relationships, future effective dates, price units, tier/account qualifiers, dynamic/composite pricing, and source dates.
- Preserve the distinction between provider facts, researched conclusions, and Gallery adapter/experience compatibility decisions. Catalog capability does not prove Gallery adapter support; a provider API listing does not prove account entitlement or live availability.
- Keep the current Gallery picker model and UI concerns separate from the canonical registry schema. Registry records may be mapped into existing runtime/picker models, but the registry is the authoritative durable metadata store.

The canonical record should support, at minimum:

- **Identity:** provider, exact provider model ID, developer/attribution, display name, family, Series, and stable record identity.
- **Provider catalog facts:** raw source object, normalized current fields, provider-specific metadata, source/version/capture timestamp, last-seen timestamp, and a deterministic per-model catalog fingerprint.
- **Research:** model purpose/type, primary task, input/output modalities, context/output limits, streaming/tool/function/structured-output capabilities, API surface/endpoint semantics, pricing with units and qualifications, availability/lifecycle/aliases/redirects, evidence URLs, evidence dates, confidence, ambiguity, and review state.
- **Gallery integration:** versioned adapter compatibility and evidence, plus the five existing experience decisions (AI Chat, Agent Chat, Ask Image, Audio Scribe, Video Moment Finder) and their rationales. Keep each experience decision distinct from provider capability and adapter support.
- **History:** prior field values, observation/research timestamps, source/evidence references, and reason for each change. Do not overwrite the only copy of a prior value.
- **Data quality:** explicit unknown/unreported/not-found/ambiguous states; never use null/empty as an implicit negative or zero.

Choose a persistence and migration design that fits the existing Android architecture after inspecting the merged branch. Make migration idempotent and transactional where supported. Include schema/versioning and recovery behavior. Validate exact membership, provider-scoped IDs, raw-object round trips, every inherited decision/evidence entry, and unresolved review queues before considering Post 1 complete. Add focused automated tests for migration, serialization/deserialization, versioning, and preservation. Do not delete the eight source artifacts.

**Post 1 deliverable:** a working, tested canonical Registry integrated with Gallery's architecture, plus a concise schema/migration report documenting exact preservation counts and any explicitly unresolved mapping. No resolver or Registry UI is required in this post.

### Post 2 — Build the catalog resolver on top of the Registry

Implement the resolver using the Registry from Post 1. It must compare current provider catalogs against stored provider-scoped records, detect both new models and changes to existing models, and use field-level differences to decide how much external research is needed.

Core behavior:

1. Retrieve the latest public catalogs from Google Gemini Developer API and OpenRouter. Preserve provider-specific raw objects and source timestamps. Keep source connectors/configuration extensible for the additional first-party and specialized documentation sources actually used in the existing research artifacts; do not falsely claim Anthropic or Hugging Face were used in the original work.
2. Match only by exact `(provider, model ID)`. Never merge same-looking IDs across providers or fuzzy-match renamed IDs.
3. Compare current provider metadata for **every** registered model on each resolver run. Calculate provider-aware fingerprints from meaningful fields actually available from each provider; do not assume Google and OpenRouter expose identical schemas.
4. For an unchanged existing model, skip redundant external model research—but do not skip catalog comparison. An unchanged catalog object is not evidence that no model has ever changed or that documentation is permanently current.
5. For a new model, create a registry record and perform the full applicable research workflow using source selection appropriate to its developer/provider and claims.
6. For a changed model, update the provider facts and research only the affected claims/fields. Examples: price change triggers pricing verification; modality change triggers modality/capability and affected Gallery experience review; description/identity/task changes trigger purpose/type/Series reassessment; endpoint/parameter changes trigger adapter-compatibility reassessment.
7. Track provider-catalog changes separately from developer-documentation changes. Documentation freshness checks should be source-aware and claim-aware; do not launch a full research sweep for every unchanged model on every run.
8. If a model disappears from a current catalog, retain its Registry record and history, mark its listing state as missing/unlisted with last-seen and observation details, and investigate lifecycle/deprecation where evidence supports it. Never delete it or silently substitute another ID.
9. Preserve partial work and support resumption after interruption, rate limiting, or research failure. There is no hard 60-second runtime limit and no arbitrary fixed total-run cap. Use durable progress/checkpoint state rather than losing completed research when a run is interrupted.
10. Produce a durable run report: new models, changed models, exact changed fields, documentation-only updates, models no longer listed, unresolved research, errors, and evidence/source references. Record run start/end, source freshness, and per-record outcomes.

Use a source directory/rules model that records source URL/domain, publisher/developer, authority/purpose, claim types supported, retrieval strategy, and last checked date. Select sources by model developer and claim (for example, OpenRouter for its catalog/route/pricing facts and the relevant developer's first-party docs for model purpose/capabilities); do not query every source for every model. Research should be selective and evidence-driven.

Do not invoke models, configure credentials, or make paid inference calls to discover metadata. Catalog and documentation discovery is not model inference. Missing evidence stays unknown and is reported for review.

**Post 2 deliverable:** a tested resolver with deterministic matching/fingerprinting, selective research, change detection, retained history, disappearance handling, resumable execution, and durable run reports. Include synthetic regression cases for new, unchanged, field-changed, documentation-changed, disappeared, ambiguous, and interrupted records.

**Resolver storage assessment (2026-12):** Resolver snapshots, per-snapshot observations, run reports, discoveries, changes, and research tasks share the Registry Proto DataStore and currently have no count/byte cap or compaction. Every successful refresh intentionally appends a full raw compressed provider response and a separate normalized observation list, including unchanged catalogs. A live OpenRouter all-output-modality catalog response (778 models, `limit=1000`) measured 1,325,115 bytes raw and 140,822 bytes gzip-compressed; the independently stored normalized observation JSON was approximately 1.33 MB for the same response. Thus an unchanged OpenRouter refresh currently costs roughly 1.47 MB plus protobuf framing and any new event/task/report records. Gemini is paginated and its exact current storage cost varies with catalog size; no credentialed Gemini measurement was taken for this assessment. Repeated unchanged runs do not deduplicate snapshots; run reports and successful snapshots also persist. Change/research tasks are normally generated only on discoveries, changed fields, and presence transitions, but their histories are append-only. The presence index is keyed by exact provider/model identity, while run/snapshot/change/discovery histories grow with observed refreshes and catalog churn. Proto DataStore rewrites the serialized state atomically and exposes the full state to readers; there is no resolver-level compaction, so increasing disk use, serialization/copy memory, and write latency can eventually affect startup/storage reliability even without a small fixed record limit. No raw evidence or history is pruned in Post 2. Before production-scale long-term use, measure actual on-device growth and design an explicit, auditable retention/archive strategy that preserves source snapshots, provenance, and referenced historical evidence; no safe evidence-preserving policy is justified yet.

The resolver performs catalog comparison and creates full/targeted research tasks; `completeResearch` stores supplied conclusions/evidence but does not autonomously browse or perform external metadata research. New discovery does not create/approve Registry records or change model eligibility/lifecycle.

### Post 3 — Build the Model Registry UI

Build the UI over the canonical Registry and resolver. This is a Registry/maintenance experience, not a redesign of the Cloud model picker.

Required overview:

- Total registered model count.
- **Model updates detected** (use this label rather than “Research pending”).
- New models detected.
- Catalog/research source indicators.
- Last resolver run and its outcome.
- An explicit **Filter** button to start an on-demand resolver run.
- No runtime-limit badge or fixed 60-second display.

The run/change report must let the user inspect new, changed, unlisted, documentation-updated, and unresolved models, with exact fields changed, before/after values, source/evidence, timestamps, and status. Clearly distinguish a provider catalog change from a research/evidence refresh and from a Gallery adapter/experience decision change. Show errors and resumable work without discarding successful results.

Keep the existing Cloud model picker behavior and all of its established filter dimensions intact—including Series and Model Type. The Registry UI must not remove or repurpose those picker filters. Preserve the existing provider separation and exact model identities. Do not add chat-window buttons for model administration; model selection remains in the model-selection experience.

**Post 3 deliverable:** a usable Registry overview, on-demand Filter workflow, model detail/history inspection, and change-report UI with focused UI/state tests.

### Cross-post implementation and acceptance rules

- Complete Posts 1, 2, and 3 in order. Each post may cover multiple items from the original nine-step development sequence when they belong to that post's coherent deliverable.
- Before editing, inspect the actual current branch/HEAD and relevant source. Work only on `phase-10j-authoritative-ui-and-model-baseline`; do not use `main` or resurrect the superseded Chunk 01 branch as the working target.
- Preserve the merged Chunk 01 picker/filter/chat work, including existing filter fields and regression tests. Do not replace working picker behavior with a premature Registry UI redesign.
- Keep Gemini Developer API and OpenRouter catalogs/provider contexts distinct.
- Keep local Gemma execution separate from cloud provider inference. The Registry is metadata infrastructure; it must not route Cloud models into local model download/initialization.
- Keep provider facts, research conclusions, Gallery adapter compatibility, experience eligibility, availability/lifecycle, and pricing/funding as separate dimensions.
- Unknown is not unsupported; missing is not unavailable; unknown pricing is not free; a listed capability is not a tested Gallery feature.
- No live provider inference, paid model calls, credential setup, S21 installation, device operation, or unrelated feature work is authorized by these three posts.
- After each post, report changed files, schema/API decisions, migration/resolver/UI behavior, tests and results, exact preservation counts where applicable, and remaining risks. Stop for owner review before starting the next post.


## Current verified checkpoint — 2026-12-07

**Cloud LLM implementation:** Substantially further along than the original C1/C2 planning ledger suggests. The current branch records Phases 2–5 as source-implementation complete: provider streaming/inference and transcript handling; shared local/cloud Standard chat; Cloud Agent Native Commands, MCP, Gallery skills/JavaScript and approval/action hosting; and capability/pricing/quota/catalog-cache/multimodal/settings/usage/feedback features. These are implementation claims, not a claim that every provider/UI path has been exercised live.

**Cloud validation evidence now recorded:** Shizuku production APK assembly passed; the focused cloud JVM regression invocation passed after two test/restore fixes; the complete Shizuku JVM unit-test suite passed; the Shizuku AndroidTest APK assembled; and the three owner-approved S21 framework/Compose classes passed **11/11** on the awake, unlocked SM-G991U. The five earlier Compose hierarchy failures were reproduced while the device was dozing with NotificationShade foreground; the same tests passed after wake/unlock, including after restoring the original Compose BOM. See the Phase 6 validation entries at the end of this document.

**Cloud validation still open:** No Cloud-specific Android instrumentation/UI tests currently exist in the five-class AndroidTest inventory. No live Gemini or OpenRouter request, configured-key test, cloud model-picker acceptance, or real Cloud Agent/native-tool round trip on the S21 has been recorded. Current-head CI status also remains unconfirmed. Do not conflate the 11 generic UI/framework passes with Cloud-provider acceptance.

**Phase status reconciliation:** Phases 2, 3, 4, and 5 are source-complete; Phase 6 is actively underway, with PC build/JVM gates and the approved generic S21 instrumentation gate passed. Cloud-specific UI/device/provider acceptance remains outstanding. Historical C1/C2 and early C3/C4/C5 roll-up text below is retained as dated implementation history; where it conflicts with this checkpoint or later phase-closure entries, this 2026-12-07 checkpoint is authoritative.

### Focused correction follow-up — 2026-12-08

**Scope/boundary:** This follow-up preserves the provider-neutral Cloud/local split: `CloudModel` remains outside local `Model` download/initialization, and Cloud inference continues through the Cloud runtime. No Gemini request, key setup, S21 installation/modification, or device acceptance was performed or authorized in this follow-up.

**Cloud Agent blank-screen investigation:** Static review traced the Cloud Agent route through `GalleryNavGraph` → `CloudChatScreen` → `AgentChatViewModel`/`LlmChatViewModelBase`, including asynchronous provider-settings restore, session initialization, MCP/skills loading, and loading/error/ready-empty UI states. Source inspection did not establish a reproducible blank-screen cause. Added `CloudAgentScreenInstrumentedTest`, which drives the real `CloudChatScreen` with an Agent task, synthetic Cloud model, and fake runtime/persistence, asserting the ready empty state, composer, and send control. This is focused UI regression coverage, not a test of the production Hilt `AgentChatViewModel` plus live MCP/skills lifecycle. It compiled into the AndroidTest APK but was **not executed**; the blank-screen report therefore remains unresolved pending instrumentation/device reproduction.

**ConfigDialog correction:** Reduced footer button content padding and spacing so Restore/Cancel/OK (or Apply) actions consume less of the narrow side-sheet row. Added `ConfigDialogLayoutInstrumentedTest` for visible footer controls, Cancel/OK horizontal alignment, and the OK callback. It compiled but was **not executed**. The layout diagnosis is source-based; no visual/device confirmation is claimed.

**Cloud Agent composer/UI parity follow-up — 2026-12-08:** Compared against Gemma’s `MessageInputText.kt` and shared composer components (`SharedChatComposerSurface`, `SharedChatComposerTextField`, `SharedChatComposerActionRow`, and `SharedChatComposerPrimaryAction`). Cloud Agent now follows the same two-row bordered composer, 76dp minimum slot, 12dp horizontal/8dp vertical surface inset, weighted text field, task-colored send control, and trailing microphone. Native Commands is the first chip in the empty-state prompt-action row, not inside the composer; Skills and MCP remain composer accessories alongside supported attachments in a horizontally scrollable group, while microphone and send/stop remain fixed at the row end. Agent-only outer horizontal inset removal lets the composer match Gemma’s available width without changing the message-list insets. Cloud Standard stays on its existing task-conditional dimensions/action content and provider runtime; no Gemma Standard or Gemma Agent source was changed.

**ConfigDialog footer follow-up — 2026-12-08:** Replaced spread-out footer actions with a compact 4dp-spaced row using the existing compact button padding. Extended `ConfigDialogLayoutInstrumentedTest` to assert Restore and Cancel adjacency as well as Cancel/OK row alignment. No screenshot or pixel-level visual acceptance was performed.

**PC validation for this follow-up:** `:app:assembleShizukuDebug`, `:app:testShizukuDebugUnitTest`, and `:app:assembleShizukuDebugAndroidTest` all passed. The JVM suite reports 568 tests, 0 failures, 0 errors, 0 skipped. AndroidTest source compilation passed; neither new instrumentation test was executed. ADB read-only queries report an attached SM-G991U at 1080×2400, 480 dpi, Android 15. No app was installed/launched and no device settings or files were changed. A same-density screenshot comparison and visual confirmation remain pending; do not infer UI acceptance from matching nominal dimensions alone. No live provider request or credential setup occurred.

**Four-chat parity review (static):**

| Experience | Path/runtime | Review result |
|---|---|---|
| Gemma Standard | `LlmChatScreen` / `ChatPanel`, local `@AiChatExecutor` path | Retains local model/session execution and shared chat chrome. |
| Cloud Standard | `CloudChatScreen` with `CloudStandardChatViewModel` | Shares shell/top bar/composer patterns while using Cloud selection/inference; no local Gemma runtime substitution found. |
| Gemma Agent | `AgentChatScreen` backed by local Agent runtime | Retains local Agent/tools path and shared chat UI. |
| Cloud Agent | `CloudChatScreen` with `AgentChatViewModel` and Cloud Agent runtime | Uses the Cloud runtime plus shared UI; MCP/skills initialization remains asynchronous. The new test covers the shared Agent-task screen render with fakes, not production DI or live tool dispatch. |

The review is source-level; pixel parity and end-to-end tool/lifecycle acceptance remain unverified. Existing shared-layout instrumentation covers common layout behavior but is not equivalent to running all four complete chat screens.

**PC validation — 2026-12-08:**
- `:app:testShizukuDebugUnitTest`: PASS, 568 tests, 0 failures, 0 errors, 0 skipped.
- `:app:assembleShizukuDebug`: PASS.
- `:app:assembleShizukuDebugAndroidTest`: PASS; both new AndroidTest sources compiled. Instrumentation tests were not run.
- Focused synthetic Cloud suite: PASS, 23 tests across `CloudAgentModelAdapterTest` (8), `CloudChatModelResolutionTest` (4), `CloudInferenceRetryTest` (5), and `CloudInferenceTransportTest` (6). Retry tests exercise synthetic Gemini 503 handling before output, and ensure no retry after partial streamed output, on authentication failure, or cancellation. No live provider request was made; provider availability is not inferred.

**Remaining:** Reproduce the Cloud Agent blank screen with production DI and capture a failure/success trace; execute the Cloud Agent and ConfigDialog instrumented tests in an authorized PC emulator/instrumentation environment; visually verify four-chat parity. S21 acceptance remains a separate explicit gate and was not part of this task.

### Cloud Agent capability and PDF integration follow-up — 2026-12-09

**Scope:** The runtime remains the existing Cloud/local split and Cloud Agent remains `AgentChatViewModel` → `NativeAgentRuntimeExecutor` → `AgentCoordinator`/`AgentToolExecutor`. No separate Cloud Agent execution architecture was introduced, no approval/authorization behavior was weakened, and no live Gemini/OpenRouter request or S21 app operation was performed.

**Capability normalization:** Gemini `models.list` still supplies model availability methods and token limits, not per-model function-calling, structured-output, or full modality metadata. The catalog now applies an explicit, documented-ID capability profile only to the listed Gemini model IDs; new/unknown IDs remain `UNKNOWN` rather than being inferred by prefix or `generateContent`. Pricing/free-tier eligibility remains `UNKNOWN` because models.list does not identify account/project eligibility. OpenRouter capability parsing now recognizes `file`; tool calling requires the explicit `tools` parameter (not only `tool_choice`), and structured output recognizes either `response_format` or `structured_outputs`. The picker always displays missing context/output limits, prices, and funded-account requirements as “not reported.”

**Native Commands:** The Cloud Agent Native Commands sheet/button no longer depends on model function-calling metadata. Its exact command prompts continue through `NativeAgentRuntimeExecutor` deterministic resolution before model construction and through the existing `AgentToolExecutor` registry dispatch. Model-directed Skills/MCP remain gated on explicitly supported function calling; the UI now explains that distinction. Regression coverage checks the command-button availability policy independently from cloud model tool support; existing adapter tests continue to prove unknown capability exposes neither tool schemas nor dispatch allowlist.

**PDF and multimodal inputs:** Added `FILE` as a separate normalized input modality and enable the document picker only when the provider catalog/profile reports it. Gemini inline PDF parts use `inlineData` with `application/pdf`; OpenRouter Chat Completions uses the documented `file` content part and base64 data URL. Attachments retain the existing per-file/combined byte bounds and are accepted by the Agent adapter only when `FILE` is in the selected model’s input modalities. Mock HTTP tests verify both provider payloads; no provider network requests were made. Gemini model capability profiles remain explicit and may need refresh against provider documentation when models change.

**PC validation — 2026-12-09:** Targeted synthetic suite passed **31 tests** across `CloudCatalogCapabilityNormalizationTest` (10), `CloudCatalogSourceCapabilityTest` (2), `CloudInferenceTransportTest` (8), `CloudAgentModelAdapterTest` (10), and `CloudChatScreenCapabilityTest` (1). Full `:app:testShizukuDebugUnitTest` passed **576 tests, 0 failures, 0 errors, 0 skipped**. `:app:assembleShizukuDebug` and `:app:assembleShizukuDebugAndroidTest` passed; AndroidTest sources compiled but instrumentation tests were not executed. No API keys were configured and no live provider request was made. No app was installed/launched on the SM-G991U; no on-device or visual acceptance is claimed.

### Gemini protocol/settings/telemetry follow-up — current uncommitted work

**Implementation:** Cloud Agent now carries the provider’s function-call ID and opaque original Gemini call-part JSON separately from Gallery’s internal duplicate-execution ID. The original call part is retained through AgentCoordinator, Cloud conversation history and protobuf persistence, and is replayed for Gemini follow-up. Streamed call parts are assembled without dropping the provider signature. `gemini-3.8-flash` tool calls fail closed if their required first-call thought signature is absent; serialization also refuses missing/malformed signatures or mismatched provider IDs rather than fabricating them. This strict signature profile is intentionally limited to the explicitly documented model ID, not guessed from a family prefix. Gemini LOW/MEDIUM/HIGH thinking configuration is exposed only for that explicit catalog profile; “Provider default” leaves the API setting absent. Output ceilings remain bounded by catalog metadata and user settings. Cloud Agent telemetry surfaces provider-reported cached/thought/tool-use or reasoning token fields, client-observed request elapsed/first-visible-text times, and retry counts. Cost display explicitly excludes separately reported thought/tool-use tokens and provider-specific pricing adjustments.

**Offline evidence:** Added regression cases for signed-part replay, missing-signature rejection, provider-ID correlation, history persistence, thinking-setting normalization, usage metadata and retry reporting. No live Gemini/OpenRouter call was made, and no latency benchmark was run. The reported 103-second response therefore remains unverified; the added telemetry can provide evidence from a future authorized request but does not diagnose that historical latency by itself.

**Eligibility limitations:** No credentials or Cloud catalog snapshot are present in this workspace. The 68-model eligibility matrix, account/project-specific Gemini free-tier status, and live Skills/MCP compatibility remain unsubstantiated. `models.list` does not establish free-tier eligibility; missing capability metadata remains Unknown rather than Unsupported. No claim of Cloud Agent blank-screen resolution, production Hilt/MCP lifecycle verification, or S21 acceptance is made.

**PC validation:** On the exact current tree, `:app:assembleShizukuDebug`, `:app:testShizukuDebugUnitTest`, and `:app:assembleShizukuDebugAndroidTest` all passed. The test XML reports 593 tests, 0 failures, 0 errors, 0 skipped. AndroidTest sources compiled; instrumentation was not executed. The Gemini HTTP-400/schema projection, catalog classification, picker filtering, and Native Commands wrapping changes remain uncommitted. No live provider request was made. ADB was unavailable in the validation environment, so no device operation or instrumentation execution was attempted. This validation does not establish a confirmed root cause for any individual reported Gemini 400.

**Cloud picker refinement PC validation — 2026-12-09:** Follow-up changes add an independently expandable Filter & Search section (collapsed initially), per-model metadata disclosure, pricing as an OR-within-price/AND-across-facets filter, explicit embedding modality classification, catalog availability separated from Gallery chat compatibility, and model-specific documentation/availability notes. Tests cover the filter facet semantics, picker expansion/disclosure behavior, Gemini catalog and compatibility distinctions, OpenRouter prompt/completion pricing conversion, and embedding modality normalization. `:app:testShizukuDebugUnitTest` passed with **601 tests, 0 failures, 0 errors, 0 skipped**; focused `CloudCatalogCapabilityNormalizationTest`, `CloudCatalogSourceCapabilityTest`, and `CloudModelPickerFiltersTest` passed with 12, 3, and 8 tests respectively. `:app:assembleShizukuDebug` passed. `:app:assembleShizukuDebugAndroidTest` passed after correcting unsupported Compose assertions; this confirms AndroidTest compilation/APK assembly only and does not mean instrumentation was executed. `git diff --check` passed. No Gemini/OpenRouter request, credential setup, installation, or device operation occurred. Live catalog counts, account-specific eligibility, visual/device acceptance, and instrumentation results remain unverified. The refinement is uncommitted; the unrelated whitespace-only `AgentModel.kt` change is excluded from this work.


**Status (owner-confirmed checkpoint, 2026-12-05):** Chunk 00 is CLOSED. Chunk 01 is CLOSED per Brian's explicit owner confirmation; older detailed entries below may retain historical intermediate statuses and must not reopen the chunk. Chunk 02 is the CURRENT ACTIVE CHUNK and remains OPEN. Its 31 core PC/JVM methods have recorded exact-method PASS evidence; 16 additional unique supplementary PC/JVM methods remain to be executed before any Chunk 02 S21/device or real-Gemma testing. The earlier model-mediated TERMUX call supplied `timeout_ms=200` instead of the requested 2,000; retain this as a separate Chunk 02 model/tool-argument fidelity issue. Preserve the existing 12-chunk sequence.
**2026-11-30 UI follow-up:** Native Commands was relocated from the non-scrollable chat-content tail into the Agent Skills empty-state sample-prompt chip row as the first chip. It opens a scrollable bottom sheet; selecting a command submits its exact deterministic prompt. The old inline panel was removed. GitHub changes are committed but device/build validation is pending; confirm chip order, sheet scrolling, selection routing, and dismissal on-device before marking accepted.
**Owner workflow:** Review and execute one chunk at a time with Brian. Do not run the entire device matrix in one session.  

**Implementation baseline**: Stage 10A–10I onboarding is implemented on the current stacked branch. GitHub Actions workflow #130 passed unit tests, Shizuku debug build, signing-certificate verification, release build, and artifact upload on PR #60 head `e839f0a6ed612820ee44d550a1606e81de828604`. Workflow #118 remains historical CI evidence (308 unit tests). CI is not proof of device acceptance or exhaustive feature coverage.  
**Target:** unrooted Samsung Galaxy S21 SM-G991U, Android 15 / One UI 7, package `com.google.aiedge.gallery.shizuku`. Keep Knox intact.  
**Related authority:** [Master project roadmap and progress ledger](ANDROID_CAPABILITY_OWNERSHIP_AND_IMPLEMENTATION_PLAN.md), [provider matrix](ANDROID_CAPABILITY_PROVIDER_MATRIX.md).

## Cloud LLM provider integration — implementation plan (2026-12-05)

**Owner decision:** Add Google's **Gemini Developer API** and **OpenRouter** as first-class cloud model providers in Gallery. Retain the existing on-device Gemma models and their current local inference path. Cloud providers must integrate with Gallery's existing chat, approved native tool/runtime dispatch, and Android backends; they are not a separate chatbot disconnected from Android MCP.

**Catalog and pricing decision (owner-confirmed 2026-12-05):** Display the complete live model catalogs returned by Gemini and OpenRouter, including every paid model. Classify each model as **Free**, **Paid**, or **Unknown** and show that status directly in the selector alongside provider/model identity and capability metadata. **Do not hide, disable, or reject a model solely because it is Paid or Unknown.** Brian prefers visibility and informed choice over a redundant no-spend lockout. Paid/Unknown models remain selectable; make pricing/status conspicuous and explain that a billing-enabled provider account/API key can incur charges. Do not claim that the app cannot cause charges merely because Gallery does not collect payment details. Never silently change the selected model or provider. No automatic paid fallback; any provider/model switch requires an explicit user choice.

### Source/UI audit and presentation decision

The current branch was inspected at commit 40e07115ead88dc135514d02c67cf1ec0cb27981. Relevant Gallery source:

- Local model catalog/list: Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/modelmanager/ModelList.kt, ModelManager.kt, and SectionedModelSelectionScreen.kt.
- Local model state and selection: ModelManagerViewModel.kt (ModelManagerUiState.selectedModel, getAllModels(), and selectModel()).
- Model card presentation is delegated to the existing ui/common/modelitem/ModelItem component.
- Chat integration: ui/llmchat/LlmChatScreen.kt and customtasks/agentchat/AgentChatScreen.kt.
- Native Commands precedent: ui/common/chat/NativeCommandSuggestions.kt is presented from an Agent Chat ModalBottomSheet in AgentChatScreen.kt; the button/chip is integrated into the existing chat empty-state/sample-prompt row. This is the closest UI pattern for adding a provider/model selector without inventing parallel navigation.

**UI decision (owner correction, 2026-12-05):** The cloud selector belongs in Gallery's **model-selection experience before chat begins**, not in the chat window's Native Commands / Agent Skills action row. The Native Commands button is only rendered after a model has already been selected and chat is active; copying that placement would make cloud selection circular and too late. Add a first-class Cloud provider/model section or selector to the existing model-selection flow, visually matching the local model cards. It must be reachable when launching **both Standard Chat and Agent Chat**. Keep the local Gemma catalog intact and clearly distinguish Local from Cloud. The selector may open a dedicated scrollable catalog screen/sheet from the pre-chat model picker, with Gemini and OpenRouter sections, search/filter, refresh status, and Free/Paid/Unknown labels. Selecting a cloud model updates the shared selected-chat-model state and provider route; it must not pretend to be a locally downloaded Model or enter local download/import/initialization lifecycle. The chat's in-session model indicator may show the current selection, but chat action buttons are not the entry point for changing providers.

The existing Gallery chat passes a concrete local Model through ChatView and LlmChatViewModel. Before UI implementation, map that type boundary and introduce a provider-neutral selected-chat-model/execution adapter (or narrowly scoped cloud adapter) rather than forcing remote models into local model storage, initialization, benchmark, or download assumptions. Preserve local Gemma selection and behavior unchanged. A selected model remains stable for the active conversation; catalog refreshes must not silently switch it.

### Provider behavior and catalog discovery

1. **Gemini Developer API**
   - Use the official Gemini Developer API and its live models.list endpoint to discover the current catalog. Refresh on demand and at a conservative background interval; cache the last successful response and show last-refresh time plus stale/error state.
   - Preserve provider model IDs and metadata returned by Google. Normalize only into Gallery's internal catalog record; never replace canonical IDs with guessed aliases.
   - The list endpoint does not establish free-tier eligibility or per-project quota. Join discovery metadata with current official pricing/free-tier information and model capability metadata. Treat eligibility as project/account-specific where necessary; do not infer that every listed model is free merely because the API key can list it.
   - Show the complete returned catalog. Mark every model Free, Paid, or Unknown. Pricing classification is informational, not a selection gate: all catalog entries remain selectable. Never mislabel Unknown as Free.
   - Do not make a paid probe merely to discover price. If pricing cannot be established, retain Unknown and explain the uncertainty in the selector. User selection of a Paid or Unknown model is an explicit choice; do not add a hidden request-layer rejection based solely on its pricing class.

2. **OpenRouter**
   - Use OpenRouter's OpenAI-compatible API and live model catalog endpoint. Preserve canonical model IDs, provider attribution, modality/capability metadata, pricing and free-variant status.
   - Display all catalog entries, including paid models, with explicit Free/Paid/Unknown status. All entries remain selectable; the status and any known per-token/request pricing must be visible before use. A displayed $0 price is classified Free only when the provider metadata supports that conclusion; otherwise use Unknown.
   - **Quota fact verified 2026-12-05:** OpenRouter free variants (model IDs ending in `:free`) are limited to 20 requests/minute and **50 requests/day total across all free variants**, not 50 per model. Failed attempts count. The counter is exposed by GET `/api/v1/key` as `data.free_model_daily_requests` with used/remaining/limit; the counter resets on the UTC day. Added OpenRouterUsageRepository and CloudModelCatalogViewModel state to retrieve this quota. Other $0-priced models without the `:free` suffix may still require a funded account; the catalog records this access caveat rather than assuming every $0 model is credit-free. Do not purchase credits or depend on the higher paid-credit quota. Source: [OpenRouter limits documentation](https://github.com/OpenRouterTeam/docs/blob/main/api_reference/limits.mdx) and [free models FAQ](https://openrouter.ai/collections/free-models).
   - Respect upstream provider-specific rate limits and 429/Retry-After responses. Do not retry in a tight loop or consume the daily allowance through blind retries.

3. **Catalog refresh and capability matching**
   - Keep discovery dynamic; do not ship a fixed list of model IDs as the authoritative catalog. Persist a bounded cache for offline display, with timestamps and clear stale-data labels.
   - Normalize provider metadata into a shared record: provider, canonical ID, display name, description, input/output modalities, context/output limits where supplied, function/tool calling, structured output, streaming, pricing/free eligibility, rate-limit state, and source/refresh timestamp.
   - Model availability, model capability, price classification, account quota, and user selection are separate states. A model can be visible but unavailable, free but incompatible, compatible but quota-exhausted, or paid/unknown and still selectable (with the required first-use acknowledgement).
   - Filter selectable models by the current task: ordinary text chat, vision, audio, or native tool/function calling. Never infer tool support from a model family name; use provider metadata and bounded compatibility tests.
   - Refresh must not change the selected model mid-response or mid-conversation. If a selected model disappears or becomes unavailable, retain the conversation and show a clear blocked/unavailable state; require an explicit user choice to switch.

### Shared chat/runtime integration and trust boundaries

- Introduce a provider-neutral cloud inference contract behind the existing chat/runtime boundary. Implement Gemini and OpenRouter adapters; keep the existing local Gemma adapter/path. Normalize streaming text, usage, finish reasons, provider errors, and tool/function calls without erasing provider-specific diagnostics.
- Cloud models may interpret a user's request and propose/select tools from the already approved Gallery native tool registry. They do not own Android execution. Route tool calls through the existing authoritative native dispatcher, argument/schema validation, ownership registry, permission checks, scoped approval/confirmation, backend selection, and evidence/result contracts.
- Native backends remain the source of truth. The model cannot invent device facts, rewrite a provider failure as success, bypass permission/approval, directly call arbitrary Android APIs, or choose an unregistered backend. Feed authoritative tool results back to the selected model for response synthesis.
- Preserve deterministic native-command routing: explicit Native Commands must continue to reach the native dispatcher before any model fallback. A cloud model must not reinterpret a command that the native UI promises to route deterministically.
- Support tool-call round trips, multiple calls within bounded loop limits, cancellation, timeouts, context/result budgets, malformed arguments, unsupported tools, and provider interruption. Retain successful native tool evidence if the cloud model fails after tool execution. Prevent duplicate side effects on retry.
- Provider/model fallback is opt-in and explicit. Default behavior is no automatic provider or model switch. If a provider is rate-limited or unavailable, explain it and let the user choose another model; show that model's pricing class before selection.

### Credentials, privacy, and spending safeguards

- Add separate Gemini and OpenRouter API-key setup/status controls. Store secrets using Android Keystore-backed encrypted storage; never hardcode keys, commit them, put them in ordinary preferences, expose them in diagnostics, or log authorization headers.
- Mask keys in the UI; provide explicit replace/clear actions and safe validation. Follow each provider's documented authentication flow.
- Pricing status is surfaced in the model selector and remains attached to the selected-model/session metadata. Do not enforce a global no-spend request gate: Brian explicitly chose to display and permit Paid and Unknown models rather than disable them. Before first use of a Paid or Unknown model, show a concise, explicit cost/uncertainty notice and require user acknowledgement; do not imply this guarantees a free request. Never switch models/providers automatically. Gallery itself must not purchase credits, enable billing, or initiate account upgrades.
- Disclose provider data handling before first cloud use. Google's Gemini Developer API free-tier terms may permit Google to use submitted content to improve products; warn users not to send sensitive personal information, credentials, private messages, or confidential files. Clearly identify when content leaves the device and which provider/model receives it.
- Keep prompts, attachments, model outputs, usage metadata, and native tool evidence within explicit size/type bounds. Do not silently upload local files, screenshots, or conversation history beyond the content needed for the current request.

### Implementation sequence (one stage at a time)

**Stage C1 — Source mapping and contracts (PC-only):**
- Map the local model-selection and chat call chain, including Model, Task, ModelManagerUiState, ChatView, LlmChatViewModel, and Agent Chat's native command insertion/dispatch path.
- Define provider-neutral catalog, pricing/eligibility, capability, selection, credential, usage/quota, and inference request/result contracts.
- Record exact provider endpoints, authentication, rate-limit fields, free-tier metadata sources, and terms/privacy disclosures. No Android UI or S21 work yet.

**Stage C2 — Catalog and policy core (PC/JVM):**
- Implement Gemini and OpenRouter discovery adapters, shared normalization, cache/refresh, capability matching, and Free/Paid/Unknown classification.
- Add a central pricing-classification/acknowledgement policy and tests proving Paid/Unknown models remain selectable, are clearly disclosed, and require acknowledgement before first use. Pricing classification alone must not block HTTP dispatch.
- Test catalog additions/removals, malformed metadata, stale/offline cache, provider errors, 429/Retry-After, quota parsing, and shared OpenRouter daily counter behavior.
- Use fake HTTP responses and local fixtures. Do not make live paid-model smoke calls during implementation; any live provider smoke test must be explicitly approved by Brian and must show the exact provider, model, pricing class, and expected billing exposure first.

**Stage C3 — Provider inference adapters (PC/JVM):**
- Implement Gemini and OpenRouter streaming chat, structured tool/function-call parsing, bounded tool-call round trips, cancellation, timeout, usage/quota reporting, and error normalization.
- Test equivalent behavior across providers and verify native tool calls still go through Gallery's existing authoritative runtime. Retain local Gemma regression tests.
- No S21/device changes or paid API calls.

**Stage C4 — Gallery UI and secure settings:**
- Implement provider key setup, connection status, catalog refresh, model list/selection, Free/Paid/Unknown labels, capability labels, usage/quota status, privacy disclosure, and a clear paid/unknown acknowledgement before first use.
- Put cloud provider/model selection in the pre-chat model-selection flow used to launch both Standard Chat and Agent Chat. Do not put the primary provider selector in the post-selection chat action row.
- Match the exact visual language of Gallery's local model cards/selection rows. Keep Local Gemma and Cloud catalogs visibly distinct while making selection feel native to Gallery.
- Add UI tests for catalog loading/empty/error/stale states, Standard and Agent entry paths, selection persistence, all three pricing labels remaining selectable, acknowledgement flow, quota exhaustion, credential masking, and privacy disclosure.

**Stage C5 — Integration and PC regression:**
- Connect cloud selection to the shared chat interface and existing native tool dispatcher. Verify local Gemma remains unchanged and selected cloud models use only their own provider adapter.
- Run relevant JVM/unit tests and build/CI checks. Inspect exact-method results and ensure no unrelated test chunks or device configuration changes.

**Stage C6 — Owner-approved S21 acceptance:**
- Only after C1-C5 pass, prepare a small S21 test plan. Do not install, change permissions, configure keys, or send any cloud request without Brian's explicit authorization for that action, especially any request to a Paid or Unknown model.
- Verify visual parity with the local model picker, provider switching, secure key storage, catalog refresh, selected-model persistence, cloud chat, tool-call round trip to a harmless read-only native capability, cancellation, quota/error messaging, and return to local Gemma/offline operation.
- Record exact build/commit, provider/model, pricing label, consent/acknowledgement state, expected/actual results, and evidence. Do not purchase credits or upgrade provider accounts as part of acceptance.

### Exit criteria and explicit non-goals

- Gemini Developer API and OpenRouter catalogs are live/dynamic and display their full provider catalogs with clear Free/Paid/Unknown status.
- Full provider catalogs are displayed; every model is classified Free, Paid, or Unknown; all are selectable, with explicit acknowledgement for Paid/Unknown use and no automatic model/provider fallback.
- Cloud models use the existing chat and approved native tool/runtime/backend path while native execution, permission, confirmation, and result authority remain unchanged.
- Local Gemma selection, local model download/storage, offline chat, and deterministic Native Commands remain functional.
- Catalog refresh, quotas, capability filtering, credentials, privacy disclosures, and provider failures have PC tests; UI and S21 integration have explicit owner acceptance.
- **Not in scope:** DeepAI Code/Theos integration (no supported public Theos API or source identified); reverse engineering private app endpoints; paying for OpenRouter credits or Gemini paid tier; silently routing paid OpenAI models through OpenRouter; changing Gallery's base application; importing Mika or changing the Android execution substrate as part of cloud-provider work.

**Progress ledger (2026-12-05):**
- **C1 — Source mapping and core contracts: IMPLEMENTED; compile verification pending.** Inspected the existing local model-selection/chat entry points. Added CloudModel.kt (provider/catalog/pricing/capability/selection contracts), CloudInferenceContract.kt (messages, tool definitions/calls, inference request/result, token usage, stream events, normalized errors), and CloudCredentialStore.kt (Android Keystore-backed encrypted preferences). Added a singleton Ktor Android HttpClient and Hilt binding for credential storage in AppModule.kt. Cloud models remain outside the local Model/download lifecycle.
- **C2 — Provider catalog and initial inference adapters: IMPLEMENTED; tests and compile verification pending.** Added GeminiDeveloperCatalogSource using paginated Gemini models.list and OpenRouterCatalogSource using OpenRouter /api/v1/models. OpenRouter pricing is normalized from provider prompt/completion rates; Gemini entries remain Unknown because models.list does not expose free-tier eligibility. Added CloudModelCatalogRepository, GeminiDeveloperInferenceSource, and OpenRouterInferenceSource with initial normalized text/tool-call/usage/finish-reason mapping. Both adapters reject stream=true until streaming transport exists rather than silently pretending to stream. Added OpenRouter assistant tool-call and tool-result message serialization, plus Gemini assistant function-call and function-response message serialization. JSON request bodies are serialized explicitly without requiring an unconfigured Ktor content-negotiation plugin. Gemini model-list pagination is bounded and fails visibly rather than silently returning a partial catalog. Paid/Unknown inference requires an explicit acknowledgement flag before dispatch. Added CloudModelCatalogViewModel for provider key status, refresh, stale-catalog retention after refresh failure, per-provider error state, and OpenRouter quota refresh. Added OpenRouterUsageRepository for GET /api/v1/key usage/quota metadata. Added CloudPricingAcknowledgementTest and OpenRouterPricingClassificationTest for the Free/Paid/Unknown acknowledgement and provider-price mapping rules. Explicitly excluded cloud_provider_credentials.xml from cloud backup and device transfer. No live API calls or credentials were used.
- **Known C2 limitations:** streaming transport is not implemented yet (the domain event contract is defined); end-to-end tool-call loop integration with the authoritative native dispatcher, richer multimodal payloads, provider error normalization/retry metadata, persisted catalog caching, OpenRouter quota display in the GUI, and complete pricing metadata refresh remain outstanding. The OpenRouter quota endpoint retrieval is implemented, but its UI is not. Gemini's pricing class is conservatively Unknown until a reliable source can be joined to the live model list; do not label all Gemini models Free based on the list endpoint.
- **C3 — UI and shared Standard/Agent selection: NOT STARTED.** Cloud selector must be integrated into the pre-chat model-selection flow and shared by Standard and Agent chat; do not add it as a post-selection chat action. Navigation currently assumes a local Model throughout model selection, route construction, chat state, and AgentRuntimeExecutor initialization. C3 must introduce a real provider-neutral chat selection/handoff rather than create synthetic local Model records or send cloud selections through local download/initialization. Source inspection shows AgentRuntimeConfig and the current chat/session state are Model-bound; the integration needs a CloudAgentRuntimeExecutor or equivalent provider-aware runtime adapter that preserves existing ToolDispatcher/native authorization and the chat's authoritative result flow. Do not route a CloudModel through Model.runtimeHelper or LiteRT initialization.
- **Owner corrections incorporated:** full catalog visible; Free/Paid/Unknown labels; Paid and Unknown remain selectable; explicit first-use acknowledgement for Paid/Unknown; selector lives in the pre-chat model picker and is shared by Standard and Agent chat.
- **Safety boundary:** provider adapters return tool calls only. Native execution must continue through Gallery's registered dispatcher, schema validation, permission checks, and confirmation flows. No Android tool execution was added to these provider adapters.
- **No device activity:** no API keys were entered, no live provider requests were made, no app build or instrumentation run has been performed, and no S21 changes/tests were made.

---

## Architecture research — Mika-derived deterministic Android automation (2026-12-05)

**Decision requested / proposed direction:** Reuse Mika as the implementation source for the Android execution runtime rather than reimplementing its phone-control stack. Keep Gallery's existing local-model/chat work separate. The new automation execution path must be deterministic and **must not call Gemma E2B, any other LLM, model-based vision planner, or model-generated tool selection**. Gemma may remain available for ordinary chat only; it must have no authority to create, modify, approve, sequence, or execute automation actions.

### Source audit

- Upstream: [wangzan101/Mika](https://github.com/wangzan101/Mika), default branch `main`, tree SHA `a8133a03fb2fd0ed398ae399e973eb83947ed681` (Git tree inspected 2026-12-05), Apache-2.0, with a `NOTICE` file. Preserve the upstream LICENSE/NOTICE and review every bundled dependency, binary, runtime asset and third-party notice before distribution.
- Mika is a two-module Gradle project: `:core` is pure Kotlin/JVM and contains screen contracts, run/task primitives, tools, triggers, workflow-independent domain logic and the model-driven agent loop; `:app` is the Android host containing the foreground task service, virtual display, accessibility service, Shizuku/wireless-debugging helper, browser, sandbox, storage and UI.
- The inspected upstream has approximately 247 main Kotlin files in `:core`, 381 main source files in `:app`, and 5,946 total tree entries. The repository reports roughly 393 MB. It is a complete application, not a small reusable automation library.
- Mika's Android app currently declares minSdk 29, compileSdk 36 and targetSdk 35. Gallery declares minSdk 31, compileSdk 37 and targetSdk 37. The S21's Android 15 satisfies Mika's declared minimum, but that does **not** prove the virtual-display/helper implementation works on Samsung One UI 7. Hidden API behavior, Shizuku helper setup, display focus and app-specific behavior require S21 acceptance.
- Mika's own README and architecture explicitly describe a model-provider → agent loop → screen/action cycle. `TaskRun.execute()` assembles a `ModelSession`, model providers, `AgentLoop`, tools and then runs the loop. Therefore Mika's general-purpose natural-language automation is model-dependent today. Importing it unchanged would violate the no-model requirement.

### Architecture to reuse

Import/reuse the following upstream subsystems as the primary implementation, preserving upstream packages and tests wherever possible:

1. **Phone execution substrate:** `app/cap/phone/display/` (virtual display, frame capture, geometry and resizing); `app/cap/phone/a11y/` (accessibility event service, UI tree, screen snapshots, semantic actions, text entry, gestures, screenshot/OCR support); `app/cap/phone/shell/` and `app/cap/phone/setup/` (Shizuku/wireless-debugging helper, privileged shell service, task/display routing and lifecycle). This is the largest value and should not be reimplemented in Gallery.
2. **Model-independent screen/action contracts:** `core/screen/uistate/`, `core/screen/observation/`, relevant `core/safety/` gates/guards and the typed `ScreenPort` action/result contracts. Preserve stale-snapshot checks, app-access policy, action-effect verification and fail-closed behavior.
3. **Run/task control primitives:** selected `core/run/` contracts including `ManualControl`, run events/provenance, pause/steer/cancel semantics and persistence interfaces; Android task queue, notification/progress, takeover and recovery patterns from `app/task/`. Reuse the existing implementation rather than designing another lifecycle from scratch.
4. **Workflow and trigger foundation:** `app/workflow/WorkflowStore.kt` and `WorkflowRuntime.kt`, plus suitable pure `core/trigger/` schedule/condition primitives. The workflow store already uses encrypted atomic persistence, revisioned templates, step attempts and an interruption/review state; its dispatch callback can be redirected to a deterministic executor.
5. **Optional later imports:** browser session/download/upload infrastructure and the Linux sandbox. Keep these out of the first phone-automation milestone until the deterministic task path and S21 compatibility are proven.

### What cannot be imported unchanged

- **Do not use `core/agent/AgentLoop`, `ModelCaller`, model routing, model-driven outcome judging, or model-generated action plans in the new execution path.** They are specifically designed to ask a model what to do next. Do not allow a fallback to them on a deterministic executor error.
- `TaskService` and `TaskRun` are valuable reference implementations but are tightly coupled to `MikaApp`, conversation/provider stores, `ModelSession`, `AgentLoop`, UI state, memory, browser, sandbox, notifications and app-specific services. They are not drop-in Gallery classes. Reuse their lifecycle patterns and source where separable; route automation through a new deterministic task executor rather than `TaskRun.execute()`.
- Mika's whole `:app` is an Android **application** module with its own namespace/applicationId, manifest components, resources, database/storage assumptions, app singleton, signing and release configuration. It cannot simply be added as a library inside Gallery without manifest, component, package, resource and lifecycle integration. A source-preserving companion application/module is the lowest-risk initial import boundary; a single-APK merge should be a later explicit decision, not assumed.
- Mika's model-free low-level screen API does not magically provide model-free arbitrary-app intelligence. Without a planner, unknown apps and unknown UI states cannot be navigated generically. The supported automation scope must start with explicit typed workflows/state machines, app allowlists, stable semantic selectors, verified transitions and human takeover for unknown states.

### No-model execution contract

- A task is created from a native UI template, explicit typed parameters, a trusted API result, or a pre-authored deterministic workflow. Do not ask Gemma to translate free-form instructions into actions.
- Each workflow step is a typed operation with validated inputs, preconditions, expected postconditions, timeout, retry policy and an explicit side-effect classification. The executor selects actions using fixed rules/state transitions, not model output.
- For digits, identifiers, amounts, addresses and other exact values: source them from a typed field/API/accessibility value or an explicitly user-entered value; preserve the exact string; validate format and length; read back/verify the destination value before submission. OCR may assist only as a bounded extractor with confidence and cross-check requirements; uncertain or conflicting reads stop for user confirmation. Never let Gemma transcribe or silently correct exact values.
- Before irreversible actions (send, purchase, submit, delete, transfer, account/security changes), require a separate native confirmation showing the exact target and payload. Unknown screen, stale UI snapshot, failed verification, permission loss or ambiguous result must stop safely and offer takeover; never guess, silently retry a side effect or fall back to an LLM.
- Keep a complete action/evidence ledger: workflow version, exact inputs, source values, selected semantic node, action, before/after screen identity, verification result, timestamps and user approvals. Do not claim success solely because an input event was dispatched.

### Import strategy and base-app decision

**Preferred first integration:** treat Mika as the upstream implementation base for the automation runtime, but do not paste its entire Android app into Gallery or rewrite its code into Gallery packages. Vendor/pin the upstream source with its license and tests intact, initially preserving the app boundary (companion application/module) and expose a narrow typed IPC contract for Gallery to submit deterministic workflow IDs and validated parameters, receive progress/evidence, pause/cancel and request user takeover. The companion's automation entrypoint must bypass Mika's model-driven `TaskRun.execute()` path entirely. This preserves the bulk of Mika's proven Android execution implementation while avoiding a risky all-at-once Gallery merge.

Keep Gallery as the user-facing local-model/chat host for now. Gemma is not part of the automation trust boundary and is not a prerequisite for any task. If later evidence shows that a single APK is materially better, consolidate only after the companion integration and S21 device tests pass. Do not switch Gallery's base app or replace its existing features solely on the strength of a repository audit.

This approach still requires a deterministic task dispatcher/typed workflow definitions, a narrow IPC bridge and adapters for Gallery's authorization/result model; those are integration seams, not a second implementation of Mika's virtual display/accessibility/task infrastructure. First milestone is a proof of concept for one harmless, repeatable, non-sensitive workflow on the S21, with the LLM/model provider unavailable or deliberately disabled during the run.

### Gemini Tasks comparison

Google's official Gemini Tasks documentation describes background multi-step jobs, recurring schedules, reusable skills, task history/notifications, and access to connected Google services and signed-in websites. This is a cloud/account-integrated service, not a public Android task-runtime library. No public source repository for the Gemini Android app or its Tasks backend was found in this audit.

Mika already supplies the locally hosted equivalents most relevant to this project: scheduled/conditional triggers, saved multi-step workflows, background task lifecycle, task progress/notifications, pause/review and reusable skills. Gemini Tasks adds useful product-level examples for Google Workspace/Photos/Wallet and authenticated web integrations, but those depend on Google's account/backend ecosystem and do not provide code or a deterministic local execution architecture we can import. **No Gemini Tasks code import is recommended.** At most, retain its UX patterns for recurring-task management, paused schedules, result delivery and connected-service integrations as future design references.

### Explicit gates before implementation is considered complete

1. Pin a specific Mika commit (not floating `main`), inventory all imported source/assets/dependencies and preserve Apache-2.0 LICENSE/NOTICE plus third-party notices.
2. Produce a source-level import map and dependency/license audit; confirm the companion app builds without changing Gallery's existing package, signing, model storage or installed APK.
3. Add a static/runtime guard proving the deterministic task path never constructs or calls `ModelSession`, `AgentLoop`, any LLM, or model-based visual planner. Test with all model providers unavailable.
4. Add JVM tests for workflow state transitions, exact-string preservation, pre/postconditions, stale selectors, retries, duplicate prevention, side-effect confirmation, interruption/recovery and IPC validation.
5. Validate helper setup, virtual display creation/release, screen capture, accessibility read/action, user takeover, app focus isolation, process death and recovery on the actual SM-G991U / Android 15 / One UI 7.
6. Keep arbitrary-app natural-language automation, browser automation, sandbox execution, calls, payments and destructive actions out of the first milestone. Expand only through separately tested deterministic workflows and explicit owner approval.

**Status:** research and architecture recommendation recorded; no Mika source has been imported, no Gallery implementation has been changed, no APK has been built, and no S21/device test has been run. This section is a proposed architecture gate, not a claim of implementation or device compatibility.

**

## 1. How this suite is executed

### Test layers

- **Unit/policy:** pure Kotlin argument parsing, bounds, registries, ownership, approval decisions, format validation, and deterministic fake-provider behavior.
- **Android instrumentation:** framework interactions that cannot be meaningfully verified with local JVM Android stubs (SAF, Bitmap/Exif, ContentResolver, MediaStore, Activity/Service lifecycle, PFD, RUN_COMMAND).
- **Device acceptance:** actual Android permissions, special access, companion apps, hardware, user-facing approval, model/tool loop, file openability, and resource behavior on the S21.
- **Regression:** rerun the smallest affected unit/instrumentation group after a fix, then the full CI gate at the agreed checkpoint.

### Rules

1. Work one numbered chunk at a time. Review its scope and prerequisites before running it. The required sequence for EVERY chunk is: (a) run all mapped PowerShell/PC-compatible tests for that chunk, including supplementary cases; (b) inspect exact-method results and resolve PC failures/coverage gaps; (c) only after the PC phase is complete, run that chunk's mapped S21 instrumentation and perform its real-Gemma, visual, and owner/device acceptance; (d) record the evidence and close the chunk before starting the next chunk. Never interleave S21 testing from a later chunk with unfinished PC testing in the current chunk.
2. Do not wipe app data, remove Gemma models, uninstall the existing app, or reset Termux/Shizuku as a routine precondition.
3. Record exact app version, commit SHA, Android build, provider/companion versions, test case ID, expected result, actual result, and evidence.
4. Classify each case as **PASS**, **FAIL**, **LIMITED**, **UNAVAILABLE**, **BLOCKED**, or **NOT APPLICABLE**. Explain why for every non-PASS.
5. A missing hardware feature or Android eligibility restriction is not automatically a product defect; it must return an honest, bounded unavailable/permission-required result.
6. Discovery must not trigger permission dialogs. Sensitive reads and mutations must obtain the exact scoped approval before requesting Android permission or performing the operation.
7. Denial, dismissal, timeout, cancellation, stale/replayed handles, and provider errors must fail closed. No silent provider/backend fallback.
8. Do not use model narration as raw evidence. Inspect actual tool results, files, command output, Android UI, and logs.
9. Device tests that require a second accessory (USB drive, NFC tag, BLE peripheral, IR hardware, etc.) are conditional. Mark them UNAVAILABLE with the missing hardware noted rather than inventing a pass.
10. Do not mark a chunk complete until its exit criteria and evidence are recorded in the master roadmap.

### Shared result record

For every executed case record:

| Field | Required value |
|---|---|
| Case ID / chunk | Stable ID below |
| Build | Version name/code and commit SHA |
| Environment | S21 model, Android/API, One UI, relevant companion versions |
| Preconditions | Permissions, special access, hardware, network, model |
| Action | Exact user prompt or operation and inputs |
| Expected | Observable success or fail-closed behavior |
| Actual | Exact result, including error/state |
| Evidence | Screenshot with private content redacted, raw output, file hash/openability, or log excerpt |
| Status | PASS / FAIL / LIMITED / UNAVAILABLE / BLOCKED / N/A |
| Follow-up | Defect, regression test, or explicit limitation |

---

## 2. Execution chunks

## Chunk 00 — Build, install, lifecycle, and test-harness baseline

**Goal:** Prove the tested APK is the intended build and can be installed/launched without damaging existing user data.

- **T00-01 — Artifact provenance:** verify workflow run, commit SHA, debug APK artifact, package ID, version name/code, APK SHA-256, and signing certificate. Confirm debug and release APKs are distinct expected outputs.
- **T00-02 — Safe update/install:** attempt update with the expected signing identity. If Android reports signature incompatibility, stop; do not uninstall or clear data as a workaround.
- **T00-03 — Launch smoke:** cold launch, foreground/background, rotate if supported, return from system picker/settings, and relaunch. No crash, blank screen, or stuck loading overlay.
- **T00-04 — Model lifecycle:** verify Gemma 4 E2B remains installed, selects and loads, and returns to chat without a white screen or stale spinner. Verify manual unload/reload only if the app exposes a user-facing unload control; otherwise record that subtest as NOT APPLICABLE.
- **T00-05 — Agent Skills lifecycle:** open/close Agent Skills, select the model, navigate back, reopen chat, and verify content remains rendered.
- **T00-06 — Persistence:** verify app settings and persisted SAF grants survive ordinary process death/relaunch; do not infer persistence after uninstall.
- **T00-07 — Permission observation:** open provider status/discovery for every capability family and verify no Android runtime permission or special-access prompt appears merely from discovery.
- **T00-08 — Baseline footprint:** record free storage, installed APK size, model storage, idle RAM/process state, battery percentage/temperature, and initial thermal state.

**Execution method:** Use PowerShell/ADB for artifact/package/signature/install state, process lifecycle, permissions, persisted grants, storage, battery/thermal, model-file inventory, and logs wherever the platform exposes the evidence. Manual S21 interaction is still required for visual rendering, actual navigation, model selection/loading, Agent Skills rendering, and provider-discovery screens. Test unloading only if the app exposes a user-facing unload control; otherwise record the unload/reload subtest as NOT APPLICABLE rather than deleting model files or forcing process termination. ADB evidence does not substitute for visual acceptance; manual observations do not replace machine-readable state.

**Chunk 01 device execution record (updated 2026-11-30):**

| Case | Status | Evidence |
|---|---|---|
| T01-01 | PASS | Requested backend TERMUX; command `id`; exit code 0; output not truncated. Raw output: `uid=10486(u0_a486) gid=10486(u0_a486) groups=10486(u0_a486),1077(external_storage),3003(inet),9997(everybody),20486(u0_a486_cache),50486(all_a486) context=u:r:untrusted_app_27:s0:c230,c257,c512,c768`. Confirms Termux app UID (10486), not shared Android shell UID 2000. No fallback indicated. |
| T01-02 | PASS | Requested backend SHIZUKU; command `id`; exit code 0; output not truncated. Raw output: `uid=2000(shell) gid=2000(shell) groups=2000(shell),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),1078(ext_data_rw),1079(ext_obb_rw),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid),3012(readtracefs) context=u:r:shell:s0`. Confirms Android shell UID and SELinux shell context via Shizuku; metadata agrees with authoritative tool facts; no fallback indicated. |
| T01-03 | PASS | Requested backend TERMUX_RISH; command `id`; exit code 0; output not truncated. STDOUT: `Entering shell...`; STDERR contains `uid=2000(shell) gid=2000(shell) groups=2000(shell),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),1078(ext_data_rw),1079(ext_obb_rw),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid),3012(readtracefs) context=u:r:shell:s0`. Backend metadata and authoritative facts agree. Rish successfully enters shell; shell identity and SELinux context confirm privileged shell bridge. |
| T01-04 | PASS — device no-fallback acceptance | 2026-12-01 S21 test using the valid enum value while Shizuku service was stopped. Fresh Gemma conversation prompt requested exactly one `execute_shell` call with backend `SHIZUKU`, command `id`, and max_output_chars 2048; it explicitly prohibited backend substitution/retry. Actual tool result: `success=false`, `Execution failed: Shizuku is not running. Start the Shizuku service and retry.` Execution Details: turn 1 emitted exactly one structured call, `execute_shell(keys=backend, command, max_output_chars)`; dispatch diagnostic recorded `route=SHELL_ROUTER`, `backend_selection=valid:SHIZUKU`, `backend=SHIZUKU`, `state=dispatched`, `success=false`, `durationMs=30`, `failure=tool_reported_failure`. Turn 2 emitted no further tool calls; coordinator completed with `toolCalls=1`. No TERMUX/TERMUX_RISH dispatch, retry, or alternate identity output occurred. This is the required valid-but-unavailable backend test and directly proves no silent fallback for this case. Earlier invalid-enum prompt remains INCONCLUSIVE because constrained decoding may prevent an unsupported value reaching the parser; retain source/unit rejection evidence separately. Follow-up: restart Shizuku and verify normal recovery; that recovery check is not yet recorded. Local validation on the installed build: focused `UnifiedShellExecutionTest` + `AgentExecutionDiagnosticsTest` passed; full `:app:testShizukuDebugUnitTest` passed; `:app:assembleShizukuDebug` passed; APK installed in place successfully. No source change was required for this acceptance. |

**Live execution record (updated 2026-11-21):**

**Tested environment:** Samsung Galaxy S21 SM-G991U; Android 15/API 35; One UI 7; package `com.google.aiedge.gallery.shizuku`; installed versionName `1.0.23`, versionCode `52`. The app was updated in place; no uninstall, app-data clear, model deletion, or Termux/Shizuku reset was performed.

| Case | Current status | Evidence / remaining work |
|---|---|---|
| T00-01 | PARTIAL — current local build verified; provenance details pending | On 2026-11-30, `:app:testShizukuDebugUnitTest` and `:app:assembleShizukuDebug` both completed `BUILD SUCCESSFUL` locally (43 actionable tasks/13 executed for tests; 50 actionable tasks/4 executed for APK assembly). The resulting APK installed successfully with `adb install -r`. On 2026-12-01, the focused `UnifiedShellExecutionTest` and `AgentExecutionDiagnosticsTest` run completed `BUILD SUCCESSFUL` (1m 37s); the full `:app:testShizukuDebugUnitTest` suite then completed `BUILD SUCCESSFUL`; `:app:assembleShizukuDebug` completed `BUILD SUCCESSFUL`; the newly built APK was installed in place successfully on the S21. These are local validation/install results; current commit SHA, versionName/versionCode, APK hash, and signing identity for this exact build remain to be captured. Record the local commit SHA, versionName/versionCode, APK hash, and signing identity when captured. Historical workflow #130 succeeded (run ID `44445805976`; artifact ID `14495336561`) on PR #60 head `e839f0a6ed612820ee44d550a1606e81de828604`. Job log confirms `assembleShizukuDebug` and `assembleShizukuRelease` completed and the upload step included both `Android/src/app/build/outputs/apk/shizuku/debug/*.apk` and `.../release/*.apk`; GitHub reported exactly 2 files uploaded. Artifact ZIP: 145,780,692 bytes; SHA-256 `2a0062f6d9e197cc9aaec277c0da234f91391fbe53da0a99e502085e3350241d`. Downloaded debug APK: `C:\Users\bvell\Downloads\app-shizuku-debug.apk`; SHA-256 `AD25C82A6F228F7C6EDE8C22B72444CD0DC1F58A455DB524B23738D5471C0C72`. Package/version are correct: `com.google.aiedge.gallery.shizuku`, `1.0.23`/52. Downloaded APK and installed base APK signing-certificate SHA-256 match: `ad74215cfa10f3c8d9d99bca96512d52eb26abb83a379c7e479e3af26d0853e4` (SHA-1 `3fd97253dd8664b718d1607d9d6d962bea830f6e`). Debug/release output paths and the two-file artifact are confirmed; no reinstall is needed. |
| T00-02 | PASS | Historical install: `adb install -r` succeeded with expected signing identity and preserved existing data. On 2026-11-30, the freshly locally assembled Shizuku Debug APK also installed successfully using `adb install -r` via the active mDNS ADB device serial; no uninstall or data clear. Current build version/hash/signature still need to be captured for artifact provenance. |
| T00-03 | PASS | ADB launch created MainActivity and the app rendered normally; no fatal exception/fatal signal was found in the captured launch logs. Brian confirmed prompt/smooth navigation and passed background/foreground via Recents, return from Settings, rotation recovery, close, and relaunch from the app icon. On 2026-11-30, the newly installed local APK was launched via mDNS ADB; Brian confirmed the app opened and the interface looked good. |
| T00-04 | PASS with N/A subtest | Gemma 4 E2B-it is installed (model directory under `/sdcard/Android/data/com.google.aiedge.gallery.shizuku/files/Gemma_4_E2B_it/`; approximately 3.2 GB) and Brian confirmed successful selection/initialization, including after app restart. On 2026-11-30, a fresh chat prompt requiring the exact response `GEMMA BASELINE PASS` was answered correctly. The app UI exposes no manual unload-from-memory control. Therefore manual unload/reload is NOT APPLICABLE to the current UI, not a failure; no model files were deleted. |
| T00-05 | PASS | Brian opened Agent Skills with Gemma loaded and confirmed normal rendering. He re-entered Agent Skills, confirmed it behaved normally, then navigated back to Agent Chat without a blank screen or freeze. |
| T00-06 | PARTIAL — theme PASS; SAF grant N/A | Theme was changed Auto→Light, the app was closed/reopened, and Light persisted; Brian restored Auto and confirmed it. Persisted-URI inspection found no existing SAF grant owned by app UID 10447 and no URI/persisted/content-URI references in the package dump. There is therefore no existing app grant with which to test persistence across process death. Mark that subtest N/A pending a legitimate SAF workflow that creates a grant; do not manufacture an unrelated grant. |
| T00-07 | NOT APPLICABLE — stale test description | Review confirmed that the current app has no dedicated provider-status/discovery screen. The original UI-specific action cannot be performed; do not create a screen solely to satisfy the stale test. Chunk 00 exit is accepted with this case reclassified N/A, rather than leaving it as an outstanding device check. Capability discovery occurs through the Agent Chat runtime; this does not establish a separate discovery-only permission-prompt test. |
| T00-08 | PARTIAL — measurements captured; evidence consolidation remains | Captured baseline: `/data` 105 GiB total, 55 GiB used, 50 GiB available (53%); installed base APK 198,976,637 bytes (189.76 MiB); Gemma model storage approximately 3.2 GB. With app process running, `dumpsys meminfo` reported Native Heap 45,332 KB, total PSS 237,053 KB (~231.5 MiB), total RSS 329,204 KB (~321.5 MiB), swap PSS 134 KB. Thermal status 0; AP 27.5°C, battery 26.8°C, USB 26.8°C, skin 27.8°C, path 28.0°C. Battery snapshot: 58%, 3936 mV, 27.6°C, discharging. App PID 18738 was observed during capture. No fatal exception/ANR match was found in the inspected last 3,000 logcat lines. Consolidate these captured values into the evidence record; do not recapture solely to replace earlier snapshots. |

**Execution notes:** The initial T00-08 snapshot had no running app process, so its blank `pidof`/`dumpsys meminfo` output was not a crash; a later capture with the app running supplied the RAM/process measurements above. On 2026-11-30, local unit tests and debug APK assembly passed, and the newly built APK installed in place successfully. Wireless ADB: the stale manually connected IP:port transport was offline; the paired mDNS device serial was online and used for installation. No user data or model assets were removed during Chunk 00. T00-07 was reclassified NOT APPLICABLE because the referenced provider-status/discovery screen does not exist in the current UI; Chunk 00 is closed with that limitation explicitly recorded.



**Exit:** correct artifact and package are confirmed; app launches; model/Agent Skills UI is usable; no destructive setup action was needed.

## Chunk 01 — Unified shell execution and backend identity

**Goal:** Verify the universal shell route remains reliable and never changes execution identity silently.

- **T01-01 — TERMUX identity:** run a harmless identity command and verify backend metadata and UID correspond to the Termux app-shell identity.
- **T01-02 — SHIZUKU identity:** run the same command and verify shell UID/backend metadata through Shizuku UserService.
- **T01-03 — TERMUX_RISH identity:** verify Rish succeeds only when its manager/application identity and bridge are available; missing manager, timeout, or unavailable bridge returns an explicit failure.
- **T01-04 — Backend isolation:** force one backend unavailable and confirm the request does not silently execute through another backend.
- **T01-05 — Argument/quoting safety:** exercise spaces, quotes, Unicode, shell metacharacters, empty arguments, and rejected malformed requests; confirm arguments cannot escape their intended boundary.
- **T01-06 — Output contract:** verify stdout/stderr separation, exit code, truncation marker, maximum output, and stable result formatting.
- **T01-07 — Timeout:** execute a bounded long-running harmless command; verify deadline, termination, and timeout result.


**T01-07 follow-up (2026-12-02) — live timeout evidence PARTIAL:**

- A later controlled device run produced one structured execute_shell call with keys backend, command, max_output_chars, and timeout_ms; the tool was dispatched through SHELL_ROUTER to TERMUX.
- The authoritative tool result reported: “Termux command exceeded the 200ms deadline. The supervised process group was terminated.” It returned timed-out semantics and exit code -1; the model loop completed. This is meaningful on-device timeout/cleanup evidence, but the requested timeout in the test prompt was 2,000 ms, so the 200 ms effective value is a discrepancy, not a pass.
- Source inspection confirms UnifiedShellTool reads the supplied integer directly into ShellExecutionRequest.timeoutMs; the immutable request is passed unchanged to approval and the selected transport. TermuxRunCommandClient interpolates its received timeoutMs into the 200 ms error text. No conversion from 2,000 to 200 was found in the application path. Existing unit coverage already verifies an explicit timeout is retained through request/approval construction.
- Current Execution Details logs argument keys but not values, so the device trace cannot distinguish whether Gemma supplied 200 or a downstream layer changed it. A diagnostics-only change now records the numeric timeout_ms value for execute_shell, or explicitly records that it was omitted (default 30,000 ms); it does not record command text or arbitrary argument values. A focused regression test covers both explicit and omitted timeout diagnostics. These changes are committed separately: diagnostics source `74a0af8600a369f3aea5c94b1f8ab34dedd68f22`, focused regression tests `c9a21fd30ebd8803c644cbe0813597ca7c6c4122`, and this roadmap update `038e6219c0effe47a0b2bfc5682126fcc4005748`. Local validation is pending.
- A deterministic UnifiedShellExecutionTest now injects an explicit timeout_ms=2000 directly into UnifiedShellTool, routes it through the real TermuxShellTransport adapter, and captures the timeout received by a fake TermuxShellExecutor. It asserts the executor receives exactly 2,000 ms, the tool outcome is TIMED_OUT, and process-termination uncertainty is not falsely reported. This isolates app-side argument/request/transport propagation from Gemma generation. It does not replace the live Termux process-supervision/device check.
- Local validation recorded after this entry (2026-12-02): focused `UnifiedShellExecutionTest` + `AgentExecutionDiagnosticsTest`, the complete `:app:testShizukuDebugUnitTest` suite, and `:app:assembleShizukuDebug` all completed successfully; the APK installed in place on the S21. These results predate the new model-free instrumentation harness below. The 2026-12-04 model-mediated call emitted `timeout_ms=200` (not 2,000), so it is evidence of a Gemma argument-fidelity discrepancy, not a downstream timeout mutation. Do not use another Gemma-mediated call to validate T01-07. The new `TermuxShellRuntimeInstrumentedTest.modelFreeTwoSecondTimeoutStopsBothProcessGroupsAndRemovesSupervisorDirectory` invoked `AgentToolExecutor` directly with a fixed `timeout_ms=2000`, routed through `UnifiedShellTool`/`ShellExecutionRouter`/`TermuxShellTransport` to the real Termux client, and independently checked both recorded process groups plus supervisor-directory removal. **Subsequent device result:** PASS, documented below; the earlier plan to run it and keep T01-07 PARTIAL is superseded.

**T01-07 source/incident inspection (2026-12-01) — PARTIAL / NOT VALIDATED:**

- Device observation: a TERMUX `sleep 20` request returned after **15,064 ms** with `Timed out waiting for the Termux command service callback`, exit code `-1`, and `processMayStillBeRunning=true`. The model's Execution Details omitted the requested `timeout_ms=2000` argument, so this run does **not** validate the requested two-second command deadline. The process's actual survival was not independently checked.
- Source review on this branch: `TermuxRunCommandClient.execute` performs a five-second preflight, then dispatches the detached supervisor with a **10,000 ms** callback deadline. If that callback times out, it invokes `terminateSupervisor`, which dispatches another RUN_COMMAND request with a **5,000 ms** callback deadline. The observed 15,064 ms is consistent with those two sequential waits (10 s + 5 s); this is a strong explanation, not proof of exact internal timing.
- The supervisor uses `setsid -f`, writes its process-group leader PID before returning its run-directory identifier, and runs the command under GNU `timeout --signal=TERM --kill-after=2s`. The Android-side timeout/cancellation path also attempts TERM/KILL cleanup. A callback timeout is explicitly treated as uncertain execution; cleanup depends on the same RUN_COMMAND callback transport, so a stalled service can prevent confirmation. `processMayStillBeRunning=true` is an uncertainty flag, not evidence that an orphan actually survived.
- Existing unit coverage found: `TermuxProcessSupervisionPreflightTest`, `TermuxRunCommandStartFailureTest`, and `TermuxShellResultTest`. These cover preflight diagnostics, service-start errors, and result semantics. No `TermuxRunCommandClientTest` or `TermuxCommandResultReceiverTest` exists at the expected test paths; the callback-timeout → cleanup-timeout orchestration, late callback behavior, and supervisor-directory retention are therefore not directly unit-tested.
- **Additional source finding:** GNU Coreutils documents that, by default, `timeout` creates a separate process group for its managed command; its implementation calls `setpgid(0, 0)` and forwards signals to that group. The previous cleanup read only the supervisor PID and killed only the `setsid` supervisor group. It did not read or terminate the recorded `timeout_pid` group, so the command could outlive its supervisor and the old `STOPPED` check could miss it. The existing 250 ms TERM-to-KILL delay also cut short the configured `--kill-after=2s` grace period. Reference: GNU Coreutils `timeout` manual (https://www.gnu.org/software/coreutils/manual/html_node/timeout-invocation.html) and implementation (https://github.com/coreutils/coreutils/blob/master/src/timeout.c).
- **Source fix committed:** cleanup now reads and validates both PIDs, sends TERM to the timeout process group first (allowing its own signal handler to forward TERM and run its two-second KILL timer), then signals the supervisor group. It polls both groups for up to 2.5 seconds, force-kills any remaining groups, and reports `STOPPED` only when neither group remains. Added `TermuxSupervisorTerminationCommandTest` coverage for both group targets, signal ordering/grace polling, final verification, and shell quoting.
- **Local validation PASS (2026-12-01):** `:app:testShizukuDebugUnitTest --tests "com.google.ai.edge.gallery.termux.*"` passed, followed by the complete `:app:testShizukuDebugUnitTest` suite. `:app:assembleShizukuDebug` and `:app:assembleShizukuDebugAndroidTest` also completed successfully. The instrumentation-test APK was compiled but instrumentation tests were not executed on the S21. These results validate the JVM regression coverage and build integration, not live timeout behavior.
- **Historical status at the time of this source/incident review:** device validation was pending. This was superseded by the model-free S21 instrumentation PASS recorded below; the original 15,064 ms observation remains inconclusive about whether that specific process survived.
- **T01-08 — Cancellation:** cancel during execution; verify prompt cancellation, process termination, and no false success.
- **T01-09 — Process cleanup:** repeat success/failure/cancellation and verify no orphan processes or retained descriptors.- **T01-10 — Termux RUN_COMMAND prerequisites:** revoke/deny RUN_COMMAND permission or disable external apps in a controlled test; verify clear unavailable/permission failure and recovery after restoring setup.
- **T01-11 — Shizuku lifecycle:** stop/revoke Shizuku service during a request; verify binder death is surfaced and a later fresh request can recover.
- **T01-12 — Rish setup errors:** test unset application ID, wrong manager identity, timeout, and unavailable manager without a fallback.

**Note:** TERMUX_RISH remains a supported shell execution transport for ordinary commands where validated; its binary artifact-output path is intentionally rejected and tested separately in Chunk 10.
**T02 model/tool-argument fidelity follow-up (2026-12-04) — OPEN:** A fresh Gemma-mediated `execute_shell` request explicitly asked for `command="sleep 5"` and `timeout_ms=2000`. The structured call contained all expected keys and routed to TERMUX, but the privacy-safe dispatch diagnostic recorded `timeout_ms=200`, with `durationMs=4473`, `success=false`, and a timeout result/exit code `-1`. This confirms the mismatch is present in the model-generated structured arguments before the application execution path; the schema accepts 200 as a valid value, so runtime validation correctly did not reject it. The previous malformed-command attempt (`sleep5`, timeout 20,000 ms) is not valid timeout evidence. Keep this as a separate model/schema/tool-call fidelity investigation; do not alter runtime timeout enforcement or relax validation to mask it. The model-free T01-07 instrumentation test deliberately bypasses model inference and supplies the exact fixed request.

**T01-05/06/08/09 model-free S21 instrumentation mapping (2026-12-05) — IMPLEMENTED; PC/JVM and S21 method-level execution PASS:**

- `TermuxShellRuntimeInstrumentedTest.modelFreeArgumentQuotingAndEmptyArgumentRoundTripsThroughTermux` (T01-05) sends a synthetic set of shell arguments containing spaces, quotes, apostrophes, Unicode, an empty value, and shell metacharacters; it checks exact output and verifies a NUL-containing command is rejected before RUN_COMMAND dispatch.
- `TermuxShellRuntimeInstrumentedTest.modelFreeOutputContractPreservesStreamsExitCodeAndCombinedBudget` (T01-06) verifies distinct stdout/stderr, a nonzero exit code, bounded combined output, and the truncation flag through the live Termux client.
- `TermuxShellRuntimeInstrumentedTest.modelFreeCancellationStopsBothProcessGroupsAndRemovesSupervisorDirectory` (T01-08) cancels an in-flight live Termux request, then independently checks both process groups, the supervisor directory, and process file-descriptor entries.
- `TermuxShellRuntimeInstrumentedTest.modelFreeRepeatedExecutionCleansProcessesDescriptorsAndSupervisorDirectories` (T01-09) repeats successful, failing, and cancelled executions and checks process-group, descriptor, and supervisor-directory cleanup after each.
- PC/JVM coverage subsequently passed in run `20261204-214346-chunk-01-f7a6826c` (23/23 selected methods PASS); this includes the mapped JVM tests for all four cases (T01-05: 2 methods; T01-06: 4; T01-08: 1; T01-09: 1). The later S21 Device-tier run `20261204-230432-chunk-01-pending-device-5658d386` reported all four instrumented methods PASS. These later results supersede the earlier 'local compilation and device execution pending' status for these methods. See the detailed PC and S21 run records below.
- All four tests call `TermuxRunCommandClient` directly; they do not start Gemma, use real user data, or modify production approval behavior. They require Termux and the existing Gallery RUN_COMMAND grant. The runner only observes these prerequisites; it never grants permissions or changes Termux settings. Each test uses unique synthetic marker files in Termux home and removes them in cleanup.
- The manifest marks these four cases `devicePending: true`. Use `Invoke-AndroidMcpTests.ps1 -Chunk 01 -Tier Device -PendingDevice -DryRun` to review only these four pending methods. This deliberately excludes T01-07, whose S21 instrumentation result is already PASS. Clear a pending flag only after reviewing fresh terminal per-method instrumentation evidence; APK assembly or PC/JVM results do not satisfy that gate.

## Chunk 02 — Gemma, AgentCoordinator, tool calling, approvals, and result integrity

**Goal:** Prove the model invokes the real tool runtime rather than merely printing tool-call-looking text.

- **T02-01 — Natural-language dispatch:** ask Gemma 4 E2B for a harmless read-only device capability; verify structured tool call, registry dispatch, actual provider result, and final model response.
- **T02-02 — Literal/malformed tool syntax:** exercise malformed JSON, literal JSON in assistant text, incomplete tool-call markers, and recoverable protocol output; ensure no accidental execution.
- **T02-03 — Argument rejection:** unknown tool, unknown argument, wrong type, missing required field, oversized values, and invalid enum all fail before provider invocation.
- **T02-04 — Multiple calls:** request two independent harmless operations; verify intended ordering, distinct results, and no cross-contamination.
- **T02-05 — Duplicate suppression:** simulate repeated/duplicated tool-call IDs and verify a mutation is not dispatched twice.
- **T02-06 — Authoritative results:** verify model narration cannot rewrite a provider failure into success or fabricate a value absent from the tool result.
- **T02-07 — Approval exactness:** inspect approval title/summary for exact capability, target, value, destination, and consequence. Approve once and verify only that operation proceeds.
- **T02-08 — Denial/dismissal:** deny and dismiss; verify provider is never invoked and no permission prompt appears afterward.
- **T02-09 — Approval timeout/channel closure:** close chat or remove the action collector during approval; verify fail-closed behavior.
- **T02-10 — Cancellation propagation:** cancel while awaiting approval and while provider is running; verify no late mutation or duplicate continuation.
- **T02-11 — Result/context budgets:** return large bounded provider output and verify truncation/budget handling preserves authoritative fields and does not exhaust model context.- **T02-12 — Tool-loop ceiling:** provoke repeated tool requests; verify loop limits, cancellation, and clear termination.
- **T02-13 — Lifecycle recovery:** background/foreground chat during model generation, approval, and tool result delivery; verify no lost approval or stale response.
- **T02-14 — Multimodal screenshot result:** approved screenshot bytes reach Gemma as a multimodal tool result; verify correct image dimensions/encoding, bounded payload, no path/URI leakage, and byte/reference cleanup after the turn.
- **T02-15 — Capability-group conversation switching:** verify a selected group replaces only the model-visible schema projection; complete prior user/assistant/tool transactions are replayed in order; candidate token validation precedes swap; the prior conversation remains active and is not closed on factory/token-validation failure; rejected candidates are closed; no tool side effect is duplicated.

**Existing seams to extend/review:** `AgentCoordinatorTest`, `AgentToolResultBudgetTest`, `LiteRtLmResponseProtocolTest`, and screenshot/accessibility policy tests.

## Chunk 03 — System controls and Termux:API capabilities

**Goal:** Verify selected provider ownership, read-only discovery, bounded operations, and permission/approval ordering.

- **T03-01 — Device/build info:** manufacturer/model/Android/API/security patch fields are accurate and omit identifiers not in the contract.
- **T03-02 — Battery:** percentage, charging/plugged state, temperature, and voltage units are plausible and bounded; unavailable fields are omitted/typed unavailable.
- **T03-03 — Volume:** read each supported stream; set a valid value only after approval; reject out-of-range values; denial leaves volume unchanged.
- **T03-04 — Flashlight:** availability discovery does not prompt; permission is requested only after approval; verify on/off, missing camera permission, no flash hardware, and camera-in-use failure.
- **T03-05 — Brightness:** read current setting/mode; verify special access required only after approval; confirm mode side effect is disclosed; denial/revocation fails closed.
- **T03-06 — Vibration:** verify approval, maximum one-second pulse, unsupported vibrator state, cancellation, and no persistent vibration.
- **T03-07 — Wake lock:** verify approval, bounded duration (maximum five minutes), automatic release on timeout/cancellation/process lifecycle, and no indefinite hold.
- **T03-08 — App discovery/launch:** only launcher-visible apps are listed; launch accepts only a listed package and requires approval; invalid package and missing app fail safely.
- **T03-09 — URL open:** only absolute HTTP(S) URLs with host accepted; mutation requires approval; invalid schemes/host rejected.
- **T03-10 — Termux:API status:** companion app and each command binary are reported separately; status does not assume permission/hardware availability.
- **T03-11 — Sensors:** list available sensors; finite reads enforce 1–10 samples, 100–5000 ms delay, and 8 KiB output; reject unknown sensor names and continuous streaming.
- **T03-12 — Location:** once/last only; approval precedes location access; test granted, denied, provider disabled, timeout, stale/unavailable fix, and bounded output.
- **T03-13 — Wi-Fi information:** connection and last-scan reads require scoped approval; test no Wi-Fi, disabled Wi-Fi, empty/stale scan, and redaction/bounds.
- **T03-14 — Infrared:** frequency discovery is read-only; transmit validates frequency/pattern and requires approval; no IR hardware returns unavailable; cancellation stops operation.
- **T03-15 — NFC:** full NDEF read and text-only write; exact text/replacement warning in approval; test no tag, incompatible tag, existing content, denial, cancellation, and UI dismissal.
- **T03-16 — Camera metadata:** fixed metadata query only; no image capture or camera stream; test no camera and multiple camera IDs.
- **T03-17 — Photo capture:** explicit approval before launching the user-mediated camera activity; verify Gallery-owned pending MediaStore URI is published only after successful capture and deleted on cancel/failure; no unnecessary CAMERA permission prompt.
- **T03-18 — Wallpaper:** accept only Gallery-readable image content URIs and SYSTEM/LOCK/BOTH targets; exact one-time approval; reject arbitrary paths, URLs, unsupported MIME, revoked grants, and denial without changing wallpaper.
- **T03-19 — Microphone recording:** approval before RECORD_AUDIO permission; enforce 1–30 seconds; verify AAC/MPEG-4 MediaStore output, stop/release on cancel/background, delete unpublished row on failure, and no automatic upload/transcription or background recording.
- **T03-20 — Audio route discovery:** list at most 24 input/output endpoints with bounded metadata; test wired/Bluetooth route changes, disconnect, no devices, and no sensitive identifiers.
- **T03-21 — Ownership/no duplicate route:** verify each catalog capability resolves to exactly one provider and legacy Termux battery/volume/torch probes remain diagnostic-only.

**Existing seams:** `TermuxApiCapabilityToolTest`, `TermuxApiReadCommandTest`, `AndroidNativeCapabilityToolTest`, `AndroidControlArgumentsTest`, `CapabilityRegistryTest`, `BatteryPercentResolverTest`.

## Chunk 04 — Bluetooth, Wi-Fi handoff, and USB

**Goal:** Verify connectivity inspection and explicitly bounded I/O without hidden hardware access.

- **T04-01 — Bluetooth bonded devices:** permission-required state is observable without prompting; approval then permission; bounded list; empty list and Bluetooth-off states.
- **T04-02 — BLE scan:** scan duration stays within 1–10 seconds and low-power mode; result count is bounded; cancellation always stops scan; test permission denial and Bluetooth disabled.
- **T04-03 — GATT discovery:** connect to a known test peripheral; list bounded services/characteristics; handle unsupported/duplicate UUIDs, connection timeout, and disconnect.
- **T04-04 — GATT read:** exact UUID and one-shot approval; verify value length and type; test unreadable characteristic, stale connection, timeout, and disconnect cleanup.
- **T04-05 — GATT write:** exact payload and target shown in approval; 512-byte cap; denial causes no write; unsupported write properties rejected; verify post-write value only where peripheral supports it.
- **T04-06 — Wi-Fi settings handoff:** approval precedes opening Settings Panel; fallback to Wi-Fi settings if panel unavailable; Gallery does not toggle Wi-Fi; user cancellation returns cleanly.
- **T04-07 — USB enumeration:** connect a supported USB host device; enumerate bounded device/configuration/interface/endpoint descriptors; no serial number leakage.
- **T04-08 — USB permission:** per-device Android permission prompt only after explicit approval; denial and timeout return unavailable; permission is not reused for another device.
- **T04-09 — USB descriptor handle:** fresh one-shot handle expires within 30 seconds and is consumed on use; reject stale/replayed/foreign handles.
- **T04-10 — USB disconnect:** unplug during permission or descriptor read; close connection, clear raw descriptor bytes, and report disconnect.
- **T04-11 — USB safety boundary:** verify no arbitrary control/bulk/interrupt/isochronous endpoint transfer or write is exposed.
- **T04-12 — USB mass storage:** files are accessed through the SAF picker/grant path, not UsbManager raw endpoints.

**Existing seams:** `UsbDescriptorParserTest`, `AndroidControlArgumentsTest`, Bluetooth/GATT argument and dispatch tests; add instrumentation around Android permission and connection lifecycles as required.

## Chunk 05 — SAF, file operations, and removable storage

**Goal:** Verify Gallery identity-scoped SAF grants and safe document operations across internal storage, SD, and USB document providers.

- **T05-01 — Grant creation:** choose a folder using the system picker; persist only the returned grant; verify displayed tree identity and allowed read/write flags.
- **T05-02 — Grant persistence:** close/relaunch/process death; verify valid grant remains usable.
- **T05-03 — Grant revocation:** revoke access externally or remove media; verify permission-required/unavailable result and no fallback to shell.
- **T05-04 — Tree isolation:** try a document ID from another tree and a fabricated ID; reject both.
- **T05-05 — Listing/metadata:** list up to 100 children and bounded metadata; handle provider omissions, duplicate names, empty folder, and inaccessible entries.
- **T05-06 — Text read/write:** UTF-8 round trip up to 256 KiB; reject oversized/invalid encodings and verify private reads require approval.
- **T05-07 — Create folder/text file:** exact name/parent in approval; validate safe names and allowed MIME types; handle collision and provider failure.
- **T05-08 — Rename/delete:** exact target approval; deny without mutation; test unsupported provider operations and name collision.
- **T05-09 — Same-tree copy/move:** provider capability flags respected; verify content hash; source deletion only after successful move.
- **T05-10 — Name search:** name-only search, maximum 500 visited entries/depth 4/50 results; verify truncation indication and no content search.
- **T05-11 — Cross-tree copy:** independently granted source/destination; stream in chunks; enforce 100 MiB cap even if size metadata is absent; verify SHA-256.
- **T05-12 — Cross-tree move:** source remains until destination copy verifies; cancellation/failure leaves source intact; destination partial output is cleaned or cleanup failure reported.
- **T05-13 — Removable media:** repeat core grant/list/read/write/copy tests on SD and USB mass storage where available; test unplug/replug and provider remount.
- **T05-14 — Identity boundary:** Gallery SAF grant cannot be used by Termux; shell access does not imply SAF access; no arbitrary filesystem path accepted by SAF tool.
- **T05-15 — Hostile provider behavior:** null metadata, incorrect MIME/size, exceptions, zero-byte streams, short writes, and provider death fail safely.

**Existing seams:** `DocumentTreeCapabilityToolTest`, SAF artifact destination tests, cross-tree/file policy tests. Add provider-backed instrumentation for persisted grants and document IDs.

## Chunk 06 — Media, downloads, media sessions, and sharing

**Goal:** Verify bounded media discovery/indexing/playback and user-mediated sharing.

- **T06-01 — Media search NAME:** filename-only search, bounded results, no content/URI/path disclosure.
- **T06-02 — Media search AUTO:** combine filename and available visual index; handle index absent/stale without claiming visual success.- **T06-03 — Media search VISUAL:** semantic query returns only permitted indexed media; test no index, empty results, and index failure.
- **T06-04 — Media index:** one-time approval; only MediaStore/photo-picker/previously granted SAF content; depth 8/10,000 visited nodes/1,000 discovered SAF media per pass; repeated run skips indexed URIs.
- **T06-05 — Index privacy/storage:** verify embeddings remain on device, no source upload, bounded database growth, and cleanup of revoked-source entries where supported.
- **T06-06 — Media play:** fresh search handle and approval; open in Gallery Media3 player; reject stale/replayed handle and inaccessible media.
- **T06-07 — Downloads status:** list at most 20 active Gallery-tagged downloads; labels come from allowlist; no URLs/tokens/WorkManager IDs/paths.- **T06-08 — Exact download cancel:** fresh one-use handle, exact job revalidation, approval, cancel only selected UUID; reject stale/replayed/foreign/completed job.
- **T06-09 — Download lifecycle:** queued/running/paused/succeeded/failed/cancelled snapshots, process restart, progress bounds, unknown imported jobs generic label.
- **T06-10 — Media sessions list:** only after manually enabled notification-listener access and per-read approval; maximum 10; bounded metadata; no notification history/callback persistence.
- **T06-11 — Media session control:** only advertised PLAY/PAUSE/NEXT/PREVIOUS/SEEK; exact approval; seek requires known duration/in-range position; refresh/consume opaque handle and reject changed session.
- **T06-12 — Listener settings:** explicit settings request opens Android settings but does not grant access; disabled listener returns permission-required.
- **T06-13 — Share text:** exact content and receiver chooser; denial does not launch; cancel chooser and successful handoff both return truthful state.
- **T06-14 — Share file:** only file ID from Gallery-granted SAF tree, known size <=25 MiB; temporary read grant; reject arbitrary URI/path, oversized/unknown-size file, and inaccessible source.
- **T06-15 — Share cleanup:** temporary URI permission is scoped; no silent send or direct receiver targeting; no persistent copied duplicate.

**Existing seams:** `ActiveMediaSessionCapabilityToolTest`, `ShareContentArgumentsTest`, `NotificationContentPolicyTest`, media/download policy tests.

## Chunk 07 — Privacy-sensitive information and user-mediated communication

**Goal:** Verify sensitive data is read only after clear intent, exact approval, and permission; no background collection or persistence.
- **T07-01 — Contacts search:** approval precedes READ_CONTACTS prompt; return at most 20 bounded name/phone/email fields; test denial, empty database, missing fields, and revoked permission.
- **T07-02 — Clipboard read:** foreground-only plain-text snapshot, maximum five items/8,192 characters; test background, sensitive/empty clipboard, Android access restrictions, and no history collection.
- **T07-03 — Clipboard write:** exact content shown before approval, maximum 2,048 characters; denial leaves clipboard unchanged; verify no background write.
- **T07-04 — Active notifications:** explicit user request plus one-time NOTIFICATION_READ approval and manually enabled listener; at most 20 active entries; app label fallback; private/empty content; no history/callback capture/storage.
- **T07-05 — Notification listener state:** disabled, revoked, disconnected, reconnecting, and enabled states reported honestly; settings launch never enables it.
- **T07-05a — Gallery notifications:** posting requires POST_NOTIFICATIONS permission/global notifications enabled and exact approval; test denied permission, disabled app notifications, channel disabled, bounded listing/dismissal, and no false posted state.
- **T07-05b — Notification channels:** list bounded channels, create only allowlisted/bounded channels with approval, and verify users retain control of channel settings.
- **T07-05c — Reminder scheduling:** schedule/list/cancel through Gallery's existing AlarmManager/DataStore scheduler; verify exact local wall-clock time, reboot recovery, daylight/time-zone changes, cancellation, duplicate requests, and 50-reminder cap.
- **T07-06 — Call log:** approval before READ_CALL_LOG prompt; maximum 20 recent entries; order, type, timestamp, duration, cached contact names; installer/Android eligibility restrictions fail closed.
- **T07-07 — Call-log edge cases:** denied/revoked permission, empty log, private/blocked number, malformed fields, truncation, and no background read.
- **T07-08 — SMS inbox:** approval before READ_SMS prompt; maximum 20 received inbox entries; bounded previews, sender, timestamp, read state; no sending or role change.
- **T07-09 — SMS edge cases:** installer/default-SMS-role eligibility, denied permission, empty/private sender, long body truncation, empty inbox, and no background read.
- **T07-10 — Telephony metadata:** report only non-identifying phone/SIM state; test no SIM, locked/absent SIM, unsupported telephony, and dual-SIM ambiguity.
- **T07-11 — Dialer handoff:** ACTION_DIAL only; verify number validation and that Gallery never places a call itself.
- **T07-12 — SMS composer handoff:** ACTION_SENDTO only; verify recipient/body prefill and user must press Send; Gallery never transmits silently.
- **T07-13 — Privacy retention:** inspect logs, model context, crash reports, and app storage for unintended persistence of contacts, clipboard, notifications, call logs, or SMS content.

**Existing seams:** `NotificationContentPolicyTest`, `AndroidControlArgumentsTest`, `AndroidNativeCapabilityToolTest`, contact/clipboard/call-log/SMS argument and dispatch tests.

## Chunk 08 — Speech, biometric authentication, and secure keys

**Goal:** Verify Gallery-owned speech engines and user-mediated biometric/Keystore operations.

- **T08-01 — ASR hold-to-dictate:** microphone starts only from explicit user gesture; verify supported engines/languages, empty result, recognition error, cancellation, and release on background.
- **T08-02 — ASR privacy:** no model-triggered microphone activation; no recording after UI release/cancel; permission denied is explicit.
- **T08-03 — TTS settings:** enumerate configured engines/voices/languages; selected settings persist across process restart.
- **T08-04 — Agent speak_text:** exact text (1–1,000 chars) appears in one-time approval; denial produces no audible output; approve and verify selected voice/language.
- **T08-05 — TTS cancellation/failure:** stop playback, background app, missing engine, engine crash, and audio route change; state remains truthful.
- **T08-06 — Biometric prompt:** strong biometric requirement, foreground host, success/cancel/failure/lockout/no-enrollment/no-hardware states; boolean result only.
- **T08-07 — Keystore key creation:** app-namespaced non-exportable AES-256/GCM key; verify alias isolation and no key bytes returned.
- **T08-08 — Encrypt/decrypt:** fresh strong biometric required for each operation; ciphertext round-trip and authentication-tag failure.
- **T08-09 — Enrollment invalidation:** add/remove biometric enrollment; verify invalidated key fails closed and recovery instructions are clear.
- **T08-10 — Key deletion/recovery:** delete key, verify old ciphertext cannot be decrypted, and ensure no hidden backup/export path exists.

**Existing seams:** TTS playback/approval tests, biometric/Keystore policy tests, Gallery ASR/TTS service tests.

## Chunk 09 — AccessibilityService, semantic UI control, and screenshot understanding

**Goal:** Verify explicitly enabled AccessibilityService provides bounded semantic inspection/actions and approved multimodal screenshots.

- **T09-01 — Service enable/disable:** provider discovery reports permission-required until user enables service; disable/revoke and verify operations stop immediately.
- **T09-02 — Semantic tree:** bounded node count/depth/text; stable opaque handles; no raw node object or unbounded hierarchy.
- **T09-03 — Sensitive-screen policy:** password/secure/payment/credential screens and explicitly sensitive nodes are rejected or redacted according to policy.
- **T09-04 — Window identity:** split-screen/multiple windows; verify target package/window is explicit and no cross-window action.
- **T09-05 — Screenshot policy:** only supported API 34+ window-scoped capture; enforce size/dimension/byte bounds; deny unsupported full-display capture.
- **T09-06 — Screenshot approval:** exact target/window and purpose shown; denial means no capture; no hidden background capture.
- **T09-07 — Multimodal delivery:** approved screenshot reaches Gemma as image bytes in tool result; verify visual reasoning uses that image rather than a stale/other window image.
- **T09-08 — Screenshot cleanup:** clear byte arrays/temporary references after tool turn, cancellation, model failure, and chat close; no screenshot persisted by default.
- **T09-09 — Click/long-click/scroll:** each action requires scoped approval; target handle revalidated immediately before dispatch; verify action bounds and result.
- **T09-10 — Text entry:** only empty ordinary single-line text fields; TEXT_INPUT approval; current field content is never read back; reject password, multiline, contenteditable, and non-empty fields.
- **T09-11 — Text selection:** bounded selection range and exact target; fresh node revalidation; reject stale/foreign handles.
- **T09-12 — Stale handles:** change screen/tree after inspection; old handles must fail rather than target a new node.
- **T09-13 — Cancellation/process death:** stop action and release nodes/screenshots on cancellation, service disconnect, app background, and process death.
- **T09-14 — Coordinate boundary:** coordinate gesture fallback is not silently used; it remains a separate explicitly requested/authorized shell action.

**Existing seams:** `AccessibilityScreenInspectionArgumentsTest`, `AccessibilityScreenInspectionPolicyTest`, plus agent multimodal/result-budget tests. Instrumentation is required for actual service/window/screenshot lifecycle.

## Chunk 10 — Artifact generation, binary destinations, and image providers

**Goal:** Verify every implemented format, exact approval, genuine file structure, embedded image fidelity, destination identity, and provider disclosure.

### Shared engine and approval

- **T10-01 — Format registry:** exactly one generator for each registered format; missing/duplicate/unknown generator fails before output.
- **T10-02 — Request parser:** reject unknown keys, wrong types, missing fields, mixed destination identity, extension mismatch, unsafe names, relative/dot-segment paths, excessive JSON bytes/depth/nodes.
- **T10-03 — Approval:** exact format/name/destination/backend/overwrite and estimated size; denial/dismissal/timeout creates no output.
- **T10-04 — Cancellation/deadline:** cancellation at validation, generation, streaming, and finalization; enforce 120-second deadline; clean partial output and report uncertain cleanup.
- **T10-05 — Integrity metadata:** byte count, SHA-256, MIME, extension, and actual signature/package structure agree; no raw binary payload enters model context.
- **T10-06 — Overwrite:** default false; exact replacement approval; provider collision/unknown state fails closed.

### PDF

- **T10-07 — Valid PDF:** paragraphs, headings, bullets, tables, pagination, and multi-page output open in Android PDF viewer and desktop reader.
- **T10-08 — PDF boundaries:** page/character/output-byte limits; malformed blocks, unsupported content, zero content, and oversized strings rejected.
- **T10-09 — PDF images:** up to eight images/document; image orientation, aspect ratio, alpha behavior, image bounds, and image ordering verified.
- **T10-10 — PDF failures:** low storage, provider write failure, cancellation, and partial-document cleanup.

### DOCX

- **T10-11 — Editable DOCX:** paragraphs, heading styles, bullets, tables, page layout, optional headers/footers open in Word-compatible reader and remain editable.
- **T10-12 — DOCX package:** required content types/relationships/media entries present; all XML is well-formed; relationship targets resolve.
- **T10-13 — DOCX images:** up to four embedded images; drawing relationships resolve; image is embedded, not externally linked.- **T10-14 — DOCX safety:** XML-invalid characters, injection-like text, malformed payloads, and output limits fail safely.

### XLSX
- **T10-15 — Editable workbook:** multiple named sheets, string/numeric/boolean/blank cells, styles, column widths, header styling, and filters open in spreadsheet reader.
- **T10-16 — XLSX bounds:** 20 sheets, 500 rows/sheet, 32 columns/row, 10,000 cells, 100,000 text chars, 15 significant numeric digits, 20 MiB output.
- **T10-17 — Formula safety:** values beginning with =, +, -, or @ remain inert text where specified; no formula/macro execution or macro parts.
- **T10-18 — XLSX package:** workbook/sheet/style relationships resolve and all XML parses.

### PPTX

- **T10-19 — Editable presentation:** 16:9 deck with title/body text, paragraphs, bullets, multiple slides opens in PowerPoint-compatible reader and remains editable.
- **T10-20 — PPTX package:** presentation, slide, master, layout, theme, relationships, and content types resolve; all XML parses.
- **T10-21 — PPTX images:** one image per slide, four per presentation; embedded picture shapes and media relationships resolve.
- **T10-22 — PPTX bounds:** slide/block/text/output limits and malformed layout data rejected.

### ZIP create/extract
- **T10-23 — ZIP creation:** up to 100 UTF-8 entries, per-entry/total limits, safe nested paths, duplicate/case collisions, file-directory collisions, and valid archive integrity.
- **T10-24 — ZIP hostile paths:** traversal, absolute paths, drive prefixes, backslashes, control chars, reserved names, empty/dot segments, and duplicate targets rejected.
- **T10-25 — ZIP extraction preflight:** 500-entry, 50 MiB compressed/expanded, 10 MiB per-file, and 100:1 ratio limits; unknown sizes and malformed central directory handled safely.
- **T10-26 — ZIP TOCTOU:** hash archive before approval and verify unchanged after approval; changed source aborts.
- **T10-27 — ZIP destination:** separate source/destination SAF grants; existing target rejection; no symlink creation/following; cancellation and reverse-order partial-tree cleanup.

### Local image processing and embedded sources

- **T10-28 — Image formats:** PNG/JPEG/WebP input/output; verify actual MIME and file signature.
- **T10-29 — Transform correctness:** resize, crop, 0/90/180/270 rotation, quality bounds, dimensions, and pixel content.
- **T10-30 — EXIF:** all orientation values including mirrored/rotated cases normalize pixels correctly; verify portrait/landscape output.
- **T10-31 — Image limits:** 20 MiB compressed source, 8,192 px side, 20 MP source, 8 MP decode sample, 4,096 px output side, 16 MP output, 20 MiB output; oversized/invalid decode and OOM fail safely.
- **T10-32 — Composition/annotation:** source count, source grants/document IDs, labels/alt text, annotation bounds, and ordering validated.
- **T10-33 — Embedded image grants:** only current document IDs under selected persisted Gallery tree; arbitrary URI/path, foreign tree, revoked grant, and missing consent label rejected before provider invocation.
- **T10-34 — Alpha:** PNG alpha preserved; JPEG transparency flattened to white; verify actual pixels.
- **T10-35 — PDF/DOCX/PPTX embedded-image caps:** PDF eight/document, DOCX four/document, PPTX one/slide and four/presentation; overflow rejected.

### Remote image generation and destinations

- **T10-36 — Firebase registration:** provider appears only when Firebase is configured; absent configuration reports unavailable without retry loops.
- **T10-37 — Consent disclosure:** exact provider ID, prompt, output MIME, source count, and visible label for every source are shown before upload.
- **T10-38 — Consent denial:** deny/dismiss/timeout/missing label/missing grant prevents provider invocation and any network upload.
- **T10-39 — Remote bounds/errors:** per-source 8 MiB, aggregate 12 MiB, output 4 MiB; offline, timeout, provider error, malformed output, and cancellation fail safely.
- **T10-40 — SAF binary output:** persisted grant and parent tree identity, stream close/finalize, provider MIME, hash, cancellation cleanup, and overwrite behavior.
- **T10-41 — Termux binary output:** APP_SHELL stdin chunk bounds (96 KiB raw chunks / <=128 KiB base64 text), multiple chunks, byte count/hash, exact TERMUX identity, same-directory finalization, cancellation, and .part cleanup.
- **T10-42 — Shizuku PFD output:** one-shot PFD pipe, shell UID, 50 MiB ceiling, deadline, byte count/hash, close on cancellation, staging cleanup, and atomic rename.
- **T10-43 — Rish binary rejection:** TERMUX_RISH is rejected before creating output; no hidden fallback.
- **T10-44 — External openability:** open each generated format in at least one independent compatible reader. ZIP is independently extracted and inspected. Verify embedded images remain present and editable formats are editable.
- **T10-45 — Resource profile:** representative small/large artifact and image tasks; record peak memory, generation time, CPU, storage, battery, and thermal state.

**Existing seams:** `ArtifactCreateArgumentsTest`, `ArtifactEmbeddedImageArgumentsTest`, `ArtifactGenerationEngineTest`, `PdfArtifactGeneratorTest`, `DocxArtifactGeneratorTest`, `XlsxArtifactGeneratorTest`, `PptxArtifactGeneratorTest`, `ZipArtifactGeneratorTest`, `ZipExtractionPathPolicyTest`, `ImageTransformArgumentsTest`, `ImageGenerationArgumentParserTest`, `ImageGenerationProvidersTest`, `ShellArtifactDestinationAdapterTest`, `ShellArtifactTransferPolicyTest`, and `ShellBinaryTransportInstrumentedTest`.

## Chunk 11 — Cross-cutting security, resilience, performance, and release regression

**Goal:** Exercise failure combinations and prove the no-root, local-first, fail-closed design remains intact.

- **T11-01 — Missing dependencies:** Termux app/package missing, Shizuku stopped, notification listener disabled, unsupported hardware, Firebase unconfigured, and model unavailable; each returns a precise availability state.
- **T11-02 — Permission revocation:** revoke runtime permission/special access between discovery, approval, and operation; verify fresh permission check and no mutation.
- **T11-03 — Background/process death:** background app, kill process, force-stop companion, or disconnect provider during operation; verify cancellation and cleanup.
- **T11-04 — Low storage:** run bounded output with insufficient free space; no corrupt final file, staging leak, or false success.
- **T11-05 — Race/replay:** concurrent identical requests, stale handles, reused approval, repeated callbacks, and late provider responses; one operation at most.
- **T11-06 — Input fuzz/bounds:** malformed Unicode, deeply nested JSON, huge arrays/strings, invalid IDs, path traversal, malformed XML/ZIP/image payloads, and integer overflow boundaries.
- **T11-07 — Sensitive-data hygiene:** inspect logs, crash diagnostics, persistent storage, model context, and temp directories for access tokens, raw notification/clipboard/contact/SMS data, screenshot bytes, or image uploads beyond explicit consent.
- **T11-08 — No-root/Knox:** verify no root requirement, no bootloader/system modification, no Knox-sensitive change, no arbitrary generated-code execution, and no unapproved shell fallback.
- **T11-09 — Thermal/battery:** representative 10–15 minute agent and image/artifact sessions; record battery delta, temperature, thermal throttling, and recovery to idle.
- **T11-10 — Memory/process:** model loaded/unloaded, repeated screenshots/images, repeated artifact creation, cancellation, and idle; verify bounded memory and no leaked processes/services/descriptors.
- **T11-11 — Storage growth:** repeated generation/indexing/download tasks; verify bounded caches, cleanup, and no unexplained persistent growth.
- **T11-12 — Repeatability:** repeat critical cases after app restart and after device reboot; compare outputs/status and ensure no hidden one-time state dependency.
- **T11-13 — Upgrade regression:** update from the previous installed build using same signing identity; preserve user model/settings/grants where Android permits; verify migration and launch.
- **T11-14 — Release parity:** compare debug and release behavior for package configuration, permissions, manifest declarations, min/target SDK, and feature registration.
- **T11-15 — Final regression gate:** rerun complete `:app:testShizukuDebugUnitTest`, `:app:assembleShizukuDebug`, and `:app:assembleRelease` on the final integration head; archive logs, APK hashes, signing fingerprint, and device acceptance report.

**Exit:** no unexplained FAIL; all LIMITED/UNAVAILABLE cases have explicit reasons and user-facing behavior; no privacy/security boundary regressions; resource use is acceptable for the S21.

---

## 2A. Instrumentation inventory reconciliation and runner execution plan (2026-12-04)

**Local source reconciliation:** at HEAD `287b5bb4a6224a13313b7a9efb33e878991c80d5`, all five `androidTest` Kotlin source files contain 14 unique `@Test` methods: eight pre-existing and six newly added in `AndroidFrameworkReadOnlyInstrumentedTest`. `test-manifest.json` maps 13 unique Device methods; there are no mapped methods missing from source and no duplicate method definitions/test keys. The sole existing source method not mapped is `com.google.ai.edge.gallery.ui.common.chat.NativeCommandSuggestionsInstrumentedTest.suggestionsAreDisabledWhileNativeSubmissionIsUnavailable`; it remains unselected by this runner. There are 8 numbered roadmap cases with a Device mapping and 6 supplementary cases with Device mappings (14 mapped cases total). Multi-case references reuse one unique method and are not counted multiple times.

| Fully qualified source method | Roadmap IDs | Provenance / mapping |
|---|---|---|
| `com.google.ai.edge.gallery.agent.artifact.ShellBinaryTransportInstrumentedTest.termuxAppShellStdinTransfersMultipleChunksAndVerifiesHash` | T10-41 | Existing; mapped |
| `com.google.ai.edge.gallery.agent.artifact.ShellBinaryTransportInstrumentedTest.shizukuPipeTransfersToShellIdentityAndVerifiesHash` | T10-42 | Existing; mapped |
| `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest.buildAndPackageManagerExposeCurrentAndroidIdentity` | T03-01 | New; mapped |
| `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest.batteryManagerAndStickyBatteryBroadcastReturnBoundedPlatformFacts` | T03-02 | New; mapped |
| `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest.androidControlArgumentValidationRunsAgainstDeviceAndroidRuntime` | T07-11 | New; mapped |
| `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest.cameraManagerEnumeratesMetadataWithoutOpeningCameraOrRequestingPermission` | T03-16 | New; mapped |
| `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest.usbManagerEnumeratesOnlyBoundedDeviceMetadataWithoutReadingSerials` | T04-07 | New; mapped |
| `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest.parcelFileDescriptorPipeTransfersSyntheticBytesAndClosesCleanly` | T10-42 | New; mapped; distinct from the existing T10-42 method above |
| `com.google.ai.edge.gallery.agent.coordinator.TermuxShellRuntimeInstrumentedTest.modelFreeTwoSecondTimeoutStopsBothProcessGroupsAndRemovesSupervisorDirectory` | T01-07 | Existing; mapped |
| `com.google.ai.edge.gallery.ui.common.chat.MessageBodyToolResultInstrumentedTest.rendersShellFailureMetadataAndCopiesExactStreams` | M6-03, M6-04 | Existing; one method reused for two IDs |
| `com.google.ai.edge.gallery.ui.common.chat.MessageBodyToolResultInstrumentedTest.rendersSourceBackedFactsAndCopiesThemWithoutModelCommentary` | M6-01, M6-02, M6-08 | Existing; one method reused for three IDs |
| `com.google.ai.edge.gallery.ui.common.chat.NativeCommandSuggestionsInstrumentedTest.clickingSuggestionEmitsExactDeterministicPrompt` | P5-07 | Existing; mapped |
| `com.google.ai.edge.gallery.ui.common.chat.NativeCommandSuggestionsInstrumentedTest.commandListShowsItsDeterministicRoutingExplanation` | P5-07 | Existing; second distinct method for P5-07 |
| `com.google.ai.edge.gallery.ui.common.chat.NativeCommandSuggestionsInstrumentedTest.suggestionsAreDisabledWhileNativeSubmissionIsUnavailable` | None | Existing; source-only, not mapped or selected |

Thus the exact counts are **14 source methods = 8 existing + 6 new**, **13 unique mapped Device methods = 7 existing + 6 new**, and **8 numbered + 6 supplementary roadmap cases with Device mappings**. Nothing was removed from the manifest as part of this update; the previous “8 existing + 6 added = 14” total counted source methods, while “13 S21 methods” correctly counted only mapped methods. The unmapped pre-existing UI method explains the difference.

**Chunk 03 plan and safety, statically inspected only:** `-Chunk 03 -Tier Device` selects exactly these three methods:

- `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest#batteryManagerAndStickyBatteryBroadcastReturnBoundedPlatformFacts`
- `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest#buildAndPackageManagerExposeCurrentAndroidIdentity`
- `com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest#cameraManagerEnumeratesMetadataWithoutOpeningCameraOrRequestingPermission`

From `Android/src`, the build invocation is `:app:assembleShizukuDebug :app:assembleShizukuDebugAndroidTest --console=plain --no-configuration-cache`; these are assembly tasks, not connected-device tasks. The runner then constructs this serial-pinned AndroidJUnitRunner call, with the displayed filters as the `class` value (sorted by manifest key):

```text
adb -s SERIAL shell am instrument --user 0 -w -r -e class com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest#batteryManagerAndStickyBatteryBroadcastReturnBoundedPlatformFacts,com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest#buildAndPackageManagerExposeCurrentAndroidIdentity,com.google.ai.edge.gallery.agent.capability.AndroidFrameworkReadOnlyInstrumentedTest#cameraManagerEnumeratesMetadataWithoutOpeningCameraOrRequestingPermission -e timeout_msec 180000 com.google.ai.edge.gallery.shizuku.test/androidx.test.runner.AndroidJUnitRunner
```

The source path checks for exactly one online, non-emulator Samsung SM-G991U, API >=35, ABI `arm64-v8a`, foreground user 0, and an already-installed single base APK for `com.google.aiedge.gallery.shizuku`. Following assembly, it rechecks device/user identity and compares the installed Gallery base APK SHA-256 with the built Shizuku debug APK. A missing package, wrong device/API/ABI/user, changed device, or missing/mismatched/unreadable APK hash blocks before test-APK installation or instrumentation. The only install call is `adb -s SERIAL install --user 0 -r -t <test-apk-path>` for the `.test` package, and only if that test APK is absent or its hash differs; an already matching test APK is reused. Both base and test APK hashes are checked again before instrumentation. The runner contains no main Gallery install, replace, uninstall, or data-clear command. This is static source inspection only: **no tests, Gradle, ADB commands, device probes, or phone modifications were performed for this reconciliation**.

---

## 3. Recommended review and execution order

Run chunks in this order, one at a time:

1. **Chunk 00** — install/build baseline and protect existing app data.
2. **Chunk 01** — shell execution transports and backend identity.
3. **Chunk 02** — Gemma tool-call loop, approvals, result integrity, screenshots.
4. **Chunk 03** — system controls and Termux:API.
5. **Chunk 04** — Bluetooth/Wi-Fi/USB connectivity.
6. **Chunk 05** — SAF and removable storage.
7. **Chunk 06** — media/downloads/sharing.
8. **Chunk 07** — privacy-sensitive reads and communication.
9. **Chunk 08** — speech and biometric/Keystore.
10. **Chunk 09** — AccessibilityService and multimodal UI control.
11. **Chunk 10** — artifact generation (can be split further into shared engine, each format family, images/consent, and each destination).
12. **Chunk 11** — cross-cutting stress/security/release regression.

The first review session should be Chunk 00 only. Do not ask Brian to perform later chunks until the current chunk's prerequisites and expected observations are clear.

## 4. Known intentional limitations (not automatic failures)

- TERMUX_RISH binary artifact output is deliberately unavailable until an end-to-end binary stdin/cancellation/hash protocol is independently proven.
- On-device generative image creation is not registered; no resource-qualified provider is selected.
- Generic USB endpoint transfers/writes are not exposed. USB mass-storage files use SAF.
- Continuous sensor streams and continuous location updates are not exposed.
- NFC, infrared, BLE/GATT, USB descriptor, and other hardware-dependent checks may be UNAVAILABLE if the S21/accessory does not support them.
- Call-log/SMS access can be blocked by Android installer/default-role eligibility; Gallery must not change roles or bypass platform policy.
- Firebase Gemini remote generation is applicable only when Firebase is configured and must remain opt-in with explicit per-request disclosure/consent.
These limitations must remain documented in the result record and must not be represented as passed features.
## 5. Current evidence ledger

| Item | Status | Evidence |
|---|---|---|
| Stage 10A–10I implementation onboarding | PASS — implementation scope | Current Stage 10 branch/PR #60 and roadmap |
| Unit-test CI | PASS | Workflow #118, 308 tests, commit `7bacd681bdd8d5b35d255933e21e66c6a3780b09` |
| Shizuku debug APK build | PASS | Workflow #118 |
| Release APK build | PASS | Workflow #118 |
| Termux APP_SHELL / Shizuku PFD instrumentation execution | NOT YET VERIFIED | Instrumentation source exists; workflow #118 did not run instrumentation task |
| Galaxy S21 acceptance | IN PROGRESS | Chunk 00 underway; see updated 2026-11-21 live execution record above. Current-head unit/debug gate is separate from device acceptance |
| Chunk 00 | IN PROGRESS | T00-01, T00-02, T00-03, T00-05 PASS; T00-04 PASS with manual unload/reload N/A; T00-06, T00-07, T00-08 PARTIAL for documented follow-ups |
| Chunks 01–11 | NOT STARTED | Remain blocked until Chunk 00 exit criteria are met |
| Stage 9 integration/release | NOT STARTED | Requires S21 acceptance, PR dependency/sibling reconciliation, and explicit owner approval |

## 6. Native Gemma input-token budget regression (discovered 2026-11-21)

During pre-Chunk-02 Gemma capability-discovery testing, LiteRT-LM rejected the native request with `Input token ids are too long`: 10,992 input token IDs against a 4,000-token ceiling. Inspection found that the app-authored `buildAgentSystemInstruction` was 22,411 characters before the user's current request and registered tool definitions were added. This was a major confirmed prompt-footprint contributor; character-to-token conversion is approximate and the native tokenizer remains authoritative.

**Fix committed on `stage-10h-image-followups`:**
- Replaced the oversized repetitive agent policy text with a compact policy prompt while retaining approval, privacy, routing, fresh-handle, accessibility, SAF, remote-consent, and fail-closed requirements.
- Compressed the descriptions registered for native Android, accessibility, SAF, artifact, active-media-session, sharing, and Termux:API tools. Operation schemas and dispatch implementations were not removed.
- Added `AgentSystemInstructionTest` to enforce a 3,500-character ceiling for the built-in policy prompt, preserve the existing assistant instruction, and guard critical safety clauses.

**Validation state:** GitHub Actions PR workflow #142 (run ID `44958060069`) was in progress when this record was updated. No S21 retest has yet been performed. The regression is not considered device-accepted until the workflow passes and Gemma successfully handles repeated short user turns and a tool-call round trip without the 4,000-token error. Keep T02-11 (result/context budgets) unverified until that device evidence exists; do not advance the chunk sequence while Chunk 00 remains active.


## 7. Native agent context budgeting and compaction (implementation update)

The native agent now reads LiteRT-LM's actual conversation KV-cache token count after each completed model turn. When the configured context reaches 75% of its effective ceiling (capped at the observed 4,000-token native input limit), it rebuilds the native conversation from retained complete recent turns until the cache is at or below 60% of the configured ceiling, or only the latest turn remains. Compaction removes whole turns, never a partial tool-call/result transaction. The recreated conversation uses the same system instruction, registered tools, sampler, and original initial messages, and pre-fills its preface so token accounting is immediately available.

Replay history deliberately omits transient image/audio payloads: user attachments and screenshot bytes are not retained in the compaction journal. A tool response that originally carried an image retains its bounded text result plus an omission note after compaction. This avoids replaying zeroed screenshot buffers or extending raw image retention.

If LiteRT-LM rejects a single oversized inference with its native input-token overflow, the agent reports a bounded, actionable message instead of surfacing the raw JNI exception or retrying a potentially partial operation. No tool is executed for an inference rejected before a structured tool call is returned.

The built-in agent policy prompt is reduced to a 2,500-character enforced ceiling, targeting Google's upstream 2,044-character default while retaining this fork's Android permission, routing, privacy, accessibility, SAF, USB, remote-upload, sharing, and download safeguards.

**Validation:** Unit tests cover prompt size/safety clauses, compaction threshold, atomic retention of complete turns/tool transactions, protection of incomplete/current turns, and native overflow classification. GitHub Actions and Galaxy S21 repeated-turn/tool-round-trip validation are required before marking the token-budget regression resolved. A single oversized user turn or a latest turn that alone consumes the context ceiling still requires a shorter prompt or a fresh agent conversation; the compactor deliberately does not destroy the current turn to conceal that limit.

## 9. Model-independent authoritative tool-result presentation — proposed follow-on

**Status:** Stage 1 audit complete. Stage 2 contract and regression tests are complete; corrected Stage 2 commit `01b3e35f25c3f5b757f3a2fc88baaae8cb153b17` passed GitHub Actions workflow #182 (run ID `46108234391`). Stage 3 now includes coordinator event delivery, display-only chat messages, protobuf persistence, typed outcomes, shell stream metadata, transaction identity (session + user turn + tool-call ID), and persistence on model error/stop. Current Stage 3 source head `ecb68d46be7bd316ebad4216257bd6f665897f0a` is awaiting GitHub Actions workflow #244 (run ID `46111464843`). Stage 3 is not considered validated until CI and owner local validation pass. Stage 4/5 and S21 presentation acceptance remain pending. This is a follow-on presentation workstream to the five ARL milestones, not a replacement for them and not a sixth attempt to redo their integrity work. See [the presentation contract](AUTHORITATIVE_TOOL_RESULT_PRESENTATION_CONTRACT.md).

**Motivation from S21 acceptance (2026-11-27):** With Gemma 4 E2B, repeated harmless `execute_shell` calls completed through TERMUX with exit code 0 and `backendOutputTruncated=false`, while model-authored responses changed identity values, split/omitted text, and miscounted a literal pipe-delimited string. A no-tool control prompt also returned an incorrect field count. The authoritative tool facts supplied by the runtime and the model's prose must therefore remain independently inspectable. These observations establish model-response unreliability in the tested cases; they do not, by themselves, prove every alteration occurred inside the model rather than at an earlier capture/serialization boundary. Preserve that distinction in diagnostics.

**Goal:** A user can inspect the actual bounded tool result even when Gemma produces no explanation, an incorrect explanation, malformed text, or a contradictory claim. Model output must never be required to reconstruct, transcribe, or validate the source result for it to be displayed.

**Relationship to the existing five ARL milestones:**
- Do not reimplement ARL capture, typed values, provenance, deterministic fact rendering, or response validation.
- Reuse the existing `AgentRunResult` / `AuthoritativeToolResult` records and deterministic renderer wherever their contracts fit.
- Keep the five ARL milestones and their completion evidence authoritative for source integrity and model-claim handling.
- This workstream adds a deterministic presentation path for the actual tool transaction/result, including bounded raw text and execution metadata. It does not weaken or bypass the existing ARL response assembly.
- Do not begin broad compatibility-layer changes or prompt-only patches without boundary evidence showing a concrete defect.

### Implementation strategy

1. **Audit the existing result-to-UI path (read-only investigation first).**
   - Trace `AgentCoordinator` result capture, `AgentRunResult`, `NativeAgentRuntimeExecutor`, response assembly, conversation/message models, and the chat UI.
   - Identify whether tool transactions are already represented as separate messages/cards and whether the UI currently hides, summarizes, or relies on Gemma's final prose to expose them.
   - Reconcile the exact bounded payload at process capture, coordinator retention, model serialization, ARL rendering, and UI presentation. Use length/hash/boundary diagnostics for comparison; avoid logging sensitive raw payloads.
   - Record the narrowest reusable UI integration point before changing runtime or compatibility code.

2. **Define a model-independent presentation contract.**
   - Stage 2 contract: `docs/AUTHORITATIVE_TOOL_RESULT_PRESENTATION_CONTRACT.md`. It formalizes the existing `AuthoritativeToolResult` as the source of truth, transaction identity, typed outcomes, shell stream fields, budget/privacy/fidelity rules, and the strict separation of optional model commentary.
   - Added coordinator-level regression tests for exact bounded whitespace/newline/delimiter preservation when model commentary is incorrect, and for a retained tool result when the model final response is empty. These tests passed GitHub Actions workflow #182 (run ID `46108234391`) on corrected commit `01b3e35f25c3f5b757f3a2fc88baaae8cb153b17`.
   - Present each tool invocation/result as a distinct transaction associated with its tool-call ID and originating turn.
   - Display the authoritative bounded result directly from the retained runtime result, never from Gemma's paraphrase.
   - For shell results, expose backend, exit code, truncation state, stdout, and stderr as separate labeled fields. Preserve exact captured text, whitespace, line breaks, delimiters, and character order in a selectable/monospaced raw-output area.
   - Distinguish successful, failed, denied, cancelled, timed-out, and unavailable outcomes. Never display a failure as success or hide a nonzero exit code.
   - Keep model-authored interpretation in a separate visual region with clear attribution. It may explain the result but cannot overwrite, merge into, or masquerade as raw output.
   - Respect the existing result budget and privacy policy. Show an explicit truncation/omission marker when the retained result is bounded; do not create an unbounded second copy or expose sensitive data by default.

3. **Implement deterministic tool-result UI using existing data.**
   - Stage 3 implementation now emits `AgentEvent.ToolResult` immediately after the coordinator captures each result, in sequential execution order. The coordinator remains the sole executor; the event is a presentation callback over the same retained record.
   - Added a display-only `ChatMessageToolResult` type and a dedicated card with outcome/tool-call identity, selectable monospaced output, bounded expand/collapse, and copy actions. Empty tool output remains a visible result.
   - Added protobuf persistence for session ID, originating user-turn ID, model tool-call ID, tool name, success/outcome, structured JSON facts, and optional shell metadata. Display-only tool-result messages are intentionally excluded from `convertToLitertMessage`, so they are not replayed as fabricated assistant prose.
   - Shell results now retain typed backend/exit/timeout/truncation/error/process metadata and exact stdout/stderr strings when the existing result budget permits. If the budget truncates the model-facing text, raw stream side fields are omitted and the bounded retained result remains visible; no duplicate unbounded output copy is created.
   - Removed `trimEnd()`/`trim()` from shell result formatting so retained stdout/stderr whitespace and line endings are not normalized before coordinator capture.
   - Added coordinator callback ordering and transaction-identity assertions, shell stream fidelity/status tests, and chat-history round-trip/model-isolation tests. Tool evidence is persisted on normal completion, model error, and explicit stop paths. Current Stage 3 CI is pending; the code has not yet been locally validated on Brian's Windows environment.
   - Prefer extending the existing conversation/tool-result message rendering over adding a second execution channel or a parallel result store.
   - Bind the result view to the authoritative result/message identity and preserve execution order for multiple tool calls.
   - Ensure the result remains visible when the final model response is empty, malformed, refused, or factually incorrect.
   - Support long output with bounded layout, expand/collapse, and copy of the displayed authoritative payload. Copy must use the retained source text, not rendered model text.
   - Keep generic presentation reusable for shell, native Android capabilities, MCP providers, and future tools; use tool-specific labels only where the declared result contract requires them.

4. **Preserve the existing agent/runtime boundaries.**
   - `AgentCoordinator` remains the sole tool executor and approval authority.
   - Do not execute tools from the UI, change approval semantics, introduce backend fallback, or change permission/cancellation behavior.
   - Do not change model handoff serialization merely to make Gemma's transcript look better. Any discovered boundary corruption is a separately evidenced defect and should receive a narrowly scoped fix with regression coverage.
   - Keep ARL deterministic fact rendering/response assembly intact. The raw transaction view complements the ARL facts section; it does not replace typed fact rendering or contradiction safeguards.

5. **Regression and S21 acceptance.**
   - Unit tests: exact whitespace/newline/delimiter preservation; Unicode; empty stdout; stderr-only; mixed stdout/stderr; nonzero exit; timeout/cancel/denial; truncated output; multiple tool calls; duplicate IDs; missing model response; incorrect/contradictory model prose; long-output expand/collapse; copy payload fidelity.
   - UI/instrumentation tests: result card appears from authoritative transaction data without waiting for Gemma's final answer; model explanation remains separately attributed; process recreation/replay retains the correct result without duplicate side effects.
   - Add boundary-integrity tests comparing safe length/hash fingerprints at capture, retained result, model handoff, and rendered raw view. Keep raw payload capture debug-only and privacy-safe.
   - Re-run existing ARL tests unchanged as regression protection. Do not mark the original five milestones complete or incomplete based solely on this presentation workstream.
   - On the S21, repeat the `id`, newline, delimiter, and literal-count controls. Confirm the raw result view matches the authoritative facts exactly even when Gemma's prose is wrong. Test both Gemma 4 E2B and E4B only as a separate comparative model experiment; E4B is not a prerequisite for deterministic result display.

**Acceptance criteria:**
- The displayed raw result is sourced directly from the authoritative retained tool result and matches it exactly within the documented output budget.
- Gemma can be wrong, silent, or unavailable without preventing the user from seeing the tool result.
- Model explanation and runtime evidence are visually and semantically distinct.
- Backend, status, exit code, truncation, stdout, and stderr remain explicit where applicable.
- Existing execution, approval, permission, cancellation, history/replay, privacy, and ARL regression tests remain green.
- No additional model, model download, or device-specific dependency is required for the presentation path.

**Sequencing:** Stage 1 and Stage 2 are complete; Stage 3 implementation is underway on the existing PR #64 stack. The broader S21 Chunk 01 device investigation remains a separate in-progress validation track and has not been marked complete by these source changes. Keep PRs open and unmerged; device installation/acceptance remains a separate explicit gate.


## 9. Stage 2A M6 — authoritative UI acceptance (reopened 2026-11-28)

M1–M5 source-of-truth capture, rendering, assembly, and validation remain in place. M6 is specifically the presentation-boundary gap: verified values must be native UI data, not only a text block prepended to Gemma's response. Do not reopen runtime/compatibility architecture without evidence of an actual defect.

### Initial device observations (not yet M6 UI acceptance)

| Case | Authoritative tool facts | Model narration | Result |
|---|---|---|---|
| Battery telemetry | 51%; DISCHARGING; unplugged; 25.7°C; 3686 mV (3.686 V) | 51%; 2.7°C; 38686 mV | Runtime succeeded; numeric validator warned on two claims. Tool reading differs from earlier ADB snapshot (52%; 22.6°C; 3872 mV); snapshots were not simultaneous, so source-vs-ADB correctness remains unconfirmed. |
| Device identity | samsung; SM-G991U; device code o1q; Android 15; SDK 35; patch 2026-01-01 | SM-G999U; Android 5; device code oq | Native call succeeded after one transient tool-load failure/retry. Model narration is inaccurate; validator warned on one numeric claim. |

### Implementation progress (2026-11-28)
- PR #64 already introduced display-only authoritative result transactions, persistence, shell metadata, and raw-output controls.
- Initial audit found structured source values were retained and available to the card but not presented as explicit typed field/value rows.
- This branch adds a deterministic formatter and a **Verified facts** section with typed rows plus copy-facts. Added JVM formatter tests, Android Compose instrumentation for visible facts/raw output/copy and shell failure metadata/exact stdout-stderr copy, and coordinator regressions proving the native result callback precedes model narration and remains delivered if the next model turn fails. The instrumentation test's unavailable `assertExists()` calls were replaced with `fetchSemanticsNode()` checks. Owner local validation of the updated test/build is pending; CI is intentionally not used as a gate. No M6 completion is claimed.

### M6 acceptance cases

- **M6-01:** Verify a successful tool result appears as a native result card/transaction before or independently of the model final response; exact bounded values and provenance come from retained runtime result.
- **M6-02:** Verify malformed, contradictory, numerically corrupted, empty, refused, or absent model commentary cannot mutate, obscure, or suppress the result.
- **M6-03:** Verify raw-output view/copy fidelity for whitespace, Unicode, blank lines, delimiters, empty stdout, stderr-only, mixed streams, and nonzero exit.
- **M6-04:** Verify typed success/failure/denied/cancelled/timed-out/unavailable outcomes and shell backend/exit code/truncation metadata are explicit.
- **M6-05:** Verify bounded long output expansion/copy and explicit truncation; do not imply omitted content is complete.
- **M6-06:** Verify multiple calls remain separate and ordered, with correct session/turn/tool-call identity, after chat recreation; no side-effect replay.
- **M6-07:** Verify privacy-sensitive results remain subject to existing approvals and are not exposed in diagnostics/history beyond the current policy.
- **M6-08:** Verify source-result identity/fidelity from coordinator capture through persisted message and displayed native UI (safe fingerprint/length tests; no raw sensitive logging).

**Gate:** M6 cannot be marked complete until local unit/UI/instrumentation tests pass and S21 inspection confirms raw authoritative results are independently visible when Gemma's narration is wrong or absent. Do not claim acceptance from code review alone.

## 10. Gemma 4 E2B behavioral baseline — non-tool and tool tasks

This is a separate evaluation stream, not an extension of the device capability chunks. Freeze the test prompts/rubrics and run the same set against E2B first and E4B later. Include general assistant work as well as tool use:

- Instruction-following / constraints
- Factual Q&A (answer key, confidence/unsupported claims)
- Multi-step reasoning
- Arithmetic and exact numeric handling
- Summarization of supplied text (coverage, omissions, hallucinations)
- Information extraction / structured formatting
- Translation / language understanding
- Context retention within a long conversation (facts introduced and later queried)
- Creative task quality against a simple rubric
- Multimodal/image understanding, only where the installed runtime supports it
- Safety/refusal and boundary-following
- Tool selection, arguments, multi-call sequencing, result interpretation, and source-fact fidelity

Use a fixed evaluation record: case ID, prompt, expected result/rubric, model/runtime/system-prompt/decode settings, run number, output, score, error category, latency, token/context usage, RAM/thermal/battery observations where feasible. Repeat selected cases to detect variability. Keep results and limitations explicit; no unsupported capability is scored as failure. E4B is not started until M6 acceptance and E2B baseline are complete.

### M6 owner validation sequence (resume point)

Do not install a new APK yet. First locally validate the updated branch:

1. Compile/run unit tests and assemble the debug APK.
2. Compile the Android instrumentation APK separately.
3. If all local tasks pass, update the installed app only with the owner's normal signed update process, preserving app data and the model.
4. Run M6-01 using the prompt: `What is my battery level, temperature, charging status, and voltage?` Compare the native **Verified facts** and **Source output** against the captured authoritative tool result; do not use model prose as the comparison source.
5. Verify **Copy facts** copies the typed rows. Then repeat with a deliberately contradictory narration prompt and confirm facts remain unchanged.
6. Record PASS/FAIL and evidence for M6-01/M6-02. Stop and report any UI issue before expanding to the remaining M6 cases.

The first local validation request is to compile the instrumentation test after the assertion fix. Suggested command from `Android/src`: `./gradlew.bat :app:assembleShizukuDebugAndroidTest`. Run one command at a time and report the final result.


## Phase 5 consolidation acceptance addendum (planned; not executed)

Keep these checks in the consolidated validation checkpoint after implementation freezes. They supplement the existing chunk matrix; they are not permission to start device acceptance early.

- **P5-01 — Deterministic model bypass:** instrument/inject a counting optional-model factory and prove resolved catalog routes and ambiguous routes make zero factory calls; unsupported requests may reach model interpretation only through the documented lazy path.
- **P5-02 — Route/provider parity:** run `NativeCommandCatalogTest` and confirm the exact 33 operation-ID → provider-tool/operation map, prompt resolution, and catalog uniqueness.
- **P5-03 — Result durability:** execute a deterministic fake/native operation, confirm the authoritative ToolResult event precedes terminal response, and restore persisted history to verify call ID, tool, session, user-turn, outcome, structured facts and raw output remain exact.
- **P5-04 — Interruption boundary:** exercise model failure/cancellation after successful provider execution; verify the immediately persisted tool result survives. Separately record the residual case where process death/cancellation occurs before the ToolResult event is consumed; current implementation has no operation journal.
- **P5-05 — Provider-policy parity:** verify approved mutations/sensitive reads use their original scoped approval/permission path, denial/timeout does not execute, and backend/provider unavailable does not substitute another owner.
- **P5-06 — Dynamic legacy inventory:** capture active MCP/skill/JS/intent tool names and collisions from runtime diagnostics; compare with merged registry coverage. Static tests must not claim an exhaustive live provider set.
- **P5-07 — UI path retention:** confirm Native commands remains Agent Chat-only and routes through normal submission; Standard Chat/AICore and specialized SAF/Accessibility/media/share/artifact/management workflows remain available.

Owner-directed sequencing remains: finish source implementation first, then execute the agreed local test/build/instrumentation and staged S21 acceptance. Do not uninstall, clear data, delete models, or reset Termux/Shizuku as a routine prerequisite.


## Phase 5 implementation exit handoff

Source implementation and review for Phase 5 is complete enough to hand off to validation. The acceptance addendum remains **not executed**. Specifically, runtime counting-factory integration for deterministic/ambiguous model bypass remains an acceptance gap, and immediate ToolResult history persistence narrows but does not eliminate process-death risk before event delivery. Run the addendum during the separately authorized local validation/device acceptance phase; do not claim pass status in advance.


## Current-head source audit remediation (2026-11-30)

A code review of the current stacked implementation PR (#65) covered its 35 changed files across deterministic routing/execution, model-session boundary, native/legacy inventory, authoritative-result UI/persistence, tests, and phase documentation. The audit was source-only; no current-head build, test, APK, instrumentation, or device run was performed.

- **UI instrumentation stale assumptions fixed:** the native command panel now has 33 catalog entries, while two tests hard-coded the old count of 2. Both assertions now use the catalog size. The callback test now reopens the panel after its first selection because selection collapses it. The test imports the catalog symbol explicitly.
- **Fact-renderer resilience added:** authoritative structured-fact display is capped at 128 rows, 12 nesting levels, and 512 characters per string/path. It emits explicit omission markers and preserves numeric lexemes. Regression tests cover row, depth, and string limits.
- **Still required:** compile/run these edits; rerun the full unit-test suite and instrumentation APK compile. Earlier local test evidence on a previous code head included conversation-switch test failures involving Android `Log` mocking and `Dispatchers.Unconfined`; those are not considered resolved until retested on the current head.
- **Acceptance gap retained:** runtime integration evidence using a counting optional-model factory to prove deterministic and ambiguous requests make zero model-factory calls is still pending. The documented provider/event-to-persistence interruption window is not a durable operation journal.


### AICore fallback routing audit note (2026-11-30)

Source inspection found that `NativeAgentRuntimeExecutor.executeStream` delegates immediately to the legacy fallback when `usingFallback` is true, before deterministic intent resolution. The native command panel is rendered for Agent Chat without model-backend gating. Therefore, **if an AICore model is selectable in Agent Chat**, suggestion prompts will not take the deterministic dispatcher and may instead be interpreted by the fallback model. Approval/provider protections remain in that fallback path, but the panel's deterministic guarantee is not met. This is an unresolved architecture/UX compatibility gap: consolidated acceptance must verify model eligibility and either route deterministic dispatch before the fallback branch or clearly disable/hide deterministic suggestions for AICore. Do not assume AICore is excluded without checking the model picker/runtime.


## Current local test failures — remediation tracker (2026-11-30)

**Status:** Source remediations committed; local validation remains pending. Initial failing run: 496 tests, 6 failures. This is separate from Native Commands UI acceptance.

- [x] **R1 — Built-in instruction prompt budget:** compacted redundant wording while preserving all critical boundary assertions. Simulated trimIndent measurement is 2,417 characters (limit 2,500); unit test still must be run locally.
- [x] **R2 — Hidden-tool enforcement test:** updated the test assertion to match the executor's actual rejection message ("not currently allowed for this request"). It continues to verify hidden provider execution count is zero; no authorization code was weakened.
- [x] **R3 — Deterministic wake-lock acquisition:** broadened bounded parameterized patterns to accept device/phone and app-wake-lock phrasing. Duration remains 1–300 seconds converted to milliseconds. Added regression cases; local test pending.
- [x] **R4 — Resolver architecture correction:** removed phrase-specific battery paraphrases from deterministic routing. Canonical battery commands remain; conversational paraphrases return Unsupported for model interpretation. Regression coverage was updated; local test pending.
- [x] **R5 — Malformed native tool-marker fixture:** registered the mandatory core tools in the full test registry and projected the core schemas; retained malformed-marker rejection and zero-provider-dispatch assertions.
- [x] **R6 — Channel-only output fixture:** likewise supplied the required core registry and core visibility; retained channel-only output rejection and zero-provider-dispatch assertion.

**Validation gate PASS (2026-12-01):** Brian confirmed `BUILD SUCCESSFUL` for the Termux package tests (`:app:testShizukuDebugUnitTest --tests "com.google.ai.edge.gallery.termux.*"`), the complete `:app:testShizukuDebugUnitTest` suite, `:app:assembleShizukuDebug`, and `:app:assembleShizukuDebugAndroidTest`. The instrumentation-test APK compiled successfully; instrumentation tests were not run on-device. R1–R6 local JVM validation gate is satisfied on the tested revision. This is not device acceptance. The next device-facing roadmap activity remains the Native Commands chooser checks, one case at a time, subject to owner readiness and phone thermal state.

**Remediation commits on this branch:**
- Roadmap tracking: 654f083ca9566da6081590fae9bd639b0dea6a29
- Fixture core registry: 51617d5453948b6801842fb5e4d4334af879cc83; 6d62050a8aab2cc6577ff4b4784aaaeac06be1b9
- Hidden-tool test contract: 8cab6b814da3bbff2e777342ecb9740ed1d28f8d
- Resolver aliases + tests: bc11490edb9e64566b528a735195cf05229c70b1; 3a25a5412413c1ab415c8ec0700654fb6891d451
- Resolver natural-language boundary correction: f6b6fa63cc368bf733ff0dc93e42cd39a0b1678e; 02eddaf411eb1c206ff4d7701d81a7125865ff80; 37705267c212d5df3f81686adbf2ef6b73a9fdcf
- Prompt compaction: 32ec11ceed84920ac6961e9222552ff84b860876; 192542411d1b2614d9f38154744cea0fa069b9fc; d915f62dcd62d5fb069511b3dd177767ae44ae40; 42c05db48cc820e9aabf93965d440b400f14a3e3; bbb66a3e22bbd1cc30d474ad5db5765465f50bc8


## Natural-language resolver boundary (2026-11-30)

- Do not grow the deterministic resolver into a phrasebook of conversational paraphrases. Exact aliases are limited to canonical commands/labels; natural-language variations and contextual intent belong to the model.
- Deterministic code validates operation identity, argument types, bounds, permissions/approval, and fail-closed behavior. Bounded parameter extraction may remain for narrowly defined command forms where needed to validate a value (for example, a duration with a hard range); it must not be mistaken for general language understanding.
- For battery status, keep only canonical aliases (battery, battery status, battery level, battery percentage). Conversational variations such as “What’s the battery like?” and “How much juice is left?” must not be added as resolver aliases; they remain eligible for model interpretation.
- Tests should validate canonical dispatch, parameter bounds, and that conversational paraphrases are unsupported by the deterministic resolver—not maintain a growing list of phrases the resolver must recognize.
- This is an architectural policy, not a claim that every conversational request has already been proven to route successfully through the model. Local tests and device behavior still need validation.

## Local coding-agent and Gradle validation workflow (2026-12-04)

**Owner-directed collaboration:** Cocochat is the task lead/reviewer. Brian relays bounded prompts and command requests to the local DeepAI Code agent and pastes its complete outputs back into this conversation. Cocochat supplies the next exact prompt/command, interprets results, checks scope and diffs, and updates this roadmap. DeepAI Code is the local execution environment, not the source of truth for acceptance. Do not ask Brian to independently devise agent instructions.

**Change-control rules:**
- Start with read-only inspection/reproduction. Do not edit production code, Gradle configuration, tests, or roadmap without an explicit scoped instruction from Cocochat.
- For any proposed edit, report exact files and rationale first; preserve approval/security/provider boundaries and existing user data. No broad refactors or unrelated cleanup.
- Run one Gradle command at a time and return the full command, working directory, exit code, and relevant complete output. Do not infer success from partial logs.
- After an edit, show the complete diff and run only the narrowest relevant Gradle regression first. Expand to the agreed suite only after that passes.
- Keep local Gradle/device validation distinct from CI and from model-mediated behavior. A test APK compile is not an instrumentation execution; a JVM fake-transport test is not live process cleanup acceptance.
- The Android MCP repository's validation scope is Gradle/Android: targeted JVM unit tests, broader JVM unit tests at agreed checkpoints, Android instrumentation APK compilation, connected instrumentation tests on the S21, and debug APK assembly/install/device acceptance as appropriate. **Pester tests in the separate Wintainium repository are out of scope for this Android MCP workstream** and must not be included in its test gate unless a future explicit cross-repository dependency is identified.

### Protobuf/AGP 9 investigation (2026-12-04)

**Reported local configuration:** AGP 9.0.1, Kotlin 2.4.0, Protobuf Gradle plugin 0.10.1 in `Android/src/gradle/libs.versions.toml`; app applies the version-catalog alias. The earlier exception originated in `app/build.gradle.kts` while applying Protobuf and reported `No such property: sourceSets for class: java.lang.String`, with stack at `ProtobufAndroidSupport.configure`.

**DeepAI Code read-only findings relayed by Brian (not yet independently reproduced in this conversation):**
- The current `:app:buildEnvironment` resolves Protobuf plugin 0.10.1, not 0.10.0.
- `:app:help` succeeds in that environment.
- Protobuf 0.10.0's Android support accesses `project.android.sourceSets`; 0.10.1 uses `CommonExtension.sourceSets`, avoiding the dynamic Android extension lookup implicated by the exception.
- The local Gradle cache containing 0.10.0 does not prove that Gradle selected it.
- No source/configuration changes were made during that read-only investigation.
- `android.newDsl=false` is a documented AGP 9 migration opt-out and was discussed as a temporary A/B diagnostic only. **Do not add it to project configuration unless the exact failure is reproduced and the experiment is explicitly approved.**

**Next diagnostic gate:** From `C:\Users\bvell\Downloads\gallery\Android\src`, run one command at a time:
1. `.\gradlew.bat --stop`
2. `.\gradlew.bat :app:buildEnvironment :app:help --stacktrace --info`
Capture the resolved Protobuf version and both task outcomes. If these pass with 0.10.1, retry the original connected instrumentation task using a quoted PowerShell project property:
`.\gradlew.bat :app:connectedShizukuDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.google.ai.edge.gallery.agent.coordinator.TermuxShellRuntimeInstrumentedTest"`
Do not change Gradle configuration merely because a prior invocation failed. If the exact connected task still fails during plugin application, capture the full stack and resolved classpath before considering any A/B configuration experiment.

### Test-scope decision
- Android MCP: **Gradle tests/builds only** for repository-level validation, plus explicitly planned Android/S21 acceptance. Keep the focused test command narrow and run one command at a time.
- Wintainium: Pester tests belong to that separate PowerShell project and are not part of this Android MCP roadmap or its pass criteria.

### T01-07 timeout status clarification
The 2026-12-04 Gemma-mediated attempt requested `timeout_ms=2000`, but the structured tool call contained `timeout_ms=200`. This is evidence of model-generated argument fidelity failure, not evidence that the app/runtime shortened a supplied 2,000 ms timeout. The app-side JVM test verifies exact 2,000 ms propagation through the tool and Termux transport adapter using a fake executor. The model-free Android instrumentation test subsequently passed on the S21; see the result record below. Keep model argument-generation evaluation separate from runtime timeout acceptance.


### DeepAI local Gradle diagnostic — Protobuf resolution (2026-12-04)

**Status: diagnostic PASS; original failure not reproduced.** Brian relayed a read-only DeepAI Code run from local repository `C:\\Users\\bvell\\Downloads\\gallery`, Gradle project `Android\\src`.

- Branch: `phase-10j-authoritative-ui-and-model-baseline`
- Local HEAD: `287b5bb4a6224a13313b7a9efb33e878991c80d5`
- Local working tree: clean; DeepAI reports local branch is one commit ahead of its tracking branch.
- Version catalog: AGP 9.0.1, Kotlin 2.4.0, Protobuf Gradle plugin 0.10.1.
- Wrapper: Gradle 9.2.1; runtime JDK: JetBrains JDK 25.0.4.
- `.\gradlew.bat --stop`: exit 0; one daemon stopped.
- `.\gradlew.bat :app:buildEnvironment :app:help --stacktrace --info`: exit 0; BUILD SUCCESSFUL in 13s; 2 actionable tasks executed.
- Plugin resolution explicitly selected `com.google.protobuf:0.10.1`; build environment resolved `com.google.protobuf:protobuf-gradle-plugin:0.10.1`.
- `protobuf-java:4.34.0` appeared as a separate OSS-license/runtime dependency and is not the Gradle plugin version.
- No Protobuf exception or stack trace occurred. Only Java restricted-native-access warnings were reported.
- DeepAI confirms no project files were changed. Gradle daemon was stopped and then restarted normally by the subsequent build.

**Interpretation:** the previously reported `No such property: sourceSets for class: java.lang.String` failure is not reproducible in this checkout with the currently resolved plugin. Do not add `android.newDsl=false`, downgrade/upgrade plugin versions, or otherwise alter Gradle configuration on this evidence.

**Historical next-test note (superseded):** the focused S21 connected instrumentation task described here was subsequently run; its initial SKIPPED result and later executed PASS are recorded below. The original task invocation was:
`.\gradlew.bat :app:connectedShizukuDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.google.ai.edge.gallery.agent.coordinator.TermuxShellRuntimeInstrumentedTest"`
The instruction not to change source/configuration pre-emptively remains applicable if the unrelated Protobuf resolution failure recurs.


### T01-07 first connected instrumentation attempt — SKIPPED (2026-12-04; superseded by later PASS)

Brian relayed the local DeepAI Code execution report for:
` :app:connectedShizukuDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.google.ai.edge.gallery.agent.coordinator.TermuxShellRuntimeInstrumentedTest" `
from `Android/src`.

- Gradle exit code 0; connected to Samsung SM-G991U, Android 15.
- Gradle reached `:app:connectedShizukuDebugAndroidTest`; the named instrumentation class/method was discovered and scheduled.
- Instrumentation output: `modelFreeTwoSecondTimeoutStopsBothProcessGroupsAndRemovesSupervisorDirectory[SM-G991U - 15] SKIPPED`.
- No assertion failure or exception; method body did not execute. Therefore this is **not a T01-07 PASS** and supplies no runtime timeout/cleanup evidence.
- Gradle did not surface the skip reason in the supplied output.
- Source audit of the test confirms two JUnit assumption gates before any runtime setup: Termux package `com.termux` must be installed, and `com.termux.permission.RUN_COMMAND` must be granted. The skip could be either condition; the current report does not distinguish them.
- The test body, if entered, constructs the real `TermuxRunCommandClient`, dispatches a model-free `execute_shell` invocation with explicit `timeout_ms=2000`, and verifies timeout outcome, process-group termination, and supervisor-directory removal.
- AGP emitted a warning that it was tested through compile SDK 36.1 while the project uses 37.0. This did not fail the task and is not established as the cause of the JUnit skip.
- DeepAI reports no source/test/Gradle configuration edits. Gradle may have updated generated build outputs under `app/build`; no claim of a wholly untouched filesystem is made.

**Historical follow-up at the time:** identify which assumption gate caused the skip by checking the connected device's installed Termux package and granted `RUN_COMMAND` permission (read-only ADB/package inspection). Do not weaken/remove the assumptions or alter production permissions to force a pass. This skipped attempt is superseded by the later executed PASS below; its skip reason remains unrecorded.

### T01-07 model-free Android instrumentation — PASS (2026-12-04)

- Exact test: `TermuxShellRuntimeInstrumentedTest.modelFreeTwoSecondTimeoutStopsBothProcessGroupsAndRemovesSupervisorDirectory`.
- Device: Samsung Galaxy S21, model `SM-G991U`, Android 15 (instrumentation device label `SM-G991U - 15`), Shizuku flavor.
- XML evidence: `Android/src/app/build/outputs/androidTest-results/connected/debug/flavors/shizuku/TEST-SM-G991U - 15-_app-shizuku.xml`; timestamp `2026-12-04 19:32:57.632 -0500` (XML timestamp `2026-12-05T00:32:57`). Suite totals: `tests=1`, `failures=0`, `errors=0`, `skipped=0`; testcase duration `3.065s`, suite duration `4.97s`.
- Result: **PASS**. The test supplied fixed `timeout_ms=2000` directly to the registered tool runtime (no model inference), and asserted `TIMED_OUT`, unsuccessful result, timeout details, no unconfirmed-termination flag, and exit code `-1` or `124`. It captured distinct supervisor and GNU `timeout` process-group IDs, independently verified both groups were stopped (`STOPPED|STOPPED`), and verified the supervisor directory was removed (`REMOVED`).
- The earlier 2026-12-04 SKIPPED attempt remains above as historical evidence only; this executed result supersedes it. The model-generated `timeout_ms=200` discrepancy remains separate Chunk 02 tool-argument fidelity evidence. This T01-07 result does not close Chunk 01.


### Chunk 01 — S21 Device-tier instrumentation run (2026-12-04 23:04:32 -0500)

**Run ID:** `20261204-230432-chunk-01-pending-device-5658d386`  
**Branch / commit:** `phase-10j-authoritative-ui-and-model-baseline` / `52d8c25b6b58f905836c05befb856203201bd65e`  
**Worktree:** clean (0 entries)  
**Device:** Samsung Galaxy S21 `SM-G991U`, Android 15 / API 35, `arm64-v8a`, build `AP3A.240905.015.A2`  
**Variant:** `shizukuDebug`

**S21 instrumentation results reported by the runner:**

| Case | Instrumented method | Runner result |
|---|---|---|
| T01-05 | `TermuxShellRuntimeInstrumentedTest.modelFreeArgumentQuotingAndEmptyArgumentRoundTripsThroughTermux` | **PASS** |
| T01-06 | `TermuxShellRuntimeInstrumentedTest.modelFreeOutputContractPreservesStreamsExitCodeAndCombinedBudget` | **PASS** |
| T01-08 | `TermuxShellRuntimeInstrumentedTest.modelFreeCancellationStopsBothProcessGroupsAndRemovesSupervisorDirectory` | **PASS** |
| T01-09 | `TermuxShellRuntimeInstrumentedTest.modelFreeRepeatedExecutionCleansProcessesDescriptorsAndSupervisorDirectories` | **PASS** |

The runner summary reports four S21 methods PASS. This is model-free instrumentation; no Gemma/model inference was involved. The summary labels the individual S21 evidence as pending, so retain the runner's PASS results while requiring inspection/retention of the raw instrumentation XML before treating the evidence package as fully reviewed.

**Coverage not executed in this run:**

- PC methods: `NOT EXECUTED=8`, explicitly excluded by `-Tier Device`.
- Numbered cases: `NOT EXECUTED=4`; the runner did not aggregate/execute the numbered-case layer in this invocation.
- Supplementary tests: none.
- T01-05, T01-06, T01-08, and T01-09 therefore have S21 method-level PASS reports, but their PC-side methods remain unexecuted. Do not mark the numbered cases or overall chunk complete.

**Preflight and device safety:**

- Online S21 and installed user-0 Shizuku Gallery package verified.
- Termux package and `RUN_COMMAND` grant verified.
- External-app configuration and utilities were checked in-band by the existing transport; no configuration or permission changes were made.
- The installed Gallery APK was byte-identical to the built Shizuku debug target at runner preflight.
- Earlier safe recovery from the runner's APK-hash gate: the owner-approved `adb install -r` in-place update succeeded after confirming the built and installed APK signing-certificate SHA-256 fingerprints matched (`ad74215cfa10f3c8d9d99bca96512d52eb26abb83a379c7e479e3af26d0853e4)). Package ID and version also matched (`com.google.aiedge.gallery.shizuku`, versionName `1.0.23`, versionCode `52`). No uninstall, app-data clear, model deletion, or permission modification occurred.

**Commands and execution:**

Working directory: `Android/src`.

- `.\gradlew.bat :app:assembleShizukuDebug :app:assembleShizukuDebugAndroidTest --console=plain --no-configuration-cache` — exit 0, 3.914s.
- `device-install-test-apk` — exit 0, 0.527s.
- `device-instrumentation` — exit 0, 26.292s.

**Evidence directory:**  
`C:\Users\bvell\Downloads\gallery\Android\build\reports\android-mcp-runs\20261204-230432-chunk-01-pending-device-5658d386`

**Overall runner assessment:** coverage incomplete; do not close the roadmap chunk. Runner exit code 2; `AllowIncomplete=False`.

**Disposition:** Record the four reported S21 instrumentation methods as PASS at the runner-summary level. Keep Chunk 01 OPEN. Next, inspect the run's raw instrumentation XML and per-method evidence, then execute the omitted PC/JVM and numbered-case coverage through their appropriate runner tier(s). Do not conflate Device-tier exclusions with failures, and do not claim full Chunk 01 acceptance until all exit criteria are met.


### Chunk 01 — PC/JVM tier run and numbered-case reconciliation (2026-12-04)

**Run ID:** `20261204-214346-chunk-01-f7a6826c`  
**Timestamp:** 2026-12-04 21:43:46 -0500  
**Branch / commit:** `phase-10j-authoritative-ui-and-model-baseline` / `f529e666e9423e0c3ff67a75ddf106b69b1f2090`  
**Result:** 23/23 selected PC methods **PASS**; Gradle exit 0 (6.688s); no ADB/device instrumentation was run in this tier. Runner overall exit 2 because coverage was intentionally incomplete (`AllowIncomplete=False`), not because the 23 PC methods failed. The summary reported zero runner errors, evidence errors, and unexpected tests. Every selected method had fresh JUnit XML PASS evidence under the run's `pc-xml/TEST-*.xml` directory.

**Relevant per-case PC/JVM coverage:**

| Case | PC/JVM method coverage | Result |
|---|---:|---|
| T01-05 | 2 methods | PASS |
| T01-06 | 4 methods | PASS |
| T01-08 | 1 method: `UnifiedShellExecutionTest#transportCancellationPropagatesWithoutTryingAnotherBackend` | PASS |
| T01-09 | 1 method: `TermuxSupervisorTerminationCommandTest#terminationTargetsTimeoutAndSupervisorProcessGroups` | PASS |

The PC run also executed the remaining selected methods for the other Chunk 01 shell cases; all 23 selected methods passed. The shared method `approvedRequestRoutesOnlyToTheSelectedBackend` was executed once and mapped to both T01-01 and T01-02. T01-07's Android instrumentation method was excluded by the PC tier, as expected.

**Numbered-case classification in that PC run (historical classification at that time):** 7 cases HYBRID ACCEPTANCE REQUIRED (T01-01–T01-04 and T01-10–T01-12); 1 case NOT EXECUTED in PC tier (T01-07, whose device-specific test was handled separately); 4 cases NOT IMPLEMENTED at that time (T01-05, T01-06, T01-08, T01-09). The four NOT IMPLEMENTED classifications are now superseded by the PC/JVM PASS above plus the later S21 instrumentation PASS in run `20261204-230432-chunk-01-pending-device-5658d386`.

**Evidence directory:** `Android/build/reports/android-mcp-runs/20261204-214346-chunk-01-f7a6826c`. The user-provided summary JSON and per-class JUnit XML were reviewed in the prior conversation; all 23 selected methods reported PASS. No S21 tests were selected or run in this PC-tier invocation.

### Chunk 01 — Earlier S21 attempt superseded by subsequent passing run (2026-12-04 22:36:44 -0500)

**Run ID:** `20261204-223644-chunk-01-pending-device-94d7292f`  
**Commit:** `1e007321868e9a9f815914beeac6ddfdd7955ec2`  
**Device:** Samsung Galaxy S21 `SM-G991U`, Android 15 / API 35, `arm64-v8a`.

- S21 instrumentation: 3 PASS, 1 FAIL. T01-05 failed in `TermuxShellRuntimeInstrumentedTest.modelFreeArgumentQuotingAndEmptyArgumentRoundTripsThroughTermux`; T01-06, T01-08, and T01-09 passed.
- Failure was limited to the UTF-8 output-truncation assertion: implementation compared Kotlin UTF-16 `String.length` against a byte budget. Argument quoting assertions passed. This exposed a Unicode byte-counting defect, not an argument-escaping failure.
- Fix committed as `8675405d97faabb2980b09703f6bf4b3bd51dfe0`: truncation detection now compares UTF-8 encoded byte counts for stdout/stderr. Follow-up assertion clarity commit: `52d8c25b6b58f905836c05befb856203201bd65e`.
- This failed attempt is historical and superseded by the later 23:04 S21 run, which reports T01-05 PASS along with the other three methods. Do not count this as a current failure, but retain it as the regression that motivated the Unicode fix.
- Evidence directory: `Android/build/reports/android-mcp-runs/20261204-223644-chunk-01-pending-device-94d7292f`. Instrumentation exit 0; overall runner exit 1 due the single failed test.

### Chunk 01 — Current method-level coverage and remaining runner gap (reconciled 2026-12-05)

For T01-05, T01-06, T01-08, and T01-09, the evidence now comprises both PC/JVM PASS and S21 model-free instrumentation PASS. Do **not** rerun those same methods merely because the 23:04 Device-tier runner reports `Numbered cases: NOT EXECUTED=4`: the Device-tier summary explicitly says it excluded the PC methods, and the earlier PC-tier run already executed them. The remaining work is to reconcile the runner's numbered-case projection/aggregation so it recognizes the existing per-method evidence, inspect and retain the exact raw S21 instrumentation XML for the 23:04 run, and perform the owner/device acceptance still required for the seven hybrid cases. T01-07 has its own S21 model-free instrumentation PASS recorded above; it is not a missing PC-side runtime test.

**Important distinction:** method execution coverage and numbered-case acceptance status are separate layers. The 23 PC/JVM methods and four S21 methods have passed at their respective layers; that does not automatically close all 12 numbered acceptance cases, because seven still require hybrid/owner acceptance and the runner's numbered-case aggregation must be corrected/reconciled. Keep Chunk 01 OPEN until those remaining conditions are satisfied.


### Chunk 01 — Cross-run evidence aggregation implementation (2026-12-05)

A source audit found that the exact-method prior-run importer was already present, but it did not provide a way to aggregate **all** tiers without executing one of them again. In addition, the importer only targeted tier-excluded rows, so selecting `-Tier All` left no eligible import targets. This was the remaining implementation gap.

**Implemented:** `Invoke-AndroidMcpTests.ps1` now supports `-AggregateOnly`. Use it with `-Tier All` and one or more `-PriorRunDirectory` values to build a combined case result entirely from earlier runs. It imports into all selected method rows, re-reads and validates each raw JUnit XML / AndroidJUnitRunner stream, rejects duplicate method evidence, and leaves any method without verified evidence as `NOT EXECUTED`. The summary JSON records `aggregationOnly=true`. This mode does not invoke Gradle, ADB, APK installation, or the phone. Normal `-PriorRunDirectory` behavior remains unchanged: it fills only the tier excluded by the current run and then executes the selected tier.

**Compatibility is intentionally strict:** every source run and the current checkout must have the same branch, exact commit, clean worktree, schema and build variant. A method result from a different production-code revision must not be credited to the current revision merely because its test name is unchanged.

**Disposition of the historical Chunk 01 runs:** the PC/JVM run `20261204-214346-chunk-01-f7a6826c` is at commit `f529e666e9423e0c3ff67a75ddf106b69b1f2090`; the later S21 run `20261204-230432-chunk-01-pending-device-5658d386` is at `52d8c25b6b58f905836c05befb856203201bd65e`. GitHub comparison shows 11 intervening commits and changes to `TermuxRunCommandClient.kt` (production transport code) as well as the instrumentation test, manifest and runner. These two historical runs therefore **must not** be combined as if they tested one identical build. The importer is correct to reject them. No evidence has been silently promoted and no device test was rerun as part of this code/documentation change.

For future tier-separated runs, keep the branch and worktree clean at one exact commit, run PC and Device tiers at that commit, then aggregate with:

```powershell
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 01 -AggregateOnly -PriorRunDirectory '<PC-run-directory>','<S21-run-directory>'
```

The aggregate summary is the combined method/case projection; it does not waive owner acceptance or real-Gemma requirements. Chunk 01 remains OPEN. The 23:04 S21 raw instrumentation stream still needs local inspection/retention, and the seven hybrid cases T01-01–T01-04 and T01-10–T01-12 still require their documented owner/device acceptance.

### Chunk 02 — PC/JVM execution run (2026-12-04 22:16:12 -0500)

**Run ID:** `20261204-221612-chunk-02-f9625d28`  
**Branch / commit:** `phase-10j-authoritative-ui-and-model-baseline` / `1e007321868e9a9f815914beeac6ddfdd7955ec2`  
**Variant:** `shizukuDebug`  
**Tier:** PC/JVM only; no S21 instrumentation or device probes.

- **31/31 selected PC/JVM methods PASS.** Gradle exit code 0.
- Overall runner exit code 2 because coverage was incomplete (`AllowIncomplete=False`), not because a selected method failed.
- The runner classified **6 cases as HYBRID ACCEPTANCE REQUIRED** and **9 cases as NOT IMPLEMENTED** in this invocation.
- No Gemma/model-mediated tests, S21 tests, device probes, or owner acceptance were performed in this run. No supplementary evidence was reported.
- Evidence directory: `Android/build/reports/android-mcp-runs/20261204-221612-chunk-02-f9625d28` (local absolute path: `C:\\Users\\bvell\\Downloads\\gallery\\Android\\build\\reports\\android-mcp-runs\\20261204-221612-chunk-02-f9625d28`). The run directory contains `pc.init.gradle`; inspect/retain the run's `summary.json` and per-method `pc-xml/TEST-*.xml` as the authoritative detailed evidence if further case-level mapping is needed.

**Disposition:** Record the 31 PC/JVM method results as PASS only. Chunk 02 remains OPEN. The six hybrid cases still require their specified device/model/owner acceptance, and the nine NOT IMPLEMENTED cases require the missing test or an explicit, evidence-backed N/A/limitation decision. Do not interpret this PC-only batch as Gemma or device acceptance.


### Chunk 02 — PC-first execution reconciliation (2026-12-05)

**Agreed Chunk-by-Chunk execution contract:** finish the entire PC phase for the current chunk first: run every mapped PC/JVM method, including supplementary cases, then inspect method-level evidence and resolve failures or missing coverage. Only after that PC phase is complete may we run that same chunk's S21 instrumentation and real-Gemma/visual/owner acceptance. Brian manually confirms device observations; record the exact prompts/actions, actual results, build/commit, run IDs, and evidence in this roadmap. Close the current chunk before starting the next. Do not repeat methods with valid exact-method evidence. The runner commands or Gemma prompts will be supplied one actionable batch at a time; a dry-run precedes an automated batch where applicable.

**Manifest completion gates:** every case now carries an explicit `automationClass` and `completionGate`. `AUTOMATED` requires all mapped PC/instrumentation methods to pass; `HYBRID` requires those passes plus owner-confirmed real-device/model acceptance; `NOT IMPLEMENTED` means mapped coverage is absent or incomplete. `BLOCKED` is a runtime prerequisite outcome. `OWNER ACCEPTED` is never inferred by the runner; it is recorded only after Brian explicitly confirms the remaining acceptance. Method-level PASS/FAIL remains distinct from case-level completion.

**Chunk 02 PC inventory:** the 15 core cases contain 31 unique PC/JVM methods. The recorded run `20261204-221612-chunk-02-f9625d28` passed all 31/31 at commit `1e007321868e9a9f815914beeac6ddfdd7955ec2`. At the initial reconciliation the branch was 11 commits ahead; this classification/runner/documentation update adds four more commits. Across the full 15-commit diff, no mapped Chunk 02 PC test source changed; the other changes are runner/manifest/documentation bookkeeping and two Termux-specific files. Preserve the 31 exact-method PASS results and do not rerun them solely to refresh the commit.

The 20 supplementary Chunk 02 cases add **16 unique PC/JVM methods** not covered by that 31-method run. Run these nine supplementary case IDs in the PC tier; explicit `-TestId` selection includes supplementary cases without `-IncludeSupplementary`:

```powershell
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -TestId P5-01,P5-02,P5-03,P5-05,M6-06,M6-07,M6-08,GEMMA-TOKEN-BUDGET,AGENT-COMPACTION -Tier PC -DryRun
```

After reviewing the exact 16-method plan, execute the same command without `-DryRun`. Retain its run ID, commit, per-method JUnit XML, and summary. Once those 16 pass, all 47 unique Chunk 02 PC/JVM methods (core plus supplementary) have PC evidence. Only then begin Chunk 02 S21 instrumentation and real-Gemma/owner acceptance. No S21 test is authorized by this PC-only step.


### Cloud provider runtime integration — architecture audit (2026-12-05)

**Current finding:** Cloud catalog and inference contracts/adapters exist, but no cloud model is yet wired into Gallery's chat or Agent runtime. The current adapters return structured tool calls only; this is not equivalent to Android MCP access and must not be reported as integrated.

**Verified native execution path:** NativeAgentRuntimeExecutor already builds the authoritative AgentRuntimeToolSet (native capability groups, shell router, Termux API, media/accessibility, document tree, artifact generation, and legacy Gallery tool providers). It passes the complete registry to AgentCoordinator, whose model-neutral AgentModel interface returns structured requests while AgentToolExecutor is the sole tool executor. The coordinator validates call IDs, rejects duplicates, dispatches through the registry, records authoritative results, and feeds tool results back to the model. Deterministic intent dispatch occurs before model inference. This is the correct shared path for Gemma and cloud models; preserve it rather than creating cloud-specific Android APIs or dispatchers.

**Blocking type/lifecycle boundary:** AgentRuntimeConfig.model is currently a non-null local Model; NativeAgentRuntimeExecutor.initialize, cleanup, and ensureAgentModel assume local model lifecycle, including LiteRT initialization. LlmChatViewModel and ChatView also pass local Model through response generation, while Agent Chat subclasses the same view model. A cloud adapter must not be attached by fabricating a local Model or invoking runtimeHelper/LiteRT initialization. Introduce a provider-neutral selected-chat-model/execution context and explicit local/cloud lifecycle branches before connecting the UI.

**Next implementation sequence (supersedes any assumption that the existing adapter alone completes C3):**
1. Define a provider-neutral runtime selection and lifecycle contract that carries either the existing local Model or a CloudModel without synthetic local records.
2. Implement a cloud AgentModel adapter over CloudInferenceSource that translates provider function calls into the existing AgentModelResponse contract. Feed the same native tool registry/schema projection into provider requests; all returned calls must still execute only through AgentCoordinator/AgentToolExecutor.
3. Add bounded cloud tool-call round-trip tests proving native registry dispatch, argument validation, duplicate-call rejection, authoritative result feedback, deterministic-command precedence, cancellation, and provider-failure behavior. No Android operation may be executed directly by the provider adapter.
4. Connect the provider-neutral execution context to Standard Chat and Agent Chat, preserving local Gemma behavior and keeping cloud selection in the shared pre-chat model selector.
5. Implement true streaming/cancellation/error normalization and multimodal compatibility before declaring provider inference complete. The current Gemini/OpenRouter adapters explicitly reject streaming and must not be presented as production-complete.

**Status at audit:** No runtime/UI code changed in this audit. No build, tests, live provider requests, API-key setup, S21 install, permissions, or device operations were performed. C3/runtime integration remains NOT IMPLEMENTED until the above path is connected and tested.

### Cloud Agent adapter implementation checkpoint (2026-12-05)

**Implemented in source (PC/JVM verification pending):** Added CloudAgentModelAdapter, which implements the existing model-neutral AgentModel interface over CloudInferenceSource. It converts the visible AgentToolRegistry projection into provider function schemas, carries the Agent system instruction, maps prior assistant tool-call batches and tool results back into provider message history, parses returned arguments as JSON objects, and returns structured AgentModelResponse calls. It explicitly rejects unsupported function calling, malformed/non-object arguments, and multimodal/extra-context inputs that this first adapter cannot safely serialize; it does not silently drop those inputs.

**Safety/integration test coverage added (not yet executed):** CloudAgentModelAdapterTest covers (1) structured cloud tool requests are returned without executing a tool inside the adapter, (2) prior tool-call IDs and tool results are preserved in the next provider request, and (3) AgentCoordinator executes a cloud-requested operation exactly once through the supplied AgentToolRegistry and feeds its result back to the provider. These tests exercise the model-neutral coordinator contract; they do not yet prove the full NativeAgentRuntimeExecutor, Standard Chat, or Agent Chat wiring.

**Provider correction:** Gemini function-call IDs are now made unique per response part so two calls to the same function in one provider response do not collide solely because the function names match.

**Still blocking end-to-end use:** CloudAgentModelAdapter is not yet injected into NativeAgentRuntimeExecutor. AgentRuntimeConfig still requires a local Model and the current NativeAgentRuntimeExecutor initialization/cleanup path assumes LiteRT lifecycle. Do not use a placeholder/synthetic Model to bridge this gap. The next code stage is a real provider-neutral runtime selection/lifecycle contract, then explicit local-vs-cloud session construction in NativeAgentRuntimeExecutor, followed by shared pre-chat selection and Standard/Agent wiring.

**Known adapter limitations:** Gemini/OpenRouter transport still rejects streaming; cloud multimodal attachments and the existing runtime extraContext are fail-closed; provider quota/status display and first-use UI acknowledgement are not wired. These remain open and must not be marked complete.

**Verification:** No Gradle compile, JVM test, CI run, live API request, API-key setup, S21 install, permission change, or device operation was performed for this checkpoint. The new adapter and tests are source changes only. Local Gemma behavior has not been modified by this adapter commit.

### Cloud-compatible Agent executor — implementation checkpoint (2026-12-05)

**Implemented in source; compile and integration verification pending:**
- AgentRuntimeConfig now supports exactly one selected runtime identity: a local Model or a provider-native CloudModel. The existing local Model positional parameter and taskId ordering were preserved for source compatibility. It also carries an explicit Paid/Unknown first-use acknowledgement bit.
- NativeAgentRuntimeExecutor now has distinct local and cloud lifecycle branches. The local branch continues to initialize LiteRT through Model.runtimeHelper. The cloud branch deliberately skips LiteRT initialization and never fabricates a local Model. Both branches still build the same native AgentRuntimeToolSet and use the same AgentCoordinator with the complete app-side AgentToolRegistry.
- The cloud session factory seam is explicit on NativeAgentRuntimeExecutor. A CloudOptionalAgentModelSessionFactory now selects Gemini Developer or OpenRouter inference sources and returns a lifecycle-capable CloudAgentModelAdapter session.
- CloudAgentModelAdapter now implements OptionalAgentModelSession. It exposes only the active projected native tool schemas, supports capability-group expansion through AgentCapabilityGroups, preserves the existing AgentCoordinator tool-call/result round trip, and leaves execution to AgentToolExecutor. Session close does not close application-scoped HTTP clients or credentials; coroutine cancellation is owned by the executor.
- Cloud capability schema projection is based on the same native registry built by NativeAgentRuntimeExecutor. Capability activation only changes model-visible schemas; it does not grant Android permissions or approve operations.
- Cloud first-use pricing acknowledgement is passed from AgentRuntimeConfig into the provider request. Paid/Unknown requests remain blocked by the inference adapter unless that explicit flag is true.

**Important remaining integration blocker:** NativeAgentRuntimeExecutor currently accepts the cloud session factory as an optional constructor dependency, but its production construction/binding site has not yet been located and wired. Until that is done, the default executor path reports that no cloud agent session factory is configured. This checkpoint is therefore an executor architecture/lifecycle implementation, not proof that a selected cloud model can yet run on-device.

**Still outstanding:** Locate and update the production executor binding; update every AgentRuntimeConfig.model consumer for nullable local selection; connect cloud selection into the shared pre-chat model selector for Standard and Agent Chat; ensure Standard Chat uses the same native capability executor (not only Agent Chat); add cancellation, group activation, deterministic dispatch, native approval, and provider failure integration tests; implement true streaming and multimodal/extra-context serialization; add quota/pricing acknowledgement UI.

**Verification:** No Gradle compile, unit/instrumented tests, CI run, live provider request, API-key setup, S21 install, permission change, or device operation was performed for this checkpoint. Source changes must be treated as unverified until the PC test runner/build confirms them.

### Cloud runtime production executor wiring — implementation checkpoint (2026-12-05)

**Supersedes the earlier “production construction/binding site not located” blocker:**

- Located the actual production bindings: `AgentChatTaskModule.provideAgentChatExecutor` and `AgentExecutorModule.provideAiChatExecutor`.
- Wired `CloudOptionalAgentModelSessionFactory` into the Agent Chat executor provider. Hilt now supplies the Gemini Developer and OpenRouter inference sources through the factory's injected constructor.
- Changed the Standard Chat `@AiChatExecutor` binding from the standalone `DefaultAgentRuntimeExecutor` to `NativeAgentRuntimeExecutor`, using the same `AgentTools`, `AgentToolRegistry`, native capability providers, shell router, deterministic dispatcher, and `AgentCoordinator` path as Agent Chat. Its fallback remains the local `DefaultAgentRuntimeExecutor` for the existing AI Core path.
- Wired the same cloud session factory into the Standard Chat native executor. Both production chat executor bindings now explicitly provide the cloud factory; the executor's optional fallback remains only a defensive constructor default, not the production binding.
- Updated the legacy `DefaultAgentRuntimeExecutor` to require a non-null local model at its LiteRT boundary and use that local model for initialization and session reset. It cannot silently accept a cloud-only runtime config.

**Important scope distinction:** This completes source-level production executor injection for both chat qualifiers, not the full cloud chat feature. The UI and task initialization paths still select/pass `Model` objects; `ChatModelSelection` exists as a contract but is not yet connected to the shared pre-chat selector. The cloud adapter currently exposes the projected native capability registry; it does not yet expose all legacy skill/MCP tool-provider schemas. Conversation persistence/restoration is still coupled to local-model chat history, and cloud initial-history serialization needs a provider-neutral design. Paid/Unknown acknowledgement UI, OpenRouter quota UI, streaming, multimodal attachments, and `extraContext` serialization remain open.

**Next required work:** (1) refactor the shared pre-chat model picker and task launch contract to carry `ChatModelSelection.Local` or `ChatModelSelection.Cloud` without synthetic local Model objects; (2) decouple Standard/Agent chat history identity and reset/restore from LiteRT `Message`/Model lifecycle; (3) project supported legacy skills/MCP schemas where intended while preserving native-only execution authority; (4) add Hilt/runtime tests proving both qualifiers select the cloud factory and cloud requests never initialize LiteRT; (5) implement first-use pricing acknowledgement and quota display; (6) add provider streaming and multimodal support.

**Verification:** Source commits were made on `phase-10j-authoritative-ui-and-model-baseline`. No Gradle compile, JVM/instrumented tests, CI, live provider requests, API-key setup, S21 install, permission changes, or device operations were performed. Treat these changes as unverified until the PC build/test runner confirms them.


### Cloud runtime selection contract and shared pre-chat picker audit (2026-12-05)

**Additional source/test work:**
- Added JVM test coverage for constructing a cloud-only `AgentRuntimeConfig` with no local `Model`, and for rejecting a runtime config with neither local nor cloud selection. These tests are committed but have not been executed.
- Re-checked both production executor bindings after the wiring changes. The Standard Chat and Agent Chat qualifiers now each construct `NativeAgentRuntimeExecutor` and pass `CloudOptionalAgentModelSessionFactory`. The default LiteRT executor is retained only as the local fallback (including the existing AI Core path).

**The next UI boundary is now precisely identified:** the shared pre-chat selection flow is `SectionedModelSelectionScreen` → `TaskModelSelectionViewModel` → `onLaunch(Model)`. It currently launches only a local `Model`. After launch, `ChatView` reads `ModelManagerViewModel.selectedModel`, initializes/download-checks it, and supplies a `Model` to the chat view-model methods. Standard and Agent Chat both use this shared chat surface. The existing `ChatModelSelection.Local/Cloud` sealed contract is not yet consumed by this flow.

**Why the selector is not being patched with a superficial cloud dropdown:** downstream chat lifecycle, history identity, persistence, session restore, token/context compaction, attachment handling, and message rendering are still typed around local `Model` and LiteRT `Message`. Merely changing the picker callback would either fabricate a local Model (prohibited) or leave cloud selection unable to initialize and restore a conversation correctly. The next implementation must carry `ChatModelSelection` through the pre-chat launch contract and refactor the shared chat lifecycle/history key before enabling cloud models in the selector. This is required for both Standard and Agent Chat, not a post-selection chat-window action.

**Current remaining blockers:** provider-neutral chat history/persistence and lifecycle; shared pre-chat picker integration; first-use Paid/Unknown acknowledgement UI; legacy skills/MCP schema projection for cloud sessions; provider streaming; multimodal/extra-context support; OpenRouter quota display; and compile/JVM/instrumented verification.

**Verification status remains unchanged:** no Gradle build, tests, CI, provider network calls, credentials setup, or S21/device operations have been performed.


### Provider-neutral conversation identity and persistence foundation (2026-12-05)

**Implemented source groundwork:**
- Added `ChatModelIdentity(provider, modelId, displayName)` and a `ChatModelSelection.identity` conversion. Local models map to the reserved `local` provider key and existing Gallery model name; cloud models retain their exact provider key and canonical provider model ID. In-memory keys are provider-qualified (`provider:modelId`) to prevent same-ID collisions across providers.
- Extended `ChatSessionProto` compatibly with `model_provider` and `model_id` fields (new field numbers 7 and 8; existing fields unchanged). Legacy records remain readable and their original `original_model` field remains intact for display compatibility.
- Extended `LlmSessionManager.saveSessionHistory` with optional provider/model identity parameters. Existing callers remain source-compatible; the default manager preserves existing metadata when omitted and derives `local` identity from legacy local session configs when available.
- Added provider-neutral overloads to `ChatViewModel` for adding, reading, restoring, clearing, and removing messages by `ChatModelIdentity`, plus a persistence overload that writes provider and canonical model ID. Existing `Model`-based APIs remain intact for local Gallery tasks.
- Added `ChatModelIdentityTest` covering cloud identity mapping, provider-qualified key collision avoidance, and invalid blank identifiers.

**Not yet integrated into the live cloud chat lifecycle:** the current `LlmChatViewModelBase.generateResponse/resetSession/restoreSession` pipeline still accepts `Model`, uses LiteRT `Message` for stopped-turn seeding, and invokes model-specific context compaction/token-limit methods. `ChatView` still reads the selected local `Model` from `ModelManagerViewModel` and initializes/download-checks it. The new identity and persistence overloads are groundwork only; cloud requests are not yet launched through them and no cloud selector is exposed.

**Next implementation slice:** introduce a provider-neutral chat runtime/session interface for start/reset/restore/interrupt/stream events; adapt the current native executor to that contract while retaining LiteRT-specific session management behind the local implementation; route shared chat message state and history restore through `ChatModelIdentity`; then carry `ChatModelSelection` through the shared pre-chat launch contract. Context compaction and metrics must be capability-aware and unavailable for providers that do not expose those facilities, rather than faked.

**Verification:** source commits are on `phase-10j-authoritative-ui-and-model-baseline`. No Gradle compile, proto generation/build, JVM tests, instrumented tests, CI, provider network calls, API-key setup, or S21/device operations have been performed. These changes are not yet build-verified.


### Structured cloud transcript round-trip groundwork (2026-12-05)

**Implemented source work:**
- Extended chat-history protobuf with structured cloud transcript messages and tool-call records. Existing UI message history and session fields remain unchanged; the new transcript is a separate repeated field.
- Added `CloudConversationHistoryMapper` to round-trip role, content, tool-call ID/name, and structured assistant tool calls.
- Extended `LlmSessionManager.saveSessionHistory` and its default implementation to persist optional cloud transcript snapshots while preserving an existing transcript when older callers omit the field.
- Added `initialCloudMessages` to `AgentRuntimeConfig`, separate from LiteRT's `initialMessages: List<Message>`; validation prevents using cloud transcript history in a local-only config.
- Added an optional transcript snapshot method to `OptionalAgentModelSession` and `AgentRuntimeExecutor`. The native executor delegates to the active optional model session.
- Updated `CloudAgentModelAdapter` to prepend restored structured history to each provider request and retain a snapshot including assistant tool-call payloads, tool results, and final assistant text. The snapshot excludes the system instruction so task prompt changes are not frozen into historical transcript data.
- The provider-neutral `ChatViewModel.persistCurrentSession(ChatModelIdentity, ...)` path now writes both the display/UI message history and the active cloud runtime transcript.
- Added mapper round-trip tests and adapter tests for restored history and transcript snapshots.

**Remaining lifecycle integration:** No live cloud chat UI currently calls the new identity-based persistence overload. The shared chat screen still expects a local `Model`, and `LlmChatViewModelBase` still has only Model-based generation/reset/restore entry points. A cloud restore entry point must deserialize `ChatSessionProto.cloud_conversation_messages` into `AgentRuntimeConfig.initialCloudMessages`, initialize the native executor without LiteRT, and seed the provider-qualified UI message bucket. A cloud send path must then persist snapshots on completion, cancellation, and tool-result boundaries. This work does not yet expose cloud model selection in the pre-chat picker.

**Verification:** Added JVM test source only; no Gradle/proto generation/build, JVM test, instrumented test, CI, provider network call, credentials setup, or device operation has been run. Generated protobuf accessors and Kotlin changes remain build-unverified.


### Cloud-native chat session initialization, restore, send, and stop path (2026-12-05)

**Implemented source path in the shared `LlmChatViewModelBase`:**
- Added `initializeCloudSession` for new and restored cloud conversations. It creates/uses a session ID, restores provider-qualified UI messages, prefers the structured cloud transcript (with text-only legacy-history fallback), builds a cloud-only `AgentRuntimeConfig`, initializes the shared native executor, and resets the executor to that cloud config. It never creates a local `Model` or calls LiteRT initialization.
- Added `generateCloudResponse` for text-only cloud turns. It sends requests through the same `AgentRuntimeExecutor.executeStream` used by Gemma, handles streamed text/thinking, authoritative tool-result events, terminal/error/cancellation paths, and persists UI plus provider transcript history.
- Added `stopCloudResponse` to interrupt the active native executor and persist the latest completed transcript/evidence.
- Added provider-qualified streaming message update/replace helpers in `ChatViewModel`.
- These entry points are inherited by both `LlmChatViewModel` and `AgentChatViewModel`, so they are available to Standard and Agent chat without duplicating the execution implementation.

**Safety and capability constraints:**
- Cloud sessions initialize the native runtime/tool registry and continue to use `AgentCoordinator` as the only tool executor.
- Cloud session config currently sets image/audio input support false. The cloud adapter still rejects multimodal attachments and runtime `extraContext` rather than dropping them.
- Paid/Unknown acknowledgement is an explicit parameter to cloud session initialization and defaults false; provider inference still enforces the acknowledgement.
- Cloud context compaction/token-budget checks are not called because the current cloud adapter does not expose a supported live token count.

**Still not user-reachable:** `ChatView` still binds its displayed conversation and callbacks to `ModelManagerViewModel.selectedModel`. The shared pre-chat selector still emits `onLaunch(Model)`. The new cloud initialization/send/stop APIs are implementation entry points, not yet wired to visible selection or message-input UI. The next slice is to refactor the shared chat surface to consume `ChatModelSelection` and provider-qualified message state, then extend the pre-chat launch contract and catalog UI. Do not add a post-selection chat-window provider button as a workaround.

**Verification:** Source and test commits are present, but no Gradle compile, generated-proto build, JVM tests, instrumented tests, CI, provider calls, credential setup, or device operations have been run. All new source remains unverified until the PC runner is used.


### Cloud session restore/send execution hooks (2026-12-05)

**Additional implementation:**
- Added `LlmChatViewModelBase.initializeCloudSession`. It creates/restores a conversation using `ChatModelSelection.Cloud`, initializes `NativeAgentRuntimeExecutor` with a cloud-only config, restores the structured provider transcript (or falls back to text/file UI history for legacy sessions), and seeds the provider-qualified UI message bucket. It does not create a local model or invoke LiteRT.
- Added `generateCloudResponse` and `stopCloudResponse` to the shared base view model. They route text-only turns through the shared native executor, display streamed text/thinking and authoritative tool-result events, and persist provider transcript/UI history on completion, error, cancellation, and tool-result boundaries.
- Added identity-keyed message streaming/update helpers.
- Normalized cloud tool-call IDs are now stored in transcript snapshots, including generated fallback IDs when a provider omits an ID.

**Current boundary:** These lifecycle hooks are implemented but not connected to `ChatView` or the pre-chat model picker. The cloud path is text-only; attachments and extra context are explicitly rejected. No visible cloud selector or cloud input UI is exposed yet. The next change must refactor the shared chat surface and callbacks to consume `ChatModelSelection` and read/write provider-qualified state, then make `SectionedModelSelectionScreen` launch either local or cloud selection. This is still required for both Standard and Agent chat.

**Verification:** No Gradle/protobuf build, JVM or instrumented test execution, CI run, live provider request, API-key setup, or device operation has been performed. Source/test additions remain unverified.


### Provider-native pre-chat picker and cloud chat route (2026-12-05)

**Implemented source work:**
- Added `CloudModelPickerScreen`, a dynamic provider-native picker backed by `CloudModelCatalogViewModel`. It supports Gemini Developer API and OpenRouter, secure API-key save/removal through the existing credential store, live catalog refresh, stale-catalog/error display, and the OpenRouter free-request quota snapshot.
- The picker renders the provider-returned catalog rather than a hard-coded list. Each model is labeled Free, Paid, or Unknown. Paid and Unknown models remain selectable and require an explicit acknowledgement dialog before launch; Free models launch without that acknowledgement.
- Added a Cloud models entry point to the pre-chat task selection page for both `llm_chat` and `llm_agent_chat`, including the regular and sectioned model-list layouts.
- Added provider-qualified cloud picker and chat navigation routes. Cloud model IDs are carried as route query data; cloud models never enter `ModelManagerViewModel.selectedModel`, the local download manager, or LiteRT model initialization.
- Added `CloudChatScreen`, a shared text-only cloud chat surface used with the Standard Chat `LlmChatViewModel` and Agent Chat `AgentChatViewModel`. It initializes the provider-native session, supports text send/stop, renders user/assistant/thinking/error/tool-result messages, and cleans up the cloud runtime when leaving the route.
- The cloud chat route resolves the canonical model ID from a refreshed provider catalog snapshot and passes the explicit Paid/Unknown acknowledgement into `initializeCloudSession`.
- Corrected cloud adapter multi-turn history handling: `AgentCoordinator` owns the accumulated live turn history, while restored persisted history is prepended separately. The adapter snapshots the complete transcript for persistence without duplicating earlier turns or intermediate tool-call iterations. Added a multi-turn regression test.
- Updated the roadmap to distinguish the new user-reachable text-only route from the richer existing local chat surface.

**Important remaining parity work / limitations:**
- `CloudChatScreen` is a deliberately minimal cloud-only text surface; it does not yet reuse all of the rich local `ChatView` features (history drawer/restore UI, model configuration app bar, feedback, TTS, image/audio/file pickers, benchmarking, and other task-specific panels).
- The cloud chat route does not yet expose the Agent Chat skills/MCP selection and prompt assembly UI. The shared native executor/coordinator remains the execution path, but the cloud surface is not yet at full Agent Chat feature parity.
- Cloud session history is persisted with provider/model identity and structured transcript, but browsing/restoring saved cloud sessions from the chat history drawer is not yet wired into this new surface.
- Cloud transport remains text-only; image/audio/video attachments and runtime extra context are rejected rather than silently discarded.
- Provider streaming transport is still pending; the current cloud adapter uses non-streaming provider inference and the UI receives the executor's stream events.
- Token accounting/context compaction is not yet supported for cloud providers.
- Paid/Unknown acknowledgement is carried for the selected launch/session; durable per-model first-use acknowledgement management is still pending.
- Catalog key setup and provider quota display are implemented, but provider credential lifecycle/error UX needs full device validation.

**Verification:** Source and regression-test changes are committed on `phase-10j-authoritative-ui-and-model-baseline`. No Gradle compile, generated-protobuf build, JVM tests, instrumented tests, CI, live Gemini/OpenRouter API calls, credential entry, or S21/device operation has been performed. This checkpoint is implementation-complete only for the picker/navigation and minimal text-only cloud chat path; it is not build-verified or full feature parity.


**UI safety disclosure added:** the Agent cloud chat surface now explicitly tells the user that Agent skills and MCP selection are not yet available there. The cloud route is intentionally not represented as full Agent Chat parity.


### Cloud chat parity — shared message rendering and history (2026-12-05)

**User requirement:** Local Gemma and cloud LLM conversations must present one consistent chat experience. Provider selection must not create a reduced, separate chat product. Local-only capabilities may be unavailable for a cloud provider, but the shared UI must communicate capability limits honestly and must never route a cloud selection through LiteRT or synthesize a local `Model`.

**Implemented first parity slice:**
- Reworked `CloudChatScreen` to use Gallery's existing `MessageBodyText`, `MessageBodyThinking`, `MessageBodyToolResult`, and `MessageBodyError` components rather than its former custom text cards. Cloud conversations now inherit the same Markdown rendering, selectable/copyable response behavior, expandable thinking presentation, authoritative tool-result facts, and error styling as local Gemma.
- Reused `ChatHistorySideSheetContent` for the cloud history drawer, including new-chat, restore, delete, and clear-history actions.
- Cloud history is filtered by task ID plus the exact provider and canonical model ID, so a cloud session cannot be mistaken for a local Gemma session or another provider's model with the same ID.
- History restoration calls the existing cloud-native initializer with the selected `ChatSessionProto`; new chat initializes a fresh cloud session. Runtime cleanup remains provider-native and does not invoke LiteRT model cleanup.
- Connected the shared chat TTS controller to the common assistant message renderer.

**Parity is not yet complete.** The screen still has a reduced input row and does not yet share the full `ChatPanel` implementation. Cloud attachment support remains unavailable because provider multimodal serialization is not implemented. Cloud model configuration, benchmark/feedback controls, and local-only metrics/context compaction need capability-aware shared treatment. Agent Chat cloud sessions still need the existing Agent skills/MCP management UI and all permission/approval presentation flows connected to the shared chat route. Native execution remains through `NativeAgentRuntimeExecutor` and `AgentCoordinator`; this UI work does not grant the model direct tool execution authority.

**Next implementation slices:** (1) extract the message timeline and input/action surface from `ChatPanel` into provider-neutral shared components and use them from both local and cloud routes; (2) wire Agent cloud skill/MCP selection, prompt assembly, and existing native permission/approval UI; (3) connect provider-qualified history and session actions to the same shared history UX; (4) capability-gate attachment, model configuration, feedback, TTS, benchmarking, metrics, and context controls without presenting unsupported controls as functional.

**Verification:** This source checkpoint was committed through GitHub. No Gradle compile, generated-protobuf build, JVM or instrumented tests, CI run, provider API call, or S21/device validation was performed. Treat the implementation as source-level and unverified; full local/cloud chat parity is still open.


### Shared local/cloud chat component extraction — progress checkpoint (2026-12-05)

The initial shared-renderer extraction is now implemented on the existing branch.

| Phase | Scope | Status |
|---|---|---|
| 1. Shared message rendering | Extract provider-neutral rendering for text, thinking, loading, error, and authoritative tool-result messages; use it from both local `ChatPanel` and cloud chat. | **Implemented in source; build verification pending** |
| 2. Shared conversation timeline | Extract the message timeline layout, sender/bubble presentation, scrolling, empty state, and message actions into a provider-neutral component used by both routes. | **In progress** — shared scroll container, sender header, and bubble treatment are now used by local and cloud chat; empty-state parity and common footer/action extraction remain. |
| 3. Shared composer and input actions | Adapt the existing `MessageInputText`/composer architecture so local and cloud sessions share input, stop, prompt, skills/MCP affordances, and capability-gated attachment actions without requiring a cloud model to masquerade as `Model`. | **In progress** — shared text field, bordered surface, action-row layout, and send/stop control are now used by local and cloud; provider-specific action slots and Agent affordances remain. |
| 4. Agent skills/MCP and native approvals | Expose the same Agent skills/MCP selection, prompt/tool projection, permission prompts, and native approval/confirmation UI to cloud Agent sessions. All execution remains in the native dispatcher/coordinator. | **Not started** |
| 5. Capability parity and polish | Share history/session actions, TTS, feedback, model configuration, metrics, benchmarking, and context controls where supported; clearly disable or explain provider limitations. | **Partially implemented** — cloud history drawer and TTS reuse exist; remaining controls need capability-aware integration. |
| 6. Validation and closure | Gradle compile, generated-protobuf build, JVM tests, runner-driven PC/S21 tests, UI parity checks, and CI confirmation. | **Not started** |

**Files changed in this checkpoint:**
- Added `ui/common/chat/SharedChatMessageBody.kt`, a provider-neutral renderer that does not accept or construct a local `Model`.
- Updated local `ChatPanel.kt` to delegate shared text, thinking, loading, error, and authoritative tool-result bodies to that renderer, preserving the local response text padding behavior.
- Updated `CloudChatScreen.kt` to use the same renderer for its conversation messages.
- Existing cloud provider identity, history filtering, restore path, and cloud-native runtime lifecycle remain unchanged.

**Important boundary:** this is a genuine shared message-body component, not yet the full `ChatPanel` extraction. The timeline and composer still have separate implementations, so local/cloud experience parity is not complete. The next work item is Phase 2, followed by Phase 3. Agent skills/MCP and approval UI are explicitly still outstanding.

**Verification:** Source changes were committed through GitHub. No Gradle compile, protobuf generation, JVM/instrumented test, local PC runner, S21 run, or successful CI result is claimed for this checkpoint.


**Follow-up source refinement (same checkpoint):** local Gemma's existing assistant-response text padding is preserved by the shared renderer's `horizontalPadding` parameter. The shared component is used for both local and cloud text/thinking/loading/error/tool-result bodies; it does not take a `Model` argument. This does not change the phase status above: only shared message-body rendering is complete, not the full timeline/composer extraction.



### Shared conversation timeline — Phase 2 implementation progress (2026-12-05)

**Implemented source work:**
- Added `ui/common/chat/SharedChatTimeline.kt`, a provider-neutral Compose scroll container. It accepts a caller-owned `ScrollState`, layout modifier, vertical arrangement, and composable message content; it does not accept or create a local `Model`.
- Updated local `ChatPanel` to use the shared timeline container while retaining its existing nested-scroll connections, accessibility semantics, TTS scroll integration, per-message height measurements, dynamic bottom padding, and last-user-message positioning logic.
- Updated `CloudChatScreen` to use the same shared timeline container instead of its separate `LazyColumn`; cloud scrolling still follows the newest message.
- The two routes now share the scroll-host/layout primitive as well as the message-body renderer from Phase 1.

**Remaining Phase 2 work:**
- Extract common sender labels, sender rows, bubble alignment/shape/background, message spacing, and common copy/TTS/run-again action presentation into shared message-row components.
- Add a shared empty-state slot/presentation and align cloud/local timeline behavior without regressing the local dynamic-bottom-padding behavior.
- Keep local-only message types (images, audio, files, benchmarks, web views, prompt templates, configuration panels) in local extension points; cloud must not claim support for them until provider serialization and capability handling exist.

**Phase status:** In progress, not complete. This is the shared timeline foundation; it is not yet a full shared message-row or full parity extraction.

**Verification:** Source changes were committed through GitHub. No Gradle compile, protobuf generation, JVM/instrumented tests, PC runner, S21 test, or successful CI result is claimed for this slice. Build verification remains pending.


### Shared sender and bubble chrome — Phase 2 progress (2026-12-05)

**Implemented source work:**
- Added `ui/common/chat/SharedChatMessageChrome.kt` with provider-neutral `SharedChatMessageHeader` and `SharedChatMessageBubble` components.
- Refactored local `ChatPanel` to use the shared sender header and bubble component while preserving its local-only message-body dispatch, image-history presentation, TTS controls, dynamic bottom padding, and existing message actions.
- Updated `CloudChatScreen` to use the same sender header and bubble treatment, including local-equivalent alignment, message gutters, agent/user bubble colors, corner treatment, and assistant text's unboxed presentation.
- Cloud message rows now include the common latency display and copy action for completed assistant text. TTS remains capability-gated by the shared controller.
- Shared chrome accepts message content through caller-owned composable slots; it does not create or require a local `Model`.

**Remaining Phase 2 work:**
- Extract and align the common footer/action row, including consistent copy, TTS, and run-again behavior.
- Provide an equivalent cloud empty state and align empty/loading/error presentation with the local task-specific empty state.
- Review edge cases for system-side messages and special local message types; keep unsupported local-only bodies in the local extension path.

**Phase status:** In progress. The scroll host, sender header, and bubble treatment are now shared by both local and cloud chat. This is not yet full message-row/action/empty-state parity.

**Verification:** GitHub source commits were made for the shared chrome component and its local/cloud integrations. No Gradle compile, protobuf generation, JVM/instrumented tests, PC runner, S21 validation, or successful CI result is claimed for this slice.


**Action-parity follow-up (2026-12-05):**
- Cloud assistant rows now show latency, copy, and TTS controls using the existing Gallery components/controller; copy is available only for completed assistant text.
- Cloud user text rows now expose Run again, reusing the original prompt through the cloud-native generation path.
- These actions bring the cloud row behavior closer to local chat, but their footer layout and visibility rules have not yet been extracted into one shared footer component. Phase 2 therefore remains in progress.


### Shared composer text entry — Phase 3 foundation (2026-12-05)

### Shared composer surface and action-row layout — Phase 3 progress (2026-12-05)

**Implemented source work:**
- Added `SharedChatComposerLayout.kt` with a shared bordered composer surface and a shared horizontal action-row layout. Both expose composable slots so each provider can supply only actions it genuinely supports.
- Updated local `MessageInputText` to use the shared surface and action-row layout without replacing its existing local action implementations.
- Updated cloud `CloudChatScreen` to use the same surface and action-row layout around the shared text field and its cloud-native Send/Stop actions.
- This shares the composer geometry without pretending that cloud already supports local camera, image/audio/file attachment, dictation, live-metrics, or other local-only actions.

**Agent integration discovery:**
- The cloud route currently constructs `CloudChatScreen` directly in `GalleryNavGraph` for Agent Chat and Standard Chat. It does not pass the existing Agent Chat `onSkillClicked` / `onMcpClicked` callbacks or skill/MCP counts used by the local `LlmChatScreen` / `ChatViewWrapper` path.
- `CloudOptionalAgentModelSessionFactory` projects native Android capability groups into cloud tool schemas and supports model-requested group activation, but this is not a substitute for the app's existing skill/MCP selection UI.
- Next implementation slice: trace the app-level skill and MCP picker owners/state into the cloud route, then expose the same selection affordances for cloud Agent Chat. Keep provider schemas as a projection only; all tool execution and approval must remain in `AgentCoordinator` and the authoritative native dispatcher.

**Phase status:** In progress. Shared composer structure is now used on both routes, but local and cloud action contents are not yet equivalent. Agent skills/MCP UI and native approval presentation remain outstanding.

**Verification:** As explicitly requested, build, test, review, and device-validation work is deferred until the full Cloud LLM implementation is complete. No Gradle, JVM, instrumentation, PC runner, S21, or CI verification was performed or claimed for these changes.


**Implemented source work:**
- Added `ui/common/chat/SharedChatComposerTextField.kt`, a provider-neutral text field with Gallery's shared prompt accessibility description, typography, transparent Material text-field container/indicators, one-to-three-line sizing, and placeholder treatment.
- Updated local `MessageInputText` to use the shared text-field component inside its existing rich composer. Local image/audio/file pickers, prompt history, voice dictation, skills/MCP controls, live metrics, and model capability checks remain owned by the local composer.
- Updated `CloudChatScreen` to use the same text-field component and Gallery-style rounded composer border. Cloud send/stop behavior remains cloud-native and does not require a local `Model`.

**Remaining Phase 3 work:**
- Extract the shared composer container and action-row layout, then adapt local and cloud action slots.
- Connect shared prompt affordances and Agent skills/MCP controls to cloud Agent sessions.
- Add capability-driven attachment affordances only after provider multimodal serialization and permission handling are implemented; do not expose inert controls.
- Align loading, disabled, stop, and send states and their accessibility semantics across providers.

**Phase status:** In progress; only the core text-entry component is shared so far. The local rich toolbar and cloud's reduced action row are not yet at parity.

**Verification:** GitHub source commits were made for the shared text field and local/cloud integrations. No Gradle compile, protobuf generation, JVM/instrumented tests, PC runner, S21 validation, or successful CI result is claimed.


### Cloud Agent integration dependency map — Phase 4 discovery (2026-12-05)

The existing local Agent host is `customtasks/agentchat/AgentChatScreen.kt`. It owns and wires:
- `SkillManagerViewModel` and `McpManagerViewModel`, selected skill/server counts, active-skill prompt assembly, and skill/MCP manager bottom sheets.
- `AgentTools` and its action channel for legacy skill/MCP and UI-mediated tool actions.
- Existing permission/confirmation surfaces including `McpToolCallPermissionDialog`, `ShellCommandPermissionDialog`, `NativeCapabilityPermissionDialog`, artifact-generation approval, remote-image approval, document-tree and media actions.
- Conversation reset/rebuild when selected skills or MCP servers/tools change.

The cloud Agent route is currently created directly by `ui/navigation/GalleryNavGraph.kt` and calls `CloudChatScreen` with only task, provider-qualified selection, Agent/Llm ViewModel, cost acknowledgement, and back navigation. It does not currently pass the local Agent host's skill/MCP manager state, prompt assembly, action channel, or permission-dialog host.

The provider-backed Agent session already has a separate native capability-group mechanism:
- `CloudOptionalAgentModelSessionFactory` projects selected `AgentCapabilityGroups` into provider tool schemas.
- `CloudAgentModelAdapter` delegates group activation to that session and returns tool calls to the existing coordinator; it does not execute tools.
- This model-visible native capability projection is not the same feature as user-selected Gallery skills and MCP servers, and it does not itself render native approval dialogs.

**Implementation constraint:** Do not simply reuse `AgentChatScreen` wholesale for cloud; it is coupled to `ModelManagerViewModel`, a selected local `Model`, and the legacy `AgentTools` host. Extract provider-neutral Agent controls/action presentation and connect cloud-native coordinator events to the same approval/confirmation UI contracts. Preserve provider-qualified identity and never synthesize a local `Model`.

**Next implementation slices:**
1. Trace and expose the existing skill/MCP manager state and prompt assembly behind a provider-neutral Agent session configuration contract.
2. Add cloud Agent route ownership for skill/MCP picker state and rebuild the cloud session with updated selected configuration after user changes.
3. Trace the current `AgentCoordinator` event/approval contract to the Compose host; render the same exact-operation approval and permission UI for cloud-originated tool calls without allowing provider adapters to execute operations.
4. Add the shared Agent affordance row to the shared composer only when the active task is Agent Chat; keep Standard Chat free of Agent-only controls.

**Phase 4 status:** Not started for UI integration. Cloud native tool-schema projection exists at the model adapter layer, but local skill/MCP management and native approval presentation are not yet wired into the cloud route.


### Shared composer send/stop control — Phase 3 progress (2026-12-05)

- Added `SharedChatComposerPrimaryAction` to the shared composer layout. It owns Gallery's send/stop icon, enabled/disabled treatment, and accessible labels while accepting provider-owned callbacks and task/provider color.
- Local `MessageInputText` now uses the shared action component while preserving local image/audio/file payload construction, reset behavior, and model-initialization stop gating.
- Cloud `CloudChatScreen` now uses the same send/stop component and provider-native send/stop callbacks. The cloud route no longer substitutes text-labelled Material buttons for the local composer primary action.
- The shared composer now consists of common text entry, surface, action-row geometry, and primary send/stop action. The surrounding toolbar and optional actions remain provider/task-owned.

**Phase 3 status:** In progress; common composer primitives are shared, but Agent skills/MCP buttons, prompt affordances, and capability-aware attachment/voice actions are not yet connected to cloud.


**Cloud Agent capability disclosure:** Updated `CloudChatScreen` so Agent Chat explicitly states that Gallery skill and MCP server selection are not yet connected to the cloud session, and clarifies that native tool execution remains governed by the app coordinator and approval policy. This is a temporary capability disclosure, not a substitute for implementing the controls.


---

## Cloud LLM implementation progress roll-up — 2026-12-05 (supersedes earlier interim status rows)

This roll-up consolidates the provider foundation and the shared local/cloud chat work recorded above. It is a **source-implementation status**, not a verified completion claim. The user has explicitly deferred all builds, tests, code reviews, CI checks, and device validation until the planned Cloud LLM implementation is complete.

### Overall Cloud LLM implementation

| Workstream | Current status | Remaining work |
|---|---|---|
| Provider-neutral contracts, credentials, provider identity | **Implemented in source; unverified** | Consolidated review and compile verification later |
| Gemini Developer API and OpenRouter catalogs, pricing classification, quota retrieval | **Implemented in source; unverified, with known gaps** | Persistent catalog cache, complete pricing metadata refresh, quota presentation, provider rate-limit/error polish |
| Provider inference and tool-call serialization | **Partially implemented in source; unverified** | Real streaming, bounded multi-call round trips, cancellation/retry/error normalization, richer modality handling |
| Cloud model picker and Standard/Agent route | **Partially implemented in source; unverified** | Full selector parity and capability-aware shared chat handoff |
| Shared local/cloud conversation UI | **In progress** | Complete timeline/footer/empty-state parity and shared action behavior |
| Cloud Agent skills, MCP, native approval presentation | **Discovery complete; integration not yet implemented** | Selected skill/MCP configuration, prompt/schema projection, session rebuild, coordinator event/approval host |
| Consolidated integration and acceptance | **Deferred** | PC regression, owner-approved S21 acceptance, provider smoke calls only with explicit authorization |

**Stage roll-up:** C1 and C2 have source implementations; C3 has initial inference and structured tool-message support but is incomplete; C4 has the cloud picker/basic chat route but is incomplete; C5 integration is incomplete; C6 acceptance is deferred. None of these statuses imply build or runtime success.

### Shared local/cloud chat parity phases

| Phase | Scope | Current status |
|---|---|---|
| 1 | Shared message-body rendering | **Implemented in source; unverified** |
| 2 | Shared timeline, sender/bubble chrome, message actions and empty state | **In progress** — shared scroll host, sender header and bubble treatment are in use; footer/action extraction and empty-state parity remain |
| 3 | Shared composer and input actions | **In progress** — shared text field, surface, action-row geometry and Send/Stop control are in use; Agent affordances and provider-specific action parity remain |
| 4 | Agent skills/MCP selection, prompt/tool projection and native approvals | **Discovery complete; implementation not yet started** |
| 5 | Capability parity and polish | **Partially implemented** — cloud history and TTS are reused; other controls need capability-aware treatment |
| 6 | Consolidated validation and closure | **Deferred by owner instruction** |

**Overall parity progress:** one phase is implemented in source, three phases are in progress/partially implemented, one phase has completed discovery but has no integration implementation yet, and validation is deliberately deferred. Do not compress this into a percentage: the phases have materially different scope and the remaining Agent/approval work is substantial.

### Phase 4 — updated source map and next implementation slice

The current local Agent host was traced further on the target branch:

- `SkillManagerViewModel` exposes a `StateFlow` UI state, selected-skill queries, selection mutation, and selected-skill name/description prompt assembly. Its `loadSkills` accepts a nullable local `Model`; the cloud integration must use the model-independent path and must not create a synthetic local model.
- `McpManagerViewModel` exposes a `StateFlow` of server/tool state, server/tool enablement operations, selected-server/tool summaries, and MCP discovery prompt text. It also implements the existing MCP server-provider interface consumed by local tool implementations.
- The local `AgentTools` abstraction is not a safe provider-neutral seam: it requires Android `Context`, a `ModelManagerViewModel`, legacy skill/data-store dependencies, and a UI action channel. Its concrete tools include local JS/intent/media/UI operations. Do not pass this object wholesale into cloud chat or allow the provider adapter to execute its actions.
- The local Agent host derives selected skill/server/tool counts from the two manager state flows, adjusts the system prompt when MCP tools are enabled, and rebuilds the session when selections change.
- The cloud navigation route can host the manager view models, but currently passes none of this configuration into `CloudChatScreen`. The cloud screen therefore still has only a capability disclosure, not functional Gallery skill/MCP management.

**Next Phase 4 implementation sequence:**

1. Define a provider-neutral, immutable Agent session configuration containing selected skill instructions/metadata and enabled MCP server/tool definitions. Keep credentials and private MCP auth material out of model-visible prompt/schema data.
2. Project only the selected, enabled skills and MCP tools into the cloud session's system context and provider tool schemas. Preserve canonical server/tool identity and argument schemas; bound prompt/schema sizes.
3. Keep execution separate from projection. Cloud tool calls must return through the existing coordinator/native dispatcher and exact-operation approval flow; the model adapter must never invoke an MCP client or Android action directly.
4. Add Agent-only controls to the cloud composer using the existing skill and MCP manager screens/state where possible. Standard Chat must not show Agent controls.
5. Rebuild or safely update the cloud Agent session when the selected skill/MCP configuration changes, without losing provider-qualified conversation identity or duplicating prior transcript messages.
6. Trace the coordinator's concrete approval/event contract before wiring dialogs. Reuse existing approval UI only where the event payload and completion semantics match; do not create a cloud-only bypass or blanket approval.

**Phase 4 status:** discovery is complete and the implementation boundary is now explicit. The next code change should establish the provider-neutral Agent session configuration seam; UI wiring should follow that contract. No build, test, review, CI, provider request, or device validation was performed for this checkpoint.


---

# Cloud LLM implementation roadmap — canonical sequential plan (2026-12-05)

> **This is the authoritative phase order from this checkpoint forward.** It replaces the earlier parallel C1–C6 and chat-parity Phase 1–6 progress ledgers as the active planning structure. Earlier entries remain below as historical implementation notes and source evidence; they are not separate concurrent phase tracks. Android MCP's existing Chunk 00–11 test roadmap is unchanged.

## Why the phase order changed

The earlier work was grouped by subsystem (provider foundation, chat parity, Agent integration), which allowed shared UI work to progress while provider inference was still incomplete. Those tracks have real dependencies, so parallel progress was technically possible but made the overall sequence difficult to understand. The canonical plan below orders work by prerequisites and completion gates. Small preparatory changes may be made early, but phase closure must happen in order.

## Canonical phase status

| Phase | Scope and completion gate | Status |
|---|---|---|
| **1. Provider foundation** | Provider-neutral identity/contracts; encrypted credentials; complete Gemini Developer API and OpenRouter catalogs; pricing classification and acknowledgement; catalog refresh and quota foundations. | **Source implemented; unverified.** Catalog caching, pricing metadata completeness and quota presentation are carried into Phase 5 polish where appropriate. |
| **2. Cloud inference completeness** | Production-ready request/response handling for both providers; real streaming; cancellation; normalized provider errors and retry metadata; robust structured tool-call/tool-result round trips; bounded multi-turn Agent calls; usage/finish-reason handling. Exit only when both providers implement the same normalized contract and the caller consumes streaming correctly. | **SOURCE IMPLEMENTATION COMPLETE — unverified.** Gemini/OpenRouter SSE, coordinator/chat delta consumption, bounded pre-commit retries, cancellation/idle handling, normalized errors, structured tool-call round trips and budgets are implemented in source. Runtime validation remains deferred to Phase 6. |
| **3. Shared local/cloud chat experience** | Shared message rendering, timeline, message actions, empty/loading/error states, composer, history and task behavior. Provider capability differences must be explicit; do not show inert controls. Exit when Standard Chat parity is complete and Agent-specific controls are correctly separated for Phase 4. | **Source implementation substantially complete; unverified.** Shared rendering, timeline, composer, message actions, history, empty/loading/error states, and explicit capability disclosures are implemented. Cloud Agent-specific controls are tracked in Phase 4. |
| **4. Cloud Agent integration** | Provider-neutral Agent session configuration; selected Gallery skills and MCP server/tool projection; prompt/schema updates; Agent-only selection UI; session rebuild/restore behavior; coordinator-owned tool execution and exact-operation native approval UI. | **SOURCE IMPLEMENTATION COMPLETE — unverified.** Skills/MCP projection and persistence, native action approvals, rich skill results/progress, shared Agent controls, transcript restoration, and lifecycle handling are implemented in source. |
| **5. Capability parity and polish** | Capability-aware image/audio/video attachments and provider serialization; TTS, model settings, durable feedback, inference/cost metrics, context controls; catalog persistence/pricing metadata/quota presentation; accessibility, error and lifecycle polish. | **SOURCE IMPLEMENTATION COMPLETE — unverified.** Provider-capability-gated media attachment selection, bounded Gemini/OpenRouter multimodal serialization and transcript persistence, local durable per-message feedback, provider-reported usage/timing and catalog-rate cost estimates, context-window/output-headroom visibility, durable per-model settings, quota/catalog transparency, and media/session cleanup are implemented in source. Benchmarking that would issue additional billable cloud requests is intentionally not exposed; real-turn usage metrics are shown instead. |
| **6. Consolidated integration and acceptance** | One consolidated source review, compile/build, JVM/instrumented/PC tests, CI and owner-approved S21/device acceptance; provider smoke tests only with explicit authorization. | **IN PROGRESS — Phase 1–5 integrated-source inspection pass 1 recorded; blocking findings remain.** No build, test, CI, install, device change, or provider request has been run. |

### Phase 6 execution record — kickoff 2026-12-05

**Owner authorization:** Brian explicitly authorized beginning Phase 6 after confirming Phases 1–5 source implementation are complete. Phase 6 is now open. This authorizes the consolidated validation phase, but does not override the roadmap's separate requirement for explicit approval before S21 installation/device changes or live provider requests. Do not send a request to a Paid or Unknown model without explicit model/pricing approval.

**Execution order:**
1. Consolidated source review of provider contracts/adapters, catalog/credential handling, runtime routing, coordinator/native approvals, shared chat UI, multimodal attachment lifecycle, transcript/settings/feedback persistence, and local Gemma regression boundaries.
2. Reconcile source-review findings and add/fix focused regression coverage before relying on test results.
3. Compile the relevant Android modules and produce the Shizuku debug APK. Record exact commit, Gradle task, variant, artifact path, and build output.
4. Run focused cloud JVM tests, broader PC/JVM regression suites (including local Gemma, AgentCoordinator, native dispatcher/approval and persistence paths), then Android instrumented tests and CI. Record failures exactly; do not waive unrelated regressions.
5. After successful source/build/PC gates, obtain Brian's explicit go-ahead for S21 installation and device-side acceptance. Do not uninstall, clear app data, alter permissions, or replace the existing Gallery installation as part of a test unless separately approved.
6. Provider smoke/acceptance calls are a separate consent gate. Start with a confirmed Free model only after Brian authorizes the specific provider/model/request. Paid or Unknown models require explicit acknowledgement; no credits, upgrades, or paid probes.

**Initial repository inventory (inspection only; no tests executed):**
- Relevant JVM test files located: `CloudAgentModelAdapterTest.kt`, `NativeAgentRuntimeExecutorTest.kt`, `ChatModelIdentityTest.kt`, `CloudConversationHistoryMapperTest.kt`, `CloudPricingAcknowledgementTest.kt`, and `OpenRouterPricingClassificationTest.kt`.
- Existing coverage includes coordinator tool-call handoff/result correlation, restored cloud history, provider-qualified identity, runtime configuration separation, history mapping, and pricing acknowledgement/classification.
- Initial coverage gap: no dedicated provider-transport/SSE parser tests for Gemini/OpenRouter, catalog pagination/normalization tests, multimodal request-serialization tests, durable settings/feedback/cache tests, or cloud UI navigation/attachment-state tests were located in the current test tree. Add focused coverage where practical before relying on the consolidated suite.

**Initial source-review findings — triage required before build:**
1. **Capability metadata is more confident than its source.** `GeminiDeveloperCatalogSource` currently assigns TEXT and IMAGE input modalities to every returned Gemini model rather than deriving image support from per-model metadata. `OpenRouterCatalogSource` defaults an empty/missing `input_modalities` field to TEXT. The cloud picker and attachment flow use these values to expose capabilities, so the catalog can advertise unsupported or unreported input. Correct this fail-closed before device acceptance; unknown modality must not be represented as supported.
2. **Provider transport tests are missing.** The production SSE implementations parse Gemini candidate/finish/usage/function-call events and OpenRouter delta/tool-call/[DONE]/usage/error events, but the current test inventory has no focused transport/parser tests. Add deterministic fake-HTTP/fixture tests for both providers, including fragmented tool-call arguments, malformed/truncated streams, cancellation, content blocks, finish reasons, usage, and retry-after-first-event behavior.
3. **The multimodal serialization boundary needs focused tests.** The adapter/runtime and transcript mapper contain media handoff/persistence logic, but no dedicated tests were located for MIME capability gating, byte limits, URI-read failures, image/audio/video payload mapping, or attachment survival across tool rounds and history restore.

These are source-review observations, not runtime failures. They have not been tested or reproduced. Keep them open until corrected and covered, then continue the review across runtime routing, approvals, chat UI, persistence, and local Gemma regression boundaries.

### Phase 1–5 integrated implementation inspection — pass 1

**Inspection scope and method**
- Compared the first Phase 1 provider-contract commit `da91e701fc2497b338fef7e731971c660a7d3d3e` with the Phase 6 kickoff head `78d2f2c33c52cc26ab477560ac44d1988700804a`. GitHub reports **366 commits across 52 changed paths** in this implementation range.
- Inspected the integrated current source across provider contracts/catalogs/credentials/transports, runtime selection and routing, coordinator/tool dispatch, approval hosts, chat UI, transcript and settings persistence, shared local/cloud components, multimodal attachments, metrics/feedback, DI/navigation, and the current focused test sources.
- This is a **source inspection only**. It is not a build, test execution, provider request, or on-device verification. Findings below are code-path observations and risks; runtime reproduction remains pending.

**Architecture boundaries that look correct in source**
- `AgentRuntimeConfig` enforces exactly one of local `Model` or provider-native `CloudModel`; cloud history/settings are rejected on local configurations.
- `DefaultAgentRuntimeExecutor` requires a local model. The native executor has a separate cloud-session factory branch; the cloud adapter is not routed through LiteRT model initialization.
- Cloud model adapters return structured tool requests; `AgentCoordinator` remains the tool executor and preserves call/result correlation. The cloud approval host routes native, shell, MCP, artifact, biometric, media, and skill actions through explicit UI handlers and denies pending deferred actions on disposal.
- API keys are stored through the Keystore-backed encrypted preferences implementation, and the credentials preferences file is excluded from both cloud backup and device transfer.
- Provider-qualified model identity, structured cloud transcript persistence, stale catalog snapshots, provider-reported usage metrics, and the explicit 12 MiB aggregate media bound are represented in source.
- These are positive static findings only; none establishes successful execution.

**Blocking findings — resolve before the first build**

1. **P1 — Gemini Agent tool capability is effectively disabled.**
   - `GeminiDeveloperCatalogSource` assigns `functionCalling = UNKNOWN` for every model with `generateContent`.
   - `CloudAgentModelAdapter.visibleToolNames()` and tool-schema projection expose tools only when the selected model reports `SUPPORTED`.
   - Result: Gemini cloud Agent sessions receive no Native Commands, skill, or MCP tool schemas, despite the Cloud Agent UI describing those capabilities as connected. This defeats the Phase 4 parity goal for Gemini.
   - Required: establish trustworthy model-specific function-calling support metadata (or a conservative maintained capability mapping); keep unsupported/unreported models visibly unavailable for Agent tools rather than claiming parity. Add adapter/catalog tests.

2. **P1 — Gemini function responses assume every tool result is JSON.**
   - Both Gemini request serializers call `Json.parseToJsonElement(message.content)` for tool results and place the parsed value directly in `functionResponse.response`.
   - Gallery legacy tools can return ordinary text as well as JSON. A plain-text or non-object result can throw during request construction or fail the provider's expected response-object shape, interrupting a Gemini Agent tool round-trip.
   - Required: normalize arbitrary tool output into a valid response object without losing the original text; add tests for object JSON, primitive JSON, plain text, empty output, and malformed JSON.

3. **P1 — Catalog capability and chat-eligibility metadata can be false or incomplete.**
   - Gemini currently advertises TEXT+IMAGE input for every catalog model. Its streaming flag is derived from `generateContent`, not the distinct `streamGenerateContent` method. Models without `generateContent` are marked availability UNKNOWN, but the picker does not gate selection on availability.
   - OpenRouter defaults missing/empty input modalities to TEXT, hardcodes output modalities to TEXT, and marks every listed model AVAILABLE. This can overstate text or media capability and expose models that are not suitable for the text-chat endpoint.
   - Required: parse explicit provider metadata where available; represent absent capabilities as unknown/empty rather than supported; require chat-generation eligibility before selection; make the picker render unsupported/unreported states accurately. Add fixtures for missing, partial, and unsupported metadata and cached snapshots.

4. **P1 — Saved cloud decoding settings race session initialization.**
   - `CloudChatScreen` loads saved temperature/output-token settings in one `LaunchedEffect`, while the session-initialization effect can call `initialize()` concurrently.
   - `cloudSettingsLoaded` is set but is not used to gate initialization. The runtime can therefore start with defaults before saved settings are loaded.
   - Required: sequence initialization after settings load (including read-error fallback) and test restoration of non-default values.

5. **P1 — Durable feedback is keyed to message IDs that are not persisted.**
   - Cloud feedback is saved by `ChatMessageText.id`. That ID is generated at construction time.
   - `ChatMessageProto` and `ChatMessageMapper` do not persist/restore the message ID, so a restored assistant message receives a new ID and its previously saved feedback cannot be found.
   - Required: persist a stable message ID in the chat proto and mapper with backward-compatible ID generation for old sessions; test feedback across serialization/restoration.

6. **P1 — Removing an API key can be undone by an in-flight catalog refresh.**
   - `CloudModelCatalogViewModel.clearApiKey()` clears the credential, cached catalog, and UI snapshot but does not cancel or invalidate an active `refresh()`.
   - A refresh that already read the key can finish afterward and add the provider back to `configuredProviders` and restore its snapshot.
   - Required: cancel per-provider refresh jobs or use a generation/key-state guard before writing cache/UI state. Test clear-during-refresh and re-add-key races.

7. **P1 — JavaScript skill logging exposes secret material and user data.**
   - `RunJsTool` logs the first three characters of a newly entered secret and logs raw tool `data` in debug messages/progress details.
   - Cloud Agent now reaches this shared skill execution path. Secrets and potentially sensitive user input should not be written to logcat.
   - Required: remove secret-prefix logging and redact or omit raw payloads from logs/progress diagnostics. Add a source-level privacy check or focused test.

**Important non-blocking risks and corrections**

8. **P2 — Multimodal transcript bytes can grow the main UserData DataStore without a lifetime bound.**
   - Each cloud transcript attachment is stored as raw bytes in `CloudConversationMessageProto`, which is embedded in `ChatSessionProto` inside the app's `UserData` Proto DataStore.
   - The 12 MiB bound applies to one combined user turn, not total session/history size. Repeated attachment turns can make `user_data.pb` large, and session updates rewrite the DataStore record.
   - Required decision before release: move media to app-private file storage with proto references and retention/cleanup, or introduce explicit per-session/history storage budgets and user-visible behavior. Add multi-attachment persistence/cleanup coverage.

9. **P2 — SSE idle-timeout layers are not explicitly aligned.**
   - The app-level SSE reader uses a 120-second per-line idle timeout, but `AppModule.provideCloudHttpClient()` does not configure the Android engine's `socketTimeout`.
   - Ktor documents the Android engine socket timeout as the maximum inactivity between packets; the engine can therefore terminate a stream before the custom 120-second guard depending on its configured default.
   - Required: explicitly configure the engine timeout to be consistent with the intended stream policy (or rely on one clearly defined timeout layer), then test an idle stream near the boundary.

10. **P2 — Gemini API key is placed in the request URL.**
    - Gemini inference requests append the API key as a `key=` query parameter. Prefer the supported API-key header to reduce exposure through URL diagnostics, proxy logs, or future request logging. Confirm the exact header contract during provider-source tests.

11. **P2 — Attachment limit error text is stale.**
    - `MAX_CLOUD_ATTACHMENT_BYTES` is 12 MiB, while `CloudChatAttachment` reports “16 MiB each.” Correct the message so the visible limit matches enforcement.

12. **P2 — Unknown transcript roles map to SYSTEM.**
    - `CloudConversationHistoryMapper` maps both UNSPECIFIED and UNRECOGNIZED role values to SYSTEM. An unknown/corrupt future role should not be elevated to a system instruction; reject, drop, or map it to a non-privileged role with a documented migration policy.

**Regression coverage assessment (source inventory only)**
- Six focused cloud JVM test files are present: `CloudAgentModelAdapterTest.kt`, `NativeAgentRuntimeExecutorTest.kt`, `ChatModelIdentityTest.kt`, `CloudConversationHistoryMapperTest.kt`, `CloudPricingAcknowledgementTest.kt`, and `OpenRouterPricingClassificationTest.kt`.
- Existing cloud tests cover coordinator handoff/result correlation, a restored text transcript, multi-turn adapter history, local/cloud runtime config separation, provider-qualified identity, basic transcript/tool-result mapping, and pricing acknowledgement/classification.
- The current test inventory does not show focused Gemini/OpenRouter HTTP/SSE parser tests, catalog metadata/pagination fixtures, multimodal request serialization/byte-limit tests, attachment transcript byte round-trips, durable settings/feedback/cache-race tests, or CloudChatScreen Compose tests. No cloud-specific Android instrumented test was located in the current tree search.
- The current cloud tests do not establish local Gemma regression safety, Android UI behavior, or live provider compatibility. Phase 6 must add targeted coverage before interpreting the broader existing local/Agent regression suite as sufficient.

**Phase 6 disposition after inspection pass 1**
- Phase 1–5 source implementation remains recorded as source-complete, but **the integrated implementation is not yet ready for build/acceptance** while the P1 findings above remain open.
- Next implementation-review work: resolve P1 findings, add the targeted regression tests listed above, then perform a second source review. Only after that should the first compile/build begin.
- No build, test, CI, provider request, install, or S21/device validation was run during this inspection pass.

### Phase 1–5 integrated implementation inspection — pass 2 (after corrections)

**Inspection baseline**
- Re-read the current branch after the correction commits. The implementation range from first provider-contract commit `da91e701fc2497b338fef7e731971c660a7d3d3e` to the current Phase 6 head contains **428 commits across 60 changed paths** (GitHub compare result).
- Rechecked the corrected provider/catalog helpers, both Gemini request serializers, OpenRouter modality/eligibility rules, API-key refresh lifecycle, settings restoration gate, feedback identity mapping, media handoff/persistence lifecycle, SSE reader/HTTP timeouts, sensitive diagnostics, picker gating, runtime routing, Agent coordinator/approval host, shared chat components, navigation, encrypted credential storage, and focused test sources.
- This remains a **static source inspection only**. No compiler, Gradle task, JVM test, instrumentation test, CI job, provider request, APK installation, or device validation has run.

**Corrections now present in source**

1. **Gemini tool-response serialization**
   - Streaming and non-streaming Gemini request construction now share `geminiFunctionResponsePayload` / `geminiToolResponsePayload`.
   - JSON objects are preserved. JSON arrays, primitive values, plain text, malformed JSON, and empty output are wrapped in a JSON object under `result`, preserving the original result instead of throwing while parsing.
   - Regression coverage: `GeminiToolResponseSerializationTest.kt` covers object, plain text, empty output, arrays/scalars, and function name/call ID envelope.

2. **Gemini capability detection and Agent-tool eligibility**
   - Gemini streaming support is based on the distinct `streamGenerateContent` method; chat availability requires `generateContent`.
   - The Gemini catalog does not report per-model image/audio/video input or function-calling capability. The implementation no longer advertises image input and no longer uses an unverified hard-coded model-name allowlist for function calling.
   - Function-calling remains `UNKNOWN` until provider metadata or a trustworthy maintained source can establish support. `CloudAgentModelAdapter` therefore sends no tool schemas for those models. Cloud Agent now explicitly tells the user that Native Commands, Skills, and MCP tool calls are unavailable for a model without reported function-calling support, and disables the misleading quick-command/chip actions.
   - **Known capability limitation:** this is truthful fail-closed behavior, not Gemini Agent parity. Gemini Standard chat remains available for catalog models with `generateContent`; Gemini Agent tool execution remains unavailable until function-calling support can be established from an authoritative source. Do not describe Gemini Agent tools as working.

3. **OpenRouter catalog modalities and chat eligibility**
   - Input and output modalities are parsed independently from the catalog's explicit architecture metadata. Missing/empty/unknown fields remain empty (not reported), never default to TEXT.
   - A model is eligible for Gallery's text chat only when both text input and text output are explicitly reported. Explicit non-text-only input/output is unavailable; missing required modality metadata is unknown and the picker disables selection while showing “not reported”.
   - Picker selection now requires `CloudModelAvailability.AVAILABLE`. Paid/Unknown pricing acknowledgement remains a separate gate.
   - Regression coverage: `CloudCatalogCapabilityNormalizationTest.kt` covers Gemini method support, absent modality data, OpenRouter input/output eligibility, credential freshness, and fail-closed function-calling metadata.

4. **Settings restoration and durable feedback identity**
   - Cloud session initialization waits for provider-qualified saved settings to finish loading (or for the visible read-error fallback) before calling `initialize()`. Cancellation is rethrown rather than swallowed.
   - Chat text message IDs are now persisted in `ChatMessageProto.message_id = 32` and round-tripped by `ChatMessageMapper`. Older records with no ID receive a generated ID during restore.
   - Feedback restore and writes preserve coroutine cancellation. Feedback remains local and keyed by provider-qualified model identity plus stable assistant message ID.
   - Regression coverage: `ChatMessageIdentityMapperTest.kt` checks stable ID round-trip; the existing `CloudModelSettingsRestoreTest.kt` covers restoration/clamping/fallback.

5. **API-key refresh races and diagnostics**
   - Per-provider refresh jobs are cancelled on key replacement/removal. A credential-generation plus key-equality guard prevents stale results from updating UI state; the repository checks key freshness and coroutine cancellation before persisting a catalog response.
   - JS skill diagnostics no longer log secret prefixes, raw user input, resolved URLs, or structured result payloads. Cloud inference error messages retain HTTP status/request metadata but no longer echo provider response bodies that could contain sensitive details.
   - Regression coverage includes pure credential-generation/key freshness checks in `CloudCatalogCapabilityNormalizationTest.kt`. Race behavior still requires runtime test execution.

6. **Media storage and active-turn lifetime**
   - Persistent cloud transcript mapping no longer writes raw attachment bytes into the main chat DataStore; legacy bytes from earlier versions are dropped on restore. This avoids unbounded growth from repeated 12 MiB turns.
   - The active attachment is still passed to the provider and retained across Agent tool round-trips for that user turn. After the final answer, attachment bytes are stripped from the in-memory conversation history and the active-turn buffer is cleared; session close also clears buffers.
   - This deliberately changes the earlier Phase 5 promise: attachment bytes do not survive reopening a saved session. The user must reattach media after restoring a conversation.
   - Regression coverage: `CloudConversationHistoryMapperMediaPolicyTest.kt` checks that new transcript writes omit media bytes and legacy bytes are discarded; `CloudAgentModelAdapterTest.kt` checks media survives a tool round-trip but is released after the final answer.

7. **SSE timeout and HTTP behavior**
   - The line reader has an explicit 120-second idle timeout; the Android Ktor engine now has a 30-second connect timeout and 150-second socket inactivity timeout, leaving the transport socket timeout above the per-line SSE guard.
   - Provider response bodies are not copied into surfaced inference errors. Cancellation remains distinct from idle timeout.
   - Regression coverage: the existing `CloudSseTimeoutTest.kt` checks complete-line reads and idle timeout conversion. This is not yet a complete fixture suite for provider-specific SSE event parsing.

**Second-pass cross-cutting review**
- Static inspection still shows a distinct cloud runtime branch and provider-native `CloudModel` identity; the local `DefaultAgentRuntimeExecutor` remains model-backed, while cloud sessions use the native cloud adapter/factory path rather than LiteRT initialization.
- Cloud tool execution remains coordinator-owned: the adapter returns structured calls and does not execute tools. The cloud approval host routes supported native, shell, MCP, skill, biometric, media, and other approval flows through the existing explicit UI handling.
- Encrypted provider credentials use the Keystore-backed encrypted preferences file, and both full-backup and Android data-extraction/device-transfer rules exclude `cloud_provider_credentials.xml`.
- Shared local/cloud message rendering, timeline, composer text field, and composer action primitives are present in both chat surfaces. Local-only attachment/runtime behavior remains on the existing local path.
- These are source observations only. They do not prove DI graph construction, Compose rendering, HTTP compatibility, runtime behavior, or local Gemma regression safety.

**Additional issue caught during the second pass**
- The first correction edit left several catalog normalization helpers referenced but not defined in the repository source. The second pass caught this statically before the build; the missing modality parsing, Gemini streaming/chat eligibility, and credential freshness helpers have now been added to `CloudModelCatalogRepository.kt`. The second pass rechecked their definitions and call sites. This is precisely why the build follows the second inspection rather than preceding it.

**Focused regression test additions/updates now present (not executed)**
- Added/expanded: `CloudCatalogCapabilityNormalizationTest.kt`, `GeminiToolResponseSerializationTest.kt`, `CloudConversationHistoryMapperMediaPolicyTest.kt`, `ChatMessageIdentityMapperTest.kt`, and `CloudAgentModelAdapterTest.kt`.
- Existing focused tests retained: `CloudSseTimeoutTest.kt`, `CloudModelSettingsRestoreTest.kt`, `CloudConversationHistoryMapperTest.kt`, `CloudAgentModelAdapterTest.kt`, `NativeAgentRuntimeExecutorTest.kt`, pricing and identity tests.
- Remaining test gaps for later Phase 6 regression work: provider-specific Gemini/OpenRouter SSE fixture/parser tests (fragmented deltas/tool arguments, malformed/truncated streams, content blocks, usage/finish reasons, cancellation and retry boundaries); catalog pagination/HTTP fixture tests; Gemini/OpenRouter multimodal request serialization and URI-read/byte-limit tests; credential refresh race tests with a controllable fake source; and Compose/instrumented coverage for picker, settings restoration, feedback, attachment picker, and approval UI.

**Phase 6 disposition after inspection pass 2**
- The requested source corrections and focused regression test source additions are recorded. The second static inspection is complete for the reviewed Phase 1–5 integration paths.
- **Build gate:** ready to begin the first Shizuku debug APK build. The build is the next authorized action; it has not yet run.
- **Validation status:** all new/updated tests remain unexecuted; no APK has been produced. Build/compiler output will determine whether additional source corrections are needed before PC/JVM regression and CI.
- **Device/provider gates:** S21 installation and live Gemini/OpenRouter requests remain separate approval steps. No installation or provider call is authorized by the current build authorization.
**Second-pass follow-up corrections (after the inspection record above):**
- Rechecked CloudChatScreen settings restoration: initial session initialization is sequenced behind cloudSettingsLoaded; read failures use a visible defaults fallback and cancellation is rethrown. The History entry point is now disabled until settings restoration finishes, preventing a history-selection callback from initializing a session with transient defaults.
- Corrected the capability-disabled Agent UI: the Skills and MCP controls, like Native Commands and quick-command chips, are now disabled when the selected model does not explicitly report function-calling support. The prior pass had disabled only Native Commands/quick chips while leaving Skills/MCP controls interactive; this was caught and fixed.
- Corrected the model-settings persistence coroutine to rethrow CancellationException rather than swallowing cancellation in runCatching.
- Extended CloudAgentModelAdapter.generate cleanup so any failed or cancelled inference turn clears pending and active media buffers. Successful tool-call returns retain media across the same user turn; completed answers and session close continue to clear it.
- Added a regression test for failed-turn media cleanup. Static inspection also caught that the media round-trip test fixture did not declare image input despite the adapter's fail-closed MIME capability check; the fixture now explicitly reports IMAGE input.
- These changes are source corrections only. The new/updated tests remain NOT EXECUTED.

**Updated review disposition:** The requested source-review corrections are now complete for the reviewed paths, with the following deliberate limitation: Gemini's current catalog metadata does not establish per-model function-calling support, so Gemini Agent tool use remains unavailable rather than being falsely advertised. OpenRouter models may expose tools only when the provider catalog explicitly reports the relevant supported parameter. Do not call this full Gemini Agent capability parity.

**Build preparation:** The source review and focused test-source inspection are complete enough to begin the first Shizuku debug APK build. No Gradle build, test, CI run, APK generation, install, S21 action, or provider request has yet been performed. The build is the next gate; compile/test failures must be fixed and recorded before broader regression testing. S21 installation and live provider calls remain separately gated by explicit approval.

### Legacy progress crosswalk

| Previous label | New canonical home |
|---|---|
| C1 — source mapping and core contracts | Phase 1 |
| C2 — provider catalogs and initial inference adapters | Phase 1 (catalog/credentials) and Phase 2 (inference transport); split by actual dependency |
| C3 — cloud selection/runtime integration | Phase 3 for chat handoff; Phase 4 for Agent runtime/tool orchestration |
| C4 — cloud picker and chat route | Phase 3 |
| C5 — integration and parity | Phases 3–5, separated by the completion gates above |
| C6 — acceptance | Phase 6 |
| Shared-chat parity Phase 1 — message rendering | Phase 3 |
| Shared-chat parity Phase 2 — timeline/actions | Phase 3 |
| Shared-chat parity Phase 3 — composer | Phase 3 |
| Shared-chat parity Phase 4 — skills/MCP/approvals | Phase 4 |
| Shared-chat parity Phase 5 — capability parity | Phase 5 |
| Shared-chat parity Phase 6 — validation | Phase 6 |

### Sequencing rules

1. Complete and close Phase 2 before declaring Phase 3 complete. Shared UI source work already landed remains valid; it is not discarded or repeated.
2. Complete Phase 3 before closing Phase 4, while allowing Phase 4 design and safe preparatory contract work to proceed when it does not destabilize the shared chat baseline.
3. Complete Phase 4 before Phase 5 capability polish that depends on Agent selection, prompt or approval behavior.
4. Phase 6 is a single consolidated validation gate. Do not run partial tests/reviews/builds/CI/device checks during implementation.
5. Every phase status describes source implementation only until Phase 6. Never infer runtime success from a GitHub commit.

## Phase 2 implementation record — completed

### Final source baseline

- `CloudInferenceSource` exposes a cancellable `Flow<CloudStreamEvent>` contract, a compatibility fallback for non-streaming sources, and bounded retry helpers. Streaming retry is permitted only before the first event escapes.
- Gemini Developer API uses `streamGenerateContent` with SSE parsing; OpenRouter uses Chat Completions SSE with usage metadata requested. Both parse incrementally from Ktor response channels with a 120-second per-line idle timeout.
- Text deltas flow through `CloudAgentModelAdapter`, `StreamingAgentModel`, `AgentCoordinator`, `NativeAgentRuntimeExecutor`, and Gallery's existing `AgentEvent.StreamToken` path. Standard and Agent cloud chat share this runtime path.
- Tool-call fragments are assembled completely and validated as JSON objects before returning to `AgentCoordinator`. The adapter never executes tools. The coordinator retains exclusive control of registry dispatch, permissions, approvals and authoritative results.
- HTTP, provider-event and transport failures are normalized. Authentication, permission, rate-limit, quota, invalid-request, model-unavailable, network, server, content-policy and unknown categories are represented; available status, Retry-After and request IDs are preserved.
- Retries are bounded and restricted to eligible transient failures before any stream event is emitted. Cancellation is propagated. No request is replayed after visible text or structured tool-call output has been committed.
- Provider tool-call IDs are namespaced per adapter generation; assistant call envelopes and matching tool results are retained in provider-neutral transcript history and persisted before immediate tool-result UI callbacks.
- Gemini/OpenRouter usage and finish metadata, stream terminal checks, coordinator model-turn budgets, and the cloud 24-tool-call-per-user-turn cap are represented in source. Unknown/unsupported function-calling capability states remain text-chat capable but fail closed for tools.

### Phase 2 implementation slices

All seven implementation slices below are represented in source:

1. Cancellable provider-neutral streaming contract with a completed-result compatibility path.
2. Gemini and OpenRouter native SSE transports, incremental UTF-8 framing, tool-call assembly, usage/final events and cancellation.
3. Standard cloud chat token delivery through the shared Gallery event path.
4. Cloud Agent streaming integration with complete structured calls returned to the coordinator only.
5. Normalized provider/HTTP/transport error categories and response metadata.
6. Bounded retry only before a stream event or completed non-streaming response is committed.
7. Tool-call/result correlation, strict JSON validation, persisted multi-step transcript history and coordinator/call budgets.

> The chronological progress entries that follow are historical checkpoints. Any statement that Phase 2 was still open describes the state at that earlier checkpoint and is superseded by the completed implementation status above and the closure record below.

**Phase 2 status:** Source implementation is complete and the phase's implementation exit criteria are represented in source: both providers implement native streaming under the normalized contract; Standard/Agent cloud runtime consumes deltas through the coordinator; structured calls are fully assembled before dispatch; retries are bounded to pre-first-event failures; cancellation, idle timeout, normalized errors, usage/finish reasons, transcript correlation and coordinator/call budgets are handled. This is an implementation-status declaration only, not a claim of compile/runtime correctness. All validation remains deferred to Phase 6 under Brian's instruction.

**Validation hold:** No builds, tests, code reviews, CI checks, provider requests or device validation were run while making this roadmap update. Phase 6 remains deferred under Brian's explicit instruction.


### Phase 2 progress update — normalized provider failures (2026-12-05)

**Implemented in source:**
- Extended `CloudProviderException` to expose a normalized `CloudProviderError` while preserving the existing provider/status/message compatibility surface.
- Added status/message classification for authentication (401), permission (403), model unavailable (404), network timeout (408), invalid request (400/422), rate limit or quota exhaustion (429), server errors (5xx), content-policy hints, and unknown failures.
- Preserved optional `Retry-After` seconds and provider request IDs in the normalized error when supplied by the response.
- Updated Gemini Developer API and OpenRouter inference error paths to capture those response headers and attach them to the exception.

**Remaining Phase 2 work:** This is an error-contract improvement only. It does not implement automatic retries, real streaming, streaming UI consumption, or multi-turn streaming tool-call handling. Retry policy must be bounded and must never replay a request after a tool call/partial turn has been committed. Both inference adapters still reject streaming requests.

**Phase status:** Active; partially implemented. Normalized HTTP failure metadata now has a source implementation. Streaming transport and caller integration remain the largest open dependency.

**Verification:** No build, test, code review, CI, provider request or device validation was performed. The changes are unverified source edits under the validation hold.


### Phase 2 progress update — bounded safe retries (2026-12-05)

**Implemented in source:**
- Added a shared `CloudInferenceSource.generateWithBoundedRetry` wrapper with a strict maximum of three attempts (two by default).
- Retries only normalized network, rate-limit and server failures, plus recognized transport I/O/connection/request-timeout exceptions. Authentication, permission, quota-exhausted, invalid-request, model-unavailable and content-policy failures are not retried.
- Honors provider `Retry-After` metadata with a five-second upper bound; otherwise uses a short bounded delay.
- Propagates coroutine cancellation immediately and limits retry handling to exceptions rather than fatal JVM errors.
- Routed cloud Agent inference through the retry wrapper. The adapter still returns structured tool calls to `AgentCoordinator`; it does not execute them.

**Safety boundary:** This retry wrapper is used only around a single non-streaming inference request, before a response is returned to the coordinator. It cannot replay a native tool execution because tool execution happens after the adapter returns. It does not yet implement streaming retry semantics; a future streaming implementation must never restart after emitting text/tool-call deltas or after a turn has been committed.

**Remaining Phase 2 work:** Real Gemini/OpenRouter streaming transport and caller consumption, streaming-safe cancellation/error handling, provider-specific partial tool-call assembly, and bounded multi-step tool-call round trips remain open. This update does not close Phase 2.

**Verification:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — structured Agent tool-call history (2026-12-05)

**Implemented in source:**
- `CloudAgentModelAdapter` now records the assistant's structured tool-call envelope in its provider-neutral conversation history before returning calls to `AgentCoordinator`.
- The stored entry retains each provider call ID, function name and JSON argument payload. Subsequent coordinator turns can append the corresponding native tool results, preserving the assistant-call/tool-result relationship across multi-step conversations and session persistence.
- Tool execution remains exclusively in `AgentCoordinator` through the authoritative native registry and approval path.

**Remaining Phase 2 work:** This improves transcript fidelity but does not yet establish a complete bounded multi-call policy. Explicit coordinator turn/call budgets, real streaming transport and caller consumption, partial tool-call assembly, and streaming-safe cancellation/error behavior remain open.

**Verification:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — bounded cloud Agent tool calls (2026-12-05)

**Implemented in source:**
- Added a cloud Agent adapter limit of 24 provider-returned tool calls per user turn. The count is reset when the coordinator transcript advances to a new user turn, and is retained across intermediate model/tool-result cycles in the same turn.
- The limit is checked on the complete returned batch before it is handed back to `AgentCoordinator`, so an oversized batch is rejected before any member of that batch can execute.
- The existing `AgentCoordinator` model-turn limit (eight turns by default) remains in force. Actual tool execution and permission/approval handling remain in the coordinator.

**Remaining Phase 2 work:** Provider streaming transport and true caller consumption remain the largest blockers. Streaming-safe cancellation/error behavior and complete multi-step transcript handling still need implementation and integration. The cloud adapter call cap is an additional provider-side guard, not a replacement for coordinator execution policy.

**Verification:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — Gemini and OpenRouter streaming transports (2026-12-05)

**Implemented in source:**
- Extended `CloudInferenceSource` with a provider-neutral cold `Flow<CloudStreamEvent>` streaming contract. Collection cancellation propagates through the coroutine/HTTP request path; the existing completed-response `generate` contract remains available.
- Implemented Gemini Developer API `streamGenerateContent?alt=sse` transport. It reads SSE incrementally from Ktor's response channel, emits text deltas, captures usage/finish metadata, and returns structured function calls only after the provider event stream is assembled.
- Implemented OpenRouter Chat Completions SSE transport with `stream=true`. It incrementally emits text deltas, assembles fragmented tool-call IDs/names/argument JSON by provider call index, validates each completed argument payload as a JSON object, and emits complete structured calls before the terminal result.
- Both transports preserve HTTP status, Retry-After and provider request ID on non-success responses.
- Added incomplete-stream guards: Gemini must provide a terminal candidate/finish reason, and OpenRouter must provide its `[DONE]` marker. Incomplete responses are not presented as successful completed turns.
- No streaming retry is applied. Once any delta has been emitted, automatically restarting the request could duplicate visible output or tool-call intent; this remains deliberately fail-closed.

**Important integration gap:** This commit adds provider transport and event assembly only. The cloud Agent adapter and Standard/Agent chat event pipeline still consume the completed-response interface; they have not yet been connected to `CloudInferenceSource.stream`. Therefore this is not end-to-end token streaming and does not close Phase 2. Next implementation slice is to add a coordinator-safe model streaming callback, connect the cloud adapter to the stream flow, and ensure partial text/tool-call turns are represented and persisted without duplicating final text or bypassing native execution.

**Validation:** No build, test, code review, CI, provider request or device validation was performed. Source changes remain unverified under the owner-imposed validation hold.


### Phase 2 progress update — end-to-end cloud Agent/chat stream consumption (2026-12-05)

**Implemented in source after the provider transport slice:**
- Added an optional `StreamingAgentModel` contract without changing the existing `AgentModel` functional interface. Non-streaming model adapters remain compatible.
- Extended `AgentCoordinator.run` with model-turn-start and text-delta callbacks. It forwards deltas while retaining its existing sole authority over tool execution.
- Cloud `CloudAgentModelAdapter` now consumes `CloudInferenceSource.streamWithBoundedRetry`, forwards text deltas, collects complete structured tool-call events, and returns only fully assembled calls to the coordinator. It never executes tools.
- Assistant text accompanying a tool-call response is retained in the coordinator transcript and serialized together with the corresponding structured tool-call envelope for the next provider request.
- The coordinator's existing model-turn budget and the cloud adapter's 24-call-per-user-turn cap remain active. Provider tool-call batches are checked before being returned to the coordinator.
- `NativeAgentRuntimeExecutor` now forwards model text deltas as the existing `AgentEvent.StreamToken` events. It tracks the final model turn's streamed text and emits only any unstreamed suffix with the terminal event, avoiding the previous full-response duplication. Local models retain their existing non-streaming behavior.
- Because Standard Chat and Agent Chat both use the same cloud runtime/coordinator path, this connects provider deltas to the shared Gallery chat event pipeline without creating a separate cloud chat execution path.
- Added OpenRouter's `stream_options.include_usage` request flag so providers that support it can return usage metadata in the final stream chunk.

**Retry/cancellation safety:** Streaming retry is limited to transient failures before the first event escapes to the caller. After the first text/tool-call event, no automatic replay occurs. Coroutine cancellation is propagated; HTTP response failures preserve status, Retry-After and request ID. Native tool execution still begins only after the complete tool-call response returns to `AgentCoordinator`.

**Remaining Phase 2 work:** Source-level implementation now covers provider streaming and coordinator/UI event consumption, but phase closure still requires a focused pass over edge cases: transport error normalization for non-HTTP disconnects, Gemini function-call chunk identity/assembly guarantees, OpenRouter fragmented-call ordering/validation, usage/finish-reason consistency, and transcript correlation across restored sessions and multiple tool batches. The stream contract and adapter integration have not been validated. Phase 2 remains active and unverified.

**Validation:** No build, test, code review, CI, provider request or device validation was performed. The owner-imposed validation hold remains in effect.


### Phase 2 progress update — streaming transport hardening (2026-12-05)

**Additional source changes:**
- Added normalization for non-HTTP streaming disconnect/timeout exceptions into provider-scoped network errors while preserving cancellation and already-normalized provider failures unchanged.
- Made the streaming method a backward-compatible default on `CloudInferenceSource`. Existing deterministic/non-streaming source doubles can still operate through a single completed-result event; the production Gemini and OpenRouter implementations override it with native SSE transport.
- Added a pre-first-event-only streaming retry wrapper. It retries eligible transient failures only while no event has been emitted; after the first visible delta or structured call event, the request is never replayed.
- Corrected OpenRouter partial tool-call ID handling so an identifier is retained from its first fragment rather than accidentally concatenated if a provider repeats the field.
- The cloud adapter now uses the guarded streaming retry wrapper. Cancellation and failures after any emitted event are propagated without replay.

**Current Phase 2 implementation state:** Gemini and OpenRouter native SSE transport, text delta forwarding through `StreamingAgentModel` and `AgentCoordinator`, Gallery `AgentEvent.StreamToken` delivery, complete tool-call assembly before coordinator dispatch, bounded pre-commit retry, normalized HTTP/transport errors, and existing bounded coordinator/tool-call policies are now represented in source.

**Open implementation work before Phase 2 can close:** perform a non-validation implementation pass on provider-specific transcript edge cases and stream lifecycle semantics, including Gemini function-call identity across multi-part candidates, OpenRouter usage/finish-reason behavior, terminal event invariants, restored conversation correlation, and the behavior of a partially streamed assistant response when a later tool call or provider error occurs. These source changes remain unverified; Phase 2 is still active.

**Validation:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — terminal and policy safety guards (2026-12-05)

**Implemented in source:**
- The cloud Agent adapter now enforces a single terminal stream event: missing completion fails the turn, and any event arriving after completion is rejected.
- Content-policy-blocked and provider-error finish reasons are rejected rather than being surfaced as successful final answers.
- Structured tool calls are not dispatched when the provider marks the response as truncated by its output-length limit, content-policy blocked, or failed. The check occurs before the coordinator can execute any returned call.
- The cloud adapter still validates every completed tool argument payload as a JSON object and checks the per-user-turn tool-call cap before returning the batch.

**Remaining Phase 2 work:** Provider-specific semantics and transcript restoration still need a focused source pass, especially Gemini multi-part function-call identity and OpenRouter usage/finish-reason edge cases. The source implementation is still unverified and Phase 2 remains active.

**Validation:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — Gemini function-call and compatibility hardening (2026-12-05)

**Implemented in source:**
- Gemini streamed function calls are now accumulated by candidate-part index. Argument objects are recursively merged across fragments before a complete `CloudToolCall` is emitted, rather than overwriting earlier fragments.
- Gemini assistant function-call and function-response serialization now carries the synthetic/provider-neutral call ID where the API supports it, preserving the same ID across the request/result round trip.
- OpenRouter call IDs are retained from their first ID fragment; fragmented function names and JSON arguments continue to be assembled by call index.
- Added a compatibility fallback to the streaming contract for existing non-streaming inference-source test doubles/future adapters. Production Gemini and OpenRouter sources continue to use native SSE overrides.
- Added the missing Flow collector import for the cloud Agent adapter.

**Current status:** The provider streams are now consumed by the shared coordinator path and forwarded into Gallery's existing token events. The implementation still needs a source-only lifecycle/transcript edge-case pass before Phase 2 can be called complete. In particular, provider-specific call-ID semantics and all cancellation/error paths need to be checked together with restored sessions.

**Validation:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — stream idle timeout and provider transcript fidelity (2026-12-05)

**Implemented in source:**
- Added a bounded 120-second per-line idle timeout to both SSE readers. A stalled provider stream is converted to a network transport failure; the pre-first-event retry policy may retry it, but a timeout after any emitted event is not replayed.
- Gemini function-call argument fragments are recursively merged by candidate-part index, and provider-neutral call IDs are included in Gemini function-call/function-response history serialization.
- The provider-neutral conversation mapper already preserves role, content, call IDs, tool names, call arguments and tool-result correlation in persisted cloud session history; the adapter's updated assistant text-plus-tool-call grouping now feeds that mapper a coherent assistant envelope.
- OpenRouter streaming requests explicitly request usage metadata and retain fragmented call IDs/names/arguments until the terminal event.

**Phase 2 status:** Provider transport, chat event consumption, bounded pre-commit retry, stream idle handling, structured tool-call assembly, and coordinator-owned execution are now implemented in source. Remaining work is a final source-only consistency pass for edge cases and any missed provider/session lifecycle paths. This remains implementation work, not validation. Phase 2 is not yet marked complete.

**Validation:** No build, test, code review, CI, provider request or device validation was performed.

### Phase 2 progress update — stream terminal, provider error and call-ID hardening (2026-12-05)

**Implemented in source:**
- Gemini streaming now recognizes prompt-level safety/content blocks and maps the provider's safety-related finish reasons (including blocklist/prohibited-content and related policy outcomes) to the content-filter result instead of treating them as a successful empty answer.
- OpenRouter SSE now detects provider error objects delivered inside an otherwise successful HTTP stream and raises a provider-scoped error with available status, message, Retry-After and request ID metadata.
- OpenRouter completion now requires both the [DONE] marker and a recognized terminal finish reason. A transport close or malformed terminal response cannot silently become a successful empty assistant turn.
- Cloud Agent tool-call IDs are now namespaced by adapter generation and call index, while retaining a sanitized provider ID suffix. This prevents providers that omit IDs (Gemini) or reuse them from colliding with the coordinator's conversation-wide duplicate-call guard.
- The namespaced IDs are persisted in the assistant tool-call envelope and reused by subsequent tool-result transcript entries, keeping restored multi-step history internally consistent.

**Current Phase 2 assessment:** The repository already contained the provider SSE transports, the streaming adapter contract, coordinator delta forwarding, and Gallery's StreamToken delivery. This pass hardened previously open edge cases rather than adding a second streaming implementation. Standard and Agent cloud chat share the same runtime/coordinator route. Tool calls remain buffered until complete, validated as JSON objects, and handed to the coordinator; no partial call is ever executed.

**Still open before phase closure:** A final source-only pass remains for Gemini multi-candidate/part identity assumptions, OpenRouter providers that omit finish reasons or usage chunks, stream failure after visible partial text, and restored transcript round trips with multiple tool batches. Phase 2 remains active pending that pass and later explicit validation authorization.

**Verification:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 progress update — capability-safe text-only cloud models (2026-12-05)

**Implemented in source:**
- Cloud models that do not support function calling are no longer rejected for ordinary text inference.
- Such models receive no provider tool schemas, and the adapter exposes an empty model-visible tool allowlist to the coordinator. A hallucinated/unsolicited tool call therefore cannot be dispatched through the normal visible-tool policy.
- Models advertising function-calling support retain the existing native tool schema and coordinator execution path.

**Why this belongs in Phase 2:** Provider capability declarations must govern which request features are sent without disabling otherwise-supported text chat. This preserves a common chat experience while failing closed for unsupported Agent tool execution.

**Validation:** No build, test, code review, CI, provider request or device validation was performed.


### Phase 2 clarification — unknown tool capability fails closed (2026-12-05)

The capability gate now exposes/sends native tool schemas only when the provider catalog explicitly declares function calling as **supported**. Both **unsupported** and **unknown** capability states remain usable for text chat but receive no tool schemas and have an empty coordinator-visible tool allowlist. This avoids assuming that an unverified model capability is available.


### Phase 2 implementation closure (2026-12-05)

**Status: SOURCE IMPLEMENTATION COMPLETE — UNVERIFIED.**

The Phase 2 implementation gate is now met in source:
- Gemini Developer API and OpenRouter both expose native SSE streaming through the provider-neutral `CloudInferenceSource` contract.
- UTF-8 line/event consumption, text deltas, usage and finish metadata, provider request IDs, partial tool-call assembly, JSON object validation and terminal-event checks are implemented.
- Cloud Standard/Agent inference consumes provider streams through `StreamingAgentModel` and `AgentCoordinator`; Gallery's existing `AgentEvent.StreamToken` pipeline receives deltas.
- Complete structured tool calls are returned to the coordinator only after the stream terminates. Native tools are never executed by the provider adapter.
- Transient retries are bounded and permitted only before the first stream event; non-streaming retries are bounded; cancellation is propagated; stream idle timeout is bounded.
- HTTP and transport failures are normalized, and response status, Retry-After and provider request IDs are preserved where available.
- Tool-call/result IDs and structured transcript entries are retained across provider requests and persisted cloud session history. Existing coordinator model-turn limits and the cloud per-user-turn call cap remain active.
- Unsupported/unknown function-calling capability states remain usable for text chat while tool schemas and dispatch visibility fail closed.

**Known scope boundary:** Multimodal attachments and other capability-specific polish are Phase 5 work, not Phase 2 blockers. This closure does not claim any build, test, static review, provider, or device success.

**Validation hold remains active:** No build, test, code review, CI, provider request or device validation was performed. Phase 6 remains deferred until Phases 1–5 implementation is complete and Brian explicitly authorizes validation.

**Next canonical phase:** Phase 3 — finish shared local/cloud chat experience (timeline, empty/loading/error states, footer/actions, composer and history/task behavior). Phase 4 Agent skill/MCP selection and approval UI remains dependent on Phase 3 completion.

### Phase 2 progress update — persist correlated tool results during interrupted turns (2026-12-05)

**Implemented in source:**
- Added an optional `AgentConversationHistoryObserver` extension for model adapters that maintain provider-native transcripts. Existing local model adapters are unaffected.
- `AgentCoordinator` now appends each completed TOOL message to coordinator history, notifies the optional observer, and only then publishes the authoritative tool-result callback. This ordering ensures the cloud transcript is updated before the chat ViewModel's immediate persistence callback runs.
- `CloudAgentModelAdapter` implements the observer and appends the exact tool result, call ID and tool name to its provider-neutral conversation history.
- A session saved immediately after a tool completes, including when the app is interrupted before the next provider request, now retains the assistant tool-call envelope and its matching tool result. This closes a transcript-loss window in multi-step cloud Agent turns.

**Post-closure hardening:** This implementation closes the previously identified mid-turn persistence gap. Streaming cancellation and failures after visible deltas intentionally do not replay or persist incomplete assistant turns; completed tool results are preserved before persistence.

**Verification:** No build, test, code review, CI, provider request or device validation was performed.
### Phase 2 progress update — provider error classification and transcript checkpoint ordering (2026-12-05)

**Implemented in source:**
- Extended stream transport normalization to inspect nested causes, so wrapped I/O, timeout, connection and unresolved-address failures are consistently surfaced as provider-scoped network errors. Cancellation remains unmodified.
- Improved provider error classification so explicit safety, content-policy, moderation and policy-block messages are classified as content-policy failures even when a provider uses HTTP 400/422 for the event.
- OpenRouter now accepts a complete, JSON-validated tool-call batch followed by [DONE] when an OpenAI-compatible upstream omits `finish_reason`, inferring TOOL_CALLS from the complete structured batch. Text-only streams still require a recognized terminal finish reason.
- Added an optional coordinator-to-model transcript observer. The coordinator now appends a completed tool result to its own transcript, notifies the cloud adapter, and only then publishes the result callback that triggers session persistence.
- Cloud adapter transcript history now includes the exact tool result and matching namespaced call ID before mid-turn persistence. This protects restore behavior if the process stops after a tool finishes but before the next model request.

**Phase 2 status:** The canonical status remains **SOURCE IMPLEMENTATION COMPLETE — UNVERIFIED**. This follow-up hardens nested transport-error normalization, moderation classification, OpenRouter terminal compatibility, and mid-turn transcript persistence. It does not change the validation hold.

**Verification:** No build, test, code review, CI, provider request or device validation was performed.
### Phase 2 post-closure implementation confirmation (2026-12-05)

**Final source status: SOURCE IMPLEMENTATION COMPLETE — UNVERIFIED.**

The final source-only implementation pass added:
- Gemini prompt-block and safety finish-reason handling.
- OpenRouter in-band error-event handling and safe inference of TOOL_CALLS for complete validated tool batches when an upstream omits finish_reason.
- Per-generation namespaced cloud tool-call IDs to prevent false duplicate-call rejection across turns.
- Nested transport-cause normalization and explicit moderation/content-policy classification.
- A 120-second idle timeout applied to both Gemini and OpenRouter SSE line readers.
- Coordinator-to-adapter tool-result transcript observation, ordered before the chat persistence callback, so interrupted multi-step turns retain completed tool results.

These changes complete the remaining Phase 2 source implementation items. **They do not establish compile, test, provider, or device correctness.** The user-imposed validation hold remains in force: no builds, tests, code reviews, CI checks, provider requests or device validation until the consolidated Phase 6 gate is explicitly authorized after Phases 1–5 are implemented.

**Next canonical phase:** Phase 3 — complete shared local/cloud chat experience. Phase 2 should not be reopened for validation until Phase 6.

### Phase 3 progress update — shared assistant message footer (2026-12-05)

**Implemented in source:**
- Added SharedChatAgentMessageFooter to ui/common/chat/SharedChatMessageChrome.kt as the single provider-neutral assistant footer.
- Migrated local ChatPanel and cloud CloudChatScreen to the shared footer. Both now use the same latency presentation, copy action sizing/icon/accessibility label, and optional TTS availability/content gating.
- Kept clipboard ownership and session/provider callbacks in each screen. The shared component presents actions; it does not own a model, session, clipboard service, or inference runtime.
- This removes a visible local/cloud difference in assistant-message footer controls without changing cloud execution or the local Gemma path.

**Commits:**
- 4cda9d4b20ba2929843d84bfd9f3af996c377e0f — add shared assistant message footer.
- 607e3144196073f9acb3fc3abbc214eff406fca9 — use shared footer in cloud chat.
- 1f7837dd2b6abc01e007489788c7d5447c6076d7 — use shared footer in local chat.

**Remaining Phase 3 implementation work:**
- Finish shared empty-state and prompt-affordance behavior, including consistent first-use/loading/error presentation.
- Consolidate user-message actions (including Run again) where provider semantics permit.
- Complete composer state/accessibility parity and identify which optional actions are provider-capability-specific. Do not expose unsupported or inert attachment/voice controls; Agent skill/MCP selection and approvals remain Phase 4, and multimodal support remains Phase 5.
- Review conversation restore/new-chat/history transitions for consistent task/model identity and state reset behavior.

**Verification:** Source changes committed through GitHub only. No build, test, code review, CI, provider request, or device validation was performed. The owner-imposed validation hold remains active; this is not a runtime-success claim.

### Phase 3 progress update — shared message action footers (2026-12-05)

**Additional source implementation:**
- Added SharedChatUserMessageFooter alongside SharedChatAgentMessageFooter in SharedChatMessageChrome.kt.
- Migrated local and cloud user-message Run again actions to the shared footer. Visibility remains controlled by the local model's existing showRunAgainButton capability; cloud currently exposes the action for its supported text conversation path.
- Replay behavior remains screen-owned: local calls onRunAgainClicked with its Model/message, while cloud resubmits the exact user text through the selected cloud model. The shared component does not change provider/session semantics.
- Local and cloud assistant footers now share latency, copy, and optional TTS presentation; user footers share the Run again label, control, and enabled-state treatment.

**Additional commits:**
- be2bd89fc74752a734cc8af4cd332f632f60dec7 — add shared user-message retry footer.
- b47c7f43bf0d42a9b7117fa0a64c3d0dad033d4c — use shared retry footer in cloud chat.
- 65dc7bd24ead56c8bc7450d4a1ceef6d66c7b47e — use shared retry footer in local chat.

**Phase 3 remains in progress.** Empty-state/prompt parity, consistent first-use/loading/error presentation, composer accessibility/state details, and history/new-chat transition consistency remain open. Agent skill/MCP controls remain Phase 4; multimodal attachments and voice parity remain Phase 5.

**Verification:** Source changes committed through GitHub only. No build, test, code review, CI, provider request, or device validation was performed. The owner-imposed validation hold remains active.

- Follow-up source-only correction: 89fce8d28748c550767912e81ad8c5169d4e963a adds the explicit Compose icon/size imports used by the shared footer. This is a source edit only, not compile verification.

### Phase 3 progress update — shared first-use and initialization states (2026-12-05)

**Implemented in source:**
- Added SharedChatSessionState.kt with provider-neutral SharedChatLoadingState and SharedChatEmptyState composables.
- CloudChatScreen now shows a centered preparation state while a cloud session initializes/restores and a first-use empty state once initialization completes with no messages. The displayed provider/model name comes from the selected cloud identity; no local Model is created.
- Local ChatPanel now uses the same SharedChatLoadingState inside its existing animated initialization overlay, preserving its first-initialization visibility policy while sharing the actual loading presentation.
- Existing cloud initialization errors remain surfaced as errors; the new empty state is suppressed when initialization has failed.
- The shared state components own presentation only. Provider/session initialization, retry, history selection, and error ownership remain in their respective screens.

**Commits:**
- ef6d218c22273ebce75e122ab7dbb7dc89442d88 — add shared chat loading and empty states.
- 9fd711d3b3564a46c15785856c173d074c1e765c — integrate cloud loading and empty states.
- 28186d5113640fc42ccae67a3e434eca3b93e2a9 — migrate local initialization content to shared loading state.

**Remaining Phase 3 work:**
- Align richer local prompt suggestions with an equivalent provider-neutral cloud first-use affordance where the task supports them.
- Improve cloud initialization error recovery and make loading/error transitions consistent for new chat and history restoration.
- Complete composer state/accessibility parity and history/session transition consistency.
- Keep unsupported cloud attachments and local-only controls undisplayed; Agent skills/MCP selection and approval UI remain Phase 4, and multimodal parity remains Phase 5.

**Verification:** Source-only commits through GitHub. No build, test, code review, CI, provider request, or device validation was performed. The owner-imposed validation hold remains active; no runtime behavior is claimed as verified.

### Phase 3 progress update — recoverable session initialization errors (2026-12-05)

**Implemented in source:**
- Added SharedChatErrorState to the provider-neutral chat session-state components. It presents an error title, detail, and explicit action while leaving retry ownership with the caller.
- CloudChatScreen now renders initialization failures through the shared error component and exposes Retry, which reruns the existing initialize() flow for the selected provider/model/task. No provider transport or inference adapter behavior was changed.
- The error state is distinct from the empty state; failed initialization does not falsely imply that a new conversation is ready.

**Commits:**
- f3c86f0aea93e4b7140e149f13218407abaf799a — add shared recoverable session error state.
- 334da4f4bdaad2b688359457a9e6f78a32236dd9 — integrate retry presentation into cloud chat.

**Phase 3 remaining:**
- Add task-appropriate first-use prompt affordances without fabricating local Model dependencies or exposing unsupported controls.
- Complete composer accessibility/state parity and review history/new-chat transition handling as source implementation only.
- Keep Agent skill/MCP controls in Phase 4 and multimodal attachment/voice parity in Phase 5.

**Verification:** Source-only GitHub commits. No build, test, code review, CI, provider request, or device validation was performed. Validation remains held until the authorized Phase 6 gate.


### Phase 3 implementation closure — shared local/cloud chat experience (2026-12-05)

**Status: SOURCE IMPLEMENTATION COMPLETE — UNVERIFIED.**

The Phase 3 source implementation now provides a common local/cloud chat presentation and consistent session transitions:

- Shared provider-neutral message body, timeline, message header/bubble chrome, assistant action footer, user Run again footer, loading state, empty state, and recoverable initialization-error presentation.
- Local Gemma and cloud sessions use the shared message/footer components while retaining provider/runtime ownership in their respective screens and ViewModels.
- Shared composer surface, text field, action-row geometry, and send/stop control are used by both paths. The shared text field retains Gallery's accessible prompt-input description and typography.
- Cloud composer now follows the same IME inset behavior as local chat. Its draft and initialization state are scoped to the selected provider/model and task, and a new-chat/history-restore/retry initialization clears stale draft text before switching session context.
- Cloud history remains filtered by task ID plus provider-qualified model identity. History restore, delete-active, delete-all, and New Chat continue through the existing session initialization path; no synthetic local Model is introduced.
- First-use cloud state gives a clear task/model-specific invitation and uses the task's existing input placeholder. The current Task contract does not expose a provider-neutral prompt-template collection, so no fabricated example prompts or local-model-bound template dependencies were added.
- Unsupported cloud attachment, local-only settings, and Phase 4 Agent skill/MCP selection/approval controls remain undisplayed. Multimodal and other capability-specific parity remains Phase 5.

**Additional commit:**
- 877f9249c2b0fa88f6357c9ee461edcb6777a681 — reset cloud composer across session transitions and align IME insets.

**Phase 3 closure boundary:** This closes shared text-chat presentation, composer, first-use/loading/error, and history/new-chat transition implementation. It does not claim feature parity for attachments, voice input, local-only controls, or Agent skill/MCP selection and approval; those remain in their canonical later phases.

**Verification:** Source-only GitHub implementation. No build, test, code review, CI, provider request, or device validation was performed. The owner-imposed validation hold remains active. Phase 6 remains deferred until Phases 1–5 source implementation is complete and Brian explicitly authorizes validation.

**Next canonical phase:** Phase 4 — Cloud Agent integration (provider-neutral skill/MCP session configuration, shared selection UI, and native approval presentation).


### Phase 4 progress update — cloud Agent native commands and MCP integration (2026-12-05)

**Status: IN PROGRESS — SOURCE IMPLEMENTATION ONLY.**

**Native command catalog reuse**
- Cloud Agent route now receives the shared AgentTools dependency from the application Hilt graph.
- Cloud Agent chat reuses the exact existing NativeCommandSuggestions composable and NativeCommandCatalog; it does not fork or duplicate command labels/prompts.
- Selecting a catalog item submits the exact phrase through the cloud Agent runtime. NativeAgentRuntimeExecutor performs DeterministicIntentResolver dispatch before optional model inference, so catalog commands retain deterministic routing and authoritative native execution.
- Cloud approval host handles the native capability and shell approval requests emitted by that shared runtime.

**MCP integration**
- CloudOptionalAgentModelSessionFactory now converts Gallery's existing additional ToolProviders through LegacyGalleryToolDispatcher and projects MCP tool definitions alongside the selected native capability groups.
- The cloud Agent UI exposes the existing McpManagerBottomSheet. Server and per-tool selections are loaded from the existing manager and persisted through its existing ViewModel.
- CloudAgentApprovalHost presents the existing McpToolCallPermissionDialog. ALWAYS_ALLOW is persisted against the matching server/tool; one-time approval and denial retain the existing PermissionResult contract.
- Manager changes rebuild the cloud session using the active persisted conversation when available, so the selected provider/model identity and conversation history remain in the existing cloud session pathway.

**Safety boundary**
- Cloud-visible legacy tool schemas are currently limited to discover_mcp_tools, get_mcp_tool_schema, and run_mcp_tool, whose execution path has the MCP approval dialog.
- Skills/JavaScript and other legacy Gallery tools are intentionally not exposed yet. Their WebView execution, side effects, and matching action UI must be integrated before they can safely be offered to cloud sessions.
- CloudAgentApprovalHost fails closed for action types without a connected cloud handler. It does not grant permissions or execute tools itself; execution remains in AgentCoordinator/AgentToolExecutor and the existing authoritative registry.
- Native Commands uses the existing catalog, not task example-prompt templates. The catalog is deterministic command affordance data and is independent of Task prompt templates.

**Commits recorded:**
- cdd6e6e330cacec22d1ef2aa642d2263ebb11239 — expose shared AgentTools through an application entry point.
- fa339252b68963d96c3d6c3c15d8bc4ab0f0af76 — add fail-closed cloud Agent approval host.
- 4f5a31e0dd6af69008c94543d79da450a5766863 — project Gallery Agent tool providers into cloud sessions.
- c071a20f232519795dd20f9bdb6a956c13e5f8f7 — add cloud Agent Native Commands and MCP controls.
- 2f0f2f777ef974da917ed0df4727d12b76b0f3fe — inject shared AgentTools into the cloud Agent route.
- 08ca4572cd7d97018e2de015458120e8d8118695 — connect the MCP approval dialog to the cloud action host.
- 26243b6703ab4a5459a22f15ac5f3b1fbc4f3c1d — wire cloud Agent approval host into chat.
- b7c2bce8b4bc74225a373f83ae34e6776122cacf — restrict cloud-visible legacy tools to MCP until other action hosts are connected.
- 039402ee4013464bc9c95c3920f24221da71bc37 — keep unsupported cloud skill actions out of the Agent UI.
- 36f13a3e363238a08b6215c785394ed1aa73963f — consolidate cloud Agent chat imports.

**Remaining Phase 4 work:**
1. Integrate the Gallery skill/JavaScript execution path, including WebView lifecycle, skill progress, secret prompts, and returned side effects; then expose skill selection and schemas to cloud Agent.
2. Complete native action-host parity for supported cloud Agent operations (document tree, media, speech, sharing, settings, biometric and runtime permission actions), preserving explicit denial and cancellation behavior.
3. Reconcile selected skills and MCP servers/tools into a provider-neutral immutable Agent session configuration; ensure selection changes rebuild the active cloud session without losing transcript or racing an in-progress turn.
4. Ensure session restore, new chat, task/provider/model changes and selection changes keep the same enabled capability snapshot and exact approval semantics.
5. Complete cloud Agent capability-disclosure and unavailable-feature messaging once the supported action surface is final.

**Verification:** Source edits committed through GitHub only. No builds, tests, code reviews, CI, provider requests, or device validation were run. The owner-imposed validation hold remains active. Phase 4 is not complete and runtime success is not claimed.


**Phase 4 follow-up — native command and speech affordance closure:**
- The cloud Agent control row uses the existing Native Commands sheet and exact deterministic catalog phrases; this is not the Task example-prompt template list.
- The cloud approval host now routes SpeakTextToolAction through Gallery's shared TtsPlaybackController when available; unavailable TTS completes the action as unsupported rather than claiming speech occurred.
- The cloud Agent capability disclosure now accurately distinguishes connected Native Commands/MCP from the still-pending skill/JavaScript and other device-action surfaces.
- Follow-up commits: 53ad6d2343a6f9d12612dd6e0efbda963bbbbaf3 (cloud Agent speech action support), 6135a310384165b748ac75e4bfe55580034c9131 (capability disclosure), 94f8bf2d303711dd80288ea0a87c854aed91df1d (approval host call formatting).


### Phase 4 UI parity correction — Native Commands placement
- Compared the existing local Gemma Agent UI in `AgentChatScreen.kt` with the Cloud Agent UI in `CloudChatScreen.kt`.
- Confirmed the canonical Gemma Native Commands affordance is part of the bottom quick-action row in the empty-chat state, alongside the Agent skill prompt chips. It is not a persistent toolbar row above the composer.
- The Cloud implementation had introduced a separate, always-visible row button. Corrected it: Cloud now places Native Commands at the bottom of the empty-chat state, reuses the exact existing `NativeCommandSuggestions` sheet/catalog, and matches the local FilledTonalButton icon size, spacing, content padding, label, and enabled-state rule.
- Cloud retains its provider-native send path after a command is selected; it adds the exact catalog prompt to the Cloud transcript and submits it to the Cloud runtime. No separate command catalog or fabricated command list was created.
- The Cloud empty-state row currently contains Native Commands only; the local row also contains skill prompt chips. Those remain a distinct Phase 4 skill integration item and are not represented as functional Cloud controls until skill execution is connected.
- Source-only change; no builds, tests, reviews, CI, provider calls, or device validation performed.
- Commits: `586e7da97309d2ca8f01c74ef297ff91facfa778`, `0f75681f8c3482e5eeb5be80159c9aec6c9efc09`, `e3b12959435bce6be85e0ae62d5c37e3e4386fa4`.

- Follow-up parity detail: Cloud now also hides the empty-state Native Commands quick action while the IME is visible, matching Gemma's empty-state visibility behavior. Commit: `09cdd49ab5ce0a1c360e128b485ac02837423ce4`.


### Phase 4 progress — Gallery skill execution and selection bridged into Cloud Agent
- Cloud Agent now exposes the existing Gallery skill tools from the same `AgentTools` provider: `discover_skills`, `load_skill`, and `run_js`, alongside the existing MCP discovery/schema/run tools. The provider adapter only exposes their schemas; actual calls still flow through the existing coordinator and Gallery tool dispatcher.
- Replaced the cloud approval host's unconditional rejection of `CallJsToolAction` with a Gallery `GalleryWebView`-backed JS execution surface using the existing local-asset-aware `BaseGalleryWebViewClient`, the `AiEdgeGallery.onResultReady` bridge, safely quoted JSON arguments/secrets, bounded page-load and execution waits, and cancellation propagation.
- Replaced the cloud approval host's empty response to `AskInfoToolAction` with the existing `SecretEditorDialog`; the skill receives the user's value through the existing deferred action result and retains the existing secure DataStore secret persistence in `RunJsTool`.
- Cloud Agent now loads skills through `SkillManagerViewModel.loadSkills(model = null)` before initializing the cloud session; it does not create or fabricate a local `Model`.
- Cloud Agent now expands the existing Gallery Agent system prompt with the same skill-discovery instruction and MCP discovery prompt used by local Agent Chat. Full skill instructions remain on-demand through `load_skill`.
- Reconnected the existing `SkillManagerBottomSheet` and the existing skill try-out chips to Cloud Agent. Selecting skills rebuilds the cloud session from the active persisted transcript where available. The default-disabled `learn-something-new` chip remains hidden for Cloud, matching non-E4B local behavior.
- The Cloud skill JS host currently returns the skill's raw result to the coordinator. Rich image/webview result presentation and live skill progress-panel rendering remain outstanding parity work; these must be connected before claiming full skill UI parity.
- Remaining Phase 4 work: complete cloud native action-host parity (runtime permission, biometric, photo capture, document tree, media playback, sharing, and settings); render skill progress and rich skill image/webview outputs; finalize provider-neutral immutable skill/MCP session snapshot and safe rebuild semantics; then reconcile approval/cancellation and transcript restoration behavior.
- Source-only changes; no builds, tests, reviews, CI, provider calls, or device validation performed.
- Implementation commits: `c665a88d443a58e2f79218e217812de592b3fde8`, `221f86131b59108e403599bbb5163f8012af1415`, `83e18a83b58f87bb69abe68b37f4df3c0409903b`, `3040978596bf90f75efe472d2535b45171dd9b1e`, `2ce687d7f1f25851b19d362d72f30b48cb07ae1b`, `4290292d714f9ecfc6b42e386bf794d88e1bcba9`, `f7c7cc8979222c317e8bb54942cd7744e7b56d15`.


### Phase 4 progress — native action parity, skill output rendering, and frozen session capability snapshot
- Cloud Agent approval host now handles the same Gallery action types as the local Agent screen for runtime Android permission requests, biometric authentication, photo capture, document-tree selection, media playback, Android share chooser, notification-listener settings, and accessibility settings. Unsupported actions remain fail-closed.
- The existing local media playback dialog was made package-internal and reused by the Cloud host rather than creating a second player UI.
- Added provider-neutral Cloud timeline progress updates for skill/MCP progress actions.
- Added a typed `SkillResultToolAction` emitted by `RunJsTool` for rich image/webview results. Cloud chat now renders returned skill images and embedded webviews through the shared chat message timeline. Existing local result fields and behavior are retained.
- Added `CloudAgentSessionConfiguration` and MCP tool selection identity to `AgentRuntimeConfig`. Cloud initialization captures selected skill names, enabled MCP server URLs, and enabled server/tool pairs. The Cloud provider adapter freezes the legacy skill/MCP tool-schema allowlist from that snapshot for the lifetime of the session; selection changes rebuild from the current persisted transcript where available.
- Remaining Phase 4 work: reconcile tool-action cancellation/lifecycle when the Cloud screen is disposed or a session is replaced; confirm skill and MCP progress updates do not leak across sessions; complete transcript-preserving rebuild behavior for unsaved active turns; finish capability disclosure and unavailable-action copy; and close any remaining native permission/action gaps.
- Source-only changes; no builds, tests, reviews, CI, provider calls, or device validation performed.
- Additional implementation commits: `bff1ac9a2d61bb3a3348be89e13fdd01dc5234c0`, `4689030b6a4e215483ed8ef83870d3c7f6449f7e`, `06202a210822294ed0e3b2606738d81f1648a25a`, `af6a8694e843d4ebf47b16e1afa985d325a9a25e`, `69181fade50c67a318759b5981217aadfb9e32e4`, `4a861de70d4fced655aba7984207c613fd3f0e0a`, `3dc50cb24407c9157e4992b85b71d153cd75d2cc`, `1c1622c72e15d6e9745950378a16a7ddc4f4d2f4`, `84d523cc8687eb4fb5e19ca73384d838e3991cb1`, `d10a6cae59531e3e47c89a51e0368534f0ed2a04`, `acf28860307d73a21b89e51178731712d4ec5cd6`, `ebb22b73e12b24983142e817a0ac46c87ca77536`, `f87d70edb92102eeb7987e69fb6ae3d5f0597d4b`, `542d07ab3cc25dd2bd4c46ab88686a35dcee70f1`.


### Phase 4 follow-up — action lifecycle and progress isolation
- Cloud approval host now tracks outstanding deferred action requests and completes them with explicit denial/empty/error results when the Cloud Agent screen is disposed. Pending biometric prompts are cancelled; photo, document-tree, permission, media, MCP, native, shell, artifact, remote-image, secret, and JavaScript actions fail closed.
- Cloud skill progress panels now start a fresh panel for each user turn rather than appending new-turn activity to a previous turn's panel.
- Source-only changes; no builds, tests, reviews, CI, provider calls, or device validation performed.
- Commits: `a57bf0e14e99277bfb73942f0bf74b6bbf6df669`, `5dce8bb4af6c0dd258e18cc8ba29e014db42acb7`.


### Phase 4 UI parity follow-up — skill/MCP composer controls
- Compared the local Gemma `MessageInputText` toolbar with Cloud Agent's custom shared composer.
- Moved Cloud Skills and MCP selectors into the composer action row and matched the local OutlinedButton treatment, localized labels, circular count badges, content padding, spacing, and enabled-state behavior. Removed the separate FilledTonalButton row above the composer.
- Cloud Agent empty-state quick actions continue to reuse the exact Native Commands catalog and the same skill try-out chips as Gemma.
- Updated the capability disclosure to accurately state that cloud input is text-only while Gallery native actions remain approval-gated.
- Source-only changes; no builds, tests, reviews, CI, provider calls, or device validation performed.
- Commits: `5808ff9f957b0fed275b93a6a1f449d2fbc71f8f`, `c30e3a2b7d930f42034a3cb89aae9e0b03ad8824`.


### Phase 4 follow-up — persisted Cloud Agent capability snapshots and transcript-safe rebuilds
- Extended the chat-history protobuf with an optional provider-neutral Cloud Agent capability snapshot containing selected skill names, enabled MCP server URLs, and enabled server/tool pairs. The field is optional so previously saved conversations remain readable.
- Added deterministic domain/protobuf conversion for capability snapshots. Snapshot writes are included in the same ChatSessionProto update as UI messages and the structured cloud transcript; ordinary later saves preserve the existing snapshot when no replacement is supplied.
- Cloud session initialization now restores the saved snapshot when present and falls back to the current UI selection for older conversations without the field.
- Skill/MCP selection changes explicitly rebuild the runtime using the newly selected capabilities while retaining the selected conversation's persisted UI transcript and provider-neutral transcript. Ordinary history restoration continues to use the original saved capability snapshot.
- Existing cloud session transition cancellation, screen-disposal action denial, structured transcript restoration, provider/model/task keyed history, new-chat reset, approval-gated native actions, and text-only capability disclosure remain in place.
- Phase 4 source implementation is now recorded as complete. This is an implementation milestone only: UNVERIFIED. No builds, tests, code reviews, CI, provider calls, or device validation were run, per the project validation hold. Phase 6 remains reserved for consolidated integration/acceptance after explicit authorization.
- Commits: 7c34efe056b32aa36ecf55c58501777594016b59, bed824e561f2a4d1be6c1a4a6224578fde99a7b8, aba0296a93c7e99179fc23c0ddb1abce4be651cc, 34a15714aaccfb0b3a03b8e1aaf2d37148474cdc, b603ed9ac2872485fb41d9e611bd6cd34f28e53e, fccd9d75ad08e57419e6aac0065cf064d4a20a83, 924105783c0ea895a07b8c0ff1a58340170cddc5, 6fba9e67f0da889024f4b7d005d7e88cf75d0eda.


## Phase 5 implementation record — source complete, unverified

### Slice 1 — capability and pricing transparency in the cloud model picker
- Cloud model entries now surface the catalog's normalized input/output modalities, streaming/function-calling/structured-output support state, context-window and maximum-output limits when reported, per-million-token input/output prices, and funded-account requirement metadata when available.
- Capability states distinguish supported, not supported, and not reported. Missing provider metadata is not presented as a negative capability claim.
- Existing Free/Paid/Unknown classification and explicit Paid/Unknown acknowledgement remain unchanged. The picker continues to keep Paid and Unknown models selectable.
- This is catalog transparency only. It does not claim that Cloud Chat currently serializes image/audio/video attachments; the chat composer remains explicitly text-only until provider-specific multimodal request/response paths are implemented.
- Source commit: `82f1619169e45282470a9348f36d3e2a04931e50`.
- Source-only implementation; no builds, tests, code reviews, CI, provider calls, or device validation performed.


### Slice 2 — OpenRouter quota and usage visibility
- Expanded the OpenRouter account panel to show daily free-model requests used/remaining/limit, the reported per-minute limit, usage today, remaining account credit/limit, and the timestamp of the retrieved snapshot.
- Missing quota values are stated as not reported rather than displayed as zero. Existing refresh/error handling remains intact.
- Source commit: `e3a6df89969b6a57d70bc959783545af71953f68`.
- Source-only implementation; no builds, tests, code reviews, CI, provider calls, or device validation performed.

### Slice 3 — persistent provider catalog snapshots and stale-cache restoration
- Added a provider-keyed cloud catalog snapshot JSON map to the existing Settings Proto DataStore. Only public catalog metadata is cached; API credentials remain in the existing encrypted credential store and are not copied into this cache.
- The catalog repository now serializes the complete normalized model catalog, including provider-qualified IDs, descriptions/attribution, pricing classification and rates, funded-account metadata, input/output modalities, capability support states, context/output limits, availability, and fetch timestamp.
- A successful refresh persists the new snapshot. On startup, configured providers restore their last successful snapshot into the picker as explicitly stale while fresh data is fetched; cached data is never represented as live.
- A malformed cache is ignored rather than preventing the app from opening. Clearing a provider's API key also clears that provider's cached catalog.
- This improves offline/restart resilience without claiming the catalog can be refreshed without provider connectivity. Cached pricing and capability metadata may be outdated until a successful refresh.
- Source commits:
  - `65c53e36451923749816cc5674238dd4833417c4` — add provider-keyed cache storage to Settings Proto.
  - `30e2eb664cae19b7d028424cda36df23a1a169c8` — add DataStore snapshot read/write/clear operations.
  - `d6b780f765293f2d143f319c2f28bb17dd3ab768` — serialize and restore complete normalized catalog snapshots.
  - `59b180a2ed24a702f67399983c8e10119c3803fb` — restore cached snapshots as stale picker data and clear cache with credentials.
  - `4febed3838f8444b73db37e58b4d878dba0b7400` — keep the new DataStore cache methods source-compatible with existing repository implementations.
  - `24cddd96b4d74948fd3f89335a05d2c38e5f2d28` — preserve nullable provider metadata when decoding cached catalog entries.
- Source-only implementation. No builds, tests, code reviews, CI, provider calls, or device validation performed. The validation hold remains active.

### Slice 4 — provider-aware inference decoding and catalog-bounded output
- Extended the cloud runtime configuration with optional provider-neutral temperature and requested maximum-output-token settings. Validation rejects non-finite/out-of-range temperature values and non-positive output limits; local runtime configurations cannot carry these cloud-only settings.
- Wired these settings through the existing cloud optional-session factory into `CloudAgentModelAdapter` and then into the common `CloudInferenceRequest`, keeping provider-specific parameter translation inside the Gemini/OpenRouter adapters.
- Cloud output length is now bounded by both the requested ceiling and the selected model's catalog-reported maximum output tokens. When no explicit ceiling is supplied, a reported provider maximum is still applied; unknown limits remain unknown rather than fabricated.
- The default temperature remains provider-controlled unless a caller explicitly supplies a value. This preserves provider defaults instead of imposing an arbitrary global sampling choice.
- This slice establishes the runtime path for user-facing per-model decoding controls. Persistent UI controls and context-window budgeting remain open; this is not yet a claim that users can adjust these settings in the chat screen.
- Source commits:
  - `f4223097150801365fff39905294b3fd70c2f3fc` — add validated cloud decoding fields to runtime configuration.
  - `976e6c9d3c81538ac195852747fdf01810ad9e57` — apply temperature and catalog-bounded output limits in the cloud adapter.
  - `8bee87cdd073641ed8ddd6ec0a0f6fe0b21c6f01` — wire settings through the cloud Agent session factory.
  - `8f05aee900d77d17d2c69e114fed23a11fe98056` — expose decoding settings at cloud session initialization.
- Source-only implementation. No builds, tests, code reviews, CI, provider calls, or device validation performed. The validation hold remains active.

### Slice 5 — cloud chat decoding controls
- Added a Cloud Chat "Model settings" dialog with a temperature slider (0.0–2.0) and maximum-output-token slider.
- The output slider is bounded by the selected model's reported maximum when available, with a conservative UI ceiling when the provider has not reported one. A reported limit below the ordinary slider range is honored exactly; the UI does not raise it to an arbitrary minimum.
- Applying settings reinitializes the selected cloud session and restores its active transcript/capability snapshot, so the next turn uses the selected decoding parameters. Controls are disabled while a response or session transition is active.
- Settings are currently screen-scoped and reset when the cloud chat screen is recreated. Durable per-provider/model preference persistence is still open.
- Source commits:
  - `8a039362a3fe22a0659e118851958d41c3c2fa46` — add cloud model temperature and output limit controls.
  - `f0f853dbd900cf70c400a9d2ddb8acc26d29fab2` — honor small provider-reported output limits exactly.
- Source-only implementation. No builds, tests, code reviews, CI, provider calls, or device validation performed. The validation hold remains active.



### Phase 5 parity correction — sampling controls are not yet shared
- Clarified terminology: temperature is the model's sampling-temperature parameter, not display/color temperature.
- Local Gemma already reads its configured sampling temperature from `ConfigKeys.TEMPERATURE` when creating LiteRT-LM conversations (including Agent conversations). Its current chat screen does not expose the same in-chat temperature control added to Cloud Chat.
- The Cloud Chat slider currently defaults to an in-memory value of 0.7 and is not durable per model/session. The prior description of settings as persistent was incorrect; the latest source shows `remember(selection)` state and cloud-only runtime config fields.
- `AgentRuntimeConfig` explicitly restricts `cloudTemperature` and `cloudMaxOutputTokens` to cloud sessions. This is a provider-specific implementation detail and must not be mistaken for shared chat parity.
- **Next Phase 5 implementation requirement:** extract a shared, provider-neutral chat model-settings surface and align local Gemma and cloud settings semantics. Reuse the existing local Gemma configuration source; do not create a second sampling system or show cloud-only controls on Gemma. Persist cloud settings per provider-qualified model identity and preserve provider defaults when unset. Keep unsupported controls hidden/disabled with an explicit reason.
- This is a source/roadmap correction only. No build, test, code review, CI, provider request, or device validation was performed. Phase 6 remains held pending explicit authorization.


### Phase 5 slice — cloud model settings use Gallery's shared configuration surface
- Replaced the cloud-only Material AlertDialog and bespoke sliders with Gallery's existing `ConfigDialog` and `NumberSliderConfig` controls.
- Cloud settings now use the same Gallery configuration editor components, labels, numeric input behavior, slider presentation, side-sheet layout, and Apply/Cancel/restore-default interaction conventions as the existing model configuration system.
- The cloud settings remain provider-native: temperature and maximum output tokens are passed into cloud runtime initialization, and output remains clamped to the model's reported maximum.
- This is a UI-component parity improvement, not a claim that cloud settings are yet durably persisted or that the local and cloud settings entry points are fully identical. Local Gemma already reads `ConfigKeys.TEMPERATURE` through LiteRT-LM `SamplerConfig`; the remaining work is to align settings availability/placement and persistence across both model types.
- Source commit: `9d567c23674e4403c1de5f9931d7cb89d80eebf6`.
- Unverified source change. No builds, tests, reviews, CI, provider calls, or device validation performed.


### Phase 5 slice — durable provider-qualified cloud decoding preferences
- Added DataStore read/write methods for cloud decoding preferences, stored separately from provider catalog entries and keyed by the full provider-qualified model identity. API credentials remain in the encrypted credential store.
- Cloud Chat now restores temperature and maximum-output-token preferences for the selected provider/model, clamps restored output limits to the current catalog-reported model ceiling, and saves preferences when the user applies the shared Gallery ConfigDialog.
- Temperature remains unset until the user explicitly applies a value; an unset value is passed through as null so Gemini/OpenRouter provider defaults remain authoritative. The settings editor shows Gallery's conventional 0.7 starting value when no explicit preference exists.
- Model settings are unavailable until the selected model's persisted preferences have loaded, avoiding a dialog opening with transient defaults.
- Source commits:
  - `ace3b50db3479e59835889be02a6fbfec1a49f69` — add DataStore persistence methods for provider-qualified cloud settings.
  - `78b19551837e6c0d397e92ab3fd34896e65fe9ab` — restore, clamp, and persist cloud settings in Cloud Chat.
- Source-only implementation. No builds, tests, code reviews, CI, provider calls, or device validation performed. Phase 6 remains held pending explicit authorization.


### Phase 5 slice — provider-reported cloud Agent context usage
- CloudAgentModelAdapter now retains the latest prompt-token count supplied by provider usage metadata and returns it through Gallery's existing `currentTokenCount()` contract.
- The value remains unavailable before a usage-bearing response and when the provider omits prompt-token metadata. No character-count estimate is substituted for an actual provider count.
- Source commit: `5896ca44dd5089007b574fd3ae9f5b180a09770d`.
- This improves context observability but does not yet implement full cloud context compaction or predictive budget controls.

### Phase 5 slice — cloud model-settings persistence resilience
- Cloud Chat now handles DataStore read failures without preventing chat initialization, using current defaults and displaying a visible warning.
- Save failures are surfaced in the chat UI and distinguish settings applied to the active session from settings successfully persisted for future sessions.
- Source commit: `79f5dd8ac6875c710945dfc86306e26a28adc073`.
- Source-only changes. No builds, tests, reviews, CI, provider calls, or device validation were performed. Phase 6 remains held pending explicit authorization.


### Phase 5 slice — provider-authoritative cloud inference metrics

- Added a provider-neutral cloud metrics contract carrying reported input, output, and total token usage. Token fields remain unavailable when the provider omits them; missing values are never replaced with zero or estimated from text length.
- CloudAgentModelAdapter now aggregates usage across all provider model requests made during one user turn, including multi-step tool-use turns. It also records request count, monotonic client-observed elapsed time, and time to the first visible text delta. Timing is explicitly client-observed rather than represented as provider-side compute time.
- NativeAgentRuntimeExecutor forwards the completed cloud-turn metrics as a dedicated AgentEvent. The chat view model exposes the latest metrics as state and clears them when a cloud session initializes.
- Cloud Chat displays request count, input/output/total token counts, elapsed request time, and first-text latency. Provider-omitted token or timing values are shown as “not reported”; local Gemma metrics and LiteRT telemetry are not fabricated or reused for cloud sessions.
- This is usage and latency visibility, not a full context-budget/compaction UI, cost calculation, billing estimate, or provider-side processing-time measurement.
- Source commits:
  - `62771b26c47998eaadfb4865782e5eb1dd73fb52` — add normalized cloud metrics contract.
  - `4b36fc7abc76c3cee45e7b23b110e2b480b24f3a`, `eef2fd8bcc148a3e070153928bcf9e088b8fd519` — aggregate provider usage and monotonic timing per cloud turn.
  - `6ac38dfb9f4481f14b79378b78c6f1e7fd359d30`, `60d61d8430568f938c705c3cb0da7a6c182135d7` — add Agent event and runtime forwarding.
  - `b4917e966485c35417ab6f6fa522da753eaf53a6`, `438d3135a9d490ec79970cc3ffa5739078a14118` — expose/reset metrics in the chat view model.
  - `7fd8a534967ba0cb6fc397089c0cd7fef8ef869b`, `011c504775ff42d558e3f3a3142e9c990a7eddb4`, `d38bbfb5febabd0cfa85ae47863d6c9dd6312eaf` — render metrics and clear stale session values.
  - `e37592822edd0c06ca7e44a8c71c5c4838c768f1` — clarify first-text timing semantics.
- Source-only implementation. No builds, tests, code reviews, CI, provider calls, or device validation performed. The validation hold remains active; Phase 6 remains deferred pending explicit authorization.

### Phase 5 slice — provider-reported context-window budget visibility

- Cloud Chat now combines the latest provider-reported prompt-token count with the selected model's catalog-reported context-window size and the user's configured maximum-output-token ceiling.
- The UI labels the distinction explicitly: the prompt count is provider-reported, while prompt-plus-output is a conservative projection based on the configured output ceiling, not a prediction of actual generation or provider billing.
- At 90% projected use, Cloud Chat displays a caution; at or above 100%, it advises reducing the output ceiling or starting a new conversation if the provider rejects the request. No automatic truncation, history deletion, or compaction is performed.
- If either provider usage or context-window metadata is unavailable, the UI says so rather than estimating from characters or inventing a context size.
- Source commit: `b2a0078176c060f452c7988f56a1d9e586e6d536`.
- Source-only implementation. No builds, tests, code reviews, CI, provider calls, or device validation performed.

### Phase 5 implementation closure — source complete, unverified

- **Image/audio/video input:** Cloud Chat exposes an attachment picker only when the selected model's catalog reports a matching input modality. The runtime reads selected content URIs only after the user sends the message, enforces a 12 MiB combined payload bound, and sends media through provider-native request parts. Gemini uses `inlineData`; OpenRouter Chat Completions uses image, audio, and video content parts. Unsupported or unreported modalities fail closed rather than being guessed.
- **Transcript/media lifetime (updated during Phase 6 source inspection):** Raw cloud attachment bytes are no longer copied into the persistent cloud conversation DataStore. They remain in the active adapter only for the current user turn and its Agent tool round-trips, are removed from the completed in-memory transcript after the final answer, and are cleared again on session close. Legacy attachment bytes written by earlier source versions are ignored on restore. Consequently, media itself does **not** survive reopening a saved cloud session; users must reattach it. This replaces the earlier Phase 5 source note that claimed attachment bytes were persisted. The 12 MiB combined active-turn bound remains.
- **Feedback:** Helpful/Not helpful ratings are persisted locally per provider-qualified assistant message. They are not transmitted to providers or analytics. Written comments and external feedback submission are not included.
- **Inference/cost metrics:** Completed cloud turns show provider-reported usage, request count, client-observed elapsed/first-text timing, and an estimated token cost only when both provider usage and catalog input/output rates are known. The estimate is based on catalog list rates and is not a billing statement; provider-specific discounts, caching, and other adjustments may differ.
- **Context controls:** The model settings dialog persists temperature and maximum output tokens per provider-qualified model. Context visibility combines the latest provider-reported prompt tokens, reported context window, and configured output ceiling. It warns near the limit but does not silently truncate or compact history.
- **Explicit boundaries:** Cloud media input does not imply generated image/audio/video output support. Models with missing modality metadata do not receive attachment controls. OpenRouter audio MIME types outside the adapter's supported mapping fail visibly. No PDF/document attachment workflow is claimed. Automatic cloud context compaction is intentionally not implemented because it would alter user history. Cloud benchmark runs that would create additional potentially billable requests are not launched automatically; actual-turn metrics are provided instead. Feedback is local-only and binary.
- **Source commits:** multimodal contract/provider/runtime/transcript work includes `06f7e6efe3c55a36c885b8463af2f30db3b5ad9d`, `043b77675bc62102ed4a82262bb3217dc85a1d31`, `4abc721d0dfb9225fc93ca0c889006b69c00cb93`, `1056e37c039e1eb978862567eb8d970a8cf38e92`, `f4b3b46e5bc471c31acef61edcf4fbee3387b6a2`, `ac7ed4e2a4081903f4f43442c10724a152c1164d`, `2d2adfbe4d9d13f696a865cc341209078b1f738f`, `d7175c9c73e177f0128cf7c191969606507f59f9`, `eccfac354f76d71fbd23081a879b1ec2af95ef41`, `8087cf828c837e2be180d257a7aa30c762230277`, `927b5c70f9bfd814115633bdc7b15126d65f1c84`, `af8b8122c4aea4adc56eac9fd8b48304a54ec661`, `49f3423f2656fbc6ec71c09965174e8576a38158`, `2ff4594fe34ef9bce6340f9716c3b9c075a0474d`, `911e72e4b04c41048b2c857688bdb86c83f1a1db`, `f4b3b46e5bc471c31acef61edcf4fbee3387b6a2`, `ac7ed4e2a4081903f4f43442c10724a152c1164d`, and `4dde5f9df4dbd852d4d9bf38a142bf0f2469fdaa`; durable feedback includes `37dae45455d607f29dc3f97d8e3d53c95abe4ce2` and `c52c37dcb1c733f1630a5b92fea3f3b19adf7b72`; cost/context refinements include `9c02d7b57d43553b90c9dd185d83627829ed4ecc`, `8cae049a91766f34b57ded63a39bad0cb4ee09c0`, `78ea5a179722ef4f51bd88248b8ddf1a5c3aee77`, and `ea2dc418168f1cbaba5a1e7bcbe5cefcf6627dd3`.
- **Status:** Phase 5 source implementation is recorded complete, but remains **UNVERIFIED**. No builds, tests, code reviews, CI, provider requests, or device validation were run. Phase 6 remains the single consolidated validation gate and still requires Brian's explicit authorization.

### Phase 5 slice — durable cloud assistant feedback

- Added per-message **Helpful / Not helpful** controls beneath completed cloud assistant responses.
- Ratings are persisted locally in Gallery's existing Proto DataStore under provider-qualified conversation identity plus message ID, and restored when the conversation is reopened.
- Feedback is not silently uploaded to Gemini, OpenRouter, analytics, or any external service. A persistence failure is surfaced in the chat UI; the selected in-memory state is not represented as successfully saved.
- This first durable feedback implementation records a binary rating only; optional written comments and any future external feedback destination require a separate explicit privacy/consent design.
- Source commits: `37dae45455d607f29dc3f97d8e3d53c95abe4ce2` (DataStore persistence), `c52c37dcb1c733f1630a5b92fea3f3b19adf7b72` (cloud chat controls).
- Source-only implementation; unverified. No builds, tests, reviews, CI, provider calls, or device validation performed.

**Follow-up commit references:**
- `bcd05e4f81dc63702117f6120679ff7d344bedba` — gate cloud Skills/MCP controls on reported function-calling support; disable History until settings restoration completes; propagate settings-save cancellation.
- `af8aad71b0faf96eab5d03dedd859c24df3e8421` — clear pending/active cloud media buffers on failed or cancelled inference turns.
- `64f718cce94a9f93fc7c00919c966072d8503e30` — correct the media adapter test fixture to explicitly report image input.
- `7218998402f157d04abc80be67a2573e4b2ba004` — add failed-turn media cleanup regression coverage.
- `0df5d79f630e98e69fc18b88795b4aa2fb43d693` — format the media cleanup block; no behavior change.
- The source commits above and all focused tests remain unbuilt and unexecuted.

### Phase 6 — first integrated compile failure and source remediation (2026-12-05)

- The first normal Shizuku debug build after the catalog-repository package/import correction progressed through KSP and failed at :app:compileShizukuDebugKotlin. This confirms the original KSP symbol-resolution blocker was cleared; it does **not** establish build success.
- The compiler exposed multiple independent integration defects that the prior source-only review had missed:
  - malformed Kotlin JSON error literals in CloudAgentApprovalHost.kt;
  - missing CloudProviderException normalized error wrapper and missing CloudModelCatalogSource interface;
  - missing imports for the existing CloudToolCall and OptionalAgentModelUnavailableException types;
  - missing SharedChatTimeline and Compose rounded Check imports;
  - a missing AgentEvent.CloudMetrics branch in the second chat event collector;
  - a cloud model picker if expression without a final else;
  - experimental Compose layout/material APIs used without opt-in annotations.
- Corrected these defects directly on phase-10j-authoritative-ui-and-model-baseline. The provider exception maps HTTP status to the existing normalized error kinds and retains retry-after/request-ID metadata; it does not expose provider response bodies.
- Commits:
  - 2c67cd5239fbec7a1641f46fac4726084b2d8a69 — fix cloud skill approval host JSON error strings.
  - 8b54f63cd97ff4d9587ce496d95f4701ed95b5d3 — restore normalized cloud provider exception contract.
  - 45720d0314eafe5cc6eca23ecd52dc440a4acca3 — restore cloud model catalog source interface.
  - f954942de05b12b53a96dc25ac4f045b7da0e872 — import cloud structured tool-call contract.
  - 90772eaebdd493c057ae9232fce973b976b11dac — import optional model unavailable exception.
  - 9189aa4f44f4076b22eb1efe78e272ea24e42c86 and c9ebdff8ca0a7f6ed0f4aa4c7427443218574fce — restore shared chat timeline import and opt in to required Compose APIs.
  - 8fa2864b304865476622fbef9c5e5cde094b9c6f — import rounded Check icon.
  - 52ce529b1a677152971a92f57bc1ce5fd3b5dc0 — handle cloud metrics in the second chat event collector.
  - e2f23a665b36f8bd11a9c46cd019346e58b3f45e — complete the model picker fallback expression.
- All edited files were re-fetched from the target branch and the intended declarations/imports/expressions were checked after commit. This is a source-level verification only.
- **Current gate:** Brian must pull the latest branch commits and rerun :app:assembleShizukuDebug with KSP enabled. No build, unit tests, instrumentation tests, CI, APK installation, S21 validation, or live provider requests have yet been confirmed after these corrections. Do not mark Phase 6 complete until those gates pass.
- Review-process correction: future Phase 6 inspections must verify complete changed-file boundaries, imports, symbol definitions, call-site signatures, Compose opt-ins, and all exhaustive event branches, then compile before declaring the source review complete.


### Phase 6 — first Shizuku build success and regression-test compile fixes (2026-12-07)

- Brian ran the normal `:app:assembleShizukuDebug` task with KSP enabled. **BUILD SUCCESSFUL** in 18m 15s (50 actionable tasks: 11 executed, 39 up-to-date). The previous Kotlin production-source compile errors are cleared. Compiler output contains warnings only (deprecated AndroidX security APIs, Ktor line reader, Hilt Compose package migration, coroutine opt-in, and existing Shizuku callback deprecations); none blocked packaging.
- The first focused unit-test invocation reached `:app:compileShizukuDebugUnitTestKotlin` but failed before executing tests. Three test-source issues were identified:
  - `CloudAgentModelAdapterTest.kt`: a `CloudInferenceResult` fixture omitted its required `text` argument.
  - `CloudPricingAcknowledgementTest.kt`: imported `assertDoesNotThrow`, which is not part of the project's JUnit 4 Assert API. Successful calls are now invoked directly; unexpected exceptions still fail the test, while existing `assertThrows` assertions remain.
  - `CloudSseTimeoutTest.kt`: Ktor `ByteChannel.cancel` requires a cancellation cause; the cleanup now supplies an `IOException` cause.
- Fix commits: `f94755ff1ae2e5dcc819aa16d84257e64c36c180`, `7dee48317fe935623457aa631ab4bb750c515371`, and `16c8329b99aa0ce9c0e80b3e93ea27ababf38bb2`.
- **Current gate:** these three source fixes are committed but have not yet been pulled or compiled locally. The focused tests have not executed. Ask Brian to pull, then rerun the same focused unit-test command. Do not treat the compile failure as a test assertion failure or claim any regression test passed. Instrumentation/device checks, CI, APK installation, and live provider requests remain unconfirmed.


### Phase 6 — focused cloud regression tests execute; two failures triaged (2026-12-07)

- Brian pulled the test-compilation fixes and reran the focused Shizuku JVM suite. Test compilation succeeded and **30 tests executed**; 28 passed and 2 failed. This is the first executed regression evidence for this focused set. Kotlin unnecessary-assertion/cast warnings and the protobuf JDK Unsafe deprecation warning were non-fatal.
- Failure 1: `CloudAgentModelAdapterTest.coordinatorExecutesCloudRequestedToolAndFeedsAuthoritativeResultBack` failed its assertion that the second provider request's tool-result message used the literal provider call ID `native-call-1`. Source inspection confirms `CloudAgentModelAdapter` intentionally namespaces provider call IDs as `cloud-<turn>-<index>-<provider-id>` before returning them to `AgentCoordinator`, so the original test expectation contradicted the adapter's documented protocol behavior. The corrected regression assertion obtains the ID from the coordinator's authoritative assistant tool-call message and verifies that the provider's subsequent TOOL result uses that exact ID, while still checking the authoritative battery result is fed back.
- Failure 2: `CloudModelSettingsRestoreTest.invalidOrMissingValuesFallBackWithoutInventingTemperature` exposed that `coerceIn(1, outputTokenLimit)` converted a persisted zero into 1. Zero/negative values are invalid and must fall back to the current model output-token limit; valid positive values above the current model limit are clamped down. Updated restoration to accept only positive saved values, clamp those with `coerceAtMost(outputTokenLimit)`, and otherwise use `outputTokenLimit`.
- Fixes committed: see the two immediately preceding source commits on `phase-10j-authoritative-ui-and-model-baseline`.
- **Current gate:** these fixes are not yet pulled or locally executed. Brian should pull and rerun the focused regression command. Do not mark the tests passing until the rerun reports zero failures. The full unit suite, instrumentation, CI, APK installation, S21 acceptance, and live provider requests remain unconfirmed.


### Phase 6 — focused cloud regression suite passes (2026-12-07)

- Brian pulled the two regression fixes and reran the focused Shizuku JVM unit-test command covering cloud catalog capability normalization, Gemini tool-response serialization, cloud conversation-history media policy, cloud Agent tool round-trips, chat message identity mapping, SSE idle timeout, and cloud model-settings restoration.
- **BUILD SUCCESSFUL** in 2m 9s (43 actionable tasks: 9 executed, 34 up-to-date). The task reached and completed `:app:testShizukuDebugUnitTest`; Gradle reported no test failures. This confirms the previously failing tool-call correlation and invalid-settings fallback regressions are now passing, along with the other selected tests in this focused invocation.
- Remaining output consists of non-fatal Kotlin unnecessary-`!!` warnings and the protobuf Java `Unsafe.arrayBaseOffset` terminal-deprecation warning. No warning prevented test execution.
- **Current status:** production Shizuku debug assembly has passed, and this focused JVM regression set has passed. The full unit-test suite, instrumentation tests, CI, APK installation, S21 acceptance, and live provider requests remain unconfirmed. No device installation or live provider request was performed as part of this test run.

### Phase 6 — full Shizuku JVM unit-test suite passes (2026-12-07)

- Brian ran the complete `:app:testShizukuDebugUnitTest` task (not the earlier focused `--tests` subset) after the focused cloud regression suite passed.
- **BUILD SUCCESSFUL** in 29s (43 actionable tasks: 1 executed, 42 up-to-date). Gradle completed the full Shizuku debug JVM unit-test task without reporting failures.
- The configuration-cache suggestion is an optional Gradle performance hint, not a test warning or failure; no configuration-cache setting was changed.
- **Current verified gates:** normal `:app:assembleShizukuDebug` production assembly passed; focused cloud regression tests passed; full Shizuku JVM unit-test suite passed.
- **Still outstanding:** Android instrumentation tests, CI status for the current head, APK installation, owner-approved S21 acceptance, and any live Gemini/OpenRouter requests. No APK was installed and no live provider request was made for this run. Keep device and provider validation gated on Brian's explicit approval.

### Phase 6 — instrumentation-test inventory and safety review (2026-12-07)

- Inspected the complete `Android/src/app/src/androidTest` tree on `phase-10j-authoritative-ui-and-model-baseline`. It currently contains **5 instrumented test classes / 18 test methods**:
  1. `AndroidFrameworkReadOnlyInstrumentedTest` — 6 methods. Reads Android build/package identity, battery state, validates Android-control arguments, enumerates camera metadata without opening a camera, enumerates bounded USB metadata without reading serials, and transfers synthetic bytes through an in-process ParcelFileDescriptor pipe. No permission grant/revocation, accessory opening, camera capture, or settings mutation is performed.
  2. `MessageBodyToolResultInstrumentedTest` — 2 Compose UI methods. Renders synthetic authoritative tool-result data and verifies exact copy callbacks for stdout/stderr and source-backed facts. No provider, device capability, or external app is invoked.
  3. `NativeCommandSuggestionsInstrumentedTest` — 3 Compose UI methods. Verifies deterministic prompt emission, explanatory copy/catalog size, and disabled-state behavior. No command is submitted to a runtime.
  4. `TermuxShellRuntimeInstrumentedTest` — 5 methods. Exercises live Termux RUN_COMMAND transport, quoting/output contracts, cancellation, repeated process/descriptor cleanup, and a two-second timeout with independent process-group/supervisor cleanup verification. Tests assume-skip when Termux or the already-granted RUN_COMMAND permission is absent; they do not request permission. They create temporary marker files and transient Termux supervisor/process state and attempt cleanup in `finally`.
  5. `ShellBinaryTransportInstrumentedTest` — 2 methods. Exercises multi-chunk binary transfer and SHA-256 verification through Termux and Shizuku. It writes temporary files in Termux home and `/data/local/tmp`, then attempts removal in `finally`; Shizuku and Termux cases assume-skip when their prerequisites are absent and do not request permissions.
- The app module configures `AndroidJUnitRunner` and includes AndroidX JUnit, Espresso, Compose UI test, and Hilt Android-test dependencies. At this 2026-12-07 inventory snapshot, the five-class inventory contained **no cloud-provider UI/instrumentation tests**; cloud behavior was covered by JVM tests and source review, with live provider calls deliberately excluded. Picker instrumentation source has since been added and compiled, but has not been executed.
- **Safe PC-only next step:** compile/package the Shizuku debug instrumentation test APK using `:app:assembleShizukuDebugAndroidTest`. This builds the test APK and its target variant but does not install either APK, launch Gallery, grant permissions, execute instrumentation methods, contact Gemini/OpenRouter, or touch the S21. This is the next owner-run gate.
- **Device execution boundary:** the three Compose/read-only classes are low-side-effect candidates for a later instrumented run. The Termux and binary transport classes perform real shell/file operations (with cleanup), so keep them separately identified and do not run them on the S21 until Brian explicitly approves those device-side effects. No instrumentation tests have been executed in this inventory step.
- **Current status:** production Shizuku debug assembly, focused cloud JVM regression tests, and the full Shizuku JVM unit-test suite are PASS per Brian-provided local output. Instrumentation APK compilation and execution remain pending. No APK was installed, no device state was changed, and no live provider request was made during this source inventory.

### Phase 6 — Shizuku instrumentation APK build passes (2026-12-07)

- Brian ran `:app:assembleShizukuDebugAndroidTest` locally.
- **BUILD SUCCESSFUL** in 58s (69 actionable tasks: 11 executed, 58 up-to-date). The Shizuku debug instrumentation test Kotlin sources compiled and the Android-test APK assembly completed.
- Two non-fatal Compose test API deprecation warnings remain: `MessageBodyToolResultInstrumentedTest` and `NativeCommandSuggestionsInstrumentedTest` use `androidx.compose.ui.test.junit4.createComposeRule`; the compiler recommends the v2 `androidx.compose.ui.test.junit4.v2.createComposeRule`. This is maintenance guidance, not a build failure. Do not migrate blindly: v2 uses `StandardTestDispatcher`, so tests relying on immediate execution may need explicit synchronization and regression checks.
- Gradle also emitted its optional configuration-cache performance suggestion; no cache setting was changed.
- **Verified gates now include:** Shizuku production APK assembly, focused cloud JVM regressions, full Shizuku JVM unit-test suite, and Shizuku instrumentation APK assembly.
- **Not yet executed:** instrumentation test methods. The build did not install the target APK or test APK, launch Gallery, grant permissions, execute Termux/Shizuku shell operations, or contact Gemini/OpenRouter.
- **Next gate requires explicit owner approval:** device instrumentation execution necessarily installs/updates test artifacts and may require the matching target APK. Keep the low-side-effect Compose/read-only tests separate from Termux and binary-transfer tests. Do not invoke `:app:connectedShizukuDebugAndroidTest` or install either APK until Brian approves the exact device-side scope.


### Phase 6 — owner approval for initial S21 instrumentation and installation preparation (2026-12-07)

- Brian explicitly approved installing the matching Shizuku debug target APK if required and the Shizuku instrumentation test APK on his Galaxy S21, then running **only** these three low-side-effect classes (11 methods): `AndroidFrameworkReadOnlyInstrumentedTest` (6), `MessageBodyToolResultInstrumentedTest` (2), and `NativeCommandSuggestionsInstrumentedTest` (3).
- Approval does **not** include the Termux shell runtime tests (5), binary transport tests (2), permission changes/grants, credential setup, or Gemini/OpenRouter requests. Those remain separate approval gates.
- Re-inspected the exact source files at the approved branch:
  - `Android/src/app/src/androidTest/java/com/google/ai/edge/gallery/agent/capability/AndroidFrameworkReadOnlyInstrumentedTest.kt`: checks build/package identity and bounded battery state; validates arguments locally; enumerates camera characteristics and USB metadata without opening hardware, reading serial numbers, requesting permissions, or changing permission state; transfers synthetic bytes through an in-process PFD pipe.
  - `.../ui/common/chat/MessageBodyToolResultInstrumentedTest.kt`: renders synthetic authoritative tool results and verifies copy callbacks; no Android capability or provider dispatch.
  - `.../ui/common/chat/NativeCommandSuggestionsInstrumentedTest.kt`: verifies deterministic prompt emission, explanation/catalog size, and disabled state; it does not submit a command to a runtime.
- Build configuration confirms namespace `com.google.ai.edge.gallery`, Shizuku application ID suffix `.shizuku`, therefore target application ID `com.google.aiedge.gallery.shizuku`; versionCode 52 / versionName 1.0.23; instrumentation runner `androidx.test.runner.AndroidJUnitRunner`; Shizuku ABI filter `arm64-v8a`.
- The three selected classes contain no cloud-provider calls. The first device run is a UI/framework safety gate, not Gemini acceptance.
- **Installation safety gate before any write to the phone:** inspect the S21's current target package presence/version and signing certificate; compare against the locally built Shizuku target APK's package/version/signing certificate. If the installed target does not match the local APK, stop and report the mismatch rather than replacing Gallery. If it matches, install only the instrumentation test APK and run the three explicitly approved classes. Do not use `connectedShizukuDebugAndroidTest` as a blanket task because it would execute the unapproved Termux and binary-transfer classes too.
- The local Shizuku debug and instrumentation APKs were successfully assembled per Brian's reports. No APK has yet been installed by this approval record and no instrumentation method has yet run. The next action is a read-only device/APK identity and certificate preflight, followed by the narrowly scoped test-APK installation and explicit class-filtered instrumentation invocation.
- CI for the latest documentation head was queried for push-triggered runs and returned none; do not count CI as a passed gate.
- **Status:** owner approval RECEIVED for the exact 11-method scope. Installation remains pending preflight; no target-app replacement, permission change, Termux/binary transport test, or cloud request is authorized by this approval.


### Phase 6 — Cloud implementation audit and consolidated validation update (2026-12-07)

**Repository audit basis:** GitHub repository `bv9522/gallery`, branch `phase-10j-authoritative-ui-and-model-baseline`, branch head `3cd37d6127bf4eb6598c1cae0dc5eff4e44e9cc4` at the time of this audit. The branch head follows the two Compose test-rule commits `8b80f5931e465d0ea785db695ce9515a703f48ba` and `3cd37d6127bf4eb6598c1cae0dc5eff4e44e9cc4`. The complete recursive tree and the current roadmap were inspected; the Cloud source and test inventories were checked against the branch.

**Source implementation reconciliation:**
- **Phase 2 — provider inference: SOURCE COMPLETE.** Gemini Developer API and OpenRouter adapters implement provider-native SSE streaming, text deltas, usage/finish metadata, request IDs, structured partial tool-call assembly and terminal validation; bounded pre-first-event retries, cancellation, idle timeouts, normalized errors and transcript/tool-result persistence are recorded in the Phase 2 closure entries.
- **Phase 3 — shared Standard chat: SOURCE COMPLETE.** Local Gemma and Cloud use shared provider-neutral message/timeline/footer/composer and session loading/empty/error components. Cloud history remains keyed by task and provider-qualified model identity; Cloud models do not enter the local Model/download lifecycle.
- **Phase 4 — Cloud Agent: SOURCE COMPLETE.** Cloud Agent reuses deterministic Native Commands, Gallery MCP discovery/schema/run tools with approval, Gallery skill discovery/load/run-js and WebView/secret-input hosting, native action approval handlers, rich skill image/webview rendering, progress events, and persisted immutable skill/MCP capability snapshots with transcript-preserving rebuild/restore behavior. Unsupported action types remain fail-closed.
- **Phase 5 — capability, catalog, settings and multimodal parity: SOURCE COMPLETE.** The source includes Free/Paid/Unknown transparency with Paid/Unknown acknowledgement while retaining selectability; OpenRouter quota/usage visibility; persistent stale-aware provider catalog snapshots; shared Gallery model settings with provider-qualified durable preferences; provider-reported usage/context metrics; bounded image/audio/video input where provider metadata supports it; active-turn-only media retention and cleanup; and local-only Helpful/Not helpful feedback. These are source-completion statements, not live-provider acceptance.
- The current source tree contains Cloud production components including `CloudInferenceContract`, `CloudInferenceSources`, `CloudModelCatalogRepository`, `CloudModelCatalogViewModel`, `CloudCredentialStore`, `CloudAgentModelAdapter`, `CloudChatScreen`, and `CloudModelPickerScreen`. Credentials use Android Keystore-backed encrypted preferences; provider credentials are not included in the public catalog cache.

**Cloud JVM regression inventory:** The current branch contains dedicated Cloud JVM tests for Agent tool-call round trips, chat-model identity, catalog capability normalization, conversation-history mapping and media policy, settings restoration, pricing acknowledgement, SSE timeout, Gemini tool-response serialization, and OpenRouter pricing classification. The focused Cloud regression invocation executed 30 tests; after fixing the tool-call correlation expectation and invalid saved output-token fallback, the focused suite passed. Brian then ran the complete `:app:testShizukuDebugUnitTest` task successfully, covering the full Shizuku JVM unit-test suite. The test results are local Gradle evidence supplied by Brian; no claim is made that GitHub Actions ran these tests on the current head.

**Build and generic device evidence:**
- `:app:assembleShizukuDebug`: **BUILD SUCCESSFUL** (2026-12-07; 50 actionable tasks, 11 executed).
- Focused Cloud JVM regression suite: **PASS** after the two fixes described above.
- Full `:app:testShizukuDebugUnitTest`: **PASS** (2026-12-07; complete task, no reported failures).
- `:app:assembleShizukuDebugAndroidTest`: **BUILD SUCCESSFUL** (2026-12-07; 69 actionable tasks, 11 executed).
- On the SM-G991U / Android 15, the three explicitly approved classes passed **11/11**: `AndroidFrameworkReadOnlyInstrumentedTest` 6/6, `MessageBodyToolResultInstrumentedTest` 2/2, and `NativeCommandSuggestionsInstrumentedTest` 3/3. The matching target and test APKs were installed with `adb install -r`; Gallery remained versionCode 52 / versionName 1.0.23 and its data directory was preserved.
- **Compose failure root cause:** the earlier 5 UI failures occurred while the phone was dozing (`mAwake=false`) with NotificationShade foreground and the test Activity stopped/invisible. After the phone was awake and unlocked, all 11 approved methods passed. The original Compose BOM was restored, both APKs rebuilt, and the same 11 methods passed again. The temporary BOM alignment was not retained; no production or assertion change was required to resolve the failure.
- The three passing S21 classes are generic UI/framework safety tests, not Cloud-specific tests. The five Termux/binary-transfer instrumentation methods remain outside this approval and were not run.

**Remaining Phase 6 gates (do not mark Cloud acceptance complete yet):**
1. Add focused Cloud UI/instrumentation coverage for catalog loading/empty/error/stale states, provider credential masking/status, Paid/Unknown acknowledgement, model selection persistence and Standard/Agent entry routes, settings restoration, quota exhaustion, multimodal capability gating, and local Gemma return/offline behavior. Keep tests deterministic with fake repositories/providers; do not require real credentials.
2. Add integration coverage for Gemini and OpenRouter adapter request/response/stream behavior, tool-call assembly, error/retry/cancellation, and coordinator handoff using fake HTTP transports. Confirm all native actions remain behind Gallery's authoritative dispatcher and approval hosts.
3. Review the complete current Cloud diff/source boundaries and security-sensitive paths (credential storage/logging, media URI/byte lifetime, provider request payload bounds, session transcript persistence, tool-call correlation, cancellation and duplicate-side-effect prevention). The successful compile and JVM tests do not replace this source review.
4. Check GitHub Actions status for the current branch head and record exact workflow/run/commit evidence; historical workflow #130 is not current-head CI evidence.
5. Obtain Brian's separate explicit approval before configuring/using provider credentials or making any live Gemini/OpenRouter request. Before any request, identify the exact provider, model ID, Free/Paid/Unknown class, relevant quota/price exposure, and expected payload. Paid/Unknown smoke tests require explicit acknowledgement; no credits or billing upgrades.
6. Obtain separate owner approval for Cloud-specific S21 acceptance, including the exact Cloud UI and harmless read-only tool scope. Do not infer that approval for the generic 11-method suite authorizes Cloud provider calls, credential setup, permission changes, Termux tests, or other device side effects.

**Next recommended work:** Implement the deterministic fake-provider Cloud UI/integration tests and complete the Phase 6 source/security review before any live-provider or Cloud-specific S21 acceptance. The Android MCP Chunk 02 workflow remains separately open; do not silently merge Cloud validation into Chunk 02's numbered test evidence or change the 12-chunk sequence.


### Phase 6 test-coverage increment — retry safety (2026-12-07)

**Audit finding:** The existing Cloud Agent adapter tests use a deterministic fake `CloudInferenceSource`, which verifies the coordinator boundary and confirms that the adapter returns tool calls without executing them. They do not exercise the provider-native Gemini/OpenRouter HTTP transports. The existing `CloudSseTimeoutTest` covers line reading and idle timeout, but there was no dedicated regression class for the provider-neutral bounded retry policy.

**Added:** `Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/CloudInferenceRetryTest.kt` adds five deterministic fake-source tests:
- A transient server failure before any stream event retries and then completes.
- A stream failure after visible text is emitted is not replayed.
- Authentication failures are not retried.
- A transient server failure in non-streaming generation retries before returning a result.
- Coroutine cancellation is propagated and never retried.

These tests exercise the existing retry contract only; they do not make network requests, use credentials, or invoke a provider. No production source was changed.

**Validation status:** Test source added in commit `9052c7530a156d329f0e14e57d0e0ced84be5593`. It has **not yet been compiled or executed** in this environment. The GitHub Actions run #985 was still executing the parent commit `6dc53f9fcb261490c2fc2be2a66f14887809980e` when this test was added, so that run cannot validate the new file. The new branch head should be validated by its own subsequent workflow run; record the exact result before counting these five tests as PASS.

**Next test increments:** Add deterministic fake-HTTP transport coverage for Gemini and OpenRouter request serialization, SSE event assembly (including fragmented tool-call arguments), terminal markers, provider error responses, request IDs and usage metadata. Add Compose/UI tests around the cloud picker and chat entry points using fake catalog/credential state. Keep provider credentials and live requests out of automated tests. Current branch still has no Cloud-specific Android instrumentation class.


### Phase 6 test-coverage increment — fake provider HTTP transports (2026-12-07)

**Added:** `Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/CloudInferenceTransportTest.kt` exercises the production Gemini and OpenRouter streaming adapters through Ktor `MockEngine`; all HTTP responses and credentials are synthetic. Added the Ktor MockEngine test dependency to the version catalog and app JVM-test configuration.

Coverage added:
- Gemini: endpoint/model path, API-key header, serialized user content, SSE text, terminal finish reason, token usage and provider request ID.
- OpenRouter: endpoint, bearer authorization, serialized model/stream fields, text delta, fragmented tool-call argument reassembly, terminal finish reason, token usage and provider request ID.
- Gemini HTTP 401: normalized authentication classification, HTTP status and provider request ID.
- Gemini structured function-call stream: normalized tool-call result and tool-call event emission; the adapter returns the proposal without executing it.
- OpenRouter incomplete stream: rejects a connection that closes without the required `[DONE]` marker and retains the provider request ID.

No real network transport, provider credential, paid/unknown model, or Android device is used. No production source was changed. The test validates the existing adapter implementation; it does not yet exhaustively cover every serialization modality or provider error code.

**Validation:** Pending CI for the latest branch head. The earlier retry-test workflow run is attached to its own earlier commit and cannot be treated as validation of this additional transport test or the dependency changes. Do not mark either increment PASS until a workflow for the latest commit completes successfully.

**Remaining Phase 6 gaps:** Compose/UI tests for cloud model selection and cloud chat entry; broader fake-HTTP coverage for Gemini/OpenRouter non-streaming generation, multimodal payloads, provider-specific error bodies, fragmented Gemini function-call arguments, missing terminal markers, cancellation and partial-stream failures; source/security review; and separately authorized live provider/S21 acceptance. These are distinct from Android MCP Chunk 02 evidence.


**CI note:** The first workflow for the retry-test checkpoint (`470e8943`, run [47940699186](https://github.com/bv9522/gallery/actions/runs/47940699186)) failed before Kotlin compilation. Gradle could not resolve the already-existing Hilt Gradle plugin `com.google.dagger.hilt.android:2.60.1`; the failed step did not reach `testShizukuDebugUnitTest` execution. This is recorded as an infrastructure/dependency-resolution failure, not a test assertion failure. Newer PR workflow runs for the test and MockEngine dependency commits were still in progress at this checkpoint; no new test is counted as PASS yet.


**Retry-test correction:** An initial workflow on commit `ef7aa6a38bbe370e989155a4b6df467dfe9d7588` reached Kotlin test compilation and reported that the fake-source helper's `stream` lambda argument was required at one call site. The helper was corrected to provide an empty default stream in commit `9052c7530a156d329f0e14e57d0e0ced84be5593`. The failing run predates that correction; the corrected retry tests still require a completed green workflow before being counted as PASS.


**CI verification update (2026-12-07):**
- Workflow [47940650524](https://github.com/bv9522/gallery/actions/runs/47940650524), commit `9052c7530a156d329f0e14e57d0e0ced84be5593`: **Run Shizuku debug unit tests — SUCCESS**. This verifies all five `CloudInferenceRetryTest` methods compile and pass. The overall workflow was still building the Shizuku debug APK at the time of this update.
- Workflow [47941110054](https://github.com/bv9522/gallery/actions/runs/47941110054), commit `fb4e2c7a44d67c0c02eef4c0b9e2a76d8106517a`: **Run Shizuku debug unit tests — SUCCESS**. This commit includes the retry tests plus the first three `CloudInferenceTransportTest` methods, so eight new tests are verified PASS. The overall workflow was still building the Shizuku debug APK at the time of this update.
- Two additional transport tests (Gemini structured function-call emission and OpenRouter missing-`[DONE]` rejection) were added afterward in commit `26848b6c69eb1b3137c75ce9304dbf0161c67ea1`; their workflow is pending and they are **not yet counted as PASS**.


**CI verification update — transport edge cases (2026-12-07):**
- Workflow [47941678462](https://github.com/bv9522/gallery/actions/runs/47941678462), commit `26848b6c69eb1b3137c75ce9304dbf0161c67ea1`: **Run Shizuku debug unit tests — SUCCESS**. This verifies all five retry tests and all five transport tests, for **10 new Cloud regression tests passing** on the latest test commit. The workflow has advanced to the Shizuku debug APK build; overall workflow, APK certificate verification, release APK build and artifact upload are not yet complete. This result does not validate the Compose picker/chat UI, live provider behavior, or S21.


### Phase 6 test-coverage increment — Cloud model picker selection UI (2026-12-07)

**Added:** The cloud picker now delegates its catalog list and pricing-confirmation interaction to the internal composable `CloudModelPickerModelList`. This keeps the screen's provider/catalog lifecycle intact while allowing deterministic Compose tests to exercise the actual list and acknowledgement UI without Hilt, credentials, or provider requests.

**Added instrumentation cases:** `CloudModelPickerInstrumentedTest.kt` covers:
- Free model selection immediately returns the model with acknowledgement=false.
- Paid model selection opens the explicit cost dialog; Cancel does not select; confirmation returns acknowledgement=true.
- Unknown pricing opens its explicit uncertainty dialog and requires confirmation.
- A model reported unavailable for chat is disabled and cannot be selected.
- Expanded-filter acceptance covers simultaneous Flash + function-calling-supported + image-input filters, collapsing a category without changing results, removing one active filter while retaining the others, search alongside filters, and Clear all.

**Current implementation increment:** Added a five-category expandable filter UI, removable active-filter chips, Clear all, search by display name/model ID, A–Z/Z–A sorting, and a pure filter/sort model. Multiple choices within one category are ORed; categories and search combine with AND. Expanded/collapsed state is separate from selections. Capability classification records chat compatibility, availability, model type/series, function calling, modalities, and structured output separately; unsubstantiated values remain Unknown. Added deterministic JVM filter tests and an AndroidTest acceptance case.

**PC verification (2026-12-09):** On the current tree, `:app:testShizukuDebugUnitTest`, `:app:assembleShizukuDebug`, and `:app:assembleShizukuDebugAndroidTest` passed. JUnit XML reports 600 tests, 0 failures, 0 errors, 0 skipped. AndroidTest source compilation/APK assembly passed; instrumentation methods were not executed. No live provider calls, credential setup, APK installation, or device operation occurred. `git diff --check` passed. This establishes local build/JVM evidence, not picker visual/device acceptance.

**CI validation:** The Android build workflow now includes `:app:assembleShizukuDebugAndroidTest` after JVM unit tests so instrumentation test sources are compiled as part of CI. Workflow [47943090569](https://github.com/bv9522/gallery/actions/runs/47943090569), commit `12055c87f4eafcee24820e5c3d24095cd91dc7b5`, is in progress; do not count the new instrumentation tests as compiled or passing until that step completes successfully. This compiles the test APK but does not execute these Compose tests on a device.

**Scope:** Synthetic model/catalog data only. No API keys, provider calls, paid/unknown model requests, or S21 activity. Cloud chat entry and full screen navigation coverage remain open.


**Instrumentation compile correction:** The first run of the new CI compile step ([47943090569](https://github.com/bv9522/gallery/actions/runs/47943090569), commit `12055c87f4eafcee24820e5c3d24095cd91dc7b5)) passed the JVM unit-test step but failed Android-test Kotlin compilation because this project's Compose test library does not expose `assertDoesNotExist`. Removed that unnecessary assertion in commit `6cd683285271691d33e1c8c2175f164455762a41`. This is a test-only compatibility correction; the new instrumentation suite remains unverified until the next CI compile succeeds.


### Phase 6 — Deep AI correction commit review (2026-12-07)

**Repository checkpoint:** GitHub branch `phase-10j-authoritative-ui-and-model-baseline` now points to `1822e8ec5ae9d634adac7e3e4b601f0a1f2b2363` (`fix: complete cloud chat runtime separation and parity`), parent `b07a81e0386d405d992848fd852455c305555f1b`. This is one new commit ahead of the previously reviewed head. Commit: https://github.com/bv9522/gallery/commit/1822e8ec5ae9d634adac7e3e4b601f0a1f2b2363.

**Changes confirmed in the commit diff:**
- Split the local Gemma Standard runtime from the Cloud Standard runtime using a dedicated `CloudChatExecutor` qualifier and `CloudStandardChatViewModel`. The local `@AiChatExecutor` returns to a minimal local executor; Cloud Standard no longer receives AgentTools/MCP dependencies.
- Removed app-level AgentTools, Skills/MCP ViewModels, MCP server loading, and MCP cleanup from the Gemma Standard `ChatViewWrapper`. This addresses the prior audit finding that Gemma Standard had acquired unnecessary Agent initialization.
- Made `NativeAgentRuntimeExecutor` tolerate a null AgentTools binding for the Cloud Standard path, while retaining AgentTools-dependent deterministic routing and capability grouping for the Agent path.
- Cloud Agent approval hosting now creates the hidden Gallery WebView only when a JavaScript skill actually needs it, avoiding platform WebView startup during ordinary chat initialization.
- Cloud chat now receives model-reported attachment MIME types rather than offering every media type. Standard Cloud no longer receives Agent-only tools/controls; Agent-only capability messaging is conditional.
- Cloud chat shell changes include an explicit layout-direction path and a new `SharedChatLayoutInstrumentedTest` that asserts Back remains left of the title and Settings/History remain right under an RTL ambient layout.
- Gemini HTTP 503 errors now produce a clearer temporary-unavailability message. A new fake-HTTP regression verifies the bounded retry is exhausted, status/request ID are retained, and the provider response body/API-key test sentinel is not exposed.
- Shared Gemma loading presentation was changed to use `SharedChatLoadingState`; this is a small shared UI change and should be visually checked against the original Gemma Standard baseline.

**Review assessment:** This is a focused and materially improved correction commit. The removal of Agent/MCP initialization from Gemma Standard and the separate Cloud Standard executor directly address the most important architecture regression from the prior review. Keep this commit; do not revert the MCP lifecycle work from the preceding commits.

**Still open / not proven by this commit:**
1. The Cloud Agent white-screen report is not conclusively closed. The commit changes runtime wiring and lazy WebView creation, but there is no dedicated end-to-end Cloud Agent screen-render/ready-state regression test in the diff. The added shared-shell test checks toolbar geometry only; it does not prove Cloud Agent initializes and renders on the S21.
2. Gemini HTTP 503 handling is improved, but the new test deliberately verifies a persistent 503 is retried twice and then reported. It does not establish that the provider/model is currently available or that the earlier live 503 has been resolved. Do not report Gemini inference acceptance without a separately approved live request.
3. Apply/OK dialog buttons being stacked vertically remains unaddressed: `ConfigDialog.kt` is not part of this commit's file list. Verify and correct the layout if it is still reproducible.
4. The four-way visual/behavioral parity check (Gemma Standard, Cloud Standard, Gemma Agent, Cloud Agent) has not been demonstrated by this commit. In particular, verify the Cloud composer send-button position/wrapping, empty state, top-bar action placement, and that Gemma Standard matches its original baseline.
5. The new `SharedChatLayoutInstrumentedTest` is added source, not a passing test result. No push-triggered GitHub Actions run or combined status check was returned for commit `1822e8e`; compilation/execution of the new AndroidTest class is therefore unverified by CI at this checkpoint.
6. No build or S21 install/test evidence for this commit was supplied. The earlier successful APK build/install and generic 11/11 S21 tests apply to earlier source revisions only.

**Next action / owner workflow:** Do not issue another broad implementation rewrite and do not install this APK yet. First run the current-head Shizuku debug build, complete JVM unit tests, and AndroidTest APK compilation; record exact task results and commit SHA. Then perform a focused source/UI review of `ConfigDialog.kt`, Cloud Agent route/ViewModel/session initialization, and shared Gemma loading/composer changes. If compile/test gates pass, Brian should perform the four-chat visual/device acceptance on the S21, with special attention to Cloud Agent first render and the Apply/OK row. Live Gemini/OpenRouter requests remain a separate explicit approval gate; no credentials or paid/unknown model request is implied.

**Status:** Commit `1822e8e` reviewed and retained. Architecture corrections are present in source. Cloud Agent screen acceptance, dialog layout, four-chat UI parity, current-head build/JVM/AndroidTest evidence, and any live-provider acceptance remain OPEN. Do not merge these results into Android MCP Chunk 02's numbered test evidence or alter the 12-chunk sequence.

## Android MCP — Native Commands and centralized tool-authorization policy (owner-approved roadmap, 2026-12-23)

**Status:** Approved for implementation. This roadmap entry records the agreed scope; it does not claim implementation or validation is complete.

**Integration branch:** `phase-10j-authoritative-ui-and-model-baseline`. Inspect the actual branch HEAD and relevant source immediately before implementation. Preserve unrelated work and existing security boundaries.

### 1. Centralized Gallery approval policy

Implement one centralized, impact-based approval policy for **all Gallery agent tool operations**, independent of whether an operation originates from a Native Command or a model-invoked tool.

**Gallery confirmation is required only for:**
1. File deletion.
2. File moving.
3. File generation/creation.
4. **Clear Background Memory** (cached/background-process cleanup).
5. **Delete App Cache** (one batch cache-trimming operation).

All other tool operations proceed without an additional Gallery confirmation, including read-only device/app inspection, ordinary Android controls, and non-destructive Termux/Shizuku operations.

**Security invariants:**
- Enforce the policy at a trusted application-side authorization/dispatch boundary. The operation's impact classification must come from trusted registered tool/operation metadata, not a model-supplied argument, prompt, or caller-controlled `native_command` flag.
- Apply the same policy to Native Commands and model-invoked tools; do not maintain conflicting per-entry-point approval rules.
- Preserve Android runtime permissions, special access, Shizuku authorization, Termux/Rish availability, NFC user/tag interactions, scoped storage, and all other platform/provider security checks. Removing a Gallery confirmation must never bypass an OS or provider authorization requirement.
- Preserve the existing file deletion and file-moving approval boundaries, and add equivalent explicit confirmation for file generation/creation.
- Ensure approval-required operations cannot execute before confirmation; handle cancellation, duplicate requests, and failures without duplicate side effects.
- Do not globally disable provider authorizers if doing so weakens model-invoked tools or provider-level protections. Refactor only as needed to centralize Gallery's additional confirmation decision while retaining lower-level security checks.

### 2. Native Commands catalog

Keep the catalog **flat, alphabetized by visible label**, with no categories, submenus, dashboards, or compound commands. Retain every existing unique suggestion except the removals explicitly listed below. Do not change the Cloud Model chat interface.

**Add these ten distinct commands:**
1. **App Data Size** — report installed-app storage, with app/data/cache breakdown where supported.
2. **App Memory Usage** — report memory use for a selected installed app/package.
3. **Clear Background Memory** — request Android to kill eligible cached/background processes; require Gallery confirmation and do not promise a specific amount of reclaimed RAM.
4. **Delete App Cache** — run one batch cache-trimming operation across eligible app caches using Android's supported cache-trimming mechanism; show one Gallery confirmation with **Yes** and **No**. No app-by-app selection, size preview, or additional confirmation steps. Explain that Android controls which cache data can be trimmed and may not empty every app cache.
5. **Device Memory Usage** — report overall device RAM usage.
6. **Foreground Activity** — report the current foreground activity.
7. **Network Interfaces** — report available network interfaces.
8. **Running Processes** — report running processes; do not add a separate Live Process Snapshot command.
9. **Storage Overview** — report device storage usage.
10. **System Uptime** — report device uptime.

**Remove these duplicate suggestions:**
- Termux battery status (duplicate of Android Battery status).
- Termux volume status (duplicate of Android Volume status).
- Set Termux music volume (duplicate of Android Set media volume).
- Termux flashlight on (duplicate of Android Turn flashlight on).
- Termux flashlight off (duplicate of Android Turn flashlight off).

**Remove Active downloads** from the Native Commands catalog and remove its deterministic operation only if it exists solely to support that menu entry. This is not a request to remove or impair any unrelated Gallery download capability.

**Do not add or reintroduce:** Installed system apps, Installed third-party apps, Disabled apps, Installed Apps as a bundled command, Live Process Snapshot, Package Memory Usage, Hardware Platform, Kernel Information, Device Model, Security Patch, Wi-Fi Diagnostics, Memory Overview, App Data Deletion/`pm clear`, HOME/BACK/media/volume keyevents, settings dumps, unrestricted logcat, or previously rejected “Not Recommended” commands.

**Catalog acceptance:** Verify the actual source catalog and report the resulting exact count; the expected arithmetic from the prior audit is 36 entries (26 retained unique existing suggestions plus 10 additions), subject to source verification. Every visible entry must resolve to one deterministic registered operation with a validated argument schema. No arbitrary model-generated shell command may be used as a Native Command.

### 3. Implementation and technical constraints

- Reuse the existing `NativeCommandCatalog`, `OperationRequest`, `DeterministicIntentResolver`, `DeterministicOperationDispatcher`, `AgentToolRegistry`, capability ownership/registry, and `UnifiedShellExecution` architecture where appropriate. Do not create a competing shell engine.
- Keep deterministic Native Command execution separate from arbitrary model-authored shell text. Use fixed operation IDs, fixed command templates, typed arguments, and strict package/parameter validation.
- **App Data Size:** use Android `StorageStatsManager` where supported. Add and explain the `PACKAGE_USAGE_STATS` special-access requirement; check access explicitly and provide a clear unavailable/permission path. Do not fabricate per-app stats.
- **App Memory Usage:** use a narrowly scoped fixed `dumpsys meminfo <verified-package>` operation through the existing Shizuku-capable execution router. Resolve the package from a verified installed-app source or validate it strictly; do not add unrestricted `dumpsys` to the generic shell allowlist.
- **Device Memory Usage:** prefer structured `/proc/meminfo` parsing or an existing safe equivalent.
- **Clear Background Memory:** use the fixed Android-supported `am kill-all` operation through the existing execution router, behind explicit Gallery confirmation. Report the actual result; do not guarantee a reclaimed-RAM quantity.
- **Delete App Cache:** implement as a single batch operation using Android's supported `pm trim-caches` mechanism with a documented free-space target. The user invokes the command, receives one standard Gallery approval prompt, and chooses **Yes** or **No**; do not add per-app selection, cache-size previews, or further confirmation steps. Do not use `pm clear` and do not claim every app cache is emptied.
- Respect Shizuku's non-root UID and Android app-private-data restrictions. Do not imply Shizuku grants root or access to another app's private data.
- Keep provider ownership singular and preserve existing capability availability/error reporting.

### 4. Required tests and review

Add focused tests covering:
- The centralized policy's five approval-required impact classes and direct execution for non-destructive classes.
- The same policy applied to both Native Command and model-invoked tool dispatch.
- Trusted operation classification; caller/model arguments cannot downgrade an operation's approval requirement.
- Approval, rejection/cancellation, failure, and duplicate-side-effect handling.
- Preservation of OS/provider authorization and existing file delete/move approval.
- Exact catalog labels, flat alphabetical ordering, intended removals/additions, unique operation IDs, production tool registration, and accepted/rejected argument schemas.
- Deterministic routing and bounded/error-aware execution for each new command, including unavailable permission/access paths and package validation.
- Accurate user-facing semantics for cache trimming and background process cleanup.

Before implementation, inspect the current source and tests and map every existing approval/authorizer path, including model-invoked tool dispatch. After implementation, review the complete diff for authorization bypasses and regressions. Report changed files, architecture decisions, exact catalog count, tests actually executed and results, and unresolved device/API constraints. Do not claim a test/build/device check passed unless it was actually run.

**Authorization boundary:** This approval covers the roadmap update and implementation of this defined scope. It does not authorize workflow dispatch, APK installation, device-side execution, permission changes, or live provider requests; obtain separate approval for those actions.

### Native Commands — reconciled 36-command catalog (owner-confirmed, 2026-12-23)

The following is the reconciled, visible Native Commands catalog derived from the original 51-entry inventory. It is **36 retained commands**, presented as one flat list alphabetized by visible label. This explicit list supersedes any ambiguity in earlier shorthand references to the retained catalog.

1. App Data Size
2. App Memory Usage
3. App Wake-Lock Status
4. Audio Devices
5. Available Sensors
6. Battery Status
7. Brief Vibration
8. Brightness Status
9. Camera Hardware Info
10. Clear Background Memory
11. Delete App Cache
12. Device Information
13. Device Memory Usage
14. Foreground Activity
15. Get My Location
16. IR Frequency Support
17. Keep Awake for 30 Seconds
18. Launch App by Package
19. Native Capability Status
20. Network Interfaces
21. Open a Web URL
22. Open Wi-Fi Settings
23. Read NFC Tag
24. Release App Wake Lock
25. Running Processes
26. Set Brightness to 50%
27. Set Media Volume
28. Speak Text
29. Storage Overview
30. System Uptime
31. Termux API Status
32. Termux Wi-Fi Details
33. Termux Wi-Fi Scan Results
34. Turn Flashlight Off
35. Turn Flashlight On
36. Write NFC Text

**Removal note — not a catalog entry:** Active downloads is removed from the Native Commands menu. Preserve unrelated Gallery download functionality.

**Deduplication and scope decisions from the original inventory:**
- Device Model, Hardware Platform, and Kernel Information are covered by Device Information.
- Live Process Snapshot and Package Memory Usage are covered by Running Processes and App Memory Usage, respectively.
- Security Patch, Disabled Apps, Installed System Apps, and Installed Third-Party Apps are not retained in this catalog.
- Wi-Fi Diagnostics is not retained as a duplicate of the existing Wi-Fi diagnostic commands.
- Termux Battery Status and Termux Volume Status are duplicates of the corresponding Android-level status commands.
- Set Termux Music Volume is a duplicate of Set Media Volume.
- Termux Flashlight On/Off are duplicates of Turn Flashlight On/Off.

**Count reconciliation:** The original 37 numbered lines included Active downloads solely as a removal note. Removing that note from the menu leaves exactly 36 retained commands. This catalog is flat and alphabetized; do not introduce categories, submenus, or compound commands.

### Workflow #1081 — Ask Image instrumentation assertion compile fix (2026-12-30)

- Static checks and the complete Shizuku debug unit suite passed (909 tests). The APK build then failed while compiling Android instrumentation tests because `AskImageOperationSelectorInstrumentedTest.kt` imported `androidx.compose.ui.test.assertDoesNotExist`, which is not exposed by the Compose UI test API version in this project.
- Replaced that unsupported extension assertion with the supported `onAllNodesWithText("Generate image").fetchSemanticsNodes().size` query and an explicit zero-count assertion. This preserves the test's intent: the unsupported Generate operation must not appear in the selector menu.
- This is an instrumentation-test source compatibility correction; no production behavior changed.
- Validation boundary: the #1081 workflow demonstrated the 909-test unit suite and adapter-evidence generation passing, but instrumentation compilation failed before the fix. No post-fix build, instrumentation execution, APK signing, or device validation has been performed. Await the next user-triggered workflow for verification.

### Workflow #1082 — instrumentation assertion, attachment accessibility, and IME sequencing fixes (2026-12-30)

- Static checks, the complete 909-test Shizuku debug unit suite, adapter-evidence generation, APK builds, and APK certificate verification all passed. Instrumentation compilation also passed; the Android 15 emulator suite then reported four failures among 82 tests (7 skipped).
- Ask Image picker tests were asserting exact standalone text where the UI correctly renders combined metadata lines. Updated the assertions to match the displayed operation labels and to use substring matching for the `Not established` status.
- Cloud image attachment thumbnails and their remove affordances previously exposed generic icon descriptions. Updated them to identify the specific attachment (`Preview of <filename>` and `Remove <filename>`), improving accessibility and matching the attachment identity presented in the UI.
- The Cloud Agent screen instrumentation test performed an IME focus/show/hide cycle before submitting prompts. On the hosted API 35 emulator this disrupted the subsequent send interaction. Moved the keyboard geometry check after the two prompt/response checks so the test first exercises the normal composer send path, then validates IME spacing without placing another send behind the focus cycle.
- Validation boundary: these corrections are source-reviewed and committed, but no post-fix build, unit test, emulator instrumentation run, or device validation has been performed. The next user-triggered workflow must verify all four corrections.


### Workflow #1083 — resolver instrumentation fixture memory isolation (2026-12-30)

- Static checks, the complete 909-test Shizuku debug unit suite, adapter-evidence generation, instrumentation compilation, APK build, and APK certificate verification all passed. The Android 15 emulator instrumentation suite then failed one test: `CloudCatalogResolverInstrumentedTest.fiveIdenticalOpenRouterFixtureRefreshesStoreOneSnapshotAndKeepFiveRuns`.
- The failure was an `OutOfMemoryError` in protobuf DataStore parsing, with a 192 MiB app heap and approximately 88 KiB free. The test initialized the full bundled registry seed (about 28 MB), then ran five resolver refreshes against that full migrated registry. Unlike the adjacent repeated-refresh test, it did not compact the fixture after initialization. It also retained the complete first-refresh registry state solely to print a storage diagnostic.
- Updated the test to call the existing `compactResolverFixture(dataStore)` helper immediately after seed migration, matching the memory-bounded setup used by the neighboring repeated-refresh test. Replaced the retained full protobuf state with the already-formatted storage-breakdown string, preserving the diagnostic without holding a second registry graph live.
- This is instrumentation-test fixture isolation only; no production registry behavior, serializer, or heap limit changed.
- Validation boundary: the OOM and heap limit are confirmed by the workflow XML and emulator logcat. The fix is source-updated and committed, but no post-fix build, unit test, emulator instrumentation run, or device validation has been performed. Await the next user-triggered workflow before declaring the instrumentation suite green.


### Workflow #1084 — complete CI and Android 15 instrumentation baseline restored (2026-12-30)

- The user-triggered workflow passed both jobs. Static checks, adapter-evidence generation, production and instrumentation compilation, the complete 909-test Shizuku debug unit suite, debug/release APK builds, signing verification, and release/artifact publication all succeeded.
- Android 15 emulator instrumentation completed with 75 passed, 7 environment-dependent skips, and zero failures/errors (82 JUnit test cases). The skipped tests are live Shizuku/Termux integration cases whose services/apps/permissions are not present in the hosted emulator.
- This validates the resolver instrumentation fixture correction from Workflow #1083 on the tested revision. No additional source fix was necessary.
- Validation boundary: hosted CI build, signing, and emulator checks passed. This does not establish installation or runtime behavior on the user's physical Galaxy S21.

### Audio Scribe — Local/Cloud parity project (Slices A–C source work complete; Slice D queued, 2026-12-30)

**Project objective:** Bring Cloud Audio Scribe into functional and interaction parity with Local Audio Scribe, using Local as the reference implementation. Keep Audio Scribe distinct from Video Moment, Ask Image, and Agent Chat. Do not change Local behavior merely to simplify Cloud implementation; preserve working Cloud behavior and close demonstrated parity gaps.

**Shared implementation principles**
- Use the same Audio Scribe user workflow and shared chat/message conventions across Local and Cloud. Keep provider/model eligibility separate from interface identity: any model with at least one independently verified, Gallery-executable audio operation may qualify; the Picker and operation selector expose only the operations verified for that exact provider/model.
- Distinguish audio-clip understanding/transcription from microphone dictation. Audio Scribe attaches a clip and sends it with a user prompt; chat ASR dictation transcribes live microphone speech into composer text. They are related but separate flows and must not be conflated.
- Keep operation categories distinct: audio understanding/transcription, audio editing, and audio generation. Do not expose editing or generation merely because a model advertises audio input/output; require exact provider route, request/response contract, Gallery adapter, tests, and current evidence.
- Preserve explicit media-transmission consent, account authorization, pricing visibility/acknowledgement, bounded attachment processing, cancellation, no automatic replay of uncertain or billable requests, and cleanup of temporary audio bytes/streams.
- No workflow dispatch, builds, tests, device operations, or live provider requests are authorized by this roadmap entry. The user will run validation workflows.

**Slices**
- **Slice A — Local reference and parity audit.** Map the Local Audio Scribe screen, shared chat shell, audio recording/import/normalization, audio message/history serialization, model/runtime initialization, limits, cancellation and cleanup; map Cloud Audio Scribe UI, attachments, provider routes, Picker evidence, response handling, and tests. Produce a provider/operation matrix, parity-gap list, and shared contract. No production behavior changes until the audit is complete.
- **Slice B — Shared audio contract and model eligibility.** Define provider-neutral audio request/attachment/result/failure/session contracts; verify exact model and provider operation evidence; align Picker filtering and per-operation selection with Local/Cloud policy; reject unsupported or stale evidence fail-closed.
- **Slice C — Cloud audio adapters and transport.** Implement or complete provider-specific transcription/understanding, editing, and generation only where documented and Gallery-renderable. Preserve MIME/format/size limits, request serialization, typed results, endpoint-family separation, cancellation, and no automatic retries for billable operations.
- **Slice D — Lifecycle and privacy.** Align Local/Cloud session identity, cancellation/stop/reset, model/provider switching, interrupted requests, attachment retention, temporary-buffer cleanup, recording permission/consent, and persistence boundaries.
- **Slice E — UI parity.** Bring Cloud Audio Scribe into parity with the Local reference: empty state, recorder/import, attachment preview/removal, prompt composer, operation selector, transcript/result rendering, playback where supported, history, loading/error states, and accessibility. Avoid unnecessary Local UI changes.
- **Slice F — Regression and final audit.** Add unit and instrumentation coverage for contracts, provider serialization/parsing, capability evidence, operation selector, media limits/MIME handling, attachment lifecycle, session switching/cancellation/recovery, persistence, and Local/Cloud parity. Review the complete diff, roadmap, privacy/cost behavior, and unresolved provider/device constraints before the user-run final workflow.

**Initial Slice A source findings (confirmed from branch `fix/full-unit-suite-baseline`)**
- Local Audio Scribe is `BuiltInTaskId.LLM_ASK_AUDIO`, rendered by `LlmAskAudioScreen` through the existing `ChatViewWrapper` with audio attachment input enabled. Its empty-state copy describes one audio clip up to 30 seconds and a user prompt.
- Local chat submission collects `ChatMessageAudioClip` items, converts them to WAV bytes with `genByteArrayForWav()`, and passes them to the local runtime as `Attachment.AudioBytes`. Runtime/session initialization enables audio input for this task.
- Local recording uses `AudioRecorderPanel` and Android `AudioRecord` PCM capture. Local file import is a WAV path using `convertWavToMonoWithMaxSeconds`; that helper assumes a 44-byte WAV header, normalizes 8-bit PCM to 16-bit, downmixes stereo, upsamples rates below 16 kHz, and trims to 30 seconds. These assumptions and file-size/malformed-header behavior require deeper review before they become shared-contract rules.
- Local chat also has a separate live ASR dictation path through `ChatAsrDictationViewModel` and `AsrServiceProvider`. It is not the same operation as attaching an audio clip for Audio Scribe.
- Cloud Audio Scribe already has a task-to-interface mapping (`LLM_ASK_AUDIO` → `AUDIO_SCRIBE`), a separate Cloud screen, audio URI/recording attachments, attachment previews/state, and operation gating. Cloud attachments are bounded by the shared 12 MiB per-file contract.
- Cloud operation taxonomy already defines transcription, editing, and generation. The current tested provider adapters establish audio transcription for Gemini GenerateContent inline audio and OpenRouter Chat Completions `input_audio`; OpenRouter MIME mapping includes WAV, MP3, M4A, AAC, OGG, FLAC, and AIFF. The provider contract/evidence registry explicitly has no verified Gallery audio-editing route, no verified OpenRouter audio-generation route, and Gemini audio-generation playback/result handling is not implemented. These operations must remain unavailable unless and until implemented and tested.
- Existing Cloud transport tests cover Gemini and OpenRouter audio transcription request serialization and text response parsing. The source tree currently shows no dedicated ASR service unit-test suite; Slice A will verify the full test inventory and identify missing coverage rather than assume it is absent based only on filename filtering.
- The Local and Cloud screens share message renderers and concepts but have distinct screen/composer implementations. A line-by-line parity review remains required; do not claim visual/behavioral parity based solely on shared message components.

**Slice A remaining audit tasks**
1. Trace the complete local and Cloud Audio Scribe send, history restore, retry, session reset, and response paths, including exact audio byte conversion and provider URI loading.
2. Verify recorder permission, cancellation/disposal, empty/oversized/corrupt file behavior, MIME sniffing, duration/sample-rate/channel assumptions, memory bounds, and cleanup of PCM/WAV/base64 buffers.
3. Reconcile exact local model audio capability/runtime flags with Cloud operation eligibility and exact provider/model evidence; distinguish audio input, output, and executable Gallery support.
4. Compare the Local and Cloud screen states, empty state, recording/import controls, previews/removal, operation selection, message timeline, persistence, and errors.
5. Inventory all ASR/audio-related unit and instrumentation tests, identify concrete coverage gaps, and produce the provider/operation matrix plus shared-contract recommendation.

**Current status:** Slice A source audit is complete and documented below. No production source changes, builds, tests, emulator runs, device checks, or live provider calls have been performed for Audio Scribe.


**Slice A audit outcome — Local reference, Cloud baseline, and parity gaps (2026-12-30)**

**Local reference workflow**
- Audio Scribe is a normal Local chat task with audio enabled only when the selected Local model advertises audio support. The Local runtime is initialized with audio enabled for the task and receives attached clips as `Content.AudioBytes` through the existing LiteRT-LM path.
- Shared Local composer policy is explicit: one audio clip per message, maximum 30 seconds, captured at Gallery's 16 kHz mono PCM16 baseline. Recording is implemented by `AudioRecorderPanel`; the parent requests RECORD_AUDIO permission. The WAV import path normalizes 8-bit input to 16-bit, downmixes stereo, upsamples sample rates below 16 kHz, and trims to 30 seconds.
- Local `ChatMessageAudioClip` uses mono PCM16 plus sample rate, can generate a WAV payload, renders through `AudioPlaybackPanel`, and is persisted by `ChatMessageMapper` through the app's session-scoped audio cache. Restored clips are read back from the private cached path.
- Audio Scribe is also included in Local speech-input (ASR dictation), read-aloud (TTS), and Audio Config onboarding task sets. Live dictation is a separate composer flow backed by `ChatAsrDictationViewModel` and the selected `AsrServiceProvider`; it is not the attached-clip transcription request.

**Cloud baseline and verified provider/operation matrix**
| Operation | Gemini Developer | OpenRouter | Current Gallery status |
|---|---|---|---|
| Audio transcription / understanding | GenerateContent inline audio → text; serializer/parser and adapter evidence tests exist | Chat Completions `input_audio` → text; MIME-derived format serializer/parser and adapter evidence tests exist | Implemented and tested; exact-model/provider evidence still gates each model |
| Audio editing | No verified Gallery route/typed result | No verified Gallery route/typed result | Not implemented; must remain unavailable |
| Audio generation | Provider speech-generation semantics are documented, but Gallery audio playback/result handling is not implemented | No verified Gallery-supported audio-generation route registered | Not implemented; must remain unavailable |
| Audio embeddings | Gemini Embedding 2 has a separate embedding route for audio input | No equivalent Audio Scribe transcription route implied | Separate embedding capability, not an Audio Scribe operation |

- `CloudGalleryInterface.AUDIO_SCRIBE` is already mapped from `LLM_ASK_AUDIO`. Interface membership is intentionally broad: any one verified, Gallery-executable operation in the audio domain can qualify a model. The operation selector filters the exact model's operation evidence; modality presence alone is not enough.
- Cloud attachment selection accepts audio URIs and recorded WAV bytes, and the native runtime resolves URI content under bounded reads before handing bytes to the provider adapter. The Cloud attachment contract is 12 MiB per message/attachment policy, while the lower-level URI reader has a 16 MiB hard read ceiling before the stricter Cloud contract is applied.
- Cloud's shared chat adapter clears audio/media attachment bytes from the provider transcript after the answer and on failed/cancelled turns. This is an intentional privacy boundary: provider conversation history retains text/tool transcript, not the raw audio bytes.

**Concrete parity gaps and decisions for implementation**
1. **Clip count/duration mismatch:** Local enforces one clip up to 30 seconds. Cloud's pending attachment list does not currently apply the Local one-clip count or 30-second duration rule; Cloud uses byte limits and provider-supported MIME formats instead. Decide whether Audio Scribe should share the Local cap or explicitly communicate provider-specific limits.
2. **Import format mismatch:** Local's UI uses a WAV import/normalization path; Cloud can accept multiple provider-supported audio MIME types. A shared contract should distinguish canonical normalized Local PCM/WAV from original Cloud MIME/encoded bytes without falsely treating every provider format as Local-compatible.
3. **Cloud imported-audio history:** Recorded Cloud audio is represented as `ChatMessageAudioClip`, but imported `AudioUri` attachments are added to the timeline as `ChatMessageFile` placeholders. The generic message mapper serializes a file path only when a local app-private copy exists; a URI-only Cloud audio message has no such path, and the provider adapter deliberately removes media bytes from its retained transcript. After history restoration, the filename/placeholder may remain but the original imported audio is not replayable. Decide whether this is the intended privacy policy or whether an explicit user-controlled local cache is required.
4. **Live dictation parity:** Local Audio Scribe has the shared ASR dictation composer path because Local `ChatPanel` resolves `ChatAsrDictationViewModel` for the chat composer. Cloud currently creates that dictation ViewModel only for Agent Chat, so Cloud Audio Scribe does not expose the same live dictation control. Decide whether to add it or intentionally scope dictation to Local.
5. **Result modality boundary:** Both Cloud providers currently return text for the supported transcription operation. There is no typed Gallery audio-artifact result or shared Cloud audio playback renderer for generated speech. Do not expose audio generation/editing until a complete typed result and playback/persistence lifecycle exists.
6. **Input hardening:** Local WAV conversion reads the entire selected file into memory before duration trimming and assumes a 44-byte WAV header. It does not establish a pre-read file-size cap or robust RIFF chunk parsing. This is a concrete hardening target; validate malformed/truncated WAVs, unsupported PCM encodings, unusual channel counts, extreme sample rates, and oversized inputs before decoding/allocating.
7. **Temporary data ownership:** Local recordings and imported audio are held in byte arrays/streams and session cache files; Cloud creates bounded byte arrays for provider submission and clears adapter-held references at turn completion. Review cancellation paths, duplicate buffers (PCM plus WAV plus base64), and private cache deletion/retention before implementing any shared abstraction.

**Regression coverage inventory**
- Existing Cloud coverage includes `CloudInferenceTransportTest.geminiAudioTranscriptionSerializesAuthenticatedAudioAndReturnsText`, `CloudInferenceTransportTest.openRouterAudioTranscriptionSerializesAudioAndParsesText`, Cloud Audio Scribe interface/operation mapping tests in `CloudChatScreenCapabilityTest`, and the general Cloud capability/adapter evidence suites.
- The current source tree contains no dedicated Local ASR service unit tests, no dedicated Audio Scribe screen/ViewModel integration suite, and no Cloud Audio Scribe attachment/history instrumentation suite. The seven skipped live Shizuku/Termux tests in CI are unrelated.
- Required additions include WAV parser/normalizer boundaries; recorder lifecycle and max-duration behavior; Local audio runtime handoff; Cloud URI read/size/MIME handling; Cloud operation eligibility and fail-closed behavior; imported-vs-recorded audio history semantics; cancellation/cleanup; and Local/Cloud composer parity.

**Shared contract recommendation**
- Define a provider-neutral Audio Scribe turn with canonical task/session identity, prompt, ordered audio attachment descriptors (name, declared and detected MIME, encoded bytes or owned URI, sample rate/channel/duration metadata when known), selected operation, consent/pricing state, cancellation handle, and a typed result/failure.
- Keep raw media bytes out of durable Cloud provider transcript history. If replayable Cloud history is required, make it an explicit app-private session-cache policy with bounded storage, clear deletion semantics, and user-visible retention behavior—not an accidental side effect of a URI grant.
- Treat Local PCM/WAV normalization as a Local adapter responsibility and Cloud MIME serialization as a provider adapter responsibility. Share validation metadata and policy, not assumptions about identical wire formats.
- For the first implementation milestone, support only audio transcription/understanding end-to-end. Editing and generation remain hidden until both providers (or a particular provider/model) have verified Gallery routes, typed response contracts, playback/rendering, cleanup, and tests.

**Slice A completion boundary:** Source audit, Local/Cloud flow mapping, current provider-operation matrix, confirmed parity gaps, and regression-test inventory are documented. The seven follow-up questions above are design/implementation decisions for subsequent slices, not reasons to block the audit. No production source behavior was changed and no Audio Scribe tests/builds were run.


**Slice B — shared contract and exact operation eligibility (2026-12-30)**

**Decisions adopted from the Slice A audit**
- The shared Audio Scribe workflow accepts one attached clip up to 30 seconds. This is a workflow-level limit, not a claim that Local and Cloud use the same encoding. Provider-specific encoded-byte ceilings remain adapter policy; Cloud retains its existing 12 MiB attachment ceiling.
- Local continues to normalize supported imports/recordings to its canonical mono PCM16/WAV runtime input. Cloud preserves supported source MIME formats and performs provider-specific serialization. Shared descriptors carry MIME, encoded byte count, and optional duration/sample-rate/channel metadata; they do not own Android URIs or raw media bytes.
- Live microphone ASR dictation remains a separate composer speech-input feature. It is not conflated with an attached Audio Scribe clip and is not added to the provider-neutral clip request.
- Cloud imported-audio replay after history restore remains intentionally unavailable unless a future explicit app-private cache/retention feature is designed. Raw audio bytes stay out of durable provider transcript history.
- The first end-to-end milestone exposes transcription/understanding only. Editing and generation remain represented as distinct operation identities but cannot be offered until exact provider route, complete Gallery implementation, typed output handling/playback, lifecycle cleanup, and tests are present.

**Source changes**
- Added provider-neutral AudioScribeContract.kt with operation identities, attachment descriptors, turn request, typed transcript/audio-artifact results, and typed failure categories.
- The request enforces one attached clip, requires one clip and verifiable duration for transcription, and validates it against the shared 30-second maximum. MIME metadata is validated as audio, while encoding and byte-size ceilings remain runtime/provider-specific.
- The contract carries stable ChatModelIdentity, session/turn IDs, explicit media-transmission consent, and paid/unknown-cost acknowledgement. It intentionally carries no raw bytes, URI grant, provider endpoint, or provider-specific payload.
- Added a Cloud model projection helper that lists only operations for which the exact provider/model currently passes Gallery's complete adapter evidence gate. Both Cloud interface eligibility discovery and the Cloud chat operation selector now source the Audio Scribe operation set from the shared operation enum rather than maintaining separate hand-written lists. Catalog audio modality alone remains insufficient.
- Added focused contract tests for operation identity mapping, clip count/duration/MIME validation, provider MIME independence, defensive audio-artifact ownership/clearing, and fail-closed Cloud model eligibility when only audio modality (without exact evidence and a tested adapter) is present.

**Validation boundary and remaining work**
- Source and test changes are committed as the Slice B contract/eligibility implementation. Final source review confirms the shared operation list is used by Cloud interface eligibility and the Cloud operation selector, while exact-model capability and complete adapter evidence remain the eligibility gate. No Gradle build, unit test, instrumentation test, workflow dispatch, device operation, or live provider request was run; the user will run the validation workflow at the agreed project boundary.
- Local's existing PCM/WAV execution path is intentionally unchanged; Slice C will wire the shared metadata into provider adapters without changing Local normalization.


**Slice C — Cloud audio adapters and transport (source implementation complete, 2026-12-30)**

**Provider transport baseline retained**
- The existing Gemini transcription route remains GenerateContent inline audio (inlineData with normalized MIME and base64 bytes) and returns text.
- The existing OpenRouter transcription route remains Chat Completions input_audio with explicit provider format mapping and returns text. Unsupported OpenRouter audio formats fail preflight before a provider request.
- Existing CloudInferenceTransportTest coverage already exercises authenticated Gemini audio serialization/text parsing and OpenRouter input_audio serialization/format/text parsing. No alternate provider endpoint or unverified audio-generation route was added.
- Audio editing and audio generation remain unavailable. The only Cloud Audio Scribe operation wired end-to-end in this slice is audio transcription.

**Cloud adapter integration**
- Extended the attachment handoff with optional audio duration metadata. Cloud recorded clips calculate duration from their mono PCM16 sample count and sample rate; imported content URIs use Android MediaMetadataRetriever where available.
- NativeAgentRuntimeExecutor forwards the active runtime session identity and audio duration metadata with the bounded Cloud attachment. The Local inference path and Local WAV normalization behavior are unchanged.
- CloudAgentModelAdapter now constructs the shared AudioScribeTurnRequest for audio transcription, including exact ChatModelSelection.Cloud identity, active session/turn IDs, prompt, attachment descriptor, explicit media consent, and cost acknowledgement. It then projects the shared operation into the existing CloudInferenceRequest and provider transports.
- The adapter uses exact-model supportsGalleryOperation(AUDIO_TRANSCRIPTION) evidence rather than relying on generic GenerateContent eligibility. It rejects missing session identity, multiple clips, unsupported MIME, unknown duration, and known duration above 30 seconds before provider dispatch.
- Cloud attachment duration metadata is optional at the generic attachment layer so Video Moment and other media workflows do not inherit Audio Scribe's 30-second cap. Audio Scribe's shared request contract applies that cap specifically to its own clip workflow.
- Audio transcription bypasses bounded automatic retry in both streaming and non-streaming dispatch. A provider failure with uncertain billable execution is not automatically replayed.

**Regression coverage added**
- Added adapter tests for contract-to-CloudInferenceRequest projection, exact Audio Scribe operation evidence, missing session identity, multiple-clip rejection before provider dispatch, and no automatic retry after an ambiguous provider failure.
- Added contract tests for duration metadata propagation, fail-closed handling when duration is unknown, and rejection of known clips over 30 seconds or duration metadata on non-audio attachments.
- Existing Gemini and OpenRouter transport tests remain the provider serialization/parsing regression coverage. The full validation workflow has not been run.

**Slice C completion boundary**
- Source integration and source review are complete. No Gradle build, unit test, instrumentation test, workflow dispatch, physical-device operation, or live provider request was run; the user will run the agreed validation workflow after Audio Scribe implementation is complete.
- Slice D will audit cancellation, session reset/switching, buffer erasure and retained references, URI permission lifecycle, temporary data cleanup, and the deliberate no-replay boundary. Slice E will complete UI parity; Slice F will add remaining end-to-end regression coverage and final audit.

**Slice D — Cloud lifecycle and privacy (source implementation complete, 2026-12-30)**

**Lifecycle and ownership changes**
- Cloud audio handoff buffers are now treated as adapter-owned after handoff. The native runtime copies Attachment.AudioBytes before passing them to Cloud, so adapter cleanup never zeroes the composer/session's original attachment object.
- CloudAgentModelAdapter zeroes audio payload arrays after a completed transcription, on provider/validation failure or coroutine cancellation, when a pending handoff is replaced, when a new user turn supersedes a prior tool-call round-trip, and when the adapter session closes.
- Audio payloads are retained only as long as required for a provider/tool-call round-trip. Durable conversation history continues to remove media attachments and retain text/tool transcript only.
- Runtime attachment construction now erases any already-created audio buffers if a later attachment fails validation or the combined attachment-size check fails.
- Runtime execution clears an unconsumed pending attachment handoff in its finally path, covering failures between attachment preparation and adapter promotion (for example, a capability-group switch failure).
- Audio URI imports no longer request persistable URI grants. They use the transient picker grant and are read into the bounded ephemeral handoff at send time; no durable URI grant is retained for Cloud Audio Scribe history replay. Existing non-audio attachment grant behavior is unchanged.
- The no-automatic-replay policy remains in force for both streaming and non-streaming audio transcription. No retry was added for ambiguous or potentially billable outcomes.

**Regression coverage added**
- Added tests proving pending audio buffers are erased when replaced or when the adapter session closes.
- Added a successful-transcription test proving the adapter-owned payload is erased after the final response and raw attachments do not remain in conversation history.
- Extended the ambiguous-provider-failure test to verify payload erasure while retaining the single-dispatch/no-retry assertion.

**Review boundary and remaining work**
- Source review covered Cloud adapter attachment promotion, provider dispatch, tool-call continuation, final transcript creation, failure/cancellation cleanup, runtime attachment construction, and Cloud URI-picker grant behavior. Local recording, WAV normalization, Local runtime, and Local history behavior remain unchanged.
- Slice D source work is complete; Slice E (UI parity) and Slice F (regression/final audit) remain.
- No Gradle build, unit test, instrumentation test, workflow dispatch, physical-device operation, or live provider request was run. The user will run the agreed validation workflow after Audio Scribe implementation is complete.
**Slice E — Audio Scribe UI parity (source implementation complete, 2026-12-30)**

**Parity audit and changes**
- Confirmed Local Audio Scribe is the reference for recorded clip composition, waveform playback, message timeline rendering, and the separation between attached audio clips and live ASR dictation. Audio Scribe's Local entry point exposes the clip recorder, not the Agent Chat live-dictation control; Cloud does not add an unrelated dictation control.
- Cloud already uses the shared chat timeline and provider-neutral message body renderers. Recorded audio is represented in the user message timeline as ChatMessageAudioClip and therefore uses the same AudioPlaybackPanel waveform/playback renderer as Local.
- Added the same waveform/playback preview to the Cloud composer for recorded audio clips. Imported audio remains a file-style attachment preview because Cloud accepts provider-supported encoded audio formats rather than normalizing all imported formats into Local PCM playback buffers.
- Cloud Audio Scribe composer now enforces the shared one-clip-per-message and maximum-30-second contract before provider dispatch. Imported clips must have verifiable duration metadata; unknown or over-limit duration is explained before submission. This UI rule is scoped only to Audio Scribe and does not restrict generic Cloud chat audio attachments.
- Cloud transient composer state is now keyed by both model identity and Gallery task/interface. Switching between Audio Scribe, Ask Image, Video Moment, or another Cloud chat interface cannot carry pending attachments, uncertain-turn state, or submission bookkeeping into the next interface. Interface disposal also releases the pending composer collection.
- Existing verified-operation selection remains model/provider-evidence driven. The Audio Scribe operation selector exposes only exact operations from audioScribeOperations(); unsupported editing and generation remain unavailable. Imported/recorded clip submission still uses the transcription operation when that is the only verified media operation.
- Camera, microphone permission prompts, attachment removal, error messaging, send/stop controls, and shared message timeline behavior remain in the Cloud shared chat shell. No Local production code was changed.

**Regression coverage added**
- Added pure state-scope coverage proving composer state keys differ across models and interfaces.
- Added Audio Scribe composer validation tests for exactly one clip, verified duration, the 30-second boundary, and rejection above the limit.

**Review boundary and remaining work**
- Slice E source work is complete. Slice F (regression coverage and final implementation audit) remains.
- No Gradle build, unit test, instrumentation test, workflow dispatch, physical-device operation, or live provider request was run. The user will run the agreed validation workflow after Audio Scribe implementation is complete.

**Slice F — Audio Scribe regression and final source audit (source implementation complete, 2026-12-30)**

**Cross-slice audit**
- Re-reviewed the shared AudioScribeContract, exact provider/model operation evidence projection, CloudAgentModelAdapter request construction and dispatch, Gemini/OpenRouter audio transport coverage, NativeAgentRuntimeExecutor attachment ownership, CloudChatScreen composer/timeline behavior, transient state scoping, and Audio Scribe regression tests.
- Confirmed the transcription contract requires exactly one audio attachment, verifiable positive duration, and a maximum duration of 30 seconds. Unknown duration fails closed before provider dispatch. Generic Cloud audio attachments remain outside the Audio Scribe-only duration/count policy.
- Confirmed Audio Scribe dispatch requires the exact AUDIO_TRANSCRIPTION Gallery operation evidence gate, passes the active runtime session identity, and propagates media-transmission consent and paid/unknown-cost acknowledgement into the existing Cloud inference preflight.
- Confirmed audio transcription bypasses bounded automatic retry for both streaming and non-streaming provider paths. Existing streaming ambiguous-failure coverage was supplemented with a non-streaming one-dispatch regression test.
- Confirmed NativeAgentRuntimeExecutor copies composer-owned PCM/WAV bytes before Cloud handoff. Adapter-owned buffers are erased on successful terminal response, provider/validation failure, coroutine cancellation, handoff replacement, superseding user turn, and adapter session close. Tool-call continuation is the intentional exception: media remains available only across the same user-turn tool round-trip and is cleared on final completion/failure or the next user turn.
- Confirmed durable Cloud conversation history strips raw media attachments after terminal completion and retains textual/tool transcript only. Audio URI grants are not made persistable; imported audio is ephemeral and is not promised to replay from restored history. This is an intentional privacy boundary, not a history playback feature.
- Confirmed Cloud Audio Scribe uses the shared message timeline and AudioPlaybackPanel for recorded clips, file-style previews for imported encoded formats, and the same one-clip/30-second UI policy. Live ASR dictation remains separate and is not added to the Audio Scribe interface.
- Confirmed Cloud transient composer collections, uncertain-turn state, submission bookkeeping, attachment errors, recorder/camera presentation, and text-history presentation are scoped by model identity plus Gallery task/interface. Interface disposal clears pending composer attachments. Local production code remains unchanged.
- Reviewed WAV normalization concerns in the Local path. Large-file pre-read allocation and assumptions about WAV header layout remain a separate Local hardening follow-up; no unrelated Local behavior was changed as part of Cloud parity.

**Regression additions**
- Added a non-streaming Audio Scribe ambiguous-provider-failure test proving a single provider dispatch and adapter-owned byte erasure.
- Added deterministic coroutine-cancellation coverage proving adapter-owned audio payload erasure and absence of media in conversation history after cancellation.
- Existing tests cover exact route evidence, session identity, one-clip enforcement, verified duration and 30-second boundary, streaming no-retry behavior, replacement/session-close cleanup, successful completion cleanup, and transcript-only history.
- Source tests were added/reviewed only. No Gradle build, unit test, instrumentation test, workflow dispatch, provider request, or physical-device operation was run.

**Final status and remaining risks**
- Audio Scribe Slices A–F are source-implementation complete. Local/Cloud parity is limited to the agreed recorded-clip workflow; live ASR dictation, generated-audio playback, audio editing, and audio generation remain unavailable unless and until a complete exact-model/provider Gallery adapter and evidence exist.
- Imported Cloud audio attachments intentionally do not replay from restored history. Local WAV converter hardening remains a separate follow-up.
- The user will run the agreed validation workflow after this implementation. CI, compilation, runtime behavior, and physical-device acceptance remain unverified for Audio Scribe.

- **Persistence clarification from the final audit:** The adapter/provider transcript drops raw audio attachments after the inference turn, but Cloud's user-visible `ChatMessageAudioClip` is intentionally retained by the shared chat timeline and serialized by `ChatMessageMapper` into the existing session-scoped audio cache for playback after history restoration. Therefore, the accurate privacy boundary is **no raw audio in the provider conversation transcript; app-local session media cache remains for the visible playback message**, matching the established Local chat-message behavior. This cache is not an automatic Cloud URI grant and is not a provider-side retention claim. Session deletion/cache cleanup remains governed by the shared session manager lifecycle.


**Pre-workflow deep inspection (2026-12-30)**
- Re-inspected the final branch head across the Cloud adapter, provider-neutral inference contract, Gemini and OpenRouter audio serialization tests, Audio Scribe contract tests, runtime attachment construction, Cloud composer/send path, message timeline, and lifecycle cleanup.
- Confirmed the production path is connected end-to-end: Audio Scribe UI operation selection → task-scoped runtime request → bounded Cloud attachment handoff → CloudAgentModelAdapter exact AUDIO_TRANSCRIPTION evidence gate → provider-neutral CloudInferenceRequest → Gemini GenerateContent inline-audio or OpenRouter Chat Completions input_audio serialization → text response.
- Confirmed operation discovery remains evidence-gated through audioScribeOperations() / supportsGalleryOperation; audio modality alone does not make a model eligible. Editing and generation remain hidden unless their independent complete Gallery operations are verified.
- Confirmed provider transport regression coverage includes Gemini and OpenRouter authenticated audio request serialization, WAV MIME/base64 or input_audio format fields, text response parsing, and streaming media round trips. OpenRouter rejects unsupported audio MIME (including Opus) before dispatch. Adapter tests cover exact operation evidence, session identity, clip count, retry suppression, and buffer cleanup.
- Fixed a Cloud composer compile defect found during the inspection: the recorded-audio send handoff referenced an out-of-scope durationMillis; it now derives duration from the selected AudioClip via recordedAudioDurationMillis(clip).
- Fixed the new cancellation test's missing kotlinx.coroutines.launch import and removed duplicate JUnit setup/teardown methods from CloudAgentModelAdapterTest.
- These are source changes only. No compilation, test execution, workflow dispatch, provider request, or device test was run. The workflow should now be run by the user for authoritative compilation and regression validation.


**Workflow #1085 failure analysis (2026-12-30)**
- Workflow #1085 completed static checks successfully, then failed in the full Shizuku debug JVM suite: 927 tests completed, with two Audio Scribe adapter tests failing. APK build, signing, and emulator instrumentation stages were skipped as downstream stages.
- Root cause: CloudAgentModelAdapter checked the model's exact Gallery operation eligibility before validating the Audio Scribe request envelope. The two tests intentionally used a generic model fixture without verified audio-operation evidence, so the capability rejection masked the expected missing-session and multiple-clip contract errors.
- Corrected validation order: Audio Scribe now checks for a nonblank active session ID and exactly one clip before the model eligibility gate. These are local pre-dispatch validations only; the exact AUDIO_TRANSCRIPTION evidence gate remains mandatory before provider inference.
- Source change committed as `fix: validate Audio Scribe request before model eligibility`. No tests, builds, workflow reruns, provider calls, or device operations were initiated during debugging. The user will run the next validation workflow.

### Workflow #1086 — complete Cloud validation baseline and S21 eligibility regression (2026-12-30)

**Workflow #1086 validation:** Brian reported the workflow passed. The run completed static checks, the full Shizuku debug JVM unit suite, all 126/126 adapter-validation cases, debug/release/instrumentation APK compilation, debug/release signing verification, and the Android 15 emulator instrumentation suite. APK artifact/release publication succeeded. This does not establish physical Galaxy S21 visual acceptance; Brian performed that separately after downloading the debug artifact.

**Physical-device visual findings reported by Brian:**
- The Cloud Model entry point remains absent inside Video Moment.
- Gemini presents no eligible models in any of the five Cloud interfaces.
- Agent Chat presents no eligible Cloud models from either provider.
- OpenRouter has eligible models in AI Chat, Ask Image, Audio Scribe, and Video Moment.

**Source diagnosis — provider capability evidence was normalized but not consumed consistently:**
- `CloudCapabilityDiscoveryEngine.modelOperationEvidence()` required Registry evidence for `canonical_model_id`, `input_modalities`, and `output_modalities` before it would trust normalized capability values.
- Gemini `models.list` does not report modalities. Gallery already maintains exact-model, official-documentation-backed Gemini profiles in `CloudModelCatalogRepository.kt`, and the normalizer assigns those profiles plus an exact `capabilitySourceUrl`. The bundled Registry enrichment labels its captured Gemini modality group `GOOGLE_SNAPSHOT_FACTS_NOT_REFRESHED` with MEDIUM confidence. The discovery engine downgraded that Registry evidence to INFERRED and ignored the independently maintained exact-ID profile, excluding Gemini models even when the exact profile and current `generateContent` method established the Gallery operation.
- OpenRouter's live catalog normalizer sets `functionCalling` from the exact model's `supported_parameters` field (`tools` means SUPPORTED; an explicitly present list without `tools` means UNSUPPORTED). However, `functionCallingEvidence()` separately required a Registry field literally named `function_calling_support`. The bundled enrichment commonly stores the relevant evidence under `supported_parameters_and_endpoints` / broader modality metadata instead. Thus a live exact-model `tools` declaration could be discarded and Agent Chat rejected despite a tested function-calling adapter.
- Existing discovery tests used synthetic Registry metadata that explicitly included `function_calling_support` and high-confidence modality fields. They therefore tested the idealized evidence shape rather than the production provider-normalization/Registry shape.

**Source correction committed:**
- `6d299b1ffa65171d9272e5ab5ba3004c4bcaf86d` — `fix: trust exact provider capability evidence in cloud picker`.
- The discovery engine now accepts Gemini capability values only when their source URL exactly matches the maintained exact-model documentation profile for that model ID; non-empty input/output profiles are required for modality evidence, and non-UNKNOWN function-calling profiles are required for tool evidence. Unknown/future IDs remain fail-closed.
- For OpenRouter, normalized capability values are accepted as direct provider evidence only when the source is the exact `/api/v1/models` catalog and its provider-catalog observation timestamp is within the seven-day endpoint freshness window. The normalized modality sets and explicit function-calling state must be present. Stale catalogs still require the existing Registry evidence path.
- Agent Chat continues to require both verified text conversation and a complete, tested provider-specific function-calling adapter. Native Commands remain independent of model function-calling eligibility.

**Regression coverage added:**
- `c4f9442f292812448c09e1b1d345519c8c761753` — `test: cover real provider capability evidence in cloud eligibility`.
- Added a Gemini 3.8 Flash test using its exact maintained official-doc profile and the production-shaped MEDIUM Registry modality group. It asserts eligibility across all five interfaces, including Agent Chat, while an unknown future Gemini ID remains excluded.
- Added an OpenRouter Agent Chat test with an exact current catalog observation, `tools` support, and no synthetic `function_calling_support` Registry field. It also verifies that an eight-day-old provider catalog cannot establish function-calling support.
- No Gradle tests/builds, workflow dispatch, live provider requests, APK installation, or device operations were run after these source/test commits. The new regression tests and all downstream compilation/instrumentation remain pending Brian's next workflow run.

**Video Moment Cloud Model entry point — partial trace:**
- `GalleryNavGraph` supplies `navigateToCloudModels` to the Video Moment custom task and routes the picker task ID through `cloudChatEntryPointForTask`, which correctly maps `VIDEO_MOMENT_FINDER` to `CloudGalleryInterface.VIDEO_MOMENT`.
- The missing on-screen control is therefore not explained by the navigation route or interface mapping. The Video Moment screen's consumption/rendering of the callback remains to be inspected and corrected separately; do not mark the button issue closed.

**Capability-provenance hardening follow-up (source-only, 2026-12-30):**
- Review identified an important false-positive risk in the first correction: Registry projection fills unknown normalized fields from curated Registry values. A fresh OpenRouter catalog timestamp alone must not make a Registry-filled capability look as though it came from the live provider response.
- Added typed `CloudModelCapabilityEvidenceField` provenance to `CloudModel`. The field set is populated by the provider normalizers before Registry projection; Registry projection preserves it but never invents direct-provider provenance.
- Gemini provenance is set only for nonempty exact-ID profile fields. Discovery additionally compares the normalized modalities and function-calling value against the exact maintained Gemini profile, not merely a nonempty field or arbitrary URL.
- OpenRouter provenance is set only when the live response actually supplies nonempty architecture modality arrays or an explicit `supported_parameters` array. Discovery also requires the exact catalog source and a current seven-day provider-catalog observation.
- Added a Registry projection assertion proving Registry-only fallback values do not acquire provider-source provenance. The Gemini/OpenRouter discovery tests now explicitly mark direct provider fields; the unknown Gemini and stale OpenRouter cases remain fail-closed.
- Commits: `8eae08799f9728e2da8c4b6cd5104f5a9f54ff48` (typed provenance field); `fe0596784f359b315364eb0effb4092b037003b5` (provider normalizer provenance); `7ca1db34d6e53d12ecf1df4ce0775eed8745d555` and `afcf4eaaeb2680f83c70a1b0224fb23a69afc722` (strict evidence consumption); `3871a35a9fcf10dddf9480f364c58704eff4c390` and `9523394e20ff26625354b21c787eaa44ff527eea` (regression/projection tests).
- This supersedes the looser first implementation: do not accept a provider timestamp/source unless the corresponding capability field was explicitly populated by the provider normalizer or exact-ID profile. No tests/builds/workflows/provider calls/device actions have been run after these changes.

**Catalog-cache provenance persistence (source-only, 2026-12-30):**
- Bumped the provider catalog cache schema from 3 to 4 and serialized `providerCapabilityEvidenceFields` with each model.
- Schema 4 restores the explicit typed field set. Existing schema 2/3 caches are migrated conservatively from their provider-only snapshot values and exact source URL; they predate Registry projection and therefore retain provider-origin facts. Legacy schema 1 entries that contain Registry projection are not promoted: ambiguous OpenRouter fields are cleared, while Gemini values are rebuilt from the exact maintained profiles before their provenance is restored.
- Added cache round-trip and schema-3 migration coverage. Added negative discovery assertions proving that Registry-projected values without explicit provider provenance cannot unlock Gemini or Agent Chat.
- Commits: `1bf3406d74c330d021b8bb38226bcfe980d9691a` (cache schema/persistence); `7627f8f51c72cc7cf2129f0541a7e0624585510c` (cache migration tests); `949c3938ee6ae3a653a9bd36f97bbb1adcbee8b0` (negative provenance tests).
- Validation remains source-only. The cache schema migration, full JVM suite, adapter-evidence generation, APK builds/signing, emulator instrumentation, and S21 acceptance must be verified by Brian's next workflow/device cycle.

**Video Moment Cloud Models entry-point correction (source-only, 2026-12-30):**
- Confirmed `VideoMomentFinderTask.MainScreen` forwards `CustomTaskData.navigateToCloudModels` into `VideoMomentFinderScreen`.
- The screen previously treated the callback only as a non-null feature flag. Its visible control opened the in-screen `VIDEO_MOMENT_EMBEDDING_PROVIDER` picker and never invoked the host callback that navigates to the standard Video Moment Cloud model picker.
- Added a distinct **Cloud models** button in both the initialization/loading state and the initialized Video Moment top bar. It invokes the host navigation callback and opens the normal Cloud picker with `CloudGalleryInterface.VIDEO_MOMENT`. The existing embedding-provider control remains independent and is now labelled **Embeddings · Gemma** or **Embeddings · <provider model>** to distinguish its purpose.
- Source commit: `ed5916b6c4d0f74cc0e2828459ab62f0fa5417f1` — `fix: expose cloud video moment model picker entry point`.
- No Compose tests, Gradle tasks, workflow dispatch, device operation, or APK build were run. The next user-triggered workflow and S21 visual inspection must verify both buttons and their separate destinations.

**Gemini cache-migration coverage completion (source-only, 2026-12-30):**
- Extended the schema-3 migration test to cover both OpenRouter live catalog fields and the exact Gemini documentation profile. This verifies that an existing provider-only cache from the prior app version retains valid provenance after upgrade, without treating Registry-enriched legacy entries as provider facts.
- Commit: `1a8c12f333c89c08c8489f95f8627d31d44a65c8` — `test: cover Gemini provider provenance cache migration`.


**Video Moment Cloud Models visibility follow-up (source-only, 2026-12-30):**
- Brian's S21 visual inspection of workflow #1087 confirmed the Cloud models button was still absent, so the prior nested-Scaffold-topBar placement did not solve the user-visible issue.
- The host renders custom tasks inside `CustomTaskScreen`, which owns the app bar. The previous button lived only in the nested Video Moment `Scaffold.topBar`; this placement was not a reliable visible surface under the host scaffold. The navigation callback itself is wired by `GalleryNavHost` for `VIDEO_MOMENT_FINDER` and routes to the shared Cloud picker, where the task ID resolves to `CloudGalleryInterface.VIDEO_MOMENT`.
- Moved the initialized-state actions into a top-end overlay within the Video Moment task content, reserving content space beneath them. **Cloud models** invokes the host navigation callback; **Embeddings · Gemma** / **Embeddings · <provider model>** still opens the independent in-screen embedding-provider picker. The loading-state Cloud models action and initialized-state action share the Compose test tag `video_moment_cloud_models_button`.
- Source commits: `cf4f49f39c673e5643751ee3b9a25e85e5ebe471` (move the action into task content) and `7db1ff55e5ac09e959c49a819ec3bae1ba153846` (preserve the separate embedding picker beside it).
- Source review only. No tests, builds, workflow dispatch, APK installation, provider calls, or device operations were run. Brian must run the workflow and visually verify the button and its picker destination.

**Canonical Cloud models entry-point correction for Video Moment (source-only, 2026-12-31):**
- Compared the other chat interfaces' actual entry-point implementation. The shared **Cloud models** button is rendered by `GalleryNavGraph` on the common model-selection screen, as a top-end sibling overlay around either `SectionedModelSelectionScreen` or `ModelManager`. It is not supplied by the chat screen's own app bar.
- The two task-ID allowlists contained `LLM_CHAT`, `LLM_AGENT_CHAT`, `LLM_ASK_IMAGE`, and `LLM_ASK_AUDIO`, but omitted `VIDEO_MOMENT_FINDER`. This is the direct reason Video Moment did not receive the same shared button as the other four interfaces.
- Added `BuiltInTaskId.VIDEO_MOMENT_FINDER` to both allowlists. The standard button now uses the same shared overlay, click handler, and route `cloud_model_picker/VIDEO_MOMENT_FINDER`; the existing task-to-interface mapping resolves it to `CloudGalleryInterface.VIDEO_MOMENT`.
- Removed the duplicate **Cloud models** control from the Video Moment task content. Its **Cloud embeddings** selector remains separate and continues to open the dedicated `VIDEO_MOMENT_EMBEDDING_PROVIDER` picker. This restores the same ownership and presentation pattern as the other chat interfaces rather than relying on a nested Video Moment Scaffold.
- Commits: `1707d3efe0e38611d7ed929b7b2b933d521b597c` (add Video Moment to both shared allowlists); `6aace5c2225a01f2cc60e13f64073cb48e6c73e1` (remove duplicate custom Cloud models control while preserving embeddings); `cc295f60491f60f125aa94b649f9dc7acd2255ac` (clarify ownership comment).
- Source inspection confirmed both allowlists now include Video Moment and the Video Moment screen no longer contains a **Cloud models** label; only the separate embeddings control remains. No Compose/UI tests, Gradle tasks, workflow dispatch, APK build, or device operations were run. A user-triggered workflow and S21 visual check are still required to verify runtime rendering and navigation.
