# Cloud Model Registry — Post 3 Integration and Change Notification

**Status:** Implementation and hardening integrated; validation incomplete — 2026-12-17
**Branch:** `phase-10j-authoritative-ui-and-model-baseline`  
**Scope:** Registry-to-picker integration, reliable refresh change manifests, and a lightweight change-summary popup.  
**Supersedes:** The earlier decision that treated the popup as optional. The separate Registry dashboard/UI remains rejected.

## Decision

The Cloud Model Registry must integrate with the existing Cloud Model Picker and its filters. Post 3 includes both this integration and a user-facing refresh-change popup.

**Do not build a separate Cloud Model Registry screen, dashboard, model list, or Registry-specific filter interface.** The Picker remains the sole model-browsing, filtering, details, and selection UI. The Registry remains the canonical data, evidence, provenance, review, and history layer.

The popup is included as part of Post 3, but it must be a small, nonblocking summary of meaningful resolver changes—not a second Registry UI.

## Implementation state (branch baseline verified 2026-12-17)

The Post 3 implementation is integrated on `phase-10j-authoritative-ui-and-model-baseline` at baseline commit `e7780ec4`:

- `GalleryApplication` initializes `CloudModelRegistryRepository` at application startup.
- `CloudModelCatalogRepository` refreshes provider catalogs, projects Registry metadata for the existing Picker DTO, and restores/project cached provider catalogs when Registry inputs are available.
- Registry-backed metadata participates in the existing `CloudModelPickerFilters` pipeline; no separate Registry browser or filter implementation was added.
- `CloudModelCatalogViewModel` carries recent and active durable resolver manifests, with dismiss, acknowledge, and explicit reopen actions.
- `CloudModelPickerScreen` renders the inline refresh-change summary and the existing Picker affordance to reopen an unacknowledged recent summary.
- Resolver completeness, exact provider+model identity, evidence history, and Post 2.5 deduplicated Registry storage remain the authority for catalog changes.

The hardening changes in this revision keep provider-normalized snapshots—not Registry-enriched Picker projections—in the existing per-provider cache entry. Registry projection is recalculated in memory on reload, with field-level precedence unchanged: live provider values win and acceptable exact Registry facts fill only missing/unknown fields. A small cache schema marker distinguishes new raw snapshots from legacy enriched entries; for legacy entries with Registry metadata, ambiguous derived fields are conservatively cleared or reconstructed only from existing exact-ID provider rules, while catalog identity and safe provider facts are retained. This avoids a second persistent catalog copy and prevents old projected values from becoming provider facts. Manifest automatic-presentation eligibility is centralized so dismissed and acknowledged records are not autoactivated; explicit reopening remains available for dismissed, unacknowledged records.

This status describes implementation only. Validation is tracked separately below and is not considered complete until commands actually finish successfully.

## Required architecture and behavior

### 1. Registry-to-picker projection

Create a deliberate, typed, testable mapping from canonical Registry records into the metadata consumed by the existing Picker and filter pipeline.

- Reuse the existing Picker and filter UI. Do not create a duplicate catalog or filter implementation.
- Preserve exact provider-scoped identity: provider + exact model ID. Never merge records across providers because display names or IDs appear similar.
- Preserve provenance, source references, confidence, observation timestamps, and unknown/unresolved states wherever the Picker needs them.
- Missing or uncertain evidence must never become a fabricated positive, negative, free-price, capability, or availability claim.
- Keep provider listing, API capability, Gallery adapter/runtime support, and user/account access as separate facts. A Registry catalog record does not itself prove that a model can be invoked by the current Gallery adapter or accessed by the user's account.
- Do not let curated/researched Registry facts silently overwrite fresher provider snapshot facts without a documented field-level authority rule. Define precedence per field and retain source/provenance.
- Avoid copying the entire Registry into a second persistent catalog if a derived in-memory projection or existing snapshot enrichment is sufficient. Preserve existing storage/deduplication goals.
- Keep the migration safe for cached catalogs and existing users. Define behavior when Registry data is absent, stale, partially populated, or still initializing.

### 2. Resolver change manifest

Produce a durable, auditable manifest for each successfully completed resolver refresh, comparing the new canonical state with the prior accepted state.

It must represent:
- Newly observed models.
- Disappeared models, without deleting their historical Registry records.
- Reappeared models where applicable.
- Field-level metadata changes, including previous and current values.
- Provider/model identity, refresh/run identity, timestamps, and source/evidence references.
- Unknown, unresolved, or conflicting values without inventing a resolution.

Reliability requirements:
- Only infer disappearance after a successful, complete provider catalog retrieval and complete pagination. A failed, partial, duplicate-page, truncated, or otherwise incomplete response must never mark unseen models as disappeared.
- A failed or incomplete refresh must not replace the last known-good Picker catalog or create false disappearance/change events.
- No-change refreshes should produce no noisy user notification. Operational refresh history may still record the run.
- Make manifest creation idempotent and durable. Retrying/resuming a run must not duplicate change events.
- Preserve existing raw snapshot compression, observation deduplication, exact provider/model identity, historical reuse, and bounded-growth behavior from Post 2.5.

### 3. Existing Picker/filter integration

- The existing Picker must consume Registry-backed projected metadata through its current catalog/ViewModel path.
- Existing filters must operate on the projected model metadata without being rewritten as a parallel Registry filter system.
- A successful resolver refresh must update the existing Picker state/cache coherently.
- The Picker must continue to show the complete provider catalog when no filters are selected, subject to the existing runtime/UI behavior.
- Keep current filter semantics and the separate Cloud Model Picker/Chat UX roadmap unchanged. Post 3 must not quietly re-scope or implement unfinished Picker roadmap chunks.
- Preserve search, sort, active-filter chips, Clear All, model Details, navigation state, and selection behavior.
- Never automatically change the user's selected model because Registry metadata changed.

### 4. Change-summary popup (required)

Implement a lightweight popup/dialog or equivalent Material 3 transient UI, surfaced from the existing Cloud Model Picker experience after a successful refresh that has meaningful manifest changes.

The popup must:
- Summarize counts/categories for newly added, changed, disappeared, and reappeared models.
- Provide an expandable/collapsible detail area with model identity and useful field-level before/after changes.
- Make evidence/source information accessible where available, without overwhelming the compact summary.
- Be dismissible and nonblocking; the user must be able to continue browsing/filtering/selecting without interacting with it.
- Support minimization/collapse if this fits the established Android UI patterns. Do not introduce a floating-window/overlay system solely to satisfy “minimize”; a compact collapsed state is acceptable.
- Avoid repeatedly showing the same already-acknowledged manifest. Persist acknowledgement by stable manifest/change-set identity, not by a fragile list position or transient ViewModel flag.
- Allow the user to reopen an unacknowledged/recent change summary from a sensible existing Picker affordance if dismissal would otherwise make it inaccessible.
- Show nothing for no-change refreshes, failed refreshes, incomplete refreshes, or manifests containing no user-meaningful catalog changes.
- Never block refresh, picker use, or navigation; never trigger provider requests or change model selection.
- Respect lifecycle/configuration changes and avoid duplicate dialogs when recomposition or navigation occurs.
- Keep the Registry's durable history independent of popup dismissal/acknowledgement.

The popup is a summary surface, not a dashboard. No standalone Registry destination or duplicate model list is permitted.

## Implementation and validation record

### Hardening behavior

- **Cache provenance:** Reuse the existing compact catalog cache slot for the raw normalized provider snapshot and `changeManifestId`; do not persist a second catalog or derived Registry projection. A compact schema marker separates raw snapshots from legacy enriched cache entries. Legacy entries with Registry metadata have ambiguous projected fields discarded, with only established exact-ID provider rules reconstructed, preserving model listing and other safe provider facts. New cache reloads recalculate projection from canonical Registry inputs; missing/stale/initializing Registry data falls back safely.
- **Manifest lifecycle:** A manifest is eligible for automatic refresh/reconciliation presentation only if meaningful, unacknowledged, and not dismissed. Explicit Picker reopening can still select a dismissed, unacknowledged recent manifest. Acknowledgement remains distinct from dismissal, and neither operation removes historical records.
- **Completeness/fallback:** The Registry resolver remains evidence-only; only successful complete retrieval can establish disappearance. Failed or incomplete refreshes do not replace the last-known-good provider catalog or create a false disappearance summary.

### Validation status

Implementation completion and validation completion are separate. Validation is **incomplete**: Gradle checks were attempted, but the local shell has neither `JAVA_HOME` nor a `java` executable. Every attempted Gradle command exited before task configuration/execution with `ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.` Therefore no test, compilation, or APK-assembly success is claimed, and validation remains open. `git diff --check` passed. Instrumentation execution must be reported separately from AndroidTest compilation.

Exact attempted Android commands (run from `Android/src`):

- `./gradlew :app:testShizukuDebugUnitTest --tests 'com.google.ai.edge.gallery.data.cloud.CloudModelCatalogCacheProjectionTest' --tests 'com.google.ai.edge.gallery.data.cloud.CloudPickerManifestLifecycleTest'` — not run; stopped for missing Java. The cache test was subsequently moved to AndroidTest because its serializer uses Android `JSONObject`.
- `./gradlew :app:testShizukuDebugUnitTest --tests 'com.google.ai.edge.gallery.data.cloud.CloudPickerManifestLifecycleTest' --tests 'com.google.ai.edge.gallery.data.cloud.CloudRegistryPickerProjectionTest'` — not run; stopped for missing Java.
- `./gradlew :app:testShizukuDebugUnitTest :app:compileShizukuDebugAndroidTestKotlin :app:assembleShizukuDebug :app:assembleShizukuDebugAndroidTest` — not run; stopped for missing Java. This covers the requested full Shizuku debug unit suite, AndroidTest Kotlin compilation, debug APK assembly, and AndroidTest APK assembly, but none completed.

Added focused coverage in this hardening change:

- Unit test `CloudPickerManifestLifecycleTest`: new-manifest eligibility, dismissal and acknowledgement suppression across refresh/reconciliation/recreation selection, subsequent-manifest eligibility, explicit reopening, and refresh-scoped reconciliation.
- AndroidTest `CloudModelCatalogCacheProjectionInstrumentedTest`: raw cache round-trip, Registry correction after cache reload, provider-field precedence, legacy-cache ambiguity handling, and safe fallback for missing/stale Registry data.
- Extended resolver instrumentation test `CloudCatalogResolverInstrumentedTest`: dismissal and acknowledgement timestamps remain durable across repository recreation without removing manifest history.

Existing resolver instrumentation coverage includes no-change refreshes and incomplete provider catalogs; existing Picker instrumentation coverage exercises change-summary UI behavior. No instrumentation execution result is implied unless run on a device/emulator.

## Implementation order

1. Audit Registry repository APIs, resolver completion semantics, catalog repository, Hilt bindings, Picker ViewModel/screen/filter model, current persistence/state patterns, and existing tests.
2. Define field authority/provenance and a typed Registry-to-picker projection. Document unresolved conflicts rather than guessing.
3. Connect the projection to the existing catalog/ViewModel/Picker flow with safe fallback behavior for missing or stale Registry data.
4. Implement durable, idempotent change manifests with strict completeness gates for disappearance detection.
5. Connect successful manifest changes to the Picker state and implement the required compact, expandable, dismissible popup with durable acknowledgement.
6. Add focused unit/integration/UI tests for projection, filter behavior, refresh outcomes, manifest correctness, popup lifecycle/acknowledgement, and regressions.
7. Run the defined build/test gates and report exact evidence before declaring Post 3 complete.

## Acceptance criteria

### Data and Picker
- The existing Picker's filter-relevant metadata is Registry-backed through one documented projection.
- Exact provider/model identity and source provenance are preserved.
- Unknown/unresolved evidence remains unknown; no fabricated pricing/capability/availability values.
- Catalog listing, provider API capability, Gallery adapter support, and account access remain distinct.
- Registry changes update the existing Picker/filter results correctly without duplicate filter logic or automatic selection changes.
- Cached/legacy/missing/initializing Registry states fail safely and do not blank the Picker.

### Manifest
- Tests cover add, field change, disappearance, reappearance, no change, failed refresh, incomplete pagination, duplicate pagination, retry/resume, and idempotence.
- Incomplete/failed retrieval never marks unseen models as disappeared or replaces last known-good state.
- Previous/current values and evidence references are inspectable.
- Existing Post 2.5 storage deduplication and bounded-growth behavior are not regressed.

### Popup
- A meaningful successful change produces one summary notification.
- No-change, failed, and incomplete refreshes produce no popup.
- The summary expands/collapses, can be dismissed, does not block Picker interactions, and is not repeatedly shown after acknowledgement.
- A dismissed summary remains accessible through an appropriate Picker affordance when still unacknowledged/recent.
- Configuration changes/recomposition/navigation do not duplicate or lose acknowledgement state.
- Dismissing/acknowledging the popup never deletes Registry history.

### Scope and quality
- No standalone Registry dashboard/screen/model list/filter interface.
- No changes to provider execution, credential behavior, local Gemma, Native Commands authorization/dispatch, or unrelated Picker roadmap requirements.
- Focused tests, full relevant unit tests, Android build/AndroidTest APK compilation, and `git diff --check` results are reported distinctly. Validation is complete only for checks that actually finish; compilation is not instrumentation execution.
- Do not claim instrumentation ran merely because its APK compiled.
- Do not install on or perform device acceptance on the S21 without Brian's separate explicit approval and the normal package/version/signature checks.

## Explicit non-goals

- Separate Registry dashboard, browseable Registry model list, or duplicate filter UI.
- New provider/runtime execution adapters or account-entitlement inference.
- Automatic model switching or automatic paid inference/fallback.
- Broad Picker redesign or implementation of unrelated Picker roadmap chunks.
- Live provider calls, credential setup, paid API usage, or S21/device operations without separate approval.

## Related roadmap

The independent Picker/filter/Chat UX work remains governed by `docs/CLOUD_MODEL_PICKER_AND_CHAT_UX_REFINEMENT_ROADMAP.md`. Post 3 integrates Registry data into the existing Picker; it does not replace or silently mark that roadmap complete.

---

**Approval record:** Brian approved Registry-to-Picker integration and the refresh-change popup as part of Post 3 on 2026-12-16. The separate Registry dashboard/UI remains explicitly rejected.
