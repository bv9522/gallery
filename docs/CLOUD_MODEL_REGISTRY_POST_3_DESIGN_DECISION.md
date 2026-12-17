# Cloud Model Registry — Post 3 Design Decision

**Status:** Approved design decision — 2026-12-16  
**Branch:** `phase-10j-authoritative-ui-and-model-baseline`  
**Supersedes:** The previously discussed standalone Cloud Model Registry UI/dashboard concept.

## Decision

**Do not build a separate Cloud Model Registry screen, dashboard, model list, or registry-specific filter interface. Post 3 as originally conceived is removed.**

The Cloud Model Registry is a canonical data and history layer, not a user-facing destination. Its catalogued model data should feed the existing Cloud Model Picker and its filter UI. Users should browse and filter models in one place.

The existing Picker remains responsible for model discovery, filtering, details, and selection. The Registry remains responsible for preserving canonical provider/model identities, catalog facts, research evidence, provenance, review state, accepted metadata, and historical changes.

## Required integration

1. **Registry-to-picker projection:** Provide a deliberate, testable mapping from canonical Registry records into the model metadata consumed by the existing Cloud Model Picker and its filters. Do not create a second catalog or duplicate filter implementation.
2. **Preserve identity:** Keep provider-scoped exact model IDs. Never merge records from different providers merely because their model IDs or display names look alike.
3. **Preserve evidence semantics:** Carry source/provenance, confidence, and unknown/unresolved states through the projection wherever the picker needs them. Missing evidence must not become a fabricated positive, negative, free-price, or availability claim.
4. **Respect runtime compatibility:** Registry catalog facts do not automatically prove Gallery adapter compatibility or account access. Keep provider listing, API capability, Gallery adapter support, and user/account availability distinct. The picker must continue to apply its actual runtime compatibility and selection rules.
5. **Refresh/change manifest:** After a resolver refresh, compare the resulting canonical state with the prior state and expose a reliable change manifest. It should identify additions, removals/disappearances, changed fields, prior/current values, timestamps, and supporting source references as applicable. No-change refreshes should not produce noisy change reports.
6. **History remains durable:** Preserve append-only, auditable history and the existing storage/deduplication guarantees. A transient UI notification must never be the only place where a change is recorded.

## Optional change notification

A small, dismissible change-summary dialog may be considered after the Registry-to-picker integration is complete, but it is **optional and not a Post 3 requirement**.

If implemented, it should:
- Appear only when a refresh produces meaningful changes.
- Summarize new, changed, and disappeared catalog entries, with access to the relevant field-level details and evidence.
- Be collapsible or expandable, minimizable where the existing Android UI pattern supports it, and dismissible.
- Never block picker use, change model selection automatically, or force the user through a separate Registry screen.
- Avoid repeatedly showing the same already-acknowledged change set.

Do not build this dialog pre-emptively. First make sure the Registry communicates correctly with the existing filter UI and the change manifest is reliable. If those needs are met without a popup, no popup is necessary.

## Explicit non-goals

- No standalone Registry destination, dashboard, overview screen, or browsable duplicate model list.
- No Registry-specific copy of the Picker filters.
- No second model-selection flow.
- No forced popup or notification requirement.
- No changes to the separate Cloud Model Picker and Chat UX refinement roadmap; its filter requirements remain independently governed by `docs/CLOUD_MODEL_PICKER_AND_CHAT_UX_REFINEMENT_ROADMAP.md`.

## Acceptance criteria

- The existing Cloud Model Picker receives its filter-relevant model metadata from a clearly defined Registry-backed projection (or an explicitly documented, safe transitional source while integration is completed).
- The Registry remains the canonical source for its preserved provider facts, evidence, review decisions, and history; the Picker remains the sole model-browsing and selection UI.
- Tests verify exact provider/model identity, metadata projection, unknown/evidence preservation, compatibility separation, and correct filter behavior after Registry updates.
- Resolver refresh tests verify accurate added/changed/disappeared/no-change manifests and ensure historical records remain auditable.
- No separate Registry UI is introduced.
- A change-summary dialog is considered only if it adds meaningful value after the data flow and manifest are proven correct.

## Implementation order

1. Audit the current Registry, resolver, catalog repository, and Picker data paths on this branch.
2. Define and test the Registry-to-picker projection without duplicating filter logic.
3. Connect resolver refresh results and the change manifest to that projection.
4. Verify filter results update correctly after catalog changes, while preserving existing picker behavior and runtime safety.
5. Only then decide whether a lightweight, optional change-summary dialog is worthwhile.