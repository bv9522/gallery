# Chunk 9 — Stage 1 Architecture Audit

Baseline: `phase-10j-authoritative-ui-and-model-baseline` at `bbaa2f0d78724805d5380b697e41c92398a43de7`.

## Source map and selection ownership

- **Shared Picker route:** `ui/navigation/GalleryNavGraph.kt` declares one `cloud_model_picker/{taskId}` route. The route currently accepts the originating task ID and forwards it to `cloud_chat/{taskId}`, but the Picker UI does not use that value to filter catalog models. Entry buttons are currently installed only for `LLM_CHAT` and `LLM_AGENT_CHAT`.
- **Picker and state:** `ui/modelmanager/CloudModelPickerScreen.kt` owns provider selection, provider credentials, and the single catalog list UI. `CloudModelPickerUiStateViewModel.kt` scopes filter/search/sort/disclosure state to the Picker back-stack entry so it survives while a chat route is above it. `CloudModelPickerFilters.kt` owns options and predicates.
- **Registry and projection:** `data/cloud/CloudModelRegistryRepository.kt` owns the versioned `CloudModelRegistryData` store and seed; `cloud_model_registry.proto` is its schema. `CloudRegistryPickerProjection.kt` joins only exact `(provider, exactModelId)` records into the existing `CloudModel` DTO. It already keeps provider listing, provider API claims, Gallery adapter compatibility, and account access as distinct provenance fields. There must not be another model catalogue.
- **Cloud selection and execution ownership:** `resolveCloudChatModel` in `CloudChatModelResolution.kt` resolves the provider-qualified catalog selection. Navigation launches distinct `CloudStandardChatViewModel` and `AgentChatViewModel`/`CloudAgentModelAdapter` paths. `CloudInferenceRequest` and `CloudInferenceSource` in `CloudInferenceContract.kt` are the inference boundary. Local Gemma continues through the existing local Model/LiteRT lifecycle.
- **Operation endpoints:** `GeminiDeveloperInferenceSource` uses Gemini `models/{id}:generateContent` and `models/{id}:streamGenerateContent?alt=sse`. `OpenRouterInferenceSource` uses the literal `https://openrouter.ai/api/v1/chat/completions` in both stream and generate methods. Their request/response serializers are provider-specific and currently return normalized textual content/tool calls; non-text generated response parts are not represented by `CloudInferenceResult`.
- **Native Commands vs function calling:** Native Commands are explicit app-side actions in the existing Agent command registry/runtime. `CloudAgentModelAdapter` includes model-directed tool schemas only for explicit `functionCalling == SUPPORTED`; ordinary chat remains available without that metadata. These paths must remain separate.

## Capability → normalized operation → provider adapter matrix (baseline)

“Provider/model evidence” below must be established independently for the exact model. Catalog modality/method claims alone never imply Gallery adapter support. Unknown is not executable.

| Normalized operation | General group / interface domain | Gemini adapter at baseline | OpenRouter adapter at baseline | Stage 1 conclusion |
|---|---|---|---|---|
| Text conversation / analysis / generation | Analysis + Generation; AI Chat and Agent Chat | `generateContent` and SSE streaming; text request/response supported. Exact model chat compatibility is maintained separately. | Chat Completions request/response and SSE supported for ordinary chat; exact model chat compatibility is maintained separately. | Existing operation only; must be routed centrally and checked by exact model/provider/access. |
| Image understanding (image input → text response) | Analysis; Ask Image, also chat attachment use where enabled | `generateContent` serializes inline media and extracts text; Gemini multimodal models can use this path when exact model operation evidence confirms it. | Current Chat Completions serializer emits image parts, but operation support must be confirmed against documented endpoint and exact model. | Candidate existing path only after model + endpoint evidence; no unconditional availability. |
| Image editing / image generation (image or text input → image response) | Editing / Generation; Ask Image | Request endpoint may serve image models, but current normalized result/parser does not return image bytes. | Current result/parser does not return image output; no distinct generation adapter. | Unsupported until response extraction, representation, and UI consumption exist. |
| Audio understanding / transcription (audio input → text response) | Analysis; Audio Scribe | Inline media serialization/text extraction exist in generic content path; exact model, endpoint, MIME and method must be evidenced. | Current audio serializer is on Chat Completions; OpenRouter’s audio guide documents Responses API for audio input. No matching Responses adapter exists. | Gemini may be enabled only for verified exact models; OpenRouter unsupported on current adapter. |
| Audio editing / transformation | Editing; Audio Scribe | No audio transform request/response contract. | No audio transform request/response contract. | Unsupported. |
| Speech/audio generation (text → audio response) | Generation; Audio Scribe | TTS IDs/methods may be catalogued, but current result/parser discards audio parts and has no TTS-specific contract. | Response parser is text/tool-only; no audio output contract. | Unsupported. |
| Video understanding / analysis (video input → text response) | Analysis; Video Moment | Generic inline media request/text response path exists; exact model and accepted video input evidence required. | Current serializer uses `video_url` in Chat Completions; OpenRouter video guide documents Responses API for video input. No matching Responses adapter exists. | Gemini may be enabled only for verified exact models; OpenRouter unsupported on current adapter. |
| Video editing / transformation | Editing; Video Moment | No video transform contract. | No video transform contract. | Unsupported. |
| Video generation (text/image input → video response) | Generation; Video Moment | Catalog `predict`/long-running methods are not implemented by current `generateContent` source; response is not parsed. | No video generation adapter. | Unsupported. |
| Embeddings | Specialized; not Analysis/Editing/Generation | Gemini catalog lists `embedContent` for embedding model(s), but no embedding inference source is wired. | No embedding inference source is wired. | Unsupported by Gallery adapter. |
| Model-directed function calls | Agent tools only; not a general Picker capability filter | Supported only for explicitly known model IDs and provider-native Gemini function call serialization. | Supported only when catalog `tools` parameter is explicit and Chat Completions tool parser/serializer is used. | Keep optional and separately gated from conversation and Native Commands. |

## Interface exposure and Picker contract

| Interface | Baseline entry/selection path | Stage 1 finding |
|---|---|---|
| AI Chat | Local task screen plus Cloud Picker → Cloud Standard route | Cloud text conversation exists. |
| Agent Chat | Local task screen plus the same Cloud Picker → Cloud Agent route | Cloud text conversation exists; model tool calls are separate from Native Commands. |
| Ask Image | Local `LLM_ASK_IMAGE` task and local model path | No Cloud entry point or Cloud operation execution path. |
| Audio Scribe | Local `LLM_ASK_AUDIO` task and local model path | No Cloud entry point or Cloud operation execution path. |
| Video Moment | `VIDEO_MOMENT_FINDER` custom task with local Gemma embedding/service path | No Cloud entry point. Preserve the local embedder and current workflow. |

Picker API must not take interface context to decide catalogue membership. Keep a single complete provider catalogue in the shared Picker; provider selection/filter is global Picker state, not an interface projection. A chosen model is validated by the operation resolver before dispatch. Model/interface membership is derived from available verified Gallery operations, not primary `CloudModelType`.

## Stage 1 validation boundary

- Confirmed one shared Picker implementation and one Registry/projection.
- Confirmed originating `taskId` is currently part of the navigation route, although not used for catalogue filtering; Stage 3 should remove its influence on Picker membership and consider dropping it from the Picker route API while preserving the selected task for the destination.
- Confirmed OpenRouter chat endpoint duplication in stream/non-stream methods and distinct Gemini endpoint/wire contracts.
- Confirmed no general Cloud endpoint implementation in Ask Image, Audio Scribe, or Video Moment, and no non-text Cloud response contract.
- No live Gemini/OpenRouter calls, credentials, paid inference, workflow dispatch, install, or device testing were used.
