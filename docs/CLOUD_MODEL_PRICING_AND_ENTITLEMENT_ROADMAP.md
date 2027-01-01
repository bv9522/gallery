# Cloud Model Pricing and Account Entitlement Roadmap

**Status:** Owner-approved; Slice P1 implementation in progress.
**Repository:** `bv9522/gallery`
**Implementation branch:** `feature/cloud-pricing-entitlement-p1`
**Related roadmap:** `docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md`

## Owner-approved product policy

Gallery's Cloud model picker has exactly two Pricing filter values: **Free** and **Paid**. There is no **All** option.

- **Free** includes models with genuinely free inference and models for which the provider documents a free tier, even when that same model also has a paid tier.
- **Paid** includes paid-only models and models for which Gallery has verified that the user's connected provider account/project can access the paid tier.
- For a model with both free and paid tiers, select/use the Free tier by default. Switch the model's effective tier to Paid only after account-level paid-tier access has been positively verified.
- If paid access cannot be verified, is stale, ambiguous, or unavailable, retain the Free tier when one exists; otherwise do not misrepresent the model as free.
- Paid-tier availability is not the same as permission to spend. Preserve an explicit paid-usage consent / spending safeguard before any request can incur charges. Never silently fall back from a free route to a paid route.
- Keep provider catalog pricing facts, documented free-tier availability, account/project entitlement, current runtime availability, and user paid-usage consent as separate pieces of evidence. A provider's published free tier does not prove that this particular account is eligible.

## Implementation slices

### Slice P1 — Canonical pricing and free-tier evidence model

- Replace the current overloaded pricing projection with independent, evidence-backed dimensions:
  - Published pricing classification: `FREE`, `PAID`, or `UNKNOWN`.
  - Documented free-tier availability: `AVAILABLE`, `NOT_AVAILABLE`, or `UNKNOWN`.
  - Preserve actual input/output/modality rates, units, pricing mode, currency, qualifications, effective date range, source URL, evidence timestamp, confidence, and freshness.
- A positive paid rate must not erase the separate fact that a free tier is documented.
- Do not infer a free tier from a zero/missing rate, a catalog listing, or an account entitlement.
- Preserve unknown, unreported, stale, and ambiguous as distinct from free/zero-cost.
- Keep the existing 30-day pricing-evidence freshness policy unless a source-specific policy is justified; stale pricing becomes UNKNOWN, never FREE.
- Add serialization/migration and regression tests proving paid-rate plus free-tier evidence survives normalization and Registry projection.

### Slice P2 — Provider account entitlement and runtime verification

- Introduce a provider-neutral account-entitlement result with provider/account/project identity, verified tier, evidence source, check timestamp, freshness, and explicit unknown/error states.
- Gemini: investigate and implement authoritative verification of whether the configured API key's Google Cloud project is enabled for paid Gemini API billing/access. Do not equate a consumer Gemini / Google AI subscription with Gemini Developer API paid access. Do not infer paid entitlement merely from successful authentication.
- OpenRouter: use its authenticated account/key metadata to determine account-level free-model limits and paid-use readiness where the API actually exposes those facts. Keep credit balance, purchased-credit/free-model quota tier, key/workspace budget limits, and paid-model availability distinct.
- Re-check entitlement when credentials/account configuration changes and refresh it at a bounded cadence. A failed or stale check must not upgrade a model to Paid.
- Do not make inference calls or incur charges as an entitlement probe.
- Tests must cover free-only, paid-enabled, unauthenticated, stale, unknown, insufficient-credit/budget, and provider-verification failure states.

### Slice P3 — Effective model tier selection and safe routing

- Resolve each model's effective tier from documented provider tiers plus the current verified account entitlement.
- For dual-tier models, choose Free by default; choose Paid only when the account's paid tier is verified and the user has explicitly enabled paid usage.
- For paid-only models, expose them under Paid only when paid access is configured/verified; never label them Free.
- Ensure endpoint/model IDs and provider routing explicitly select the intended tier. Do not silently fall back from a free variant/endpoint to a paid endpoint.
- Treat add-ons, paid fallbacks, and provider routing alternatives as separately billable paths; a nominally free model identifier is not sufficient proof that the complete request is zero-cost.
- Surface a clear pre-dispatch cost/tier warning when the request could incur charges. Preserve user budget/usage controls.
- Add route-level tests proving free requests cannot silently reach paid endpoints.

### Slice P4 — Picker Pricing filter and model presentation

- Change the Pricing filter to exactly **Free** and **Paid**; remove **All**.
- Free includes documented free-tier models and genuinely free models, including dual-tier models while paid entitlement is absent or paid usage is not enabled.
- Paid includes paid-only models and dual-tier models when paid entitlement is verified and paid usage is enabled.
- Do not confuse provider account verification with user consent to spend.
- Keep the established filter order: Availability → Pricing → Capabilities. Do not add a Series filter or alter unrelated picker behavior.
- Add UI/state tests for both providers, dual-tier models, paid-only models, unknown evidence, and account-entitlement transitions.

### Slice P5 — OpenRouter free-tier support and quota awareness

- Treat OpenRouter free model variants (typically model IDs ending in `:free`) as genuine $0 inference options when all reachable endpoints and request add-ons are free.
- Support OpenRouter's `openrouter/free` dynamic Free Models Router as a distinct provider route where its request/response shape and Gallery adapter capability permit it; do not confuse it with a normal static model ID.
- Preserve the distinction between a `:free` variant and other catalog entries that happen to show $0 pricing: OpenRouter documents that some $0 entries can still require a funded account.
- Read authenticated key/account quota metadata when available, including `free_model_daily_requests` and its remaining/limit values. Display or otherwise respect the account's current free-model quota; do not hardcode a universal quota as an account fact.
- Current OpenRouter documentation describes `:free` variants as limited to 20 requests/minute and 50/day for accounts below the purchased-credit threshold, with the daily ceiling rising to 1,000 after at least $10 in all-time purchased credits (the higher ceiling may activate at $9 to absorb fees). Failed attempts count toward the daily cap. Verify these values against current official documentation during implementation.
- Other $0 model entries may have different requirements and provider-level limits. Respect per-model/provider limits and do not assume every $0 entry consumes the `:free` daily counter.
- Paid fallback models and paid add-ons (including web search, moderation/alignment, Fusion/Armor, or paid PDF parsing) can incur charges even when the initial model route is free. Free-only mode must prohibit these paths unless the user explicitly authorizes paid usage.
- Add tests for static `:free` models, `openrouter/free`, other $0 models, quota exhaustion, add-ons, and paid fallbacks.

### Slice P6 — Documentation, migration, and acceptance audit

- Update Registry schema/API documentation and the main feature roadmap with the final implementation status and decisions.
- Reconcile existing Gemini/OpenRouter pricing evidence without deleting historical source snapshots or evidence.
- Audit every Cloud interface and shared Picker to ensure the pricing policy is consistent and provider-neutral.
- Verify no local Gemma model/download/runtime behavior is changed.
- Provide a final report listing changed files, migrations, entitlement evidence sources, tests, and any provider limitations. Implementation remains subject to the user's normal review and workflow validation.

## Initial Cloud LLM requirements and issues to retain

The initial owner-reported Cloud LLM requirements are retained here so they are not lost during the pricing work:

1. Integrate the complete Gemini Developer API catalog and OpenRouter catalog, keeping both provider catalogs distinct and current.
2. Keep model selection user-controlled; preserve the existing local Gemma runtime/backend while adding interchangeable Cloud LLMs.
3. Only treat Gemini models with an applicable free-plan API tier as Free; preserve documented free-tier eligibility rather than assuming all listed Gemini models are free.
4. Support OpenRouter as the required route for models/providers not directly available through Gemini, including OpenAI models.
5. Mirror the established local Gemma model-selection presentation and interaction patterns for Gemini/OpenRouter Cloud models, while retaining the shared Cloud picker architecture.
6. Integrate Cloud LLM model selection and access into the Gallery GUI/chat interfaces without changing unrelated local-model behavior.
7. Investigate the scope of OpenRouter's free-model daily quota: whether it is shared across free models, how per-minute limits apply, and how account purchases affect the allowance. This is now covered by Slice P5 and must be verified from authenticated account metadata and current official documentation.
8. Preserve quota, pricing, and spending safeguards; do not enable paid/unknown usage implicitly.
9. Keep the original research and evidence auditable, and do not conflate provider catalog presence, Gallery adapter support, account entitlement, or runtime availability.

## OpenRouter free-tier research checkpoint (2026-12-31)

Official OpenRouter documentation confirms that free usage exists; the assumption that OpenRouter has no free tier is incorrect.

- Free variants commonly use the `:free` model ID suffix. They can be used without purchasing credits when all reachable endpoints and request features are free.
- The Free Models Router is `openrouter/free`; it automatically selects a free model. It must be treated as a routing feature, not as a normal fixed model.
- The documented free-variant limit is 20 requests/minute and 50 requests/day below the purchased-credit threshold. The higher daily limit is 1,000 after at least $10 in all-time purchased credits (the threshold may activate at $9 after fee rounding).
- The authenticated `GET /api/v1/key` response exposes `free_model_daily_requests` with the daily remaining count and ceiling. The rate-limit tier is based on all-time credits purchased, not simply current credit balance or whether a key is labelled free-tier.
- Some other $0-priced catalog entries can still require a funded account and may have different provider/model-specific limits.
- A `:free` route can still incur charges if paid fallback models or paid add-ons are configured. Free-only routing must disable those unless paid use is explicitly authorized.

Official references:
- https://openrouter.ai/collections/free-models/
- https://openrouter.ai/docs/faq
- https://openrouter.ai/docs/api_reference/limits
- https://openrouter.ai/docs/guides/routing/model-variants/free

**No source implementation, test execution, workflow dispatch, provider request, or device operation is included in this planning commit.**


## Owner visual-inspection findings — 2026-12-31

These are the six findings from Brian's initial visual inspection. Preserve the distinction between a successful check and defects; do not rewrite these as generalized observations.

1. **Video Moment Cloud Model button:** visible. This was a successful visual check, not a defect.
2. **Gemini pricing presentation:** every Gemini model appeared as Paid or Unknown; none appeared as Free. Investigate the underlying pricing/free-tier evidence and projection rather than relabeling all Gemini models Free.
3. **Cloud image attachment operation selection:** in AI Chat and Audio Scribe, selecting an image with a Cloud model displayed “Select supported operation” but offered no selectable operation. This blocked message submission and must be corrected so only real supported operations are offered and a valid operation can be selected.
4. **Picker catalog-state restoration:** after selecting an automatically selected Gemini model, exiting the Picker returned to the Gemini catalog rather than preserving the catalog the user had been browsing. Preserve the originating/current catalog and Picker state across selection/exit.
5. **OpenRouter Video Moment catalog:** no OpenRouter models appeared in Video Moment. Audit broad media-domain eligibility, Registry operation evidence, adapter support, and the interface's model exposure; do not hide this as a Picker-only issue.
6. **Audio Scribe Local/Cloud parity:** the Cloud and Local Gemma Audio Scribe interfaces looked different. Compare the actual screens and align the shared interaction/UI while preserving provider-specific capabilities and transport.

These findings are tracked separately from P1–P6 pricing implementation. They must be included in the final cross-interface acceptance audit, with the Video Moment button recorded as already visually present at the time of inspection.

## P1 implementation checkpoint — 2027-01-01

- Started on feature/cloud-pricing-entitlement-p1, based on deepai-code/final-cloud-network-capability-audit at 04740ae7526d0395e8d488e0daefebae8d546ad2.
- Initial source audit confirmed the Registry seed already preserves raw pricing_json, including free_tier, and field-level pricing evidence/freshness. The loss occurs in the normalized Picker projection: positive published rates produce PricingClass.PAID, while the separate free-tier fact is only appended to a human-readable note.
- P1 will retain PricingClass as the published-rate classification and add an independent structured free-tier evidence dimension. Registry projection must preserve both dimensions even when live catalog pricing takes precedence for numeric rates.
- No provider requests, credential changes, paid inference, workflow dispatch, APK build, or device operation are authorized by this slice.


### P1 progress ledger — 2027-01-01

**Status: IN PROGRESS — first implementation increment committed; validation pending.**

Completed in the initial P1 increment:

- Added a structured CloudFreeTierAvailability dimension (AVAILABLE, NOT_AVAILABLE, UNKNOWN) and CloudFreeTierEvidence provenance object to the normalized CloudModelPricing contract. This remains independent from PricingClass and does not imply account entitlement.
- Extended normalized pricing metadata to retain pricing mode, currency, auxiliary/non-token rate dimensions, source-declared effective dates, evidence confidence, funded-account qualification, and separate free-tier source/timestamp/qualification.
- Changed Gemini Registry projection to preserve high-confidence, current free-tier evidence independently of live numeric pricing. Live provider rates remain authoritative; a live Paid classification no longer erases a documented free tier from exact-model Registry evidence.
- Kept the existing 30-day pricing evidence freshness gate. Stale Registry pricing/free-tier evidence is not projected.
- Made classification conservative: explicit classification is honored; positive published rates can establish Paid; zero or missing rates alone do not establish Free. Auxiliary rates only establish Paid when a positive numeric rate is present.
- Added focused projection tests for paid rates plus a documented free tier, live-price precedence with Registry free-tier preservation, free-tier-only evidence, zero rates, auxiliary zero rates, retention of pricing details, and stale evidence.

**Current implementation files:**

- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudModel.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudRegistryPickerProjection.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudModelCatalogRepository.kt
- Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/OpenRouterPricingClassificationTest.kt
- Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/CloudRegistryPickerProjectionTest.kt
- Android/src/app/src/androidTest/java/com/google/ai/edge/gallery/data/cloud/CloudModelRegistryMigrationInstrumentedTest.kt
- Android/src/app/src/androidTest/java/com/google/ai/edge/gallery/data/cloud/CloudModelCatalogCacheProjectionInstrumentedTest.kt

**Persistence/migration decision:** The existing Registry already persists the exact source pricing_json, field-level pricing evidence, source references, and observation timestamps. This first increment derives the new structured DTO fields from that retained evidence, so it does not add redundant Proto fields or require a destructive seed rewrite. An explicit Registry migration is not currently justified; integration coverage must still verify that the existing seed/DataStore path retains and projects the independent fields.

**Validation status:** Tests were added/updated but have NOT been executed. No local Gradle build, GitHub Actions workflow, live provider request, credential change, paid inference, APK build, or S21 operation has been performed. Do not mark P1 complete until the focused JVM tests, Registry migration/seed integration coverage, full relevant unit suite, and code review pass.

**Next P1 work:** inspect the complete pricing source schema/seed evidence for Gemini and OpenRouter; verify all source-specific rate dimensions and free-tier qualification keys; audit every construction/serialization path for CloudModelPricing; then run focused tests and review results before closing P1. A seed-migration instrumentation assertion has now been added to prove the bundled Registry retains Gemini free-tier facts alongside rate fields.


**Latest implementation checkpoint:** projection merge now preserves a documented free-tier fact from either live catalog evidence or current Registry evidence regardless of which source supplies the numeric rate classification. The latest source commit is 7e09058bd0b7c67b8570d6dc31e71f747e5c0d92. The seed-retention instrumentation test was added in ac2592125285416adc71bd2f5e9635649b092cb0. Validation remains pending.


**Additional P1 cache/provider increment:** catalog cache schema is now version 4 and serializes/deserializes the structured free-tier evidence and extended pricing details while treating old cache entries as UNKNOWN for the new dimension. OpenRouter normalization now retains auxiliary modality pricing fields and marks explicit :free variants with structured free-tier evidence; other zero-priced models are not automatically given a documented free-tier claim. Provider-catalog timestamps are applied to structured free-tier evidence. A cache round-trip instrumentation test was added. These additions are committed on the implementation branch; tests remain unexecuted.


**OpenRouter P1 normalization checkpoint:** the provider catalog normalizer now retains non-prompt/completion pricing dimensions as raw auxiliary-rate JSON, records the per-token USD pricing mode, and emits separate structured free-tier evidence for an explicit :free variant. A generic zero-priced OpenRouter entry remains distinct: its published rate classification can be FREE while documented free-tier availability stays UNKNOWN and funded-account requirement stays undisclosed. Unit tests were added for these distinctions. Catalog cache schema 4 persists the new fields; old cache entries decode with UNKNOWN free-tier evidence. The latest relevant test commit is f9cba3b9549de595bf110a226067f8c05952afe3. No tests have been run.


**Complete-source-evidence checkpoint:** the normalized pricing DTO now retains the complete provider/Registry pricing object verbatim in sourceDetailsJson, in addition to normalized common fields and auxiliary rates. This avoids losing unrecognized modality units, qualifications, or effective-date-range keys when the source schema evolves. Registry projection, OpenRouter normalization, and catalog cache schema 4 all carry this raw object; unit and cache round-trip tests assert preservation. Contradictory explicit FREE classification plus positive published rates remains UNKNOWN pending review. Latest test commits include bb59168995e6cc3e8d3b175c86a2b935b659b0bd, 6225253b42e0ee80a94b3c227cc59725b41d4be9, and b99242bf6f0f5d915c47257ff1db027bab492725. All validation remains pending.
