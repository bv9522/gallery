# Cloud Model Metadata Enrichment — Changelog

## 2026-12-10 — Initial research overlay

- Added a new row-per-model enrichment for 68 `GEMINI_DEVELOPER` and 435 `OPENROUTER` snapshot records (503 total), keeping provider boundaries and exact IDs.
- Preserved every source snapshot record in the CSV `original_snapshot_json` field; neither snapshot nor prior inventory artifact was modified.
- Joined all 435 OpenRouter snapshot IDs exactly to the public current catalog. Captured its current modalities, context limits, price object, supported parameters, endpoints, top-provider output limits, and expiration date where listed. Added official documentation semantics for prices, endpoints, tools, and catalog fields.
- Reviewed official Google model/pricing documentation and attached exact current findings for model pages, price details, routes/deprecations, modality-specific pricing, and future price schedules where identified. Missing exact model evidence remains UNKNOWN/NOT FOUND.
- Carried forward the five audited experience decisions and evidence per model from the existing master inventory; no eligibility value was silently rewritten. New OpenRouter route/tool evidence is flagged where it conflicts with the existing decision.
- Distinguished OpenRouter zero-listed rates from permanent free access; dynamic-router sentinel `-1` from actual pricing; Gemini paid rates from free-tier eligibility; and unknown prices from zero.
- No inference, paid model calls, API-key use, provider/model invocation, snapshot refresh/overwrite, Android/code edit, or Git-state change was performed as part of artifact generation. A read-only public OpenRouter catalog listing and public documentation were used as metadata sources.

## Validation results

- Snapshot membership: 68 Gemini IDs + 435 OpenRouter IDs = 503 unique provider/ID pairs.
- Exact output membership: each snapshot ID appears once in the CSV and once in the corresponding Markdown provider section.
- Exact OpenRouter current-catalog join: 435/435 IDs; no fuzzy match, prefix rewrite, or cross-provider merge.
- Original cached values: full source model objects are JSON-encoded in every CSV row.
- Per-field evidence JSON records source, status, value, confidence, and notes; unresolved cases are itemized in the review file.
- Existing inventory/snapshot files remain outside the generated changes.


## OpenRouter public catalog refresh — 2026-12-25

Added 392 OpenRouter provider-reported-only records, retained 418 exact-ID overlaps, and removed 17 absent IDs. The OpenRouter-only response reported 810 total records. Gemini remains on its prior snapshot because unauthenticated `models.list` returned HTTP 403 `PERMISSION_DENIED`; no Gemini refresh occurred. Existing two-provider review denominators (503 baseline models) were not recomputed from the 810-record OpenRouter response. New records remain low-confidence and unresolved pending independent research.
