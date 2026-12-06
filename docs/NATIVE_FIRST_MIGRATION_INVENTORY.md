# Native-first migration inventory

**Branch:** `phase-10j-authoritative-ui-and-model-baseline`  
**Phase 5 source-audit head before this documentation update:** `cb8bc34b4969a35199737308ba66d902baad535e`  
**Purpose:** Reconcile the existing tool-call surface, capability owners, execution backends/transports, and dynamic Gallery providers before deterministic routing expands.

This is an implementation inventory, not a claim that every operation is already exposed through the new deterministic command resolver. The current native/model tool surface remains available; deterministic intent mapping is introduced incrementally and must not replace or silently narrow this inventory.

## 1. Fixed native runtime tool registry

`NativeAgentRuntimeExecutor` constructs the following fixed native tool registry. Runtime construction now validates it against `AgentNativeToolInventory.expectedNativeToolNames`; missing or unexpected entries fail closed.

| Tool name | Capability group / owner | Operation or contract coverage | Migration disposition |
|---|---|---|---|
| `execute_shell` | Core / UNIFIED_SHELL | Existing bounded shell request contract; explicit backend identity | Retain; deterministic routing deferred beyond read-only pilot |
| `discover_capability_groups` | Core / metadata only | Read-only group catalog lookup | Retain as discovery; not a provider operation |
| `activate_capability_group` | Core / metadata only | Exposes selected model schemas only; grants no permission or approval | Retain as model schema projection; native deterministic UX does not need activation |
| `android_device_info` | ANDROID_DEVICE_INFO / ANDROID_NATIVE | status, device_info, telephony_info, battery_status, volume_status, audio_devices, display_brightness, wake_lock_status, list_apps | Retain; battery/device identity pilots plus Phase 3 read-only volume status, audio-device discovery, display-brightness query, and wake-lock status are deterministic catalog entries (validation pending). Phase 3 also broadens exact aliases for device identity, volume, audio-device discovery, and brightness queries; phrases remain curated, parameter-free, and read-only. Additional deterministic routes expose native provider/capability availability (android_device_info.status), active Gallery model downloads (android_downloads.download_status), bounded Termux:API command availability (termux_api.status), and Termux:API sensor/camera hardware discovery (sensor_list, camera_info, infrared_frequencies), and explicit one-time location queries (location), Termux battery/volume status, volume setting, flashlight controls, and NFC read/write requests with existing scoped approval where required. The download status route is scoped to Gallery downloads and preserves the provider's fresh-handle and approval contract for later cancellation. The approval-gated mutation routes now cover exact flashlight on/off, fixed-duration brief vibration, app wake-lock release and acquisition capped at 300 seconds, explicit Wi-Fi-settings opening, validated HTTP(S) URL opening, approval-gated bounded speech text, strict numeric brightness, and explicit-stream numeric volume; all use existing system-control operations and scoped authorization. |
| `android_system_controls` | ANDROID_SYSTEM_CONTROLS / ANDROID_NATIVE | set_display_brightness, vibrate, set_wake_lock, set_volume, set_flashlight, launch_app, open_url, wifi_open_settings, clipboard_read, clipboard_write, speak_text, set_wallpaper | Retain; deterministic explicit routes now cover brightness, volume, flashlight, vibrate, wake-lock acquire/release, Wi-Fi settings, and validated HTTP(S) URL opening with existing approval/permission contracts. Package-based launch now requires a qualified package and provider launchability/approval checks; clipboard and wallpaper remain deferred due privacy/content or fresh-media requirements. Speech is explicit-text and approval-gated. |
| `android_connectivity` | ANDROID_CONNECTIVITY / ANDROID_NATIVE | bluetooth_bonded_devices, bluetooth_le_scan, bluetooth_gatt_services, bluetooth_gatt_read, bluetooth_gatt_write, usb_devices, usb_read_descriptors | Retain; sensitive reads/I/O retain approval and Android permission gates |
| `android_communications` | ANDROID_COMMUNICATIONS / ANDROID_NATIVE | dial_phone, compose_sms, contacts_search, post_notification, list_posted_notifications, cancel_posted_notification, schedule_notification, list_scheduled_notifications, cancel_scheduled_notification, list_notification_channels, create_notification_channel, read_notifications, read_call_log, read_sms_inbox | Retain; sensitive reads and user-mediated call/SMS flows remain explicitly scoped |
| `android_security` | ANDROID_SECURITY / ANDROID_NATIVE | biometric_auth, keystore_create, keystore_list, keystore_delete, keystore_encrypt, keystore_decrypt | Retain; authentication and key operations preserve existing confirmation and biometric protections |
| `android_media` | ANDROID_MEDIA / ANDROID_NATIVE | media_search, media_index, media_play, record_audio, capture_photo | Retain; handles, consent, and scoped approval remain authoritative |
| `android_downloads` | ANDROID_DOWNLOADS / ANDROID_NATIVE | download_status, cancel_download | Retain; exact fresh one-shot handles and approval remain required |
| `media_sessions` | SCREEN_MEDIA / ANDROID_NATIVE | list, control, open_settings | Retain; notification-listener special access and per-operation approval remain |
| `screen_inspect` | SCREEN_MEDIA / ANDROID_ACCESSIBILITY | status, inspect, inspect_external, act, inspect_inputs, enter_text, select_text, capture (runtime/API gated), open_settings | Retain; AccessibilityService enablement, window/sensitivity checks, fresh handles, and scoped approvals remain |
| `share_content` | SCREEN_MEDIA / ANDROID_NATIVE + SAF source | share_text, share_file | Retain; exact approval and Android chooser remain; never claim delivery |
| `document_tree` | STORAGE_ARTIFACTS / ANDROID_DOCUMENTS | status, grants, request_access, list, metadata, read_text, create_file, create_text_file, create_directory, write_text, rename, delete, copy, move, copy_between_trees, move_between_trees, search | Retain; only persisted user-granted SAF trees and fresh document IDs are accepted |
| `termux_api` | TERMUX_API / TERMUX_API | status, battery_status, volume_status, set_volume, set_flashlight, sensor_list, sensor_read, location (explicit one-time request; scoped approval), wifi_connection_info, wifi_last_scan, infrared_frequencies, infrared_transmit, nfc_read, nfc_write, camera_info | Retain as a separate bounded command provider; deterministic explicit routes cover status, battery/volume status, bounded volume/flashlight mutations, sensor inventory, camera information, IR-frequency discovery, Wi-Fi connection/scan reads, one-time location, and NFC read/write with scoped approval. Sensor streaming and IR transmission remain deferred; no native fallback when unavailable |
| `artifact_create` | STORAGE_ARTIFACTS / Artifact Generation Engine | One structured create envelope for PDF, DOCX, XLSX, PPTX, ZIP, and IMAGE; ZIP also supports extract; destinations are SAF or SHELL | Retain all generators, payload contracts, approval, staging, verification, and destination adapters |

The native tool-name inventory is exactly the 16 entries above. Group membership is also checked against this set so a new fixed native tool cannot be added to runtime without an explicit inventory update.

## 2. Capability groups and model schema projection

The capability-group catalog currently contains 11 identifiers:

- `core`
- `android_device_info`
- `android_system_controls`
- `android_connectivity`
- `android_communications`
- `android_security`
- `android_media`
- `android_downloads`
- `screen_media`
- `storage_artifacts`
- `termux_api`

The seven Android-native groups expose 55 unique operation names. Existing `AgentCapabilityGroupsTest` asserts the exact 55-name set and uniqueness. The group router is schema projection only; it is not the deterministic intent-to-operation resolver.

## 3. Canonical capability owners

`CapabilityCatalog` and `CapabilityRegistry` enforce exactly one owner for every `AndroidCapability` enum value. Existing `CapabilityRegistryTest` asserts complete enum ownership, no duplicate declarations, and no fallback to another provider when the selected owner is unavailable.

| Owner | Execution identity | Owned capabilities |
|---|---|---|
| UNIFIED_SHELL | UNIFIED_SHELL_ROUTER | FILE_LIST, FILE_READ, FILE_CREATE, FILE_WRITE, FILE_COPY, FILE_MOVE, FILE_RENAME, FILE_DELETE, FILE_SEARCH, FILE_METADATA_READ, FILE_METADATA_WRITE |
| ANDROID_NATIVE | GALLERY_APP_UID | DEVICE_INFO, BATTERY_STATUS, FLASHLIGHT_CONTROL, VOLUME_CONTROL, AUDIO_DEVICE_INFO, DISPLAY_BRIGHTNESS, VIBRATION_CONTROL, WAKE_LOCK, WIFI_CONTROL, BLUETOOTH_DISCOVERY, BLUETOOTH_LE_SCAN, BLUETOOTH_GATT, USB_DEVICE_DISCOVERY, USB_DEVICE_IO, APP_DISCOVERY, APP_LAUNCH, OPEN_URL, CONTACT_READ, CALL_LOG_READ, TELEPHONY_INFO, SMS_READ, SMS_COMPOSE, PHONE_CALL_DIAL, CLIPBOARD_READ, CLIPBOARD_WRITE, NOTIFICATION_POST, NOTIFICATION_READ, NOTIFICATION_CHANNEL_MANAGEMENT, CAMERA_CAPTURE, MICROPHONE_RECORD, SPEECH_RECOGNITION, TEXT_TO_SPEECH, BIOMETRIC_AUTH, KEYSTORE_OPERATION, DOWNLOAD_MANAGEMENT, MEDIA_SCAN, MEDIA_PLAYBACK, MEDIA_SESSION_CONTROL, SHARE_CONTENT, WALLPAPER_CONTROL, BACKGROUND_SCHEDULE |
| TERMUX_API | TERMUX_RUN_COMMAND_CLIENT | SENSOR_READ, SENSOR_STREAM, LOCATION_READ, LOCATION_UPDATES, WIFI_CONNECTION_INFO, WIFI_SCAN, NFC_READ, NFC_WRITE, INFRARED_CONTROL, CAMERA_INFO |
| ANDROID_ACCESSIBILITY | ACCESSIBILITY_SERVICE | SCREEN_CAPTURE, UI_TREE_READ, UI_GESTURE, UI_TEXT_INPUT |
| ANDROID_DOCUMENTS | USER_GRANTED_DOCUMENT_URI | DOCUMENT_TREE_LIST, DOCUMENT_TREE_READ, DOCUMENT_TREE_CREATE, DOCUMENT_TREE_WRITE, DOCUMENT_TREE_COPY, DOCUMENT_TREE_MOVE, DOCUMENT_TREE_RENAME, DOCUMENT_TREE_DELETE, DOCUMENT_TREE_SEARCH, DOCUMENT_TREE_METADATA_READ, DOCUMENT_TREE_METADATA_WRITE |

The five owners are capability ownership boundaries, not five shell transports. The catalog does not authorize fallback or silently substitute one owner for another.

## 4. Shell backends and execution transports

The unified shell router preserves these three transport identities:

- `TERMUX`
- `SHIZUKU`
- `TERMUX_RISH`

They are transports under `UNIFIED_SHELL`, not separate capability owners. Requested backend identity, availability, approval, timeout/cancellation, output bounds, process cleanup, and failure state remain explicit. A backend failure must not trigger silent substitution.

Artifact destination support is a separate concern:
- SAF uses persisted user-granted document-tree permissions.
- SHELL uses an explicitly selected backend and path.
- Binary artifact output currently supports Termux stdin chunks and Shizuku PFD pipes. `TERMUX_RISH` binary artifact output remains intentionally unsupported until end-to-end stdin forwarding and cancellation are proven. This does not remove `TERMUX_RISH` from ordinary unified shell execution.

## 5. Dynamic Gallery legacy provider inventory

Gallery supplies `AgentTools.getLiteRtToolProviders()` dynamically. These providers include the existing MCP, skill, JavaScript, and intent-backed tool families. The set is not a fixed compile-time list and may vary with enabled/available providers.

`LegacyGalleryToolDispatcher` now snapshots the active ToolManager definitions and exposes:
- the complete set of legacy tool names,
- the set of legacy names colliding with native tool names,
- a merged registry in which native tools retain precedence on name collisions.

At runtime, `NativeAgentRuntimeExecutor` validates that the merged registry contains every native name plus every non-colliding legacy name, and records native, legacy, collision, and merged counts in diagnostics. No legacy provider is silently omitted merely because its schema is not currently visible to the model.

The active legacy names and collisions are runtime-dependent; they must be reviewed from the runtime inventory diagnostics when provider availability changes. The fixed inventory test uses representative legacy names to verify merge and collision semantics; it does not pretend those examples are the complete live provider list.

## 6. Other model/runtime paths

- **LiteRT-LM/Gemma:** optional model adapter; it may discover and invoke the registered tool surface, but model schema visibility is not the deterministic dispatcher’s authorization boundary.
- **AICore:** remains on the existing separate fallback executor; it is not silently merged into the LiteRT-LM native tool registry.
- **Gallery runtime services:** existing download repository/WorkManager, TTS service/playback controller, media library/index and Media3 playback, Firebase image-generation provider when configured, and Android action-channel approval/confirmation flows remain the existing service owners. They are not duplicated by the migration.
- **Artifacts:** the single native generation engine and its PDF/DOCX/XLSX/PPTX/ZIP/image adapters, SAF/shell destination adapters, and ZIP extraction path remain intact.

### Artifact-generation architecture (source-reviewed)

The artifact feature is **not a cloud file-generation service and is not a separate LLM runtime**. It is a registered native `AgentTool` named `artifact_create` owned by `NativeAgentRuntimeExecutor`, with a typed request envelope and dedicated engine.

- **Entry point / orchestration:** `ArtifactGenerationTool` validates the envelope, routes ZIP extraction to the guarded extraction handler, and routes creation to `DefaultArtifactGenerationEngine`. The tool is registered in the native runtime registry and exposed for PDF, DOCX, XLSX, PPTX, ZIP, and IMAGE.
- **Engine:** `DefaultArtifactGenerationEngine` selects one format generator and one destination adapter, requests scoped approval, applies an operation timeout and per-format output bound, validates MIME type and file signature, and records output byte count and SHA-256.
- **PDF:** `PdfArtifactGenerator` uses Android `PdfDocument`, Canvas/graphics and text layout APIs; this is on-device native generation.
- **DOCX:** `DocxArtifactGenerator` writes a minimal editable Office Open XML package directly with `ZipOutputStream`; source says no office runtime or third-party dependency.
- **XLSX:** `XlsxArtifactGenerator` writes editable OOXML worksheet/workbook structures directly using `ZipOutputStream`; typed cells are supported and formula execution is not exposed.
- **PPTX:** `PptxArtifactGenerator` writes an editable OOXML presentation package directly using `ZipOutputStream`, including the presentation/slide/master/layout/theme graph. It is not delegated to Microsoft Office or a cloud service.
- **ZIP:** `ZipArtifactGenerator` creates bounded ZIPs of structured UTF-8 text entries. ZIP extraction is a separate `SafZipExtractionHandler` path with its own guard/approval and SAF scope.
- **IMAGE:** `ImageArtifactGenerator` handles on-device raster creation/transforms and source images through persisted Gallery SAF grants. The optional remote generation path is dispatched through `GuardedImageGenerationDispatcher` and `ImageGenerationProviderRegistry`. The current configured provider is `FirebaseAiLogicImageGenerationProvider` (Firebase AI Logic / Gemini image generation); it is registered only when Firebase is configured and requires separate UI consent that discloses prompt/source-image data leaving the device. No on-device generative-image model provider is registered in this artifact runtime.
- **Destinations:** `SafArtifactDestinationAdapter` writes to user-granted SAF trees. `ShellArtifactDestinationAdapter` writes through explicit TERMUX or SHIZUKU transports via bounded staging/transfer. `TERMUX_RISH` binary artifact output is intentionally unsupported.
- **Approval:** `ChannelArtifactGenerationApprovalRequester` uses the existing action channel for user approval. Remote-image consent is a separate consent boundary from file-write approval.

Source paths: `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/artifact/` (contracts, tool, engine, generators, providers, destinations) and `NativeAgentRuntimeExecutor.kt` (registry/provider wiring). Treat this architecture as the current source-reviewed implementation; updated-head tests and device acceptance are still pending.


## Capability migration is not a native-runtime rewrite

**Migration means preserving and exposing each capability through the deterministic request/dispatch and result lifecycle with its correct execution owner—not moving every operation into Android-native Kotlin.** Routing remains backend/provider-specific:

- Android APIs use the existing native capability adapters and their permission/approval policies.
- File/document operations use the SAF/document-tree owner and persisted user grants; shell file operations retain the explicitly selected unified-shell transport.
- PDF/DOCX/XLSX/PPTX/ZIP generation and supported image creation use the existing structured `artifact_create` tool, generation engine, format adapters, approval, staging/verification, and SAF or shell destination adapters. They are not converted into generic Android-native commands or model-generated shell scripts. The image-generation subpath may require its configured provider/consent and is unavailable if not configured.
- MCP, skills, JavaScript, and intent-based legacy tools retain their provider-specific dispatch paths. They are deterministic only where their contract and policy support it; model interpretation is not required for every operation.
- Accessibility/UI automation remains its dedicated service and safety boundary; it is not flattened into native device commands.

Each migrated entry must document the deterministic entry point, owner/provider, execution backend, argument contract, approvals/permissions, cancellation/timeout/failure semantics, authoritative result capture, and tests. Where deterministic routing is inappropriate or unavailable, the capability remains accounted for with an explicit UI-only, provider-driven, deferred, or unsupported disposition and reason.

## 7. Migration disposition and remaining deterministic work

| Inventory slice | Current disposition | Deterministic migration status |
|---|---|---|
| 16 fixed native runtime tools | Retained and runtime-validated against explicit set | Exact-alias resolver, model-independent dispatcher, provider setup seam, and lazy model initialization implemented; Agent Chat catalog exposes 33 curated prompts spanning read-only discovery and explicit approval-gated operations (catalog-to-resolver source coverage; runtime validation pending) |
| 55 Android-native group operations | Retained; exact set asserted by group tests | Deferred except explicitly selected pilot operations |
| SAF document-tree operations | Retained with existing persisted-grant and approval checks | Storage status/read-only discovery candidate; no generic file path substitution |
| Accessibility operations | Retained with existing service/approval/sensitivity boundaries | Intentionally specialized UI workflow; broad natural-language routing deferred |
| Termux:API operations | Retained as distinct owner with fixed allowlist | Deferred; no owner fallback |
| Unified shell transports | Retained as explicit backend identities | Deferred; each requested backend must remain explicit |
| Artifact formats/destinations | Retained through one generation engine | Deferred; typed artifact request and destination policy must remain intact |
| Dynamic Gallery legacy providers | Retained via ToolManager snapshot/merged registry; collisions explicit | Deferred pending live provider inventory review and per-family policy mapping |
| AICore fallback | Retained as a separate model runtime | Not migrated into the deterministic tool executor |

## Phase 4 — Optional model adapter boundary (implementation exit reached; validation pending)

- `AgentModel` remains the model-neutral generation contract. `AgentCoordinator` is the sole model loop/tool executor; `AgentToolExecutor` verifies exposed/registered tool eligibility and delegates to existing authorization/provider execution. Authoritative results are captured before being returned to model history.
- **Implemented 4B:** `OptionalAgentModelSession` adds the lifecycle surface (generation, visible tool names, token diagnostics, deterministic capability-group selection, interrupt, close) without naming LiteRT/Gemma. `OptionalAgentModelSessionFactory` accepts a typed request and is injected into `NativeAgentRuntimeExecutor`.
- `LiteRtLmAgentModel` now implements that session contract. The default `LiteRtOptionalAgentModelSessionFactory` adapts the existing `LlmChatModelHelper` construction; runtime executor no longer directly constructs a concrete session. A fake/injected session can be used by unit tests.
- **Model-free invariant:** exact deterministic requests are resolved and dispatched before model-engine/session creation. Provider, capability, approval, operation, and backend identity remain unchanged. Factory/model failures do not trigger an alternate executor.
- **Failure contract added:** typed `OptionalAgentModelUnavailableException` and `OptionalAgentModelInitializationException` provide explicit safe messaging that deterministic commands remain available. The default factory rethrows cancellation and wraps other initialization errors; runtime surfaces failure as an error rather than claiming completion.
- Added focused unit test source for an injected model session used through `AgentCoordinator` and typed failure messages. This test has not been run.
- Source regression coverage now includes injected factory failure/unavailable/cancellation; malformed tool-marker and channel-only output fail-closed paths; duplicate, blank, and oversized call IDs; hidden tools; provider cancellation; and exception privacy. These tests remain unexecuted.
- Remaining Phase 4 work: direct runtime integration tests with counting factory for deterministic bypass and unavailable-provider behavior; cleanup/failure after session creation; explicit unsupported/model-only request outcomes; advisory-only output/result-integrity acceptance and consolidated validation. The paired M0/M1 model-free/model-assisted comparison protocol is now documented in `docs/GEMMA_4_E2B_BEHAVIORAL_BASELINE.md` (execution is deferred).
- **Validation status:** source review only. No tests, build, APK, instrumentation, or device acceptance run. These remain deferred until implementation phases complete.


## 8. Completeness checks and known limitations

Automated checks now cover:
- exact fixed native runtime tool-name set,
- exact group IDs and one-group-only tool membership,
- complete native non-core group coverage,
- runtime merged-registry coverage of native plus dynamic legacy names,
- legacy/native collision accounting and native precedence,
- exact 55-operation Android-native group set,
- exactly one capability owner for every enum value,
- explicit no-fallback behavior for unavailable owners.
- visible native-command catalog prompts are checked against deterministic resolver operation IDs (focused unit test added; not yet run).

The dynamic legacy inventory cannot be exhaustively hard-coded because providers are supplied at runtime; the runtime snapshot/merge validator is the source of truth for the active configuration.

This ledger now records the provider operation/schema/dispatch parity review for Termux:API, SAF, Accessibility, media sessions, sharing, artifacts, and shell backends. The focused provider suites have passed locally. Device permissions, provider availability, live legacy provider enumeration, actual transport process lifecycle, and device acceptance remain separate validation concerns. The deterministic resolver recognizes exact aliases for read-only battery status and device identity. `DeterministicOperationDispatcher` supports both alias resolution and direct dispatch of a pre-resolved `OperationRequest` through the shared `AgentToolExecutor`, preserving authoritative capture. Phase 1B implementation now separates native/legacy provider construction from conversation creation, initializes provider dependencies without loading model weights, and routes exact deterministic requests in `NativeAgentRuntimeExecutor.executeStream` to the existing `AgentEvent.ToolResult`/terminal-event path. LiteRT engine/conversation initialization is lazy for requests that fall through to the model. Updated-head local validation and Galaxy S21 acceptance remain pending; do not claim model-free end-to-end acceptance until tests/device evidence prove it.

## 9. Native-first interaction slice

The dedicated Agent Chat task (`LLM_AGENT_CHAT`, wired to `NativeAgentRuntimeExecutor`) presents a **Native commands** panel with 33 curated prompts covering deterministic read-only discovery and explicitly approval-gated requests; this is the intended agent workflow, not Standard Chat. It remains available during an active conversation as a collapsible panel; it starts expanded for a new chat, collapses immediately when a suggestion is selected (not merely after message state updates), and can be reopened. Tapping a suggestion submits it as a normal user message through the existing transaction/result presentation path. These prompts are listed in `NativeCommandCatalog` and a regression test asserts each resolves to its declared operation ID.

Phase 2 source-review implementation exit is reached, with validation still pending. Catalog entries include approved mutation/sensitive-operation prompts only when their resolver maps explicit bounded arguments and the existing provider approval/permission flow remains authoritative. Unit tests cover catalog-to-resolver mapping; Compose instrumentation covers exact callbacks, disabled state, expansion, and immediate component-owned collapse. The deterministic runtime path dispatches resolved operations through the shared AgentToolExecutor and emits authoritative tool-result plus terminal response events; unsupported requests remain model fallback and model initialization is lazy. The existing authoritative result card is reused (outcome/tool identity, source-backed facts, bounded raw output, expandable details, copy actions, shell metadata, transaction identity). **Phase 2 validation remains outstanding**: updated-head unit tests, build, instrumentation compilation, and Galaxy S21 acceptance. Full capability migration is not complete: the broader provider/operation ledger remains the authoritative scope and is carried into Phase 3+ without silent omission.

## 10. Provider operation and transport parity review

The following operation lists were reconciled against the current provider schema and dispatch branches on this branch. These are provider operations, not new deterministic intents.

| Provider | Exact exposed operation set | Important conditionality / execution boundary |
|---|---|---|
| `termux_api` | `status`, `battery_status`, `volume_status`, `set_volume`, `set_flashlight`, `sensor_list`, `sensor_read`, `location`, `wifi_connection_info`, `wifi_last_scan`, `infrared_frequencies`, `infrared_transmit`, `nfc_read`, `nfc_write`, `camera_info` | 15 operations. Fixed allowlisted Termux commands only; no model-supplied shell. Sensor reads are finite/bounded. Location, Wi-Fi, IR, NFC, and mutation operations retain scoped authorization as implemented. |
| `document_tree` | `status`, `grants`, `request_access`, `list`, `metadata`, `read_text`, `create_file`, `create_text_file`, `create_directory`, `write_text`, `rename`, `delete`, `copy`, `move`, `copy_between_trees`, `move_between_trees`, `search` | 17 operations. Mutations require existing persisted tree grants and fresh document identifiers; `request_access` remains a user-mediated picker flow. |
| `media_sessions` | `list`, `control`, `open_settings` | 3 operations. Listing/control require notification-listener special access and scoped approval; control requires a fresh one-use handle and bounded action. |
| `screen_inspect` | `status`, `inspect`, `inspect_external`, `act`, `inspect_inputs`, `enter_text`, `select_text`, `capture`, `open_settings` | 9 logical operations. `capture` is included in the schema only when image input is supported and the Android API supports window-specific screenshots (API 34+). All actions retain fresh-handle, sensitive-screen, target revalidation, and approval restrictions. |
| `share_content` | `share_text`, `share_file` | 2 operations. File sharing accepts only a persisted SAF tree grant and a file document ID; the Android chooser remains user-controlled and delivery is never asserted. |
| `artifact_create` | Structured create envelope; ZIP payload additionally supports `operation=extract` | One model-facing tool, not one tool per format. Format and destination enums are runtime-configured. Shell artifact destinations expose only `TERMUX` and `SHIZUKU`; `TERMUX_RISH` binary artifact output is not exposed. |
| `execute_shell` | One bounded command request with explicit backend | Backend enum is exactly `TERMUX`, `SHIZUKU`, `TERMUX_RISH`. Approval policy is shared; unavailable requested backends fail without fallback. |

### Parity test coverage and remaining gaps

Existing focused tests cover:
- Termux:API command construction, finite sensor reads, infrared validation/denial, and argument rejection (`TermuxApiCapabilityToolTest`).
- SAF document-tree operations and malformed/unexpected arguments (`DocumentTreeCapabilityToolTest`).
- Active media-session argument validation, fresh handles, and action constraints (`ActiveMediaSessionCapabilityToolTest`).
- Accessibility argument validation and safety policy (`AccessibilityScreenInspectionArgumentsTest`, `AccessibilityScreenInspectionPolicyTest`).
- Share text/file argument validation (`ShareContentArgumentsTest`).
- Artifact engine output/verification and format-specific generators (`ArtifactGenerationEngineTest` plus format/provider tests).
- Unified shell backend identity, approval, no-fallback behavior, timeout/output bounds, failure metadata, and the separate Rish action bridge (`UnifiedShellExecutionTest`).

These tests are not equivalent to device acceptance. In particular, Android special access, SAF grants, external app/window state, actual share chooser completion, provider installation, and each transport's real process lifecycle still require runtime/device validation. The inventory is reconciled at provider operation/schema level for these families; it does not claim every operation is suitable for deterministic natural-language routing. The deterministic catalog currently contains 33 curated prompts and 33 operation IDs, covering selected read-only discovery plus bounded, explicit-argument mutations/sensitive operations. The wake-lock status query reports Gallery's own bounded wake-lock state, not all system wake locks. The full resolver inventory remains broader than visible catalog examples; exact aliases/patterns are reviewed separately and unknown requests remain unsupported or model-fallback. Updated-head validation and S21 acceptance remain pending; comprehensive migration remains in progress.


### Natural-language alias expansion (battery pilot)

The deterministic resolver remains exact-match after normalization (punctuation/case/spacing), not fuzzy keyword matching. Phase 3 now includes a curated set of common conversational battery requests, including `show battery`, `what's the battery like`, `how much battery do I have`, `check my battery`, `how much juice is left`, and `is my phone dying`. These all map to the same read-only battery-status operation. Regression coverage verifies each phrase routes to the same operation/tool/argument.

This is intentionally a conservative first step: supported phrase variants execute deterministically without model startup; unsupported paraphrases do not guess and remain eligible for the existing lazy model fallback. Expand alias coverage through phrase examples and tests, while avoiding fuzzy matching that could accidentally route a mutation or privacy-sensitive request.


### Phase 4C implementation update — factory failure normalization

- Model-session factory calls now pass through a shared normalization function. Arbitrary injected-provider exceptions become typed optional-model initialization failures with original causes preserved; cancellation is rethrown unchanged and typed failures remain intact.
- Tests were added for the injected-factory exception and cancellation cases; source-only review, not execution.
- This tightens the optional-model boundary but does not prove runtime-level failure behavior or model-free routing. Those test cases, malformed model output/tool-policy/result-integrity tests, session cleanup and consolidated validation remain pending.


### Phase 4D safety update — repeated tool-call IDs

- The coordinator now tracks non-empty call IDs for the lifetime of its conversation and rejects repeats before provider dispatch. The rejection flows through AgentToolExecutor and is retained as a failed authoritative tool result; reset clears the tracking state.
- Regression test source covers repeated IDs in a model batch and across user turns, asserting one provider execution, successful first result, and rejected repeat; reset clears tracking so a new conversation can reuse IDs. Not executed.
- This prevents duplicate protocol IDs from repeating a side effect within a coordinator conversation. It does not provide idempotency for distinct IDs or retries outside this process/session.


### Phase 4C cancellation regression source

- Coordinator test source now covers provider cancellation: cancellation propagates, only one provider/model call occurs, and no completion is fabricated. Existing cancellation boundaries in AgentToolExecutor, AgentCoordinator, and NativeAgentRuntimeExecutor were source-reviewed.
- Not executed; actual provider and Android lifecycle cancellation remain acceptance tasks.


### Optional-model typed unavailable exception contract

- The session factory normalization boundary now preserves the dedicated unavailable-provider exception instead of converting it into a generic initialization error. Regression-test source verifies the typed exception is unchanged. Not executed.


### Phase 4D additional safety hardening

- Blank/whitespace model tool-call IDs are now rejected before provider dispatch and retained as failed authoritative results; source regression tests added.
- Unexpected provider exceptions no longer pass their raw exception message into model-visible or authoritative result text. Result includes operation name, exception class, and generic withheld-details text. Regression source checks a sentinel secret is absent.
- Tests not executed. Provider-returned content and explicit provider denial/validation messages remain governed by existing bounded-output and authorization paths.


### Phase 4D protocol-hardening regression source

- Fake LiteRT conversation tests exercise the adapter/coordinator path for unparsed native tool-call markers and channel-only output. Both assert fail-closed behavior and zero provider executions. Not executed.


### Deterministic runtime bypass audit

- Runtime source places deterministic resolution/dispatch before `ensureAgentModel`; supported and ambiguous requests return before optional session construction. Existing dispatcher tests are model-free and cover no provider execution for unsupported/ambiguous input.
- Direct runtime integration coverage with a counting injected model factory remains an explicit test-seam gap, not marked complete.


### Tool call ID resource bounds

- Call IDs are limited to 128 characters; blank or oversized IDs are rejected before provider dispatch. Invalid IDs normalize to an empty correlation ID in retained coordinator history and authoritative captures. Source regressions added; unexecuted.


### Duplicate ID after uncertain provider failure

- Regression source asserts a failed/possibly side-effecting first attempt consumes its ID; a same-ID retry on a later turn is rejected, keeping provider invocation count at one. This is protocol-level protection, not provider idempotency. Not executed.


### Phase 4 implementation exit update — teardown fault containment (2026-11-30)

- Runtime conversation discard now calls a shared best-effort session close helper; provider teardown exceptions are contained and reported to the cleanup observer rather than escaping into deterministic/native operations.
- Regression source covers a fake session whose close throws, asserting cleanup continues and the exception is observed. This test is not run.
- Implementation exit reached for optional adapter/failure boundary, deterministic model bypass, coordinator-only tool execution, malformed-protocol fail-closed handling, bounded/rejected call IDs, exception privacy, authoritative result integrity, and teardown containment.
- **Open validation gaps:** direct runtime counting-factory integration (deterministic bypass + unavailable provider), actual Android lifecycle cleanup/cancellation, evaluation protocol execution, updated-head tests/build/instrumentation, and S21 acceptance. No validation is claimed.


### Phase 4D — action-completion claim guardrail

- The optional model prompt explicitly requires successful authoritative same-turn tool evidence before claiming an action completed. Failure, denial, no-tool, and ambiguity must be described truthfully.
- Regression source checks that guardrail is present. It is advisory model instruction, not a hard semantic proof; false claims remain part of the frozen evaluation and S21 acceptance matrix.
## Phase 5 consolidation update (5A — documentation reconciliation)

- Master roadmap now starts Phase 5 with explicit slices 5A–5E and gates for runtime transaction parity, full disposition audit, obsolete-path removal, and consolidated acceptance.
- Corrected legacy descriptions that implied the Native commands panel was limited to four read-only prompts or that mutation routes were not yet present. Current catalog source contains 33 curated prompt/operation pairs; resolver tests assert catalog parity, and catalog identity/prompt/label uniqueness checks were added as source (not executed).
- This count describes the visible suggestion catalog, not the total deterministic resolver alias set or total capability surface.
- No capability was removed, no provider owner/backend was changed, and no model-required path was deleted.
- Phase 5 implementation and acceptance remain in progress; validation is intentionally deferred until implementation work is frozen.


## Phase 5 consolidation audit (5B source review; 5C disposition pass)

### 5B — transaction/result lifecycle review

Source review traced the deterministic request lifecycle end-to-end:

1. NativeCommandCatalog prompt is submitted as an ordinary AgentRequest by Agent Chat.
2. NativeAgentRuntimeExecutor resolves before `ensureAgentModel`; resolved and ambiguous requests return without optional-model construction.
3. DeterministicOperationDispatcher forwards the resolved OperationRequest through the shared AgentToolExecutor and registered provider (there is no alternate approval/execution path).
4. The executor captures the bounded AuthoritativeToolResult with call ID, tool identity, session ID, user-turn ID, outcome, and source content.
5. Runtime emits ToolResult before its final StreamToken and LoopTerminated. AgentChat UI maps the result event to ChatMessageToolResult; terminal, error, and cancellation paths persist the current conversation.
6. ChatMessageMapper serializes/restores authoritative result fields and shell metadata. Existing ChatMessageToolResultMapperTest verifies transaction identity, raw content, structured value, outcome and shell metadata round-trip, and confirms tool-result evidence is not replayed as model-authored text.

**5B status: source parity reviewed; runtime integration acceptance remains open.** Existing dispatcher, catalog, executor, mapper, and UI event-path test sources cover component behavior, but a direct NativeAgentRuntimeExecutor test with a counting OptionalAgentModelSessionFactory is still missing. This prevents claiming factory-bypass integration coverage. A second residual transaction risk is cancellation/process death after a provider side effect but before the ToolResult event is consumed/persisted: the current UI-history persistence is event-driven, not a durable operation journal. The acceptance plan must test the boundary and either document bounded residual risk or design durable journaling before any stronger atomicity claim. No tests/build/device checks were executed in this Phase 5 review.

### 5C — disposition by capability family

| Capability family / route | Current disposition | Why it is not silently removed or flattened |
|---|---|---|
| 33 NativeCommandCatalog suggestions | **Deterministic routed** | Every curated prompt is source-tested to resolve to its stable operation ID; a source assertion now maps all 33 operation IDs to the exact expected provider tool and operation discriminator. The route still invokes the original provider and approval policy; this is a convenience surface, not a new permission. |
| Other fixed native operations (16-tool registry / 55 group operations) | **Retained model-assisted; selected specialized routes only** | Schemas and capability-group activation remain available. Exact parameter, handle, consent, Android permission and approval contracts make broad aliasing unsafe without per-operation contracts. |
| Unified shell (TERMUX / SHIZUKU / TERMUX_RISH) | **Retained model-assisted, explicit backend** | Arbitrary command requests are not in the deterministic catalog. Backend identity, authorization, timeout, cancellation, output bounds and no-fallback policy remain owned by the shell router. |
| SAF / document_tree | **Retained model-assisted + user-picker UI** | Persisted SAF grants and fresh document IDs are required. No generic filesystem-path substitution or broad deterministic mutation aliasing. |
| Accessibility / screen_inspect | **Retained specialized model-assisted UI workflow** | Window scoping, sensitive-screen exclusion, fresh one-use handles, revalidation, capture/API gates and scoped approval remain dedicated controls. |
| Active media sessions | **Retained model-assisted / settings UI** | Notification-listener access, fresh action handles and bounded controls are not bypassed by command suggestions. |
| Media library, playback, capture | **Retained provider/service workflows** | Media index/library and Media3/controller ownership remain intact; consent and handle-scoping are preserved. |
| Share content | **Retained model-assisted + Android chooser** | SAF-backed file scope and chooser remain; app never selects a recipient or claims delivery. |
| Artifact generation / ZIP extraction | **Retained structured native tool + approval UI** | Format generator, typed payload, destination adapter, staging, signature/hash verification and SAF/shell ownership are preserved. Remote image provider is optional and separately consented. |
| Termux:API | **Retained bounded provider; selected deterministic routes** | Fixed allowlist and distinct owner remain. Location/NFC and mutations still use scoped approval; sensor streaming/IR transmit remain deferred; no native-owner fallback. |
| Gallery MCP / skills / JavaScript / intent-backed providers | **Retained dynamic legacy provider surface** | ToolManager snapshot and native-precedence merge preserve active provider coverage. Live names/collisions are runtime-dependent; workflows and provider schemas are not replaced with generic deterministic aliases. |
| AICore runtime | **Retained separate fallback** | Not merged into native executor; no backend substitution when model/runtime is unavailable. |
| Native commands panel | **UI discovery only, deterministic submission** | Selection sends a normal request; resolver owns route identity. The panel does not directly call providers or grant approval. |

**No capability family is marked obsolete in 5C.** Removal is intentionally gated by 5D. Deterministic coverage is limited to the curated resolver/catalog routes; the 33 suggestion count is not a claim that 33 is the complete resolver/provider surface or that every capability is migrated.


### 5C source-review exit

- Reconciled all 33 catalog operation IDs against exact provider tool and operation discriminator in a new regression table (source only, not executed).
- Reviewed provider boundary behavior: Android native mutation branches use the injected `NativeCapabilityAuthorizer`/existing approval channel; provider availability and Android permissions remain separate checks. Termux:API sensitive Wi-Fi/location/NFC/IR reads or writes and volume/flashlight mutations retain their operation-specific scoped authorizer. Catalog routes do not bypass the registered providers.
- Confirmed remaining provider families have explicit retained dispositions above. Dynamic Gallery names/collisions cannot be enumerated statically and remain runtime-inventory acceptance; no legacy path was declared obsolete.
- **5C source-review exit reached.** This is not test execution or runtime/device validation. Live provider inventory, updated-head tests, build, instrumentation and device acceptance remain pending.


### 5B implementation follow-up — persist evidence as it arrives

- Updated the Agent Chat event consumer to save the conversation immediately after each authoritative `AgentEvent.ToolResult` is mapped into a `ChatMessageToolResult`, before model continuation, within a `NonCancellable` block so event-consumer cancellation cannot interrupt this save. Terminal, error, and cancellation snapshots remain in place.
- This reduces the period in which a completed native/provider action has only volatile UI state if later model generation fails or the user cancels. It is not an atomic transaction journal: process death or cancellation between provider completion and event consumption/save remains a residual risk.
- Source change only; no validation run.

### 5D source-review exit — no obsolete paths removed

Reviewed Agent Chat (native-first runtime) vs Standard Chat, separate AICore fallback, dynamic MCP/skills/JavaScript/intent providers and management UI, plus SAF, Accessibility, media sessions, share, and artifact workflows. Each retains distinct execution, consent, provider, or specialized interaction contracts. No path was established as safely redundant; retain them all. Removal requires demonstrated equivalent entrypoint, policy/approval, tests, result fidelity, and rollback plan.


### 5E acceptance preparation

The feature test roadmap now has a Phase 5 addendum covering model-factory bypass, exact route/provider parity, authoritative result persistence/restoration, interruption boundary, provider approval/no-fallback, dynamic legacy inventory, and retention of distinct UI paths. This is a test plan only; no validation is started in this implementation pass.


### Phase 5 source implementation exit (validation deferred)

- **5A:** reconciliation complete.
- **5B:** source lifecycle parity reviewed and the UI consumer now immediately persists authoritative ToolResult cards inside `NonCancellable`. Direct runtime counting-factory test remains an acceptance gap; the event-delivery interruption window before persistence is residual because no durable operation journal exists.
- **5C:** exact catalog/provider/operation parity and capability dispositions reviewed. No removals.
- **5D:** obsolete-path review complete; preserve all distinct workflows.
- **5E:** acceptance checklist prepared in the feature test roadmap.

Phase 5 implementation/source-review exit is reached. This does **not** mean tests, builds, APKs, instrumentation, device acceptance, or release criteria are complete. Validation is intentionally deferred to the next user-authorized phase.
