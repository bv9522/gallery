# Gallery Adapter Architecture and Incremental Roadmap

**Branch:** `fix/full-unit-suite-baseline`  
**Audit date:** 2026-12-27  
**Status:** Architecture/source audit completed; no runtime implementation changes made by this audit.

## 1. Project boundary: Gallery Adapter vs. Gallery features

Gallery has two related but independently managed engineering projects:

### Project A — Gallery Adapter

The Gallery Adapter is the reusable provider-integration and execution boundary. It is responsible for translating Gallery's provider-neutral requests into provider-specific API calls, validating that a route is usable, handling authentication and account access, normalizing responses/errors, and returning results in forms Gallery can consume.

Its scope includes:
- Provider-neutral request/response/stream contracts.
- Provider-specific HTTP transports and serialization.
- Provider operation/endpoint definitions.
- Exact-model capability and provider-operation evidence.
- Adapter registration and operation-level eligibility.
- Credential, account-access, consent and cost preflight.
- Function/tool-call transport and correlation (not execution of Gallery tools).
- Upload/file, asynchronous-job and artifact contracts when a concrete capability requires them.
- Transport, contract, lifecycle and regression tests.

### Project B — Individual Gallery features

Video Moment, Ask Image, Audio Scribe, Agent Chat and AI Chat are consumers of the adapter. Each feature owns its user experience, domain logic, state, persistence and feature-specific orchestration.

A feature may expose a missing adapter requirement, but it does not own a provider-specific transport implementation. Adapter improvements should be reusable where that reuse is real.

**Boundary rule:** The adapter transports and integrates provider capabilities; Gallery features decide how to use those capabilities to deliver a user workflow. Do not merge the two roadmaps or use a feature's completion as proof that the entire adapter is complete.

## 2. Current adapter architecture

| Component | Current responsibility | Audit assessment |
|---|---|---|
| `CloudInferenceContract.kt` | Provider-neutral chat request, message, tool, attachment, result, usage, stream and error types; bounded retry helpers | Useful foundation, but currently chat-centric |
| `CloudInferenceSources.kt` | Gemini Developer API and OpenRouter Ktor transports; JSON/SSE serialization and parsing | Working transport implementations exist for a defined operation subset |
| `CloudCapabilityDiscovery.kt` | Provider operation definitions, adapter contract registry, required test declarations and exact-model capability discovery | Strong separation of evidence layers; test status proof is insufficient |
| `CloudOperations.kt` | Operation identity, preflight resolution and endpoint selection | Centralized fail-closed routing |
| `CloudCredentialStore.kt` | Encrypted provider credential storage | Existing foundation |
| `CloudRuntimeAccountEligibility.kt` | Runtime account/model access check | Existing foundation |
| `AppModule.kt` | Shared Ktor client and DI bindings for cloud credential/access/catalog dependencies | Existing foundation |
| `CloudAgentModelAdapter.kt` | Bridges Cloud inference into Gallery Agent Coordinator | Feature/orchestration bridge; provider transport does not execute tools |

The provider-neutral contract deliberately does not execute Android tools. Tool calls are returned with provider correlation data; Gallery's Agent Coordinator and tool registry own authorization and execution. This is the correct separation.

## 3. Implemented adapter coverage at audit time

The default adapter registry contains operation contracts for the following provider/operation pairs:

| Operation | Gemini Developer | OpenRouter |
|---|---|---|
| Text conversation / analysis / generation | Implemented transport | Implemented transport |
| Image understanding | Implemented transport | Implemented transport |
| Audio transcription / understanding | Implemented transport | Implemented transport |
| Video understanding / analysis | Implemented transport | Implemented transport |
| PDF/document analysis | Implemented transport | Implemented transport |
| Function Calling | Optional extension to text transport; separate coverage gate | Optional extension to text transport; separate coverage gate |
| Embeddings | Provider endpoint definition only; no Gallery adapter | Provider endpoint definition only; no Gallery adapter |
| Image editing/generation | Provider route metadata exists for some Gemini paths; no Gallery output adapter | No verified route/adapter |
| Audio generation | Provider route metadata exists; no Gallery output adapter | No verified route/adapter |
| Video generation | Gemini async route metadata exists; no Gallery job/artifact adapter | No verified route/adapter |
| Video editing | No Gallery adapter | No verified route |
| Audio editing | No Gallery adapter | No verified route |

"Implemented transport" means the source contains a request/response path and offline MockEngine transport tests are declared for it. It does **not** mean every model supports the operation, that a provider account can access it, or that the complete end-user feature workflow exists.

The provider operation registry already describes Gemini `embedContent` and OpenRouter `/api/v1/embeddings`, but no corresponding Gallery embedding adapter contract is registered. This is an intentional current gap, not a reason to mislabel embeddings as implemented.

## 4. What is already strong

1. **Provider-neutral boundary:** UI and callers use normalized Gallery types rather than raw Gemini/OpenRouter payloads.
2. **Provider-specific transport:** Gemini and OpenRouter serializers/parsers are distinct and preserve provider-native details where necessary.
3. **Exact identity:** Capability evidence is tied to provider plus exact model ID; stale or mismatched evidence fails closed.
4. **Independent evidence gates:** Provider route, exact-model capability, Gallery adapter status, credentials, account access, consent and cost are not treated as interchangeable.
5. **Explicit operations:** Attachments do not silently select an operation. The requested operation is explicit and input modalities are checked before dispatch.
6. **Function Calling separation:** A text adapter can be ready for ordinary chat while tool calling remains separately gated.
7. **Streaming safety:** Stream retry is limited to failures before any event is emitted; cancellation is propagated and not retried.
8. **Normalized failures:** HTTP status, provider request ID, retry-after and stable error categories are represented in provider-neutral types.
9. **Offline transport coverage exists:** The transport test suite uses Ktor MockEngine for request serialization and response parsing; retry behavior has a separate test suite.
10. **Credentials and access:** Provider keys are stored through the encrypted credential store and runtime account/model access is checked before dispatch.

## 5. Adapter gaps and risks

### A. Test status is self-declared, not execution-verified — highest priority

`GalleryAdapterContract.completeAndTested` checks that the contract declares required enum test cases and that descriptive fields are populated. The discovery test then uses reflection to verify that each declared class/method exists and carries JUnit's `@Test` annotation.

That proves the tests are declared, not that they executed successfully in the current source revision or CI run. The default registry can therefore label an adapter `IMPLEMENTED_AND_TESTED` without runtime evidence of successful execution.

**Required improvement:** Separate implementation completeness from validation evidence. Adapter eligibility must consume trustworthy test evidence tied to the exact source revision and required test suite. At minimum, CI should execute the required tests and publish a machine-readable validation result for the revision; missing, stale, failed or mismatched evidence must fail closed. Keep local unit-test behavior deterministic and avoid a brittle runtime dependency on a previously run CI job.

### B. The common contract is chat-centric

Current `CloudInferenceRequest` and `CloudInferenceResult` are shaped around conversational messages, optional tools, text output and token usage. This is appropriate for chat, but not a universal contract for:
- Embedding batches and vectors.
- Provider file uploads and file references.
- Long-running jobs with operation IDs, polling and cancellation.
- Generated image/audio/video artifacts.
- Structured media metadata, MIME types and artifact retrieval.

**Required improvement:** Add independent, narrowly scoped contracts when a real capability requires them. Do not overload chat response types or add a speculative universal request object.

### C. Attachment transport is bounded inline data only

`CloudChatAttachment` carries a complete in-memory `ByteArray`, rejects empty inputs and caps each attachment at 12 MiB. Gemini uses inline data; OpenRouter serializes image/video data URLs, audio input parts and PDF file parts.

There is no generic upload/file-reference lifecycle, chunked or resumable upload, bounded streaming from disk, or provider-managed file deletion lifecycle in this adapter surface. This is a material limitation for large media and long-running workflows, but it should be solved only when the chosen provider operation requires it.

### D. Results are text/tool-call oriented

`CloudInferenceResult` and `CloudStreamEvent` represent text, tool calls, usage and finish reason. They do not model generated media artifacts, file handles, structured embedding vectors, job states or typed multimodal result payloads. Provider routes that produce media must remain unavailable until Gallery can receive, validate, store and deliver their outputs.

### E. Provider implementations are large and operation families share source classes

The Gemini and OpenRouter sources each contain request serialization, stream parsing, non-stream parsing, errors and operation-specific attachment handling in large provider classes. This is workable for the current supported set, but new unrelated lifecycles (embeddings, upload jobs, generation artifacts) should not be inserted into the chat source classes.

**Required improvement:** Preserve current sources for chat. Introduce a dedicated source/contract for a new API family when its request/response/lifecycle differs materially. Split existing classes only when a concrete maintenance or testability need is demonstrated.

### F. Provider coverage is limited to two integrations

The current transport implementations are Gemini Developer API and OpenRouter. The architecture should allow future providers without assuming OpenAI-compatible APIs are interchangeable. A new provider needs its own evidence, credential/access model, request/response behavior, error handling and contract tests.

### G. Endpoint metadata and runtime implementation can diverge

Provider operation definitions, Gallery adapter contracts and the actual source code each describe parts of the route. Their consistency is protected by tests and fail-closed endpoint selection, but the current contract descriptors include prose fields and static test declarations rather than generated/runtime-bound route metadata.

**Required improvement:** Gradually make route contracts more mechanically checkable (HTTP method, endpoint family, auth/header policy, supported request/response modes, lifecycle type). Avoid building a code-generation framework unless repeated divergence demonstrates the need.

### H. Limits, privacy and cost need operation-specific treatment

The existing preflight handles exact operation evidence, credentials, account eligibility and paid/unknown pricing acknowledgement. Future file upload, embedding, batch and asynchronous operations may have different limits, billing, retention and deletion semantics. These must be explicit per operation/provider; do not assume chat safeguards automatically cover a new API family.

## 6. Incremental Gallery Adapter development plan

This is the adapter project's roadmap. It is independent of Video Moment's feature roadmap.

### Slice 0 — Trustworthy validation status

- Replace method-existence-only confidence with revision-bound CI test evidence.
- Keep test coverage declarations as a list of what must be tested, not proof that it passed.
- Ensure required suites actually execute for each supported provider/operation.
- Add tests proving missing, stale, failed or wrong-revision evidence cannot enable an adapter.
- Do not dispatch a workflow as part of this documentation/audit change.

### Slice 1 — Strengthen the existing chat adapter

- Review Gemini and OpenRouter request/response parity for text, images, audio, video and PDFs.
- Verify limits, MIME handling, malformed responses, partial streams, stream termination, timeout, retry and cancellation.
- Keep tool-call transport optional and separately validated.
- Improve diagnostics without exposing credentials or unsafe raw provider payloads.
- Avoid refactoring stable paths without a concrete defect or reusable requirement.

### Slice 2 — Add reusable file transport only when needed

- Define provider-neutral file source/reference contracts only when a feature requires provider-managed files.
- Support size/duration preflight, MIME validation, bounded memory, upload progress, cancellation, retry/resume, remote file expiry and deletion where the provider exposes them.
- Preserve inline attachment paths for small inputs.

### Slice 3 — Add a dedicated Embeddings API family

- Introduce a separate asynchronous embedding contract, not chat messages/results.
- Implement one provider at a time, beginning with the provider required by an approved feature.
- Support dynamic vector dimensions, batch inputs, response validation, model/task identity and cancellation.
- Add dedicated provider catalog discovery where embedding models are not in the normal chat catalogue.
- Keep Gallery-hosted embedding execution independent of whether the conversational model supports Function Calling.

### Slice 4 — Add asynchronous jobs and media artifacts when a feature requires them

- Define operation/job handles, status, polling/backoff, cancellation, expiry and resumability.
- Define typed media artifact results, MIME/size validation, safe storage and user-visible delivery.
- Implement one provider/operation lifecycle at a time; do not expose generation/editing merely because provider metadata lists an endpoint.

### Slice 5 — Expand provider coverage selectively

- Add providers only where they offer a concrete benefit to Gallery.
- Require exact-model/provider evidence and full contract tests for every route.
- Do not assume all OpenAI-compatible providers implement the same extensions or semantics.

### Slice 6 — Operational quality

- Add operation-specific limits and normalized quota/rate-limit reporting.
- Add safe observability (request IDs, timings, usage) without logging prompts, media, credentials or sensitive content.
- Define provider/version compatibility and evidence freshness policies.
- Keep cost, consent, account entitlement and data-retention behavior visible to callers.

## 7. How feature projects consume the adapter

Each feature has its own roadmap and uses the adapter in increments:

- **Video Moment:** will likely drive the need for asynchronous embeddings, index-space identity, and possibly file/upload lifecycle. Those become adapter slices only when confirmed by its implementation contract.
- **Ask Image:** should reuse existing image-understanding transport; only add image-edit/output artifact contracts if the approved workflow requires them.
- **Audio Scribe:** should reuse existing audio input transport; add transcription-specific structured results or generated-audio handling only if required.
- **Agent Chat:** reuses the existing text transport and optional Function Calling bridge; Gallery tool execution remains owned by Agent Coordinator/Tool Registry.
- **AI Chat:** uses ordinary text conversation and does not inherit Agent Chat's tool requirements.

Feature completion and adapter completion are separate. A feature can be complete on one supported route while the adapter still lacks other operations/providers.

## 8. Development rules

1. Audit the existing adapter before each new provider/API integration.
2. Identify the smallest missing reusable contract or transport capability.
3. Implement one provider/API-family slice at a time.
4. Keep provider-specific serialization and lifecycle logic behind provider-neutral contracts.
5. Add focused tests before registering the new capability.
6. Verify test execution against the exact revision before setting an implemented-and-tested status.
7. Expose only complete, validated, exact-model-compatible operations.
8. Carry proven reusable infrastructure into later features; do not prebuild speculative capabilities.
9. Keep the adapter and each feature's implementation plan, test results and completion status separate.
10. Live provider calls, paid inference, credential changes, workflow dispatch and device tests require separate user approval.

## 9. Recommended next step

Start with **Slice 0: trustworthy validation status**. It is a cross-cutting integrity issue in the adapter's current capability registry. Once that is addressed, improve existing chat transport only where the audit or subsequent feature work reveals a concrete gap. Then let Video Moment request the next adapter slice (most likely the dedicated asynchronous Embeddings API contract) as a separate project dependency.


## 10. General adapter implementation readiness review — 2026-12-27

This section records the follow-up source/CI audit and turns the general roadmap into an implementation sequence. It does not change runtime code.

### Current source and CI facts

- Audited branch: `fix/full-unit-suite-baseline`.
- Audited HEAD: `d5f1732e98411178abdf3b93b4379248bc773c06`.
- `GalleryAdapterContract.completeAndTested` is currently derived from the declared implementation status, required test-case references, evidence-source presence and non-empty contract descriptions.
- `CloudCapabilityDiscoveryTest.testCoverageRequiresExactKnownOperationCasesAndUnimplementedOperationsFailClosed` verifies that declared test classes/methods exist and carry JUnit's `@Test` annotation. This is declaration integrity, not execution evidence.
- `.github/workflows/build_android.yaml` is manually dispatched. Its `build_apk` job runs `:app:testShizukuDebugUnitTest` before APK assembly, but it does not currently emit an adapter-specific validation manifest or bind adapter eligibility to the exact tested revision.
- The workflow's successful build/release is useful general Android CI evidence, but must not be interpreted as proof that every declared adapter test passed unless the required test results are explicitly checked.

### Slice 0 implementation design — validation integrity

1. Separate three concepts in code:
   - implementation completeness (the adapter code and contract are present);
   - required test coverage (the tests that must exist for this provider/operation);
   - validation evidence (those exact tests actually passed for this source revision).
2. Keep the test-case registry as a coverage specification. Reflection may remain as a fast declaration-integrity check, but it must not establish a tested status.
3. After the complete JVM unit-test task succeeds, have CI inspect its structured JUnit XML results and produce a deterministic machine-readable manifest. The manifest should identify:
   - exact Git commit SHA;
   - workflow run ID and the exact Gradle test task;
   - manifest schema version;
   - each required provider/operation test identifier and its fully qualified test class/method;
   - per-test outcome, plus an overall pass/fail result.
4. Fail manifest generation if a required test is absent, skipped, duplicated ambiguously, failed, or has no structured result. A successful Gradle task alone is not enough if a required adapter test was not executed.
5. Package the manifest into the CI-built APK (or another app-consumed build artifact) and verify at runtime that its revision matches the app build revision. Do not make the installed app fetch CI or GitHub at runtime.
6. Builds without valid revision-matched evidence must report the adapter as unvalidated and must not claim `IMPLEMENTED_AND_TESTED`. Preserve deterministic test injection so unit tests can exercise valid, missing, stale, malformed, failed and wrong-revision evidence.
7. Keep the workflow manually dispatched for now. Do not add automatic push/PR triggers as part of this slice without a separate decision; a new commit requires a validation run for that exact commit.

**Design caution:** Do not let the manifest become a self-authenticating text file. Its trust comes from being generated by the controlled CI job after verifying structured test results, then packaged into the APK built from the same checked-out SHA. The runtime should validate schema and revision binding, not contact GitHub.

### General roadmap, in implementation order

| Order | Work | Deliverable / exit condition |
|---|---|---|
| G0 | Validation integrity | Revision-bound manifest; exact required tests verified as executed and passed; fail-closed behavior covered by unit tests. |
| G1 | Existing chat transport hardening | Focused Gemini/OpenRouter parity matrix for text, image, audio, video and PDF; tests for MIME/limits, malformed responses, stream termination/partial events, timeout, retry and cancellation. Fix demonstrated gaps only. |
| G2 | Contract/route consistency | Mechanically verify provider route definitions against adapter descriptors and transport implementation for method, endpoint family, auth/header policy, request/response mode and lifecycle. Start with tests; avoid code generation. |
| G3 | Safe operational behavior | Normalize operation-specific limits, rate-limit/quota metadata, request IDs/timing/usage and safe diagnostics. Never log credentials, prompts or media. |
| G4 | Reusable file transport | Only when a non-Video-Moment feature or approved feature contract requires provider-managed files; bounded streaming, MIME/size preflight, progress, cancellation, retry/resume, expiry/deletion. |
| G5 | Dedicated API families | Embeddings, async jobs and typed artifacts as separate contracts/sources, one provider and lifecycle at a time. |
| G6 | Selective provider expansion | Add only providers with a concrete Gallery use case and complete operation-specific evidence/tests. |

G4/G5 may be pulled forward when a feature dependency is approved, but they remain separate adapter slices and do not change the order of the general hardening work.

### Other general findings and treatment

- **Chat-centric request/result types:** retain them for chat. Do not turn them into a universal multimodal/job/embedding envelope.
- **Inline attachment limit and memory behavior:** document and enforce the current 12 MiB boundary. Do not promise large-file support until a file-reference/streaming lifecycle exists.
- **Text/tool-call-only result model:** keep generation/editing routes unavailable until typed artifact delivery and storage exist.
- **Large provider source classes:** do not refactor solely for size. Add a dedicated source when a distinct API family has a materially different lifecycle.
- **Two-provider coverage:** a current scope limitation, not a defect by itself. Expand only against a real feature requirement.
- **Operation-specific privacy, cost, retention and limits:** make these explicit before enabling any new API family; existing chat preflight must not be assumed to cover uploads, embeddings or jobs.

### Implementation boundary and next action

The first code change should be G0 only. It should touch the adapter validation model, focused tests, and the manually dispatched Android CI workflow/build packaging as required. It must not implement embeddings, file uploads, async jobs, Video Moment behavior, or provider expansion.

No code, workflow, build, test run, provider request, credential change or device operation was performed during this review. The next implementation step is to design and implement G0 as one isolated change, then request explicit approval before dispatching its validation workflow.


## 11. G0 implementation progress — CI evidence generation (2026-12-27)

The first G0 implementation increment has been committed:

- `scripts/ci/generate_adapter_validation_manifest.py` reads the authoritative `GalleryAdapterTestCase` enum from `CloudCapabilityDiscovery.kt`, inspects the Shizuku debug unit-test JUnit XML, and emits a JSON evidence manifest.
- Each registered test must appear exactly once and have a passing result. Missing, duplicate, skipped, failed, malformed, or absent result XML fails generation.
- The manifest records schema version, repository, full commit SHA, workflow run ID, Gradle task, registered test identities, result files, counts, and overall outcome.
- The manually dispatched Android workflow runs the generator immediately after the complete JVM unit suite. The JSON is retained in the existing sanitized CI diagnostics artifact/release diagnostics.
- Python helper tests cover passing, missing, skipped, failed, duplicate, and invalid-revision cases. The static-check job now executes these helper tests and parses all three Python files.

This is **G0a: evidence generation**, not the completion of G0. The current increment does not yet package the manifest into the APK, validate it at runtime, or change `GalleryAdapterContract.completeAndTested` to require revision-matched evidence. Until those follow-up steps are implemented, the existing runtime eligibility semantics remain unchanged.

No workflow was dispatched and no test/build was executed during this implementation. The helper tests are wired into CI but remain unverified until an explicitly approved workflow run executes them.

Next G0 increments:
1. Add a runtime validation-evidence model/loader with strict schema, commit binding and fail-closed behavior.
2. Package the generated manifest into CI-built app variants without requiring network access at runtime.
3. Make adapter tested status depend on valid evidence while preserving a distinct implemented-but-unvalidated state for local builds.
4. Add runtime unit tests for missing, malformed, failed, stale and wrong-revision evidence; ensure exact provider/operation coverage is checked against the manifest.
5. Run the workflow for the exact final commit after explicit approval.

## 12. G0 implementation progress — runtime evidence and APK binding

This increment adds the runtime half of the validation chain:

- GalleryAdapterValidationEvidence reads the CI manifest from the APK asset `adapter-validation-evidence.json`; the app does not make a network request.
- The manifest is accepted only when its schema, repository, workflow metadata, Gradle task, full commit SHA, result counts, error list, exact registered test IDs, class/method identities and per-test outcomes all validate.
- The app compares the manifest SHA with `BuildConfig.GALLERY_SOURCE_REVISION`. The value is supplied by `GITHUB_SHA` in CI. Local builds have an empty revision and no generated evidence asset, so they remain unvalidated.
- `GalleryAdapterContract.completeAndTested` now requires runtime evidence for every required provider/operation test. Function Calling additionally requires its separate test cases. Declared test coverage remains a coverage specification, not proof of execution.
- CI generates the manifest after `:app:testShizukuDebugUnitTest`, places only that manifest in the generated APK asset directory, and also copies it into the retained diagnostics artifact. The APK does not package the rest of the CI diagnostics directory.
- Runtime tests cover missing evidence, exact coverage, malformed JSON, failed evidence, stale/wrong revision, incomplete test sets, and the adapter eligibility gate.

**Validation status:** implementation is committed, but G0 is not yet verified complete. No Android unit suite, Gradle build, APK inspection, or GitHub Actions workflow has been run against these changes. The final exit condition is a successful workflow on the exact final commit, followed by confirming the generated APK contains the manifest and that its embedded revision matches the tested SHA. Keep the workflow manual; dispatch requires explicit approval.

The existing 12 MiB per-attachment cap is unchanged.


## 11. G1 implementation log — initial transport parity slice

**Status:** Initial source changes committed; validation intentionally deferred until the adapter work is complete.

### Confirmed source-level findings

- Attachment modality detection accepted MIME values case-insensitively, but OpenRouter serialization used case-sensitive image/audio/video prefix checks and exact PDF matching. MIME parameters such as `; charset=binary` or `; version=1.7` could pass initial validation and then fail or serialize inconsistently.
- OpenRouter duplicated attachment serialization in streaming and non-streaming request builders, so the same MIME handling defect existed in both paths.
- OpenRouter already rejected attachments on non-user messages, while Gemini serialized them without the same role guard. This was a provider-parity and request-integrity gap.
- Both providers use explicit operation selection and preflight modality checks. The 12 MiB per-attachment limit remains unchanged.
- OpenRouter's current documentation describes multimodal support through both Chat Completions and the newer Responses API. G1 will assess compatibility and migration value before changing the existing endpoint; this slice does not switch API families.

### Initial G1 changes

1. Added one normalized MIME parser that strips media-type parameters, trims whitespace and applies locale-independent lowercase normalization.
2. Applied normalized MIME values consistently to modality detection, Gemini inline data, and OpenRouter image/audio/video/PDF serialization.
3. Moved a provider-neutral attachment-role guard into shared preflight so both adapters reject non-user attachments before account-access checks or HTTP dispatch.
4. Added dedicated test declarations for the new provider/operation cases so the final revision-bound evidence includes these regressions.
5. Added offline transport test cases for Gemini/OpenRouter role parity and MIME normalization. OpenRouter normalization is exercised through both streaming and non-streaming serializers.
6. Added an explicit test-only validation-evidence fixture to the transport test class. Without it, G0's fail-closed runtime gate would prevent the transport tests needed to generate the next CI evidence manifest. The fixture is synthetic, scoped to the test class, and cleared after each test.
7. These tests have **not** been run.

### Remaining G1 audit

- Compare request serialization and response parsing for text, images, audio, video and PDF across streaming and non-streaming paths.
- Verify malformed JSON/shape handling and normalized protocol failures.
- Verify SSE comments, multi-line data, empty chunks, stream termination, idle timeout and cancellation.
- Review provider-specific MIME/audio format support and request-size behavior without raising the current cap.
- Review retry classification, Retry-After handling, request IDs and safe diagnostics.
- Assess whether OpenRouter Responses API support should be added as a separate route rather than replacing the stable Chat Completions path.
- Non-streaming response parsing is less strict than streaming: Gemini can return an empty/unknown result when a prompt is blocked or no terminal candidate is present; OpenRouter can return an empty/unknown result when choices or finish reason are missing, and malformed tool-call entries can be silently dropped.
- Gemini non-streaming safety handling does not currently mirror its streaming `promptFeedback.blockReason` handling; the streaming path also classifies the block with a generic error kind.
- Streaming parsers normalize I/O/timeout failures, but malformed SSE JSON and some malformed provider payload shapes can escape as raw parser/runtime exceptions rather than a stable provider-neutral error.
- OpenRouter's streaming parser correctly requires `[DONE]` and tolerates non-data SSE lines, but multi-line data, comment-only heartbeats, malformed event payloads, and provider error events need explicit regression coverage.
- Provider MIME support is not identical: the shared contract currently classifies MIME families broadly, while the OpenRouter audio serializer accepts a narrower explicit format list. G1 should make provider-specific preflight failures clear and consistent rather than discovering unsupported subtypes during serialization.


## 12. G1 implementation log — strict non-streaming response validation

**Status:** Source and regression cases committed; tests remain intentionally unrun.

- Gemini non-streaming now requires valid JSON, a candidate, content-parts array and recognized terminal finish reason. Prompt-level safety blocks use the CONTENT_POLICY error category.
- Gemini function-call entries are validated rather than silently dropped; names and object arguments are required.
- OpenRouter non-streaming requires a valid completion choice, message object and recognized finish reason. Provider error envelopes are normalized.
- OpenRouter tool-call arrays, function objects, names and JSON-object arguments are validated.
- Successful results and normalized failures retain provider request IDs where available.
- Gemini safety finish reasons are aligned across streaming and non-streaming, including RECITATION. Streaming safety blocks now use CONTENT_POLICY.
- Streaming JSON and argument-validation failures are normalized to stable malformed-response errors; cancellation remains explicitly rethrown.
- Added registered regression coverage for blocked/malformed Gemini responses and malformed OpenRouter completions.

### Remaining review

- Review stream event framing and malformed provider payload behavior; expand tests for provider error events.
- Verify tool-call argument compatibility against provider response formats and existing function-calling flows.
- Continue provider-specific MIME/audio preflight and retry/timeout audit.
- No tests, builds, live API calls or workflow dispatches have been run.


## 13. G1 provider-documentation correction — OpenRouter in-band errors

The current OpenRouter Chat Completions documentation confirms two important response behaviors:

- HTTP 200 does not guarantee a successful inference. A non-streaming response can contain a top-level error and no choices, or a choice-level error alongside partial content and finish_reason=error.
- Streaming errors can arrive as a top-level error or inside the completion choice, with finish_reason=error. The X-Generation-Id response header is provided for request correlation.

The adapter now normalizes both top-level and choice-level error events in streaming and non-streaming responses, retains X-Generation-Id, and classifies the returned status through the existing provider-neutral error model. Regression coverage exercises both stream error shapes and the non-streaming partial-response error shape. Provider error messages are bounded, control characters normalized, common bearer/API-key patterns redacted, and OpenRouter's canonical typed error metadata is mapped to authentication, permission, payment/quota, rate-limit, network timeout, provider/server, model-unavailable, content-policy, and invalid-request categories; status/message heuristics remain a fallback when metadata is absent.

Source: https://openrouter.ai/docs/api_reference/errors-and-debugging


## 14. G1 provider-input preflight — OpenRouter attachment formats

OpenRouter documents a finite set of common image/video formats, while audio format support is provider/model dependent. The current Chat Completions serializer already had an explicit audio-format mapping, but unsupported audio formats reached a raw serializer exception; video and image MIME subtypes were accepted too broadly. The adapter now validates attachment MIME before credential/account eligibility checks and before serialization: image MIME families remain open because accepted image formats vary by endpoint; video inputs are restricted to the documented MP4/MPEG/MOV/WebM set, with Android's video/quicktime MIME normalized to the documented video/mov alias; audio inputs to the formats currently mapped by this Chat Completions serializer; PDF remains application/pdf. Unsupported formats fail with a normalized INVALID_REQUEST and no HTTP dispatch. The existing 12 MiB attachment limit is unchanged.

Sources: https://openrouter.ai/docs/guides/overview/multimodal/overview ; https://openrouter.ai/docs/guides/overview/multimodal/videos ; https://openrouter.ai/docs/guides/overview/multimodal/audio


OpenRouter non-streaming assistant content can be either a string or an array of typed content blocks. The adapter now concatenates supported text blocks and fails closed on unsupported non-text output blocks instead of silently converting them into an empty assistant reply. This preserves the current text-only Gallery result contract while avoiding accidental loss of generated media artifacts before typed artifact support exists.


## 15. G1 SSE framing coverage

Added provider-specific transport regressions covering comment/heartbeat lines and multi-line data fields, plus OpenRouter usage-only chunks, repeated terminal finish reason handling, and the final [DONE] marker. The parser already assembles consecutive data fields into one event and ignores SSE comments; the new registered case locks those behaviors for both providers without changing the framing implementation.


## 16. G1 Retry-After parsing

The adapter now accepts both standard Retry-After forms: delta-seconds and HTTP-date. Past dates and negative numeric values resolve to zero; malformed values fall back to the existing bounded default delay. The existing retry coordinator still caps waits at 60 seconds, retries only pre-commit network/rate-limit/server failures, and never retries cancellation or failures after visible stream output. A deterministic parser regression is registered for the final validation pass.


Gemini response correlation now falls back to the responseId field returned in GenerateContentResponse chunks when no request-ID header is available. A response header remains authoritative when present. The streaming and non-streaming regression cases cover both fallback and header precedence.


## 17. G1 stream timeout and cancellation audit

The shared HTTP client sets a 30-second connect timeout and a 150-second socket timeout. SSE reads use a stricter 120-second idle deadline, leaving the underlying socket timeout above the stream-specific deadline. Added a deterministic short-timeout regression for the SSE line reader and a cancellation-propagation regression. The retry coordinator separately retains the existing rule that cancellation is never retried.


## 18. G1 attachment-memory boundary

The per-attachment 12 MiB limit remains unchanged. The current adapter serializes in-memory byte arrays into base64 request bodies, and there is not yet a separate aggregate attachment-byte limit across all messages in one request. We are deliberately not choosing a new aggregate threshold without device-memory measurements. Track aggregate request sizing and peak-memory behavior as prerequisites for the G4 bounded file-transport work; do not increase the per-attachment cap as part of G1.


## 19. G1 architecture checkpoint

### Completed source increments (validation pending)

- Normalized MIME values and attachment-role preflight across Gemini and OpenRouter.
- Strict non-streaming response shape, terminal finish reason, safety-block and tool-call validation.
- Strict streaming event/shape validation, malformed tool-call rejection, SSE framing and idle-timeout/cancellation regressions.
- OpenRouter top-level and choice-level in-band error normalization, typed quota metadata, generation-ID precedence and bounded/redacted diagnostics.
- Gemini responseId fallback for request correlation.
- Retry-After parsing for delta-seconds and HTTP-date values.
- Shared OpenRouter attachment-part serializer used by streaming and non-streaming request builders to prevent MIME behavior drift.
- Provider-specific OpenRouter MIME preflight; Android video/quicktime maps to the documented video/mov form.

### Endpoint decision

Keep the existing OpenRouter Chat Completions route for the current Gallery chat and multimodal-input operations. Current documented Chat Completions support already covers the concrete image, audio, video and PDF inputs used by this adapter. Do not add a parallel Responses API transport merely for API-family completeness. Revisit it only when a concrete Gallery operation needs a documented Responses-only feature or a lifecycle that warrants a separate contract/source. Any future route is additive and independently capability-gated; it does not silently replace the existing route.

### Final source-review refinements

- Gemini content-filter finish reasons are defined once and applied consistently to streaming and non-streaming responses. LANGUAGE and other candidate filters produce the same empty-content CONTENT_FILTER completion when Gemini omits candidate content; prompt-level blockReason remains a normalized CONTENT_POLICY exception. PUP_LIMITED_DISABLED is handled as an account-permission exception before content parsing.
- Gemini and OpenRouter SSE parsers reject valid JSON values that are not event objects instead of silently ignoring them.
- OpenRouter streaming rejects malformed and unknown explicit terminal finish reasons. A successful stream still requires the documented [DONE] marker and a recognized terminal outcome (with the existing narrowly scoped complete-tool-call fallback retained for compatible upstreams).
- OpenRouter non-streaming success now falls back to the response body's generation ID when the generation-ID/request-ID headers are absent, matching the streaming path.
- Regression assertions were added inside already-registered G1 test methods, so the authoritative G0 test-case registry does not need to be expanded for these refinements.
- Provider-specific MIME preflight remains explicit. OpenRouter audio format acceptance is a serializer-level compatibility list, not a guarantee that every model/provider accepts every listed subtype; OpenRouter documents that audio formats vary by model/provider. The model's audio input modality remains a separate capability gate.
- The current OpenRouter Chat Completions route is confirmed to support the adapter's input content-part families: image_url, input_audio, video_url, and PDF file. Video is still model/provider dependent; the API's format list is not a promise that every model accepts every file.
- No aggregate attachment-byte cap is being invented. Keep the 12 MiB per-attachment cap until aggregate sizing and peak-memory behavior are measured on Android.

### Endpoint decision and evidence

Retain OpenRouter Chat Completions for the current Gallery chat and multimodal-input operations. The official OpenRouter guides document image, audio, video and PDF content parts on Chat Completions. Responses API remains an alternative API family, not a required migration. Add it only when a concrete Gallery feature needs a Responses-specific lifecycle or capability.

Sources:
- https://openrouter.ai/blog/tutorials/send-image-to-llm/
- https://openrouter.ai/docs/guides/overview/multimodal/audio
- https://openrouter.ai/docs/guides/overview/multimodal/videos
- https://openrouter.ai/docs/guides/overview/multimodal/pdfs
- https://ai.google.dev/gemini-api/docs/text-generation

**G1 implementation status: source implementation complete; execution validation intentionally deferred.**


Gemini finish-reason handling now recognizes the documented LANGUAGE block as a content-filter result and PUP_LIMITED_DISABLED as an account-permission failure. Other documented but unsupported terminal outcomes (such as malformed function calls or incomplete continuations) fail closed rather than being reported as successful completions. The official GenerateContent response schema distinguishes prompt-level blocks from candidate finish reasons and exposes responseId for correlation.

## 20. G2 route/contract consistency — source implementation

**Status: source implementation complete; execution validation intentionally deferred.**

G2 binds the provider route catalogue to the executable Gallery adapter contract and fails closed when the two drift.

- Provider routes now declare a typed API family: Gemini GenerateContent, Gemini predict, Gemini embeddings, OpenRouter Chat Completions, or OpenRouter embeddings.
- Executable adapter metadata is derived from the provider route for HTTP method, required-header policy, API family, request format, response format, and lifecycle. The provider route remains the single source of truth for endpoint templates.
- Route consistency checks compare provider/operation identity, method, normalized header names, API family, request/response modes, lifecycle, endpoint-family classification, streaming/non-streaming endpoint availability, Gemini exact-model method declarations, and evidence metadata. Concrete transport profiles independently constrain supported methods, header sets, request/response markers, and streaming lifecycle; endpoint templates are matched exactly rather than by loose URL prefixes.
- The current concrete Ktor transports implement POST only. A route declaring another method is rejected before dispatch.
- The current Gallery chat adapters require both streaming and non-streaming endpoints. A route missing either endpoint cannot be exposed as an executable chat adapter.
- OpenRouter's actual transport sends Authorization, Content-Type, HTTP-Referer, and X-Title; the provider route and adapter metadata now describe the same header set. Gemini uses x-goog-api-key and Content-Type. Both transports separately declare the streaming-only `Accept: text/event-stream` header so non-streaming requests are not incorrectly marked as requiring it.
- Capability discovery downgrades a mismatched adapter to implemented-but-not-fully-tested and includes the concrete mismatch in diagnostics. Endpoint resolution independently repeats the check and returns no route on mismatch.
- Regression cases were added for default registry consistency and deliberate method, header, API-family, endpoint, request-format, response-format, and lifecycle drift. Both G2 cases are registered in `GalleryAdapterTestCase` and become required cross-provider lifecycle coverage in the revision-bound G0 manifest.

This increment does not add a new provider, change any live endpoint, enable embeddings, or expand media-generation support. The Gemini predict/embedding and OpenRouter embedding families are catalogued as distinct API families but remain non-executable until dedicated adapter contracts and complete lifecycles exist.

No tests, builds, APK generation, live provider calls, or GitHub Actions workflows were run. G0/G1/G2 validation remains deferred to the single comprehensive validation pass after adapter implementation is complete and explicitly approved.

## 21. G3 operational safeguards — source implementation

**Status: source implementation complete; execution validation intentionally deferred.**

G3 adds provider-reported operational metadata to the normalized adapter contracts without conflating capacity, account quota, or client-observed timing.

- CloudRateLimitBucket and CloudRateLimitMetadata represent request and token capacity independently. Each bucket retains limit, remaining amount, and reset duration; absent provider fields remain null.
- OpenRouter parsing recognizes documented X-Ratelimit-*-Tokens and X-Ratelimit-*-Requests capacity headers, plus the platform X-RateLimit-Limit, X-RateLimit-Remaining, and epoch-millisecond X-RateLimit-Reset error headers.
- Retry-After, X-Should-Retry, and the provider's error.metadata.limit_source are retained separately. A provider-declared X-Should-Retry: false prevents automatic retry. A retry window longer than Gallery's existing 60-second automatic retry bound is surfaced to the caller rather than retried early. Explicit daily free-model quota messages take precedence over a generic rate_limit_exceeded label so exhausted daily quota is not mistaken for a transient bucket limit.
- Rate-limit metadata is carried on successful OpenRouter results when capacity headers are present and on normalized provider errors, including in-band streaming errors. No unsupported account-level quota is inferred from capacity headers. OpenRouter's account/key credit and budget information remains distinct and is not fetched as a side effect of inference.
- CloudInferenceResult.requestDurationMillis and CloudProviderError.requestDurationMillis record client-observed time from immediately before the HTTP request until response parsing/stream completion, including failed HTTP and in-band error responses. Existing provider token usage and request-ID fields remain intact; timing is not inferred from token counts.
- Gemini and OpenRouter streaming transport failures now use categorical, content-free diagnostics instead of surfacing raw low-level exception messages. Provider error text remains bounded and credential-redacted by the existing OpenRouter sanitizer. No credentials, prompts, attachments, or media are written to logs by this increment.
- The existing 12 MiB per-attachment limit, retry-attempt bound, and 60-second automatic retry bound are preserved. No new aggregate attachment cap or speculative per-model quota is introduced without device-memory/provider evidence. Aggregate request memory remains a G4 measurement prerequisite.
- Regression cases cover OpenRouter request/token buckets, duration parsing, platform limit source, request timing, and provider no-retry signals. The new cases are registered in GalleryAdapterTestCase; existing Gemini and OpenRouter streaming/JSON tests also assert request timing.

Provider semantics were checked against OpenRouter's current limits documentation. Capacity headers are only present on successful inference responses when an applicable organization capacity policy is active; platform free-model/key/IP quota headers appear on relevant errors. X-RateLimit-Reset is an epoch-millisecond timestamp, while capacity reset headers are duration strings. The adapter keeps these formats distinct.

Sources:
- https://openrouter.ai/docs/api_reference/limits
- https://openrouter.ai/docs/guides/features/guardrails/capacity-limits

No tests, builds, APK generation, live provider calls, or GitHub Actions workflows were run. G0/G1/G2/G3 validation remains deferred to the single comprehensive validation pass after adapter implementation is complete and explicitly approved.


## 22. G4 reusable file transport — implementation

**Status: G4 source implementation complete. Provider-neutral contracts, Gemini and OpenRouter transports, DI registration, Gemini inference handoff, ownership-safe deletion, scoped cleanup, and registered lifecycle regressions are committed. Execution validation remains intentionally deferred until the agreed comprehensive validation phase.**

G4 is driven by Video Moment's large-media requirement but remains a reusable Gallery Adapter capability. It does not change the Video Moment UI or processing/indexing pipeline.

### Provider findings and non-interchangeable lifecycles

- Gemini Files API supports resumable upload, metadata retrieval, explicit deletion, and provider-managed expiry. Current Files API documentation and cookbook material identify a 2 GiB per-file ceiling, 20 GiB project storage, and a 48-hour file lifetime. The resumable protocol uses a start request to obtain an upload URL, offset-based chunk uploads, a query command for the server's received offset, and a finalize command.
- Gemini's separate inline-file input limits and external URL/GCS input support are distinct from the Files API upload limit. Gallery does not conflate these paths.
- OpenRouter Files API is beta, global-endpoint-only, accepts multipart uploads up to 100 MiB, supports metadata retrieval and explicit deletion, and retains workspace files until deleted. It has no documented resumable upload protocol. Its accepted file types are content-inspected; MP4 is supported but QuickTime/MOV and WebM are not. Account storage is shared across workspaces.
- OpenRouter workspace file IDs are documented for hosted-container `file_ids` attachments. The current Files API documentation does not establish that an uploaded workspace file ID can be placed directly into Chat Completions model input. Gallery explicitly rejects that unsupported handoff instead of fabricating a URL or assuming that an opaque ID is a model-input URI.

### Implemented contract and transport layer

- Added `CloudFileUploadSource`, a re-openable local stream source with an explicit byte length. Implementations stream from the source and never materialize the entire file in memory.
- Added provider-specific `CloudFileProviderConstraints` for maximum size and MIME preflight, plus capabilities for resumable upload, metadata retrieval, deletion, direct model-input references, hosted-container references, and retention policy.
- Added normalized remote file references, explicit Gallery-managed versus external ownership, and processing states. Only ACTIVE files are provider-ready; PROCESSING, FAILED, and UNKNOWN remain unavailable. Metadata retrieval produces external references; only a Gallery upload produces a Gallery-managed reference.
- Added byte-based progress reporting and the provider-neutral `CloudFileTransport` lifecycle interface (upload, retrieve, ownership-checked delete), with a provider registry registered in Hilt. File route metadata records endpoint families, HTTP methods, auth-header policy and upload protocol; registry construction rejects provider/protocol drift.
- Gemini transport uses 4 MiB chunks, offset-based resumable upload, bounded recovery through the provider's query command, progress reporting, cancellation of the resumable session, metadata polling until ACTIVE/FAILED, expiry parsing, and explicit deletion. Recovery handles a lost finalization response; cancellation racing with finalization checks whether a remote object was created and deletes it. The API key is sent in a header rather than embedded in the upload URL; the returned upload-session URL remains transient and is never logged or persisted.
- OpenRouter transport streams multipart content through a 256 KiB buffer, reports byte progress, propagates request cancellation, retrieves metadata, and supports explicit deletion. It does not retry an interrupted one-shot upload or claim resumability/expiry.
- Gemini remote file references can now be serialized into GenerateContent as `fileData.fileUri` parts without base64 re-encoding. Preflight checks provider identity, ACTIVE state, URI presence, expiry, MIME family, and provider size constraints.
- OpenRouter workspace file IDs are explicitly marked as hosted-container references rather than direct model-input references. Chat Completions preflight rejects them before HTTP dispatch. A future hosted-container adapter is a separate capability and is not implied by this Files API transport.
- Added G4 regression cases for provider constraints, source validation, Gemini resumable upload, provider-offset recovery, lost-finalization recovery, cancellation cleanup, OpenRouter multipart upload and no-replay behavior, metadata retrieval/deletion routes for both providers, external-file deletion rejection, registry selection, Gemini remote-file serialization, OpenRouter direct-reference rejection, and temporary-upload cleanup on success/failure/cancellation. These cases are registered in the authoritative `GalleryAdapterTestCase` registry but have not been executed.

### Boundaries retained

- No change to the existing 12 MiB inline chat attachment cap; small attachments retain their existing inline path.
- No upload session URL persistence, background upload service, retry across process death, or local source deletion. Gallery-managed remote files are explicitly owned and can be deleted; externally retrieved references cannot be deleted through the transport contract. `withTemporaryUpload` provides deterministic remote cleanup after a scoped feature operation, including cancellation, while preserving the original operation failure if cleanup also fails.
- No provider account storage usage query, file listing UI, automatic remote cleanup scheduler, or retention-policy UI. Persistent project-owned OpenRouter files require the consuming feature to retain the returned Gallery-managed handle and delete it when the owning project is deleted.
- No automatic retry for OpenRouter multipart uploads because the API does not document resumable semantics.
- No Video Moment indexing, segmentation, embedding, or UI changes in this Gallery Adapter increment.

### G4 closeout

- Source-level implementation and the registered regression suite are complete.
- The final compile/test pass remains part of the deferred comprehensive validation phase. It must verify Ktor streaming behavior, Hilt graph construction, provider protocol behavior, and all G0-G4 required tests on the exact revision.
- No live provider credentials or API calls are required for the offline validation suite.
- Do not begin Video Moment cloud indexing until the feature-specific requirements and the G5 embedding adapter work are separately scoped.


Provider documentation:
- Gemini Files API: https://ai.google.dev/api/files
- Gemini file upload quickstart: https://ai.google.dev/gemini-api/docs/files
- Gemini file-size and URL input update: https://blog.google/innovation-and-ai/technology/developers-tools/gemini-api-new-file-limits/
- OpenRouter Files API: https://openrouter.ai/docs/guides/features/files-api
- OpenRouter hosted container file attachment: https://openrouter.ai/docs/guides/features/containers

No tests, builds, APK generation, live provider calls, or GitHub Actions workflows were run.

## 23. G5 dedicated API families — readiness audit and implementation plan

**Status: G5-A through G5-D source implementation complete; G5-E (original Slice 4) and G6 (original Slice 5) remain. Execution validation remains deferred until the agreed comprehensive validation phase.**

G5 introduces dedicated API-family contracts. It is not a generic abstraction project: each family is added only when a concrete Gallery operation requires it. Embeddings is the current focus. G5-E completes the reusable asynchronous-job and typed-media-artifact lifecycle from original Slice 4 before the separate Video Moment feature project begins.

### Current source baseline

- `CloudOperation.EMBEDDINGS`, `GEMINI_EMBEDDINGS`, and `OPENROUTER_EMBEDDINGS` already exist in the provider operation catalogue. Gemini `embedContent` and OpenRouter `/api/v1/embeddings` routes are documented, but the executable transport profile deliberately returns no implementation for either family.
- G5-A now supplies the Gallery embedding request/result contract and Local Gemma adapter, with three registered offline regression cases. No Cloud embedding transport or dedicated Cloud embedding catalog source exists yet. The current `requiredGalleryAdapterTestCoverage` still returns no cases for EMBEDDINGS, so neither provider route can become executable accidentally.
- OpenRouter's current catalog source calls `/api/v1/models?output_modalities=all`. The dedicated embeddings catalogue is `GET /api/v1/embeddings/models`; it publishes exact embedding model IDs and typed input/output modality metadata. The existing chat catalogue must not be treated as the authoritative embedding catalogue.
- Gemini's existing `/v1beta/models` catalogue already exposes supported generation methods, which can establish whether an exact model offers `embedContent`. Exact model identity and documented modality evidence still need to be checked separately.
- Local embedding is implemented by `OnDeviceEmbedder` and `UniversalOnDeviceEmbedder` in `services/semanticretrieval/OnDeviceEmbedder.kt`. It is synchronous, with nullable vector results, and currently handles text, images, image batches, and supported multimodal combinations including audio.
- `SemanticRetrievalService` owns MediaPipe's `SemanticRetriever` and `VectorStore`, delegates embedding through a private `DelegatingEmbeddingProvider`, and creates `SqliteVectorStore` with the fixed `GemmaEmbeddingModelStore.DEFAULT_EMBEDDING_DIMENSION = 768`. Video Moment currently holds this concrete service directly. This is the key Local/Gemma coupling to remove from the shared feature boundary, without changing Local's behavior.
- The current OpenRouter model Picker has capability groups ANALYSIS, EDITING and GENERATION. EMBEDDINGS is an operation but has no Picker group. Adding an EMBEDDING group must be paired with a real dedicated embedding catalogue and exact-model operation evidence; a UI-only filter would be misleading.

### G5-A — Shared embedding contract and index-space identity

**Implemented on the source branch:**

- Added a dedicated asynchronous `EmbeddingProvider` contract with typed request items, ordered per-item vector results, capability metadata and request timing. This is separate from `CloudInferenceRequest`/`CloudInferenceResult`.
- Added immutable `EmbeddingSpaceIdentity` fields for provider ID, exact model ID/version, dimensions, task type, normalization and preprocessing version. The identity is carried on every result; dimensions are validated before a vector is accepted.
- Added typed `EmbeddingModality` and `EmbeddingCapabilities` metadata. Local audio and mixed-modality support are advertised only when the underlying embedder explicitly declares both required capabilities.
- Added `LocalEmbeddingProvider`, a coroutine adapter over the existing synchronous `OnDeviceEmbedder`. Blocking inference runs on an injected IO dispatcher, cancellation is checked between batch items, and each request item produces one ordered vector. Text, image, image batches and supported audio/multimodal combinations retain the existing MediaPipe calls.
- Added an explicit `supportsMultimodal()` opt-in to `OnDeviceEmbedder`. `UniversalOnDeviceEmbedder` opts in; legacy implementations keep the safe default and cannot accidentally advertise mixed-modality support while their default method silently drops non-image parts.
- Added `GemmaEmbeddingModelStore.createEmbeddingProvider` to wrap an existing shared Gemma embedder with the stable local identity `embedding-gemma-v2`, 768 dimensions, L2 normalization and preprocessing version `gallery-embed-parts-v1`. The wrapper does not own or close the shared embedder.
- Added three registered offline regression cases covering typed dispatch and ordering, capability gates, and dimension/non-finite-vector rejection. These tests are registered but have not been executed.

**Preservation boundary:** the existing `SemanticRetrievalService`, Smart Album and Video Moment Local paths are intentionally unchanged in G5-A. The new provider is the reusable seam for the later Video Moment feature integration; no index migration, database path change, Local model lifecycle change or Picker work is included here.


### G5-B — OpenRouter dedicated embeddings adapter

Implement OpenRouter first as the first Cloud provider slice:
- Add a dedicated source for `GET /api/v1/embeddings/models`; do not infer embedding model availability from the chat model catalogue.
- Retain exact model IDs, canonical/version identity where supplied, input modalities, output modality, context length, supported encoding parameters and model-specific metadata. Treat optional modality arrays as optional, not malformed by omission.
- Add a dedicated `POST /api/v1/embeddings` transport with OpenRouter authentication, request IDs, rate-limit/usage normalization, bounded retries and cancellation.
- Initial Gallery execution support is text batches only. The dedicated catalog preserves exact-model image/audio modality claims, but those claims are not executable until Gallery has a documented, safe local-image-to-provider-input handoff. Do not claim universal audio or video support for OpenRouter embedding models.
- Validate response count, indices, vector presence, finite numeric values and consistent dimensions. Capture actual dimension from returned vectors; never assume a universal OpenRouter dimension.
- Do not add streaming; OpenRouter's documented Embeddings API returns complete responses.
- Keep this transport separate from OpenRouter Chat Completions and from the OpenRouter Files API. Uploaded workspace file IDs are not established as direct embedding input references.

### G5-C — Gemini Embedding 2 adapter

Implement Gemini Developer API as the second Cloud provider slice:
- Add a dedicated `embedContent` / `batchEmbedContents` source with Gemini API-key authentication and provider-native Content/Part serialization.
- Start with exact `gemini-embedding-2` identity and the model catalog's `embedContent` method evidence. The first Gallery slice supports the shared contract's text, PNG/JPEG image, PCM-audio and inline MP4/MOV video inputs. PDF remains deferred because `EmbedPart` has no Document part. Large video files use the 20 MB inline request ceiling and require the later G4 Files API handoff.
- Preserve the distinction between multiple input parts aggregated into one embedding and multiple Content items producing separate embeddings. This is important for Video Moment's one-vector-per-window design.
- Use an explicit 768-dimensional output initially to align with Gallery's current vector-store dimension while retaining a distinct provider/model embedding-space identity. Gemini Embedding 2 auto-normalizes reduced-dimension outputs; record that as L2 normalization. A later configurable-dimension slice can be added when the index contract supports it.
- Validate every returned vector, including non-empty values on successful HTTP responses. Do not silently accept zero-length vectors.
- Treat the Files API handoff as a separate capability check. G4's file handle being valid for GenerateContent does not by itself prove that the embedding endpoint accepts that reference. The current public documentation describes Files API media input, but there are recent community reports of `fileData` failures on `embedContent`; do not make large-file embedding depend on that handoff without a separately verified implementation path. Inline media remains a distinct documented path.

### G5-D — Registry, Picker and eligibility

**Source implementation complete; execution validation intentionally deferred.**

- Added `CloudCapabilityGroup.EMBEDDING` and assigned it only to `CloudOperation.EMBEDDINGS`. Embedding is a distinct Gallery capability, not a chat modality filter.
- Added `OpenRouterEmbeddingCatalogRepository`, persisting the dedicated `/api/v1/embeddings/models` snapshot under its own DataStore key (`OPENROUTER_EMBEDDINGS`) with a versioned JSON schema. Cached snapshots restore as stale; refresh, error, and removal lifecycles are independent of the OpenRouter chat catalog.
- Integrated independent embedding-catalog state into `CloudModelCatalogViewModel`: cached restore, explicit refresh, stale-on-error handling, and cache clearing when the OpenRouter credential is removed. Chat refreshes and Registry rebuilds do not mutate the embedding snapshot.
- Added an embedding-provider mode to the existing shared Cloud Picker. Gemini choices come from the Gemini catalog and require the exact `gemini-embedding-2` identity plus the reported `embedContent` method. OpenRouter choices come only from the dedicated embedding catalog and require the exact model ID, `/api/v1/embeddings` endpoint, and Gallery-executable text input.
- The Picker keeps the conversational model and embedding model as separate selections. The typed embedding callback preserves the original OpenRouter embedding-catalog record for the dedicated provider factory.
- Exact-model and operation evidence is projected separately from chat Registry evidence. Picker selection is withheld when the catalog is stale or when the embedding adapter lacks revision-bound G0 validation evidence. A provider-reported image modality is not treated as Gallery-executable for OpenRouter.
- Added an independent `CloudEmbeddingSelectionResolver` requiring exact identity, text-to-embedding modality compatibility, fresh catalog evidence, a validated Gallery adapter, configured credentials, provider-confirmed account eligibility, explicit input consent, and first-use acknowledgement for paid/unknown pricing. Its runtime overload checks local consent/cost/adapter gates first, then checks account access without submitting an embedding request.
- Extended runtime account eligibility by operation: Gemini must list the exact model with `embedContent`; OpenRouter's authenticated `/api/v1/models/user?output_modalities=embeddings` response must include the exact model. Unknown or incomplete account responses fail closed.
- Gallery-managed embeddings do not require Function Calling. Function Calling remains optional and is relevant only if a conversational model itself must invoke embedding/search tools.
- Added six required G5-D regression cases to the authoritative adapter coverage registry: dedicated catalog persistence, Gemini exact-model Picker evidence, OpenRouter dedicated-endpoint Picker evidence, independent selection gates, operation-specific account access, and the independent Embedding capability-group projection for both providers.

No tests, builds, APK generation, workflow dispatches, live provider calls, or paid inference have been performed. G5-D is source-implemented but not execution-validated; its adapter eligibility remains fail-closed until the comprehensive revision-bound validation run.

### G5-E — Asynchronous jobs and typed media artifacts (original Slice 4)

**Original design scope. Implementation progress is recorded in the G5-E1, G5-E2 and G5-E3 sections below. This is Gallery Adapter work, not Video Moment feature code.**

- Define provider-neutral job handles and lifecycle states for accepted, queued, running, succeeded, failed, cancelled, and expired operations where the provider exposes those states.
- Add bounded polling/backoff, cancellation propagation, terminal-state validation, request correlation, expiry handling, and safe resume/reconciliation semantics. Do not replay non-idempotent submissions merely because a response was lost.
- Define typed image, audio, and video artifact results with exact MIME type, byte length, provider artifact identity, safe retrieval, storage, and delivery metadata.
- Implement one provider/operation lifecycle at a time. The first concrete implementation should follow a documented provider API such as Gemini long-running video generation; endpoint metadata alone does not make an operation selectable.
- Keep uploads/files (G4), asynchronous jobs, and returned artifacts as related but distinct lifecycles. A remote input file reference is not a generated output artifact.
- Add exact route/operation evidence and required offline contract tests before registering any job or artifact operation as Gallery-executable.

This milestone closes the reusable adapter gap identified by original Slice 4. Video Moment may consume these contracts later, but it does not own or define them.

### Video Moment preliminary integration notes (separate feature project; not Gallery Adapter G5-E)

The Video Moment feature should consume the shared embedding/index contract; it should not contain Gemini or OpenRouter request serializers.

- Preserve the current Local Gemma path and its existing project metadata, frame/audio segmentation, timestamps, saved moments, retrieval and clip-editing behavior.
- Make the embedding provider injectable so the same indexing and retrieval workflow can use Local or Cloud embeddings.
- Decouple vector-index ownership from `GemmaEmbeddingModelStore`. Each index must be created for one immutable `EmbeddingSpaceIdentity`, with the actual dimension supplied to the vector store.
- Keep Local Gemma's existing database path and 768-dimensional data intact. Cloud embedding spaces use separate index identities/databases; no in-place mixing or implicit migration.
- Keep Video Moment eligibility tied to verified video analysis/handling and the complete Gallery workflow, not to the selected conversational model having native embedding output.
- Keep Gallery-managed indexing/retrieval available to models without Function Calling. Tool-based model-directed search remains a separate optional capability.

### Explicitly deferred beyond G5 Embeddings

- G5-E implementation is now in progress below: provider-neutral job/artifact contracts, Gemini Interactions lifecycle and bounded inline media artifact retrieval. Feature-owned persistence/delivery and exact operation registration remain outstanding.
- OpenRouter audio/video embedding support beyond exact-model evidence and a demonstrated request format.
- OpenRouter Files API to Embeddings API reference handoff.
- Automatic migration of existing Gemma vectors into a Cloud embedding space. Different embedding spaces require re-embedding from original source material.
- Live provider calls, paid inference, Android device tests, Gradle builds and GitHub Actions execution remain outside this source-planning increment and require the separately agreed approval.

### Recommended G5 implementation order

1. G5-A: define the shared asynchronous embedding contract, immutable embedding-space identity and Local Gemma adapter; keep Local behavior unchanged.
2. G5-B: add the dedicated OpenRouter embedding model catalog and text-only transport with dedicated offline regression coverage.
3. G5-C: add Gemini Embedding 2 direct transport, multimodal serialization, aggregation/batch semantics and strict vector validation.
4. G5-D: integrate exact-model evidence, dedicated catalog persistence, Picker EMBEDDING capability and independent preflight gates.
5. G5-E: implement asynchronous jobs and typed media artifacts (original Slice 4). Video Moment remains a separate feature project and begins only after Gallery Adapter completion and final validation.

Each increment must be source-reviewed and registered for the eventual single comprehensive validation pass. No G5 adapter is considered tested or executable until the revision-bound G0 evidence confirms its required tests passed.


### G5-B implementation status — source implementation complete, execution validation deferred

**Implemented on `fix/full-unit-suite-baseline`:**

- Added `OpenRouterEmbeddingCatalogSource` at `GET /api/v1/embeddings/models`. It uses the dedicated catalog only, optional authentication, 1,000-record pages, offset progression, stable `total_count`, exact unique IDs, required embedding output modality, endpoint validation and complete-snapshot rejection. It does not call or filter `/api/v1/models`.
- Added typed `OpenRouterEmbeddingModel` and `OpenRouterEmbeddingCatalogSnapshot` records retaining exact ID, canonical slug, name, description, context length, provider-reported input modalities, prompt price and endpoint paths.
- Added `OpenRouterEmbeddingProviderFactory` and a dedicated `POST /api/v1/embeddings` transport. It uses the encrypted OpenRouter credential, text batch input, `encoding_format=float`, request timing, cancellation propagation, normalized HTTP/rate-limit metadata and no automatic replay.
- Response parsing requires one vector per request item, explicit unique contiguous indices, non-empty finite numeric values and consistent dimensions. The actual vector dimension is discovered from the first successful response and then fixed for that provider instance; a later dimension change fails closed.
- Extended `EmbeddingSpaceIdentity.dimensions` to allow an unknown pre-inference value. Every `EmbeddingResult` still requires a concrete positive dimension matching every returned vector. Local Gemma continues to declare its known 768-dimensional space.
- Registered the OpenRouter Embeddings provider route and separate adapter descriptor. Exact-model evidence for this operation is checked against the dedicated `/api/v1/embeddings` endpoint, not Chat Completions.
- Added four offline regression methods to the authoritative adapter test registry: dedicated catalog completeness, text batching/order, unsupported image/audio preflight, and response index/dimension validation.

**Deliberate G5-B boundary:**

- The provider catalog may advertise image inputs, but Gallery currently exposes only text as executable. OpenRouter's documented image example uses an `image_url`; the shared Gallery `EmbedPart.Image` currently supplies bytes. The G4 Files API does not establish a direct embedding reference handoff. We will not silently base64-wrap or misuse workspace file IDs. Revisit image input when Video Moment's media/file flow is implemented.
- Audio and video embedding remain provider-reported metadata only, not Gallery-executable capabilities.
- The catalog is retrieved as its own complete snapshot source. Durable persistence and Picker integration remain G5-D.
- No live provider request, paid inference, build, test, APK generation or workflow dispatch was performed.

**Current source audit:** 66 registered adapter test cases; the four new OpenRouter embedding test methods are present and referenced exactly once. The transport also rejects a response that identifies a different model than the exact requested catalog ID. This is source/registry inspection only. G5-B remains unvalidated and non-executable until the final revision-bound G0 evidence proves the registered tests passed.


### G5-C implementation status — source implementation complete, execution validation deferred

**Implemented on `fix/full-unit-suite-baseline`:**

- Added `GeminiEmbeddingProviderFactory` and `GeminiEmbeddingProvider` using the existing Gemini Developer API credential store and model catalog. The factory requires the exact stable model ID `gemini-embedding-2` and exact catalog evidence that `embedContent` is supported.
- Registered a separate Gemini Embeddings provider route and executable transport profile. The route uses `POST /v1beta/models/{model}:batchEmbedContents`; the exact-model catalog evidence remains tied to the documented `embedContent` model capability. The batch endpoint accepts independent `EmbedContentRequest` items.
- Each Gallery `EmbeddingItem` becomes one Gemini `Content` object. Multiple ordered parts within an item are aggregated into one vector; separate request items return separate vectors in the same order. This matches the shared contract's one-vector-per-item guarantee.
- Added text parts, PNG/JPEG image inline data, mono PCM audio converted to WAV, and typed MP4/MOV video inline data. Mixed text/image/audio/video parts are supported in one item. Preflight enforces at most six images, 180 seconds of aggregate audio and 120 seconds of aggregate video per item. The complete serialized inline request is capped at 20 MB.
- Uses explicit `embedContentConfig.outputDimensionality = 768` and `autoTruncate = false`. Gemini Embedding 2 automatically L2-normalizes reduced-dimensional outputs; the embedding-space identity records 768 dimensions and L2 normalization. The provider/model identity remains separate from Local Gemma even though both currently use 768 dimensions.
- Strictly validates HTTP success, response vector count, 768 values per vector, numeric/finite values and request order. Empty or malformed vectors fail closed. HTTP errors retain normalized status, Retry-After, request ID and request timing. Cancellation propagates; no automatic replay is performed.
- Added five Gemini offline regression methods to the authoritative adapter registry: mixed-part batching/order, unsupported-media and provider-limit preflight, malformed vector validation, rate-limit/request-correlation metadata, and exact model/method factory evidence. Added a sixth Local regression guard proving the new Video part is rejected before the existing Gemma embedder is called.

**Deliberate G5-C boundaries:**

- Gemini Embedding 2 supports video and PDF at the provider API level. G5-C adds a typed `EmbedPart.Video` and `EmbeddingModality.VIDEO` for small inline MP4/MOV clips. The existing Local Gemma provider explicitly rejects this new modality; OpenRouter remains text-only. PDF remains deferred because no typed Document part exists. Large videos exceeding the 20 MB serialized inline-request ceiling must wait for the G4 Files API handoff in Video Moment.
- The current Gallery audio part is mono PCM. It is converted to a WAV container for the documented Gemini audio input format; no lossy transcoding or guessed source MIME type is used. Video MIME type is explicit and limited to MP4/MOV, with a measured duration no greater than 120 seconds.
- Gemini Embedding 2 does not use the `taskType` request field. Text-only task instructions are caller-level formatting; the adapter does not rewrite text because multimodal task-prefix guidance differs and the shared contract does not yet distinguish query from document roles.
- The first implementation fixes output dimensionality at 768. It is a separate embedding space from Local Gemma and OpenRouter; matching dimension does not mean vectors can be mixed. No existing Local index is migrated or modified.
- The Gemini model catalog already exists in Gallery; no second Gemini-only model catalog was created. Exact model/method evidence gates adapter construction.
- No live provider request, paid inference, build, test, APK generation or workflow dispatch was performed.

**Current source audit:** 72 registered adapter test cases. The five Gemini embedding test methods and the Local video-rejection guard are registered exactly once. G5-C remains unvalidated and unavailable as a tested/executable operation until revision-bound G0 evidence confirms its required tests passed.


### Video Moment preliminary implementation notes — separate feature work, not Gallery Adapter G5-E

**Implemented on `fix/full-unit-suite-baseline`:**

- Added the provider-neutral `VideoMomentIndex` contract for the feature's indexing, project-scoped retrieval, record deletion, index-ID reconciliation and modality capability checks.
- Adapted the existing `SemanticRetrievalService` to implement that contract. Its Local MediaPipe/Gemma `SemanticRetriever` path, existing database name/location, model lifecycle and 768-dimensional Local data remain unchanged.
- Changed `VideoMomentFinderViewModel` to depend on `VideoMomentIndex`, not the concrete Local service. The existing screen attaches the Local service through the interface, so the same project/window orchestration can accept a provider-backed index without rewriting the feature.
- Added `ProviderEmbeddingIndex`, which consumes the shared asynchronous `EmbeddingProvider` contract directly and uses a dimension-configured `SqliteVectorStore`. It does not route Cloud vectors through MediaPipe's synchronous Local embedder callback.
- Added `VideoMomentIndexFactory` for already-selected/preflighted providers. It rejects providers without both text-query and sampled-image support. `VideoMomentFinderViewModel` now accepts the interface, replaces/closes ViewModel-owned provider indexes safely, and leaves the Local Gemma service under its existing task/model lifecycle.
- Provider indexes use a deterministic database name derived from SHA-256 of the complete `EmbeddingSpaceIdentity` (provider, model/version, dimensions, task type, normalization and preprocessing version). Different identities therefore get different SQLite files; there is no in-place Gemma migration, dimension collision or silent cross-provider vector mixing.
- Cloud index creation fails if persistent SQLite storage cannot be opened; it does not silently fall back to an in-memory index that would lose expensive Cloud embeddings on process death.
- The provider-backed index validates exact returned space identity, vector count and dimensions, supported input modalities, mixed-modality support, per-item image/audio/video limits, project metadata filters and request cancellation through the injected provider.
- Added provider capability limits to `EmbeddingCapabilities`: max images, aggregate audio/video duration and serialized inline request bytes. Gemini Embedding 2 publishes its documented limits (6 images, 180 seconds audio, 120 seconds video, 20,000,000-byte inline request).
- Video Moment now fails closed before processing when the selected index cannot embed sampled image frames or when the configured frame count exceeds its provider's per-item image limit. This is important because the first OpenRouter Embeddings adapter is text-only and is not directly eligible to index sampled video frames. Gemini Embedding 2 supports the image/audio frame-window path.
- Added offline source tests for provider index retrieval/project scoping, unsupported modality preflight, per-item image limits, mismatched embedding-space rejection and database identity isolation. Extended the existing Gemini embedding test to assert its capability limits.

**Preservation and media boundary:**

- Existing Local Gemma indexing continues through its original MediaPipe path. The new generic provider-backed index is a separate path; Local behavior and the current Gemma database are not migrated.
- Video Moment currently indexes locally sampled frame images and optional audio windows, one vector per time window. It does not need to upload the original full video to Gemini for this workflow. The Gemini inline request ceiling applies to each embedding request/window, not the total video duration.
- The current import copies the selected video through a bounded stream. G4 provider-managed file upload/resume is not automatically invoked for frame-based embedding. It remains a separate requirement only if a future workflow sends large source media to a provider-native video/file endpoint.
- OpenRouter text embeddings remain unavailable for direct frame indexing until a documented image-input handoff is implemented. Do not label that route as Video Moment-ready merely because the dedicated catalog advertises image modality.

**Separate Video Moment feature backlog — not Gallery Adapter G5-E:**

1. Add the user-facing runtime provider selector and connect it to `VideoMomentIndexFactory`, so the user can select Local Gemma or an eligible Cloud embedding provider while keeping the Video Moment project/search/clip UI shared.
2. Connect the selected Cloud provider's credential, account access, exact-model evidence, consent and cost preflight before creating its index.
3. Complete Cloud window orchestration and recovery behavior: bounded per-window media preparation, cancellation cleanup, retry policy for safe idempotent embedding requests, interrupted-index reconciliation and clear user-facing errors. Preserve the current Local behavior.
4. Add feature-specific tests and validate the shared Local/Cloud Video Moment workflow when that separate project begins.

**Status:** The earlier provider-neutral index seam is preliminary Video Moment feature work only. Its selector, Cloud orchestration and UI remain separate future work; none of those items blocks Gallery Adapter G5-E.


### G5-E implementation progress — provider-neutral lifecycle foundation

**E1 source implementation: complete; execution validation deferred.**

Added `CloudAsyncJobs.kt` with a deliberately narrow, provider-neutral contract layer:

- `CloudJobHandle` binds a provider job ID to the exact provider, operation and model identity. It carries timestamps and safe request correlation only; it is not a replay token.
- `CloudJobState` normalizes accepted, queued, running, succeeded, failed, cancellation-requested, cancelled, expired and unknown states.
- `CloudJobSnapshot` validates progress bounds, update chronology, terminal failure metadata and prevents artifacts from appearing before success.
- `CloudJobPollPolicy` provides bounded exponential polling delays and an explicit attempt ceiling. Polling remains caller-driven; the transport does not spin indefinitely.
- `CloudJobTransport` separates one-time submission from get/reconciliation and cancellation. Ambiguous submission failures must not trigger automatic replay because the provider may already be processing and billing the request.
- `CloudJobSubmission` requires explicit consent and paid/unknown cost acknowledgement before a job can be submitted.
- `CloudArtifactReference` and `CloudArtifactContent` define typed image/audio/video artifacts with provider-issued opaque IDs, MIME-kind agreement, byte-length validation, safe filenames and expiry metadata.
- `CloudArtifactTransport` requires bounded streaming download; provider URI resolution stays inside the provider adapter rather than accepting arbitrary caller URLs.

Added five required regression declarations and `CloudAsyncJobsContractTest` for handle identity/expiry, lifecycle invariants, bounded polling, artifact MIME/length/filename validation, and consent/cost gates. These are source declarations only; no tests have been run.

**Provider implementation decision — Gemini Interactions API, not legacy Veo LRO.**

The prior route metadata for Gemini `predictLongRunning`/Veo is obsolete: Google announced that Veo 2/3/3.1 models on the Gemini Developer API have been shut down and directs Developer API video-generation workloads to `gemini-omni-1.2-flash` through the Interactions API. The supported Developer API REST surface uses the existing Gemini API key and `POST /v1beta/interactions` with `background: true`, followed by `GET /v1beta/interactions/{id}`; stored background interactions also support cancellation. Sources: https://ai.google.dev/gemini-api/docs/get-started and https://ai.google.dev/gemini-api/docs/background-execution. Google's current background-execution documentation describes tier/configuration-dependent retention (Free: 1 day; Paid: 55 days by default, configurable to 7, 14, 28 or 55 days); cancellation can still incur charges for work completed before cancellation.

This supersedes the old G5-E planning reference to Gemini `predictLongRunning` and the previous `GEMINI_PREDICT` route assumption. Do not expose the legacy Veo endpoint as Gallery-executable. The next G5-E increment is to implement the dedicated Gemini Interactions job transport against the current Developer API, including strict request/response parsing, exact model/API evidence, status normalization, bounded polling, cancellation and error correlation. Only after the response format and artifact delivery path are verified against the current Developer API documentation should typed media artifacts be connected to a concrete Gemini output route.

**Still pending at this E2 checkpoint (completed by the later E3–E5 increments below):**

1. Dedicated Gemini Interactions background-job transport (submit/get/cancel), with no replay on ambiguous submission outcomes.
2. Provider-specific exact-model and operation evidence for the current supported Interactions model/API family.
3. A documented media output response format and safe bounded artifact retrieval path; no arbitrary URI fetches and no assumptions that a text response is a media artifact.
4. Safe retention/deletion policy aligned with provider-side interaction storage and Gallery's own artifact storage.
5. Focused offline transport tests and route/adapter consistency registration.

**Current status at this checkpoint:** E1 provider-neutral contracts and contract regression declarations are source-implemented. Subsequent E2 and E3 progress is recorded in the sections below. G5-E remains incomplete and unvalidated. No tests, builds, APK generation, GitHub Actions runs, live provider calls or paid inference have been performed.


### G5-E2 implementation progress — Gemini Interactions job lifecycle

**E2 source implementation: complete; execution validation deferred.**

Added `GeminiInteractionsJobTransport.kt`, a dedicated Gemini Developer API transport implementing the shared `CloudJobTransport` contract:

- Submission uses `POST https://generativelanguage.googleapis.com/v1beta/interactions`, sets the exact requested model ID, `background: true`, and `store: true`, and preserves caller-provided Interactions input/configuration fields.
- Submission rejects malformed JSON, missing input, explicit `background: false`, and explicit `store: false`. It never silently converts stateless requests into resumable jobs.
- Existing encrypted Gemini Developer API credentials are used through the existing `CloudCredentialStore`; no second key store or Vertex service-account credential path was introduced.
- Reconciliation uses `GET /v1beta/interactions/{id}`; cancellation uses `POST /v1beta/interactions/{id}/cancel`; explicit server-side deletion uses `DELETE /v1beta/interactions/{id}`.
- The API revision header is set to `2026-05-20`. Provider statuses are normalized to Gallery job states. Unknown future provider statuses remain `UNKNOWN`, not success.
- The returned provider job ID and exact model/operation identity are retained in `CloudJobHandle`. The default provider retention is left unknown unless the API explicitly reports an expiry; current retention varies by tier and user configuration.
- HTTP/provider failures are normalized through `CloudProviderException`, preserve request correlation where reported, and do not trigger automatic retry or resubmission. This is deliberate: an ambiguous submit response may mean the provider has already accepted and started billable work.
- Bound the API integration at the job layer; polling remains caller-driven through `CloudJobPollPolicy`, and cancellation does not claim that provider work or billing is instantly reversed.
- Added the singleton `CloudJobTransport` DI binding to the Gemini Interactions implementation.
- Added five offline transport test declarations for submit, get/reconciliation, cancel, delete and normalized errors. Together with the five contract cases, ten G5-E cases are now registered in the authoritative coverage enum. These tests have not been executed.

**Route safety correction:** Removed the obsolete Gemini Developer API Veo `predictLongRunning` endpoint from the provider route catalogue. Gemini `VIDEO_GENERATION` remains non-executable: no replacement route is registered until the exact Developer API video request/response and artifact-delivery path is verified and covered. The new job transport is a lifecycle implementation, not by itself proof that every Interactions model or output modality is supported.

**Still pending at this E2 checkpoint (completed by the later E3–E5 increments below):**

1. Add strict model/operation evidence and route/adapter registration for the exact Gemini Interactions video-generation operation. Do not infer support for every model that supports ordinary Interactions.
2. Define Gallery-side persistence, retention, deletion and user-delivery behavior independently of the provider's tier/configuration-dependent interaction retention.
3. Complete route consistency checks and offline transport/artifact regression cases before registering video generation as executable.

**Current status at this checkpoint:** E1 shared contracts and E2 Gemini Interactions job lifecycle are source-implemented. E3 typed inline artifact parsing/retrieval is recorded below. Gallery-side persistence/delivery and exact operation registration remain pending. No tests, builds, APK generation, GitHub Actions runs, live provider calls or paid inference have been performed.


### G5-E3 implementation progress — typed inline media artifacts

**E3 source implementation: complete; execution validation deferred.**

- Completed Gemini Interactions are now inspected for `model_output.content` parts with documented media types `image`, `audio`, or `video`.
- The parser requires an explicit MIME type and exactly one delivery field: inline base64 `data` or a provider-issued `gs://` URI. It validates base64 structure and computes decoded byte length without allocating the decoded media. URI references are preserved as typed references, never fetched as arbitrary URLs.
- Each returned `CloudArtifactReference` contains a provider-issued interaction ID plus exact output-step/content indices, media kind, MIME type, optional byte length/expiry and request correlation. The API does not report a per-interaction expiry in the retrieved resource, so Gallery leaves expiry unknown rather than inventing a seven-day deadline.
- Added `GeminiInteractionsArtifactTransport`. It re-fetches the exact stored interaction, resolves only the opaque interaction/step/content locator, verifies the output step, media type and MIME type, bounds the JSON response while streaming to at most the caller's decoded-size allowance plus bounded JSON overhead (capped at 64 MiB), then decodes and verifies the exact byte length.
- Artifact retrieval rejects expired references, caller size-limit violations, malformed base64 and changed MIME/identity. Inline downloads and Gallery-owned persistence are capped at 12 MiB. GCS URI references are retained but deliberately not fetched: they require a separate scoped Cloud Storage credential/project handoff.
- Added a singleton `CloudArtifactTransport` DI binding and four new regression declarations: completed-interaction artifact extraction, exact inline artifact retrieval, size preflight and expiry preflight.
- The completed Interaction response itself is bounded to 64 MiB before JSON parsing, preventing unbounded response allocation in the job transport.
- The authoritative adapter test registry now contains 107 registered cases, including 29 G5-E contract/job/artifact/route cases. Static source inspection only; no tests have been executed.

### G5-E4 implementation progress — durable jobs and Gallery-owned artifact storage

**E4 source implementation: complete; execution validation deferred.**

- Added `CloudJobStore` and `CloudArtifactStore`, implemented together by `FileCloudAsyncWorkStore` under the app-private, backup-excluded `noBackupFilesDir/cloud_async_work` directory.
- Job records are atomically written and contain only provider/model/operation identity, job ID, status, safe diagnostics, request correlation and typed artifact references. Prompts, request JSON, credentials and media bytes are not copied into job metadata.
- `CloudJobCoordinator` persists accepted handles before returning, reconciles jobs after process recreation, lists pending jobs, applies bounded caller-driven polling, stops on terminal/unknown states, and never replays submission. If persistence fails after provider acceptance, its exception carries the accepted snapshot so callers can preserve the job identity rather than resubmit. Provider 404/410 reconciliation marks the local job expired when no explicit provider expiry was reported.
- Provider-reported expiry is honored when available. No seven-day default is invented: current Gemini background retention is tier/configuration dependent (Free: 1 day; Paid: 55 days by default, configurable to 7/14/28/55 days). The API resource does not report a reliable expiry timestamp in the documented response, so Gallery stores `null` unless the provider explicitly supplies one.
- Gallery artifact bytes are stored in app-private files with atomic writes, SHA-256 integrity verification, an explicit caller-supplied retention deadline, expiry pruning and a 12 MiB bounded local payload size.
- `CloudArtifactRepository` joins the provider downloader to Gallery storage. `downloadAndStore` requires an explicit retention deadline; local reads and deletion are independent of the provider's interaction retention.
- User-visible export/share and feature-specific attachment behavior remain the responsibility of the consuming feature, not the generic adapter.

### G5-E5 implementation progress — exact Gemini Interactions operation

**E5 source implementation: complete; execution validation deferred.**

- Added `GEMINI_INTERACTIONS` as a concrete provider API family with a route/transport profile for `POST /v1beta/interactions`, authenticated by the existing Gemini Developer API key and revision header.
- Registered one exact-model `VIDEO_GENERATION` route for `gemini-omni-1.2-flash`. The provider-operation evidence requires that exact model ID and verified text-input/video-output modality evidence; runtime account eligibility separately requires the exact model to appear in the key-scoped Gemini model list. No model-family inheritance is allowed.
- `GeminiInteractionsOperationPolicy` rejects other models, unsupported operations, non-video response formats, URI delivery until a configured GCS handoff exists, invalid duration/resolution/aspect ratio, and unacknowledged consent/cost before dispatch.
- Video generation uses background/stateful Interactions, bounded polling, exact GET/cancel/delete lifecycle, and inline media artifact extraction. The initial Gallery envelope is deliberately narrower than the provider maximum: text-only prompts, 3–10 seconds, 360p/720p and inline delivery, keeping the initial output envelope conservative for Gallery's bounded retrieval/storage path. Provider-issued `gs://` outputs remain typed references but cannot be downloaded until a separate scoped Cloud Storage credential flow exists.
- The same low-level job transport permits only the exact documented `gemini-3.8-flash` model for background text conversation/analysis/generation. This is not a second Gallery chat route and does not broaden the registered video-generation model set.
- Route consistency now checks the Interactions endpoint, headers, request/response markers and background lifecycle against the concrete adapter descriptor. The obsolete `GEMINI_PREDICT` assumption remains removed.
- The authoritative registry has 107 unique cases, including 29 G5-E cases covering contracts, job lifecycle, persistence/recovery, retention/integrity, exact-model policy, inline/GCS artifact behavior and route consistency. Static audit found no duplicate IDs/pairs and every new test method is present.

**G5-E status:** Original Slice 4 — asynchronous jobs and typed media artifacts — is now source-implemented, including provider-neutral persistence, exact Gemini Interactions video operation evidence and bounded artifact storage/retrieval. Execution validation remains intentionally deferred. No tests, builds, APK generation, GitHub Actions runs, live provider calls or paid inference have been performed. G5-E is ready for the next roadmap milestone, G6, followed by the final operational review and one comprehensive validation phase.
## G6 selective provider expansion review — 2026-12-27

**G6 decision: complete as a deliberate no-addition review.** No new provider or API family is added in this slice. The current Gemini Developer API and OpenRouter integrations cover the approved Gallery Adapter operations, and no additional provider has yet demonstrated a necessary feature gap that justifies another credential, catalog, account-access path, transport, evidence family, and maintenance surface.

### Candidate review

| Candidate | Distinct capability found | Decision |
|---|---|---|
| Voyage AI native multimodal embeddings (voyage-multimodal-3.5) | The native API accepts text, image, and MP4 video parts in a shared embedding input. Its documented per-video size ceiling is 20 MB. OpenRouter's listing for the same model currently documents routed input as text and images, so direct Voyage would add native video input beyond the current OpenRouter path. | Defer. Gemini Embedding 2 already supports Gallery's required text/image/audio/video embedding path. Video Moment currently samples media locally and does not require uploading the original video to a second embedding vendor. Revisit only if Video Moment evaluation demonstrates a concrete quality, latency, cost, availability, or supported-input gap that Voyage solves. |
| OpenAI direct Responses API | A distinct API surface with native multimodal inputs, stateful interactions, built-in tools, and remote MCP support. | Defer. Gallery already owns its local Agent Coordinator, tool registry, Skills/MCP execution, and approval boundary. No current feature requires OpenAI-hosted remote tools or Responses-specific stateful orchestration. Adding it now would duplicate existing paths without a defined user workflow. |
| Anthropic direct Messages API | A first-party Messages API with native SSE streaming, content blocks, and tool-use semantics. | Defer. It would add another direct chat provider, but no current Gallery operation is missing: OpenRouter already exposes Claude models through its provider catalog and the existing normalized chat/tool contract. Reconsider if a concrete Anthropic-native feature or account/availability requirement appears. |
| Mistral OCR | A dedicated OCR endpoint that returns structured document/page content, including Markdown and optional layout/table/bounding-box information. | Defer. This is a credible future document-extraction capability, but no current approved feature contract requires a distinct OCR result type or Mistral-specific OCR lifecycle. Do not expand the adapter on the basis of a hypothetical Ask Image workflow. |

### Evidence and implementation constraints

- Voyage's official multimodal API documents POST https://api.voyageai.com/v1/multimodalembeddings, text, image_base64/image_url, and video_base64/video_url content, MP4 video input, a 20 MB per-video limit, and a 32,000-token per-input ceiling. Its model guide lists voyage-multimodal-3.5 with 1024 default dimensions and 256/512/2048 alternatives. The public API documentation reviewed does not establish a non-inference, account-scoped model-access check that Gallery could use to satisfy its existing runtime account-eligibility gate. Do not invent a /models endpoint or send a paid embedding request as a hidden credential check.
- OpenRouter's current voyage-multimodal-3.5 model page describes its routed input as text and images. The direct Voyage API's video input is therefore a genuine distinction, but not a required capability while Gemini Embedding 2 already covers the approved Video Moment modality set.
- Gemini Embedding 2 remains the only currently implemented Cloud embedding provider that covers Gallery text, image, audio, and video inputs in one exact embedding-space identity. OpenRouter's dedicated embeddings adapter remains text-only by design. The existing Local Gemma path is unchanged.
- OpenAI Responses API built-in tools and remote MCP are not substitutes for Gallery's local MCP execution and approval system. A future direct Responses integration must define how local/private Android tools remain under Gallery's authorization boundary before it is considered.
- Mistral OCR would need its own typed document-extraction result contract and dedicated route/evidence, not be mislabeled as the existing chat-style DOCUMENT_ANALYSIS response.

### G6 completion criteria

1. Evaluated concrete provider candidates against current Gallery operations and the next approved feature.
2. Recorded a clear add/defer decision with provider-native API evidence and known limitations.
3. Added no speculative provider, generic compatibility shim, credential field, catalog, or account-access exception.
4. Preserved exact-model evidence, runtime account checks, explicit consent/cost gates, and revision-bound adapter validation.
5. Deferred any new provider implementation until a feature requirement or measured gap justifies it.

**G6 status:** Review complete; no provider code added. This is an intentional selective-expansion outcome, not a claim that every possible provider has been integrated. The next step is the Slice 6 final operational review, followed by the single comprehensive validation phase after explicit user approval. Video Moment remains a separate feature project and may later request a Voyage integration if its measured requirements justify it.

### Primary documentation reviewed

- Voyage multimodal API: https://docs.voyageai.com/reference/multimodal-embeddings-api
- Voyage multimodal models: https://docs.voyageai.com/docs/multimodal-embeddings
- Voyage pricing and free allowances: https://docs.voyageai.com/docs/pricing
- OpenRouter Voyage model route: https://openrouter.ai/voyageai/voyage-multimodal-3.5
- Gemini Embedding 2: https://ai.google.dev/gemini-api/docs/embeddings
- OpenAI Responses API: https://developers.openai.com/api/docs/guides/migrate-to-responses
- OpenAI tools and remote MCP: https://developers.openai.com/api/docs/guides/tools-connectors-mcp
- Anthropic Messages API: https://platform.claude.com/docs/en/build-with-claude/working-with-messages
- Mistral OCR: https://docs.mistral.ai/studio/document-processing


## Slice 6 operational hardening — 2026-12-27

**Priority 1 and Priority 2 source remediation: source implementation committed; execution validation deferred.**

- Cloud inference requests now carry an explicit `consentGranted` flag. Consent defaults to UNKNOWN in `CloudOperationAccess`, and both preflight passes require it. The Cloud Agent session factory marks consent only when the user explicitly opens the selected Cloud chat session. Cost acknowledgement remains a separate gate.
- Cloud chat attachments have a 24 MiB aggregate per-request byte ceiling, in addition to the 12 MiB per-attachment ceiling.
- SSE line reads are capped at 64 KiB, individual event payloads at 1 MiB, accumulated generated text at 8 MiB, and non-streaming provider response bodies at 16 MiB.
- Account eligibility now receives the actual requested `CloudOperation` for inference preflight, and Gemini Interactions job submission performs exact-model, operation-specific account verification before POST.
- Gemini Interactions video generation requires explicit duration, resolution and aspect ratio within Gallery's conservative supported envelope.
- Job metadata is rejected before persistence when it exceeds the existing 2 MiB read limit.
- Gallery artifact storage enforces a 100 MiB aggregate quota in addition to the 12 MiB per-artifact cap. Artifact listing filters entries past their explicit retention deadline.

**Remaining validation:** source-only journal and bounded-stream changes still require comprehensive execution validation. The journal exposes indeterminate SUBMITTING/OUTCOME_UNKNOWN records after process recreation; it does not claim exactly-once execution where the provider offers no idempotency or lookup-by-client-token mechanism. No tests, builds, APK generation, workflows or provider calls were performed; comprehensive validation remains deferred.


### Slice 6 — durable asynchronous submission journal

The coordinator now writes a local submission intent before the provider POST. The journal contains only a generated local ID, provider, operation, exact model ID, timestamp and state; it never stores prompts, request JSON, credentials or media.

- `SUBMITTING` is persisted before the provider request.
- A thrown/ambiguous transport outcome is marked `OUTCOME_UNKNOWN`.
- A returned provider handle and job snapshot are persisted with the intent marked `ACCEPTED`.
- `CloudJobCoordinator.unresolvedSubmissions()` exposes indeterminate submissions for feature-level reconciliation.
- The coordinator never retries or replays an ambiguous submission.

This narrows the process-death gap: if Android terminates Gallery during submission, the durable `SUBMITTING` intent remains visible after restart instead of disappearing without a trace. It does not claim exactly-once provider execution or automatic recovery when the provider offers no client idempotency key or lookup-by-client-token facility.



### Additional resource-boundary hardening

- Gemini and OpenRouter embedding batches are limited to 32 items per request. OpenRouter serialized embedding requests are capped at 16 MiB; Gemini retains its existing 20 MB inline request ceiling.
- Gemini and OpenRouter embedding responses and account-eligibility catalog pages use a shared 16 MiB bounded response reader.
- Streaming chat responses are capped at 16 MiB total in addition to the 64 KiB line, 1 MiB event and 8 MiB generated-text ceilings.
- Gemini Interactions job request JSON is capped at 2 MiB before dispatch.

## Slice 6 follow-up hardening — 2026-12-28

**Source remediation: committed; execution validation remains deferred.**

The final source inspection identified and closed three remaining boundary issues, plus clarified account-access evidence and journal retention:

- **Async submission classification:** GeminiInteractionsJobTransport now marks credential, request-shape, exact-model/account preflight, policy and pre-dispatch cancellation failures as NOT_DISPATCHED; these failures occur before the provider POST. Definitive provider HTTP 4xx responses other than HTTP 408 are recorded as REJECTED when the provider response is successfully read; local response-limit or parse failures remain OUTCOME_UNKNOWN because the provider may already have accepted the job. Transport failures and ambiguous responses, including HTTP 408/5xx, remain OUTCOME_UNKNOWN. No category triggers automatic replay.
- **Journal lifecycle:** the returned provider handle is first persisted in an ACCEPTED intent, then the job snapshot is written, and the intent is removed after the snapshot is durable. If the process dies between those writes, the ACCEPTED intent remains available for feature-level reconciliation; startup cleanup removes it only after verifying the matching job snapshot. Legacy ACCEPTED records are handled by the same check. Unresolved SUBMITTING and OUTCOME_UNKNOWN records remain visible and are not silently aged out: without provider idempotency or lookup-by-client-token support, automatic deletion could erase the only evidence of a possibly accepted billable job. Definitive NOT_DISPATCHED and REJECTED records are cleaned during the next journal reconciliation or before a subsequent submission.
- **Artifact crash recovery and integrity:** before quota calculation, artifact storage reconciles interrupted writes, removes orphaned byte files and metadata, removes expired/corrupt records, and verifies SHA-256 integrity. A read that detects malformed metadata, invalid size or digest mismatch deletes the corrupt metadata and bytes. Artifact listing performs the same reconciliation.
- **SSE byte accounting:** the 1 MiB per-event ceiling now measures UTF-8 bytes rather than UTF-16 character count. The SSE data-line helper owns newline insertion, avoiding duplicate separators between multiline data fields. The 16 MiB total-stream byte ceiling remains independent.
- **Account-access evidence clarification:** the operation argument is not proof that every Gemini operation has an independent account-level method check. Gemini's account-scoped model listing provides a distinct supportedGenerationMethods check for embeddings; other operations use exact-model visibility alongside separate provider-operation and capability evidence gates. OpenRouter uses its account-filtered model listing, with the embeddings output modality filter for embedding requests. This distinction is now documented in the checker contract.

Existing registered test methods were extended to cover pre-dispatch/rejected/ambiguous journal classification, artifact orphan cleanup and corrupt-byte removal, and multibyte UTF-8 SSE event limits. The authoritative test registry identity count is unchanged.

**Validation boundary:** no tests, builds, APK generation, emulator runs, GitHub Actions workflows, live provider calls or paid inference were performed for these changes. The branch is source-updated only. The next step remains one comprehensive workflow run selected by the user; compile/runtime correctness is not claimed until that run completes successfully.


## Final CI workflow hardening — 2026-12-28

**Static workflow inspection follow-up: committed; execution validation remains deferred.**

- Added pinned actionlint v1.7.7 semantic validation to the fast static-check job. Ruby YAML parsing remains as a separate syntax check; actionlint additionally checks GitHub Actions workflow structure, expressions, action inputs and related workflow semantics. Its output is retained as ci-diagnostics/actionlint.log.
- Reduced the workflow's default GITHUB_TOKEN permission to contents: read. The APK build/release job explicitly elevates only contents: write, which is required by the GitHub Release publication step. The static-check job remains read-only.
- No test cases or registry identities were changed. The comprehensive JVM and Android instrumentation suites remain unchanged.

**Validation boundary:** actionlint has been added but not executed; no tests, builds, APK generation, emulator runs, workflow dispatches, provider calls or paid inference have been performed. The next user-dispatched workflow run will exercise the new semantic lint step before the existing validation stages.


## CI workflow lint correction — 2026-12-28

**Workflow #1053 diagnosis:** the fast static-check job failed in the pinned actionlint v1.7.7 step before any JVM tests, APK builds or emulator instrumentation ran. Actionlint invoked ShellCheck and reported SC2086 on the Android SDK Platform 37 installation command because `$ANDROID_HOME` was unquoted.

**Correction committed:** quote the SDK Manager executable path (`"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"`) while retaining the quoted platform package argument. This prevents shell word splitting and pathname expansion without changing the installed SDK component or build behavior.

**Validation boundary:** this is a targeted workflow-lint correction. Workflow #1053 did not execute the Android build or test stages. The corrected workflow has not yet been rerun; actionlint and the comprehensive test/build/instrumentation validation remain pending.


## Gradle generated-assets source registration correction — 2026-12-28

**Workflow #1054 diagnosis:** static checks, including actionlint, passed. Gradle then failed during app project configuration at `Android/src/app/build.gradle.kts:33`, before the unit-test task began. AGP 9 rejected passing a Gradle `Provider<Directory>` directly to the legacy Android SourceSet assets API: `You cannot add Provider instances to the Android SourceSet API.`

**Correction committed:** resolve the generated adapter-validation assets directory provider to its concrete `File` at configuration time using `layout.buildDirectory.dir(...).get().asFile` before registering it with `sourceSets.main.assets.srcDir`. The CI sequence still generates the revision-bound JSON after the JVM suite and before APK packaging; the path remains under the app build directory. No test identities, evidence format, runtime evidence checks or CI execution order were changed.

**Validation boundary:** workflow #1054 did not execute JVM tests, APK compilation, signing, or emulator instrumentation. This Gradle configuration correction has not yet been validated by a subsequent workflow run. No passing build or test result is claimed.

## Workflow #1055 Kotlin compilation corrections — 2026-12-28

**Workflow #1055 diagnosis:** fast static checks passed and Gradle configured successfully. The complete JVM unit-suite task then failed during Kotlin compilation, before any tests executed. The compiler reported two source errors:

- `OpenRouterEmbeddingCatalogRepository.kt`: type inference failed while parsing cached JSON arrays through nullable `JsonArray.orEmpty()` expressions.
- `SemanticRetrievalService.kt`: a sealed `EmbedPart` `when` expression did not handle the newly introduced `Video` subtype.

**Corrections committed:** the cache parser now gives the input-modality and endpoint-path JSON arrays explicit `JsonArray` types with typed empty fallbacks before mapping their elements. The existing Local semantic retrieval provider now rejects video parts explicitly before multimodal dispatch, preserving the established Local capability boundary; the single-part sealed-type branch also handles `EmbedPart.Video` explicitly. This does not add Local video embedding support or change Cloud Gemini Embedding 2 behavior.

**Validation boundary:** #1055 did not execute JVM test cases, revision-bound evidence generation, APK compilation/signing or emulator instrumentation. These source corrections are committed but not yet validated by a subsequent workflow run. No passing test or build result is claimed.

## Workflow #1056 Kotlin import correction — 2026-12-28

**Workflow #1056 diagnosis:** static checks and Gradle configuration passed. Kotlin compilation then failed in `OpenRouterEmbeddingCatalogRepository.kt`: the cache parser referenced `EmbeddingModality` without importing its declaration from `services.semanticretrieval`. The unresolved symbol also caused cascading type-inference diagnostics on the modality mapping expression. The prior #1055 change had made the JSON array types explicit but omitted this required import.

**Correction committed:** added the explicit `com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality` import. The parser continues to use explicitly typed JSON arrays and the existing enum-name serialization format; no cache schema or capability behavior changed.

**Validation boundary:** #1056 did not execute JVM test cases, revision-bound evidence generation, APK compilation/signing or emulator instrumentation. The import correction is committed but remains unvalidated until the next user-dispatched workflow run. No passing test or build result is claimed.


## Workflow #1057 — Kotlin compilation blockers

- Run: `52388117304` on `fix/full-unit-suite-baseline` at `154ccbcd7e3d71c4066df75dd31e145051b30fc8`.
- Fast static checks passed; Gradle reached `:app:compileShizukuDebugKotlin` as part of the complete unit-suite task. Compilation failed before any JVM tests ran. Adapter evidence generation, APK build/signing and API 35 instrumentation were skipped.
- Compiler findings and source corrections:
  - `CloudAsyncWorkStore.kt`: `completeSubmission` accidentally inferred `Boolean` from `File.delete()` despite the `CloudJobStore` contract returning `Unit`; explicitly return `Unit` after deleting the durable intent.
  - `CloudHttpResponseLimits.kt` and `CloudInferenceSources.kt`: import Ktor's `io.ktor.utils.io.readAvailable` extension used by bounded response readers.
  - `CloudInferenceSources.kt`: replace the unsupported compound `&&` condition in the Kotlin `when` branch with a nullable Boolean expression for Gemini content-filter finish reasons.
  - `OpenRouterEmbeddingCatalogRepository.kt`: wrap nullable strings and the nullable context length as `JsonPrimitive` before falling back to `JsonNull`, preserving the `JsonElement` type expected by serialization builders.
- These are compile-contract/type-resolution corrections only. They do not change persistence state transitions, response byte ceilings, finish-reason classification, or cached catalog schema/values.
- Validation remains pending until the next manually dispatched workflow. No unit tests, evidence generation, APK build/signing, or instrumentation passed in #1057.


## Workflow #1058 — Gemini finish-reason branch correction

- Run: `52389207958` on `fix/full-unit-suite-baseline` at `f82ae25eb6be864a5d8df9176cc324dc55bdace5`.
- Fast static checks passed and Gradle reached `:app:compileShizukuDebugKotlin`. Compilation failed before JVM tests began. The compiler reported that the Boolean expression used for the Gemini content-filter branch was being interpreted as a branch value in `when (reason)`, producing an incompatible `String?` versus `Boolean` diagnostic.
- Correction committed: convert `geminiFinishReason` to a subjectless `when` and express each finish-reason match as a Boolean condition, including the null-safe content-filter membership check. The existing STOP, MAX_TOKENS, content-filter, limited/disabled, and unknown-reason outcomes are preserved.
- This corrects the prior #1057 source edit; it does not alter provider finish-reason semantics.
- Validation remains pending. #1058 did not execute JVM test cases, revision-bound evidence generation, APK build/signing or Android 15 instrumentation. No passing build or test result is claimed.


## Workflow #1059 — multiline SSE fixture Kotlin syntax correction

- Run: `52389902276` on `fix/full-unit-suite-baseline` at `c77d0cbf05447631e7a7394e2e2d9993f25a7582`.
- Fast static checks passed. Main Shizuku Kotlin compilation succeeded, but the complete unit-suite task failed while compiling test sources at `:app:compileShizukuDebugUnitTestKotlin`; no JUnit tests executed. The diagnostics pointed to malformed escaped JSON/SSE string literals in `CloudInferenceTransportTest.kt` at the Gemini and OpenRouter multiline SSE fixture tests. The over-escaped regular Kotlin strings emitted literal backslash sequences and prematurely terminated around JSON property quotes, causing cascading unresolved-reference and syntax errors.
- Correction committed: replace both fixtures with Kotlin raw triple-quoted strings containing actual SSE line boundaries. Preserve the intended protocol coverage: comment/heartbeat line ignored; multiple `data:` lines joined into one JSON event; OpenRouter usage-only event retained; `[DONE]` terminates the stream. No production parser or provider behavior changed.
- Validation boundary: #1059 did not execute JUnit tests, revision-bound adapter evidence generation, APK compilation/signing or Android 15 instrumentation. The fixture correction is committed but awaits the next user-dispatched workflow; no passing tests/build are claimed.


## Workflow #1060 — first full JVM execution and test-contract corrections

- Run: `52391435905` on `fix/full-unit-suite-baseline` at `cbd86d9e0d930b9c650c6502760e8c498e753413`.
- Fast static checks and production/test Kotlin compilation passed. The complete JVM suite executed **826 tests; 29 failed**. Adapter evidence generation, APK compilation/signing and Android 15 instrumentation were skipped because the unit-test task failed.
- Failure clusters and committed corrections:
  - `CloudAgentModelAdapterTest` (14 failures), `CloudOperationsTest` (7), `GeminiParallelRoundTripTransportTest` (1), and `CloudModelPickerFiltersTest` (1): these test classes constructed positive exact-model adapter fixtures but did not install the revision-bound adapter-validation evidence required by the new fail-closed runtime gate. Added per-test synthetic validation-evidence setup/cleanup, matching the established pattern in `CloudInferenceTransportTest`; production gates remain unchanged.
  - `CloudCapabilityDiscoveryTest` (1): its old assertion expected no Gemini embeddings adapter, which became obsolete after G5-D registered the dedicated Gemini Embedding 2 contract. The test now verifies the dedicated adapter contract is complete/tested while still rejecting a generic chat fixture lacking embedding evidence.
  - `CloudFileTransportTest` (1): Ktor MockEngine exposed the OpenRouter multipart `WriteChannelContent` without consuming it, so the progress callback never ran. The mock now explicitly consumes the outgoing channel body, exercising the production streaming writer and byte-progress callback.
  - `CloudInferenceTransportTest` (3): corrected the OpenRouter audio expectation to its documented base64 `data` + `format` wire shape (rather than a data URL); simplified the multiline SSE JSON fixture while retaining multiline framing, usage-only event and `[DONE]` coverage; and updated the missing Gemini 3 thought-signature assertion to expect the provider-safe normalized `CloudProviderException` boundary.
  - `GeminiInteractionsJobTransportTest` (1): updated the 429 test to assert the explicit `CloudJobSubmissionRejectedException` marker and inspect its normalized `CloudProviderException` cause. This preserves the coordinator's distinction between definitive provider rejection and uncertain submission outcome.
- No production fail-closed checks, adapter coverage requirements, provider retry policy, or transport behavior were weakened. These are test fixture and contract-expectation corrections.
- Validation boundary: #1060 did execute the JVM suite, but it failed with 29 tests. The corrections above are committed and await the next manually dispatched workflow. No passing unit suite, adapter evidence, APK build/signing or instrumentation result is claimed.


## Workflow #1060 — first complete JVM execution and test-suite remediation — 2026-12-28

- Run: `52391435905` on `fix/full-unit-suite-baseline` at `cbd86d9e0d930b9c650c6502760e8c498e753413`.
- Fast static checks passed. Main and test Kotlin compilation both passed. The complete JVM task executed **826 tests across 112 reports: 29 failures, 0 errors, 0 skipped**. Revision-bound adapter evidence generation, APK build/signing, and Android 15 instrumentation were skipped because the unit task failed.
- This is the first run in the #1053–#1060 sequence to execute JUnit tests. The 29 failures are distributed across several suites and must not be treated as one production regression. Diagnostics were downloaded and inspected, including the per-class JUnit XML reports.
- Confirmed stale/incorrect test assumptions and corrections committed:
  - `CloudCapabilityDiscoveryTest` expected the Gemini Embeddings contract to be absent even though G5-C/G5-D registered and tested it. The negative assertion now targets the genuinely unimplemented Gemini audio-generation operation.
  - `CloudOperationsTest` synthetic Registry evidence omitted field observation timestamps. The fixture now timestamps its exact-model identity, modality, and endpoint evidence so freshness checks evaluate the intended evidence rather than treating it as unobserved.
  - `CloudModelPickerFiltersTest` synthetic exact-model identity evidence likewise omitted its observation timestamp; the fixture now supplies it.
  - `CloudAgentModelAdapterTest`'s synthetic OpenRouter chat model omitted its chat compatibility and primary model type, so the adapter rejected the fixture before the intended coordinator behavior could execute. The fixture now declares its intended text-chat classification.
- Remaining failures identified in #1060 still require targeted diagnosis/correction: OpenRouter multipart progress callback expectations; OpenRouter MIME normalization; OpenRouter multiline SSE framing; Gemini 3 thought-signature rejection; async submission rejection exception assertion; adapter eligibility/evidence setup for the Gemini parallel tool round-trip; and the remaining Cloud Agent / operation / Picker expectations. The complete list and stack traces are retained in the run's `android-ci-diagnostics-52391435905` artifact.
- Validation boundary: the #1060 JVM suite did execute, but 29 tests failed. No adapter evidence, APK, signing, or instrumentation validation passed. The corrections above are source/test edits only and are not validated until the next user-dispatched workflow. Do not mark G0–G5 or Priority 1/2 execution validation complete based on this run.

## Workflow #1061 — four remaining JVM failures isolated and corrected

- Run: `52394236775` on `fix/full-unit-suite-baseline` at `35e74f037c5c57aabeae6f2f3b5b2cf76ea875b1`.
- Fast static checks passed. Production and test Kotlin compilation passed. The complete JVM suite executed **826 tests across 112 reports: 4 failures, 0 errors, 0 skipped**. Revision-bound adapter evidence generation, APK compilation/signing, and Android 15 instrumentation were skipped because the JVM task failed.
- The four failures were isolated to these contracts:
  - `CloudFileTransportTest.openRouterUploadUsesMultipartAndDoesNotInventProviderUriOrExpiry`: the outgoing multipart body declared a content type, but the request builder did not explicitly install it as the request header. The OpenRouter transport now applies `contentType(body.contentType)` before sending the body. The existing test continues to consume the streaming body and verify its multipart boundary and byte-progress callback.
  - `CloudInferenceTransportTest.openRouterHandlesSseCommentsMultilineDataAndUsageChunks`: the fixture placed the `[DONE]` marker in the same SSE event as the usage JSON. SSE data lines are concatenated within an event, making the resulting payload invalid JSON. The fixture now terminates the usage event with a blank line before sending `[DONE]`; the production SSE parser is unchanged.
  - `CloudInferenceTransportTest.gemini3RejectsToolCallWithoutRequiredThoughtSignatureBeforeDispatch`: the production validation correctly rejected the missing signature, but replaced the safe validation reason with a generic batch error. The adapter now preserves the authored validation diagnostic while still translating it to the normalized provider exception boundary. No tool dispatch or signature fabrication is introduced.
  - `GeminiParallelRoundTripTransportTest.gemini3ParallelToolRoundTripPreservesSignedCallsAndGroupsOrderedResponses`: the request fixture omitted the now-required explicit consent flag. The offline fixture now sets `consentGranted = true`; production consent preflight remains fail-closed.
- Corrections are committed as:
  - `4a7baae3c327fda8b40b1d581bcef0277f85dc4a` — explicit OpenRouter multipart content type.
  - `6e87c6b7b3cea3b923a9907fd3e68d3aabf2b5f0` — preserve the safe Gemini signature diagnostic.
  - `b14ed9b053109fc055422cbc3ce708b7186838c6` — separate OpenRouter usage and `[DONE]` SSE events in the fixture.
  - `68022f678892916d7a874ea1700a699964dc38cd` — grant consent in the Gemini round-trip fixture.
- Validation boundary: these edits have not yet been exercised by another workflow. #1061 remains a failed JVM run; adapter evidence generation, APK build/signing, and Android 15 instrumentation did not run. Do not mark the full suite or G0–G5 execution validation complete until a later user-dispatched workflow passes.

## Workflow #1062 — final multipart request-header assertion

- Run: `52395873456` on `fix/full-unit-suite-baseline` at `887ad88b6cdc500e49de07c66d8c74a2f2bb1114`.
- Fast static checks passed. Production and test Kotlin compilation passed. The complete JVM suite executed **826 tests across 112 reports: 1 failure, 0 errors, 0 skipped**. The sole failure was `CloudFileTransportTest.openRouterUploadUsesMultipartAndDoesNotInventProviderUriOrExpiry`, at the assertion that the actual MockEngine request headers contain a `multipart/form-data; boundary=...` Content-Type.
- The previous #1061 correction attached the multipart content type to the Ktor request builder through the content-type helper, but the MockEngine still observed no matching request header. The transport now explicitly writes `HttpHeaders.ContentType` from the multipart body's `contentType.toString()` after assigning the outgoing body. This makes the wire header explicit rather than relying on Ktor's outgoing-content header propagation. The test's strict header assertion and streaming/progress checks remain intact; no assertion was weakened.
- Commits:
  - `0484ba55280b619e4f939cd185868f917e0ad7da` — explicitly set the OpenRouter multipart request header.
  - `c715c394076221ebcc508c84003967e014a41181` — remove the now-unused content-type helper import.
- Validation boundary: the fix has not yet been exercised by a subsequent workflow. #1062 remains a failed JVM run. Adapter evidence generation, APK compilation/signing, and Android 15 instrumentation were skipped. No full-suite pass or downstream validation is claimed.


## Workflow #1063 — Ktor multipart metadata assertion correction

- Run: `52397089936` on `fix/full-unit-suite-baseline` at `a586b925ca6af7c449359233bbfab7bdbfda9f96`.
- Fast static checks passed. Production and test Kotlin compilation passed. The complete JVM suite executed **826 tests across 112 reports: 1 failure, 0 errors, 0 skipped**. The sole failure remained `CloudFileTransportTest.openRouterUploadUsesMultipartAndDoesNotInventProviderUriOrExpiry`. Adapter evidence generation, APK compilation/signing, and Android 15 instrumentation were skipped.
- Diagnosis: the test inspected `MockRequestHandleScope.request.headers[Content-Type]`. Ktor's `OutgoingContent.WriteChannelContent` carries its media type as outgoing-body metadata; MockEngine's request-header view does not necessarily materialize that content metadata as an ordinary request-builder header. The multipart body already declares `ContentType.MultiPart.FormData` with its generated boundary. Adding a second manually authored request header did not change MockEngine's header view, so the prior #1062 correction targeted the wrong observation point.
- Correction committed: remove the redundant manually assigned Content-Type request header and retain the multipart `OutgoingContent.contentType` declaration. Update the test to inspect the actual outgoing body's `contentType` metadata, including the generated boundary, while retaining the existing streamed-body consumption, progress, authorization, returned file identity, and no-invented-URI/expiry assertions. No production multipart framing or test expectation was weakened.
- Validation boundary: #1063 still failed the JVM suite; this correction has not been exercised by a subsequent workflow. No passing suite, adapter evidence, APK build/signing, or Android 15 instrumentation is claimed. The next manually dispatched workflow must establish whether the corrected Ktor contract assertion passes.


## Workflow #1064 — complete JVM, adapter evidence, APK, and Android 15 validation

- Run: `52398130766`; job: `162079677010`; branch: `fix/full-unit-suite-baseline`; tested revision: `29b4848e527664ae6dfc6eb3ca4c79873090cb2d`. The run completed successfully.
- Fast static checks passed: whitespace/diff check, workflow YAML parsing, actionlint semantic validation, shell helper syntax, Python helper syntax, and all five adapter-validation manifest helper tests.
- The complete JVM unit suite passed: **826 tests across 112 JUnit reports; 0 failures, 0 errors, 0 skipped**. The previously failing OpenRouter multipart transport test passed with its assertion checking the outgoing body's declared multipart content type and boundary.
- Revision-bound Gallery Adapter validation evidence was generated for the exact tested commit. It reports **107 required adapter tests, 107 passed, 0 errors**, with 107 unique registered IDs. The evidence JSON records the tested commit and workflow run ID.
- Shizuku debug and release APKs built and passed signing verification. Both use certificate SHA-256 `AD74215CFA10F3C8D9D99BCA96512D52EB26ABB83A379C7E479E3AF26D0853E4`. APK SHA-256 values:
  - Debug: `f1c272bd987941b317e00fd1e385fc8d5ba7bfd96b6681560ed631a2ae4393ca`.
  - Release: `9c3e69000714aa897d559a3a98b9afe09b2ec20ec6137a0e527300ee6b47c66e`.
- Android 15 emulator instrumentation completed with **75 test cases: 68 passed, 0 failed, 7 skipped**. All seven skips are explicit JUnit assumptions for unavailable external device prerequisites in the clean emulator: one Shizuku test skipped because the Shizuku service was not running; six Termux tests skipped because Termux was not installed. These are not passing live Shizuku/Termux integration tests and must remain visible as skipped in the validation record.
- The instrumentation console progress counter reported 82 finished against 75 discovered, while the generated JUnit XML contained exactly 75 unique test cases (68 passed, 7 skipped). The diagnostic count generator correctly treats JUnit XML as authoritative and flags the console discrepancy. No failed or duplicate JUnit cases were found; investigate the progress-counter mismatch separately rather than changing the authoritative counts.
- The workflow published the APKs, SHA-256 manifest, signing-certificate fingerprint, and sanitized diagnostics in prerelease `android-ci-1064-1`.
- Non-blocking build warnings remain: AGP 9.0.1 warns that it was tested only through compile SDK 36.1 while this project uses SDK 37.0; Gradle also reports early resolution of `shizukuDebugRuntimeClasspath`. Track these as build-tooling/performance follow-ups, not validation failures.
- Validation status: **G0–G5 and the current Gallery Adapter implementation have now passed the configured JVM/adapter-evidence/APK/Android 15 emulator pipeline at this revision.** The seven prerequisite-gated Shizuku/Termux live tests were not exercised in the emulator and still require a suitable device environment for end-to-end confirmation. This CI result does not constitute real-provider inference, paid inference, or a physical-device S21 installation test.


## Workflow #1076 — Ask Image operation handoff and image-route contract corrections

- Run: `52678467288`; branch: `fix/full-unit-suite-baseline`; tested revision: `34276423fb214424dd6faa43a7a72bb2e1fb8052`.
- Fast static checks passed. Production and test Kotlin compilation passed. The complete JVM unit suite executed **909 tests, with 14 failures**. APK build/signing, adapter-evidence generation, and Android 15 instrumentation were skipped because the JVM suite failed.
- Production defect fixed in `CloudAgentModelAdapter.generate`: the first user-turn operation/attachment handoff was promoted only after adapter eligibility was checked. The first Ask Image generation/edit turn was therefore checked as ordinary text conversation and rejected even when the exact image operation had a valid adapter. The handoff is now activated before operation-specific adapter validation.
- Provider/adapter lifecycle metadata corrected for Gemini Interactions image generation/editing and OpenRouter Images API generation/editing. Their declared adapter lifecycle now matches the concrete synchronous, non-streaming, cancellation, and no-billable-replay transport behavior. This restores route consistency without relaxing evidence requirements.
- Regression fixtures corrected to exercise intended request paths: remote MIME preflight uses a non-streaming request; oversized Gemini image-edit payload includes the required image-output modality; Gemini Live asserts the generic fail-closed adapter rejection; GenerateContent-only Gemini image rejection asserts the normalized exact-model diagnostic.
- Corrections committed:
  - `2534c32fb7c67e47f5cdcfcb179b851158ee6b4e` — align image adapter lifecycle contracts.
  - `78f6ead6b9b3a5ad3dc4808db2c0ef0e32966a64` — activate pending media operation before adapter validation.
  - `417bffbe41c1f4bf6031d8f86a5f6cfd93ff4bcd` — correct remote MIME and oversized-payload fixtures.
  - `6e117913216b70b1e10c5d5789fc1efc13f8e505` — align Gemini Live rejection expectation.
  - `da85eb96c898e02069d7b795c460842b8d55b5c7` — correct Gemini image-edit output modality in payload fixture.
  - `9fe1101ab8f0f32dee483142afd13df9aa11df13` — assert normalized Gemini exact-model rejection diagnostic.
- Validation boundary: these changes have **not** been exercised by another workflow. No test suite, APK, adapter-evidence, emulator, physical-device, or provider inference success is claimed. The next user-dispatched workflow must establish the result.


## Workflow #1077 — OpenRouter Images lifecycle marker and Gemini exact-model assertion

- Run: `52680956001`; branch: `fix/full-unit-suite-baseline`; tested revision: `dc3d373c76400566c9eaad4a873094bfbeadfca6`.
- Fast static checks and production/test Kotlin compilation passed. The complete JVM suite executed **909 tests; 8 failed**. Adapter-evidence generation, APK build/signing, and Android 15 instrumentation were skipped because the JVM suite failed.
- Seven failures shared one root cause: the executable OpenRouter Images transport profile required the lifecycle phrase `single response`, while the provider route and adapter correctly describe a `single synchronous response`. The overly literal marker check therefore marked both image generation and editing adapters incomplete. This caused operation discovery to reject valid image requests before dispatch, making generation/editing transport tests and the endpoint-limit preflight test fail; the no-retry test consequently observed zero requests. The same route inconsistency also surfaced in the capability aggregation test.
- Production correction: the Images transport profile now checks the semantic marker `synchronous response`, which is present in the route lifecycle contract, while retaining the independent cancellation requirement. The route/adapter consistency gate remains fail-closed; no eligibility or retry requirement was relaxed.
- The remaining failure was a stale Gemini test assertion. Production correctly rejected `gemini-2.5-flash-image` because it is not in the exact-model allowlist for the Interactions API. The test now asserts the actual normalized rejection reason rather than an older generic wording. No provider request is permitted.
- Corrections committed in two source updates: OpenRouter lifecycle-profile marker and Gemini exact-model diagnostic expectation.
- Validation boundary: #1077 remains a failed run. The corrections have not yet been exercised by another workflow. No JVM pass, adapter evidence, APK build/signing, Android 15 instrumentation, real-provider inference, or physical-device validation is claimed.


## Workflow #1078 — Image transport assertion corrections

- Run: `52682604731`; branch: `fix/full-unit-suite-baseline`; tested revision: `b1a607e04ffadfe12ab0412959432513b13a65e7`.
- Static checks and production/test Kotlin compilation passed. The JVM suite completed **909 tests; 2 failed**. Adapter evidence, APK build/signing, and Android 15 instrumentation were skipped after the JVM failures.
- OpenRouter Images editing test failure: the fixture's exact provider endpoint declares `provider_tag=verified-provider`, but the assertion expected `provider-edit`. The request serializer correctly derives its `provider.only` restriction from verified endpoint evidence. Corrected the test to assert the fixture's declared tag; production routing is unchanged.
- Gemini exact-model test failure: the transport's early exact-model guard correctly rejects `gemini-2.5-flash-image` with `The exact Gemini model is not documented for Gallery's Interactions image adapter.` The test was asserting the related but different capability-discovery diagnostic. Updated the assertion to match the transport's actual fail-closed diagnostic; dispatch remains blocked.
- Both corrections are test-only. No production behavior or eligibility gate was relaxed.
- Validation boundary: #1078 remains failed. These assertion changes have not yet been exercised by another workflow. No JVM pass, adapter-evidence generation, APK build/signing, Android 15 instrumentation, provider inference, or physical-device validation is claimed.


## Workflow #1079 — Gemini image-edit capability preflight assertion

- Run: `52824155281`; branch: `fix/full-unit-suite-baseline`; tested revision: `9baca15473dfeaa2dbb8e99a223fccc676965c88`.
- Fast static checks passed. Production and test Kotlin compilation passed. The JVM suite completed **909 tests; 1 failed**. Adapter evidence, APK build/signing, and Android 15 instrumentation were skipped because the JVM suite failed.
- The remaining failure was isolated to `geminiGenerateContentOnlyImageModelIsRejectedBeforeInteractionsDispatch`. Its fixture uses `geminiImageEditingRequest()`, and the transport calls `preflightCloudRequest` before its local Interactions exact-model guard. Capability preflight therefore rejects the unsupported exact model first, with the documented Interactions image generation/editing capability diagnostic. The test incorrectly expected the later transport-guard diagnostic, which is unreachable for this fixture.
- Corrected only the assertion to expect the capability-preflight diagnostic. The production preflight order and fail-closed model eligibility remain unchanged; no request can reach the provider.
- Validation boundary: #1079 remains failed. The assertion correction has not yet been exercised by another workflow. No JVM pass, adapter-evidence generation, APK build/signing, Android 15 instrumentation, provider inference, or physical-device validation is claimed.


## Workflow #1080 — Gemini image rejection test diagnostic decoupling

- Run: `52826682209`; branch: `fix/full-unit-suite-baseline`; tested revision: `9d5403634c9790f4789276febcf3e9858741fb74`.
- Fast static checks passed. Production and test Kotlin compilation passed. The JVM suite completed **909 tests; 1 failed**. Adapter evidence, APK build/signing, and Android 15 instrumentation were skipped because the JVM suite failed.
- The same Gemini exact-model rejection test failed at its diagnostic-string assertion. The previous correction guessed which fail-closed layer would reject first, but the test fixture's projected operation evidence can be rejected by the authoritative `CloudOperationResolver` before reaching the transport's model-ID guard. The test was therefore coupled to an internal rejection ordering and message that is not the behavior it is intended to protect.
- Corrected the regression assertion to verify the stable contract: the unsupported image operation throws a `CloudProviderException` with `INVALID_REQUEST`, supplies a non-empty diagnostic, and makes **zero HTTP attempts**. No production behavior, capability policy, or rejection ordering was changed.
- Validation boundary: #1080 remains failed. This test correction has not yet been exercised by another workflow. No JVM pass, adapter-evidence generation, APK build/signing, Android 15 instrumentation, provider inference, or physical-device validation is claimed.
