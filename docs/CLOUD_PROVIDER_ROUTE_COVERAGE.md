# Cloud Provider Route Coverage Inventory

## Reading this inventory

This is a source-code inventory of the current Gemini Developer API and OpenRouter integration.
It distinguishes a provider route declaration from a concrete Gallery adapter. A route listed here
does not prove every model supports it; exact-model endpoint and operation evidence remains separate.

Status labels:

- **Adapter present:** a concrete request/response path is present in the current inference source and
  the legacy adapter registry has a corresponding contract.
- **Route declared only:** provider route metadata exists, but Gallery does not yet have a complete
  matching request serializer, response parser, artifact delivery, and lifecycle.
- **No route:** the current provider operation registry has no executable route template.
- **Transport implemented, acceptance pending:** a dedicated provider serializer/parser and HTTP transport exist, but required tests have not been executed/accepted; dispatch remains fail-closed.
- **Partial semantic adapter:** a route and protocol foundation exist, but input transport or complete operation coverage is still missing; dispatch remains fail-closed.

No live provider request or build/test validation was performed for this inventory.

## Gemini Developer API

| Semantic operation (legacy facade) | Provider route | Gallery implementation status | Main gap |
|---|---|---|---|
| Text conversation / analysis / generation | models/{model}:generateContent and :streamGenerateContent | Adapter present | Text and function-call results are supported. |
| Image understanding | generateContent / streamGenerateContent | Adapter present | Current normalized result is text/tool calls; no typed image artifacts. |
| Audio transcription / understanding | generateContent / streamGenerateContent | Adapter present | Current normalized result is text/tool calls; task-level transcription semantics need exact model evidence. |
| Video understanding | generateContent / streamGenerateContent | Adapter present | Current normalized result is text/tool calls; frame/timestamp artifacts are not normalized. |
| Document/PDF understanding | generateContent / streamGenerateContent | Adapter present | Current normalized result is text/tool calls; structured layout/artifacts are absent. |
| Image editing | generateContent declaration | Route declared only | Image output parsing, artifact result model, safety metadata, and delivery. |
| Image generation | generateContent declaration (Imagen may require predict) | Route declared only | Model-specific route selection and image artifact handling. |
| Audio generation | generateContent declaration | Route declared only | Inline audio output parsing and audio artifact delivery. |
| Video generation | predict / long-running operation | Route declared only | Async operation polling, cancellation, generated media retrieval, and artifact delivery. |
| Text embeddings | embedContent | Transport implemented, acceptance pending | Dedicated request/result path, authenticated HTTP round-trip test source, vector parser, request-ID capture, and sanitized Retry-After handling exist; tests remain unexecuted and exact-model provider-method evidence still gates dispatch. |
| Image/audio/video/document embeddings | embedContent (Gemini Embedding 2) | Partial semantic adapters | Separate operation IDs/routes exist. Serializer enforces documented MIME/count/duration/page/video-codec/dimension limits, and image/audio/video/PDF MockEngine transport tests are registered but unexecuted. Fresh exact-model evidence now joins Gemini models.list's reported embedContent method for the exact gemini-embedding-2 ID with official multimodal Embeddings 2 documentation. Adapter acceptance remains outstanding. A new Android media-preparation helper can decode HEIC/HEIF still images to JPEG without modifying the source and can inspect MP4 duration/video-track codec before packaging the original MP4 bytes. The helper is not yet called by a production indexing/request workflow. |

## OpenRouter

| Semantic operation (legacy facade) | Provider route | Gallery implementation status | Main gap |
|---|---|---|---|
| Text conversation / analysis / generation | /api/v1/chat/completions | Adapter present | Current shared chat route. |
| Image understanding | /api/v1/chat/completions | Adapter present | Image content part + text/tool response. |
| Audio transcription / understanding | /api/v1/chat/completions | Adapter present | Audio content part + text/tool response; task-level model support must be verified. |
| Video understanding | /api/v1/chat/completions | Adapter present | Video content part + text/tool response; task-level model support must be verified. |
| Document/PDF understanding | /api/v1/chat/completions | Adapter present | PDF file content part + text/tool response. |
| Text embeddings | /api/v1/embeddings | Transport implemented, acceptance pending | Dedicated request/result path, authenticated HTTP round-trip test source, indexed vector ordering, request-ID capture, and sanitized 429 Retry-After handling exist; tests remain unexecuted and exact-model provider endpoint/model evidence still gates dispatch. |
| Image embeddings | /api/v1/embeddings | Partial semantic adapter | HTTPS image URL content is represented; Gallery inline-media upload/transport is not implemented, and exact-model operation evidence/tests are required. The embeddings endpoint's documented examples do not establish base64/data-URI support, so formats documented for other endpoints are not reused here. |
| Image editing / generation | No route registered | No route | Verify provider's current image-generation/editing API surface and exact-model coverage. |
| Audio editing / generation | No route registered | No route | Verify provider's current audio API surface and exact-model coverage. |
| Video editing / generation | No route registered | No route | Verify provider's current video API surface, async lifecycle, and exact-model coverage. |

## Important scope limitations

1. The current executable path is still primarily conversation-shaped. A model may accept media
   input through chat while returning text, but that does not make it an image/audio/video artifact
   generator or editor.
2. CloudInferenceResult now has additive typed contracts for image/audio/video/document/3D media,
   embedding vectors, and structured outputs. Existing provider parsers do not yet populate these
   fields, and timestamps, boxes, masks, speaker segments, and spatial outputs still need operation-
   specific payload contracts and parsers.
3. The legacy CloudOperation enum is a coarse compatibility facade. Provider and adapter registries
   key on stable catalogue operation IDs plus route IDs. Route definitions now support semantic-only
   registration; the legacy enum is optional compatibility metadata. The dedicated embedding path
   now uses semantic IDs and exact route IDs, while the general chat inference sources still need
   generic operation-specific serialization/parsing and complete route-ID propagation.
4. Registry/provider metadata is evidence, not an adapter. A provider may expose an endpoint even
   when Gallery has not implemented it. Conversely, a provider's general endpoint can host multiple
   semantic operations with different model-specific constraints.
5. Catalogue v2 currently contains 57 operation definitions across text, image, audio, video,
   document, 3D, spatial, and Gallery-tool domains. That is an initial inventory, not an exhaustive
   claim. CAP-4 reconciles it against exact-model/provider evidence and adds missing operations
   where the evidence justifies a distinct semantic contract.

## CAP-3 implementation priorities

1. Integrate semantic-ID-first discovery into the capability resolver/projections and inference-source preflight; route definitions and discovery now accept semantic IDs without enum placeholders.
2. Migrate request/response parsers and media transport onto the typed artifact result contracts.
3. Implement embeddings as the first dedicated non-chat route family (Gemini embedContent,
   OpenRouter /embeddings) where exact model and provider evidence permits. Dedicated transport,
   typed parsing, route declarations, and a separate OpenRouter embedding catalog source are now
   present; test acceptance, Picker integration, and Video Moment indexing/retrieval remain.
4. Implement provider-native image/audio/video generation/editing routes only after their request,
   response, lifecycle, and output contracts are verified.
5. Add operation-specific tests; do not count broad attachment tests as coverage for every semantic
   task merely because they share an endpoint.


## 429/503 resilience findings (CAP-3 cross-cutting)

- HTTP 429 is a provider/account rate or quota response, not proof that a Gallery adapter is defective. Gallery can amplify it through uncontrolled parallelism, duplicate dispatch, or retries that ignore provider guidance.
- HTTP 503 is commonly transient provider/service unavailability. Gallery cannot prevent provider outages, but can avoid retry amplification and preserve useful diagnostics.
- Current source contains bounded retry behavior for selected inference paths, but it does not establish a provider-wide concurrency limiter, shared quota bucket, or request deduplication layer. These remain explicit resilience gaps to evaluate before CAP-3 closes.
- Retry-After was previously parsed only as integer seconds. CAP-3 now adds a shared parser for both delta-seconds and RFC 1123 HTTP-date forms, with deterministic unit-test source. The embedding and general inference HTTP paths use the shared parser.
- The retry policy must remain bounded, cancellation-aware, and limited to transient failures. Do not retry authentication, invalid-request, permission, or exhausted-quota failures blindly. Preserve request IDs and never expose raw provider response bodies or credentials.
- No build or test execution has validated this change yet.


### CAP-3G closure boundary

The initial text-embedding transport and dedicated catalog source slice is implemented, including HTTP round-trip and paginated catalog test source. OpenRouter multimodal image embedding remains partial because Gallery has no documented local-media upload/reference transport for this endpoint. Gemini multimodal embedding serializers now enforce the published Gemini Embedding 2 constraints (8,192 total input tokens; up to six PNG/JPEG images; MP3/WAV audio up to 180 seconds; MP4/MOV video up to 120 seconds; one PDF up to six pages; output dimensions 128–3,072). Audio/video duration and PDF page-count metadata are required at the request boundary. Android preparation source now supplies verified MP4 duration/codec metadata and HEIC/HEIF-to-JPEG normalization, with caller-provided inline byte ceilings. Offline MockEngine round-trip tests are now registered for image, audio, video, and PDF operations, but have not been executed. The overall token limit still needs tokenizer-aware enforcement, and exact-model Registry evidence plus test acceptance remain outstanding. Response parsers/transports now reject malformed, non-contiguous, or incomplete vector collections rather than silently accepting partial results. Embedding-only catalog selection and Video Moment indexing/retrieval are follow-on integration work, not claims of a completed media pipeline. All newly added tests remain unexecuted; adapter dispatch stays fail-closed until the approved validation phase. Protocol reference: [Gemini Embeddings](https://ai.google.dev/gemini-api/docs/embeddings) and [OpenRouter Embeddings](https://openrouter.ai/docs/api_reference/embeddings).
