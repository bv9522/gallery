# Native-First Migration — Phase 0 Architecture and Reuse Audit

**Date:** 2026-11-28  
**Branch:** `phase-10j-authoritative-ui-and-model-baseline`  
**Purpose:** Establish the model-independent migration boundary without rewriting existing infrastructure.

## Executive finding

This is a reuse-and-decoupling project, not a rebuild. The repository already contains a model-independent capability vocabulary and ownership registry, a unified execution runtime, native and external providers, scoped authorization, bounded tool execution, authoritative result capture, and a native result-message renderer.

The principal missing product capability is a deterministic, model-independent request-to-operation path that can consume the existing capability inventory and invoke the same execution/provider/policy contracts without first asking Gemma to emit a structured tool call.

Do not create a second executor, provider registry, result store, or permission system.

## Existing architecture map

| Concern | Existing implementation | Reuse decision |
|---|---|---|
| User/chat entry | Gallery Agent Chat and `LlmChatViewModel` | Retain UI/session integration; add a model-independent submission path |
| Runtime selection | `NativeAgentRuntimeExecutor`; existing fallback executor for AICore | Extract/reuse operation services without making a model conversation prerequisite |
| Model loop | `AgentCoordinator`, `AgentModel`, `LiteRtLmAgentModel` | Keep as optional adapter; not the deterministic dispatcher |
| Tool inventory | `AgentToolRegistry`, `AgentCapabilityGroups` | Reuse as tool/capability metadata; remove model-visible projection as the only routing surface |
| Capability ownership | `AndroidCapability`, `CapabilityCatalog`, `CapabilityRegistry` | Reuse as canonical provider ownership and availability contract |
| Shell execution | `ShellExecutionRouter`, `UnifiedShellTool` | Reuse; backend remains an explicit transport selection |
| Native Android | `AndroidNativeCapabilityTool` and capability adapters | Reuse operation implementations and authorization |
| Termux:API | `TermuxApiCapabilityTool` | Reuse fixed command builders, bounds, and Termux RunCommand transport |
| SAF documents | `DocumentTreeCapabilityTool` | Reuse persisted user-granted URI and document operations |
| Accessibility | `AccessibilityScreenInspectionTool` and Accessibility provider | Reuse user-enabled service and bounded UI operations |
| Legacy Gallery tools | Gallery `AgentTools` providers via `LegacyGalleryToolDispatcher` | Preserve as a supported provider family; include in migration inventory |
| Artifacts | `ArtifactGenerationTool`, generator registry, destination adapters | Preserve formats, destination policy, approval, and verification |
| Media/share/download/TTS | Existing Gallery operations and action-channel integrations | Reuse; avoid duplicate Android/Termux implementations |
| Authorization | Existing shell, native-capability, artifact, and action-channel approval requesters | Centralize decision boundary only if audit proves contracts are inconsistent; do not weaken scopes |
| Results | `AuthoritativeToolResult`, coordinator result budget, `AgentEvent.ToolResult`, `ChatMessageToolResult` | Reuse authoritative transaction/result path |
| UI | `MessageBodyToolResult`, `ChatPanel` | Retain native presentation; improve discoverability and operation UX |
| Diagnostics | `AgentExecutionDiagnostics` and Execution Details | Retain developer detail; keep raw payload out of default user presentation |

## Provider and backend coverage that migration must preserve

### Capability owners

The canonical `CapabilityCatalog` currently assigns every `AndroidCapability` exactly one owner:

1. **UNIFIED_SHELL** — path-oriented file operations and general shell work.
2. **ANDROID_NATIVE** — Android framework operations through Gallery's app UID.
3. **TERMUX_API** — bounded sensor, location, Wi-Fi information/scan, NFC, infrared, and camera metadata operations through the Termux RunCommand client.
4. **ANDROID_ACCESSIBILITY** — screen capture, semantic UI-tree reads, gestures, and text input through the user-enabled AccessibilityService.
5. **ANDROID_DOCUMENTS** — SAF document-tree operations through user-granted URI permissions.

The registry validates unique providers, declarations, owners, and complete enum coverage. Provider discovery is observational and must not request permissions or mutate state.

### Shell execution transports

The unified shell router explicitly wires three transports:

- `TERMUX`
- `SHIZUKU`
- `TERMUX_RISH`

They are transports under one shell capability owner, not three competing capability owners. Backend identity, availability, approvals, timeout/cancellation, bounded stdout/stderr, process cleanup, and failure states must remain explicit. Never silently switch execution identity when a requested backend is unavailable.

### Other operation families

The registered native tool set also includes:

- Core `execute_shell`, capability-group discovery and activation.
- Android device/system/connectivity/communications/security operations.
- Media library, active media sessions, downloads, and sharing.
- Screen inspection/accessibility.
- SAF document trees and removable-storage access through SAF.
- Artifact creation: PDF, DOCX, XLSX, PPTX, ZIP, and image; SAF and shell destinations.
- Gallery legacy tools/providers, including existing skills, MCP, JavaScript, and intent-backed operations.
- Gallery model downloads and existing TTS/ASR/media service integrations.

The complete operation inventory remains the capability ownership/provider matrix and runtime tool definitions; this audit is not a replacement inventory.

## Current request-to-result flow

For the LiteRT-LM path, source inspection confirms this sequence:

1. Gallery chat submits an `AgentRequest` through `LlmChatViewModel`.
2. `NativeAgentRuntimeExecutor` initializes the shell transports and Gallery execution context.
3. It builds the native runtime tool registry, adapts existing Gallery tool providers, and projects visible schemas by capability group.
4. `LiteRtLmAgentModel` generates structured tool calls.
5. `AgentCoordinator` checks visible-tool eligibility, resolves the registered tool, executes it, bounds the result, captures an `AuthoritativeToolResult`, and emits `AgentEvent.ToolResult`.
6. The ViewModel stores a `ChatMessageToolResult`; `ChatPanel` renders `MessageBodyToolResult`.
7. The runtime separately assembles source-backed facts and model-authored commentary.

This confirms that the execution and result layers are not inherently model-specific. However, the present orchestration enters the coordinator through model generation; there is no demonstrated public deterministic dispatch entry point for an ordinary user request.

## Migration gaps and risks

### G1 — Deterministic intent-to-operation routing (primary gap)
Existing `AgentCapabilityGroups.route` deterministically selects a capability group by keyword. It does not resolve a user request into a specific operation plus validated typed arguments. It is a schema-projection helper, not a deterministic command engine.

**Required:** a typed intent/command catalog that maps supported phrases and explicit command selections to registered operations and validated arguments. Ambiguity must return a clarification; unknown requests must not execute.

### G2 — Execution API is coupled to the model coordinator
`AgentCoordinator` accepts model-generated `AgentModelResponse.ToolCall` values and owns the dispatch loop. `NativeAgentRuntimeExecutor` creates the coordinator and tool registry inside the LiteRT-LM setup path.

**Required:** extract a model-independent operation dispatcher/use case that accepts an already-resolved operation request, uses the existing registry/tool adapters and policy contracts, and returns the same authoritative result envelope. Keep the coordinator as an optional consumer of that dispatcher. Avoid duplicating execution logic.

### G3 — Capability catalog and model tool schemas are adjacent but not identical
`AndroidCapability`/provider ownership, model-facing `AgentTool` names, capability groups, and Gallery legacy providers represent related but distinct inventories. A deterministic router must not assume one enum maps one-to-one to one tool or one group. Preserve compound tools, grouped operations, legacy providers, and generated-artifact workflows.

**Required:** explicit metadata/adapter mapping from command intent to tool operation, with completeness tests across all registered tools and all capability owners.

### G4 — Policy must remain authoritative across all dispatch paths
Existing approval mechanisms are distributed across shell, native capabilities, artifacts, Gallery action channels, SAF, and Accessibility. A new route must not bypass any approval, Android runtime permission, special access, user-granted URI, or confirmation step.

**Required:** deterministic dispatcher invokes the same tool/provider authorization path. Tool discovery and availability checks remain observational. Model output cannot approve or authorize a mutation.

### G5 — UI entry and result presentation need model-independent lifecycle
The native result card exists, but the normal chat submission flow still creates a model runtime request. Tool result messages are inserted from runtime events. A no-LLM path needs equivalent loading/progress, cancellation, operation status, failure, history, and result rendering without requiring a model response.

**Required:** add a native command/search surface or native-first chat submission mode using the same transaction message model. Preserve the result card and its copy/raw-output features. Do not expose raw tool-call JSON as ordinary output.

### G6 — Model dependency and initialization boundaries
The current native executor initializes a LiteRT-LM conversation and model helper before the coordinator can execute tools. AICore uses a separate fallback executor. Optional Gemma must not be required for deterministic operations.

**Required:** separate provider/runtime initialization from model initialization; verify app startup, model download state, accelerator selection, and model failure do not block deterministic commands. Retain AICore behavior as a distinct legacy/model provider until deliberately evaluated.

### G7 — Broad inventory completeness
A small initial command set is appropriate, but migration must account for every current operation family: all three shell transports; five capability owners; every capability enum; native group tools; Termux:API; SAF; Accessibility; artifact generators and destinations; Gallery legacy MCP/skills/JS/intent tools; media, sharing, downloads, speech, and security operations.

**Required:** machine-checkable inventory reconciliation and tests proving every supported operation is either routed, intentionally UI-only, intentionally deferred, or explicitly unsupported with rationale.

## Phase 1 implementation recommendation

1. Define a model-independent `OperationRequest` (stable operation ID, typed arguments, requested backend where relevant, session/turn metadata, and source/intent metadata).
2. Define a deterministic intent catalog that resolves only known operations; start with read-only battery status, device identity, and storage status.
3. Define one shared dispatcher over the existing `AgentToolRegistry`/provider adapters. Reuse the same authorization, execution, bounds, cancellation, result capture, and diagnostics. Do not instantiate a model to run it.
4. Emit the existing authoritative result transaction/event/message type so the current native result UI is reused.
5. Add tests for exact mapping, aliases, typed argument validation, ambiguous/unknown requests, every backend identity, authorization denial, provider unavailable, cancellation, timeout, result bounds, and no duplicate dispatch.
6. Add an inventory completeness test spanning the full tool registry, capability ownership catalog, capability groups, and Gallery legacy providers before broadening beyond the initial read-only set.

## Phase 0 conclusions and exit status

- **Reuse inventory:** confirmed at source level for the core runtime, provider ownership, shell transports, tool registry, coordinator, result capture, and native result UI.
- **Primary architectural gap:** deterministic request-to-operation resolution and a model-independent dispatch entry point.
- **Secondary gaps:** model-independent initialization/lifecycle, complete cross-inventory reconciliation, and a no-LLM native interaction path.
- **No evidence supports replacing the unified runtime, provider catalog, approval model, or result store.**
- **Phase 0 status:** source-level audit complete for the primary execution, capability, provider, result, and UI seams. Phase 1 must begin with an inventory-completeness test and dispatcher extraction design; do not start a broad tool migration until the complete registry/legacy-provider inventory is reconciled.

## Source files inspected

- `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/NativeAgentRuntimeExecutor.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/coordinator/AgentCoordinator.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/coordinator/AgentToolRegistry.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/coordinator/AgentCapabilityGroups.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/capability/CapabilityRegistry.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/agent/capability/CapabilityCatalog.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/llmchat/LlmChatViewModel.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/common/chat/ChatPanel.kt`
- `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/common/chat/MessageBodyToolResult.kt`
- `docs/ANDROID_CAPABILITY_OWNERSHIP_AND_IMPLEMENTATION_PLAN.md`
- `docs/ANDROID_CAPABILITY_PROVIDER_MATRIX.md`
- `docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md`

**Validation note:** this is a source/documentation audit only. No source code, app behavior, PR merge state, or device state was changed.
