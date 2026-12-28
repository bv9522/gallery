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

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class CloudFileTransportTest {
  @Before
  fun installPassingValidationEvidenceForTests() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidenceAfterTests() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  @Test
  fun geminiResumableUploadStreamsAndReturnsActiveFileReference() = runBlocking {
    val requests = mutableListOf<Triple<String, String?, String?>>()
    val engine = MockEngine { request ->
      requests += Triple(request.url.encodedPath, request.headers["X-Goog-Upload-Command"], request.headers["X-Goog-Upload-Offset"])
      when (request.url.encodedPath) {
        "/upload/v1beta/files" -> respond(
          "",
          HttpStatusCode.OK,
          headersOf("X-Goog-Upload-URL" to listOf(
            "https://generativelanguage.googleapis.com/upload-session/test",
          )),
        )
        "/upload-session/test" -> respond(
          """{"file":{"name":"files/video-123","uri":"https://generativelanguage.googleapis.com/v1beta/files/video-123","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE"}}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
        else -> error("Unexpected Gemini Files API request: ${request.url}")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = GeminiCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val progress = mutableListOf<CloudFileTransferProgress>()
      val file = transport.upload(
        CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
          ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
        },
      ) { progress += it }

      assertEquals(CloudProvider.GEMINI_DEVELOPER, file.provider)
      assertEquals("files/video-123", file.id)
      assertEquals(CloudRemoteFileState.ACTIVE, file.state)
      assertTrue(file.readyForProviderUse)
      assertTrue(transport.constraints.capabilities.directModelInputReference)
      assertEquals(2, requests.size)
      assertEquals("start", requests[0].second)
      assertEquals("0", requests[1].third)
      assertEquals("upload, finalize", requests[1].second)
      assertEquals(5L, progress.last().bytesTransferred)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterUploadUsesMultipartAndDoesNotInventProviderUriOrExpiry() = runBlocking {
    var authorization: String? = null
    var contentType: String? = null
    val engine = MockEngine { request ->
      authorization = request.headers[HttpHeaders.Authorization]
      contentType = (request.body as io.ktor.http.content.OutgoingContent).contentType?.toString()
      // MockEngine exposes streaming request bodies without consuming them. Consume the
      // WriteChannelContent explicitly so the test exercises multipart streaming and progress.
      (request.body as io.ktor.http.content.OutgoingContent.WriteChannelContent).writeTo(
        io.ktor.utils.io.ByteChannel(autoFlush = true),
      )
      respond(
        """{"id":"or_file_abc123","type":"file","filename":"clip.mp4","mime_type":"video/mp4","size_bytes":5,"created_at":"2026-12-27T12:00:00Z","downloadable":false}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    }
    val client = HttpClient(engine)
    try {
      val transport = OpenRouterCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val progress = mutableListOf<CloudFileTransferProgress>()
      val file = transport.upload(
        CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
          ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
        },
      ) { progress += it }

      assertEquals(5L, progress.last().bytesTransferred)
      assertEquals("Bearer openrouter-test-key", authorization)
      assertTrue(contentType.orEmpty().startsWith("multipart/form-data; boundary="))
      assertEquals("or_file_abc123", file.id)
      assertEquals(CloudRemoteFileState.ACTIVE, file.state)
      assertNull(file.uri)
      assertNull(file.expiresAtEpochMillis)
      assertTrue(file.readyForProviderUse)
      assertTrue(transport.constraints.capabilities.hostedContainerReference)
      assertTrue(!transport.constraints.capabilities.directModelInputReference)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiResumesFromProviderReportedOffsetAfterInterruptedChunk() = runBlocking {
    var uploadAttempts = 0
    var streamOpens = 0
    val offsets = mutableListOf<String?>()
    val engine = MockEngine { request ->
      when (request.headers["X-Goog-Upload-Command"]) {
        "start" -> respond(
          "",
          HttpStatusCode.OK,
          headersOf("X-Goog-Upload-URL" to listOf(
            "https://generativelanguage.googleapis.com/upload-session/resume",
          )),
        )
        "query" -> respond(
          "",
          HttpStatusCode.OK,
          headersOf(
            "X-Goog-Upload-Status" to listOf("active"),
            "X-Goog-Upload-Size-Received" to listOf("2"),
          ),
        )
        "upload, finalize" -> {
          offsets += request.headers["X-Goog-Upload-Offset"]
          uploadAttempts++
          if (uploadAttempts == 1) throw IOException("Simulated interrupted upload.")
          respond(
            """{"file":{"name":"files/resumed-video","uri":"https://generativelanguage.googleapis.com/v1beta/files/resumed-video","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE"}}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType to listOf("application/json")),
          )
        }
        else -> error("Unexpected Gemini resumable upload command: ${request.headers["X-Goog-Upload-Command"]}")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = GeminiCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val file = transport.upload(
        CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
          streamOpens++
          ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
        },
      )

      assertEquals("files/resumed-video", file.id)
      assertEquals(2, uploadAttempts)
      assertEquals(2, streamOpens)
      assertEquals(listOf("0", "2"), offsets)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiWaitsForProcessingFileToBecomeActive() = runBlocking {
    val metadataReads = mutableListOf<String>()
    val engine = MockEngine { request ->
      when (request.url.encodedPath) {
        "/upload/v1beta/files" -> respond(
          "",
          HttpStatusCode.OK,
          headersOf("X-Goog-Upload-URL" to listOf(
            "https://generativelanguage.googleapis.com/upload-session/processing",
          )),
        )
        "/upload-session/processing" -> respond(
          """{"file":{"name":"files/processing-video","uri":"https://generativelanguage.googleapis.com/v1beta/files/processing-video","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"PROCESSING"}}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
        "/v1beta/files/processing-video" -> {
          metadataReads += request.url.encodedPath
          respond(
            """{"name":"files/processing-video","uri":"https://generativelanguage.googleapis.com/v1beta/files/processing-video","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE","expirationTime":"2026-12-29T12:00:00Z"}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType to listOf("application/json")),
          )
        }
        else -> error("Unexpected Gemini processing request: ${request.url}")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = GeminiCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val file = transport.upload(
        CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
          ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
        },
      )
      assertEquals(CloudRemoteFileState.ACTIVE, file.state)
      assertEquals(CloudRemoteFileOwnership.GALLERY_MANAGED, file.ownership)
      assertEquals(listOf("/v1beta/files/processing-video"), metadataReads)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiRecoversFileMetadataWhenFinalizeResponseIsLost() = runBlocking {
    val commands = mutableListOf<String?>()
    val engine = MockEngine { request ->
      val command = request.headers["X-Goog-Upload-Command"]
      commands += command
      when (command) {
        "start" -> respond(
          "",
          HttpStatusCode.OK,
          headersOf("X-Goog-Upload-URL" to listOf(
            "https://generativelanguage.googleapis.com/upload-session/finalized",
          )),
        )
        "upload, finalize" -> throw IOException("Response lost after provider finalization.")
        "query" -> respond(
          """{"file":{"name":"files/finalized-video","uri":"https://generativelanguage.googleapis.com/v1beta/files/finalized-video","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE"}}""",
          HttpStatusCode.OK,
          headersOf(
            "X-Goog-Upload-Status" to listOf("final"),
            HttpHeaders.ContentType to listOf("application/json"),
          ),
        )
        else -> error("Unexpected Gemini command: $command")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = GeminiCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val file = transport.upload(
        CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
          ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
        },
      )
      assertEquals("files/finalized-video", file.id)
      assertEquals(listOf("start", "upload, finalize", "query"), commands)
      assertEquals(CloudRemoteFileOwnership.GALLERY_MANAGED, file.ownership)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiCancellationAfterFinalizeCleansUpCreatedRemoteFile() = runBlocking {
    val commands = mutableListOf<String?>()
    val paths = mutableListOf<String>()
    val engine = MockEngine { request ->
      paths += request.url.encodedPath
      val command = request.headers["X-Goog-Upload-Command"]
      commands += command
      when (command) {
        "start" -> respond(
          "",
          HttpStatusCode.OK,
          headersOf("X-Goog-Upload-URL" to listOf(
            "https://generativelanguage.googleapis.com/upload-session/cancel",
          )),
        )
        "upload, finalize" -> respond(
          """{"file":{"name":"files/cancelled-video","uri":"https://generativelanguage.googleapis.com/v1beta/files/cancelled-video","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE"}}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
        "query" -> respond(
          """{"file":{"name":"files/cancelled-video","uri":"https://generativelanguage.googleapis.com/v1beta/files/cancelled-video","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE"}}""",
          HttpStatusCode.OK,
          headersOf(
            "X-Goog-Upload-Status" to listOf("final"),
            HttpHeaders.ContentType to listOf("application/json"),
          ),
        )
        else -> if (request.method == HttpMethod.Delete) respond("", HttpStatusCode.NoContent)
          else error("Unexpected Gemini cleanup request: $command")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = GeminiCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val failure = runCatching {
        transport.upload(
          CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
            ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
          },
        ) { throw CancellationException("Cancel after finalization.") }
      }.exceptionOrNull()
      assertTrue(failure is CancellationException)
      assertTrue(commands.contains("query"))
      assertTrue(paths.contains("/v1beta/files/cancelled-video"))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterInterruptedMultipartUploadIsNotAutomaticallyReplayed() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      throw IOException("Simulated interrupted multipart upload.")
    })
    try {
      val transport = OpenRouterCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val failure = runCatching {
        transport.upload(
          CloudFileUploadSource("clip.mp4", "video/mp4", 5L) {
            ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
          },
        )
      }.exceptionOrNull()
      assertTrue(failure is IOException)
      assertEquals(1, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiRetrieveAndDeleteUseCanonicalFilesResourcePath() = runBlocking {
    val paths = mutableListOf<String>()
    val engine = MockEngine { request ->
      paths += request.url.encodedPath
      when (request.method) {
        HttpMethod.Get -> respond(
          """{"name":"files/video-123","uri":"https://generativelanguage.googleapis.com/v1beta/files/video-123","displayName":"clip.mp4","mimeType":"video/mp4","sizeBytes":"5","state":"ACTIVE","createTime":"2026-12-27T12:00:00Z","expirationTime":"2026-12-29T12:00:00Z"}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
        HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
        else -> error("Unexpected Gemini Files API method: ${request.method}")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = GeminiCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val file = transport.retrieve("files/video-123")
      assertEquals(CloudRemoteFileOwnership.EXTERNAL, file.ownership)
      assertTrue(runCatching { transport.delete(file) }.isFailure)
      assertEquals(listOf("/v1beta/files/video-123"), paths)
      val ownedFile = file.copy(ownership = CloudRemoteFileOwnership.GALLERY_MANAGED)
      transport.delete(ownedFile)
      assertEquals("files/video-123", file.id)
      assertTrue(file.expiresAtEpochMillis != null)
      assertEquals(
        listOf("/v1beta/files/video-123", "/v1beta/files/video-123"),
        paths,
      )
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterRetrieveAndDeleteUseWorkspaceFileId() = runBlocking {
    val paths = mutableListOf<String>()
    val engine = MockEngine { request ->
      paths += request.url.encodedPath
      when (request.method) {
        HttpMethod.Get -> respond(
          """{"id":"or_file_abc123","type":"file","filename":"clip.mp4","mime_type":"video/mp4","size_bytes":5,"created_at":"2026-12-27T12:00:00Z","downloadable":false}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
        HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
        else -> error("Unexpected OpenRouter Files API method: ${request.method}")
      }
    }
    val client = HttpClient(engine)
    try {
      val transport = OpenRouterCloudFileTransport(
        client,
        FakeFileCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val file = transport.retrieve("or_file_abc123")
      assertEquals(CloudRemoteFileOwnership.EXTERNAL, file.ownership)
      assertTrue(runCatching { transport.delete(file) }.isFailure)
      assertEquals(listOf("/api/v1/files/or_file_abc123"), paths)
      val ownedFile = file.copy(ownership = CloudRemoteFileOwnership.GALLERY_MANAGED)
      transport.delete(ownedFile)
      assertEquals("or_file_abc123", file.id)
      assertEquals(
        listOf("/api/v1/files/or_file_abc123", "/api/v1/files/or_file_abc123"),
        paths,
      )
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiInferenceMessageUsesRemoteFileUriWithoutInliningBytes() {
    val file = CloudRemoteFileReference(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "files/video-123",
      uri = "https://generativelanguage.googleapis.com/v1beta/files/video-123",
      displayName = "clip.mp4",
      mimeType = "video/mp4",
      sizeBytes = 512L * 1024L * 1024L,
      state = CloudRemoteFileState.ACTIVE,
    )
    val payload = geminiContents(
      listOf(CloudChatMessage(
        role = CloudMessageRole.USER,
        content = "Summarize this video.",
        remoteFileReferences = listOf(file),
      )),
      "gemini-test",
    ).toString()

    assertTrue(payload.contains("\"fileData\":"))
    assertTrue(payload.contains("\"fileUri\":\"https://generativelanguage.googleapis.com/v1beta/files/video-123\""))
    assertTrue(payload.contains("\"mimeType\":\"video/mp4\""))
    assertTrue(!payload.contains("\"inlineData\":"))
  }

  @Test
  fun registrySelectsExactlyOneTransportForEachProvider() {
    val gemini = object : CloudFileTransport {
      override val provider = CloudProvider.GEMINI_DEVELOPER
      override val constraints = GEMINI_FILE_CONSTRAINTS
      override val route = CloudFileTransportRoute(
        provider = provider,
        uploadEndpoint = "https://generativelanguage.googleapis.com/upload/v1beta/files",
        metadataEndpoint = "https://generativelanguage.googleapis.com/v1beta/files",
        deleteEndpoint = "https://generativelanguage.googleapis.com/v1beta/files",
        uploadMethod = "POST",
        metadataMethod = "GET",
        deleteMethod = "DELETE",
        uploadProtocol = CloudFileUploadProtocol.RESUMABLE_CHUNKS,
        authenticationHeader = "x-goog-api-key",
      )
      override suspend fun upload(source: CloudFileUploadSource, onProgress: (CloudFileTransferProgress) -> Unit) =
        error("Not used by registry test")
      override suspend fun retrieve(fileId: String) = error("Not used by registry test")
      override suspend fun delete(file: CloudRemoteFileReference) = Unit
    }
    val openRouter = object : CloudFileTransport {
      override val provider = CloudProvider.OPENROUTER
      override val constraints = OPENROUTER_FILE_CONSTRAINTS
      override val route = CloudFileTransportRoute(
        provider = provider,
        uploadEndpoint = "https://openrouter.ai/api/v1/files",
        metadataEndpoint = "https://openrouter.ai/api/v1/files",
        deleteEndpoint = "https://openrouter.ai/api/v1/files",
        uploadMethod = "POST",
        metadataMethod = "GET",
        deleteMethod = "DELETE",
        uploadProtocol = CloudFileUploadProtocol.SINGLE_REQUEST_MULTIPART,
        authenticationHeader = "Authorization",
      )
      override suspend fun upload(source: CloudFileUploadSource, onProgress: (CloudFileTransferProgress) -> Unit) =
        error("Not used by registry test")
      override suspend fun retrieve(fileId: String) = error("Not used by registry test")
      override suspend fun delete(file: CloudRemoteFileReference) = Unit
    }
    val registry = CloudFileTransportRegistry(listOf(gemini, openRouter))
    assertNotNull(registry.transport(CloudProvider.GEMINI_DEVELOPER))
    assertNotNull(registry.transport(CloudProvider.OPENROUTER))
    assertEquals(2, registry.all().size)
    assertEquals(CloudFileUploadProtocol.RESUMABLE_CHUNKS,
      registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.uploadProtocol)
    assertEquals(CloudFileUploadProtocol.SINGLE_REQUEST_MULTIPART,
      registry.transport(CloudProvider.OPENROUTER)?.route?.uploadProtocol)
    assertEquals("POST", registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.uploadMethod)
    assertEquals("GET", registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.metadataMethod)
    assertEquals("DELETE", registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.deleteMethod)
    assertEquals("x-goog-api-key", registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.authenticationHeader)
    assertEquals("Authorization", registry.transport(CloudProvider.OPENROUTER)?.route?.authenticationHeader)
    assertEquals(
      "https://generativelanguage.googleapis.com/upload/v1beta/files",
      registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.uploadEndpoint,
    )
    assertEquals(
      "https://generativelanguage.googleapis.com/v1beta/files",
      registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.metadataEndpoint,
    )
    assertEquals(
      "https://generativelanguage.googleapis.com/v1beta/files",
      registry.transport(CloudProvider.GEMINI_DEVELOPER)?.route?.deleteEndpoint,
    )
    assertEquals(
      "https://openrouter.ai/api/v1/files",
      registry.transport(CloudProvider.OPENROUTER)?.route?.uploadEndpoint,
    )
    assertEquals(
      "https://openrouter.ai/api/v1/files",
      registry.transport(CloudProvider.OPENROUTER)?.route?.metadataEndpoint,
    )
    assertEquals(
      "https://openrouter.ai/api/v1/files",
      registry.transport(CloudProvider.OPENROUTER)?.route?.deleteEndpoint,
    )
  }

  private class FakeFileCredentialStore(
    private val keys: Map<CloudProvider, String>,
  ) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = keys[provider]
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
