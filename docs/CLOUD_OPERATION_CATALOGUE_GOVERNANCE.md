# Cloud Operation Catalogue Governance

## Purpose

The catalogue is Gallery's provider-neutral vocabulary for distinct operations. It is not a list of
provider endpoints, model marketing labels, UI buttons, or claims of current Gallery support.
The initial catalogue is a baseline to be refined as provider and model evidence is collected.

There is no single exhaustive, universally authoritative inventory of AI/media operations. Gallery
therefore maintains an extensible ontology and records the evidence behind each operation.

## How Gallery decides an operation belongs in the catalogue

An operation is added when at least one credible source establishes a distinct, user-meaningful
task or execution contract, such as:

1. A model's official documentation or model card describes the task.
2. A provider API documents a request/response route or a distinct mode that performs the task.
3. A provider schema exposes a distinct input, output, parameter set, artifact, or lifecycle.
4. A recognized media/AI standard or task taxonomy describes the operation.
5. A Gallery-hosted callable tool provides the operation, with a concrete tool contract.

A provider endpoint is evidence of an execution surface, not proof that every model on that
provider supports every operation exposed by that endpoint. Model capability and endpoint support
must be recorded independently.

A model's input/output modality pair is not enough to establish a semantic task. For example,
image input plus text output does not by itself prove OCR, image captioning, object detection,
segmentation, or visual question answering.

## Operation granularity

Create a separate stable operation ID when one or more of the following materially differ:

- User intent or result semantics (e.g. OCR versus image captioning).
- Input or output artifact types/shapes (e.g. text versus bounding boxes or segmentation masks).
- Required parameters or constraints (e.g. target language, mask, timestamps, speaker count).
- Execution lifecycle (e.g. synchronous response versus asynchronous job and artifact retrieval).
- Provider/model capability evidence (one task is documented while another is not).

Do not split operations merely because providers use different endpoint names or payload syntax.
Those differences belong in route identities and adapter contracts.

Do not merge operations merely because they share a modality or broad Picker family. Analysis,
Editing, Generation, and Embedding are grouping metadata; individual operation IDs are authoritative.

## Required operation contract

Every catalogue entry must declare:

- Stable lower-kebab-case ID and media domain.
- One or more Picker groups.
- Native provider versus callable-tool execution kind.
- Typed input and output ports, including cardinality and relevant formats.
- Parameters, limits, alignment, reference-input, batching, streaming, and async constraints
  whenever documented.
- A concise semantic description.

Where an output is structured, model it as a typed artifact (e.g. bounding boxes, masks, keypoints,
transcript segments, speaker labels, embeddings, timecodes, audio stems, mesh, point cloud, depth,
pose, or spatial scene), not as generic text.

## Evidence and implementation lifecycle

Each operation moves independently through these evidence layers:

1. **Catalogue definition:** the semantic contract exists.
2. **Model support:** exact model ID has operation-specific evidence.
3. **Provider route:** a concrete provider endpoint/mode exposes the operation, with request,
   response, parameter, and lifecycle contract.
4. **Gallery adapter:** route-specific serializer, media transport, parser, error handling,
   cancellation/async lifecycle, and artifact delivery are implemented.
5. **Executed tests:** adapter tests pass for the exact operation and route.
6. **Runtime entitlement:** current account/project can access the selected model/operation.
7. **Effective availability:** all required gates pass.

A catalogue entry may exist while any later layer is UNKNOWN or NOT_IMPLEMENTED. This is expected;
the catalogue is an inventory of known operation contracts, not a promise that Gallery supports
all of them today.

Evidence must retain source, observation time, confidence, exact model identity where applicable,
and freshness. Conflicts, missing timestamps, stale evidence, or ambiguous model/route joins remain
UNKNOWN. Do not convert an unimplemented adapter into model UNSUPPORTED.

## Coverage and change control

For every new provider/model API capability discovered:

1. Identify the semantic task and map it to an existing operation ID where semantics match.
2. If no existing ID fits, propose a new operation with typed input/output contract.
3. Record the exact model support evidence separately from provider route evidence.
4. Add one route identity for each materially different endpoint/API surface.
5. Add a route-specific Gallery adapter implementation or record the gap explicitly.
6. Add request, response, error, cancellation, streaming/async, and artifact tests.
7. Update the capability coverage matrix and roadmap.
8. Do not advertise or dispatch the operation until all required gates pass.

Catalogue changes must be additive where possible. Renaming or changing the meaning of a stable ID
requires a versioned migration and compatibility review. Deprecated IDs remain traceable to their
replacement.

## Reference frameworks

These sources inform coverage but are not treated as exhaustive inventories:

- MPAI Technical Specification on the Metadata and Processing of AI (MPAI-TFA): media data types,
  formats, attributes, and processing concepts.
- ISO/IEC 23090-8: network-based media processing interfaces and workflows.
- prEN 18288: computer-vision task taxonomy for image/video analysis and generation.
- MovieLabs Tasks Ontology: a framework for describing tasks and relationships.
- Hugging Face multimodal AI taxonomy datasets: useful community-discovered task labels, not a
  normative standard.

## Current scope caveat

Catalogue v1 includes an initial set of text, image, audio, video, document, 3D, spatial, and
Gallery-tool operations. It is not yet validated as complete against all current Gemini and
OpenRouter model/endpoint offerings. CAP-3 inventories and implements provider routes; CAP-4
reconciles exact-model evidence against this catalogue and identifies additions/gaps. This
catalogue must evolve from that evidence rather than treating v1 as a fixed ceiling.
