# Cloud Model Picker and Chat UX Refinement Roadmap

**Status:** Approved by Brian on 2026-12-09 — Chunks 1–6 have implementation commits, with validation intentionally deferred until the post-Chunk 6 batch is ready.  
**Scope:** Cloud model catalog classification, model-picker filters and state, shared chat UX, and capability-based Cloud model exposure for AI Chat, Agent Chat, Ask Image, Audio Scribe, and Video Moment. The original Picker/Agent Chat work is recorded below; subsequent dated roadmap decisions extend the scope to staged Local/Cloud parity for media interfaces. Discovery-operation mappings alone do not constitute completed UI integration.
**Repository companion:** `docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md` remains the authoritative Android MCP/device test ledger. This document is a focused implementation roadmap; it does not change the existing 12-chunk Android MCP test sequence or claim any implementation/test work has been completed.

## Goals and non-goals

Deliver a clearer, more predictable shared Cloud model picker, a consistent Agent Chat action surface, and capability-based Cloud operation routing while preserving local Gemma behavior, tool authorization, and Android MCP dispatch.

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


## Chunk 9 — Capability-based Cloud model discovery and operation routing

**Purpose:** Expand Cloud model use across AI Chat, Agent Chat, Ask Image, Audio Scribe, and Video Moment while keeping one shared, interface-agnostic Picker and resolving provider operations correctly at execution time. This amendment supersedes the earlier interface-specific Picker design in this section. Approved by Brian on 2026-12-23.

### In-scope interfaces and exclusions

The capability and operation integration covers these five existing interfaces:

- **AI Chat**
- **Agent Chat**
- **Ask Image**
- **Audio Scribe**
- **Video Moment**

The following Gallery experiences remain explicitly out of scope: Instant Media Search, Prompt Lab, Tiny Garden, Mobile Actions, Scrapbook, and XR Language Teacher. Do not add Cloud model pickers or endpoint routing to them as part of this chunk.

### Shared, general-purpose Picker — not interface-specific

The Cloud Model Picker is one shared, general-purpose model catalogue and selector. It is **not** tailored, pre-filtered, or restricted according to the chat interface that opened it.

- The Picker must not receive or require an AI Chat / Agent Chat / Ask Image / Audio Scribe / Video Moment context to determine which models appear.
- Do not build five Picker variants or five interface-specific catalogue projections.
- The same Registry model record can be selected from the shared Picker and can be exposed in multiple chat interfaces when its verified capabilities and implemented operations support those interfaces.
- The Picker's default view remains the complete model catalogue, subject only to the user's ordinary global filters/search/sort and the established provider/account catalogue rules. Do not silently remove models because they are irrelevant to the interface from which the Picker happened to be opened.
- A chat interface may still validate whether a selected model can perform the operation requested in that interface. This is an execution compatibility check, not a reason to make the Picker interface-specific.
- If a user selects a model that cannot perform the requested operation in the current interface, explain the incompatibility before dispatch. Do not silently substitute another model, reinterpret the attachment, or route to a different operation.

### Simple, general Capability filter

Replace the old Model Type and Input / Output filter controls with one simple, general **Capabilities** filter containing exactly these three top-level choices:

- **Analysis** — understand, inspect, interpret, classify, summarize, reason about, or answer questions about supplied content. This includes text conversation and supported image, audio, or video understanding.
- **Editing** — modify, transform, refine, or otherwise edit supplied content. This may apply to text, images, audio, or video when a provider/model operation and Gallery adapter actually support the edit.
- **Generation** — create new content, including text, images, audio/speech, or video, when a provider/model operation and Gallery adapter actually support generation.

These are broad user-facing capability groups, not model types, modalities, or endpoint names. A model may support one, two, or all three groups, and may therefore appear under multiple selected capabilities. Do not expose separate Input, Output, modality, Model Type, or Function Calling filter controls in the primary Picker.

Filter semantics:
- With no Capability selection, do not restrict the catalogue by capability.
- Selecting one capability shows models with positive evidence for at least one Gallery-supported operation in that group.
- Selecting multiple capabilities uses **OR** semantics: show models supporting any selected group.
- Capability selection must not treat unknown or missing evidence as support.
- Provider, Pricing, Availability, Search, and Sort remain independent general Picker controls and retain their existing behavior unless a focused audit identifies a concrete incompatibility. Preserve the existing Series metadata for model Details/diagnostics; do not reintroduce Model Type or Input/Output as primary Picker filters.
- Function-calling support remains model capability metadata and may be shown in Details, but is not a general Picker filter and is not an Agent Chat entry requirement.
- Keep capability labels understandable and stable. The filter is about what a model can do, not which chat interface it belongs to.

The Capability filter is a discovery aid, not an execution guarantee. A capability appears as Gallery-supported only when model/provider evidence and a compatible Gallery adapter establish that an operation can actually be executed. Provider advertising alone is insufficient.

### Broad, many-to-many interface exposure

Model-to-interface membership is many-to-many, not exclusive. A single Registry model may be exposed in more than one of the five interfaces when its verified media-domain capabilities and supported operations justify it. Do not duplicate Registry records to achieve this.

Use broad media-domain capability rather than requiring one fixed input/output shape or one primary Model Type:

- **AI Chat:** general conversational models, including Text and Multimodal models, with a supported text-conversation operation. Models may also support additional modalities.
- **Agent Chat:** the same general conversational model population as AI Chat. Function calling is optional and controls model-directed agent tools only.
- **Ask Image:** models with any Gallery-supported image interaction capability, including image understanding, image editing, or image generation. Do not exclude a model merely because its primary type is Multimodal or Specialized, or because its image operation has a different input/output shape.
- **Audio Scribe:** models with any Gallery-supported audio interaction capability, including audio understanding/transcription, audio editing/transformation, or speech/audio generation.
- **Video Moment:** models with any Gallery-supported video interaction capability, including video understanding/analysis, video editing/transformation, or video generation.

This is broad capability-based exposure, not permission to claim unsupported operations. For each interface, expose the model when it has at least one verified, implemented operation in that media domain. The interface must make the available interaction/operation clear and must not imply that every model in the interface supports every possible action.

### Function calling versus Native Commands

These are separate execution paths and must remain separate in code, UI, eligibility, and tests.

1. **Native Commands are deterministic app-side actions.** The user explicitly selects a command; Gallery resolves and dispatches it through its existing command registry/runtime path. The model does not choose the operation, generate a tool call, or need function-calling support. Native Commands remain available independently of model type, modality, and function-calling metadata wherever the existing command surface is exposed.
2. **Function calling is model-directed tool invocation.** The model emits a structured tool/function call; Gallery validates and dispatches it, then returns the result to the model. It applies to Agent Chat's model-directed Skills/MCP/agent-tool workflows, not the user's direct Native Commands selection.
3. **Agent Chat eligibility must not require function calling.** A general conversational model may open Agent Chat even when function calling is unsupported or unknown. Ordinary conversation and deterministic Native Commands remain available; model-directed tool features are unavailable/disabled according to existing capability gating. Enable model-directed tools only when function-calling support is explicitly established and the provider adapter supports the required format.
4. Never infer function-calling support from Native Commands availability, and never route a Native Command through model-generated function calls.

### Normalized operations and provider adapters

Extend the existing Cloud Registry/model projection with a normalized, provider-qualified operation capability layer. Do not create a second model catalogue or infer executable support from provider catalog claims alone.

Keep these facts distinct:

- **Provider advertises the operation:** provider/catalog/API evidence says the model or provider supports it.
- **Model supports the operation:** reliable model-specific evidence establishes that the selected model can perform it.
- **Gallery adapter implements the operation:** Gallery has compatible request serialization, transport, response parsing, error handling, and streaming support where applicable.
- **Account/access eligibility:** existing availability, credentials, access tier, consent, and pricing acknowledgement rules permit the operation.

Represent at least the following normalized operations, grouped into the general Capability categories above:

- Text conversation, text analysis, and text generation.
- Image understanding/analysis, image editing/transformation, and image generation.
- Audio understanding/transcription, audio editing/transformation, and speech/audio generation.
- Video understanding/analysis, video editing/transformation, and video generation.
- Embeddings as a separately represented specialized operation; do not mislabel embeddings as ordinary user-facing Analysis, Editing, or Generation unless an actual supported workflow consumes them.

Use stable operation identifiers and provider-specific adapter mappings. Provider endpoint URLs, HTTP methods, request schemas, response schemas, streaming support, and required parameters belong in provider adapters/operation definitions, not UI composables or model-name heuristics. Do not assume providers share identical URL paths or wire formats.

A provider-advertised operation is not Gallery-executable until a compatible adapter exists. Conversely, primary Model Type or a single input/output modality classification must not hide a supported operation when reliable model evidence and a Gallery adapter establish compatibility. Preserve evidence provenance and explicit Supported / Unsupported / Unknown states; unknown must never be silently treated as supported.

### Endpoint resolution and execution

- Resolve each requested operation using provider + selected model + normalized operation + adapter support + account/access eligibility. The originating chat interface can constrain which user actions are presented, but it must not select an endpoint by screen name or hard-coded interface mapping.
- Replace hard-coded endpoint selection with an explicit operation resolver. Audit and address the current OpenRouter chat-completions hard-coding in both streaming and non-streaming paths; do not assume Gemini and OpenRouter share endpoint paths or request/response formats.
- Streaming and non-streaming inference must use the same authoritative operation resolution and provider-specific operation contract.
- Each implemented operation owns its provider-specific request/response mapping. Do not send image/audio/video generation, transcription, or editing requests through a generic chat-completions endpoint unless that provider's documented adapter explicitly supports that exact operation and payload.
- Reject unsupported provider/model/operation combinations before network dispatch with an actionable explanation. Do not silently downgrade, reinterpret attachments, switch endpoints, or retry against another operation.
- Keep operation choice explicit in the interaction flow where a model supports multiple operations. Make the active operation understandable to the user; do not infer a different operation solely from an attachment's file extension or a model's broad capability badge.
- Preserve authentication, request IDs, error classification, Retry-After handling, pricing acknowledgement, user consent, attachment validation, and data-protection behavior.
- Preserve distinct Cloud Standard and Cloud Agent paths, existing AI Chat/Agent Chat behavior, local Gemma/LiteRT inference, and Android MCP runtime dispatch.

### Implementation sequence

1. **Audit and contract:** Trace all five interface entry points, the shared Picker navigation and selection path, Registry/model projection, current model selection ownership, provider adapters, and endpoint hard-coding. Produce a capability-to-operation-to-provider-adapter matrix. Confirm the shared Picker has no interface-specific filtering dependency. Do not change code until this audit identifies the actual contracts and gaps.
2. **Registry and operation projection:** Add normalized operations, general Analysis / Editing / Generation group mapping, evidence provenance, and separate model/provider/adapter/account support states. Add exact-model-ID and unknown-evidence tests. Keep one Registry model record capable of projecting into multiple interfaces.
3. **Shared Picker simplification:** Keep one complete, interface-agnostic catalogue. Replace Model Type and Input / Output filter controls with the general Capabilities filter (Analysis, Editing, Generation); remove Function Calling as a Picker filter. Preserve Provider, Pricing, Availability, Search, Sort, existing Series detail metadata, Picker state restoration, and all applicable established filter semantics. Add tests proving Picker contents do not change based on the originating interface and Capability selections use OR semantics.
4. **Interface exposure and operation UX:** Wire broad many-to-many capability exposure into AI Chat, Agent Chat, Ask Image, Audio Scribe, and Video Moment. A model may appear in multiple interfaces. Make each supported operation available and understandable in its relevant interface, while clearly preventing unsupported operations.
5. **Provider operation adapters:** Implement the required provider-specific operations for current supported workflows. Do not mark future/unsupported operations executable until adapters and response handling exist. Keep operation mappings extensible for additional providers and operations.
6. **Integration and regression:** Test supported, unsupported, unknown, provider-mismatch, account-ineligible, and adapter-missing cases; test models appearing in multiple interfaces; verify Native Commands remain model-independent and Agent model-directed tools remain function-call-gated.
7. **Review gate:** Run focused tests, full unit tests, Shizuku debug build, AndroidTest APK assembly, and diff review. Report exact commands, counts, commit SHA, and results. Do not dispatch a workflow, install on the S21, or perform device testing without Brian's separate approval.

### Acceptance criteria

- One shared, general-purpose Picker is used across the relevant app flows; its model catalogue and filter behavior do not depend on which chat interface opened it.
- The complete model catalogue remains available by default; no interface-specific pre-filtering or hidden model exclusion occurs inside the Picker.
- The primary Capability filter contains exactly Analysis, Editing, and Generation as general cross-modal categories, with OR semantics across selected categories.
- Model Type and Input / Output are no longer primary Picker filters; Function Calling is not a Picker filter. Provider, Pricing, Availability, Search, and Sort remain available, and Series metadata remains available in model Details/diagnostics.
- A model can appear in multiple interfaces without duplicating its Registry record.
- AI Chat and Agent Chat support general conversational models; Agent Chat does not exclude models solely for lacking function calling.
- Ask Image, Audio Scribe, and Video Moment expose models based on broad verified capability in their respective media domains, not a single fixed input/output shape or primary Model Type.
- The interface clearly distinguishes operations a selected model can perform; unsupported combinations are blocked before dispatch with an actionable explanation.
- Capability support requires reliable model/provider evidence plus a working Gallery adapter; provider catalog claims alone never imply Gallery execution support.
- Streaming and non-streaming paths use the same authoritative provider-specific operation resolution.
- No silent endpoint fallback, attachment reinterpretation, or model substitution occurs.
- Native Commands remain deterministic, user-selected, and independent of model function-calling support.
- Model-directed Agent Skills/MCP/tool calls remain gated by explicit function-calling support and adapter compatibility.
- The six explicitly excluded experiences receive no Cloud Picker/endpoint changes.
- Existing Registry, Cloud Standard/Agent separation, Picker state, pricing/access safeguards, and all local Gemma behavior remain regression-free.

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


**Roadmap amendment (2026-12-23):** Brian approved Chunk 9 for broad capability-based Cloud model exposure and operation routing across AI Chat, Agent Chat, Ask Image, Audio Scribe, and Video Moment. The Picker is shared and interface-agnostic, with general Analysis / Editing / Generation capability filters; models may appear in multiple interfaces. Native Commands are model-independent; function calling applies only to model-directed Agent tool invocation. The six excluded Gallery experiences listed in Chunk 9 remain out of scope. This approval authorizes staged implementation and repository changes under the normal review gates; it does not authorize workflow dispatch, live provider requests, credential setup, paid inference, or device operations.

---

## Roadmap amendment (2026-12-27) — interface-scoped Cloud model exposure

**This amendment supersedes the December 23 Chunk 9 statements that the Picker must expose the complete catalogue regardless of the originating interface.** The shared Registry and Picker implementation may remain common, but the model list presented to a chat interface must be scoped to that interface's relevant, verified capabilities.

### Policy

- AI Chat and Agent Chat receive models with a verified, Gallery-executable text-conversation capability.
- Ask Image receives models with at least one verified, Gallery-executable image capability.
- Audio Scribe receives models with at least one verified, Gallery-executable audio capability.
- Video Moment receives models with at least one verified, Gallery-executable video capability.
- Interface membership is many-to-many. A model appears in every interface for which it has at least one relevant, verified operation; it is not assigned to one exclusive interface.
- Within an interface, the user chooses the operation: **Analysis, Editing, or Generation**. The operation list and eligible models must reflect exact-model evidence, provider support, a complete Gallery adapter, and the correct operation-specific endpoint/request/response contract.
- Do not restrict Video Moment to Analysis. The same independent Analysis / Editing / Generation policy applies to Image, Audio, and Video.
- Do not require function calling merely to enter Agent Chat. Function calling gates only model-directed Skills/MCP/tool invocation; ordinary chat and Native Commands remain independent.
- Unknown, inferred, unsupported, or adapter-incomplete capability evidence must not be presented as executable. A model may be exposed for one supported operation while other operations remain unavailable.
- Never infer that an analysis endpoint supports generation or editing, or vice versa. In particular, video generation and video understanding are distinct operations with distinct endpoint and serialization contracts.
- Preserve the general Capabilities filter (Analysis, Editing, Generation) as a user-controlled filter. The interface first scopes the candidate models to relevant media capabilities; the user's filter then narrows that relevant set. No unrelated modality models should be shown in a media interface merely because they match a global capability filter.

### Required implementation and acceptance

1. Remove the one-operation-per-interface eligibility assumption. Evaluate all operations relevant to the interface's media domain and expose a model when at least one is verified and executable.
2. Ensure the operation selector can represent all three groups for the current interface, while disabling or omitting operations without a complete provider-specific Gallery adapter.
3. Keep endpoint selection, request serialization, response parsing, streaming/asynchronous lifecycle, and error handling provider- and operation-specific.
4. Add regression tests for models supporting different combinations of Analysis, Editing, and Generation; multi-interface exposure; Agent Chat without function calling; and adapter-missing/unknown cases.
5. Verify the Cloud text composer uses the supported text-conversation adapter and does not display a blanket adapter error for otherwise eligible models.
6. Ensure Video Moment visibly exposes the Cloud Models entry point and routes to the Video-scoped model list.
7. Review all affected UI and source diffs. Run focused tests and the established CI workflow only when separately requested; do not launch workflows or device operations automatically.

**Approval:** Brian clarified and approved this interface-scoped policy on 2026-12-27. This amendment supersedes conflicting Picker-scope language in the 2026-12-23 Chunk 9 amendment.

---

## Policy amendment — Agent Chat requires tested Function Calling (2026-12-27)

This amendment supersedes any earlier roadmap statement that Function Calling is optional for Agent Chat or that Agent Chat shares the unrestricted AI Chat text-model pool.

- **One shared Picker:** Keep the same interface-agnostic Picker UI in all five chat interfaces. Do not add interface-specific Picker implementations or embed interface policy in the Picker.
- **Filter before the Picker:** The active chat interface determines which models are exposed to the shared Picker. Agent Chat exposes only models that have both (1) verified, Gallery-executable ordinary text conversation and (2) exact-model verified Function Calling support backed by the provider's fully implemented and tested Gallery text/tool adapter.
- **AI Chat remains broader:** AI Chat requires verified ordinary text conversation only. Function Calling is not an AI Chat eligibility requirement.
- **Skills/MCP:** Agent Chat's Function Calling requirement ensures the selected model can invoke model-directed Skills and MCP tools. The existing runtime authorization/approval flow remains mandatory.
- **Ordinary conversation remains available:** An eligible Agent Chat model supports normal text conversation as well as tool invocation in the same conversation.
- **Native Commands remain independent:** Native Commands bypass model inference and Function Calling. Their availability is governed by their own runtime availability, permissions, and security checks; do not use Function Calling as a Native Commands eligibility gate.
- **Fail closed:** Missing, inferred, unsupported, stale, or conflicting exact-model Function Calling evidence, or incomplete provider adapter test coverage, excludes the model from Agent Chat without excluding it from AI Chat when its text adapter is otherwise eligible.

**Acceptance criteria**
- A verified text model without Function Calling is eligible for AI Chat and ineligible for Agent Chat.
- A model with verified text and Function Calling evidence plus complete provider tool-adapter tests is eligible for both.
- A model with verified Function Calling metadata but incomplete tool-adapter tests is ineligible for Agent Chat and remains eligible for AI Chat when base text coverage passes.
- The shared Picker UI and Native Commands runtime/security behavior are unchanged.
- Tests cover Gemini and OpenRouter provider-specific Function Calling adapter coverage, exact-model evidence, and the separation between Agent Chat, AI Chat, and Native Commands.

---

## Roadmap amendment (2026-12-27) — shared Video Moment embedding runtime and Cloud LLM orchestration

**Approval:** Brian approved this architecture on 2026-12-27. This amendment defines the Local/Cloud Video Moment parity implementation and clarifies that native model embedding support is not a Video Moment eligibility requirement.

### Architecture

- Preserve the existing Local Video Moment experience and its MediaPipe embedding implementation as the reference behavior.
- Carry the existing embedding API/runtime, indexing and semantic retrieval infrastructure into the shared Video Moment processing architecture so Local and Cloud workflows can use it. Do not create separate, incompatible Local and Cloud vector-index implementations merely because the conversational model changes.
- Treat the embedding service as a Gallery-provided runtime capability, independent of the selected conversational LLM. The service performs supported content/query embedding, indexing and retrieval; Gallery owns project/video metadata, persistence, timestamps, vector-store lifecycle and orchestration.
- Cloud LLMs may use the embedding/search functionality as model-directed tools when the model and provider adapter have verified Function Calling support. Gallery may also invoke the same service host-side for deterministic tasks such as ingestion, indexing and retrieval; those host-managed operations do not require model Function Calling.
- A Cloud LLM may combine retrieved moments with its own verified video-understanding, multimodal reasoning and conversational capabilities. The embedding API supplements the LLM; it does not replace or constrain the LLM's broader capabilities.
- Keep the complete Video Moment project workflow and UI consistent across Local and Cloud: project import/persistence, video processing, indexing, search, timeline/moment results, saved moments and clip editing.
- Keep the processing engine behind a shared contract so the UI does not depend on whether Local MediaPipe, Cloud model inference, or a hybrid orchestration path performs a given operation.

### Eligibility and Picker taxonomy

- Video Moment Cloud model exposure remains based on verified, Gallery-executable video-understanding capability. Models may qualify through a verified native video input path or a verified frame-extraction/multimodal analysis adapter; image support alone is not sufficient evidence unless Gallery has a complete, tested frame-based video workflow for that model/provider.
- Native Embedding support is optional and is not required for Video Moment eligibility. Cloud models with and without native embedding support remain eligible when they meet the Video Moment video-capability requirements.
- Add **Embedding** as an independent capability in the shared, interface-agnostic Picker capability taxonomy. It describes native embedding capability of the selected model, not access to Gallery's shared embedding service.
- Do not mark a model as natively embedding-capable merely because Gallery can provide an external embedding service or tool.
- Keep the Picker itself interface-agnostic. Apply Video Moment eligibility filtering upstream, before passing eligible models to the same shared Picker used by the other interfaces.
- Keep model-native capabilities, provider/API offerings, Gallery adapter/runtime support, and account/access eligibility as distinct evidence. Only verified, executable combinations may be presented as available operations.

### Function Calling distinction

- **Model-directed embedding tool invocation requires Function Calling** (or an equivalent verified structured tool-invocation mechanism implemented by the provider adapter). The model must be able to emit a supported tool call for Gallery to execute and return the result.
- **Host-managed embedding does not require Function Calling.** Gallery can run indexing, query embedding and retrieval itself and supply relevant results to the LLM as context.
- Do not make Function Calling a general Video Moment eligibility requirement solely because an embedding tool exists. It is required only for the model-directed tool-invocation path. The host-managed path remains available to otherwise eligible video-capable models.
- Preserve existing Agent Chat Function Calling eligibility rules; this amendment does not weaken or broaden Agent Chat policy.

### Implementation and acceptance criteria

1. Audit the existing Local Video Moment MediaPipe API, embedder initialization, vector database, indexing lifecycle, metadata filters and retrieval contracts before refactoring.
2. Extract/reuse the existing embedding and retrieval services behind a shared processing contract without regressing Local Gemma behavior.
3. Implement Cloud orchestration that can use the shared embedding service and the selected Cloud model's verified video-analysis/reasoning operations. Support both host-managed retrieval and model-directed tool invocation, with explicit capability/adapter gating.
4. Preserve compatible embedding-space requirements: content indexing and query embeddings must use the same compatible embedding model/version/configuration and vector dimensions. Do not mix incompatible vector spaces; provide explicit reindex/migration behavior if the embedding backend changes.
5. Keep Cloud Video Moment eligibility based on verified video capability, not native Embedding or Function Calling support. Gate only the optional model-directed embedding-tool path on tested Function Calling/tool adapter support.
6. Add Embedding to the shared Picker capability taxonomy as a native model capability, with independent input/output semantics where the underlying model/API supports them. Do not treat external Gallery embedding access as native model support.
7. Verify Local and Cloud parity for project persistence, import, processing lifecycle, search, results, saved moments and clip editing. Test LLM-only, host-managed embedding-assisted, model-directed tool-assisted, and hybrid paths where supported.
8. Preserve privacy/consent boundaries: local processing remains local; any Cloud video/frame transmission must follow existing explicit Cloud selection, attachment and data-handling safeguards. Do not silently upload video content.
9. Do not mark this amendment complete until focused tests, full regression/build validation and source review pass. Workflow dispatch, paid provider requests, credential changes and device testing still require separate approval.



---

## Roadmap amendment (2026-12-27) — feature-driven incremental Gallery adapter development

**Approval:** Brian approved incremental, feature-driven adapter development on 2026-12-27. This policy applies to Video Moment first and then to subsequent Cloud feature integrations.

### Development policy

Build and extend the Gallery adapter **alongside the feature that needs it**, rather than attempting a speculative, comprehensive provider-adapter implementation in advance.

For each feature, use this sequence:

1. **Establish the feature contract.** Audit the working Local implementation and define the required user-visible behavior, inputs, outputs, persistence, lifecycle, cancellation, errors, and privacy boundaries.
2. **Investigate provider/API capabilities.** Examine relevant official provider documentation and exact API routes, model-specific support, request/response formats, asynchronous lifecycle, limits, and account requirements. Provider catalog presence alone is not proof of an executable route.
3. **Identify the concrete adapter gap.** Compare the feature contract with existing provider-neutral contracts, provider integrations, Gallery orchestration, and verified tests. Record what already works, what is reusable, and what is genuinely missing.
4. **Implement only the necessary slice.** Extend shared contracts where reuse is real; implement provider-specific serialization, endpoint selection, response parsing, streaming/job lifecycle, artifact handling, errors and cancellation as required by this feature. Do not add speculative operations merely because an API advertises them.
5. **Test the complete feature path.** Add focused unit/contract tests and integration-level coverage appropriate to the route. A declared test-method name or self-reported adapter status is not proof that the tests executed successfully. Adapter eligibility must be grounded in trustworthy implementation and validation evidence.
6. **Register only verified executable capabilities.** Keep provider offering, exact-model capability, Gallery implementation/validation, and account/consent/cost access as distinct gates. Expose only operations whose complete route is implemented and verified.
7. **Carry forward proven reusable components.** Reuse shared contracts and tested utilities in later features without forcing every feature to adopt irrelevant provider-specific behavior.

### Architectural guardrails

- The Gallery adapter is an integration boundary, not a substitute for a model's native capability and not a mechanism for inventing provider endpoints.
- Prefer provider-neutral contracts with provider-specific adapters. Avoid leaking Gemini/OpenRouter request formats into shared UI or feature orchestration.
- Keep operation-level support independent: support for analysis does not imply editing or generation, and support for one provider does not imply support for another.
- Support multiple providers incrementally. OpenRouter's model breadth is an opportunity to investigate exact routes, not a reason to assume uniform model behavior.
- Host-managed Gallery orchestration may provide workflows that do not require model Function Calling. Model-directed tool invocation requires verified Function Calling or an equivalent supported mechanism.
- Keep the shared Picker interface-agnostic. Feature eligibility is determined upstream from exact, verified, Gallery-executable operations.
- Do not claim an adapter is implemented-and-tested based solely on declared coverage metadata or the presence of test methods. Validation evidence must reflect tests actually executed successfully in the applicable build/CI context.
- No live provider requests, credential changes, paid inference, workflow dispatch, or device operations are authorized by this methodology; those continue to require separate approval.

### Application: Video Moment — discovery before implementation

Apply the sequence above to Video Moment before writing feature implementation code.

1. Map the complete Local Video Moment user workflow and its existing processing, MediaPipe embedding, vector storage, metadata, search, saved moments, and clip-editing behavior.
2. Define a shared Local/Cloud processing contract and identify which Local components can be reused without retaining Gemma-specific ownership or initialization assumptions.
3. Audit the current Cloud video-analysis route separately for Gemini and OpenRouter, including exact-model evidence, payload size/format constraints, frame or native-video transport, response parsing, cancellation, and privacy/consent handling.
4. Determine whether Cloud Video Moment needs Gallery-managed video upload/file references, frame extraction/sampling, audio extraction, asynchronous job tracking, artifact retrieval, or any other host-side processing. Add only what the chosen provider routes require.
5. Reuse the existing embedding/retrieval API for host-managed indexing and search. Keep its embedding space/version/dimensions consistent between content and query vectors. Native Cloud model Embedding remains optional and distinct from Gallery's embedding service.
6. Treat video analysis, editing, and generation as separate operations. Investigate editing/generation routes, but do not implement or expose them until a concrete Video Moment requirement and a complete provider-specific API lifecycle justify the work.
7. Preserve the Local experience while introducing Cloud and hybrid execution paths. Keep the Local/Cloud UI consistent and avoid silent Cloud uploads.
8. Produce a reviewed implementation-gap checklist and staged plan before beginning the next implementation slice.

**Completion gate:** Video Moment is not complete until Local and Cloud workflows meet the approved parity requirements, relevant provider/adapter routes are independently verified, focused tests and full regression/build validation pass, and source review confirms privacy, lifecycle, cancellation, persistence, and error handling. This amendment does not authorize workflow dispatch or live provider/device testing.


---

## Video Moment implementation-gap assessment (2026-12-27)

**Status:** Source/API audit completed; implementation has not started. This assessment applies the feature-driven adapter policy above.

### Existing reusable implementation

- Local Video Moment already owns project import/normalization, persisted project metadata, thumbnails, time-window segmentation, frame extraction, optional audio extraction, multimodal indexing, timestamp metadata, project-scoped semantic retrieval, saved moments and clip editing.
- Local indexing currently samples configurable frame windows (default two frames per two-second window), optionally interleaves audio when the active embedder supports it, and stores one vector record per time window with project ID and start/end timestamps.
- SemanticRetrievalService already provides persistent vector storage, multimodal record insertion, metadata-scoped retrieval, record deletion and index reconciliation.
- Cloud chat transport already serializes video attachments: Gemini uses inlineData; OpenRouter uses Chat Completions video_url data URLs. Existing transport tests verify those serializers with small synthetic attachments.
- Cloud operation metadata already declares Gemini embedContent and OpenRouter /embeddings endpoints. Neither currently has a registered Gallery Embeddings adapter or a complete embedding request/response implementation.

### Concrete gaps

1. **No shared Video Moment engine contract.** VideoMomentFinderViewModel directly owns SemanticRetrievalService; Local task initialization and cleanup are tied to GemmaEmbeddingModelStore. Cloud cannot supply an asynchronous provider-backed embedding engine through the current synchronous OnDeviceEmbedder path.
2. **Embedding storage is Gemma-specific.** The current vector store uses a fixed 768-dimensional default and Local database placement is derived from the selected Gemma model directory. Cloud embedding backends may return different dimensions. The shared index needs an explicit embedding-space identity (provider, model, version/configuration, dimensions and modality/task profile), a database namespace, and safe reindex/migration behavior.
3. **No Cloud Embeddings adapter.** Provider endpoint descriptors exist, but GalleryAdapterRegistry has no Gemini or OpenRouter Embeddings contract and CloudInferenceSources has no dedicated embedding source. The embedding API must be a separate provider-neutral async contract, not forced through chat-completion response types.
4. **OpenRouter needs its own embedding-model discovery.** Its Embeddings API exposes a separate /api/v1/embeddings/models catalogue; the ordinary /api/v1/models catalogue does not include embedding-only models by default. The documented embeddings request supports text and image inputs, including joint text/image embeddings, but the current Gallery code does not call it.
5. **Video input and video embedding are distinct paths.** Existing OpenRouter video chat serialization is a real supported request shape, but exact model/provider compatibility and payload limits must be checked. OpenRouter documents both Responses API input_video and Chat Completions video_url; support is model/provider-specific. Gemini's current GenerateContent transport uses inline video data and has no Gallery-managed upload/file lifecycle.
6. **Large-video handling is incomplete.** The current chat attachment path base64-encodes the entire selected video into a request. It does not yet provide Video Moment-specific size/duration preflight, adaptive segmentation, upload lifecycle, resumable processing or bounded memory handling.
7. **No Cloud Video Moment project workflow/UI parity.** VideoMomentFinderScreen is the Local project-oriented UI and obtains its retrieval service from the Local selected model instance. CloudChatScreen is a generic chat/attachment UI, not the matching project import, processing, timeline, search, saved-moment and clip-editing experience.
8. **LLM orchestration is not integrated with the index.** Host-managed embedding/index/search should be the baseline and must work without Function Calling. The optional model-directed embedding/search tool path needs a separately tested tool adapter and exact-model Function Calling evidence.
9. **Adapter validation is overstated by current metadata.** Existing video transport tests cover serialization/parsing of tiny synthetic payloads, not end-to-end Video Moment indexing/search or large-video behavior. The registry's coverage check verifies that named JUnit methods exist and carry @Test; it does not prove those tests ran successfully. Adapter status must not rely on this as execution evidence.
10. **No core Video Moment unit-test suite was found** in the current src/test tree for the ViewModel's import/index/search/persistence lifecycle or for a provider-neutral processing engine.

### Provider/API findings

- OpenRouter documents video input through /api/v1/responses (input_video) and /api/v1/chat/completions (video_url). It supports base64 data URLs for local/private video, but exact support and URL handling vary by provider and model. Its embedding API documents text and image inputs, joint text/image embeddings, and a separate embedding-model catalogue. See:
  - https://openrouter.ai/docs/guides/overview/multimodal/videos
  - https://openrouter.ai/docs/api_reference/embeddings
- Google's gemini-embedding-2 supports text, image, audio and video embeddings in a shared multimodal space through embedContent. The documented REST route is models/gemini-embedding-2:embedContent; video longer than 120 seconds must be split into overlapping segments. This is a promising Gemini embedding backend, independent of the selected conversational model. See:
  - https://ai.google.dev/gemini-api/docs/embeddings
  - https://ai.google.dev/gemini-api/docs/embeddings#video-embeddings

### Recommended implementation order

**Slice A — Shared engine and index contract**
- Introduce a suspendable, provider-neutral Video Moment embedding/index contract.
- Adapt the existing MediaPipe/Gemma engine behind it without changing Local indexing behavior.
- Move Video Moment index ownership out of GemmaEmbeddingModelStore; support explicit vector dimensions and embedding-space fingerprints.
- Add focused tests for engine identity, dimension validation, namespace isolation, reindex decisions, cancellation and metadata/timestamp preservation.

**Slice B — OpenRouter embedding adapter**
- Discover embedding models through the dedicated OpenRouter embeddings catalogue.
- Implement /api/v1/embeddings request serialization, response validation, dynamic dimensions, batching where supported, retry/error normalization and cancellation.
- Start with documented text + image embedding inputs. Reuse Local frame extraction and timestamp windows; do not assume the OpenRouter embedding endpoint accepts raw video or audio until its exact model contract documents that support.
- Test with mocked HTTP responses only; no live or paid provider request without separate approval.

**Slice C — Gemini embedding adapter**
- Implement gemini-embedding-2:embedContent behind the same async contract.
- Support text/image inputs first; evaluate direct video/audio segment embedding as an optional provider-specific optimization with explicit segment timestamps and overlapping windows.
- Validate empty/malformed vectors, dynamic dimensions, duration limits and per-model input formats.

**Slice D — Cloud indexing and retrieval**
- Reuse Local project storage, frame/audio extraction, timestamps and metadata semantics.
- Add Cloud processing states, bounded uploads/payloads, provider/model limits, cancellation, safe retry/resume and explicit Cloud data/cost acknowledgement.
- Keep host-managed indexing and search functional without Function Calling. Add model-directed tools only after their independent adapter tests pass.

**Slice E — Shared Local/Cloud Video Moment UI**
- Refactor the existing Local screen to consume the shared engine contract rather than a Gemma-specific model instance.
- Reuse that same project-oriented UI for Cloud selection, preserving project import, progress, search, timeline/moment results, saved moments and clip editing.
- Keep the conversational LLM selection independent from the embedding backend and keep model capability eligibility upstream of the shared Picker.

**Slice F — Native video analysis and other video operations**
- Validate and improve provider-specific native video analysis routes and large-video handling.
- Implement editing or generation adapters only when a concrete Video Moment workflow requires them and the complete provider lifecycle can be supported. Keep these operations separately gated; never infer one from another.

**Validation gate:** Add real tests for the shared engine, index lifecycle, provider serialization/parsing, video size/duration limits, cancellation, retries, reindexing, UI state and Local/Cloud parity. Replace method-name-only adapter confidence with evidence from successfully executed tests. Do not run workflows, live provider requests, paid inference or device tests without separate approval.


---

## Project boundary clarification (2026-12-27)

The Gallery Adapter and Video Moment are separate engineering projects with separate roadmaps and completion criteria.

- **Gallery Adapter project:** provider-neutral contracts, provider transports, routing, capability/evidence validation, credentials/access preflight, reusable upload/embedding/job/artifact APIs, and adapter contract/validation infrastructure. Its independent architecture and incremental roadmap are maintained in [GALLERY_ADAPTER_ARCHITECTURE_AND_ROADMAP.md](GALLERY_ADAPTER_ARCHITECTURE_AND_ROADMAP.md).
- **Video Moment project:** the video-specific import, processing, embedding/indexing, retrieval, timeline, saved-moment, clip-editing, and Local/Cloud UI workflow. It consumes Gallery Adapter capabilities but does not own provider-specific adapter code.

Video Moment may identify a missing adapter capability. That requirement is then implemented and validated as a Gallery Adapter increment, after which Video Moment consumes the new contract. A Video Moment milestone does not by itself mark the overall Gallery Adapter complete, and adapter-wide work should not be bundled into the Video Moment feature implementation.


---

## Video Moment Slice A implementation checkpoint (2026-12-28)

The first Slice A integration increment is committed on `fix/full-unit-suite-baseline`.

- The existing suspendable `EmbeddingProvider` / `VideoMomentIndex` contracts and `ProviderEmbeddingIndex` are now used by the Local Video Moment task, not just available as unused Cloud groundwork.
- Local Gemma remains the selected on-device runtime and keeps its existing initialization/accelerator settings. It is wrapped by `LocalEmbeddingProvider`; the Video Moment task attaches a provider-backed index to the model instance.
- Local and Cloud indexes use the same provider-backed storage path. The Local index database is derived from provider, exact model/version, dimensions, task, normalization, preprocessing version, configuration fingerprint and modality profile. It is no longer stored inside the Gemma model directory.
- Existing projects are reconciled against the newly selected embedding-space database. Missing old vectors mark projects unprocessed for safe reindexing; the previous Gemma-directory database is not deleted or migrated.
- Index and embedder cleanup are separated: the feature closes its provider index, while the Gemma model store retains ownership of the shared on-device embedder. The ViewModel cancels processing/search jobs that use the previous index before replacing or closing it, and closes any `VideoMomentIndex` through the provider-neutral interface on replacement and teardown. Closing is idempotent across ViewModel/task lifecycle boundaries.
- Added identity-isolation assertions for configuration and modality profile. Existing Local provider and provider-index tests remain the focused contract coverage.

**Implementation status (2026-12-28):** Slice A source implementation is complete and ready for focused CI validation. The final review also fixed two ViewModel races: an older search job can no longer clear the active search indicator after a newer search starts, and reconciliation from a replaced embedding index can no longer update project flags for the newly selected index. These guards are applied before and during the DataStore update.

**Validation status:** implementation completion is not test acceptance. The branch has not been built or tested after these changes. The next validation pass must cover Kotlin/Android compilation, Local project reindexing and persistence, cancellation during indexing/search, timestamp and metadata preservation, index replacement/cleanup, and the existing full unit suite. Do not treat the previous workflow #1064 result as validation of these new commits. The user will dispatch the next workflow; no workflow, device test, or live provider request was run for this implementation. 

### Video Moment Slice B implementation checkpoint (2026-12-28)

The branch already contained a substantial OpenRouter embedding implementation, so Slice B is being completed by hardening and validating that work rather than duplicating it.

- Dedicated `GET /api/v1/embeddings/models` discovery and pagination are implemented separately from the chat model catalog.
- A separate persistent embedding-catalog cache and refresh lifecycle are implemented. The Cloud Picker has an embedding-provider mode that displays the dedicated catalog, keeps conversational-model selection separate, and fails closed on stale catalog evidence.
- Exact-model projection preserves provider-advertised modalities and exposes documented text plus remote-image-URL inputs as Gallery-executable. Image transport is explicit: `EmbedPart.Image` represents local bytes, while `EmbedPart.RemoteImageUrl` represents an already-hosted HTTPS URL. Gallery never uploads or hosts local media implicitly to manufacture a URL.
- The OpenRouter adapter serializes text batches and documented `image_url` content parts, enforces exact model and response identity/order, finite vector values, consistent dimensions, a 32-item batch ceiling, a 16 MiB serialized request ceiling, and bounded response reading. Local image bytes, audio, and raw video remain unsupported by this adapter.
- Embedding capabilities now distinguish local image-byte support from remote image-URL support. The Video Moment index factory requires local image bytes, so OpenRouter image-URL support does not falsely make it eligible for sampled-frame indexing. Gemini and Local adapters explicitly reject remote URL parts they do not implement.
- OpenRouter dimensions are resolved by the first real embedding response. `ProviderEmbeddingIndex` now defers persistent database namespace/store initialization until that response supplies a positive dimension. It derives the database identity from the complete resolved embedding-space identity; it does not issue a paid probe request. An unresolved empty index reports no loaded IDs and defers prefix deletion until the first real embedding establishes its namespace.
- Added mocked tests for remote-image URL serialization, URL safety/redaction, picker capability projection and its remote-only caveat, exact endpoint factory gating, and the distinction between remote URLs and local bytes, plus a provider-index test for first-real-embedding dimension resolution. These new OpenRouter cases are registered in the required Gallery Adapter evidence set.
- Reviewed the sealed `EmbedPart` dispatch paths in the Local MediaPipe adapter, Gemini adapter, OpenRouter adapter, and shared provider index. Unsupported remote-URL paths fail explicitly rather than falling through or being treated as local bytes.
- Bounded retry remains limited to transient network failures (including interrupted response reads) and retryable HTTP 429/5xx responses. Exhausted quota, permission/authentication, invalid-request failures, and cancellation are not replayed.

**Remaining Slice B review:** complete the final source-level consistency review and await workflow validation. OpenRouter remains ineligible for Video Moment sampled-frame indexing because Gallery produces local bytes and no explicit, user-approved remote hosting handoff exists.

**Validation status:** these Slice B source changes have not been built or run through the test suite. No live OpenRouter request or paid inference was made. The user will dispatch the next workflow; do not treat the previous workflow #1064 result as validation of these changes.


---

## Roadmap decision (2026-12-28) — staged Local/Cloud Video Moment architecture

**User-approved target:** Deliver one Gallery-managed Video Moment experience whose processing, indexing, retrieval, project persistence, timeline, saved moments and clip-editing capabilities can use Local or Cloud execution where the selected backend has verified support. Local Gemma remains fully functional and is not replaced. Conversational LLM selection remains independent from the embedding backend.

### Confirmation against the existing roadmap

The approved six-step goal is already represented by Slices A–F above:

1. Finish the shared embedding/index contract — Slice A.
2. Finish OpenRouter's embedding adapter — Slice B.
3. Implement and investigate Gemini's broader multimodal embedding support — Slice C.
4. Connect Cloud indexing, retrieval and media processing — Slice D.
5. Bring Local and Cloud onto the same Video Moment interface — Slice E.
6. Investigate native video analysis as an additional Cloud capability — Slice F.

This decision confirms that these slices are the implementation plan for the target architecture; it does not create a parallel architecture or duplicate implementation track.

### When to implement the architecture

**Implement it progressively, beginning with Slice A, and complete the shared Local/Cloud architecture through Slices D and E. Do not defer architecture work until after provider adapters are complete, and do not attempt a big-bang rewrite.**

- **A establishes the foundation:** the provider-neutral asynchronous embedding/index contract, Local Gemma adaptation, embedding-space identity, namespace isolation and safe reindex behavior. Slice A source work is present but remains subject to focused and full workflow validation.
- **B and C make the foundation genuinely multi-provider:** complete and validate each provider adapter against the same contract. Keep provider-specific capabilities and limits behind their adapters. OpenRouter's remote-image-URL support must not be mistaken for local frame-byte support; Gemini's native multimodal embedding capabilities must be verified independently.
- **D is the correct integration point for Cloud media processing:** once the shared contract and required provider adapters are implemented and validated, connect Cloud project indexing and retrieval to Gallery-owned frame/audio processing, bounded media transport, lifecycle, persistence and consent controls. Host-managed indexing/search is the baseline and must not depend on Function Calling.
- **E completes the user-facing architecture:** refactor the existing Local project UI to consume the shared engine contract and reuse that project-oriented interface for Cloud. Preserve Local behavior and keep conversational-model and embedding-backend selection independent.
- **F adds provider-native video analysis as an additional operation:** investigate it after the shared processing/indexing path is stable. Native video understanding is separate from vector embedding, and neither implies editing or generation support.

### Required architecture behavior

- Gallery owns the common project/media lifecycle, processing orchestration, timestamped moment records, persistence, retrieval, timeline, saved moments and clip-editing workflow.
- Local Gemma and Cloud providers supply only verified processing/embedding/analysis capabilities through provider-neutral contracts and provider-specific adapters.
- Support Local, Cloud and hybrid execution only where the required capability combination is verified. Do not promise feature parity for a provider that lacks a required operation.
- Keep embedding spaces isolated by full identity (provider, model/version, dimensions, task, normalization, preprocessing/configuration and modality profile); switching spaces requires explicit reconciliation/reindexing, never vector mixing.
- Cloud media transmission requires explicit user consent and clear provider, privacy, size/duration and cost boundaries. Local processing remains on-device.
- Host-managed Gallery indexing and retrieval must work without Function Calling. Model-directed tools are optional and independently gated by exact-model capability and tested tool-adapter support.
- Treat native video understanding, video embedding, editing and generation as separate capabilities.

### Sequencing and acceptance gate

The architecture work is underway in A and B, and C is now in source implementation. Continue through C after B's source review; per the user's updated sequencing decision, defer focused and full workflow validation for A–C until all six Video Moment slices are implemented. Begin D after the shared contract and the provider adapters needed for the selected Cloud indexing paths are source-complete; complete the deferred validation batch before claiming those slices validated. Begin E once D exposes a stable project-processing/retrieval contract; E must preserve Local behavior and establish the common UI. F can be investigated alongside later integration design, but implementation/exposure must not precede concrete provider/API evidence and a stable lifecycle.

**Completion is evidence-based:** source implementation, focused tests, full regression/build workflow, and appropriate integration/device/provider validation are separate gates. No workflow dispatch, live provider request, paid inference or device operation is authorized by this roadmap entry; those require separate user approval.

### Slice B follow-up review (2026-12-28)

- Final source review reconfirmed that OpenRouter's adapter accepts text and documented remote image URLs only; local image bytes, audio and raw video are rejected before transport. Local MediaPipe, Gemini and the shared index retain explicit EmbedPart dispatch/rejection behavior.
- Tightened remote-image URL screening to normalize trailing dots in hostnames, preventing simple bypasses such as localhost. and media.local. Added these cases to the existing URL-safety test; the test remains registered under the existing required adapter evidence method.

- Extended the obvious-IP-host screening to reject numeric and hexadecimal URL host aliases (including single-integer and dotted numeric forms), and added regression cases. This remains syntactic screening only; DNS resolution/rebinding and arbitrary redirect behavior are not validated by the client-side constructor.
- **Security boundary:** this is syntactic screening of obvious localhost/local-suffix/IP-literal hosts, not DNS resolution or a complete SSRF guarantee. An arbitrary public hostname can resolve or later be rebound to a private address; Gallery does not claim to validate the destination IP. OpenRouter performs the remote fetch, so the remote-image feature must remain limited to user-supplied/approved HTTPS URLs and must not be described as safe for arbitrary untrusted URL ingestion.
- No Kotlin build, unit test, workflow, device test or live provider request was run. Slice B remains source-reviewed and pending user-dispatched workflow validation.


### Video Moment Slice C implementation checkpoint (2026-12-28)

- The branch already contained a Gemini Embedding 2 adapter, so Slice C is being completed by reviewing and hardening that implementation rather than adding a duplicate provider path.
- The adapter is bound to the exact Gemini Developer API model ID `gemini-embedding-2` and requires provider-reported `embedContent` method evidence. It uses the documented synchronous `batchEmbedContents` route to return one embedding per Gallery item while preserving request order.
- The selected output dimensionality is 768 (a documented recommended dimension). The full embedding-space identity records provider, exact model, dimension, retrieval task, normalization, preprocessing/configuration fingerprint, and the combined text/image/audio/video modality profile. Gemini Embedding 2 normalizes reduced-dimensional outputs; other embedding spaces remain isolated.
- Implemented mixed text + local image bytes (PNG/JPEG), PCM16 audio converted to WAV, and inline MP4/MOV video. Provider limits are enforced before dispatch: 6 images, 180 seconds audio, 120 seconds video, 32 Gallery items per batch, and a 20 MB serialized inline request ceiling. Remote image URLs are explicitly rejected; Gallery sends its local media bytes directly to Gemini rather than creating public URLs. A video embedding represents its sampled video frames; Gemini Embedding 2 does not process the video's audio track for embeddings, so Video Moment must extract and embed audio separately when that capability is selected.
- Added defensive preflight validation for empty media, invalid audio sample rates, invalid video durations, and unsupported video MIME types. Vector responses are checked for exact batch cardinality, exact configured dimension, numeric finite values, and preserved item order.
- Hardened the transport with a single bounded retry for transient network failures and HTTP 5xx responses. HTTP 429 is not automatically replayed, avoiding blind retries of quota/rate-limit failures; cancellation propagates without retry. Retry-After is honored only when it is a parseable delta-seconds value within the bounded 60-second ceiling; unparseable or longer delays are not retried.
- Added mocked retry and cancellation tests and registered them in the Gallery Adapter evidence catalogue. Existing Gemini tests cover mixed-modality serialization, provider limits, malformed vectors, HTTP rate-limit metadata, and exact-model/method gates.
- **Scope boundary:** this adapter does not currently expose PDF embedding, although Gemini Embedding 2 documents PDF input. PDF is not required by the Video Moment media workflow and remains unadvertised. The current implementation uses inline media transport; larger inputs that exceed Gallery's 20 MB serialized request ceiling require a separately designed Files API handoff and are not silently uploaded.
- **Implementation status:** Slice C's Gemini adapter, defensive media preflight, bounded transient retry, cancellation behavior, focused mocked tests, and required-evidence registration are source-complete. This is a source-review checkpoint, not proof of runtime correctness.
- **Validation status:** Slice C has not been built or tested. No workflow, live Gemini request, paid inference, or device test was run. In accordance with the user's instruction, validation is deferred until all six Video Moment slices are implemented.


### Video Moment Slice D implementation checkpoint (2026-12-28)

- Added a Hilt-injected `CloudVideoMomentIndexSessionFactory` that resolves an exact Cloud embedding catalog choice, requires explicit media-transmission consent, requires a separate first-use acknowledgement for paid or unknown pricing, verifies credentials, and performs the provider's operation-specific account-eligibility check before creating an index. No embedding/media request is made during session creation.
- The factory creates a provider-neutral `VideoMomentIndex` session with the exact `provider:model` identity. The ViewModel now accepts that identity alongside the index and exposes active Cloud backend, Cloud processing and Cloud search state for the shared UI. The existing Video Moment processing/search pipeline consumes the same index contract; local frame sampling, audio extraction, timestamps, project metadata and saved-moment workflow remain Gallery-owned.
- Local media is not uploaded as a whole video. Gallery extracts frame JPEGs and optional audio slices locally and sends only the per-window parts when the index is used. There is no implicit public hosting or upload handoff.
- Provider eligibility is enforced against Gallery-executable capabilities, not catalog marketing claims. Gemini Embedding 2 accepts local frame bytes and can be used by the shared index. OpenRouter's current remote-image-URL capability does not qualify as local frame-byte support, so its adapter is deliberately rejected for Video Moment sampled-frame indexing.
- The provider-backed index remains isolated by complete embedding-space identity. Switching Local/Cloud providers therefore opens a separate persistent vector namespace; project reconciliation marks a project unprocessed when the currently selected namespace has no records rather than mixing vectors from different providers.
- Existing adapter-level bounds remain in force at dispatch: Gemini's 20 MB serialized inline request ceiling, six images per item, 180-second audio and 120-second video limits; OpenRouter's 16 MiB request ceiling and 32-item batch bound. The Video Moment pipeline additionally checks the selected index's image limit before beginning a project pass.
- Hardened cancellation recovery in the project processor: if a pass is cancelled after earlier windows were indexed, Gallery deletes that project's partial records in a non-cancellable cleanup section only while the same index remains active. It does not mark the project processed. A later user retry starts from a clean project prefix; there is no automatic full-video replay or background resume that could silently repeat provider charges.
- Added a provider-index creator seam and Hilt binding, plus mocked session-factory tests for consent/cost gating, Gemini session creation, and OpenRouter remote-URL versus local-frame eligibility.
- **Implementation boundary:** this is the Cloud indexing/retrieval backend and authorization integration. The user-facing shared Local/Cloud selection and progress presentation remains Slice E; native video analysis remains Slice F.
- **Validation status:** Slice D source changes have not been built or tested. No workflow, live Gemini/OpenRouter embedding request, paid inference, or device test was run. As requested, the full validation batch remains deferred until all six Video Moment slices are implemented.


### Video Moment Slice E implementation checkpoint (2026-12-28)

- Integrated the existing shared Cloud Model Picker directly into Video Moment in a dedicated `VIDEO_MOMENT_EMBEDDING_PROVIDER` mode. It is a separate embedding-model choice and does not replace the selected conversational model or put Cloud models into ModelManager's local-model path.
- The Video Moment picker exposes only the exact, fresh, validated Gemini Embedding 2 adapter because this workflow needs local frame-byte input. OpenRouter's current remote-HTTPS-image path is explicitly explained as ineligible; the picker does not ask users to configure an OpenRouter key solely for this unsupported path.
- Added a separate, explicit media-transmission consent step after model selection and before the operation-specific account-eligibility request. The existing picker cost acknowledgement is carried into the Cloud session preflight. No embedding request is sent until Video Moment actually indexes or searches.
- Added a Hilt-managed Cloud session owner with pending/active session states. It keeps the previous Cloud index alive until the shared Video Moment ViewModel has switched and cancellation cleanup has finished, then closes the old session.
- Added an awaited backend-switch operation. Processing/search jobs against the old embedding space are cancelled and joined before the active index changes, allowing cancellation cleanup to remove partial records from the old space before that session is closed. Local Gemma's index remains owned by the existing local model lifecycle and is not closed merely because Cloud is selected.
- Added a Local Gemma return action, active backend/model identity in the project screen, Cloud-specific indexing progress text, and Cloud search activity text. Backend switching remains available from the processing and failure panels as well as the search view. Both Local and Cloud continue through the same project/window extraction, timestamp, metadata, retrieval, saved-moment and clip-editing paths.
- Added a focused eligibility test proving that stale, unvalidated, non-Gemini, and non-Embedding-2 choices cannot be selected for Video Moment.
- **Validation status:** Slice E source implementation has not been built or tested. No workflow, live provider request, paid inference, or device test was run. The agreed validation batch remains deferred until Slice F is implemented.

### Video Moment Slice F implementation checkpoint (2026-12-28)

- Completed the provider-native video-analysis route review. Gemini Developer API uses its own GenerateContent Part format: small video attachments use inlineData; larger videos use the Gemini Files API fileData.fileUri reference after the upload has reached ACTIVE. This is a separate operation from Gemini Embedding 2 and from any conversational-model embedding selection.
- Hardened large-file inference preflight. Gallery's 24 MiB request-body ceiling now applies only to bytes actually inlined in the inference request. A provider-hosted file reference is an opaque URI handle and is validated against its provider's own MIME, state, expiry and per-file size constraints instead of being incorrectly counted as request-body bytes. Gemini's existing resumable Files API transport remains bounded to a 2 GiB per-file limit and provider-reported expiry; its upload lifecycle waits for ACTIVE and cleans up Gallery-managed temporary files.
- Added focused mocked coverage for both Gemini inline video and a 512 MiB provider-hosted video reference. The large-file case asserts that inference serializes fileData.fileUri and does not inline the video bytes.
- Corrected OpenRouter native video eligibility. Current OpenRouter documentation specifies video input through the Responses API using input_video; Gallery's existing OpenRouter inference adapter is Chat Completions, not Responses. The previous video_url Chat Completions serializer was therefore not treated as verified support: the serializer and adapter registration were removed, the provider capability route is no longer projected as executable, and local video attachments are rejected before any OpenRouter inference request. OpenRouter can be reconsidered when a dedicated Responses API adapter implements its distinct request, response/event and lifecycle contract.
- Updated capability-discovery regression coverage: Gemini models with exact generateContent and verified video-input evidence can qualify for Video Moment through native video analysis even without native embeddings or Function Calling; an OpenRouter model with only Chat Completions video catalog metadata cannot.
- Video editing and video generation remain separate operations. No editing/generation adapter was inferred from video analysis, and no speculative operation was added without a concrete Gallery workflow and complete provider lifecycle.
- **Validation status:** Slice F source changes and mocked regression cases are in place but have not been built or run. No GitHub Actions workflow, live provider request, paid inference or device test was performed. All six Video Moment slices are now source-implemented; the deferred full validation batch is ready for the user's separately initiated workflow.


---

## Roadmap decision (2026-12-28) — staged Local/Cloud Ask Image parity

**User direction:** Apply the same architectural principles established for Video Moment to Ask Image and, afterward, Audio Scribe. Ask Image must provide the same user-facing UI and capabilities regardless of whether execution uses Local Gemma or a supported Cloud model. The Cloud Model Picker is the authoritative location for model eligibility and capability filtering; Ask Image must not create a competing model registry or infer capabilities from broad model labels.

**Current repository baseline (source audit; not a completion claim):**

- Local Ask Image is implemented through `LlmAskImageTask` in `ui/llmchat/LlmChatTaskModule.kt`, `LlmAskImageViewModel` in `ui/llmchat/LlmChatViewModel.kt`, and `LlmAskImageScreen` in `ui/llmchat/LlmChatScreen.kt`.
- The Local task already enables image input and uses the shared chat/session infrastructure and editable system prompt.
- Cloud routing already maps `BuiltInTaskId.LLM_ASK_IMAGE` to `CloudGalleryInterface.ASK_IMAGE`. The current interface operation set includes image understanding, image editing, and image generation.
- Existing Gemini and OpenRouter image-understanding transport/adapter paths can be reused where their exact-model evidence, provider limits, and Gallery adapter coverage qualify. Their existence does not prove complete Ask Image parity.
- Cloud UI currently enters through the generalized `CloudChatScreen`; the Local Ask Image screen remains the visual/behavioral reference. The work must reconcile these paths into one consistent Ask Image experience rather than creating a parallel Cloud-only screen.

### Slice A — Shared Ask Image contract and lifecycle

- Define a provider-neutral Ask Image conversation/operation contract shared by Local and Cloud execution.
- Normalize image attachment representation, MIME validation, bounded decoding/preprocessing, message history, system-prompt behavior, cancellation, errors, and session lifecycle.
- Preserve the existing Local Gemma runtime and its on-device behavior; adapt it to the shared contract rather than replacing it.
- Keep backend/provider/model identity explicit. Do not mix Local and Cloud session state or silently transfer conversation/media data during backend switching.
- Establish safe backend/model switching semantics, including cancellation and cleanup before retiring an active session.

**Acceptance:** Local Gemma continues to use the shared Ask Image contract with no loss of existing image-question behavior, conversation state guarantees, or local privacy boundaries. Contract tests cover attachment validation, lifecycle, cancellation, and backend isolation.

### Slice B — Authoritative Picker image-capability eligibility

- The Cloud Model Picker is the sole authority for Cloud model eligibility and capability presentation.
- Include every exact model record with at least one verified, Gallery-executable image-related operation. Do not restrict eligibility to models whose coarse Model Type is “Image”; general multimodal/chat models with verified image input are eligible too.
- Independently discover image understanding, image editing, image generation, image output, and any other concrete image operation Gallery actually supports. One operation must never imply another.
- Keep embedding capability separately identified. An image-embedding model is not automatically an Ask Image conversational model; it is eligible only if a concrete Gallery Ask Image workflow can use that capability.
- Require exact-model evidence, supported API route/format, implemented adapter, and required focused test coverage. Catalog modality metadata alone is not sufficient proof.
- Present each model's actual supported operations and reasons for exclusion. Do not require Function Calling for ordinary image understanding or Gallery-hosted operations.

**Acceptance:** Picker tests cover image-input-only, image-output-only, editing, generation, multimodal conversational, embedding-only, stale/unverified, and unsupported-adapter cases. Eligibility is operation-specific and does not fabricate parity.

### Slice C — Cloud image execution and provider adapters

- Reuse and harden existing Gemini and OpenRouter image-understanding adapters instead of duplicating transport infrastructure.
- Add or complete provider adapters for editing/generation only where documented API evidence and a full Gallery request/response/lifecycle implementation exist.
- Support local image bytes only through explicit, user-approved Cloud media transmission. Do not require public hosting or silently convert local images to public URLs.
- Enforce provider/model-specific MIME, image count, dimensions, payload, request-size, response-size, and rate/quota limits before dispatch.
- Preserve streaming where supported, bounded retry rules, cancellation propagation, request uncertainty handling, response validation, and usage/cost reporting.
- Keep provider-specific request/response serialization behind adapters; shared Ask Image UI and lifecycle must not branch on provider names.

**Acceptance:** Mocked tests prove serialization, limits, malformed response rejection, no-dispatch preflight failures, retry/cancellation behavior, and exact-model capability gating. No live provider request or paid inference is implied by source implementation.

**Slice C implementation checkpoint (2026-12-29):**
- Reused the existing Gemini GenerateContent and OpenRouter Chat Completions image-understanding routes. Gemini serializes local image bytes as authenticated `inlineData`; OpenRouter serializes them as Chat Completions `image_url` data URLs. No public image hosting or third-party upload service is introduced.
- Enforced a shared Ask Image MIME allowlist (JPEG, PNG, WebP, GIF) for inline and Gemini remote-file image inputs. SVG, BMP, TIFF, and other unapproved formats fail before provider dispatch.
- Enforced 1–10 image inputs across inline and provider-hosted references, a 12 MiB per-attachment cap, and the existing 24 MiB aggregate inline-request cap. The runtime's attachment handoff retains its stricter 12 MiB per-message bound.
- The Android runtime now decodes image bounds without allocating a full bitmap, verifies declared MIME against detected content, rejects unreadable/malformed images, and enforces Gallery's 40-million-pixel ceiling. Validated dimensions are carried in the provider-neutral attachment contract.
- Existing provider response parsing remains bounded to 8 MiB of text; existing retry logic does not replay a stream after any event is emitted, and cancellation propagates without retry. Existing credential, explicit media-transmission consent, separate paid/unknown-cost acknowledgement, and runtime account-eligibility gates remain in the shared preflight.
- Added and registered mocked coverage for exact image-count boundaries, over-limit payload rejection, inline and remote MIME rejection, and image-dimension metadata validation. Existing provider round-trip, response validation, rate/quota, retry, and cancellation coverage remains required.
- No image editing or generation adapter was enabled: these remain unavailable unless a concrete provider route and complete Gallery lifecycle are implemented and evidenced. Provider-specific numeric image dimension limits are not inferred where the provider/model evidence does not publish them; Gallery's conservative pixel guard applies.
- **Validation remains deferred:** these tests have not been run, and no build, live provider request, paid inference, or device test was performed. The Ask Image workflow remains gated until all six slices are implemented.

### Slice D — Shared conversation and backend lifecycle integration

- Route Local Gemma and Cloud execution through the shared Ask Image contract and common conversation lifecycle.
- Preserve message ordering/history, system prompts, attachment-to-message association, session reset, failure recovery, and cancellation.
- Ensure switching backend/model cannot corrupt, duplicate, or silently replay an image request. Any required re-send or Cloud transmission must be explicit.
- Keep Local and Cloud credentials, provider sessions, attachment ownership, and errors isolated.
- Keep Gallery-managed operations independent of Function Calling; optional model-directed tools remain separately capability-gated.

**Acceptance:** Focused tests cover Local/Cloud switching, history/session behavior, cancellation during image preparation/dispatch, uncertain submissions, and recovery without accidental duplicate provider calls.

**Slice D implementation checkpoint (2026-12-29):**
- Added a shared per-turn lifecycle to the Ask Image contract with explicit PREPARING, SUBMITTED, COMPLETED, FAILED, CANCELLED, and UNCERTAIN states. Both Local and Cloud Ask Image execution now use it alongside their existing runtime/terminal guards.
- A cancellation or stream/error after the submission boundary is classified as UNCERTAIN. A terminal response that is empty or unusable is classified as FAILED rather than being confused with a lost response. Duplicate terminal events are ignored.
- Local Ask Image now carries ordered prior user/assistant text and image messages into its provider-neutral request history. On Local session restore or interrupted-turn runtime rebuild, prior image messages are rehydrated as LiteRT-LM multimodal history using app-private persisted image files when available and validated encoded bitmap inputs as a fallback; unrelated chat interfaces retain their existing text/file history behavior.
- Cloud transcript persistence remains deliberately text/tool-only. Image payloads stay scoped to the active turn and are not copied into saved conversation history; restoring a Cloud session drops legacy persisted attachment bytes. A user must explicitly attach an image again before a new Cloud request can transmit it. Existing Cloud conversation-history media-policy tests cover this boundary.
- Uncertain Cloud and Local outcomes now tell the user that Gallery will not automatically resend the image request. Empty terminal responses are not presented as automatically retryable. Existing Cloud media-transmission consent and separate paid/unknown-cost acknowledgement remain in the provider preflight path.
- Added contract tests for ordered image-to-message history association, turn submission, exactly-once terminal transitions, cancellation before/after submission, invalid terminal responses, and provider-reported/lost-result uncertainty. Added Android instrumentation coverage for Local bitmap-byte fallback and reuse of persisted app-private image files during history rehydration. Existing session-identity/lifecycle and Cloud media-persistence tests remain part of the focused suite.
- **Coverage boundary:** the new turn-state and conversation-contract tests are registered but have not been run. There is not yet a dedicated end-to-end ViewModel test that drives a real Local/Cloud backend switch through the UI; this remains a review item before final Ask Image validation.
- **Validation remains deferred:** no build, unit/instrumentation test, workflow, live provider request, paid inference, or device test was run.

### Slice E — Identical Local/Cloud Ask Image UI

- Use the existing Local Ask Image screen and shared chat components as the authoritative visual and behavioral design.
- Local and Cloud must expose the same layout, empty state, image preview/thumbnail behavior, camera/gallery attachment affordances, composer, message rendering, system-prompt controls, and conversation controls.
- Integrate Cloud model/backend selection and provider status into the shared interface without creating a second Cloud-only Ask Image screen or changing the interaction model.
- Add Cloud-specific media-transmission consent and separate paid/unknown-cost acknowledgement at the necessary boundary. These controls must not create a different conversation UI or be bypassed by switching paths.
- Show clear, operation-specific unsupported/error states without presenting unsupported actions as available.

**Acceptance:** UI/state tests demonstrate the same user-facing affordances and behavior for Local and Cloud, with only necessary backend status/consent information varying. Existing Local Ask Image behavior remains intact.

**Slice E implementation checkpoint (2026-12-29):**
- Added a shared Ask Image operation selector used by both Local and Cloud composers. It presents only operations actually supported by the active backend/model. Local currently advertises image understanding only; Cloud choices remain driven by exact-model Gallery adapter evidence and adjust to the selected image attachments.
- Fixed the Cloud empty-conversation state to use the same Ask Image title, instructions, typography, heading semantics, and scroll behavior as the Local Ask Image screen.
- Extracted the Ask Image image thumbnail/remove affordance into a shared composable and applied it to both Local and Cloud Ask Image attachment previews. The change is task-scoped; other Local and Cloud interfaces retain their existing preview components.
- Added a composer extension point to the common Local chat surface so the shared operation selector sits in the same position above the composer. Both backends continue to use the common composer primitives and shared message-body renderers.
- Preserved the existing camera/gallery affordances and common history/session controls. Cloud provider identity, model settings, media-transmission consent, and cost acknowledgement remain backend-specific status/authorization information rather than alternate conversation flows.
- Added unit coverage for Local/Cloud operation projection, capability-sensitive choices before/after image selection, stale-selection fallback, and Local's currently supported operation set. Added Android UI instrumentation coverage for selector interaction, unsupported-option exclusion, shared thumbnail removal, and Cloud/Local Ask Image empty-state parity.
- **Validation remains deferred:** the new unit and instrumentation tests have not been run. No build, workflow, live provider request, paid inference, or device test was performed.

### Slice F — Additional image operations and capability completion

- Complete a provider/API evidence review for image editing, image generation, and any other candidate image operations.
- Treat image understanding, image editing, image generation, image output, and image embeddings as distinct capabilities with independent request/response formats and lifecycle requirements.
- Do not advertise editing merely because a model accepts images, or generation merely because it returns image modality metadata.
- Add each operation to Picker eligibility only after Gallery has an implemented, tested adapter and a real user-facing Ask Image workflow.
- Keep unsupported provider/API paths explicitly excluded until their separate adapter and lifecycle are implemented.

**Acceptance:** Each exposed operation has exact-model capability evidence, adapter coverage, focused tests, a clear user interaction, and validated output handling. Unsupported operations remain unavailable with an accurate explanation.

### Cross-slice invariants

- One Ask Image experience; Local Gemma and Cloud are execution backends, not separate products or UI implementations.
- The Picker owns Cloud model eligibility and capability filtering.
- Include all models that can perform at least one verified image operation supported by Gallery, regardless of coarse Model Type classification.
- Never infer image editing, generation, or embedding from image understanding (or vice versa).
- Explicit Cloud media-transmission consent and separate paid/unknown-cost acknowledgement remain mandatory where applicable.
- No implicit public image hosting, automatic paid fallback, silent re-send, or unbounded retry.
- Preserve Local Gemma functionality and on-device privacy.
- Keep Gallery-managed image workflows independent of Function Calling.
- Source implementation, focused tests, full regression/build workflow, and device/provider validation are separate gates. Do not claim validation until each required gate has actually run.
- Do not dispatch workflows or make live provider requests/paid inference without the user's separate instruction.

### Sequencing and relationship to Audio Scribe

Implement Ask Image progressively from Slice A through F, reviewing each slice before moving on. Reuse Video Moment's proven principles—shared contracts, capability-evidence-driven Picker eligibility, provider adapters, consent/cost boundaries, shared Local/Cloud UI, and independent validation gates—while adapting the contract to interactive image conversations rather than video indexing.

Audio Scribe is the next separate project after Ask Image. It should receive its own source audit and staged parity plan; do not fold Audio Scribe implementation into Ask Image or assume that audio transcription, editing, and generation share one interchangeable capability.


**Slice E direction correction (2026-12-29):**
- Local is the immutable UI reference for this parity pass. The first Slice E implementation added a composer extension point through Local `LlmChatScreen`, `ChatViewWrapper`, `ChatView`, and `ChatPanel`, and changed Local's Ask Image thumbnail renderer. Those Local-side changes have been reverted to the pre-Slice-E baseline; Local's composer, attachment preview, and shared chat layout are left unchanged.
- Cloud now conforms to the existing Local composer presentation. Its Ask Image attachment preview uses Cloud's original thumbnail/remove implementation rather than introducing a shared preview abstraction that would require Local changes.
- Cloud only displays the operation selector when more than one verified operation is available. A Cloud model with image understanding only therefore retains the same uncluttered composer as Local; models with additional verified operations receive the necessary Cloud-only selector.
- The shared Ask Image empty-state parity change remains Cloud-only. Cloud retains the Local-matching copy, typography, heading semantics, and scroll behavior.
- Tests now focus on Cloud operation selection and Cloud/Local empty-state parity; the Local composer and thumbnail are not modified or used as test fixtures for a new shared component.
- **Validation remains deferred:** no tests, build, or workflow were run as part of this correction.


## Ask Image Slice F provider feasibility checkpoint (2026-12-29)

**Scope:** Additional image operations and capability completion. This checkpoint records the provider and Gallery execution audit before enabling any editing or generation operation.

### Provider findings

- **Gemini image generation/editing:** The Gemini Developer API's current image-generation documentation uses the synchronous Interactions API, including typed text/image input blocks, `response_format` image output, and `output_image`/model-output content. Google Cloud Vertex AI also documents GenerateContent image output, but that is a separate API/authentication route and is not interchangeable with Gallery's API-key Gemini Developer transport. Gallery's existing GenerateContent adapter remains the text/understanding route; image operations use Interactions and exact-model evidence.
- **OpenRouter image generation/editing:** Current OpenRouter documentation describes a dedicated Images API at `POST /api/v1/images` (also `/api/v1/images/generations`), with model discovery through the image-models API and reference-image inputs through `input_references`. Gallery currently implements OpenRouter Chat Completions and Embeddings routes, not this Images API. Image-capable Chat Completions metadata must not be treated as proof of Images API support, or vice versa.
- **Local Gemma:** The existing Local Ask Image implementation remains image understanding only. No Local editing or generation capability has been established by this audit.

### Gallery integration gap

- The common chat renderer already has an image-message presentation, but the current Cloud inference result and agent final-answer path deliver text/tool-call data. There is no complete typed generated-image result path from provider response parsing through coordinator/runtime events into the Ask Image conversation.
- A complete image-operation implementation therefore requires a bounded generated-image result contract (validated MIME/signature, encoded-byte limit, decoded dimensions and pixel limit), safe ownership/cleanup of returned bytes, conversation/runtime delivery, UI message mapping, and history behavior before provider adapters can be marked complete.
- Gemini and OpenRouter must remain separate provider adapters behind the shared Ask Image operation contract. Provider credentials, explicit media-transmission consent, paid/unknown-cost acknowledgement, cancellation/no-replay behavior, and exact-model capability evidence remain mandatory.
- Editing requires verified source-image input and an image result. Generation requires a text prompt and an image result. Text-only responses from an image-capable model do not satisfy either operation.

### Implementation sequence

1. **F1 — Shared image-result delivery:** Add the bounded result/artifact contract and carry image outputs through the Cloud inference, agent, runtime, and Ask Image message pipeline. Preserve the existing Local UI as the reference; do not change Local merely to simplify Cloud integration.
2. **F2 — Gemini image operations:** Implement and test exact-model GenerateContent image generation and reference-image editing, including output-part parsing and response limits. Do not infer support from `generateContent` alone; require verified exact-model image output evidence.
3. **F3 — OpenRouter Images API:** Add a distinct Images API transport and exact endpoint/model evidence, including inline base64 response handling and reference-image serialization. Do not route image-only models through Chat Completions.
4. **F4 — Capability and UI completion:** Expose only operations whose provider route, exact-model evidence, Gallery adapter, and end-to-end image delivery are all verified. Keep unsupported operations hidden and explain their evidence gaps in Model Details.

**Current status:** Slice F is in progress; this is an audit checkpoint, not an implementation-complete claim. No generated-image provider request, paid inference, device operation, build, test, or GitHub Actions workflow was run. The full validation batch remains deferred until all Ask Image slices are source-complete and Brian initiates it.


### Slice F1 — shared generated-image result delivery (2026-12-29)

**Implemented in source; validation deferred.**

- Added a provider-neutral `CloudGeneratedImage` artifact contract with JPEG/PNG/WebP/GIF signature checks, defensive byte ownership, a 20 MiB per-image bound, a 10-image count bound, and a 24 MiB aggregate output bound.
- Extended `CloudInferenceResult` with image artifacts without changing existing positional constructor argument order.
- Carried image artifacts through `CloudAgentModelAdapter`, `AgentModelResponse.FinalAnswer`, `AgentRunResult`, and the terminal `AgentEvent.LoopTerminated` event. The adapter rejects image artifacts on operations other than explicit image editing or generation.
- Cloud Ask Image now decodes returned image bytes with bounds-only inspection before allocation, rejects unreadable or over-40-million-pixel outputs, validates them against the shared Ask Image encoded-image contract, and adds them as ordinary assistant-side `ChatMessageImage` entries.
- Generated images use the existing shared chat image renderer and session image persistence path. Local's screen, composer, attachment preview, and runtime behavior are unchanged; Local's existing terminal event construction remains source-compatible through the default empty image list.
- Added coordinator and Cloud adapter unit tests for generated-image artifact propagation. Tests have been added but not run.
- **Not yet implemented:** Gemini and OpenRouter response parsing, provider generation/editing transport, image-result end-to-end UI instrumentation, and exact-model capability evidence. Those remain F2–F4.


- Additional F1 hardening: image-producing operations now fail closed when a provider returns text without an image; image artifacts are rejected for text/understanding operations and for mixed image-plus-tool-call responses. Provider-owned buffers are erased on normal delivery, downstream cancellation, or rejected response paths. The decoded bitmap is recycled if post-decode validation fails.

- The F1 decode boundary also verifies Android's decoded MIME type and enforces a 40-million-pixel aggregate budget across all generated images in a single response, preventing a multi-image response from multiplying the per-image allocation ceiling.
- Generated images are visible and persisted in the chat timeline. They are not yet rehydrated into provider-native conversation context for follow-up turns; F2/F3 must implement and test provider-specific assistant-image history serialization before claiming iterative editing continuity.


### Slice F2 — Gemini Interactions API image operations (2026-12-29)

**Implemented in source; validation deferred.**

- Gemini image generation and reference-image editing use the Gemini Developer API's synchronous `POST /v1beta/interactions` endpoint, not GenerateContent. Requests send typed text/image content blocks, `response_format: {"type":"image"}`, with no background execution or follow-up interaction ID, the documented `Api-Revision: 2026-05-20` header, and the exact model ID.
- The response parser reads `steps[].content[]` image blocks from `model_output` steps, with `output_image` as a fallback, and uses `output_text` when available. It requires a completed interaction and at least one valid image artifact; thought blocks, malformed base64, unsupported MIME/signatures, oversized artifacts, and partial/failed interactions are rejected.
- Output byte/count/aggregate and pixel limits remain Gallery-owned. Successful image responses use a 36 MiB bounded response-body ceiling to carry the 24 MiB aggregate decoded-image budget; provider error bodies and ordinary responses retain the 16 MiB limit.
- The Cloud HTTP client has a 330-second socket timeout to accommodate Google's documented image-generation ceiling of up to 300 seconds. Image generation/editing bypass automatic retries because these are billable, non-idempotent requests; ambiguous transport failures are not replayed.
- The exact Gemini image model allowlist is limited to the six documented model IDs shared by image generation and editing: `gemini-nano-banana-3`, `gemini-nano-banana-2.1`, `gemini-3.1-flash-lite-image`, `gemini-3.1-flash-image`, `gemini-3-pro-image`, and `gemini-2.5-flash-image`. `virtual-try-on-001` is excluded because it is not in the shared generation/editing model set and Gallery has no separate prediction adapter.
- Image editing requires verified exact-model TEXT+IMAGE input and IMAGE output modalities; image generation requires TEXT input and IMAGE output. These operations use the Interactions route and do not require a GenerateContent method to be reported by the model catalog.
- Added transport tests for generation, reference-image editing, thought-part exclusion, malformed base64, API revision/API-key headers, omission of unsupported storage/background state fields, and provider error normalization, plus capability tests for exact-model allowlisting and operation-specific modalities.
- Prompt-only Ask Image turns resolve to the sole verified generation operation even when its selector is hidden. Turns with image attachments resolve only to verified understanding/editing operations. The send path resolves the operation independently to avoid a first-frame state race. Local UI/runtime files remain untouched.
- Tests have been added but not run. No live Gemini provider request, paid inference, build, device test, or workflow was run.

**Provider-route correction:** An initial source draft used GenerateContent based on the separate Vertex AI documentation. It was superseded after checking the Gemini Developer API documentation; only the Interactions API implementation is intended to remain in the branch.

**F2 status:** Source implementation and tests are in place. Eligibility remains gated by the adapter-validation evidence manifest until the full Ask Image validation workflow is run at the end. OpenRouter's separate Images API remains F3 work.

- Cloud Ask Image now resolves the sole supported operation even when the selector is intentionally hidden: prompt-only turns select image generation, while turns with an image attachment select only understanding/editing operations. The send path independently resolves the available operation to avoid a first-frame state race.

### Slice F3 — OpenRouter Images API (2026-12-29)

**Implemented in source; validation deferred.**

- Added a dedicated OpenRouter Images API transport at `POST /api/v1/images`; it is independent from Chat Completions and Embeddings. Image-only catalog entries can be discovered without pretending they are chat-completion models.
- The catalog fetches each model's exact per-provider endpoint record. It preserves model-level and endpoint-level input/output modalities, supported request parameters, endpoint pricing, and provider routing tags. Endpoint failures remain per-model unresolved evidence; a model with no verified provider endpoint is not made executable.
- The cache has its own key and schema lifecycle. Cached snapshots are marked stale and cannot enable image editing/generation until refreshed. Missing, stale, or unrecognized per-image pricing remains UNKNOWN rather than FREE.
- Generation uses the model's exact ID and text prompt. Editing requires an image attachment and exact `input_references` support. Gallery sends local references as base64 data URLs; no public image hosting or third-party upload is introduced.
- Provider routing is restricted to the exact `provider_tag` values of endpoints whose own modalities, supported parameters, and maximum reference-image count satisfy the selected operation. This prevents a model-level union of capabilities from routing an editing request to an endpoint that only supports generation or accepts fewer references.
- Gallery requests inline `b64_json` responses rather than expiring signed URLs. It validates output MIME/signature and enforces the existing per-image, image-count, aggregate-byte, and decoded-pixel limits. Missing MIME, malformed base64, unsupported formats (including SVG), and oversized output fail closed.
- Image operations are non-streaming and are never automatically retried because a lost response may represent an ambiguous billable operation. Existing credential, exact-model account-eligibility, explicit media-transmission consent, and paid/unknown-cost acknowledgement gates remain in place.
- Capability discovery now treats OpenRouter Images API generation/editing as a distinct API family. It requires fresh exact-model image-catalog evidence, exact provider endpoint evidence, operation-specific modalities/parameters, a routable provider tag, and the complete Gallery adapter/test contract. Chat Completions evidence does not substitute for Images API evidence.
- Added mocked transport, catalog parsing, cache round-trip, model-projection, exact-model capability, and non-streaming adapter tests. The catalog fixtures now use the provider's typed `supported_parameters` objects and per-endpoint `provider_tag` fields.
- **Not claimed:** iterative editing history that replays assistant-generated images as provider-native context remains a separate follow-up; users can explicitly attach an image for a new edit turn. Local Gemma remains understanding-only.
- Tests have been added but not run. No build, workflow, live OpenRouter request, paid inference, or device test was run.

**F3 status:** Source implementation and tests are in place. Eligibility remains gated by the adapter-validation evidence manifest until the full Ask Image validation workflow is run at the end. Slice F4 is now source-complete as described below.

### Slice F4 — Capability, Picker, and operation projection completion (2026-12-29)

**Implemented in source; validation deferred.**

- The OpenRouter Images API catalog is merged into the Ask Image Picker only. Image-only models absent from Chat Completions are retained as specialized image models; they are not inserted into ordinary chat or other Gallery interface catalogs.
- Ask Image eligibility is evaluated independently for understanding, editing, and generation. A dedicated Images API model can be eligible for generation/editing without being incorrectly treated as a Chat Completions image-understanding model.
- Editing eligibility requires fresh exact model evidence, text+image input, image output, the exact `input_references` parameter, at least one exact provider endpoint that supports the operation, a routable `provider_tag`, and a positive endpoint-specific reference-image limit. Generation requires text input, image output, and a routable provider endpoint.
- The runtime rechecks the exact endpoint capability and reference count before dispatch, then pins the request to only provider tags whose endpoint contract supports the selected operation and attachment count.
- Existing Picker UI lists only models with at least one verified operation. The expandable exclusion list shows exact model IDs, per-operation eligibility, and evidence reasons. Model Details continues to show interface operation eligibility, reasons, provider API evidence, and field-level provenance.
- Cloud Ask Image operation selection continues to be driven by the active model's verified operations. Prompt-only turns resolve to generation; image-attached turns resolve only to understanding/editing. A selector is shown only when multiple operations are available. Local Gemma remains the untouched understanding-only reference implementation.
- Added capability coverage proving that an image-only OpenRouter catalog model can enter Ask Image for generation while remaining ineligible for Chat Completions understanding, and that stale endpoint evidence disables both operations.
- Tests have been added but not run. No full build, workflow, live provider request, paid inference, or device test was run.

**F4 status:** Source implementation and tests are in place. The full Ask Image validation workflow remains deferred until Brian initiates the agreed final validation batch.

### Ask Image pre-validation audit corrections (2026-12-29)

A comprehensive source review identified defects in the first F2–F4 implementation. The following corrections are now staged for the final pre-validation commit.

**Gemini Interactions**
- Connected non-streaming `generate()` to the Interactions image-generation/editing adapter. The streaming path now rejects these operations without retaining unreachable dispatch code.
- Explicitly sets `store: false` on every image interaction so Gallery-owned conversation history remains stateless at the provider.
- Enforces the documented 20 MiB serialized inline request ceiling after base64 serialization and before HTTP dispatch.
- Restricts the Interactions image adapter to the exact documented image-model allowlist. `gemini-2.5-flash-image` is excluded from this route; it is not silently routed to Interactions.
- Updated transport/capability tests for the corrected route, storage flag, size ceiling, and unsupported model rejection.

**OpenRouter Images API evidence isolation**
- Dedicated Images API model input/output modalities no longer merge into an existing Chat Completions model's ordinary `CloudModel.capabilities`. This prevents image-only endpoint support from becoming false Chat Completions understanding evidence.
- Ask Image image-generation/editing model evidence now reads the dedicated `image_api` evidence fields and exact endpoint snapshot. It no longer requires the ordinary Chat Completions `input_modalities`/`output_modalities` evidence.
- The projected image endpoint evidence includes its own provenance source and must be fresh, exact-model matched, and non-stale.
- Added a projection-to-discovery regression test for an image-only model and assertions that its Images API modalities do not leak into Chat Completions.

**OpenRouter editing semantics and endpoint input limits**
- Parses and preserves endpoint `input_image_role`; editing eligibility requires the explicit `edit` role. A `reference` endpoint is not presented as an editing endpoint.
- Parses endpoint-specific minimum and maximum reference-image counts.
- Parses image input formats, per-image byte ceiling, aggregate byte ceiling, side-length bounds, and maximum pixel count.
- Runtime provider routing now filters candidate provider tags against the exact endpoint role, reference count, MIME format, byte limits, and decoded image dimensions. If the required dimensions are unavailable, an endpoint with dimension constraints is not selected.
- Added parser, projection, and transport regression coverage for roles, minimum references, and endpoint-specific input constraints.

**Local Ask Image response correctness**
- Terminal response validation now examines assistant text added after the current turn's message boundary. A prior assistant response can no longer make a blank current turn appear successful.

**Explicitly retained limitations**
- The OpenRouter Images adapter accepts only Gallery's supported raster output MIME types. Unsupported provider output formats (including SVG) are rejected rather than rendered unsafely; per-endpoint output-format negotiation remains follow-up work.
- Per-image pricing is preserved in catalog notes and acknowledgement gating, but there is not yet a first-class per-image cost field in the shared pricing/metrics schema. Actual per-request image cost reporting remains follow-up work.
- Generated image byte arrays are cleared when ownership ends in the adapter/runtime, but source attachment bytes remain owned by the conversation/UI because clearing them in the adapter would corrupt retained chat history.
- A dedicated end-to-end Local Ask Image ViewModel lifecycle test remains absent; contract/state-machine/runtime tests cover the component boundaries.
- These corrections add source and test coverage only. No tests, builds, GitHub Actions workflows, live provider calls, paid inference, or device operations were run. Final validation remains intentionally deferred until the user dispatches the agreed workflow.

- Final-pass correction: Gemini image generation/editing dispatch now occurs in the non-streaming `generate()` implementation. The streaming method rejects these operations before preflight/provider dispatch; a regression test covers that boundary. Existing transport tests exercise successful Interactions generation/editing through `generate()`.

### Workflow #1071 compile corrections (2026-12-30)

Workflow #1071 reached Kotlin compilation and failed before unit tests or APK validation. Fast static checks passed. The compiler reported:
- Dedicated Images API JSON modality/parameter arrays were passed to `parseStringArray(JsonArray)` through a nullable `JsonElement` reference without narrowing.
- `OpenRouterImageApi.kt` used `Locale.ROOT` without importing `java.util.Locale`.
- `OpenRouterImageCatalogProjection.kt` used the `putJsonObject` builder extension without importing it.
- Cloud Ask Image operation resolution dereferenced a nullable selected operation.

Corrected all four issues: explicit JsonArray narrowing before parsing, missing imports, and a safe nullable operation access. No test/build/workflow was run after these source corrections; the next user-dispatched workflow is needed to confirm compilation and expose any subsequent test failures.

### Workflow #1072 nullable operation correction (2026-12-30)

Workflow #1072 reached Kotlin compilation and isolated one remaining nullable receiver error in `CloudChatScreen.kt`. The prior correction had made a property access safe in the no-attachment branch but left the attachment branch invoking `takeIf` on a nullable selected operation; the predicate therefore received a nullable operation. Changed the call to `resolvedSelectedOperation?.takeIf { ... }`, so the predicate only evaluates for a present operation and its receiver is non-null. No tests/build/workflow were run after this source correction.
