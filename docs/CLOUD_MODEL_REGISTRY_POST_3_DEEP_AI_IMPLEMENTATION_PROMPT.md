# Deep AI Implementation Assignment — Cloud Model Registry Post 3

**Repository:** `bv9522/gallery`  
**Required branch:** `phase-10j-authoritative-ui-and-model-baseline`  
**Roadmap/specification:** `docs/CLOUD_MODEL_REGISTRY_POST_3_DESIGN_DECISION.md`  
**Assignment date:** 2026-12-16

## Mission

Complete Cloud Model Registry Post 3 by integrating the canonical Registry with the existing Cloud Model Picker/filter pipeline and implementing the required, lightweight refresh-change popup.

This is an implementation assignment, not a request for another proposal. Inspect the current branch, make the changes, add tests, run the available validation, fix failures caused by your changes, and commit the finished work. Do not stop after writing an architecture plan.

The approved architecture is:
- Registry = canonical catalog facts, evidence, provenance, review decisions, and durable history.
- Existing Cloud Model Picker = the one and only model browsing/filtering/details/selection UI.
- Change manifest = durable record of meaningful resolver changes.
- Popup = compact, dismissible, expandable summary of a successful refresh's meaningful changes.

Do **not** build a standalone Registry screen, dashboard, model list, or duplicate filter UI.

## Verified starting point — do not assume integration already exists

The 2026-12-16 source audit established:
- `GalleryApplication` initializes `CloudModelRegistryRepository` at startup.
- `CloudModelCatalogRepository` independently refreshes provider catalogs and persists `CloudCatalogSnapshot` objects.
- `CloudModelCatalogViewModel` currently loads/refreshes catalog snapshots and exposes them to the Picker.
- `CloudModelPickerScreen` renders those snapshot models.
- `CloudModelPickerFilters` derives/applies filters over the Picker's supplied `CloudModel` list.
- There is no current Registry-backed projection into that path and no Registry change-summary UI.

Reconfirm the actual current code before editing; this baseline is not permission to skip inspection.

## Phase 0 — Audit before changing code

Inspect and document:
1. Full Registry repository API, Proto schema, serializers, migration behavior, identity keys, observation/version records, and history/event semantics.
2. Resolver entry points, refresh/run lifecycle, pagination/completeness signals, failure/resume behavior, and how Post 2.5 deduplication is enforced.
3. Catalog repository, provider snapshot models, catalog source adapters, cache fallback, and model normalization.
4. Hilt bindings/injection patterns and application initialization.
5. Picker ViewModel, screen, filter predicates, `CloudModel` metadata, model Details, navigation state, and refresh lifecycle.
6. Existing persistence patterns suitable for manifest acknowledgement.
7. Current tests and build/test commands.

Do not repeat the old Picker baseline audit or modify unrelated Picker roadmap chunks. Do not overwrite unrelated local changes. Record the starting commit and working-tree state.

## Phase 1 — Define a safe Registry-to-Picker projection

Implement a typed, deterministic, testable projection from Registry records into the existing Picker model/catalog pipeline.

Requirements:
- Identity is the exact pair of provider + exact model ID. Never join by display name, substring, approximate match, or model ID alone across providers.
- Define and document field-level authority/precedence between live provider snapshot values and Registry researched/canonical values. Do not blindly overwrite a fresher provider value with stale research, or discard curated evidence in favor of an unqualified value.
- Preserve provenance/source references, confidence, observation timestamps, and unknown/unresolved states as needed by filter/details logic.
- Missing evidence must not become a false `false`, `true`, Free, Paid, supported, unsupported, or available assertion.
- Keep these distinct:
  1. Provider catalog listing/presence.
  2. Provider API capability.
  3. Gallery adapter/runtime support.
  4. User/account/project access or entitlement.
- Registry catalog presence does not prove the model can be invoked by Gallery or accessed by this account.
- Do not create a second filter implementation or a second persistent copy of the complete catalog without a demonstrated need. Prefer a derived projection or enriching the existing Picker catalog data.
- Keep the Picker useful during Registry initialization, absent/migrating data, or stale Registry data. Define safe fallback behavior; never blank a valid last-known-good catalog.
- Preserve current no-filter complete-catalog behavior, search, sort, active chips, Clear All, details, navigation state, and selection semantics.
- Registry metadata updates must never switch the selected model automatically.

Add tests for exact provider scoping, exact ID matching, field precedence, source/provenance retention, unknown preservation, stale/missing Registry fallback, and separation of listing/API capability/adapter support/account access.

## Phase 2 — Durable refresh change manifest

Implement a durable manifest generated from the resolver's successfully accepted canonical state compared with its prior accepted state.

Manifest must represent:
- Added/newly observed models.
- Disappeared models (retain Registry history; do not delete).
- Reappeared models where applicable.
- Field-level changes with prior and current values.
- Exact provider/model identity.
- Stable refresh/run and manifest/change-set identity.
- Timestamps and source/evidence references.
- Unknown, unresolved, and conflicting observations without invented resolutions.

Critical correctness rules:
- **Disappearance is valid only after a successful, complete catalog retrieval and complete pagination.** A failed, partial, duplicate-page, truncated, interrupted, or otherwise incomplete fetch must not mark unseen records as disappeared.
- Failed/incomplete refreshes must not replace last-known-good Picker state or produce false change manifests/notifications.
- A successful no-change refresh produces no user-facing change event/notification. Operational run history may still be retained.
- Manifest creation must be idempotent across retries, resumed jobs, and duplicate callbacks. Never create duplicate events for the same accepted change.
- Preserve Post 2.5 compressed raw snapshots, observation deduplication, exact identity/version semantics, reuse of historical observation versions, and bounded storage growth.
- Do not add unbounded copies of full provider payloads or normalized observations just to support the popup. Reuse existing canonical evidence/history where possible.

Add focused tests for add/change/disappear/reappear/no-change, incomplete pagination, duplicate page, failed fetch, retry/resume/idempotence, and last-known-good preservation.

## Phase 3 — Connect Registry-backed data to existing Picker

Wire the projection into the existing catalog repository/ViewModel path. Ensure:
- Picker models and filter-relevant metadata update coherently after a successful refresh.
- Existing filter logic consumes projected metadata; do not clone or rewrite it as a Registry-specific filter.
- A failed/incomplete refresh preserves the previous valid Picker snapshot.
- The full catalog remains visible when no filters are selected.
- Existing picker behavior and user-selected model are preserved.
- Do not silently implement unrelated items from `CLOUD_MODEL_PICKER_AND_CHAT_UX_REFINEMENT_ROADMAP.md`.

Add tests that verify a Registry update changes the relevant existing Picker/filter result, while unknown values and compatibility boundaries remain correct.

## Phase 4 — Implement the required change-summary popup

This popup is part of Post 3 and is required; it is no longer optional.

Use the established Compose/Material 3 patterns and surface it from the existing Cloud Model Picker after a successful refresh with a meaningful manifest.

Behavior:
- Compact summary with counts/categories for added, changed, disappeared, and reappeared models.
- Expand/collapse detail content showing model identity and field-level before/after values.
- Evidence/source references accessible where available.
- Dismissible and nonblocking; picker interaction must continue without acknowledging the popup.
- A compact collapsed/minimized state is acceptable. Do not invent a floating overlay/window manager solely to implement minimization.
- Persist acknowledgement against a stable manifest/change-set identity. Do not use transient Compose state or list position as the only acknowledgement mechanism.
- Do not repeatedly show the same acknowledged manifest after recomposition, navigation, app restart, or refresh retry.
- Provide a sensible existing-Picker affordance to reopen a recent dismissed/unacknowledged summary when practical.
- No popup for no-change, failed, incomplete, or non-user-meaningful refreshes.
- Handle lifecycle/configuration changes without duplicate presentation.
- Never block catalog refresh, model browsing, filter use, selection, or navigation.
- Popup dismissal/acknowledgement must not delete, mutate, or truncate durable Registry history.
- Do not add a separate Registry screen/dashboard/model list.

Test dialog summary counts, expanded details, dismissal, acknowledgement persistence, reopen behavior, no-change suppression, failed/incomplete suppression, recomposition/navigation duplication, and preservation of Registry history.

## Phase 5 — Regression and validation

Run the most focused tests first, then the broadest practical gates. At minimum:
1. Registry repository/projection unit tests.
2. Resolver and manifest unit tests.
3. Catalog repository/ViewModel integration tests.
4. Picker filter regression tests for the Registry-backed projection.
5. Popup Compose/UI tests, including acknowledgement and lifecycle behavior.
6. Existing Registry migration/preservation tests.
7. Full `:app:testShizukuDebugUnitTest`.
8. `:app:assembleShizukuDebug`.
9. `:app:assembleShizukuDebugAndroidTest`.
10. `git diff --check`.
11. Review final diff for scope, storage growth, lifecycle correctness, and preservation of local Gemma/Cloud runtime boundaries.

Use the repository's actual Gradle wrapper and correct module/task paths. If a task is unavailable, report the exact command and reason; do not imply it passed.

Clearly distinguish:
- Unit tests executed.
- Instrumentation tests executed on a device/emulator.
- AndroidTest APK compiled only.
- Debug APK assembled.
- Any checks not run.

Do not install, launch, or perform acceptance testing on Brian's Galaxy S21. Do not use ADB/device operations. No device acceptance is authorized by this assignment.

## Hard scope and safety boundaries

- No standalone Registry UI/dashboard/model list/filter.
- No unrelated Picker roadmap chunk implementation.
- No local Gemma behavior changes.
- No provider execution adapter/runtime rewrite.
- No Native Commands execution/authorization changes.
- No weakening of Shizuku, Termux, approval, allowlist, or side-effect protections.
- No credentials, live provider API requests, paid inference, paid fallback, or billing changes.
- No S21/device operations.
- No broad refactor. Keep changes targeted and explain any unavoidable schema migration.
- Do not delete historical Registry records or weaken Post 2.5 deduplication to simplify implementation.

## Completion report required

When finished, provide:
1. Starting and final branch/commit SHAs.
2. Files changed and concise explanation of each.
3. Projection design and field-precedence table.
4. Manifest schema/identity/idempotence design.
5. Exact completeness gate used for disappearance detection.
6. Popup lifecycle and durable acknowledgement design.
7. Tests run, exact commands, pass/fail counts, and what was not run.
8. Build outputs and APK paths/sizes if built (do not install).
9. Storage impact and evidence that unchanged refreshes do not cause unbounded growth.
10. Known limitations and any remaining blockers.

Do not declare Post 3 complete if any acceptance criterion is unmet. Commit the completed implementation on the required branch, but do not force-push or rewrite history.

## Start now

Inspect the current branch and implement Post 3 in the sequence above. The approved specification in `docs/CLOUD_MODEL_REGISTRY_POST_3_DESIGN_DECISION.md` is authoritative if this prompt and implementation details appear to differ. If a genuine contradiction or destructive ambiguity exists, stop only that specific decision, report the exact conflict, and continue with independent safe work.
