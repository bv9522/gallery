# Cloud Model Picker and Chat UX Refinement Roadmap

**Status:** Approved by Brian on 2026-12-09 — Chunk 0 baseline audit is complete; implementation may proceed one chunk at a time, beginning with Chunk 1.  
**Scope:** Cloud model catalog classification, model-picker filters and state, and shared Agent Chat UX.  
**Repository companion:** `docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md` remains the authoritative Android MCP/device test ledger. This document is a focused implementation roadmap; it does not change the existing 12-chunk Android MCP test sequence or claim any implementation/test work has been completed.

## Goals and non-goals

Deliver a clearer, more predictable Cloud model picker and a consistent Agent Chat action surface without changing provider execution, local Gemma behavior, tool authorization, or Android MCP dispatch.

- Keep the complete Gemini and OpenRouter catalogs visible when no filters are selected.
- Separate chat compatibility, model type, series, I/O capabilities, and pricing.
- Make every selected filter behave predictably and never reintroduce models that a prior criterion excluded.
- Preserve picker state when navigating into a model/chat and returning.
- Keep Native Commands available throughout Agent Chat, not only in the initial prompt suggestions.
- Preserve existing model Details disclosure while removing redundant information.
- Make changes incrementally, with focused tests and a full regression/build gate.

**Out of scope:** Provider/runtime rewrites, changes to Native Commands execution or approval policy, changes to local Gemma chat, live Gemini/OpenRouter requests, credential setup, paid inference, automatic paid fallback, or S21 installation/testing. Pricing is informational and must not trigger a provider request.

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

### Complete Cloud Agent Chat file-upload experience and Edge Gallery parity

**Purpose:** Migrate the complete, proven Edge Gallery attachment/file-upload experience into Cloud Agent Chat. This is an end-to-end workflow migration—not a thumbnail-only enhancement, a menu-only copy, or a newly invented parallel implementation.

- Treat the existing Edge Gallery attachment workflow (including the working Local Gemma experience and its shared infrastructure) as the reference implementation. Before coding, trace the complete lifecycle and identify the existing components, handlers, state models, URI/content abstractions, processing pipeline, and conversation rendering path.
- Reuse or extract the existing implementation wherever practical so Local Gemma and Cloud Agent Chat share the same attachment acquisition, state, preview, processing, and presentation behavior. Avoid duplicating the pipeline or creating a visually similar but functionally different substitute.
- Preserve the Cloud provider/model-specific request adaptation that is genuinely required, while keeping user-facing attachment behavior consistent. Do not imply that every provider/model supports every media type.

#### Attachment acquisition and menu parity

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

#### Full attachment lifecycle

Migrate and verify the complete lifecycle, from acquisition through the final conversation item:

1. **Acquire:** Support all menu actions above, including camera capture, album selection, audio recording, input-history selection, and SAF tree/file selection.
2. **Resolve and validate:** Resolve the selected content safely; obtain and retain the required URI access; inspect metadata and file type/size as appropriate; validate the content against the selected Cloud model's actual input capabilities before submission. Unsupported content must produce a clear, actionable explanation rather than a misleading ready state.
3. **Selection state and immediate feedback:** As soon as an item is selected, show it in the chat composer using the same established Edge Gallery visual treatment. Show an actual image thumbnail when available, and an appropriate audio/file representation and useful filename for other content. Support multiple selected attachments without confusing their identity or order.
4. **Prepare and process:** Preserve the existing processing path, including any required reading, decoding, resizing, conversion, or provider-specific preparation. Show meaningful processing/upload progress where the underlying operation exposes it; do not invent progress percentages or imply a transfer is occurring when it is not.
5. **Manage before sending:** Preserve the existing ability to review and remove/replace selected items and to recover from validation or preparation failures. Keep attachment identity and state associated with the correct item when multiple attachments are selected.
6. **Submit and associate:** Carry the selected content through the real Cloud chat submission path, associating the correct attachment data with the correct message. Preserve provider-specific payload rules and model capability checks.
7. **Render after sending:** Display successfully submitted attachments as part of the conversation, using the same established Edge Gallery message presentation—not merely a filename/text confirmation below the composer. Image content should render as a thumbnail when available; audio and other files should have suitable representations and filenames.
8. **Report outcomes and recover:** Make selected, preparing/processing, uploading (only where applicable), ready/sent, and failed states clear. Surface actionable errors and preserve retry/recovery behavior where supported. Do not silently drop an attachment or leave a stale success/ready indicator after failure.
9. **Clean up safely:** Preserve the existing lifecycle for temporary resources, URI grants, and attachment state. Do not leak stale resources, revoke access prematurely, or create unnecessary permanent copies.

#### Permissions, storage, privacy, and security

- Preserve URI/SAF access handling, persistable grants where applicable, content resolver usage, scoped-storage behavior, camera/microphone permissions, validation, and existing security boundaries.
- Do not assume a filesystem path exists for a content URI. Do not weaken URI ownership/access checks or copy content into an unsafe or unnecessary location merely to support preview or upload.
- Keep attachment bytes and metadata scoped to the intended chat/message lifecycle. Do not add logging of sensitive file contents, credentials, or unnecessary private metadata.
- Preserve Local Gemma behavior and existing attachment semantics while introducing the Cloud-specific request adaptation. Do not regress the local attachment path.

#### Verification

- Add focused tests for each acquisition action and its dispatch/handler wiring, selection and removal, multiple attachments, preview rendering, state transitions, validation, processing/submission association, sent-message rendering, failures/retry, and URI/SAF permission handling where feasible.
- Verify supported and unsupported media for representative Cloud model capabilities. A menu item being present does not establish that the selected model accepts that media.
- Verify that a selected attachment is immediately visible before sending and that the successfully sent attachment appears in the conversation afterward.
- Compare the Cloud flow against the actual Edge Gallery reference implementation across the full lifecycle; document any unavoidable provider-specific differences rather than silently diverging.
- Preserve the existing attachment confirmation/path information where useful, but avoid redundant or cluttered feedback when the in-composer preview and conversation item already communicate the state.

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
