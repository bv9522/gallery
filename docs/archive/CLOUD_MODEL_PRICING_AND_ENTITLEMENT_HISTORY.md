# Archived Cloud Pricing and Entitlement Implementation History

This file preserves the detailed P1–P6 implementation ledger and the prior main-roadmap addendum. It is historical evidence, not the current status source of truth. Use `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_ROADMAP.md` for the current plan and status.

---

## Former dedicated P1–P6 roadmap

# Cloud Model Pricing and Account Entitlement Roadmap

**Status:** P1–P6 implementation and static documentation/acceptance audit complete; consolidated validation remains pending. P5 still requires owner confirmation of OpenRouter account-level plugin override settings, which Gallery cannot inspect through the ordinary API. P2 still awaits owner-side Google Cloud OAuth/IAM setup. Google OAuth revocation privacy decision is documented.
**Repository:** `bv9522/gallery`
**Implementation branch:** `feature/cloud-pricing-entitlement-p6`
**Related roadmap:** `docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md`

## UI change approval policy

**Explicit owner verification is required before any button is added, removed, renamed, or repurposed.** The implementation agent must first describe the proposed button change, its purpose, the affected screen/interface, and the behavior it would introduce or remove, then wait for Brian's explicit approval. This requirement applies even when a button appears missing, redundant, or technically convenient to change. Do not infer approval from a general request to continue a slice or fix a UI issue. Existing buttons and their behavior must remain unchanged unless the specific change is approved. This policy applies across Gallery interfaces and all future roadmap slices.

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
- Gemini: resolve the configured API key to its owning Google Cloud project using API Keys API `keys.lookupKey`, then verify open Cloud Billing and Generative Language API enablement using read-only Google Cloud APIs and explicit user authorization. A consumer Gemini / Google AI subscription is not treated as Gemini Developer API paid access. Successful API-key authentication alone never proves billing entitlement.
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

**Planning checkpoint:** the original planning commit made no source changes. Subsequent P1 implementation work is tracked in the progress ledger below.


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

**Status: CODE IMPLEMENTATION COMPLETE; validation and review pending.**

Implemented:

- Added the independent structured free-tier dimension: CloudFreeTierAvailability (AVAILABLE / NOT_AVAILABLE / UNKNOWN) plus CloudFreeTierEvidence containing qualification, source URL, timestamp, and confidence. PricingClass continues to represent published rate classification only; it is not account entitlement, effective tier, or spending consent.
- Expanded CloudModelPricing to retain pricing mode, currency, auxiliary/non-token rates, source-declared effective dates, evidence confidence, funded-account qualification, and the complete source pricing object verbatim in sourceDetailsJson.
- Updated Gemini Registry projection so exact, high-confidence, current free-tier evidence is retained independently of published numeric rates. Live provider rates remain authoritative, but a live Paid classification no longer erases Registry free-tier evidence; live free-tier evidence is also preserved when Registry pricing fills missing rates.
- Preserved the existing 30-day pricing evidence freshness rule for both provider-catalog and Registry evidence. Stale published-price classification becomes UNKNOWN; free-tier availability ages independently and becomes UNKNOWN when stale, missing a trustworthy timestamp, or conflicting. Raw source evidence remains retained for audit.
- Kept classification conservative: explicit source classifications are retained unless contradictory positive rates conflict with an explicit FREE classification, in which case the classification remains UNKNOWN pending review. Positive rates can establish Paid; zero/missing rates do not establish a free tier or a Free published-price class.
- Updated OpenRouter normalization to retain all auxiliary rate dimensions and the full source pricing object. Explicit :free variants receive structured free-tier evidence; generic zero-priced entries remain separate and do not automatically gain documented free-tier availability or a funded-account determination. Mixed-unit OpenRouter pricing is labelled MULTI_UNIT rather than incorrectly described as per-token-only. Registry resolver comparison now carries modality pricing dimensions through the seed baseline and retains unknown future rate keys rather than dropping them.
- Bumped Cloud catalog cache schema to 4 and added round-trip persistence for all new fields. Older cache entries remain readable and default the new free-tier dimension to UNKNOWN.
- Confirmed the Registry Proto already preserves pricing_json, field-level pricing evidence, source references, and timestamps. No redundant Proto field or destructive Registry seed migration was added.

**Implementation files:**

- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudModel.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudRegistryPickerProjection.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudModelCatalogRepository.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudFieldEvidenceFreshness.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudCatalogResolverRepository.kt
- Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudCatalogResolverSources.kt
- Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/CloudRegistryPickerProjectionTest.kt
- Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/CloudFieldEvidenceFreshnessTest.kt
- Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/OpenRouterPricingClassificationTest.kt
- Android/src/app/src/test/java/com/google/ai/edge/gallery/data/cloud/CloudCatalogResolverSourcesTest.kt
- Android/src/app/src/androidTest/java/com/google/ai/edge/gallery/data/cloud/CloudModelRegistryMigrationInstrumentedTest.kt
- Android/src/app/src/androidTest/java/com/google/ai/edge/gallery/data/cloud/CloudModelCatalogCacheProjectionInstrumentedTest.kt

**Tests added/extended:**

- Gemini paid rates plus documented free tier; exact free-tier source, timestamp, confidence, and qualification.
- Live paid rates plus Registry free-tier evidence, and live free-tier evidence plus Registry-supplied rates.
- Free-tier-only evidence; paid-only evidence; unknown/zero-rate evidence; zero auxiliary rates; contradictory FREE classification plus positive rates.
- Stale Registry/provider pricing and free-tier evidence, including independent age boundaries.
- OpenRouter auxiliary modality rates, mixed units, explicit :free variants, generic zero-priced entries, resolver modality-rate comparison, and unknown future pricing keys.
- Registry seed migration retention and end-to-end projection of a Gemini record with positive published rates plus documented free-tier evidence.
- Cache schema 4 round-trip and legacy cache defaulting to UNKNOWN.

**Validation status:** Tests have been added but have NOT been executed. No local Gradle build, GitHub Actions workflow, live provider request, credential change, paid inference, APK build, or S21 operation has been performed. P1 is not closed until the focused JVM tests, Registry migration/seed instrumentation tests, cache instrumentation tests, relevant full unit suite, and code review pass.

**Next step:** run the mapped focused tests and inspect exact results, resolve any failures, then complete the broader regression review. Workflow dispatch and S21 acceptance remain separate and require Brian's own approval.


**Final P1 code checkpoint before validation:** the shared freshness policy now independently expires free-tier evidence rather than allowing a token-price timestamp to refresh it. Provider pricing and Registry pricing both degrade to UNKNOWN after the 30-day window, while a separately fresh free-tier claim can remain AVAILABLE. The Registry resolver baseline now reuses OpenRouter's pricing normalization and retains modality/future rate dimensions. Added regression coverage for independently stale/undated free-tier evidence and an OpenRouter :free catalog observation timestamp. Implementation branch HEAD: d6f7112476616f559e60e451a728960fc8a60b7a. Tests remain unexecuted.


## P2 implementation checkpoint — 2027-01-01

**Status: FIRST IMPLEMENTATION PASS COMPLETE; PROVIDER VALIDATION AND GEMINI BILLING AUTHORIZATION REMAIN OPEN.**

Implemented on `feature/cloud-pricing-entitlement-p2`:

- Added a provider-neutral `CloudAccountEntitlementSnapshot` with separate API-key verification, paid-tier access, paid-usage readiness, credit-purchase history, key spend limit, effective budget, evidence source, timestamp, and a bounded 24-hour freshness check.
- Gemini: added a read-only API-key authentication check against `models.list`. A successful response proves only that the key is accepted; paid-tier access and paid-usage readiness remain UNKNOWN. A failed/forbidden/malformed response also leaves entitlement UNKNOWN rather than guessing.
- OpenRouter: expanded the authenticated `GET /api/v1/key` parser to preserve the free-model daily counter, historical credit-purchase indicator, key-scoped spend cap, effective budget, and individual applicable budget scopes/reset metadata.
- OpenRouter `is_free_tier` is treated only as purchase-history/rate-limit-tier evidence. It does not prove current account balance or paid-model access. The `limit_remaining` value is a key-scoped spend cap, not account-wide credits. Paid-tier access therefore remains UNKNOWN; an explicitly exhausted key limit/effective budget blocks paid-use readiness.
- Updated the Picker account summary to show verification and entitlement dimensions separately. Corrected the misleading UI label so `limit_remaining` is presented as the remaining API-key spend limit, not remaining account credit.
- Account evidence is cleared when a provider key is replaced or removed. The refresh path is credential-version guarded and does not issue inference requests or change paid-usage consent.
- Added tests for Gemini accepted-key versus unknown billing, Gemini verification failure, OpenRouter quota and budget parsing, historical purchases not proving paid access, exhausted budgets blocking paid readiness, and evidence freshness.

**Gemini limitation / remaining P2 work:** Google's authoritative `projects.getBillingInfo` method requires Google Cloud OAuth scopes and project-level permission; a Gemini Developer API key does not supply those permissions. The current Gallery credential store holds only the API key and does not yet implement an OAuth consent/account-link flow or retain the Google Cloud project ID. Therefore this slice intentionally does not claim that Gemini paid billing is enabled. Implementing the authoritative billing check requires a separate, explicit Google Cloud OAuth authorization flow and a project identity source; until then Gemini paid entitlement remains UNKNOWN and must not upgrade any model to Paid.

**OpenRouter limitation:** the standard `GET /api/v1/key` endpoint is key-scoped. It does not expose total account credit balance for ordinary inference keys; the account-level `/credits` endpoint requires a Management API key. The implementation does not request or store a Management key. Exact model access continues to be checked by the existing account-filtered model catalogue at runtime; neither catalog visibility nor historical credit purchases are promoted into a blanket paid-tier entitlement.

**Validation status:** the new and modified tests have NOT been executed. No local Gradle build, GitHub Actions workflow, live provider request, credential change, paid inference, APK build, or S21 operation has been performed. P2 is not closed until focused JVM tests, relevant UI/state tests, broader regression tests, and review pass; Gemini's OAuth billing-verification path remains a documented open requirement.


### P2 continuation — Gemini project ownership and billing verification

**Implementation checkpoint: API verification path implemented; OAuth authorization and Picker integration remain open.**

A read-only `GoogleCloudGeminiBillingRepository` now implements the authoritative verification sequence for the Gemini API key's actual owning project:

1. Call API Keys API `keys.lookupKey` with the configured Gemini key and an OAuth bearer token. Use the returned `parent` project number; do not ask the user to guess or type a project ID.
2. Call Cloud Billing API `projects.getBillingInfo` for that exact project and read `billingEnabled`.
3. Call Service Usage API `services.get` for `generativelanguage.googleapis.com` on that same project and read `state`.
4. Only when key ownership, active project billing, and Generative Language API enablement are all verified does the repository report project-level paid access as ENABLED / READY. A disabled billing account or disabled API is BLOCKED. Missing permissions, non-success responses, malformed responses, or missing fields remain UNKNOWN.

The verifier requests two least-privilege scopes: `https://www.googleapis.com/auth/cloud-platform.read-only` for API Keys Lookup/GetKey and Service Usage, plus `https://www.googleapis.com/auth/cloud-billing.readonly` for Cloud Billing `projects.getBillingInfo`. The Cloud Billing method does not list `cloud-platform.read-only` as an accepted scope, so both scopes are required. The signed-in Google identity must have the relevant read permissions: `apikeys.keys.lookup`, `apikeys.keys.get`, `resourcemanager.projects.get`, and `serviceusage.services.get` on the key-owning project. The implementation makes read-only requests only; it never enables APIs, changes billing, or associates a billing account.

The Picker account summary now has fields for project billing and Generative Language API enablement. Added repository tests cover the fully enabled project, API-target restrictions that exclude Gemini, billing disabled, API disabled, API-key lookup denied, billing permission denied, malformed/incomplete Service Usage evidence, and blank credentials.

**Important boundary:** This establishes that the Gemini API key belongs to a project with an open billing account and the Generative Language API enabled. It does not establish model-specific quota/tier availability, pricing, spending limits, or user consent. Paid inference still requires the separate explicit spending-consent gate in P3.

**Historical checkpoint superseded by the continuation below:** the OAuth consent flow and Picker invocation are now implemented using Google Identity Services; no OAuth token is persisted by Gallery. Google Cloud Console Android OAuth client registration and IAM permission setup remain prerequisites for a real account check. The repository test suite has NOT been executed. No local build, workflow, live provider request, or device operation has been performed.


### P2 continuation — explicit Google Cloud authorization and Picker wiring

**Implementation checkpoint: OAuth consent and end-to-end invocation implemented; Google Cloud Console setup and runtime validation remain.**

- Added the official Google Identity Services Android authorization API (`play-services-auth:22.0.0`, `AuthorizationClient`). This is the recommended Android authorization flow and avoids an app-owned OAuth client secret or custom redirect URI.
- The Picker presents **Verify Google Cloud billing** for a configured Gemini API key. Tapping it requests `https://www.googleapis.com/auth/cloud-platform.read-only` and `https://www.googleapis.com/auth/cloud-billing.readonly` through Google Play services. Both are read-only scopes supported by the respective verification APIs. If consent is needed, the system-managed authorization resolution is launched; if already granted, the cached authorization result can be reused.
- Both required granted scopes are checked before the access token is passed to `GoogleCloudGeminiBillingRepository`. The short-lived token is used in memory for read-only API calls and is not written to Gallery preferences, logs, Registry, or model cache. Google Play services manages its token cache.
- The ViewModel guards asynchronous verification against API-key replacement/removal and displays project billing and Generative Language API state in the Picker. Authorization cancellation does not trigger a billing check. A normal catalog refresh will not overwrite a still-fresh OAuth-derived project billing snapshot with the weaker API-key-only verification result; replacing/removing the Gemini key invalidates that evidence.

**Authoritative verification sequence:** API Keys API `keys.lookupKey` resolves the configured Gemini key's owning project number; Cloud Billing API `projects.getBillingInfo` reads `billingEnabled`; Service Usage API `services.get` reads the state of `generativelanguage.googleapis.com`. The key lookup itself binds the key string to its owning project; no guessed project ID is accepted. If the lookup fails or the resource identity is missing, ownership remains UNKNOWN. If returned API-target restrictions exclude `generativelanguage.googleapis.com`, paid use is blocked. The successful path requires four independent observations: API-key ownership, API-key service restrictions, open project billing, and Generative Language API enabled state.

**Google Cloud Console prerequisite:** configure the OAuth consent screen and create an **Android OAuth client** for Gallery's Shizuku application ID `com.google.aiedge.gallery.shizuku`, using the SHA-1 signing-certificate fingerprint of the APK installed on the phone. The user must be an allowed test user while the consent screen is in Testing. The OAuth identity needs read permissions on the key-owning project: `apikeys.keys.lookup`, `apikeys.keys.get`, `resourcemanager.projects.get`, and `serviceusage.services.get`. The API Keys API, Cloud Billing API, and Service Usage API must be available for the read calls. No Web OAuth client ID, client secret, custom redirect scheme, or manual project ID is required by this Android AuthorizationClient flow.

**Security and billing boundary:** the requested OAuth scope is read-only. Gallery does not enable APIs, attach a billing account, modify budgets, or change project configuration. Project billing enabled plus Generative Language API enabled proves project-level paid-service configuration only; it does not prove model-specific tier/quota availability, spending limits, or user consent. P3 must still gate paid inference behind explicit Gallery spending consent.

**Remaining P2 work:** complete static review and regression coverage for entitlement freshness, credential replacement/removal, and asynchronous verification; verify the Shizuku OAuth client registration and IAM permissions against a real account when the owner performs external setup. A Google OAuth disconnect/revocation button is explicitly deferred under the privacy decision below and must not be added without a separate owner-approved UI change. Tests have NOT been executed. No Google authorization prompt, live provider request, paid inference, local Gradle build, GitHub Actions workflow, APK build, or S21 operation has been performed.

### P2 privacy review decision — Google OAuth revocation

Account-wide Google consent revocation is intentionally deferred rather than exposing an unsafe or misleading disconnect control. Google Identity Services `AuthorizationClient.revokeAccess()` revokes all scopes previously granted to Gallery for the selected Google account, not just the Cloud read-only scope. The current authorization flow does not retain a stable Google account identity that can be safely targeted; the Cloud project number returned by API Keys Lookup is not the Google account identity.

Gallery's **Remove key** action clears its local Gemini credential and entitlement evidence, but does not revoke Google consent. Gallery does not persist the OAuth access token; Google Play services manages its token cache. Clearing a cached token is not equivalent to revoking consent.

See [CLOUD_GOOGLE_AUTHORIZATION_PRIVACY.md](CLOUD_GOOGLE_AUTHORIZATION_PRIVACY.md) for the required account-selection, confirmation, revocation, and stale-evidence safeguards before implementing a true disconnect action. This privacy decision is documented; P2 still requires the external Android OAuth client/IAM setup and runtime validation.
### P2 static review completion checkpoint — 2027-01-01

**Status: CODE IMPLEMENTATION COMPLETE; automated validation and owner-side Google Cloud setup remain outstanding.**

- Added a pure, tested policy guard so a fresh OAuth-derived Gemini project-billing observation is not overwritten by the weaker API-key-only refresh. Fresh enabled and disabled billing observations are both preserved; stale, future-dated, missing-billing, and non-Gemini evidence do not block refresh.
- Added credential-version/key-identity regression coverage proving asynchronous verification results are rejected after credential replacement or removal.
- Hardened Gemini API Keys Lookup/GetKey parsing: API-key resource identity must match the resolved owning project; the LookupKey response is used only for its documented `parent` and `name` fields; GetKey must return the exact same resource before API-target restrictions are inspected. Malformed restrictions and empty restriction lists remain UNKNOWN rather than implicitly allowing Gemini; only explicit ENABLED/DISABLED Service Usage states are accepted. Unknown states remain UNKNOWN.
- Added regression cases for mismatched API-key project identity, malformed API-target restrictions, unrecognized Service Usage state, evidence freshness, and stale asynchronous responses.
- Reviewed the OpenRouter /api/v1/key mapping: is_free_tier remains purchase-history/rate-limit-tier evidence only; limit_remaining is presented as key-scoped spend limit, not account-wide credits; the free-model quota is separate; paid access is not inferred from historical purchases or catalog visibility.
- Confirmed the OAuth access token is used in memory only, the requested scopes are read-only, and credential replacement/removal clears local entitlement evidence. No token, project billing change, or paid inference is performed by Gallery.
- Added the explicit button-change approval policy above. No additional buttons were added or removed during this continuation. The only new P2 button remains Verify Google Cloud billing, introduced in the earlier OAuth integration checkpoint. A Google OAuth disconnect/revocation button remains deferred and requires separate explicit approval.

**P2 added/extended unit-test coverage (not executed):** 13 Google billing repository tests, 8 provider account-entitlement/usage tests, and 9 Gemini billing evidence/credential-version policy tests. These tests are committed but have not been compiled or run.

**Owner-side setup still required:** register the Android OAuth client for the Shizuku application ID and the installed APK's SHA-1 signing fingerprint; configure the consent screen/test-user status; grant the three documented read permissions to the authorizing Google identity; ensure the relevant Google APIs are available. Gallery cannot verify these prerequisites without the owner's Google Cloud account and installed app.

**Validation still pending:** focused JVM tests, full relevant unit suite, Android compile/build, GitHub Actions workflow, and eventual S21 authorization/UI acceptance. No build, test, workflow, live provider call, OAuth prompt, or device operation was performed during this continuation. Slice P2's source implementation is complete; validation is not claimed.

## P3 implementation checkpoint — 2027-01-01

**Status: SLICE P3 IMPLEMENTATION AND STATIC REVIEW COMPLETE; VALIDATION PENDING.**

Started implementation on `feature/cloud-pricing-entitlement-p3`, branched from the P2 implementation.

Implemented so far:

- Added provider-neutral `CloudEffectiveTier` and `CloudEffectiveTierDecision` policy. It keeps the exact provider model ID unchanged and never rewrites a model into a free/paid alias or fallback.
- The Picker locks its selected tier into the selected CloudModel. Dispatch revalidates the locked tier against current entitlement, exact-model account access, and the latest persisted consent. It cannot silently upgrade a selected Free route to Paid, nor silently downgrade a selected Paid route after consent/evidence changes.
- Dual-tier models default to Free when that route is genuinely supported and paid usage is off. A documented Gemini free tier is not treated as safe on a billing-enabled project because Gemini uses the same model endpoint for both tiers; only an authoritative billing-disabled project observation permits that free-tier route. Exact models classified Free with explicit no-funded-account evidence remain usable as Free.
- OpenRouter Paid selection requires a verified authenticated key snapshot and non-exhausted key/budget evidence. Picker may present the explicit Paid choice, but dispatch independently requires the exact model to pass the account-filtered runtime eligibility check. Paid usage consent is a separate provider-scoped encrypted preference, off by default, and is reset when a key is replaced or removed.
- Added a provider-scoped **Allow paid usage for this provider** checkbox. No buttons were added, removed, renamed, or repurposed. The existing first-use cost acknowledgement remains a separate step for a selected Paid route.
- Inference request contracts now carry the selected model's entitlement snapshot and paid-consent state. The adapter re-reads the persisted consent immediately before dispatch so a user revocation while a conversation is open blocks subsequent Paid requests.
- Added a one-way SHA-256 fingerprint of the selected provider credential. The Picker captures it with the model, and dispatch requires it to match the currently configured key before account entitlement evidence can authorize Paid or Gemini project-free routing. Raw credentials are never copied into the model or fingerprint.
- Fixed the Picker-to-chat navigation handoff: navigation arguments contain only provider and model ID, so the catalog ViewModel now retains the exact enriched selected model (tier, entitlement, consent snapshot, and credential fingerprint), and chat resolution prefers that object over the bare catalog record. Traced the selected model through `GalleryNavGraph`, `AgentRuntimeConfig`, and `CloudAgentModelAdapter`; the adapter passes the intact model into `CloudInferenceRequest`, whose defaults preserve its tier and consent metadata. The adapter no longer treats a catalog `FREE` label as implicit first-use acknowledgement for a selected `PAID` tier; only the explicit Picker acknowledgement is carried into dispatch.
- OpenRouter request serialization explicitly sets `provider.allow_fallbacks=false` for streaming and non-streaming chat requests. For Free routes it also sets `provider.max_price` to $0 for published prompt, completion, per-request, and image prices. OpenRouter documents that endpoints without a listed per-request price are treated as $0 for that field, so this is a published-price filter rather than independent proof of unreported provider charges.
- Every OpenRouter chat request explicitly disables all currently documented default plugins (web search, response healing, alignment, Armor, Pareto Router, context compression, and file parsing when no PDF is attached). PDF attachments explicitly select the documented free Cloudflare parser instead of OpenRouter's default paid Mistral OCR parser. Gallery does not send paid server tools, paid add-ons, or model-fallback lists. Dynamic multi-model router IDs (`openrouter/fusion`, `openrouter/pareto-code`, `openrouter/auto`) and `:online` / `:nitro` variants cannot resolve as Free.
- **External limitation:** OpenRouter account settings can enable plugin defaults and an organization/account admin can turn on `Prevent overrides`, which prevents request-level disables or configuration changes. Gallery cannot inspect that setting. The Picker discloses this limitation; Free-only guarantees assume no enforced account-level plugin overrides. OpenRouter documents plugin precedence and the `Prevent overrides` behavior here: https://openrouter.ai/docs/guides/features/plugins. Provider failover and `max_price` are documented here: https://openrouter.ai/docs/guides/routing/provider-selection
- Free routing is conservative: Gemini requires fresh verified evidence that project billing is disabled, the Generative Language API is enabled, and the API key is not restricted away from that API. Even a zero-priced Gemini catalog record cannot bypass an enabled project billing account. OpenRouter zero-priced records with unknown or required funded-account conditions do not become Free; explicit OpenRouter `:free` and `openrouter/free` routes cannot be upgraded to Paid.

**Added/extended tests (committed, NOT executed):**

- 18 focused `CloudEffectiveTierPolicyTest` cases covering default-Free behavior, paid upgrade with verified evidence and consent, Gemini billing state including zero-price/billing-enabled rejection, stale/unknown evidence, paid-only blocking, OpenRouter exact-model access and budget exhaustion, `:free` and `openrouter/free` routes, zero-price/funded-account ambiguity, dynamic router/online/nitro exclusion, locked-tier revalidation, credential replacement, request metadata propagation, and canonical route preservation.
- Added a `CloudOperationsTest` case proving Free dispatch, Paid consent, first-use acknowledgement, and Unknown-tier rejection are independent gates.
- Added a `CloudChatModelResolutionTest` case proving navigation restores the enriched tier-bound model instead of the bare catalog entry.
- Added a `CloudAgentModelAdapterTest` case proving a catalog `FREE` label cannot auto-acknowledge a selected `PAID` tier.
- Added two transport tests proving a revoked persisted consent blocks inference before provider dispatch and an enabled, matching consent permits the verified Paid route.
- Total: **23 added/extended P3 test cases**, committed but not executed.
- Extended OpenRouter transport assertions to require `allow_fallbacks=false`, the published-price zero ceilings on Free requests, explicit disables for all currently documented plugins in streaming and non-streaming requests, and the free PDF parser; Paid requests omit the zero-price ceiling but still disable unconsented add-ons. Updated synthetic Gemini transport fixtures to explicitly establish a zero-cost/no-funded-account route.

**Final static-review disposition:** audited the shared Gemini/OpenRouter inference source, both streaming and non-streaming request serializers, the common preflight, Picker tier/consent handoff, credential fingerprint and replacement behavior, navigation restoration, Agent Cloud adapter, and the available chat/media operation call path. Specialized Video Moment indexing remains on its local embedding service; no separate Cloud model inference endpoint bypassing the shared preflight was found in the reviewed Gallery source tree. Fixed the Gemini zero-price/billing-enabled escape path, removed an unsupported OpenRouter `fusion` plugin override from both request paths, and closed an implicit Paid acknowledgement path in the Agent adapter. OpenRouter account-level `Prevent overrides` remains an external validation item. Focused tests/build/workflow remain intentionally deferred until the end-of-slice validation phase.

**Validation:** tests have NOT been compiled or run. No local Gradle build, GitHub Actions workflow, live provider request, paid inference, APK build, or device operation has been performed. Validation remains deferred to the separate end-of-slice build/test phase; no validation result is implied by this implementation-complete status.


## P4 implementation checkpoint — 2027-01-01

**Status: SLICE P4 IMPLEMENTATION AND STATIC REVIEW COMPLETE; VALIDATION PENDING.**

Implemented on `feature/cloud-pricing-entitlement-p4`, branched directly from the P3 implementation.

- The Pricing category now exposes exactly two values: **Free** and **Paid**. The former published-price **Unknown** option is not presented as a user-facing Pricing choice; unresolved models remain visible when no Pricing filter is selected, but do not get misrepresented as Free or Paid when a Pricing filter is applied.
- Pricing filtering now uses the P3 `resolveCloudEffectiveTier` policy instead of comparing only `PricingClass`. This preserves the separation between published prices, documented free-tier evidence, account entitlement, and paid-usage consent.
- Free includes safe OpenRouter free routes, documented OpenRouter free tiers, and dual-tier models while paid usage is not enabled. Gemini Free remains subject to the authoritative fresh project-billing-disabled evidence required by P3 because Gemini uses the same model endpoint for both project tiers.
- Paid includes paid-only models and dual-tier models only when provider account entitlement is fresh/verified and paid usage is explicitly enabled. Unknown/stale evidence and unverified paid-only models match neither Pricing filter.
- Selecting Free or Paid replaces the other Pricing selection. Availability and Capabilities remain independent categories; the established Availability → Pricing → Capabilities order is unchanged.
- Search, sort, filter persistence, model metadata, catalog presentation, model selection, and all existing buttons remain unchanged. No buttons were added, removed, renamed, or repurposed.

**Implementation files:**
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/modelmanager/CloudModelPickerFilters.kt`
- `Android/src/app/src/test/java/com/google/ai/edge/gallery/ui/modelmanager/CloudModelPickerFiltersTest.kt`
- `Android/src/app/src/test/java/com/google/ai/edge/gallery/ui/modelmanager/CloudModelPickerPricingFilterTest.kt`
- `Android/src/app/src/androidTest/java/com/google/ai/edge/gallery/ui/modelmanager/CloudModelPickerPricingFilterInstrumentedTest.kt`

**Added/extended test coverage (committed, NOT executed):**
- Six new JVM tests cover exactly two Pricing options, OpenRouter static `:free` and dual-tier Free filtering, paid-only and dual-tier Paid filtering with verified entitlement plus consent, Gemini billing-disabled Free eligibility, Gemini billing-enabled Paid eligibility with consent, and mutually exclusive Free/Paid selection.
- Two new Compose instrumented tests cover the visible Free/Paid-only filter options and dual-tier placement in Free versus Paid.
- Two existing JVM filter tests were updated for the new two-choice semantics and effective-tier routing.
- Tests, compile, build, workflow, APK, and device validation have NOT been run. No live provider request or paid inference was performed. Validation remains deferred to the agreed consolidated end-of-slice validation phase.

**Button-change audit:** no button changes were made in P4. The explicit owner-verification rule remains in force for all future slices.


## P4 post-review entitlement hardening — 2027-01-01

A follow-up audit found that the shared OpenRouter Paid predicate treated an authenticated key and non-blocked readiness as sufficient even when the explicit paid-tier and readiness states were UNKNOWN. The shared policy now requires all of the following before it can resolve an OpenRouter Paid tier:

- Fresh entitlement snapshot for the same provider and currently selected credential.
- `verificationStatus == VERIFIED`.
- `paidTierAccess == ENABLED`.
- `paidUsageReadiness == READY`.
- No exhausted key spend limit or effective budget.
- Explicit provider-scoped paid-usage consent.
- Exact-model account eligibility remains independently required at dispatch; Picker presentation does not waive it.

Regression coverage now includes UNKNOWN/REJECTED verification, UNKNOWN/DISABLED paid-tier access, UNKNOWN/BLOCKED readiness, a valid provider-level Paid selection, and dispatch rejection when exact-model eligibility is not established. Existing paid transport fixtures were aligned with the stricter evidence contract.

**Important provider limitation:** OpenRouter's ordinary `GET /api/v1/key` response does not establish paid-model entitlement. Gallery therefore leaves `paidTierAccess` UNKNOWN from that endpoint; authentication, purchased-credit history, key limits, and catalog presence are not promoted into paid access. Paid-only OpenRouter models remain blocked until Gallery has positive evidence from a suitable account/model eligibility path. This is intentionally fail-closed.

**Validation:** all changes are committed but no tests, build, workflow, APK, device, live provider request, or paid inference were run.

## P5 implementation checkpoint — 2027-01-01

**Status: IMPLEMENTATION AND STATIC REVIEW COMPLETE; consolidated validation and owner-side account-setting confirmation remain pending.**

Implemented:

- Reused the existing authenticated `GET /api/v1/key` quota response and made its values part of the runtime account-entitlement snapshot: remaining daily free-model requests, reported daily ceiling, and observation timestamp.
- Validated quota counters before treating them as authoritative. Negative values, a zero/invalid daily ceiling, a remaining count greater than the ceiling, or inconsistent `used + remaining != limit` counters are rejected as unknown rather than displayed as trusted account quota.
- Preserved the distinction between the provider-reported daily ceiling and the documented 20-requests/minute platform limit. The latter is explicitly identified in code as a documented platform limit, not a per-account API response field.
- The Picker already displays the reported used/remaining/daily ceiling and 20 RPM information; no new button or control was added.
- Added a distinct synthetic Picker row for `openrouter/free` when the OpenRouter catalog does not contain that ID. It is labelled as a dynamic router rather than a static model and is intentionally limited to text chat in Gallery; Gallery does not claim exact-model image/audio/video or Agent/tool-calling support for the router.
- Added a narrowly scoped capability-discovery exception backed by OpenRouter's Free Router documentation and the existing complete/tested OpenRouter Chat Completions adapter. The runtime account-eligibility checker recognizes only the exact `openrouter/free` ID rather than incorrectly requiring it to appear in the static `/models/user` catalog.
- Added offline transport tests for the canonical `openrouter/free` model ID on `/api/v1/chat/completions` in both streaming and non-streaming modes, zero-price ceilings, disabled add-ons/fallbacks, and rejection before inference when the reported free quota is exhausted. Added a runtime-checker test proving the dynamic route does not query the static model list.
- Added catalog projection tests proving the synthetic route is inserted exactly once, an already-present exact route ID is not duplicated, Gemini never receives the OpenRouter route, and the dynamic route survives cache serialization with its text-only capabilities and distinct pricing-evidence source.
- Added independent quota-observation freshness enforcement with a 24-hour maximum age. A stale zero-remaining counter is treated as unknown even if the containing entitlement snapshot has a newer check timestamp; only a fresh quota observation blocks dispatch.
- Connected known exhausted daily quota to the shared effective-tier decision. When a fresh authenticated OpenRouter snapshot reports zero remaining free-model requests, both static `:free` routes and the explicit `openrouter/free` router are blocked before dispatch. Unknown quota remains unknown and is not fabricated as exhausted.
- Added regression coverage for quota evidence propagation, malformed quota rejection, and blocking static/dynamic Free routes when the authenticated daily counter is exhausted.
- Reconfirmed both streaming and non-streaming Free request builders disable provider fallbacks, impose zero ceilings for prompt/completion/request/image pricing, disable known paid plugins, and select the documented free PDF parser when a PDF is attached. The OpenRouter provider-routing documentation explicitly defines `max_price` only for prompt, completion, request, and image; it does not provide equivalent caps for audio or other auxiliary dimensions.
- Added a fail-closed auxiliary-pricing guard before Free dispatch. It blocks an operation when its relevant audio/image-token/video/file/embedding price, cache/reasoning price, or web-search add-on price is positive or unverified; blocks non-empty conditional pricing overrides; and rejects malformed or unknown future auxiliary price keys. The documented `max_price`-covered `image` and `request` dimensions remain eligible because Gallery sends zero ceilings for them. Known zero-priced auxiliary dimensions remain eligible. Audio prices do not unnecessarily block unrelated text-only requests.
- Added focused unit tests for audio-versus-text scoping, image-token charges, input-cache and internal-reasoning charges, web-search pricing, zero-priced dimensions (including video/file/embedding dimensions), conditional overrides, malformed metadata, and unknown future pricing keys.

Official OpenRouter documentation was checked during this slice:
- Free variants use the `:free` suffix; `openrouter/free` is a dynamic router that selects a free model compatible with request features.
- The documented free-variant rate is 20 requests/minute and a daily ceiling reported by `free_model_daily_requests`; the documented daily ceiling is 50 below the purchased-credit threshold and 1,000 after the qualifying all-time credit purchases. The API-reported `limit` remains authoritative for the current key.
- Other $0 model entries can still require a funded account and do not automatically consume the free-variant daily quota.
- Paid add-ons and paid fallbacks can make an otherwise free route billable.

References:
- https://openrouter.ai/docs/guides/routing/model-variants/free
- https://openrouter.ai/docs/guides/routing/routers/free-router
- https://openrouter.ai/docs/api_reference/limits
- https://openrouter.ai/collections/free-models/

**Remaining P5 acceptance / owner checks:**

1. Confirm the OpenRouter account's Plugins settings do not enforce billable defaults with **Prevent overrides**. When that setting is enabled for a plugin, OpenRouter documents that the account-level setting can override Gallery's request-level `enabled: false`. Gallery cannot read this setting through ordinary API-key metadata. Paid plugin defaults must be disabled at the account level for the strongest available Free-only behavior.
2. Confirm the account-level PDF parser setting does not force a paid parser. Gallery explicitly requests the documented Cloudflare AI parser rather than paid Mistral OCR, but a Prevent overrides rule could force the account's configured parser. No provider-side account-setting verification is available to Gallery.
3. Run the consolidated unit/instrumented validation, compile/build, and workflow checks only in the agreed end-of-slice validation phase. No validation was run during this implementation pass.

**Static review outcome:** both streaming and non-streaming OpenRouter Chat Completions request builders apply the same zero-price ceilings, disable known paid add-ons, and disable provider fallbacks. The shared preflight applies the auxiliary-price guard before either path dispatches. The dynamic router is restricted to text chat and is not advertised as media or Agent-capable. The catalog/cache/Registry projection path retains exactly one synthetic route. The daily quota counter is validated and independently expires after 24 hours. The only unresolved zero-cost guarantee is the external OpenRouter account-level override configuration described above.

No button or control changes were made. The explicit owner-verification rule remains in force. Tests, compile, build, GitHub Actions, APK, device, live provider requests, and paid inference remain unrun and deferred to the agreed consolidated validation phase.


## P6 implementation checkpoint — 2027-01-01

**Status: SCHEMA/API DOCUMENTATION, SOURCE-LEVEL AUDIT, AND IDENTIFIED CORRECTIONS COMPLETE; CONSOLIDATED VALIDATION AND OWNER-SIDE ACCEPTANCE REMAIN OPEN.**

P6 began as a documentation and acceptance audit. The audit uncovered and corrected cross-slice source defects and a Picker state-restoration issue. These corrections are included on `feature/cloud-pricing-entitlement-p6`. No new pricing UI controls or buttons were introduced.

### Registry schema/API documentation

Added `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_SCHEMA.md`, documenting the existing canonical Registry contract and its relationship to the normalized Cloud pricing model:

- Exact provider-scoped identity `(provider, exact_model_id)`; Gemini and OpenRouter remain separate.
- Versioned `CloudModelRegistryData` envelope, provider catalog snapshots, canonical records, review queues, history, proposed changes, and durable resolver state.
- The full `CloudRegistryModelRecord` field groups, including original provider objects, pricing JSON, evidence, adapter compatibility, and the five distinct experience decisions.
- Separation of provider pricing evidence, documented free-tier evidence, account entitlement, effective tier, and paid-use consent.
- Cache schema version 4 compatibility and the rule that older entries default new free-tier evidence to UNKNOWN.
- Immutable resolver observations, retained history, and the absence of an approved destructive retention/compaction policy.
- Provider limitations and the explicit validation boundary.

**Migration disposition:** no canonical Registry Proto schema change or migration was necessary. P1's normalized Cloud catalog cache schema version 4 already carries the new pricing/free-tier dimensions; the Registry retains original provider pricing JSON and source evidence. P6 therefore adds no field number, schema bump, destructive rewrite, or seed migration. The original inventory/enrichment source artifacts and historical evidence remain untouched.

### Cross-slice pricing and Picker audit

- The shared Pricing filter exposes exactly **Free** and **Paid**, with no All or Unknown option. Unresolved/stale evidence is not silently classified as Free or Paid.
- The established filter order remains Availability → Pricing → Capabilities. No Series filter or unrelated Picker filter was introduced.
- Picker classification uses the effective-tier policy rather than published numeric price alone. Provider facts, documented free-tier availability, current account entitlement, exact-model runtime eligibility, and paid-use consent remain separate.
- The enrichment source contains **68 Gemini records and 810 OpenRouter records**. **29 Gemini records** carry `FREE_TIER_AVAILABLE` evidence. P1's projection tests prove documented free-tier evidence survives alongside positive paid rates. This explains why the Registry does contain Gemini free-tier facts; it does not mean Gallery may select Free for an account whose project billing state is unknown or enabled.
- Gemini Free routing requires fresh verified project-billing-disabled evidence. Until Brian completes the Google OAuth/IAM setup and verifies the owning project, the effective tier correctly remains UNKNOWN rather than showing unverified Gemini models as Free. Paid routing separately requires verified project billing/API state and explicit paid-use consent.
- OpenRouter Free routing requires free-route evidence, fresh validated quota where applicable, exact route/operation compatibility, and the shared zero-cost preflight. Paid routing remains fail-closed absent positive entitlement and exact-model evidence.
- Streaming and non-streaming OpenRouter chat requests share the same zero-price ceilings, fallback disablement, plugin restrictions, PDF parser selection, and auxiliary-pricing guard.
- The synthetic `openrouter/free` route is text-chat-only in Gallery. It is not promoted to Agent/tool-calling or media capability based solely on upstream router behavior.
- The common Cloud inference preflight remains the dispatch enforcement boundary. No separate Cloud inference endpoint bypassing the reviewed tier/consent checks was identified in the audited request paths.
- Picker provider selection is now retained in the NavBackStack-scoped `CloudModelPickerUiStateViewModel`, rather than a composable-local `remember` value. Returning to the Picker after a model-selection navigation therefore restores the previously browsed Gemini/OpenRouter catalog while the Picker back-stack entry remains alive. Added a focused state-holder regression test.
- Local Gemma model selection, download, initialization, and local runtime behavior were not modified.

### Cross-interface acceptance findings

The audit also reconciled the six owner visual-inspection findings recorded above. These are not all defects in the pricing slices; the unresolved interface-integration items remain explicit follow-up work:

| Owner finding | Audit result |
|---|---|
| Video Moment Cloud Model button visible | **Previously visually confirmed.** This remains a successful check, not a defect. |
| Gemini models all appeared Paid/Unknown, none Free | **Underlying Registry evidence exists:** 29 Gemini rows have documented free-tier evidence. Effective Free still requires a fresh verified billing-disabled project check; owner OAuth/IAM setup remains open. |
| Image attachment in AI Chat/Audio Scribe showed no selectable operation | **OPEN.** Provider transport/serialization tests cover image understanding, but the P1–P6 source/test changes do not close the reported screen-level operation-selection defect. A UI acceptance regression is still needed. |
| Picker returned to Gemini instead of preserving the browsed catalog | **CORRECTED in P6.** Provider selection moved into the NavBackStack-scoped Picker state holder; a regression test was added. |
| No OpenRouter models appeared in Video Moment | **OPEN / interface integration limitation.** `CloudCapabilityDiscovery.discoverInterface` currently treats only AI Chat and Agent Chat as wired Cloud entry points; its test explicitly expects Ask Image, Audio Scribe, and Video Moment to remain ineligible. The Video Moment button being visible does not establish that model exposure/dispatch is wired. This explains why pricing changes alone cannot make OpenRouter Video Moment models appear. |
| Audio Scribe Local/Cloud screens differed | **OPEN.** P1–P6 did not redesign either Audio Scribe screen or establish Local/Cloud visual parity. This needs a separate UI parity implementation and visual acceptance. |

This is a source-level audit, not live provider acceptance or a claim that every model supports every operation. The remaining image-operation selection, Video Moment model exposure, and Audio Scribe parity items are not silently marked complete.

### Preserved provider and owner limitations

1. **Gemini setup:** P2's owner-side Google Cloud OAuth/IAM setup is still required before Gallery can positively verify the applicable project billing/API state. The authorizing identity now also needs read-only `apikeys.keys.get` permission so Gallery can inspect the key's API-target restrictions. An unauthenticated catalog or successful API-key authentication is not a substitute.
2. **OpenRouter account overrides:** Gallery cannot inspect account-level plugin `Prevent overrides` or forced PDF parser configuration through ordinary key metadata. Owner-side confirmation remains necessary before claiming a universal $0 guarantee.
3. **OpenRouter Paid:** ordinary `GET /api/v1/key` metadata does not prove paid-model entitlement. Paid-only model dispatch remains blocked until positive provider/account and exact-model evidence is available.
4. **Validation:** tests, compilation, builds, GitHub Actions, APK assembly, device checks, live provider calls, and paid inference remain unrun and deferred to the consolidated validation phase.

### P6 changed files

**Production source**
- `CloudAccountEntitlementRepository.kt` — imported the Ktor response reader used by the entitlement check.
- `GoogleCloudAuthorizationScopes.kt` — defines the two least-privilege read-only scopes and grant validation.
- `GoogleCloudGeminiBillingRepository.kt` — fetches exact API-key metadata with GetKey before trusting API-target restrictions.
- `CloudFieldEvidenceFreshness.kt` — expires stale normalized auxiliary pricing dimensions while retaining source provenance.
- `CloudRegistryPickerProjection.kt` — uses the Registry source research date, not provider catalog capture, for Registry evidence freshness.
- `OpenRouterFreePricingGuard.kt` — rejects stale, missing, or future-dated auxiliary price evidence relevant to the requested Free operation.
- `CloudModelPickerUiStateViewModel.kt` and `CloudModelPickerScreen.kt` — retain the selected provider across Picker screen recreation while its navigation entry remains alive.

**Regression tests**
- `GoogleCloudGeminiBillingRepositoryTest.kt`
- `CloudFieldEvidenceFreshnessTest.kt`
- `CloudRegistryPickerProjectionTest.kt`
- `OpenRouterFreePricingGuardTest.kt`
- `CloudModelPickerUiStateViewModelTest.kt` (new)
- `GoogleCloudAuthorizationScopesTest.kt` (new)

**Documentation**
- `CLOUD_MODEL_PRICING_AND_ENTITLEMENT_SCHEMA.md`
- `CLOUD_MODEL_PRICING_AND_ENTITLEMENT_ROADMAP.md`
- `ANDROID_MCP_FEATURE_TEST_ROADMAP.md`
- `CLOUD_GOOGLE_AUTHORIZATION_PRIVACY.md`

**Button/control audit:** no buttons or controls were added, removed, renamed, or repurposed. Existing control labels and actions remain unchanged.

**Static-review outcome:** P1–P6 implementation and the identified P6 corrections are source-complete. The remaining owner setup, interface integration findings, and consolidated validation prevent a claim of full device/provider acceptance.


### P1/P2/P5 cross-slice static-audit corrections — 2027-01-01

A comprehensive source inspection identified five implementation issues and corrected them on the P6 branch:

1. **P1 Registry pricing timestamp provenance:** Registry pricing fallback used the containing record's catalog-capture timestamp when field-level timestamps were absent, even though the enrichment artifact preserves a separate `research_as_of` date. Projection now parses that source research date as UTC and uses it for Registry evidence freshness; provider catalog capture remains separate for listing reconciliation. Accepted corrections use their own history-event timestamp. Missing/invalid research dates fail closed.
2. **P1/P5 stale auxiliary pricing:** stale published pricing changed the main classification to UNKNOWN but retained normalized auxiliary rates. The OpenRouter Free guard could therefore treat an old zero-valued cache/reasoning/audio/media rate as current. Stale normalized auxiliary rates and related normalized price metadata now expire with the published pricing observation while the original source pricing JSON remains preserved for audit. This applies even when the main classification is already UNKNOWN. The Free guard independently checks freshness for any auxiliary price dimension relevant to the requested operation; stale, missing, or future-dated relevant auxiliary pricing fails closed. Static OpenRouter Free variants also fail closed when both normalized auxiliary rates and original source pricing metadata are absent (as can happen with older cache entries); the documented dynamic `openrouter/free` route is the deliberate no-per-model-pricing exception. Irrelevant modality-specific stale prices do not block unrelated text operations.
3. **P2 Gemini API-key restrictions:** the API Keys `keys.lookupKey` response contains only the owning project (`parent`) and resource (`name`); it does not contain the key's restrictions. The verifier previously read restrictions from the wrong response and could report them as allowed without having inspected them. It now calls read-only `keys.get` for the exact resource, verifies the returned resource name, and inspects API-target restrictions there. Failure or malformed metadata leaves paid access UNKNOWN. The authorizing identity now also requires `apikeys.keys.get`.
4. **P2 source compilation:** `CloudAccountEntitlementRepository` called Ktor's `bodyAsText()` extension without importing it. Added the missing import.
5. **P2 OAuth scopes:** Cloud Billing `projects.getBillingInfo` does not list `cloud-platform.read-only` as an accepted scope. The Picker now requests both `cloud-platform.read-only` (API Keys/Service Usage) and `cloud-billing.readonly` (Cloud Billing), and verifies both grants before proceeding. The broader `cloud-platform` scope is not requested.

Regression coverage was added/updated for stale/undated auxiliary pricing, missing pricing metadata on static Free variants, the dynamic router exception, modality-specific freshness behavior, and the LookupKey → GetKey → Billing → Service Usage sequence. These tests remain committed but unexecuted under the end-of-slice validation hold.

**No UI controls or buttons were changed by these corrections.**


### P2 OAuth scope correction — 2027-01-01

A source/API-reference audit found that Cloud Billing `projects.getBillingInfo` does not list `cloud-platform.read-only` among its accepted OAuth scopes. It accepts `cloud-billing.readonly`, `cloud-billing`, or `cloud-platform`. API Keys Lookup/GetKey and Service Usage `services.get` do accept `cloud-platform.read-only`.

The Android authorization request now asks for the least-privilege intersection needed by the three read-only APIs: `cloud-platform.read-only` plus `cloud-billing.readonly`. Gallery verifies that **both** scopes were granted before using the token. It does not request the broad `cloud-platform` scope. A focused scope-policy unit test was added; it remains unexecuted pending consolidated validation.


---

## Former main feature-roadmap Cloud addendum

## Cloud Model Pricing and Entitlement — P1–P6 reconciliation (2027-01-01)

**Status:** P1–P6 source implementation, static review, documentation, and static cross-interface pricing-policy audit are complete on `feature/cloud-pricing-entitlement-p6`. Consolidated validation is still pending; do not treat this status as a passing build/test/CI/device/provider acceptance result.

The dedicated implementation and evidence ledger is `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_ROADMAP.md`. The canonical Registry schema and API contract is documented in `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_SCHEMA.md`.

### Final policy decisions

- The shared Cloud Picker Pricing filter has exactly **Free** and **Paid**. No All or Unknown filter value is exposed. Unknown/stale evidence is never promoted to Free.
- Free-tier availability is distinct from published pricing classification. A model may have a published paid rate and a separately documented free tier.
- Effective tier is derived from provider facts plus fresh provider/account entitlement. Paid usage consent is a separate explicit user decision.
- Gemini Free uses the same endpoint as Paid and therefore requires authoritative fresh project-billing-disabled evidence. Gemini API-key authentication alone is insufficient.
- OpenRouter static `:free` variants and `openrouter/free` are distinct from arbitrary $0 catalog records. Daily free quota is read from authenticated key metadata, validated, and freshness bounded.
- OpenRouter Free dispatch disables provider fallback and known billable add-ons, applies supported zero-price ceilings, and checks auxiliary pricing dimensions before dispatch. Account-level `Prevent overrides` remains an external limitation.
- OpenRouter Paid remains fail-closed without positive paid-tier and exact-model evidence.
- Local Gemma runtime and download/initialization behavior are not part of Cloud pricing or entitlement and were not changed.

### P6 documentation and audit outcome

The P6 work documents the canonical Registry Proto envelope and record model, pricing evidence, entitlement/consent separation, cache compatibility, resolver history/retention, and provider limitations. No Registry Proto migration was required; the normalized Cloud catalog cache schema version 4 already carries P1 pricing/free-tier fields. Historical source artifacts and evidence remain retained.

The static audit found the shared Picker and reviewed Cloud dispatch paths consistent with the above policy. This is not a claim that all models support all interfaces or that every interface has passed visual/device acceptance. Capability and adapter evidence continue to determine supported operations.

**Outstanding acceptance gates:**
1. Owner-side Google Cloud OAuth/IAM setup for authoritative Gemini project entitlement verification.
2. Owner-side OpenRouter Plugins/Prevent overrides and PDF parser setting confirmation.
3. Consolidated JVM/instrumented tests, compile/build, and GitHub Actions validation.
4. Any APK/device visual acceptance and live provider tests, only after separate owner approval.

No builds, tests, workflows, APK operations, device actions, live provider requests, or paid inference were performed as part of P6. No buttons or controls were changed.


### P1–P6 final cross-slice audit addendum — 2027-01-01

The full audit ledger and owner-finding reconciliation are in `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_ROADMAP.md`; the Registry contract is in `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_SCHEMA.md`.

**P6 corrections committed after the first static pass:**
- Stale published pricing now expires normalized auxiliary rate fields. The OpenRouter Free guard checks freshness of relevant auxiliary dimensions and blocks stale, missing, or future-dated relevant price evidence while leaving unrelated modality-only charges from blocking text requests.
- Gemini API-key restriction checks now use API Keys `keys.get` after `keys.lookupKey`. LookupKey returns only the owning project and key resource name; Gallery verifies the exact resource and reads restrictions from GetKey. The read-only OAuth identity also needs `apikeys.keys.get`.
- Added the missing Ktor `bodyAsText` extension import in the provider entitlement repository.
- Picker provider selection now lives in the NavBackStack-scoped state holder, fixing loss of the user's current Gemini/OpenRouter catalog when the Picker screen is recreated while its back-stack entry remains.

**Owner visual-inspection reconciliation:**
1. Video Moment Cloud Model button: previously visually confirmed present.
2. Gemini Free pricing: 29 Gemini enrichment records have `FREE_TIER_AVAILABLE` evidence. The effective Free tier still requires fresh verified project-billing-disabled evidence; owner Google OAuth/IAM setup remains open.
3. Cloud image attachment operation selection in AI Chat/Audio Scribe: remains OPEN as a screen-level issue. Transport tests exist, but the reported UI selection defect has not been closed by P1–P6.
4. Picker catalog restoration: corrected in P6 with state-holder persistence and a new regression test.
5. OpenRouter Video Moment catalog: remains OPEN. `CloudCapabilityDiscovery.discoverInterface` and its tests currently mark only AI Chat and Agent Chat as wired Cloud interfaces; Ask Image, Audio Scribe, and Video Moment remain ineligible. A visible Video Moment button alone does not establish Cloud model exposure or dispatch integration.
6. Audio Scribe Local/Cloud parity: remains OPEN; P1–P6 did not alter the Audio Scribe screens or prove visual parity.

**Validation boundary:** no test, compilation, build, workflow, APK, device, live provider, or paid-inference validation was performed. All committed regression tests remain unexecuted pending the owner's consolidated validation approval. No buttons or controls were changed.


**Additional Gemini authorization correction:** Cloud Billing `projects.getBillingInfo` does not list `cloud-platform.read-only` as an accepted scope. Gallery now requests both supported least-privilege scopes: `cloud-platform.read-only` for API Keys Lookup/GetKey and Service Usage, and `cloud-billing.readonly` for Cloud Billing. Both grants are checked before verification; the broad `cloud-platform` scope is not requested. A focused scope-policy test was added but not run.


**Additional Registry provenance correction:** Registry pricing freshness now uses the preserved enrichment `research_as_of` date (UTC), not the provider catalog-capture timestamp, when field-level evidence has no timestamp. Provider capture remains a separate observation for catalog/listing reconciliation. Missing or invalid research dates fail closed; accepted correction events use their own change timestamp. Regression coverage was added.


**Additional OpenRouter Free safety correction:** static Free variants now fail closed if both normalized auxiliary rates and the original source pricing object are absent (including older cache entries that predate auxiliary-price preservation). The documented dynamic `openrouter/free` route is the explicit no-per-model-pricing exception. Tests cover both paths.

