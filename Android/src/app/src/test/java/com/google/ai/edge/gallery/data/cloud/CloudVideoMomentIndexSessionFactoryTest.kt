package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingProvider
import com.google.ai.edge.gallery.services.semanticretrieval.SemanticRetrievalResult
import com.google.ai.edge.gallery.services.semanticretrieval.VideoMomentIndex
import com.google.ai.edge.gallery.services.semanticretrieval.VideoMomentIndexCreator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CloudVideoMomentIndexSessionFactoryTest {
  private class FakeCredentials : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String = "test-key"
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }

  private class FakeIndex : VideoMomentIndex {
    private val ids = MutableStateFlow<Set<String>>(emptySet())
    var closed = false
      private set

    override val indexedIds: StateFlow<Set<String>> = ids
    override suspend fun fetchRecordIdentifiers(): Set<String> = ids.value
    override suspend fun addMultimodalRecord(
      id: String,
      parts: List<com.google.ai.edge.gallery.services.semanticretrieval.EmbedPart>,
      metadata: Map<String, String>,
    ) {
      ids.value = ids.value + id
    }
    override suspend fun deleteRecordsWithIdPrefix(idPrefix: String): Int {
      val matches = ids.value.filter { it.startsWith(idPrefix) }.toSet()
      ids.value = ids.value - matches
      return matches.size
    }
    override suspend fun retrieveEntities(
      queryText: String,
      metadataFilter: Map<String, String>,
      limit: Int,
    ): List<SemanticRetrievalResult> = emptyList()
    override fun supportsImageEmbedding(): Boolean = true
    override fun maxImagesPerEmbeddingItem(): Int? = 6
    override fun supportsAudioEmbedding(): Boolean = true
    override fun close() {
      closed = true
    }
  }

  private lateinit var httpClient: HttpClient
  private lateinit var credentials: FakeCredentials
  private var accountChecks = 0
  private var createdProvider: EmbeddingProvider? = null
  private lateinit var fakeIndex: FakeIndex

  @Before
  fun setUp() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
    httpClient = HttpClient(MockEngine { error("No embedding request is allowed during session creation.") })
    credentials = FakeCredentials()
    accountChecks = 0
    createdProvider = null
    fakeIndex = FakeIndex()
  }

  @After
  fun tearDown() {
    httpClient.close()
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  private fun factory(indexCreator: VideoMomentIndexCreator = VideoMomentIndexCreator { provider ->
    createdProvider = provider
    fakeIndex
  }): CloudVideoMomentIndexSessionFactory {
    val checker = object : CloudRuntimeAccountEligibilityChecker {
      override suspend fun check(
        provider: CloudProvider,
        exactModelId: String,
        apiKey: String,
      ): CapabilitySupport {
        accountChecks++
        return CapabilitySupport.SUPPORTED
      }

      override suspend fun check(
        provider: CloudProvider,
        exactModelId: String,
        apiKey: String,
        operation: CloudOperation,
      ): CapabilitySupport {
        assertEquals(CloudOperation.EMBEDDINGS, operation)
        return check(provider, exactModelId, apiKey)
      }
    }
    return CloudVideoMomentIndexSessionFactory(
      credentials = credentials,
      accountChecker = checker,
      geminiFactory = GeminiEmbeddingProviderFactory(httpClient, credentials),
      openRouterFactory = OpenRouterEmbeddingProviderFactory(httpClient, credentials),
      indexCreator = indexCreator,
    )
  }

  private fun geminiChoice(): CloudEmbeddingModelChoice {
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-embedding-2",
      displayName = "Gemini Embedding 2",
      supportedGenerationMethods = setOf("embedContent"),
      generationMethodsReported = true,
    )
    return CloudEmbeddingModelProjection.fromGeminiCatalog(
      CloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER, listOf(model), 100L),
    ).single()
  }

  private fun openRouterChoice(): CloudEmbeddingModelChoice {
    val model = OpenRouterEmbeddingModel(
      id = "vendor/text-image-embed",
      canonicalSlug = null,
      name = "Text and image embedding",
      description = null,
      contextLength = null,
      galleryExecutableInputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
      promptPricePerToken = "0",
      endpointPaths = setOf("/api/v1/embeddings"),
    )
    return CloudEmbeddingModelProjection.fromOpenRouterCatalog(
      OpenRouterEmbeddingCatalogSnapshot(100L, 1, listOf(model)),
    ).single()
  }

  @Test
  fun geminiSessionRequiresConsentAndCostAcknowledgementBeforeAccountCheck() = kotlinx.coroutines.runBlocking {
    val sessionFactory = factory()
    val noConsent = sessionFactory.create(
      geminiChoice(),
      CloudVideoMomentAuthorization(
        mediaTransmissionConsented = false,
        paidOrUnknownCostAcknowledged = true,
      ),
    )
    assertTrue(noConsent is CloudVideoMomentIndexSessionResult.Rejected)
    assertEquals(0, accountChecks)
    assertTrue(createdProvider == null)

    val noCostAcknowledgement = sessionFactory.create(
      geminiChoice(),
      CloudVideoMomentAuthorization(
        mediaTransmissionConsented = true,
        paidOrUnknownCostAcknowledged = false,
      ),
    )
    assertTrue(noCostAcknowledgement is CloudVideoMomentIndexSessionResult.Rejected)
    assertEquals(0, accountChecks)
    assertTrue(createdProvider == null)
  }

  @Test
  fun geminiSessionCreatesProviderNeutralIndexOnlyAfterPreflight() = kotlinx.coroutines.runBlocking {
    val result = factory().create(
      geminiChoice(),
      CloudVideoMomentAuthorization(
        mediaTransmissionConsented = true,
        paidOrUnknownCostAcknowledged = true,
      ),
    )
    assertTrue(result is CloudVideoMomentIndexSessionResult.Ready)
    val ready = result as CloudVideoMomentIndexSessionResult.Ready
    assertEquals("GEMINI_DEVELOPER:gemini-embedding-2", ready.session.modelIdentity)
    assertEquals(1, accountChecks)
    assertTrue(createdProvider != null)
    assertTrue(EmbeddingModality.IMAGE in checkNotNull(createdProvider).capabilities.inputModalities)
    ready.session.close()
    assertTrue(fakeIndex.closed)
  }

  @Test
  fun openRouterRemoteImageSupportCannotCreateLocalFrameIndex() = kotlinx.coroutines.runBlocking {
    var indexCreatorCalls = 0
    val result = factory(VideoMomentIndexCreator { provider ->
      indexCreatorCalls++
      createdProvider = provider
      fakeIndex
    }).create(
      openRouterChoice(),
      CloudVideoMomentAuthorization(
        mediaTransmissionConsented = true,
        paidOrUnknownCostAcknowledged = false,
      ),
    )
    assertTrue(result is CloudVideoMomentIndexSessionResult.Rejected)
    val rejected = result as CloudVideoMomentIndexSessionResult.Rejected
    assertTrue(rejected.explanation.contains("locally extracted Video Moment frames"))
    assertEquals(1, accountChecks)
    assertEquals(0, indexCreatorCalls)
    assertFalse(fakeIndex.closed)
  }
}
