/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

/**
 * Versioned, provider-neutral semantic operation catalogue.
 *
 * Operation IDs describe work a model/service can perform. They are not provider endpoint names,
 * UI labels, or claims that Gallery currently has an executable adapter for the operation.
 */
const val CLOUD_OPERATION_CATALOG_VERSION = 2

enum class CloudMediaDomain {
  TEXT,
  IMAGE,
  AUDIO,
  VIDEO,
  DOCUMENT,
  THREE_D,
  SPATIAL,
}

enum class CloudOperationExecutionKind {
  /** The provider/model performs the operation through a native provider API route. */
  NATIVE_PROVIDER,
  /** The model invokes a callable tool; Gallery or a configured service performs the operation. */
  CALLABLE_TOOL,
}

enum class CloudOperationDataKind {
  TEXT,
  IMAGE,
  AUDIO,
  VIDEO,
  DOCUMENT,
  IMAGE_REGION,
  BOUNDING_BOXES,
  SEGMENTATION_MASK,
  KEYPOINTS,
  TRANSCRIPT,
  SPEAKER_LABELS,
  AUDIO_STEMS,
  VIDEO_FRAMES,
  TIMECODES,
  EMBEDDING_VECTOR,
  THREE_D_MESH,
  POINT_CLOUD,
  DEPTH_MAP,
  POSE,
  SPATIAL_SCENE,
  JSON,
  BINARY_ARTIFACT,
}

enum class CloudOperationCardinality {
  SINGLE,
  OPTIONAL,
  MULTIPLE,
  STREAM,
}

/** A typed port in an operation contract. Format is semantic/provider-neutral, not MIME syntax. */
data class CloudOperationPort(
  val kind: CloudOperationDataKind,
  val modality: ModelModality?,
  val cardinality: CloudOperationCardinality = CloudOperationCardinality.SINGLE,
  val acceptedFormats: Set<String> = emptySet(),
  val description: String,
)

/** Constraints are declarative preflight requirements, not executable adapter implementations. */
data class CloudOperationConstraints(
  val maxInputItems: Int? = null,
  val maxInputBytes: Long? = null,
  val maxDurationMillis: Long? = null,
  val requiresTimestampAlignment: Boolean = false,
  val requiresReferenceInput: Boolean = false,
  val supportsBatching: Boolean = false,
  val supportsStreaming: Boolean = false,
  val parameterNames: Set<String> = emptySet(),
  val notes: List<String> = emptyList(),
)

/**
 * Canonical semantic operation contract. Input/output ports describe what crosses the operation
 * boundary; route identity and adapter implementation are deliberately modelled separately.
 */
data class CloudOperationDefinition(
  val id: String,
  val domain: CloudMediaDomain,
  val pickerGroups: Set<CloudCapabilityGroup>,
  val executionKind: CloudOperationExecutionKind,
  val inputs: List<CloudOperationPort>,
  val outputs: List<CloudOperationPort>,
  val constraints: CloudOperationConstraints = CloudOperationConstraints(),
  val description: String,
) {
  init {
    require(id.matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*"))) {
      "Operation IDs must be stable lower-kebab-case identifiers: $id"
    }
    require(inputs.isNotEmpty()) { "Operation $id must declare at least one input port." }
    require(outputs.isNotEmpty()) { "Operation $id must declare at least one output port." }
    require(description.isNotBlank()) { "Operation $id must have a description." }
  }
}

/**
 * A provider route is an execution variant for an operation, not the operation itself.
 * One semantic operation may have multiple routes for the same provider/model.
 */
data class CloudProviderRouteIdentity(
  val provider: CloudProvider,
  val routeId: String,
  val operationId: String,
  val endpointFamily: String,
  val apiVersion: String? = null,
) {
  init {
    require(routeId.isNotBlank())
    require(operationId.isNotBlank())
    require(endpointFamily.isNotBlank())
  }
}

/** Catalogue construction rejects duplicate IDs so ambiguous definitions cannot be selected. */
class CloudOperationCatalogue(
  val version: Int = CLOUD_OPERATION_CATALOG_VERSION,
  definitions: Collection<CloudOperationDefinition> = defaultDefinitions(),
) {
  private val definitionsById = definitions.associateBy { it.id }.also {
    require(version > 0) { "Operation catalogue version must be positive." }
    require(it.size == definitions.size) { "Operation catalogue contains duplicate operation IDs." }
  }

  fun get(id: String): CloudOperationDefinition? = definitionsById[id]

  fun all(): List<CloudOperationDefinition> = definitionsById.values.toList()

  fun forDomain(domain: CloudMediaDomain): List<CloudOperationDefinition> =
    definitionsById.values.filter { it.domain == domain }

  companion object {
    val default = CloudOperationCatalogue()

    private fun port(
      kind: CloudOperationDataKind,
      modality: ModelModality?,
      description: String,
      cardinality: CloudOperationCardinality = CloudOperationCardinality.SINGLE,
      formats: Set<String> = emptySet(),
    ) = CloudOperationPort(kind, modality, cardinality, formats, description)

    private fun native(
      id: String,
      domain: CloudMediaDomain,
      group: CloudCapabilityGroup,
      inputs: List<CloudOperationPort>,
      outputs: List<CloudOperationPort>,
      description: String,
      constraints: CloudOperationConstraints = CloudOperationConstraints(),
    ) = CloudOperationDefinition(
      id, domain, setOf(group), CloudOperationExecutionKind.NATIVE_PROVIDER,
      inputs, outputs, constraints, description,
    )

    private fun tool(
      id: String,
      domain: CloudMediaDomain,
      group: CloudCapabilityGroup,
      inputs: List<CloudOperationPort>,
      outputs: List<CloudOperationPort>,
      description: String,
      constraints: CloudOperationConstraints = CloudOperationConstraints(),
    ) = CloudOperationDefinition(
      id, domain, setOf(group), CloudOperationExecutionKind.CALLABLE_TOOL,
      inputs, outputs, constraints, description,
    )

    private fun defaultDefinitions(): List<CloudOperationDefinition> {
      val text = port(CloudOperationDataKind.TEXT, ModelModality.TEXT, "Text content")
      val image = port(CloudOperationDataKind.IMAGE, ModelModality.IMAGE, "Image content")
      val audio = port(CloudOperationDataKind.AUDIO, ModelModality.AUDIO, "Audio content")
      val video = port(CloudOperationDataKind.VIDEO, ModelModality.VIDEO, "Video content")
      val document = port(CloudOperationDataKind.DOCUMENT, ModelModality.FILE, "Document content")
      val json = port(CloudOperationDataKind.JSON, null, "Structured operation parameters or metadata")
      val imageOut = port(CloudOperationDataKind.IMAGE, ModelModality.IMAGE, "Image artifact")
      val audioOut = port(CloudOperationDataKind.AUDIO, ModelModality.AUDIO, "Audio artifact")
      val videoOut = port(CloudOperationDataKind.VIDEO, ModelModality.VIDEO, "Video artifact")
      val transcript = port(CloudOperationDataKind.TRANSCRIPT, ModelModality.TEXT, "Recognized or transformed speech text")
      val embedding = port(CloudOperationDataKind.EMBEDDING_VECTOR, ModelModality.EMBEDDING, "Numeric embedding vector")
      val textOut = port(CloudOperationDataKind.TEXT, ModelModality.TEXT, "Text result")
      val defs = mutableListOf<CloudOperationDefinition>()

      defs += native("text-conversation", CloudMediaDomain.TEXT, CloudCapabilityGroup.ANALYSIS,
        listOf(text), listOf(textOut), "Respond to a conversational text input.")
      defs += native("text-analysis", CloudMediaDomain.TEXT, CloudCapabilityGroup.ANALYSIS,
        listOf(text), listOf(textOut), "Analyze, classify, explain, or reason over text.")
      defs += native("text-generation", CloudMediaDomain.TEXT, CloudCapabilityGroup.GENERATION,
        listOf(text), listOf(textOut), "Generate new text content.")
      defs += native("text-embedding", CloudMediaDomain.TEXT, CloudCapabilityGroup.EMBEDDING,
        listOf(text), listOf(embedding), "Map text content to a vector representation.")

      defs += native("image-question-answering", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image, text), listOf(textOut), "Answer questions grounded in an image.")
      defs += native("image-captioning", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image), listOf(textOut), "Describe an image in natural language.")
      defs += native("image-ocr", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image), listOf(transcript), "Recognize and extract visible text from an image.")
      defs += native("image-object-detection", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image), listOf(port(CloudOperationDataKind.BOUNDING_BOXES, null, "Detected object labels and regions")),
        "Detect and localize objects in an image.")
      defs += native("image-segmentation", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image), listOf(port(CloudOperationDataKind.SEGMENTATION_MASK, null, "Pixel or instance masks")),
        "Produce semantic, instance, or panoptic image masks.")
      defs += native("image-classification", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image), listOf(json), "Assign one or more labels to an image.")
      defs += native("image-keypoint-detection", CloudMediaDomain.IMAGE, CloudCapabilityGroup.ANALYSIS,
        listOf(image), listOf(port(CloudOperationDataKind.KEYPOINTS, null, "Landmarks and keypoints")),
        "Detect landmarks or keypoints in an image.")
      defs += native("image-embedding", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EMBEDDING,
        listOf(image), listOf(embedding), "Map an image to a vector representation.")
      defs += native("image-generation", CloudMediaDomain.IMAGE, CloudCapabilityGroup.GENERATION,
        listOf(text, json), listOf(imageOut), "Generate an image from a prompt and optional parameters.")
      defs += native("image-variation", CloudMediaDomain.IMAGE, CloudCapabilityGroup.GENERATION,
        listOf(image, text, json), listOf(imageOut), "Generate a variation conditioned on a reference image.")
      defs += native("image-editing", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, text, json), listOf(imageOut), "Edit an image according to an instruction.")
      defs += native("image-inpainting", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, json), listOf(imageOut), "Fill or replace selected image regions.")
      defs += native("image-outpainting", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, json), listOf(imageOut), "Extend an image beyond its original canvas.")
      defs += native("image-background-removal", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image), listOf(imageOut), "Remove or isolate an image background.")
      defs += native("image-upscaling", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, json), listOf(imageOut), "Increase image resolution.")
      defs += native("image-restoration", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, json), listOf(imageOut), "Restore degraded, noisy, or damaged image content.")
      defs += native("image-style-transfer", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, text, json), listOf(imageOut), "Transform image appearance using a requested style.")

      defs += native("audio-transcription", CloudMediaDomain.AUDIO, CloudCapabilityGroup.ANALYSIS,
        listOf(audio), listOf(transcript), "Convert speech in audio into text.")
      defs += native("audio-translation", CloudMediaDomain.AUDIO, CloudCapabilityGroup.ANALYSIS,
        listOf(audio, json), listOf(transcript), "Translate spoken audio into a target language.")
      defs += native("audio-speech-understanding", CloudMediaDomain.AUDIO, CloudCapabilityGroup.ANALYSIS,
        listOf(audio, text), listOf(textOut), "Answer questions or infer meaning from audio.")
      defs += native("audio-speaker-diarization", CloudMediaDomain.AUDIO, CloudCapabilityGroup.ANALYSIS,
        listOf(audio), listOf(port(CloudOperationDataKind.SPEAKER_LABELS, null, "Speaker identities and time ranges")),
        "Identify and segment distinct speakers.")
      defs += native("audio-sound-event-detection", CloudMediaDomain.AUDIO, CloudCapabilityGroup.ANALYSIS,
        listOf(audio), listOf(json), "Detect and classify non-speech sound events.")
      defs += native("audio-embedding", CloudMediaDomain.AUDIO, CloudCapabilityGroup.EMBEDDING,
        listOf(audio), listOf(embedding), "Map audio to a vector representation.")
      defs += native("audio-generation", CloudMediaDomain.AUDIO, CloudCapabilityGroup.GENERATION,
        listOf(text, json), listOf(audioOut), "Generate speech or other audio.")
      defs += native("audio-speech-synthesis", CloudMediaDomain.AUDIO, CloudCapabilityGroup.GENERATION,
        listOf(text, json), listOf(audioOut), "Synthesize spoken audio from text.")
      defs += native("audio-editing", CloudMediaDomain.AUDIO, CloudCapabilityGroup.EDITING,
        listOf(audio, text, json), listOf(audioOut), "Transform audio according to an instruction.")
      defs += native("audio-source-separation", CloudMediaDomain.AUDIO, CloudCapabilityGroup.EDITING,
        listOf(audio, json), listOf(port(CloudOperationDataKind.AUDIO_STEMS, ModelModality.AUDIO, "Separated audio stems", CloudOperationCardinality.MULTIPLE)),
        "Separate an audio mixture into component sources.")
      defs += native("audio-noise-reduction", CloudMediaDomain.AUDIO, CloudCapabilityGroup.EDITING,
        listOf(audio, json), listOf(audioOut), "Reduce noise while preserving desired audio.")
      defs += native("audio-music-generation", CloudMediaDomain.AUDIO, CloudCapabilityGroup.GENERATION,
        listOf(text, json), listOf(audioOut), "Generate music from a prompt.")

      defs += native("video-understanding", CloudMediaDomain.VIDEO, CloudCapabilityGroup.ANALYSIS,
        listOf(video, text), listOf(textOut), "Answer questions or reason about video content.")
      defs += native("video-summarization", CloudMediaDomain.VIDEO, CloudCapabilityGroup.ANALYSIS,
        listOf(video), listOf(textOut), "Summarize a video and its key events.")
      defs += native("video-scene-detection", CloudMediaDomain.VIDEO, CloudCapabilityGroup.ANALYSIS,
        listOf(video), listOf(port(CloudOperationDataKind.TIMECODES, null, "Scene boundary timecodes")),
        "Detect scene changes and boundaries.")
      defs += native("video-object-tracking", CloudMediaDomain.VIDEO, CloudCapabilityGroup.ANALYSIS,
        listOf(video), listOf(port(CloudOperationDataKind.BOUNDING_BOXES, null, "Tracked object regions over time")),
        "Track selected objects across video frames.")
      defs += native("video-frame-extraction", CloudMediaDomain.VIDEO, CloudCapabilityGroup.ANALYSIS,
        listOf(video, json), listOf(port(CloudOperationDataKind.VIDEO_FRAMES, ModelModality.IMAGE, "Selected video frames", CloudOperationCardinality.MULTIPLE)),
        "Extract frames using requested time or sampling rules.")
      defs += native("video-transcription", CloudMediaDomain.VIDEO, CloudCapabilityGroup.ANALYSIS,
        listOf(video), listOf(transcript), "Transcribe speech contained in a video.")
      defs += native("video-generation", CloudMediaDomain.VIDEO, CloudCapabilityGroup.GENERATION,
        listOf(text, json), listOf(videoOut), "Generate a video from a prompt and optional parameters.")
      defs += native("video-editing", CloudMediaDomain.VIDEO, CloudCapabilityGroup.EDITING,
        listOf(video, text, json), listOf(videoOut), "Edit video content according to an instruction.")
      defs += native("video-interpolation", CloudMediaDomain.VIDEO, CloudCapabilityGroup.EDITING,
        listOf(video, json), listOf(videoOut), "Generate intermediate frames or smooth motion.")
      defs += native("video-upscaling", CloudMediaDomain.VIDEO, CloudCapabilityGroup.EDITING,
        listOf(video, json), listOf(videoOut), "Increase video resolution.")
      defs += native("video-embedding", CloudMediaDomain.VIDEO, CloudCapabilityGroup.EMBEDDING,
        listOf(video), listOf(embedding), "Map video content to a vector representation.")

      defs += native("document-understanding", CloudMediaDomain.DOCUMENT, CloudCapabilityGroup.ANALYSIS,
        listOf(document, text), listOf(textOut), "Answer questions or reason about document content.")
      defs += native("document-ocr", CloudMediaDomain.DOCUMENT, CloudCapabilityGroup.ANALYSIS,
        listOf(document), listOf(transcript), "Extract text from scanned or digital documents.")
      defs += native("document-layout-analysis", CloudMediaDomain.DOCUMENT, CloudCapabilityGroup.ANALYSIS,
        listOf(document), listOf(json), "Identify document regions, reading order, and structure.")
      defs += native("document-embedding", CloudMediaDomain.DOCUMENT, CloudCapabilityGroup.EMBEDDING,
        listOf(document), listOf(embedding), "Map document content to a vector representation.")

      val threeD = port(CloudOperationDataKind.THREE_D_MESH, null, "3D geometry or mesh")
      val pointCloud = port(CloudOperationDataKind.POINT_CLOUD, null, "3D point cloud")
      defs += native("3d-generation", CloudMediaDomain.THREE_D, CloudCapabilityGroup.GENERATION,
        listOf(text, json), listOf(threeD), "Generate 3D geometry from prompts or parameters.")
      defs += native("3d-understanding", CloudMediaDomain.THREE_D, CloudCapabilityGroup.ANALYSIS,
        listOf(threeD, text), listOf(textOut), "Analyze or answer questions about 3D content.")
      defs += native("3d-reconstruction", CloudMediaDomain.THREE_D, CloudCapabilityGroup.GENERATION,
        listOf(image, json), listOf(threeD), "Reconstruct 3D geometry from visual inputs.")
      defs += native("3d-point-cloud-processing", CloudMediaDomain.THREE_D, CloudCapabilityGroup.EDITING,
        listOf(pointCloud, json), listOf(pointCloud), "Transform, filter, or register point clouds.")

      val pose = port(CloudOperationDataKind.POSE, null, "Pose or motion representation")
      val scene = port(CloudOperationDataKind.SPATIAL_SCENE, null, "Spatial scene representation")
      defs += native("spatial-pose-estimation", CloudMediaDomain.SPATIAL, CloudCapabilityGroup.ANALYSIS,
        listOf(image, video), listOf(pose), "Estimate pose or motion in image/video inputs.")
      defs += native("spatial-scene-understanding", CloudMediaDomain.SPATIAL, CloudCapabilityGroup.ANALYSIS,
        listOf(image, video), listOf(scene), "Infer spatial structure and relationships.")
      defs += native("spatial-mapping", CloudMediaDomain.SPATIAL, CloudCapabilityGroup.GENERATION,
        listOf(image, video), listOf(scene), "Build a spatial map from visual observations.")

      // Gallery tools are explicit operations too; they are not misrepresented as model-native APIs.
      defs += tool("gallery-file-metadata", CloudMediaDomain.DOCUMENT, CloudCapabilityGroup.ANALYSIS,
        listOf(document), listOf(json), "Read supported metadata from a user-provided document.")
      defs += tool("gallery-media-transform", CloudMediaDomain.IMAGE, CloudCapabilityGroup.EDITING,
        listOf(image, json), listOf(imageOut), "Invoke a Gallery-hosted media transformation tool.")

      return defs
    }
  }
}
