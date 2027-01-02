# Cloud Model Registry schema and pricing/entitlement API notes

**Status:** Canonical Registry, pricing, entitlement, and interface-eligibility contract (2027-01-01). P7 adds source-level interface routing and eligibility without introducing a Proto schema migration.

**Source of truth:** `Android/src/app/src/main/proto/cloud_model_registry.proto` and the Cloud model normalization/projection layer.

## 1. Identity and provider boundaries

The canonical identity of a Registry model is the exact pair `(provider, exact_model_id)`. The provider and exact provider model ID are not rewritten, fuzzy-matched, or deduplicated across providers. `stable_record_id` is the durable record key; display name, family, and Series are descriptive fields, not identity.

Gemini Developer API and OpenRouter remain distinct provider catalogs and account contexts. A catalog entry, alias, or similarly named model from one provider is not evidence for the corresponding entry at another provider.

## 2. Durable Registry envelope

`CloudModelRegistryData` is the versioned DataStore root. Its fields group durable content into:

| Field | Purpose |
|---|---|
| `schema_version`, `migration_id`, `baseline_commit`, `installed_at_epoch_millis`, `migration_complete` | Schema and migration identity/state |
| `provider_catalogs` | Provider-level catalog snapshots and provenance |
| `records` | Canonical model records |
| `review_cases` | Preserved human-review queues |
| `history` | Field-level historical changes |
| `proposed_changes` | Proposed experience corrections, separate from accepted decisions |
| `source_artifacts_archive_gzip`, `source_artifacts_manifest_json` | Preserved source research archive and manifest |
| `resolver_runs`, `resolver_snapshots`, `resolver_discoveries`, `resolver_changes`, `resolver_model_presence`, `resolver_research_tasks`, `resolver_observation_versions`, `resolver_change_manifests` | Durable resolver state, observations, evidence references, work and user-facing change summaries |

The provider catalog record retains source, snapshot identity/file, version, capture/last-seen timestamps, and the raw catalog JSON. Model records retain the original provider object JSON and the normalized inventory/enrichment/evidence JSON fields. Raw source evidence is not replaced by the picker projection.

## 3. Canonical model record

`CloudRegistryModelRecord` separates these concerns:

- **Identity/attribution:** stable record ID, provider, exact model ID, developer attribution, display name, family, Series, and model type.
- **Purpose/capability facts:** primary task, input/output modalities, optional context/output limits, streaming, function calling, structured output, and API-surface metadata.
- **Provider facts and evidence:** `pricing_json`, availability/lifecycle, confidence, ambiguity note, review status, original provider object, inventory/enrichment fields, field evidence, research URLs, source/capture/last-seen/version, and catalog fingerprint.
- **Gallery integration:** adapter compatibility/version/evidence and a repeated set of experience decisions.
- **Listing/access observations:** catalog listing state and API access state.

The five experience decisions remain separate from provider capability and Gallery adapter compatibility. A provider capability does not by itself establish that Gallery supports the corresponding operation.

## 4. Pricing evidence contract

The canonical Registry's `pricing_json` preserves provider pricing source data and qualifications. The normalized Cloud model/cache projection carries the structured pricing fields introduced in P1, including:

- Published price classification: `FREE`, `PAID`, or `UNKNOWN`.
- Documented free-tier availability: `AVAILABLE`, `NOT_AVAILABLE`, or `UNKNOWN`, with qualification, source URL, timestamp, and confidence.
- Input/output and auxiliary modality rates, units, pricing mode, currency, qualifications, and effective dates.
- Full source pricing details, including auxiliary and future/unknown dimensions.

These are distinct evidence dimensions. A positive paid rate does not erase a separately documented free tier. Zero or missing prices do not prove a free tier. Stale or ambiguous pricing is not Free. OpenRouter's `:free` variants and the dynamic `openrouter/free` route have explicit free-route evidence; an arbitrary $0 catalog record does not automatically qualify.

The Registry's source JSON and the normalized picker/cache projection serve different purposes: source JSON preserves provenance; the normalized projection supports deterministic filtering and dispatch policy. Do not treat a picker label as a replacement for source evidence.

## 5. Entitlement, effective tier, and consent

Provider/account entitlement is not a provider catalog fact and must not be folded into a shared model record. Runtime entitlement evidence is provider/account/credential scoped and freshness checked. Effective tier resolution combines documented provider tiers with current verified account evidence. Paid usage consent is a separate user decision, defaults off, and is not implied by authentication or entitlement.

- **Gemini:** paid access requires the applicable verified Google Cloud project/billing/API evidence; API-key authentication alone is insufficient. Free routing on the shared Gemini endpoint requires fresh evidence that project billing is disabled.
- **OpenRouter:** authenticated key metadata supplies quota and key/budget facts where exposed. The ordinary key endpoint does not establish paid-model entitlement; exact-model access is checked independently. A fresh, validated free-model daily quota is enforced, and its observation expires independently after 24 hours.
- **Dispatch:** the selected tier, entitlement evidence, credential fingerprint and paid-consent state are revalidated at the shared preflight/adapter boundary. Free requests must not silently fall back to Paid.

No entitlement probe performs inference or incurs model charges.

## 6. Resolver history and retention

Resolver snapshots preserve raw compressed provider responses and normalized observations. Observation versions are immutable and reference their source snapshot. Changes retain previous/observed values, presence flags, evidence, timestamps, and review/research status. Disappeared models remain in the Registry and are represented through presence state; they are not deleted or silently replaced.

The current resolver state is append-oriented and has no approved evidence-pruning/compaction policy. Do not delete historical snapshots, evidence, or source artifacts as part of pricing reconciliation. Any future archive/retention policy requires a separate auditable design and owner review.

## 7. Migration and compatibility

The existing Registry Proto schema is unchanged by P6. No new field number, schema version, migration ID, destructive rewrite, or Registry seed migration is introduced. P1's Cloud catalog cache schema version 4 handles the normalized pricing/free-tier evidence fields; older cache entries default the new free-tier dimension to UNKNOWN rather than being inferred as free. The canonical Registry continues to retain original source pricing JSON and evidence.

Any future Proto change must use a new field number, preserve unknown/older data, define a versioned and recoverable migration, and add serialization/migration regression coverage. Never reuse a retired field number or use null/empty as an implicit negative/zero state.

## 8. Provider limitations and acceptance caveats

- Gemini unauthenticated catalog access is not a substitute for the owner-approved Google Cloud OAuth/IAM setup. The P2 owner-side setup remains outstanding; Gallery must not claim verified Gemini project billing entitlement without it.
- OpenRouter's ordinary API-key metadata cannot reveal account-level plugin `Prevent overrides` configuration. A forced billable plugin or PDF parser may override Gallery's request-level disable/selection. The owner must inspect these account settings before claiming a universal zero-cost guarantee.
- OpenRouter Paid remains fail-closed until positive paid-tier and exact-model evidence is available; purchased credits or key authentication alone do not establish it.
- The `openrouter/free` dynamic router is intentionally text-chat-only in Gallery. It is not advertised as Agent/tool, image, audio, or video capable merely because the upstream router may select models with broader modalities.

## 9. Gallery interface eligibility and operation contract

The shared Cloud Picker is interface-agnostic. The originating Gallery task supplies an eligibility predicate, and the Picker receives only models that pass it. The Picker UI, filter order, and control set remain shared.

The capability facets are Analysis, Editing, Generation, and Embedding. The Embedding facet is visible in the shared Picker, but a model appears under it only when the exact provider/model embedding operation has a verified provider route and complete tested Gallery adapter. Catalog modality claims alone do not establish usable embedding support.

| Gallery interface | Required verified operations |
|---|---|
| AI Chat | Text conversation |
| Agent Chat | Text conversation plus exact-model function/tool-calling evidence and a complete tested tool adapter |
| Ask Image | At least one verified image operation: understanding, editing, or generation |
| Audio Scribe | At least one verified audio operation: transcription, editing, or generation |
| Video Moment | At least one verified video operation: analysis, editing, or generation |

For each qualifying media operation, provider support, exact-model capability evidence, and a complete tested Gallery adapter must all be verified. Media-interface eligibility is an OR across the relevant operation set, not a hard-coded analysis-only requirement. A model need not also advertise text-only conversation if its supported media operation can consume the prompt or attachment directly.

For prompt-only turns, the Cloud composer offers text conversation when supported and any verified media-generation operation through the existing Operation selector. For media attachments, it derives operation choices from the selected exact model's verified Gallery operations:
- If exactly one operation supports the attached modality, Gallery selects it automatically.
- If multiple operations are supported, the user must explicitly choose one.
- If no operation is verified, the UI does not offer an unsupported selectable operation and dispatch is rejected.
- Mixed attachment modalities are rejected unless a future adapter contract explicitly verifies a combined operation.

Video Moment's current Cloud route exposes verified video operations through a Cloud chat screen launched from Video Moment; the Local and Cloud Video Moment surfaces are not yet visually identical. This does not imply that the Local Video Moment vector index or `SemanticRetrievalService` has been migrated to Cloud embeddings. Cloud embedding discovery, provider embedding adapters, indexing, and retrieval parity remain a separate architecture/workstream.

Audio Scribe Local and Cloud share the same task-specific empty state and Gallery composer primitives. Local Audio Scribe exposes the existing image and audio attachment actions; Cloud Audio Scribe exposes the modalities supported by the selected exact model.

### Exact semantic-operation evidence

The generic Registry `field_evidence_json` map carries operation-specific evidence under the stable key
`operation:<stable-operation-id>` (for example, `operation:image-ocr` or
`operation:audio-speaker-diarization`). This is deliberately separate from input/output modality
evidence and provider endpoint evidence.

A model-operation claim is accepted only when:
- the field belongs to the exact canonical model ID;
- the field has a high-confidence, explicit positive status (`VERIFIED`,
  `INDEPENDENTLY_VERIFIED`, `EXACT_MODEL_DOCUMENTATION`, or `EXACT_MODEL_DOC`) or an explicit
  negative status (`UNSUPPORTED`, `NOT_SUPPORTED`, `EXPLICITLY_UNSUPPORTED`); pricing/catalog
  status labels are not accepted as semantic-operation evidence;
- one or more source references are retained;
- the field has a valid positive observation timestamp no more than 180 days old.

Missing, inferred, generic, conflicting, stale, future-dated, or source-less evidence remains
`UNKNOWN`. An image/audio/video modality pair must never be expanded into individual semantic
claims such as OCR, object detection, segmentation, diarization, or editing. Operation evidence
describes what the exact model can do; route evidence separately describes how the provider exposes
it; adapter evidence separately describes Gallery's tested implementation.

## 10. P7 validation boundary

P7 changes interface routing, Picker eligibility, media operation selection, and Audio Scribe shared UI. Regression coverage was added for all five interface mappings, exact OpenRouter video eligibility, text-plus-media requirements, and single-versus-multiple attachment operation selection.

No JVM/instrumented tests, compilation, Gradle builds, workflows, APK assembly, device checks, live provider requests, or paid inference have been run. Visual parity and provider/device acceptance remain pending for the consolidated validation phase and require the owner's explicit go-ahead.
