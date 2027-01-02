# P7 CAP-0 — Media Capability and Adapter Source Audit

**Status:** CAP-0 source inspection complete; no application code changed by this audit.
**Branch audited:** `feature/cloud-interface-parity-p7`
**Audited head before this report:** `95dbac81ad0716b94c359abf95ba3eff75314753`
**Scope:** Static repository inspection only. No Gradle build, tests, GitHub Actions, APK, device interaction, live provider request, or paid inference was performed.

## Executive finding

Gallery already has a meaningful first-generation capability architecture: stable operation identifiers, exact-model evidence, provider operation definitions, adapter contracts, eligibility projection, and a normalized inference interface. It is not yet a comprehensive media-operation architecture, and its current adapter coverage is substantially narrower than its model/provider metadata can describe.

The most important finding is that **the current capability registry describes several operations that the runtime transport cannot actually execute end-to-end**. In particular, native image/audio/video generation and editing outputs are not implemented in the response pipeline. The current architecture is therefore a useful foundation, but its declared operation taxonomy, provider routes, adapter contracts, transport serialization/parsing, and UI task routing are not yet aligned.

No source changes were made in CAP-0. The next implementation slice should address the contract and registry design before adding individual adapter routes.

## 1. Files and components inspected

Primary implementation:
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudOperations.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudCapabilityDiscovery.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudModel.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudInferenceContract.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudInferenceSources.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudRegistryPickerProjection.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/data/cloud/CloudModelRegistryRepository.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/llmchat/CloudChatScreen.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/llmchat/LlmChatTaskModule.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/llmchat/LlmChatViewModel.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/llmchat/LlmChatModelHelper.kt`

Relevant tests are referenced by `GalleryAdapterTestCase` in `CloudCapabilityDiscovery.kt`, including `CloudInferenceTransportTest` and `CloudInferenceRetryTest`. These references were inspected as contract declarations; no test execution or runtime verification is claimed.

## 2. Existing architecture

### Existing strengths

1. `CloudOperation` provides stable Gallery operation identifiers separate from provider endpoint names.
2. `CloudCapabilityGroup` provides Picker grouping (Analysis, Editing, Generation, Embedding).
3. `CloudModelCapabilities` retains input/output modalities, streaming, function calling, structured output, and context/output limits.
4. `CloudOperationSupport` separates provider advertisement, model evidence, adapter evidence, and account access.
5. `CloudCapabilityDiscoveryEngine` checks exact-model identity and Registry evidence freshness and distinguishes VERIFIED, INFERRED, UNKNOWN, and UNSUPPORTED evidence.
6. `ProviderOperationRegistry` and `GalleryAdapterRegistry` separate provider route descriptions from Gallery adapter contracts.
7. `CloudInferenceRequest.operation` selects a normalized operation, and both concrete provider sources route through `cloudOperationEndpoint`.
8. `CloudInferenceSource` normalizes streaming and non-streaming inference results. Provider function calls are returned as structured data; the adapter does not execute Gallery tools.
9. `CloudOperationResolver` and `preflightCloudRequest` enforce exact-model operation support, adapter completeness, credentials, account access, consent, pricing, and attachment modality before requests are sent.
10. Interface discovery accepts any eligible operation in a media domain, rather than requiring all operations in that domain.

### Existing design limitations

- `CloudOperation` is a small, coarse enum, not an exhaustive operation catalogue. It currently includes text conversation/analysis/generation; image understanding/editing/generation; audio transcription/editing/generation; video analysis/editing/generation; document analysis; and embeddings. It does not distinguish many useful operations such as OCR, object detection, segmentation, captioning, image restoration/upscaling, speaker diarization, translation, source separation, scene detection, object tracking, frame extraction, or video summarization.
- Input/output modality evidence is too coarse to prove individual semantic tasks. IMAGE → TEXT does not distinguish OCR from captioning, visual question answering, object detection, or segmentation. A broad modality match must not be treated as proof of every operation.
- `CloudModelCapabilities` primarily stores modality and generic feature metadata. It has no structured exact-model operation list with operation-specific evidence and constraints.
- The default adapter registry is keyed by provider + operation, not by a concrete endpoint/route variant. This can become insufficient when one operation has multiple provider-native execution paths (for example, Gemini GenerateContent versus Imagen predict, or synchronous versus asynchronous video generation).
- Adapter implementation status is partly represented by a declarative contract. A populated contract and named test references are not by themselves proof that the current production serializer/parser executes that operation correctly. The name `IMPLEMENTED_AND_TESTED` currently conflates implementation declaration and test evidence; test execution is separately pending.
- The default adapter test coverage function returns no operation-specific coverage for image editing/generation, audio editing/generation, video editing/generation, or embeddings. Their adapter contracts are consequently absent from the default Gallery adapter registry.
- Provider route definitions and adapter contracts use prose descriptions for request/response behavior. These are useful audit metadata but do not themselves select a specialized serializer, parser, output artifact handler, or async lifecycle implementation.

## 3. Current operation and route coverage

| Operation | Gemini provider route declaration | Gemini Gallery adapter | OpenRouter provider route declaration | OpenRouter Gallery adapter | Source-audit conclusion |
|---|---|---|---|---|---|
| Text conversation / analysis / generation | GenerateContent | Present | Chat Completions | Present | Existing common text path |
| Image understanding | GenerateContent | Present | Chat Completions | Present | Existing attachment-to-text path |
| Audio transcription / understanding | GenerateContent | Present | Chat Completions | Present | Existing attachment-to-text path; not a general audio-operation suite |
| Video analysis / understanding | GenerateContent | Present | Chat Completions | Present | Existing attachment-to-text path; not a general video-operation suite |
| PDF/document analysis | GenerateContent | Present | Chat Completions file part | Present | Existing document-to-text path |
| Image editing | GenerateContent described in route registry | **Absent** | No interactive image-edit route registered | **Absent** | Not executable |
| Image generation | GenerateContent described for Gemini image models | **Absent** | No image-generation route registered | **Absent** | Not executable |
| Audio editing | No distinct implemented route | **Absent** | No route registered | **Absent** | Not executable |
| Audio generation | GenerateContent described | **Absent** | No route registered | **Absent** | Not executable |
| Video editing | No concrete route | **Absent** | No route registered | **Absent** | Not executable |
| Video generation | Gemini predict declared as async | **Absent** | No route registered | **Absent** | Not executable |
| Embeddings | Gemini embedContent declared | **Absent** | OpenRouter /embeddings declared | **Absent** | Provider routes described, Gallery execution absent |

Important nuance: a provider route being documented or declared does not mean every exact model supports it. Exact-model evidence, endpoint/parameter compatibility, and runtime account/pricing checks remain independent gates.

## 4. Concrete end-to-end gaps

### GAP-1 — Native media output is not represented by the inference result

`CloudInferenceResult` currently centers on text, tool calls, usage, finish reason, and request ID. It does not provide a normalized media-artifact output contract for generated/edited images, audio, video, or embedding vectors.

Both Gemini and OpenRouter response parsing in `CloudInferenceSources.kt` primarily extracts text and function/tool calls. The Gemini parser walks candidate content parts for text and function calls; the OpenRouter parser reads assistant message content and tool calls. The inspected code does not parse and deliver generated image/audio/video artifacts or embedding vectors to Gallery.

**Impact:** registering a provider endpoint or flipping an operation capability flag would not be enough to make native media generation/editing/embeddings work. Gallery also needs typed result artifacts and corresponding response parsers/delivery.

### GAP-2 — Request serialization is primarily chat-shaped

The concrete Gemini and OpenRouter sources build chat/conversation request bodies. The operation selects an endpoint through `cloudOperationEndpoint`, but the inspected request builders do not yet provide a complete per-route request contract for distinct generation/editing/embedding APIs.

**Impact:** specialized routes such as Imagen predict, Veo long-running generation, or embedding endpoints need route-specific request serializers, parameters, authentication/entitlement handling, response parsers, and lifecycle handling. Reusing a generic chat body would be incorrect.

### GAP-3 — OpenRouter operation routing is intentionally narrow

OpenRouter exact-model endpoint evidence requires interactive `/api/v1/chat/completions` and compatible supported parameters. The current OpenRouter chat operation allowlist includes text, image understanding, audio transcription, video analysis, and document analysis. It deliberately rejects editing/generation operations as not established by Chat Completions. The provider registry declares null routes for several unsupported operations and declares `/api/v1/embeddings` for embeddings, but the Gallery adapter registry has no embeddings implementation.

**Impact:** the current OpenRouter implementation is primarily a Chat Completions adapter, not a universal OpenRouter media adapter. Other provider API surfaces must be implemented separately when documented and available.

### GAP-4 — Gemini route descriptions exceed actual adapter implementation

The Gemini provider registry describes image editing/generation, audio generation, video generation, and embeddings. However, the default Gallery adapter registry only registers text, image understanding, audio transcription, video analysis, and document analysis. The generation/editing/embedding operations are therefore rejected by adapter eligibility before dispatch.

**Impact:** current declarations correctly do not make those operations executable, but the provider-route catalogue can give the impression that more is implemented than actually is. Route metadata and adapter implementation state must remain explicit and visible in the audit.

### GAP-5 — Operation evidence is modality-level, not operation-level

`modelOperationEvidence` uses exact-model Registry fields for canonical identity, input modalities, and output modalities, then compares those modalities against the operation's required input/output pair.

**Impact:** modality evidence is necessary but insufficient for semantic operation claims. An IMAGE → TEXT model is not automatically verified for OCR, object detection, image captioning, segmentation, or visual question answering. CAP-1/CAP-2 must add operation-specific evidence or carefully scoped capability contracts; do not infer all tasks from a modality pair.

### GAP-6 — One provider/operation key may not represent all route variants

`ProviderOperationRegistry` and `GalleryAdapterRegistry` currently key definitions by provider + `CloudOperation`. Gemini itself demonstrates why this can become limiting: GenerateContent, Imagen predict, Veo asynchronous predict/polling, and EmbedContent have different payloads, result types, and lifecycle requirements.

**Impact:** CAP-1 should define route/implementation identity separately from semantic operation identity. One operation may map to multiple provider routes, selected by exact model and provider evidence.

### GAP-7 — UI operation selection is downstream of the coarse operation enum

The Cloud chat screen and view model use `CloudOperation` and the operation support map to derive selectable operations and dispatch requests. Interface media-operation sets are statically grouped by interface. This is better than the earlier Local-Gemma-only restriction, but it currently cannot offer a richer set of fine-grained operations than the enum and adapter registry contain.

**Impact:** CAP-5 must decouple interface media context from the currently small operation list, while retaining attachment requirements and existing controls. Do not add, remove, rename, or repurpose UI controls without explicit user approval.

## 5. Capability flow traced

The current source flow is:

1. Provider catalog and Registry evidence populate `CloudModel` identity, modalities, generation methods, and provenance.
2. `CloudCapabilityDiscoveryEngine` evaluates a `CloudOperation` against exact-model evidence, provider operation definition, and Gallery adapter contract.
3. `CloudOperationProjection` places the resulting support records on the model for Picker/filter use.
4. `CloudGalleryInterface.mediaOperations()` provides the coarse operation candidates for Ask Image, Audio Scribe, and Video Moment; a media interface is eligible if any candidate is eligible.
5. `CloudChatScreen` / `LlmChatViewModel` select a normalized operation and build `CloudInferenceRequest`.
6. `GeminiDeveloperInferenceSource` or `OpenRouterInferenceSource` performs preflight and uses `cloudOperationEndpoint` to select the registered route.
7. The provider source serializes a provider-specific chat-shaped request, sends it, parses text/tool calls, and returns normalized inference events/results.
8. Returned model tool calls are handled by the higher-level agent/coordinator path; the provider adapter returns tool calls but does not execute Android/Gallery tools itself.

This flow confirms that the adapter is a transport/serialization/parsing/dispatch bridge, not the model's intelligence engine. Native provider operations and Gallery-hosted callable tools are distinct execution paths.

### Local Gemma task path inspected

The Local path is separate from the Cloud provider adapter path. `LlmChatTaskModule.kt` defines built-in task metadata such as `supportImage` and `supportAudio`; task initialization passes those flags (or task/model capability checks such as `isVisionEnabled` and `isAudioEnabled`) into `AgentRuntimeConfig`. `LlmChatModelHelper.kt` initializes the LiteRT-LM engine/conversation and supplies the local tool provider/coordinator integration. `LlmChatViewModel.kt` branches between Local and Cloud session initialization; Cloud selection does not initialize a local Gallery `Model`.

This confirms the separation needed for P7: Local task flags describe what the Local runtime is configured to accept for that task; they must not become the operation ceiling for a Cloud model. The Cloud path already has a distinct `CloudOperation` request and provider adapter dispatch. CAP-5 should preserve this separation rather than attempting to make Local Gemma support every Cloud operation.

## 6. Recommended implementation implications

1. CAP-1 must replace the coarse operation enum as the sole capability vocabulary with an extensible operation catalogue and typed input/output/result contracts. Keep Picker families as derived grouping metadata.
2. CAP-2 must store operation-specific exact-model evidence separately from modality evidence. Modalities remain constraints, not proof of semantic task support.
3. CAP-3 must introduce route variants and route-specific serializer/parser/lifecycle implementations. It must not mark an operation implemented just because a provider endpoint is documented.
4. Extend the inference result contract to carry typed media artifacts and embedding outputs, with safe storage/transfer and renderer/delivery integration.
5. Distinguish native provider operation routing from Gallery tool/function execution. Do not force native operations into function calling.
6. Keep all existing credential, entitlement, consent, free-tier, no-fallback, and preflight safeguards in the path for every new endpoint, including non-chat endpoints.
7. CAP-4 should resolve the effective per-model operation set from explicit model evidence + provider route evidence + concrete adapter implementation + input/output constraints. Do not infer operation support from modality pairs alone.
8. CAP-5 should expose those verified operations without imposing Local Gemma task restrictions or fixed interface subsets. Interface context can constrain relevant media domains and attachment types, not the model's available operations within that domain.
9. CAP-6 needs adapter-level request/response tests for every route variant and result type. Existing named test references should be checked against actual test bodies and current execution coverage before any adapter is labelled fully tested.

## 7. CAP-0 exit status

**CAP-0 is complete as a static source audit.** The findings above provide the baseline for CAP-1 through CAP-6.

Not done in CAP-0:
- No code changes or operation registry refactor.
- No test/build/workflow execution.
- No live provider endpoint verification.
- No assertion that provider routes are currently available to a particular account or exact model.
- No new or modified UI controls.

The next step is CAP-1: design the operation catalogue and route/result contracts from these findings before implementing additional provider adapters.
