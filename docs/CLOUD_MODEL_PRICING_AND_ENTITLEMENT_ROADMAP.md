# Cloud Model Pricing, Entitlement & Interface Eligibility Roadmap

**Current status:** P1–P6 pricing/entitlement source work is complete. P7 interface integration is implemented at source level; consolidated validation and visual acceptance remain pending. P7 CAP-0 static source audit, CAP-1 operation taxonomy/contracts, and CAP-2 support-record contracts/bridge are complete at source level. CAP-3A through CAP-3G source slices are committed; CAP-3G remains in progress and unaccepted. Its source now includes dedicated Gemini/OpenRouter embedding transports, the separate paginated OpenRouter embedding catalog, typed vector parsing, offline HTTP/catalog test seams, Gemini multimodal constraints and exact-model evidence, Retry-After handling, Free-pricing safeguards, and an Android HEIC/MP4/PDF/audio media-preparation helper. The helper is not wired into production indexing/request flow. Runtime acceptance remains pending. Picker integration, Cloud Video Moment indexing/retrieval, and CAP-4 through CAP-6 remain follow-on work.

- **Current branch:** [`feature/cloud-interface-parity-p7`](https://github.com/bv9522/gallery/tree/feature/cloud-interface-parity-p7)
- **P7 base:** P6 commit `bee62fa7f771b9d2ea2ca516b00f36131c89b188`
- **Validation boundary:** no build, test, workflow, APK, device, live provider request, or paid inference has been run. Build only after the remaining implementation work is complete and the user authorizes the consolidated validation phase.
- **Historical detail:** `docs/archive/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_HISTORY.md`
- **Canonical Registry/API contract:** `docs/CLOUD_MODEL_PRICING_AND_ENTITLEMENT_SCHEMA.md`

This document is the concise current source of truth. The archive preserves the earlier detailed slice-by-slice ledger and previous roadmap addenda.

## 1. Problem and end-to-end design

A provider catalog entry is not proof that a model is free, accessible to the current account, usable for a particular Gallery interface, or safe to dispatch.

Gallery therefore evaluates five separate stages:

1. **Registry evidence:** establish exact model identity, operation capabilities, published pricing, free-tier evidence, provenance, and freshness.
2. **Account entitlement:** verify provider/project access independently from catalog presence and API-key authentication.
3. **Interface eligibility:** require the operation contract for the current Gallery interface and a complete, tested Gallery adapter.
4. **Picker presentation:** show only models eligible for the originating interface, then apply the shared Availability → Pricing → Capabilities filters.
5. **Dispatch preflight:** re-check exact model operation, credentials, account access, consent, effective tier, and provider safeguards immediately before dispatch.

Picker eligibility is not permission to spend. Dispatch remains authoritative and fails closed when required evidence is missing, stale, conflicting, or unknown.

## 2. P1–P6 pricing and entitlement implementation

| Slice | Responsibility | Current source status |
|---|---|---|
| **P1 — Pricing evidence and Registry** | Separate published pricing from free-tier evidence; retain field provenance and freshness; project Registry facts into the Picker. | Implemented. Registry pricing freshness uses the source `research_as_of` date when field timestamps are absent; catalog capture remains a separate observation. |
| **P2 — Account entitlement** | Verify provider/project access, Gemini billing state, API-key restrictions, and least-privilege authorization. | Implemented. Gemini uses LookupKey → GetKey → Billing → Service Usage checks. Required read-only scopes are `cloud-platform.read-only` and `cloud-billing.readonly`. |
| **P3 — Effective tier and dispatch** | Combine published price, current account evidence, consent, and operation requirements at dispatch. | Implemented at source level. Authentication alone never implies paid access; unknown evidence does not authorize a tier. |
| **P4 — Picker filters** | Present the consistent filter order and user-facing choices. | Implemented. Availability → Pricing → Capabilities; Pricing contains Free and Paid only. Capability groups are Analysis, Editing, Generation, and Embedding. No Unknown/All pricing option and no Series filter. |
| **P5 — OpenRouter Free safeguards** | Verify Free quota and prevent known fallback/add-on paths from introducing billable usage. | Implemented at source level. Stale or missing relevant price/quota evidence fails closed. OpenRouter Paid remains blocked without positive entitlement evidence. |
| **P6 — Audit, state, and documentation** | Close cross-slice source defects, document contracts, and retain Picker provider selection. | Implemented at source level. Provider selection is held by the Picker navigation-scoped state holder. |

### Pricing and entitlement policy

- Published price and free-tier availability are separate facts.
- Stale or unknown pricing is never reclassified as Free.
- Account authentication is not proof of paid or free-tier entitlement.
- Paid usage consent is independent of account access.
- Gemini Free requires fresh authoritative project-billing-disabled evidence.
- OpenRouter Free quota is account-specific, freshness-bounded, and checked before dispatch.
- OpenRouter Free requests disable provider fallback and known billable add-ons, apply supported zero-price ceilings, and validate relevant auxiliary pricing dimensions.
- OpenRouter Paid remains fail-closed until positive provider/account and exact-model evidence is available.
- Account-level OpenRouter plugin overrides and PDF-parser settings cannot currently be verified through ordinary key metadata. Gallery must not claim a universal $0 guarantee until those settings are confirmed.

## 3. Interface eligibility contract

The same Cloud Picker UI is reused. Its caller supplies the interface-eligible model set; the Picker itself does not contain interface-specific presentation or controls.

| Gallery interface | Required verified operations |
|---|---|
| AI Chat | Text conversation |
| Agent Chat | Text conversation + exact-model function/tool calling + tested tool adapter |
| Ask Image | At least one verified image operation: understanding, editing, or generation |
| Audio Scribe | At least one verified audio operation: transcription, editing, or generation |
| Video Moment | At least one verified video operation: analysis, editing, or generation |

Media-interface eligibility is broad: any relevant operation qualifies only when exact-model capability evidence, provider route support, and a complete tested Gallery adapter all pass. A model is not excluded merely because it lacks one particular analysis operation.

The shared composer routes prompt-only requests through text conversation when supported and exposes supported media-generation operations through the existing Operation selector. When media is attached, choices are restricted to verified operations that accept that input modality. If a model supports only attachment-based analysis/editing, Gallery requires the relevant attachment before dispatch; it does not silently substitute text conversation.

## 4. P7 — Cross-interface integration

### A. Image attachment operation selection — source implementation committed

- The Cloud composer derives operation choices only from verified, complete, tested operations for the selected exact model.
- When exactly one operation supports the attached modality, Gallery selects it automatically. This prevents a valid image attachment from remaining stuck on the unrelated default text operation.
- When multiple attachment operations are supported and no valid operation is already selected, the user must choose one; Gallery never guesses. Prompt-only text and media-generation choices are exposed through the same existing selector.
- When no verified operation exists, the operation control remains disabled and dispatch is blocked with an explanatory message.
- Local Audio Scribe now exposes the existing image-attachment menu actions as well as its audio actions. Cloud Audio Scribe exposes image attachments only for models with a verified image-input operation.
- Regression coverage was added for single-operation auto-selection, explicit choice when multiple operations exist, and unsupported media.

### B. OpenRouter models in Video Moment — source implementation committed

- Video Moment now maps to the `VIDEO_MOMENT` Cloud interface and accepts any verified, adapter-backed video operation (analysis, editing, or generation).
- The shared Picker receives a Video Moment eligibility predicate, so it displays only models with exact-model video capability and a complete tested adapter. OpenRouter models are no longer rejected by a blanket interface guard.
- The existing Cloud video route now opens with the Video Moment task identity and can use verified video operations supported by the selected model.
- Regression coverage was added for an exact-evidence OpenRouter video model and for accepting a media-capable interface even when a model does not also advertise text-only chat.

**Scope clarification:** this exposes the Cloud video-operation path through the existing Cloud chat route, which is currently a Cloud chat analysis surface launched from Video Moment—not yet a visually identical Local/Cloud Video Moment screen. It does not replace the Local Video Moment `SemanticRetrievalService`, nor does it complete Cloud embedding/indexing/retrieval parity. The broader shared embedding/index contract and Cloud indexing pipeline remain a separate follow-up; native video analysis is an additional Cloud capability, not a claim that the local retrieval pipeline has been migrated.

### C. Audio Scribe Local/Cloud parity — source implementation committed; visual acceptance pending

- Local and Cloud Audio Scribe share the same task-specific empty-state composable and resource strings.
- The Cloud header now follows the Local task-header structure, including the task icon and label.
- Both paths use Gallery's shared composer primitives and the shared audio recorder component.
- Local Audio Scribe now exposes the existing image and audio attachment actions. Cloud Audio Scribe exposes the modalities verified for the selected model.
- Both paths retain the Audio Scribe task identity and its task-specific placeholder/empty-state content.

The code paths are aligned, but visual parity must still be confirmed on-device during the consolidated acceptance phase. No visual/device result is claimed here.

## 5. P7 — Model capability and adapter completeness workstream (planned)

### Objective and architectural decision

Gallery must not artificially limit a model to the narrow operation set of the originating Local model or chat interface. The interface establishes the media context; the selected exact model's native capabilities and callable tools determine what it can do. The provider exposes the execution path, and Gallery's adapter transports and dispatches requests/results through that path.

**The model performs native inference and makes task decisions. The adapter is not the intelligence engine.** The adapter is the provider-specific communication and execution bridge: it constructs requests, selects the appropriate provider API surface, serializes media and parameters, parses responses, and routes any Gallery-hosted tool calls. Some operations are native provider/model capabilities; others are callable tools executed by Gallery or an external service. Do not force native capabilities into artificial tool calls.

There is no model-to-adapter negotiation. Gallery resolves capability availability before the model request and exposes the verified native modalities/operation routes and callable tools. The model then chooses among the capabilities it receives. The adapter executes the selected provider route or tool call.

### Capability representation

- Maintain individual, precise operation identifiers rather than relying on broad Analysis, Editing, and Generation booleans. Those broad families remain useful for Picker grouping and reporting, but they must not be treated as proof that every operation in a family is supported.
- Represent operations in a versioned, extensible registry with media domain, family, operation ID, input contract, output contract, execution kind, and any required parameters or constraints.
- Examples of operation IDs include image description, image OCR, object detection, segmentation, embedding generation, image generation, inpainting, outpainting, background removal, upscaling, audio transcription, speaker diarization, speech generation, sound-event detection, video summarization, scene detection, object tracking, video generation, and frame interpolation. This is an initial taxonomy, not a claim that every operation is currently implemented or that every general-purpose model supports it.
- Keep individual support records for the exact model, provider route, and Gallery adapter implementation. Do not infer one layer's support from another.
- Support explicit evidence/status values such as verified, unsupported, unknown, not implemented, temporarily unavailable, and entitlement blocked. Missing evidence is not a negative capability fact; an adapter implementation gap is not a model limitation.
- Capability families remain presentation metadata. Existing Picker facets Analysis, Editing, Generation, and Embedding can group operations, but operation-level evidence is authoritative.

### Execution model

1. **Model capability evidence:** derive what the exact model is documented or observed to support, including input/output modalities, native tasks, tool/function calling, and relevant endpoint constraints.
2. **Provider route evidence:** identify which provider endpoint/API surface exposes each operation for that exact model, including request/response shape, streaming, media transport, limits, and provider-specific parameters.
3. **Gallery adapter implementation:** map the provider route to a concrete adapter implementation and verify request construction, media serialization, response parsing, errors, cancellation/timeouts, and output delivery.
4. **Effective availability:** Gallery enables an operation only when model capability, provider route, adapter implementation, required input/output contract, and account/entitlement preflight all permit it.
5. **Exposure:** expose native capabilities through the correct provider request/endpoint path and expose callable tools through the existing tool/function mechanism. Do not expose unsupported tools or advertise unimplemented native routes.
6. **Model decision and execution:** the model chooses an appropriate exposed capability. Gallery routes native model requests through the adapter and executes Gallery-hosted tools when called; results are returned in the provider/model's supported interaction format.
7. **Runtime enforcement:** validate arguments, attachment modalities, operation constraints, entitlement, and response type at dispatch. Fail clearly rather than silently downgrading to a different operation.

### Catalogue governance and completeness

The catalogue is an evidence-driven, extensible ontology—not a closed list guessed in advance. See [`docs/CLOUD_OPERATION_CATALOGUE_GOVERNANCE.md`](CLOUD_OPERATION_CATALOGUE_GOVERNANCE.md) for admission criteria, operation granularity, typed contract requirements, evidence lifecycle, and change control. CAP-3 inventories provider route surfaces; CAP-4 reconciles exact-model capabilities and provider documentation against catalogue entries, proposes missing operation IDs, and records explicit unsupported/unknown states. No model or endpoint is assumed to support every operation merely because it accepts the same modality.

### Implementation slices and order

| Slice | Work | Deliverable / exit condition |
|---|---|---|
| **CAP-0 — Source audit and inventory** | **Complete (static source audit).** Inspected Registry/projections, `CloudOperations`, capability discovery, OpenRouter/Gemini provider routes and concrete inference sources, normalized inference contracts, interface routing, and test-coverage declarations. | Audit report: [`docs/CLOUD_MEDIA_CAPABILITY_ADAPTER_AUDIT.md`](CLOUD_MEDIA_CAPABILITY_ADAPTER_AUDIT.md). Key findings: the current enum is coarse and incomplete; modality evidence cannot prove semantic operations; native media outputs are not represented by `CloudInferenceResult`; concrete transports are primarily chat-shaped; Gemini generation/editing/embedding routes are declared without Gallery adapter implementations; OpenRouter is largely Chat Completions-only and has no Gallery embeddings adapter; provider/adapter registries need route variants. No source behavior changed in CAP-0. |
| **CAP-1 — Operation taxonomy and contracts** | **Complete at source level.** Added a versioned provider-neutral operation catalogue with stable semantic IDs across text, image, audio, video, document, 3D, and spatial domains; typed input/output ports; native-provider versus callable-tool execution kinds; cardinality, format, and constraint metadata; and Picker-family mapping. Added provider-route identity as a separate concept. | `CloudOperationCatalogue.kt` defines catalogue v2 and its initial operation set. This is an extensible baseline, not an exhaustive list of all possible media operations and not evidence that any operation is currently executable. Existing `CloudOperation`/dispatch integration is intentionally retained for CAP-2 onward; no provider routes or adapter implementations were added in CAP-1. |
| **CAP-2 — Capability support records** | **Complete at source level.** Independent support records, exact operation evidence rules, conservative discovery bridge, route-variant support registry, and focused regression tests are committed. | `CloudCapabilitySupportRecords.kt` and `CloudCapabilitySupportBridge.kt`. CAP-4 owns population of exact-operation evidence for real model records and effective-set integration. |
| **CAP-3 — Adapter route coverage** | **In progress — CAP-3A through CAP-3G source slices committed; all new validation remains pending.** Semantic-ID-first discovery and a separate semantic dispatch resolver now evaluate exact operation evidence, provider route evidence, exact route-matched adapter coverage, credentials, account access, consent, and effective-tier safeguards. Continue production preflight integration and operation-specific inference dispatch; complete CAP-3G embedding transport acceptance and integration; then implement additional native route families and audit Gemini/OpenRouter operation coverage. | Multiple endpoints for one semantic operation coexist without overwrite; dispatch selects a route-specific adapter; each implemented route has request/response serialization, media transport, lifecycle/error handling, and focused tests. Missing routes remain explicit gaps. |
### CAP-3D — Enum-independent route-definition contracts (source-level committed)

- `ProviderOperationDefinition` and `GalleryAdapterContract` now accept a stable semantic operation ID without requiring a `CloudOperation` enum value. The legacy enum is retained only as an optional compatibility mapping for existing callers.
- Adapter test-coverage requirements are selected by semantic operation ID. Unknown/new IDs receive no inherited coverage and therefore cannot become dispatchable merely by declaring an implementation status.
- Provider and adapter registries continue to key by exact provider + semantic operation ID + route ID; semantic-only route definitions can now be registered and resolved without an enum placeholder.
- Added regression cases for semantic-only provider/adapter registration, semantic-ID coverage evaluation, and fail-closed dispatch for a partial adapter.
- This slice does not yet make the discovery engine, capability resolver, request serializer/parser, or preflight fully semantic-operation based. Existing legacy discovery callers remain bridged. No new native route is claimed implemented.
- Tests are committed but not executed under the standing validation deferral.

### CAP-3E — Semantic-ID-first discovery (source-level committed)

- Added `CloudSemanticOperationDiscovery` and a `CloudCapabilityDiscoveryEngine.discover(model, semanticOperationId, routeId)` overload. Catalogue operations can now be evaluated without inventing or adding a legacy enum member.
- Exact-model eligibility requires a fresh, high-confidence Registry field named `operation:<semantic-id>`. Generic modality overlap is deliberately insufficient to prove a semantic task.
- Provider route evaluation is exact-route-aware. Gemini checks its exact-model generation-method evidence where the route declares a method; OpenRouter validates fresh endpoint evidence, the selected API path, catalogue input/output ports, and compatible Chat Completions parameters where applicable.
- Adapter lookup is paired to the selected provider route ID. A unique provider route and a separately unique adapter are not combined unless their route IDs match exactly.
- Unknown catalogue IDs, missing/stale/conflicting evidence, absent provider routes, and incomplete/untested adapters fail closed. Runtime account eligibility remains a separate dispatch-time check.
- Added `CloudSemanticOperationDiscoveryTest.kt` for unknown-ID rejection and enum-independent semantic route/adapter resolution.
- This adds a semantic discovery path; it does not yet replace legacy discovery consumers, migrate `CloudOperationResolver`, or remove the serializer/parser preflight guard. No new provider route is declared executable.
- Tests are committed but not executed under the standing validation deferral.

### CAP-3F — Semantic operation dispatch resolver (source-level committed)

- Added `CloudSemanticOperationResolver` and a semantic result type independent of `CloudOperation`.
- The resolver binds discovery to the selected provider and exact model ID, retains and checks the exact discovered route ID against the adapter, requires verified model + provider evidence and a complete tested adapter, and applies credential, runtime account access, consent, effective-tier, paid-usage, and first-use acknowledgement gates.
- Added `CloudSemanticOperationResolverTest.kt` for enum-independent resolution and rejection when discovery belongs to a different exact model.
- This is a resolver contract, not yet the production inference-source preflight. Existing Gemini/OpenRouter inference sources still use legacy enum serializers/parsers and reject semantic IDs that do not match the legacy mapping before dispatch.
- Tests are committed but not executed under the standing validation deferral.

| **CAP-4 — Model capability discovery and effective set** | Populate exact-model operation evidence from authoritative model/provider metadata and documented endpoint behavior. Resolve the effective operation set from model + provider route + adapter + input/output contract + entitlement. Avoid speculative capability inference from names or broad modality labels. | Selected model receives a precise, explainable effective capability set. |
| **CAP-5 — Interface-independent exposure and dispatch** | Decouple media operation availability from Local Gemma task limitations and from interface-specific hard-coded operation subsets. Keep interface media context and attachment requirements, but allow every verified operation appropriate to that context. Route native operations natively and callable tools through tool dispatch. | Ask Image, Audio Scribe, and Video Moment do not artificially constrain capable Cloud models; Local Gemma remains limited to its actual capabilities. Existing controls are reused. |
| **CAP-6 — Regression and acceptance coverage** | Add operation taxonomy/contract tests, capability-resolution matrix tests, per-adapter request/response tests, native-vs-tool dispatch tests, unsupported/unknown/not-implemented state tests, mixed-modality and attachment tests, entitlement/preflight tests, and heterogeneous-model tests. Review all changes and update docs. | Demonstrate that richer Cloud models expose operations beyond Local Gemma where supported, while unsupported operations remain inaccessible. Consolidated build/workflow/device validation remains held until the user authorizes the end-of-work validation phase. |

### CAP-1 implementation notes

- Added `CloudOperationCatalogue.kt` with `CloudOperationCatalogue`, `CloudOperationDefinition`, `CloudOperationPort`, `CloudOperationConstraints`, `CloudMediaDomain`, `CloudOperationDataKind`, and `CloudOperationExecutionKind`.
- Catalogue version is explicitly `2`; IDs are stable lower-kebab-case semantic identifiers and duplicate IDs are rejected during construction.
- The initial catalogue covers text conversation/analysis/generation; image question answering, captioning, OCR, detection, segmentation, classification, keypoints, embeddings, generation, variation, editing, inpainting, outpainting, background removal, upscaling, restoration, and style transfer; audio transcription, translation, understanding, diarization, sound events, embeddings, generation, synthesis, editing, source separation, noise reduction, and music generation; video understanding, summarization, scene detection, tracking, frame extraction, transcription, generation, editing, interpolation, upscaling, and embeddings; document understanding/OCR/layout/embeddings; 3D generation/understanding/reconstruction/point-cloud processing; and spatial pose/scene/mapping operations.
- Two example Gallery-hosted callable-tool contracts are explicitly typed as tools, separate from native provider operations. They are taxonomy examples, not a claim that these tools are implemented or registered for model use.
- Inputs and outputs are typed by semantic data kind, optional modality, cardinality, and accepted format labels. Constraints provide a place for byte/duration limits, timestamp alignment, reference inputs, batching, streaming, and operation-specific parameter names.
- `CloudProviderRouteIdentity` separates semantic operation identity from provider endpoint/route variants, allowing multiple route variants to implement one operation without making endpoint names the operation IDs.
- CAP-1 deliberately does not replace the legacy `CloudOperation` enum or alter dispatch, Picker behavior, UI controls, capability evidence, or adapter availability. Migration and evidence mapping are handled by CAP-2 through CAP-5 after support-state semantics are defined.
- No build, test, workflow, APK, device, live provider, or paid inference validation was run. This is source-level implementation only.
- External taxonomy references are useful inputs, not a universal complete inventory: MPAI-TFA provides media data types/formats/attributes; ISO/IEC 23090-8 describes network-based media-processing interfaces and workflows; computer-vision task taxonomy work (prEN 18288) groups image/video analysis and generation tasks. These inform future catalogue expansion while Gallery retains its own stable operation contracts.

### CAP-2 implementation notes

- Added `CloudCapabilitySupportRecords.kt` with independent exact-model operation, provider-route, Gallery-adapter, and runtime-entitlement records.
- Added explicit states: `VERIFIED`, `UNSUPPORTED`, `UNKNOWN`, `NOT_IMPLEMENTED`, `TEMPORARILY_UNAVAILABLE`, and `ENTITLEMENT_BLOCKED`. Adapter implementation state is separate: `IMPLEMENTED`, `PARTIAL`, `NOT_IMPLEMENTED`, or `UNKNOWN`.
- Evidence retains source, description, observation time, optional validity deadline, and confidence. Verified model/route claims with absent or stale evidence resolve to `UNKNOWN`, not supported. Verified entitlement requires a current check timestamp.
- Adapter records distinguish concrete serializer/parser implementation from test evidence. A descriptor or declared test name is not enough: availability requires concrete implementation identifiers and recorded passing executed tests.
- Runtime entitlement remains separate from technical capability and adapter support. The resolver rejects mismatched exact model, provider, operation, or route identities.
- Added `CloudCapabilitySupportResolver`, a pure join/resolution layer that preserves per-layer states and reasons. It does not dispatch requests or infer capability from broad modalities.
- Added `CloudCapabilitySupportBridge.kt` to project the legacy discovery engine into the new records without merging the four evidence layers. It preserves exact provider/model/operation identity, records the concrete endpoint template as route identity, and carries serializer/parser/media/lifecycle descriptors into the adapter record.
- The bridge now requires an exact Registry field key `operation:<stable-operation-id>` for every exact-model semantic operation. A field must be high-confidence, source-backed, timestamped, and fresh (180-day maximum). Positive statuses are restricted to `VERIFIED`, `INDEPENDENTLY_VERIFIED`, `EXACT_MODEL_DOCUMENTATION`, and `EXACT_MODEL_DOC`; pricing/catalog labels cannot accidentally verify a semantic operation. Explicit negative statuses are handled separately. Missing, conflicting, stale, future-dated, generic modality, or unverified evidence remains `UNKNOWN`.
- The bridge intentionally downgrades legacy media modality-only claims. For example, IMAGE input + TEXT output does not become verified OCR, object detection, segmentation, or even a specific image-Q&A claim. The generic `fieldEvidence` map carries this evidence contract without a Proto schema migration; existing catalog rows still need curated operation-level evidence before those capabilities can be enabled.
- Static test declarations in `GalleryAdapterContract` are not converted into executed test evidence. The bridge leaves `testEvidence` empty; CAP-6 must attach actual run results with an exact operation scope before the resolver can return `AVAILABLE`.
- Evidence freshness now requires a positive observation timestamp; missing timestamps cannot keep a `VERIFIED` model/route claim alive. Adapter passing-test evidence must be both passing and scoped to the exact semantic operation. An adapter with missing test evidence is `UNKNOWN`, not incorrectly labelled `NOT_IMPLEMENTED`; an executed failing test is `NOT_IMPLEMENTED`.
- Added `CloudCapabilitySupportBridgeTest.kt` for exact operation evidence projection, media semantic downgrade, missing test evidence, failed test classification, and timestamp fail-closed behavior. Added `CloudCapabilitySupportRegistryTest.kt` for distinct route variants and exact-model route scoping. These tests are committed but not run.
- Added `CloudCapabilitySupportRegistry`, keyed by concrete provider route identity and route-specific adapter identity. It allows multiple endpoints for the same provider and semantic operation to coexist, supports generic or exact-model-pinned routes, and prevents an adapter for one route from being reused for another.
- The legacy `ProviderOperationRegistry` and `GalleryAdapterRegistry` are still keyed by provider + coarse legacy operation. The new registry establishes the CAP-2 route-variant contract, but CAP-3 must migrate executable adapter registration and dispatch onto it.
- **CAP-2 exit:** support-record types, timestamp/freshness rules, exact operation evidence contract, conservative legacy-discovery bridge, route-variant-aware support registry, and focused regression tests are committed at source level. The bridge is not yet the runtime eligibility authority; that integration belongs in CAP-4/CAP-5. CAP-4 will populate and curate exact operation-level evidence for real model records. Until then, the bridge returns `UNKNOWN` rather than promoting a model from modality-only facts.
- No build, test, workflow, APK, device, live provider, or paid inference validation was run. This is source-level implementation only.

### Adapter design rules

- A capability flag/switch may control whether an already implemented operation is available, but it must never pretend an unimplemented operation exists. The flag is configuration/evidence; the adapter implementation is the executable route.
- Prefer a data-driven operation registry and support records over a growing collection of unrelated hard-coded booleans. Individual operation IDs are authoritative; family/category labels are derived grouping metadata.
- Provider adapters must be able to route native multimodal requests and parse their native results, not only text chat and function calls.
- A model does not need to negotiate with an adapter. Gallery performs capability resolution before dispatch and exposes only verified executable routes/tools.
- Do not force native provider functionality through Gallery tool calls when the provider can execute it directly.
- Do not assume that every operation is a model-native function. Some capabilities may require Gallery-hosted tools, dedicated processing models, or external services; label the execution kind explicitly.
- Capability availability is exact-model and provider-route specific. Provider-wide or family-wide assumptions are insufficient.
- Do not claim universal support for every conceivable media operation. The architecture must be extensible; actual operations become available only when their execution path is implemented and verified.

### UI and control boundary

The existing interface and Picker controls should be reused. No button, menu item, selector, or other user-facing control may be added, removed, renamed, or repurposed without the user's explicit approval. This workstream is primarily capability metadata, adapter routing, model request construction, and dispatch. If the audit concludes that a new UI control is genuinely necessary, stop and request approval before changing it.

### Validation boundary

No builds, tests, GitHub Actions, APK assembly, device operations, live provider requests, or paid inference are authorized by this roadmap update. Implementation may proceed through repository source and documentation work; consolidated validation remains deferred until the implementation is complete and the user explicitly authorizes it.

### CAP-0 exit and next step

CAP-0 is complete as a static source audit. The audit report records the files inspected, existing architecture strengths, operation/route/adapter matrix, concrete end-to-end gaps, traced request flow, and implementation implications. **CAP-2 is complete at source level:** independent support records, the conservative discovery bridge, timestamped exact-operation evidence rules, a route-variant-aware support registry, and focused regression tests are committed. CAP-3 now owns migration of executable provider adapters onto route-specific identities; CAP-4 owns real-model operation-evidence curation and effective-set integration. CAP-1's catalogue is a semantic contract baseline; it does not claim adapter coverage. No tests or builds were run as part of CAP-0.

### CAP-3A — Route-specific registry migration (in progress)

- `ProviderOperationDefinition` and `GalleryAdapterContract` now carry stable semantic catalogue operation IDs and concrete `routeId` values. The legacy `CloudOperation` enum maps to catalogue IDs through one compatibility mapping; future granular operations can be addressed directly by string ID.
- `ProviderOperationRegistry` and `GalleryAdapterRegistry` are keyed by provider + semantic operation ID + route ID, so a second endpoint can coexist without replacing the first. Their current route-definition data classes still carry a legacy `CloudOperation` compatibility field; fully enum-independent route definitions remain a CAP-3 follow-up.
- Both registries expose route enumeration and exact route lookup by semantic operation ID. Existing `CloudOperation` lookups remain compatibility helpers; ambiguous two-argument lookups return `null` rather than guessing. New dispatch paths must pass an exact route ID when a model/provider has more than one candidate.
- `cloudOperationEndpoint` now has both a legacy-enum wrapper and a semantic-operation-ID overload. Both resolve the matching route-specific adapter and provider definition; existing default-route calls remain source-compatible.
- CAP-2 bridge route identity now follows the registered adapter/provider route ID instead of synthesizing an endpoint string, preserving route-to-adapter joins.
- Added `CloudProviderRouteRegistryTest.kt` for multiple provider routes, route-specific adapters, ambiguous-route rejection, and semantic catalogue-ID endpoint resolution independent of legacy enum lookup.
- Added `CloudOperationCatalogueCoverageTest.kt` to assert every legacy operation maps to a catalogue definition, embedding operations remain distinct, and all declared media domains have coverage.
- Added [`docs/CLOUD_PROVIDER_ROUTE_COVERAGE.md`](CLOUD_PROVIDER_ROUTE_COVERAGE.md), a source-level Gemini/OpenRouter route matrix that distinguishes adapter-present, route-declared-only, and no-route gaps.
- Added `text-embedding` to catalogue v2 and centralized the legacy `EMBEDDINGS` mapping on that stable semantic ID; this does not yet claim an executable embedding adapter.
- `CloudCapabilityDiscoveryEngine.discover` now accepts an optional exact route ID and evaluates provider evidence and adapter contracts against that same route. OpenRouter endpoint evidence is checked against the selected route path rather than assuming Chat Completions for every route.
- Inference requests now carry `semanticOperationId` and optional exact `routeId`, defaulting to the legacy enum's catalogue mapping for source compatibility. All four Gemini/OpenRouter streaming and non-streaming endpoint lookups now use the semantic ID and exact route ID when supplied.
- Preflight explicitly rejects a semantic ID that does not match the legacy operation's current serializer/parser contract. This prevents a request from selecting a new route while accidentally serializing a different legacy operation's payload. It is a deliberate fail-closed bridge, not yet support for executing arbitrary catalogue operations.
- Remaining CAP-3A work: replace enum-bound provider route and adapter contract definitions with enum-independent semantic contracts; migrate capability discovery, preflight, and payload serialization/parsing to those contracts; ensure exact route identity is used throughout, not only endpoint lookup.

### CAP-3C — Semantic request and route dispatch plumbing (source-level bridge committed)

- Added `semanticOperationId` and optional `routeId` to `CloudInferenceRequest`. Existing callers remain compatible because the semantic ID defaults to `operation.catalogueOperationId()`; exact route selection remains optional only for single-route operations.
- Updated Gemini and OpenRouter streaming and non-streaming inference sources to resolve endpoints by semantic operation ID and pass the request's exact route ID.
- Added a fail-closed preflight guard: until a semantic operation has a matching operation-specific serializer/parser and capability-resolution path, a semantic ID that differs from the legacy enum mapping is rejected before credentials/account checks or network dispatch. This avoids the dangerous condition where Gallery selects one operation's endpoint but serializes another operation's payload.
- The inference source still uses legacy enum branches for request serialization, response parsing, modality checks, and capability resolution. Therefore this is routing plumbing, not complete generic semantic-operation execution.
- No provider route or adapter has been newly declared executable by this slice. No UI controls changed. No build, test, workflow, APK, device, live provider, or paid inference validation was run.

### CAP-3B — Typed inference result artifacts (source-level contract committed)

- Extended `CloudInferenceResult` with backwards-compatible, empty-by-default collections for typed media artifacts, embedding vectors, and structured outputs. Existing text/tool-call callers retain their previous behavior and constructor defaults.
- Added typed image, audio, video, document, and 3D artifact records. Each binary/reference artifact validates its MIME type and requires either inline bytes or an opaque URI reference; available media metadata (dimensions, duration, sample rate, channels, frame rate, file name, page count, vertex/face counts) is validated.
- Added a distinct numeric embedding-vector record with model identity, dimension consistency, and finite-value validation. Added typed structured JSON output for results such as bounding boxes, segmentation masks, keypoints, transcripts, and pose data using the catalogue's `CloudOperationDataKind`.
- Added `CloudInferenceArtifactTest.kt` for backwards-compatible empty defaults, media metadata retention, embeddings, and structured results. Tests are committed but not executed.
- This is a result-contract foundation only. Gemini/OpenRouter response parsers do not yet populate these artifacts; no native generation/editing/embedding route is thereby claimed as implemented. Provider-specific response parsing, binary download/transport, async lifecycle, and artifact persistence remain CAP-3 work.
- No UI controls changed. No build, test, workflow, APK, device, live provider, or paid inference validation was run.

### CAP-3G — Dedicated embedding inference path (source implementation in progress; acceptance pending)

- Added `CloudEmbeddingInferenceContract.kt` with a dedicated `CloudEmbeddingInferenceSource`, typed text/inline-media inputs, embedding-specific request/result contracts, explicit semantic IDs for text/image/audio/video/document embedding, finite/dimension-validated vectors, and bounded transient retry. Embedding calls are not represented as chat messages and never use Chat Completions/GenerateContent chat serializers.
- Added `CloudEmbeddingInferenceSources.kt` with native HTTP transports:
  - **Gemini Developer API:** `POST /v1beta/models/{model}:embedContent`, Gemini-specific `content.parts` serialization, typed single/batch vector parsing, request ID and retry-after capture.
  - **OpenRouter:** `POST /api/v1/embeddings`, documented text string-batch and HTTPS remote-image content shapes, typed vector parsing ordered by response index, usage parsing, and provider fallback disabled on Free routes. Inline image bytes are rejected until a provider-supported upload/reference transport exists.
- Embedding dispatch runs semantic-ID-first discovery and `CloudSemanticOperationResolver` before HTTP. It rechecks the configured credential, exact-model account access, selected credential fingerprint, effective tier, paid usage consent, first-use acknowledgement, and OpenRouter Free auxiliary pricing. Embedding routes are currently marked `IMPLEMENTED_NOT_FULLY_TESTED` (text) or `PARTIALLY_IMPLEMENTED` (additional media operations); they cannot dispatch until their exact adapter coverage is accepted.
- Added exact provider route registrations:
  - Gemini `text-embedding` via `embedContent`, plus separate semantic routes for image/audio/video/document embedding. Those media routes require fresh exact-model `models.list` method evidence plus the official Embedding 2 modality contract; modality overlap alone is insufficient.
  - OpenRouter `text-embedding` and `image-embedding` via `/api/v1/embeddings`. OpenRouter's semantic route discovery now recognizes image embedding on that endpoint.
- Added `CloudEmbeddingModelCatalogRepository.kt` for the dedicated `GET /api/v1/embeddings/models` endpoint. It produces a separate embedding-model snapshot rather than trying to derive embeddings from the normal chat catalog. It validates pagination totals, duplicate IDs, exact endpoint, typed modalities, and pricing provenance; it discards incomplete snapshots and rechecks the credential before returning. Its `toCloudModel()` projection creates exact-model `operation:text-embedding` and (only when advertised) `operation:image-embedding` evidence, while keeping adapter eligibility false until the adapter is accepted.
- Free-tier safeguard refinement: OpenRouter's embedding endpoint documentation does not document the Chat Completions `provider.max_price` object. Gallery therefore does not send that unverified field on embeddings. It disables provider fallback, requires fresh exact-model zero-cost evidence, and the auxiliary pricing guard now blocks nonzero/unverified embedding, image, and per-request charges. For image embeddings, an explicit image-rate observation is required; a missing image-rate field is not treated as zero.
- Provider-specific semantics are enforced: OpenRouter's initial text serializer accepts text batches, while its partial image route accepts only HTTPS remote image URLs; local inline image bytes are rejected until an upload/reference transport exists; Gemini's `gemini-embedding-001` may use taskType/title, while `gemini-embedding-2` rejects those options and uses task instructions in input text. Gemini media routes are not considered supported until exact-model Registry operation evidence is present.
- Tests added/expanded:
  - `CloudEmbeddingInferenceContractTest.kt`: provider-specific input shapes, text batching, media rejection, Gemini model-specific task options, vector parsing, and semantic validation.
  - `CloudEmbeddingInferenceTransportTest.kt`: route declarations and fail-closed adapter acceptance status.
  - `CloudEmbeddingModelCatalogRepositoryTest.kt`: dedicated catalog parsing, pricing, modalities, exact semantic evidence projection, and route validation.
  - `CloudEmbeddingInferenceRetryTest.kt`: transient server retry, no retry for authentication failure, and cancellation propagation.
  - `OpenRouterFreePricingGuardTest.kt`: image/per-request charge rejection for Free embedding operations.
  - These tests are committed but **not executed**. The adapters deliberately remain unaccepted until transport tests have actually run and passed.
- Official protocol evidence:
  - [OpenRouter Embeddings API](https://openrouter.ai/docs/api_reference/embeddings) documents text batches, multimodal image content, provider routing, no streaming, and the separate [embedding model catalog](https://openrouter.ai/docs/api/api-reference/embeddings/list-all-embeddings-models).
  - [Gemini API Embeddings](https://ai.google.dev/gemini-api/docs/embeddings) documents `embedContent`, multimodal Gemini Embedding 2 inputs, and the model-specific distinction that Embedding 2 uses prompt task instructions rather than the Embedding 1 `taskType` field.
- Gemini Embedding 2 protocol hardening: the request serializer now enforces the provider's documented per-modality constraints before dispatch: PNG/JPEG only and at most six images; MP3/WAV audio with required duration metadata and a 180-second ceiling; MP4/MOV video with required duration metadata and a 120-second ceiling; exactly one PDF with required page-count metadata and a six-page ceiling; and output dimensions in the documented 128–3072 range. Multimodal operations are explicitly restricted to the exact `gemini-embedding-2` model ID. The shared 8,192-token limit is not yet enforceable as a reliable pre-dispatch hard cap. Official Gemini Embedding 2 documentation says excess input is silently truncated; countTokens must not be treated as a guaranteed upper bound for mixed multimodal embedding. Gallery must not guess token counts from characters or claim complete-input preservation without a verified counting strategy.
- Embedding response validation was tightened: OpenRouter response indexes must be present, nonnegative, unique, and contiguous; Gemini batch entries must all be valid objects; and both HTTP transports reject a response whose vector count does not match the request's expected batch cardinality. These checks prevent silently accepting partial vectors.
- Remaining within CAP-3G: execute and accept the committed text and Gemini multimodal transport/catalog tests; execute and accept the committed Gemini multimodal transport tests; implement a documented local-media upload/reference path before enabling OpenRouter image embeddings; complete and integrate Android media preparation for HEIC/HEIF, MP4, audio duration, and PDF page-count metadata into a production embedding request/indexing workflow; and establish a reliable strategy for the shared 8,192-token limit without assuming countTokens is a guaranteed upper bound. Fresh exact-model Gemini method evidence is sourced from the current `models.list` method set plus the official Embedding 2 modality documentation, not a synthetic Registry row. The official OpenRouter embeddings examples document remote image URLs, but do not establish that a Chat Completions/Responses base64 image format is valid on the embeddings endpoint; Gallery therefore continues to reject inline bytes. These are not inferred from modality overlap. The OpenRouter catalog-to-Picker integration is tracked under CAP-4, and Cloud Video Moment indexing/retrieval is tracked under the Video Moment integration workstream after the embedding contract is accepted. No live provider request has been made.
- No UI controls changed. No build, test, workflow, APK, device, live provider, or paid inference validation was run.


## 6. Provider and owner-side limitations

1. **Gemini project verification:** owner-side Google Cloud OAuth consent and IAM setup are required. The authorizing identity needs read-only API Keys Lookup/GetKey, Cloud Billing project-info, and Service Usage permissions.
2. **OpenRouter Free controls:** owner-side confirmation of account-level `Prevent overrides` and PDF-parser configuration remains necessary.
3. **OpenRouter Paid:** remains blocked until positive paid-tier and exact-model account evidence exists.
4. **Video Moment embeddings:** dedicated provider transports and the separate OpenRouter embedding catalog now exist at source level, but model-selection integration, exact-model operation evidence, and Cloud-backed indexing/retrieval remain outstanding.

## 7. Validation and acceptance gates

**Not run:** JVM tests, instrumented tests, compilation, Gradle builds, GitHub Actions, APK assembly, device inspection, live provider calls, or paid inference.

The committed tests cover the new source-level contracts, including CAP-3A route-variant registry behavior, but remain unexecuted. Acceptance still requires:

1. Consolidated test and compile/build validation after the implementation work is complete.
2. GitHub Actions validation.
3. Owner-side Gemini and OpenRouter setup checks.
4. Visual inspection of AI Chat image operation selection, Video Moment OpenRouter model selection and video dispatch, and Audio Scribe Local/Cloud parity.
5. No paid inference unless separately and explicitly authorized.

## 8. UI control audit

No buttons or controls were added, removed, renamed, or repurposed by the P7 source work. The existing Local Audio Scribe add-content menu now exposes its already-existing image actions because image attachment support was part of the requested fix. The Cloud Picker remains the same shared component; only its supplied eligible model set varies by interface.

## 9. Change summary

P7 source changes on `feature/cloud-interface-parity-p7` cover:

- `CloudOperations.kt` — defines the broad image/audio/video operation sets and restores Embedding as a first-class capability group.
- `CloudCapabilityDiscovery.kt` — removes the blanket two-interface restriction and accepts any verified, adapter-backed operation in the relevant media group.
- `CloudChatScreen.kt` — maps all five tasks, selects attachment/prompt operations safely, and aligns the Audio Scribe empty state and task header.
- `CloudModelPickerScreen.kt` and `GalleryNavGraph.kt` — pass interface-eligible model sets into the shared Picker.
- `CloudModelPickerFilters.kt` — exposes the Analysis, Editing, Generation, and Embedding capability facets.
- `LlmChatScreen.kt` and new `AudioScribeEmptyState.kt` — share Audio Scribe empty-state UI and enable existing Local image attachment actions.
- `CloudCapabilityDiscoveryTest.kt`, `CloudChatScreenCapabilityTest.kt`, and `CloudModelPickerFiltersTest.kt` — add interface, media operation, prompt-generation, video, and Embedding-filter regression coverage.

P7's existing source changes are committed, not build- or device-accepted. The capability/adapter completeness workstream in Section 5 is planned and not yet implemented. Keep the validation hold until the user explicitly authorizes the consolidated build phase.


### CAP-3G — HTTP transport test seam and wire-contract coverage (source committed; execution pending)

- Extracted internal HTTP-only transport functions for Gemini `embedContent` and OpenRouter `/embeddings`. Production sources still run the complete semantic/model/route/adapter/credential/account/consent/effective-tier preflight before calling these functions. Tests can now exercise the real Ktor request/response path offline without weakening production gates.
- Added MockEngine round-trip test source for Gemini authenticated request serialization, vector parsing, and provider request-ID capture.
- Added MockEngine round-trip test source for OpenRouter authenticated request serialization, Free-route fallback disabling, indexed vector ordering, usage parsing, and provider request-ID capture.
- Added an OpenRouter HTTP 429 test asserting status, Retry-After, request ID, and provider-body sanitization.
- Registered the round-trip tests as required adapter coverage in addition to existing fail-closed preflight tests. Adapter status remains `IMPLEMENTED_NOT_FULLY_TESTED`; the tests have not been executed, so no acceptance claim is made.
- No live provider calls, builds, tests, workflows, APKs, or device operations were run.


### CAP-3 cross-cutting resilience — Retry-After normalization (source committed; execution pending)

- General inference and dedicated embedding HTTP paths now share `parseCloudRetryAfterSeconds`, which accepts both integer delta-seconds and RFC 1123 HTTP-date values. Past dates become zero; malformed values fall back to the bounded local retry policy.
- Added deterministic unit-test source for delta-seconds, HTTP-date, past-date, and malformed-header cases.
- This does not add a global provider concurrency limiter, quota coordinator, or idempotency/deduplication layer. Those are still open resilience questions; 429/503 remain possible when the provider is throttling or unavailable.


### CAP-3G — dedicated catalog pagination and failure-boundary coverage (source committed; execution pending)

- OpenRouter embedding catalog HTTP failures now use the shared Retry-After parser, including HTTP-date form, and retain provider request IDs while returning sanitized Gallery messages.
- Added MockEngine source coverage for a complete 501-row, two-page catalog snapshot, exact offset progression, and credential recheck before publication.
- Added a catalog HTTP 429 case proving retry metadata/request ID are retained and raw provider diagnostics are not exposed.
- The dedicated catalog remains separate from the standard chat catalog. The projection contract is in place, but wiring it into user-visible model selection is intentionally deferred to CAP-4 so embedding-only models cannot accidentally enter chat Picker candidates.


### CAP-3G — Android multimodal media preparation (source committed; workflow integration pending)

- Added `CloudEmbeddingMediaPreparer` as an Android-side preparation boundary for Gemini Embedding 2:
  - JPEG and PNG inputs are passed through unchanged.
  - HEIC/HEIF still images are decoded with Android `ImageDecoder` and re-encoded as JPEG in memory. The original content URI/file is never modified. Animated HEIF sequences are outside this still-image contract.
  - MP4 files are inspected with `MediaExtractor` for the actual video-track MIME/codec and duration metadata (with a track-duration fallback), then the original MP4 bytes are packaged without re-encoding.
  - Android codec MIME values map only to Gemini's documented set: AVC→H264, HEVC→H265, AV1→AV1, VP9→VP9. Other codecs fail closed.
  - All byte reads are bounded by a caller-supplied inline-size ceiling; HEIC JPEG transcoding is also bounded while encoding. The preparer does not guess a universal provider payload limit.
- Added pure video-codec and audio-container normalization regression test source. PDF/audio preparation uses Android PdfRenderer and MediaMetadataRetriever respectively; those Android framework paths still require device/instrumented validation during the authorized validation phase.
- Important boundary: this helper is not yet wired to a production embedding request or Video Moment indexing call site. The dedicated embedding contract remains fail-closed, and this work does not claim that HEIC/MP4 embeddings can already be invoked end-to-end from the app.
- Architecture alignment: the existing `SemanticRetrievalService` is explicitly backed by `OnDeviceEmbedder` and is the Local embedding/vector-store path. Cloud embedding transport must not be smuggled into or silently replace that Local engine. Cloud Video Moment parity needs a deliberate provider-neutral retrieval/index contract and a separate Cloud embedding provider integration, preserving the Local implementation.
- Remaining: wire the media preparer and Cloud embedding source into a real Cloud indexing/request workflow without changing Local behavior; decide and enforce a safe request-size policy; resolve Gemini's shared 8,192-token silent-truncation risk; execute all CAP-3G tests at the consolidated validation phase. No UI controls changed and no build/test/device/live-provider operation was run.
