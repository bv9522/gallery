# Cloud Model Picker and Chat UX Refinement Roadmap

**Status:** Approved by Brian on 2026-12-09 — Chunks 1–6 have implementation commits, with validation intentionally deferred until the post-Chunk 6 batch is ready.  
**Scope:** Cloud model catalog classification, model-picker filters and state, shared Agent Chat UX, and interface-scoped Cloud model/endpoint eligibility for AI Chat, Agent Chat, Ask Image, Audio Scribe, and Video Moment.  
**Repository companion:** `docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md` remains the authoritative Android MCP/device test ledger. This document is a focused implementation roadmap; it does not change the existing 12-chunk Android MCP test sequence or claim any implementation/test work has been completed.

## Goals and non-goals

Deliver a clearer, more predictable Cloud model picker, a consistent Agent Chat action surface, and interface-aware Cloud operation routing while preserving local Gemma behavior, tool authorization, and Android MCP dispatch.

- Keep the complete Gemini and OpenRouter catalogs visible when no filters are selected.
- Separate chat compatibility, model type, series, I/O capabilities, and pricing.
- Make every selected filter behave predictably and never reintroduce models that a prior criterion excluded.
- Preserve picker state when navigating into a model/chat and returning.
- Keep Native Commands available throughout Agent Chat, not only in the initial prompt suggestions.
- Preserve existing model Details disclosure while removing redundant information.
- Make changes incrementally, with focused tests and a full regression/build gate.

**Out of scope:** Broad provider/runtime rewrites, changes to Native Commands execution or approval policy, changes to local Gemma chat, live Gemini/OpenRouter requests, credential setup, paid inference, automatic paid fallback, or S21 installation/testing. The interface-scoped endpoint work approved in Chunk 9 is the narrowly defined exception to the original provider-execution non-goal. Pricing is informational and must not trigger a provider request.

---

## Chunk 0 — Baseline audit and implementation map

**Purpose:** Establish the actual current implementation before changing it.

1. Inspect the current picker screen, filter state/model, catalog normalization, Gemini/OpenRouter catalog sources, model metadata/details disclosure, and navigation/ViewModel ownership.
2. Trace how chat compatibility, provider availability, function calling, structured output, model type, series, modalities, and pricing are represented and consumed.
3. Trace Agent Chat's prompt-action row and Native Commands entry point. Identify why Native Commands disappears after the first message and determine the smallest shared/persistent action-row location that fits the existing chat layout.
4. Identify current tests and gaps. Record relevant source files and the existing baseline test count/build status.
5. Preserve unrelated working-tree changes. Do not make broad refactors.

**Acceptance criteria**
- A concise source map identifies the authoritative classification and filter predicate paths.
- The Native Commands disappearance is explained by the prompt-row lifecycle, not worked around with a duplicate command implementation.
- No source changes in this chunk.

---

## Implementation clarifications adopted after Chunk 0

The following five clarifications were approved after review of the Chunk 0 audit. They refine the existing scope; they do not reopen or repeat the baseline audit.

1. **Model Type and Series multi-selection:** Multiple selected values within Model Type use OR (a model may match any selected type); multiple selected values within Series also use OR. Model Type and Series are separate categories and combine with AND. Input/Output modality selections retain their explicitly specified all-selected AND behavior. Pricing retains its separately specified union rules.
2. **Pricing and monotonicity:** The no-broadening/monotonicity rule applies when adding restrictive criteria. Pricing is the explicit exception: adding an allowed pricing class to the selected Pricing union may broaden that facet's matches. Pricing's union still combines with all other categories using AND.
3. **Chat metrics/context disclosure:** The existing lower Cloud chat metrics/context section is to be collapsed as a whole by default, not just static model metadata. This includes request timing/counts, token usage, estimated cost, context-window/projection information, and related context notices. Preserve all information and make it available on expansion; do not alter enforcement or metric collection.
4. **Persistent Native Commands placement:** Keep the existing Native Commands button style, catalog, bottom sheet, exact prompts, and execution path. Move its entry point into the existing persistent Agent Chat action-row/composer placement on both local and Cloud Agent Chat so it remains available before and after messages. Do not create a new executor or duplicate action surface.
5. **Series evidence:** Series recognition must use an explicit, testable registry grounded in exact model IDs and reliable provider catalog metadata (including catalog names where appropriate). Do not infer Series from broad architecture fields, loose substring matches, or unverified descriptive text. Preserve unknown classifications internally without exposing an Unknown/Other Series option.

---

## Chunk 1 — Catalog taxonomy: Model Type and Series

**Purpose:** Normalize the two distinct classification dimensions using evidence rather than name-prefix guesses.

### Model Type

Rename the former Family/Type filter to **Model Type**. Use these user-facing values:

- **Text** — strictly text-only input/output; no image, audio, video, or file capability.
- **Multimodal** — general-purpose conversational models that support text plus one or more additional modalities.
- **Image**
- **Audio** — replaces “Audio/Music”.
- **Video**
- **Embedding**
- **Specialized** — purpose-specific/non-general conversational models, including task-oriented model families such as audio or image generation models.

Classification rules:
- A conversational model that accepts images is Multimodal, not automatically Image.
- Image/Audio/Video/Embedding types describe models whose primary catalog task is that specialized processing or generation capability.
- Specialized is the catch-all for non-general-purpose models; do not create an “Other specialized” or “Other” choice.
- Do not classify by a loose substring alone. Prefer exact model ID/task evidence, provider metadata, and an explicit registry with tests.
- Keep Model Type independent from Input/Output modality capability.

### Series

Rename **Family** to **Series**.

- Remove the “Other reported series” choice and do not expose an “Other” or “Unknown” Series filter button.
- Populate Series from real, reported model series; show only values that have matching catalog models.
- Expand the known series registry based on the live OpenRouter catalog and provider model identifiers. Include **Super** as a candidate series where exact model IDs/catalog names support it (for example, NVIDIA Nemotron 3.5 Super VL); do not infer that every occurrence of “super” in descriptive text is a series.
- Retain already-supported values such as Flash, Pro, Lite, Nano, and Lyria only where the exact provider model metadata supports them.
- Inspect additional catalog entries for other genuine series labels (for example, Ultra, Mini, Small, or Coder) and include them only when they represent a consistent named series rather than a size, capability, task, or marketing descriptor.
- Avoid a hard-coded list that becomes stale. Use a small explicit normalization/alias registry over provider catalog metadata and exact model IDs; dynamically render the distinct recognized values present in the current catalog.
- Do not treat OpenRouter's `arch` field as a complete Series field: it describes broader architecture/family groupings (such as GPT, Claude, Gemini, or Llama), not necessarily the product series the picker needs.

**Acceptance criteria**
- Type and Series are independent categories and combine with AND.
- Multiple selected Model Type values combine with OR within Model Type; multiple selected Series values combine with OR within Series.
- Series recognition is explicit, evidence-backed, and testable; it does not rely on broad architecture fields or loose substring guesses.
- Tests cover representative Gemini and OpenRouter IDs, including multimodal conversational models, specialized generation/embedding models, and Nemotron Super, plus unknown IDs and alias/metadata evidence.
- Unknown/unrecognized classifications remain internally diagnosable but do not appear as selectable “Other” or “Unknown” filter options.

---

## Chunk 2 — Input / Output capability filters

**Purpose:** Make modality filtering clear and symmetric.

Top-level category label: **Input / Output**.

Render two vertically arranged rows:

- **Input:** Text, Image, Audio, Video, File, Embedding
- **Output:** Text, Image, Audio, Video, File, Embedding

Rules:
- The row heading supplies the Input/Output context; individual buttons must not repeat “Input” or “Output” prefixes.
- Remove “Not reported” from the visible filter choices.
- Preserve unknown/not-reported values internally for diagnostics and model Details where appropriate.
- Multiple selected modalities within a row are cumulative requirements: a model must support every selected modality in that row. Do not OR them together.
- Input and Output rows are separate criteria and combine with the other filter categories using AND.

**Acceptance criteria**
- Input and Output are visibly distinct, vertically arranged, and use the exact six options above.
- Tests cover single and multiple selections, unknown metadata, and independent input/output requirements.

---

## Chunk 3 — Pricing evidence and selection semantics

**Implementation note (2026-12-18):** The Picker Pricing facet is separated from Chat Compatibility, exposes Free/Paid/Unknown, uses inclusion-union matching, and prevents the mutually exclusive Free+Paid pair through the UI selection helper. Pricing remains independent from the other filter categories. OpenRouter classification continues to use exact provider model/variant records and both prompt/completion rates; malformed, missing, negative, or non-finite values remain Unknown. The existing Registry enrichment includes 47 exact-ID Gemini paid-rate findings; the projection now uses only high-confidence `FIRST_PARTY_PRICE_EXACT_ID` evidence to fill Unknown live pricing, retains published paid rates even when a free tier is documented, and never overwrites live provider pricing. Unverified Gemini entries remain Unknown rather than receiving family-wide assumptions. Tests and CI validation remain pending with the Chunk 1–3 batch.

**Purpose:** Improve pricing coverage while preserving an honest Unknown state.

Visible Pricing choices: **Free**, **Paid**, **Unknown**.

### Evidence hierarchy

1. Live provider catalog pricing fields.
2. Official provider pricing documentation.
3. A maintained exact-model-ID pricing registry when official documentation supplies the price but the live catalog does not.
4. Unknown when evidence is missing, invalid, ambiguous, or cannot be tied to the exact model ID/variant.

### OpenRouter

- Use exact model/variant catalog records.
- Evaluate both applicable `pricing.prompt` and `pricing.completion` values.
- **Free** only when both applicable prices are present, valid, and zero.
- **Paid** when either applicable price is valid and nonzero.
- **Unknown** when required values are missing, malformed, or cannot be interpreted safely.
- Do not classify a model as Free merely because one price is zero.

### Gemini

- Use official model-specific pricing documentation and exact-model-ID registry entries.
- Distinguish free-tier eligibility from paid-tier pricing. The existence of a free tier does not prove that every model is free for every account/project.
- Do not infer prices or free status across an entire model family.
- If account/project eligibility is not established by available evidence, preserve Unknown where that uncertainty affects the classification.
- No live provider request or credential is needed for this work.

### Pricing multi-selection behavior

Pricing is a special inclusion facet:

| Selected Pricing values | Included pricing classes |
|---|---|
| None | All classes; no pricing restriction |
| Free | Free |
| Paid | Paid |
| Unknown | Unknown |
| Free + Unknown | Free **or** Unknown |
| Paid + Unknown | Paid **or** Unknown |
| Free + Paid | Disallowed |
| Free + Paid + Unknown | Disallowed |

Within Pricing, selecting more than one allowed class includes the union of those classes. The resulting Pricing match is then ANDed with every other selected category. A model does not need to be both Free and Unknown; those are mutually exclusive classifications.

**Acceptance criteria**
- The picker retains all three choices.
- Pricing improvements reduce avoidable Unknown classifications without fabricating certainty.
- Tests cover zero/nonzero/missing/malformed prompt and completion rates, exact variants, Gemini model-specific documentation profiles, and every selection combination above.
- Pricing remains informational only and does not block selection or initiate inference.

---

## Chunk 4 — Filter predicate and result semantics

**Implementation note (2026-12-18):** The shared picker predicate now evaluates every selected category against each model in the original catalog, with explicit category semantics: AND across categories, OR within Model Type and Series, AND across selected modalities within each Input/Output direction, and a Pricing inclusion union with the Free+Paid pair treated as invalid. Search is applied before the final sort and cannot restore excluded models. Added regression coverage for restrictive-category monotonicity, zero-result stability, the Pricing-union exception, and restoration from the original catalog after removing filters. Validation is intentionally deferred to the post-Chunk 6 workflow; this commit does not claim the new tests have run.


**Purpose:** Fix the current additive/re-expanding behavior.

Use one consistent predicate over the original complete catalog. Do not progressively filter a previously filtered collection in a way that can reintroduce excluded models.

- No selected filters means show every catalog model, including unavailable models, unknown chat compatibility, specialized types, and unknown pricing.
- AND across selected filter categories.
- Within Model Type, multiple selected values combine with OR; within Series, multiple selected values combine with OR. Model Type and Series combine with each other using AND.
- Within Input and Output, multiple selected modalities are all required.
- Pricing follows its explicitly defined union behavior from Chunk 3 and combines with all other categories using AND.
- Adding another restrictive criterion/category must never increase the result count; selected values within the OR-based Model Type and Series facets are alternatives within those facets, not additional restrictive criteria.
- Pricing is the explicit exception: adding an allowed value to its inclusion union can broaden the Pricing facet's matches. The completed Pricing match still combines with other categories using AND.
- If the result set reaches zero, adding further restrictive criteria must leave it at zero.
- Removing a criterion may broaden the result set; adding a restrictive criterion may only maintain or reduce it.
- Search and sorting apply to the filtered result set; neither may restore excluded models.

**Acceptance criteria**
- Unit/property-style tests establish monotonicity for restrictive criteria and explicitly test the Pricing-union exception.
- Tests verify OR-within-Type, OR-within-Series, and AND-between-categories.
- Regression tests prove that zero-result combinations remain zero as more restrictive criteria are added.
- Tests prove that clearing/removing filters can restore models from the original catalog, while adding filters cannot.

---

## Chunk 5 — Chat Compatibility facet and picker presentation

**Implementation note (2026-12-18):** Replaced the combined Chat-compatible/availability matrix and separate capability categories with one ordered **Chat Compatibility** category containing only three optional positive criteria: Available, Function calling: Supported, and Structured output: Supported. All three are unselected by default and combine cumulatively when selected. Gallery chat compatibility remains a separate model field and does not affect provider availability filtering. Unsupported/Unknown capability options and Chat-compatible/Specialized options are not exposed. Added regression tests for exact category order/options, unfiltered default catalog visibility, positive-evidence matching, independent compatibility metadata, and cumulative capability criteria. Validation remains deferred until after Chunk 6; the new tests have not yet run.

**Purpose:** Simplify the first filter category without losing independent metadata.

The first category remains titled **Chat Compatibility**, but remove the **Chat-compatible** selectable option because it is redundant in this menu.

Keep these selectable positive criteria:
- **Available**
- **Function calling: Supported**
- **Structured output: Supported**

Rules:
- Do not show Unsupported or Unknown filter buttons.
- Do not show Specialized in this category; Specialized belongs under Model Type.
- Preserve the underlying Gallery chat-compatibility classification and provider availability as separate facts. Removing the Chat-compatible filter button does not remove the compatibility model field or change which models can actually be opened in chat.
- Availability is optional and is not selected by default.
- With no filters selected, all catalog models remain visible.
- A model can be provider-available while not Gallery-chat-compatible; do not collapse these facts into one boolean.
- Capability filters must use explicit catalog/profile evidence; missing evidence is not proof of support.

### Final category order

1. Chat Compatibility
2. Model Type
3. Series
4. Input / Output
5. Pricing

### Preserve and refine existing picker UI

- Keep the overall **Filter & Search** section independently collapsible and collapsed by default.
- Keep each filter category independently collapsible.
- Preserve the current left-aligned layout, category separators, search, sort, active-filter chips, and Clear all.
- Keep filter labels concise and consistent.
- Keep the complete catalog visible when the user has not selected any filters.
- Do not add visible Unsupported, Unknown, Not reported, Other, or Other reported series choices. The sole Unknown filter button is Pricing → Unknown.

**Acceptance criteria**
- Category order and options match this specification exactly.
- No filter is selected by default.
- Clear all restores the unfiltered complete catalog.
- Chat compatibility and availability remain separate internally.

---

## Chunk 6 — Picker metadata disclosure and navigation state

**Implementation note (2026-12-18):** Removed the expanded Details display-name duplicate while retaining the exact provider model ID and remaining metadata. Search, sort, selected filters, filter-category disclosure, and the overall Filter & Search disclosure now live in a dedicated Hilt ViewModel scoped to the picker navigation entry. The entry remains on the back stack under Cloud Chat, so returning restores the picker state without introducing DataStore or another persistence layer. Added a Compose regression test that removes and recreates the picker content while retaining the navigation-scoped state holder and verifies the full state set. Validation remains deferred to the combined post-Chunk 6 workflow; these tests have not yet run.

**Purpose:** Remove duplication and stop the picker from forgetting the user's work.

### Model list row and Details

- The collapsed model row already displays the model name and exact provider model ID.
- Remove the redundant model-name metadata row from the expanded Details disclosure.
- Retain the other useful metadata in Details.
- Keep Details independently expandable per model.

### Persistent picker state

Preserve the following when opening a model/chat and returning to the picker:
- Search query
- Sort order
- Selected filters
- Expanded/collapsed state of each filter category
- Overall Filter & Search expanded/collapsed state

The current state is lost because it is owned by a picker-list composable that is recreated. Move ownership to an appropriate navigation-scoped/shared state holder (for example, the existing ViewModel/navigation state architecture) after inspecting the actual lifecycle. Do not prescribe or introduce a second state system unnecessarily.

**Acceptance criteria**
- Compose/navigation regression tests open a model/chat and return, verifying all listed state is unchanged.
- Removing the duplicate model-name row does not remove other Details metadata.
- Per-model Details expansion remains independent.

---

## Chunk 7 — Chat metadata disclosure and Agent Native Commands persistence

**Purpose:** Keep chat uncluttered while preserving access to important deterministic actions.

### Chat metadata and runtime metrics

- Put the existing lower Cloud chat metrics/context section behind one compact, collapsible disclosure, collapsed by default.
- This disclosure covers the entire existing lower section, including request counts/timing, token usage, estimated cost, context-window and prompt/output projection information, and related context-limit notices—not merely static model metadata.
- Preserve all of this information and make it available on demand when expanded.
- Do not alter metric collection, model execution, or token-limit enforcement.

### Cloud Agent Chat composer layout stability

- The Cloud Agent Chat text composer must retain exactly the same dimensions when the on-screen keyboard opens as it has before the keyboard opens. Its height and width must not shrink, stretch, compress, or otherwise change as a side effect of IME/keyboard appearance, metrics visibility, or available chat-window height.
- The collapsible lower metrics/context disclosure should reduce its default footprint, but that alone is not sufficient. Verify and correct the actual window/insets/Compose layout behavior if the composer still changes dimensions.
- Keep the composer usable and correctly positioned above the keyboard; do not solve this by hiding the composer, disabling resizing in a way that clips it, or allowing overlap with the keyboard.
- This requirement is specific to Cloud Agent Chat, where the issue was observed. Do not regress local Gemma composer behavior.
- Add a regression test or the strongest feasible UI/layout verification for keyboard-visible versus keyboard-hidden composer bounds. Record any limitations if the test environment cannot reliably exercise the real IME.

### Cloud Agent Chat attachment experience and Local Gemma parity

- Cloud Agent Chat must provide a one-for-one transfer of the existing Local Gemma attachment menu actions and capabilities. Do not retain the current single generic “Attach supported media” entry as a reduced substitute.
- Reproduce the Local Gemma menu actions:
  - **Take a Picture**
  - **Pick from Album**
  - **Record Audio Clip**
  - **Input history**
  - **SAF file-tree picker** — this replaces Local Gemma's **Pick wav file** entry in Cloud Agent Chat.
- The only intended menu-level difference is replacing the WAV-specific picker action with the SAF file-tree picker. Preserve the other actions and their behavior, media handling, attachment submission path, and applicable permission/availability safeguards.
- Reuse the existing Local Gemma handlers and shared attachment infrastructure wherever possible. This is a parity migration, not a redesign or a second attachment implementation.
- Do not silently substitute a different picker or destination for an existing action during the parity transfer. In particular, inspect and document the current Pick from Album behavior (currently reported to open Google Photos rather than Samsung Gallery); preserve the existing Local Gemma behavior for parity unless Brian separately approves changing that behavior. Do not claim Samsung Gallery integration unless it is actually implemented and verified.
- Preserve Cloud model-specific supported-media validation and existing security/permission checks. A menu option must not imply that every provider/model accepts every attachment type.

### Attachment feedback and on-chat preview

- When a file/media item is selected through Cloud Agent Chat, provide visible feedback within the chat interface rather than relying only on the current attachment-confirmation message below the composer.
- Show an appropriate preview on the chat screen: an actual thumbnail for image content when available; an appropriate audio/file representation (such as an icon and filename) for non-image files. Do not fabricate thumbnails or attempt to render unsupported content as an image.
- Display a useful filename and attachment state (for example, selected/uploading/ready or an actionable failure state) so the user can tell what was attached.
- Keep the existing attachment confirmation/path information available where useful, but avoid duplicate or cluttered feedback.
- Preserve the existing attachment pipeline, URI/SAF access handling, validation, and submission semantics. Do not copy file contents into an unsafe or unnecessary location merely to create a preview.
- Add focused tests for preview/feedback rendering, supported and unsupported media handling, and attachment state transitions where feasible.

### Composer warning

- Remove the redundant message under the composer that says function calling is unsupported.
- Disabled/unavailable composer controls and their existing capability gating already communicate the limitation.
- Do not remove or weaken capability checks.

### Native Commands

- Native Commands must remain available throughout Agent Chat, not only in the initial empty-state prompt suggestions.
- Prompt suggestions are transient and correctly disappear after the first message; Native Commands is a persistent action and must not share that transient lifecycle.
- Keep Native Commands in the existing chat prompt/action-button visual style and familiar action row.
- Place its entry point in the existing persistent Agent Chat action-row/composer placement on both local and Cloud Agent Chat, so it remains available before and after messages. The current empty-state-only placement must not control its lifecycle.
- Keep the same command sheet/catalog and exact-prompt callback. Do not create a second execution surface or duplicate command implementation.
- Keep its deterministic app-side resolution/dispatch through the existing NativeAgentRuntimeExecutor and authoritative command registry. It must not depend on model function-calling support and must not be replaced by model-generated instructions.
- Preserve existing approval, authorization, Shizuku, Termux, and tool-result safeguards.
- Do not alter Skills/MCP capability gating or composer attachment behavior as part of this UI fix.

**Acceptance criteria**
- Cloud Agent Chat composer bounds remain unchanged when the keyboard opens; the lower metrics/context disclosure is collapsed by default and does not cause composer compression.
- Cloud Agent Chat exposes the Local Gemma attachment actions one-for-one, with SAF replacing Pick wav file, and retains the existing Local Gemma behavior for Pick from Album unless separately approved.
- Cloud attachment selection produces an in-chat preview/attachment status appropriate to the media type, with safe handling for unsupported content.
- Agent Chat shows Native Commands before the first message and after multiple messages.
- Selecting a command follows the same existing deterministic dispatch path and prompt behavior.
- Native Commands availability remains independent of the selected model's function-calling metadata.
- Chat metadata is collapsed by default and can be expanded.
- The unsupported-function-calling warning is absent, while actual capability gating remains unchanged.
- Gemma Standard, Cloud Standard, Gemma Agent, and Cloud Agent behavior is not regressed.

---

## Chunk 8 — Regression, build, and review gate

Run the checks in this order and record exact commands, commit SHA, counts, and outcomes:

1. Focused catalog normalization and exact-ID classification tests.
2. Focused Series/Model Type registry tests.
3. Focused pricing tests, including OpenRouter prompt/completion rates and Gemini exact-ID profiles.
4. Focused filter-predicate tests, all Pricing combinations, monotonicity, and zero-result behavior.
5. Picker Compose tests for category order/options, default-unfiltered state, disclosure, duplicate-title removal, and navigation state restoration.
6. Chat Compose tests for compact metadata disclosure, removal of the redundant warning, and persistent Native Commands in empty and non-empty Agent Chat.
7. Full `:app:testShizukuDebugUnitTest`.
8. `:app:assembleShizukuDebug`.
9. `:app:assembleShizukuDebugAndroidTest`.
10. `git diff --check`.
11. Review the final diff for scope, source-of-truth boundaries, and unintended local Gemma/runtime/authorization changes.

Report AndroidTest APK compilation separately from instrumentation execution. A successful AndroidTest assembly is not evidence that instrumentation ran. Do not install on the S21 or run device acceptance without Brian's separate explicit approval and the normal package/version/signature safety checks.


## Chunk 9 — Interface-scoped Cloud model eligibility and endpoint routing

**Purpose:** Unify the endpoint-routing work and Cloud model expansion by making model selection aware of the interface and operation being opened. This is a roadmap amendment approved by Brian on 2026-12-23. It extends the completed Picker/Registry foundation; it does not replace it.

### In-scope interfaces

Only these five interfaces participate in this expansion:

- **AI Chat**
- **Agent Chat**
- **Ask Image**
- **Audio Scribe**
- **Video Moment**

The following Gallery experiences are explicitly out of scope for this work: Instant Media Search, Prompt Lab, Tiny Garden, Mobile Actions, Scrapbook, and XR Language Teacher. Do not add Cloud model pickers or endpoint routing to them as part of this chunk.

### Interface eligibility matrix

Eligibility is based on the operation the interface actually performs, not solely on a model's primary Model Type label. Use normalized input/output modality and operation evidence. A model may qualify for a specialized interface even when its primary type is Multimodal or Specialized, provided the required operation is supported.

| Interface | Eligible model types / capability | Required operation shape |
|---|---|---|
| **AI Chat** | General-purpose **Text** and **Multimodal** models | Text conversation; multimodal input/output only where the interface and adapter support it |
| **Agent Chat** | The same general-purpose **Text** and **Multimodal** model set as AI Chat | Text conversation; model-directed agent tools are an optional capability, not a prerequisite for opening the interface |
| **Ask Image** | Models that can accept image input and return a usable text response; include general Multimodal models and image-specialized models when their actual capabilities match | Image understanding / image-question answering |
| **Audio Scribe** | Models that accept audio input and return text; include audio-specialized and multimodal models with that operation | Audio transcription / audio understanding |
| **Video Moment** | Models that accept video input and return a usable text response; include video-specialized and multimodal models with that operation | Video understanding / analysis |

Do not include a model merely because its name, description, primary Model Type, or provider catalog category contains “image”, “audio”, or “video”. Require explicit, sufficiently trustworthy capability and operation evidence.

This chunk does not silently turn Ask Image into an image-generation UI, Audio Scribe into a speech-generation UI, or Video Moment into a video-generation UI. Generation operations may be added only if the relevant interface is deliberately extended to expose that user workflow. The operation registry should be capable of representing generation separately, so a future UI extension does not require another endpoint architecture rewrite.

### Function calling versus Native Commands

These are separate execution paths and must remain separate in code, UI, eligibility, and tests.

1. **Native Commands are deterministic app-side actions.** The user explicitly selects a command; Gallery resolves and dispatches it through its existing command registry/runtime path. The model does not choose the operation, generate a tool call, or need function-calling support. Native Commands must remain available independently of model type, modality, and function-calling metadata wherever the interface already exposes the Native Commands action surface. Do not make Native Commands a model-eligibility criterion.
2. **Function calling is model-directed tool invocation.** The model emits a structured tool/function call in its response; Gallery validates and dispatches that call, then returns the result to the model. It is relevant to Agent Chat's model-directed Skills/MCP/agent-tool workflows, not to the user's direct Native Commands selection.
3. **Agent Chat eligibility must not require function calling.** A general Text or Multimodal model may open Agent Chat even when function calling is unsupported or unknown. In that case ordinary conversation and deterministic Native Commands remain available; model-directed tool features must be visibly unavailable/disabled according to existing capability gating. When function calling is explicitly supported and Gallery's provider adapter supports the required tool-call format, the model-directed agent features may be enabled.
4. Keep the existing optional **Function calling: Supported** Picker criterion as a positive-evidence filter. It describes model capability; it does not define whether Native Commands can be used or whether a general model can open Agent Chat.
5. Never infer function-calling support from Native Commands availability, and never route a Native Command through model-generated function calls.

### Endpoint and operation capability model

Add a normalized, provider-qualified operation/endpoint capability layer to the existing Cloud Registry/model projection. Do not create a second model catalog or infer executable support from provider catalog claims alone.

Keep these facts distinct:

- **Provider advertises the operation:** provider/catalog/API evidence says the model or provider supports it.
- **Gallery adapter implements the operation:** Gallery has request serialization, transport, response parsing, error handling, and (where applicable) streaming for that operation.
- **Model is eligible for this interface:** the model's proven capabilities match the interface's required input/output operation.
- **Account/access eligibility:** existing availability, credentials, access tier, and pricing acknowledgement rules remain independent.

The normalized operation registry must support at least:
- Text conversation
- Image understanding
- Image generation (future-capable; not automatically exposed in Ask Image)
- Audio transcription / audio understanding
- Speech/audio generation (future-capable; not automatically exposed in Audio Scribe)
- Video understanding / video analysis
- Video generation (future-capable; not automatically exposed in Video Moment)
- Embeddings (represented accurately but not surfaced in these five interfaces unless a future interface explicitly consumes them)

Use stable operation identifiers and provider-specific adapter mappings. Provider endpoint URLs, HTTP methods, request schemas, response schemas, streaming support, and required parameters belong in provider adapters/operation definitions, not in UI composables or model-name heuristics. Display understandable operation labels in the Picker; show provider-specific endpoint details where useful in model Details/diagnostics. Do not assume providers share identical URL paths or wire formats.

A provider-advertised operation is not selectable/executable until Gallery has a compatible adapter. Conversely, a model's Model Type alone must not hide a supported operation when the operation evidence and Gallery adapter both establish compatibility.

### Picker behavior and presentation

- The model picker must receive an explicit interface/operation context from the navigation route that opened it. Do not infer the target interface from the current screen title or global mutable state.
- Show only models eligible for the selected interface by default, while preserving existing provider, search, sort, filter, availability, and cost behavior within that eligible catalog.
- Expose the relevant **Model Type** and **Endpoint / Operation** facets in each applicable picker context. The Endpoint / Operation facet must list only operations relevant to that interface and executable by Gallery for the selected provider/model context.
- Keep Model Type and operation as separate dimensions. For example, a Multimodal model can qualify for Ask Image, Audio Scribe, or Video Moment when its corresponding input modality and output operation are supported.
- Preserve existing filter semantics: AND across categories; OR within Model Type/Series; cumulative AND for selected Input and Output modalities; Pricing's documented inclusion-union exception. Adding interface eligibility must not reintroduce models excluded by selected filters.
- Retain a route/interface context when opening a model and returning to the Picker, alongside the already-preserved search, sort, filters, and disclosure state.
- No eligible models is a valid empty state. Explain that no models currently meet the interface's supported capability/adapter requirements; do not silently fall back to an incompatible model or another endpoint.
- Native Commands visibility/availability is independent of these model filters wherever that command surface exists.

### Endpoint dispatch and safeguards

- Replace hard-coded endpoint selection with an explicit operation resolver driven by provider + selected model + requested operation/interface context.
- Both streaming and non-streaming inference paths must use the same authoritative operation resolution so they cannot disagree about the endpoint.
- Each implemented operation must own its provider-specific request and response mapping. Do not send image/audio/video generation or transcription requests through the chat-completions endpoint merely because a generic chat adapter exists.
- Reject unsupported provider/model/operation combinations before sending a request, with an actionable explanation. Do not silently downgrade, reinterpret an attachment, or retry against a different endpoint.
- Preserve existing authentication, request identifiers, error classification, retry-after handling, pricing acknowledgement, user consent, attachment validation, and data-protection behavior.
- Preserve existing AI Chat and Agent Chat text conversation behavior and local Gemma paths. This is a Cloud capability expansion; it must not alter LiteRT/Gemma inference or Android MCP runtime dispatch.
- No live provider calls, credentials, paid inference, billing changes, or automatic paid fallback are authorized by this roadmap amendment.

### Implementation sequence

1. **Audit and contract:** Trace the five interface entry points, Picker navigation arguments, existing Cloud model selection, current provider adapters, and current endpoint hard-coding. Produce an exact interface/operation/provider matrix before editing runtime code.
2. **Registry and projection:** Add normalized operation metadata with evidence/provenance and a distinct Gallery-adapter-support state. Add exact-ID/model capability tests and unknown-evidence behavior.
3. **Interface-aware Picker:** Pass explicit interface context, implement eligibility and relevant Model Type / Endpoint-Operation facets, preserve existing filter semantics and Picker state, and add UI tests for all five interfaces.
4. **Provider operation adapters:** Implement only operations required by the five current interfaces, with provider-specific request/response handling. Keep future generation/embedding operations represented but unavailable until a real interface and adapter exist.
5. **Integration and regression:** Connect each interface to the selected model/operation; test valid, invalid, unknown, and provider-mismatch cases; verify Native Commands remain model-independent and Agent model-directed tools remain function-call-gated.
6. **Review gate:** Run focused tests, full unit tests, Shizuku debug build, AndroidTest APK assembly, and diff review. Report exact commands, counts, commit SHA, and results. Do not dispatch a workflow, install on the S21, or perform device testing without Brian's separate approval.

### Acceptance criteria

- AI Chat and Agent Chat offer general Text and Multimodal models; Agent Chat does not exclude models solely for lacking function calling.
- Ask Image offers image-understanding-capable models, including eligible Multimodal models.
- Audio Scribe offers audio-input/text-output models, including eligible audio-specialized and Multimodal models.
- Video Moment offers video-input/text-output models, including eligible video-specialized and Multimodal models.
- Model Type and Endpoint / Operation are independently visible/filterable in the applicable interface picker context.
- Endpoint eligibility requires both model/provider evidence and a working Gallery adapter; provider catalog claims alone never imply Gallery execution support.
- Streaming and non-streaming paths resolve the same provider-specific operation.
- Unsupported or unknown combinations fail clearly before network dispatch; no silent endpoint fallback occurs.
- Native Commands remain deterministic, user-selected, and independent of model function-calling support.
- Model-directed Agent Skills/MCP/tool calls remain gated by explicit function-calling support and adapter compatibility.
- The six explicitly excluded experiences receive no Cloud picker/endpoint changes.
- Existing AI Chat, Agent Chat, Cloud Registry, Picker state/filter semantics, and all local Gemma behavior remain regression-free.


## Cross-cutting safeguards

- Preserve local Gemma Standard and Agent execution paths.
- Preserve the distinct Cloud Standard and Cloud Agent runtimes.
- Native Commands remain deterministic app-side actions, not model-directed tool calls.
- Model-generated claims never establish that Shizuku, Termux, or any device capability was actually accessed.
- Do not weaken authorization, approval, allowlists, duplicate-side-effect prevention, or result verification.
- No live provider calls, credentials, paid inference, paid fallback, or billing changes.
- No broad rewrite. Prefer targeted changes with tests at each chunk boundary.
- Do not mark a chunk complete until its stated acceptance criteria and evidence are recorded.

## OpenRouter Series research note

OpenRouter's public models endpoint documents catalog fields such as model ID/name, architecture, modalities, pricing, and supported parameters; its `arch` field is a broad architecture/family grouping, not a dedicated product-Series field. Therefore Series needs explicit normalization/registry logic based on exact model IDs and catalog names rather than assuming a provider-supplied Series property exists. The live OpenRouter catalog includes Nemotron 3.5 Super VL, which supports investigating **Super** as a real Series value. Additional candidate labels must be checked against exact catalog entries before being promoted to filter options.

References:
- OpenRouter models API: https://openrouter.ai/docs/api/api-reference/models/get-models
- OpenRouter live model catalog: https://openrouter.ai/models
- OpenRouter discovery/catalog: https://openrouter.ai/discover

---

**Approval record:** Brian approved this roadmap on 2026-12-09. The read-only Chunk 0 baseline audit was completed and reviewed. The five implementation clarifications above were approved after that review. Deep AI implementation is authorized to proceed one chunk at a time, beginning with Chunk 1; Chunk 0 must not be repeated. Each implementation chunk must be reported for owner review before moving to the next. Approval of this roadmap does not authorize live provider requests, credential setup, paid inference, or S21/device operations.


**Roadmap amendment (2026-12-23):** Brian approved Chunk 9 to unify interface-specific Cloud model eligibility and provider endpoint routing across AI Chat, Agent Chat, Ask Image, Audio Scribe, and Video Moment. Native Commands are explicitly model-independent; function calling applies only to model-directed Agent tool invocation. The six excluded Gallery experiences listed in Chunk 9 remain out of scope. This approval authorizes roadmap documentation and staged implementation planning only; it does not authorize workflow dispatch, live provider requests, credential setup, paid inference, or device operations.
