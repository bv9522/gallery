package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudEmbeddingSelectionTest {
  @Test
  fun videoMomentEligibilityRequiresFreshValidatedGeminiEmbedding2Adapter() {
    val gemini = CloudEmbeddingModelChoice(
      model = CloudModel(
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = "gemini-embedding-2",
        displayName = "Gemini Embedding 2",
      ),
      catalogSource = CloudEmbeddingCatalogSource.GEMINI_MODEL_CATALOG,
      exactModelEvidence = CloudCapabilityEvidence(
        status = CloudEvidenceStatus.VERIFIED,
        exactModelIdentity = "GEMINI_DEVELOPER:gemini-embedding-2",
        explanation = "Exact Gemini embedding model evidence.",
      ),
      galleryAdapterReady = true,
      galleryAdapterStatus = GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED,
      catalogIsStale = false,
    )
    val openRouter = gemini.copy(
      model = gemini.model.copy(
        provider = CloudProvider.OPENROUTER,
        id = "vendor/text-image-embed",
      ),
      catalogSource = CloudEmbeddingCatalogSource.OPENROUTER_EMBEDDING_CATALOG,
      exactModelEvidence = gemini.exactModelEvidence.copy(
        exactModelIdentity = "OPENROUTER:vendor/text-image-embed",
      ),
    )

    assertTrue(gemini.isVideoMomentEligible())
    assertFalse(openRouter.isVideoMomentEligible())
    assertFalse(gemini.copy(catalogIsStale = true).isVideoMomentEligible())
    assertFalse(gemini.copy(galleryAdapterReady = false).isVideoMomentEligible())
    assertFalse(gemini.copy(model = gemini.model.copy(id = "gemini-embedding-preview")).isVideoMomentEligible())
  }

  @Test
  fun geminiPickerRequiresExactModelAndEmbedContentMethod() {
    val supported = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-embedding-2",
      displayName = "Gemini Embedding 2",
      supportedGenerationMethods = setOf("embedContent"),
      generationMethodsReported = true,
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.EMBEDDING),
      ),
    )
    val unsupported = supported.copy(id = "gemini-embedding-future")
    val snapshot = CloudCatalogSnapshot(
      provider = CloudProvider.GEMINI_DEVELOPER,
      models = listOf(supported, unsupported, supported.copy(generationMethodsReported = false)),
      fetchedAtEpochMillis = 10L,
    )
    val choices = CloudEmbeddingModelProjection.fromGeminiCatalog(snapshot)
    assertEquals(listOf("gemini-embedding-2"), choices.map { it.model.id })
    assertEquals(CloudEvidenceStatus.VERIFIED, choices.single().exactModelEvidence.status)
    assertTrue(CloudCapabilityGroup.EMBEDDING in CloudOperation.EMBEDDINGS.capabilityGroups)
    assertEquals(
      CloudEvidenceStatus.VERIFIED,
      CloudOperationProjection.project(choices.single().model)
        .operationSupport[CloudOperation.EMBEDDINGS]?.modelEvidenceStatus,
    )
  }

  @Test
  fun openRouterPickerRequiresDedicatedEndpointAndExecutableTextInput() {
    fun model(id: String, endpoints: Set<String>, modalities: Set<com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality>) =
      OpenRouterEmbeddingModel(id, null, id, null, null, modalities, "0", endpoints)
    val snapshot = OpenRouterEmbeddingCatalogSnapshot(
      retrievedAtEpochMillis = 10L,
      totalCount = 4,
      models = listOf(
        model("vendor/text-embed", setOf("/api/v1/embeddings"), setOf(com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality.TEXT)),
        model("vendor/chat-only", setOf("/api/v1/chat/completions"), setOf(com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality.TEXT)),
        model("vendor/image-embed", setOf("/api/v1/embeddings"), setOf(com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality.IMAGE)),
        model("vendor/text-image-embed", setOf("/api/v1/embeddings"), setOf(
          com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality.TEXT,
          com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality.IMAGE,
        )),
      ),
    )
    val choices = CloudEmbeddingModelProjection.fromOpenRouterCatalog(snapshot)
    assertEquals(listOf("vendor/text-embed", "vendor/text-image-embed"), choices.map { it.model.id })
    val imageChoice = choices.last()
    assertEquals(CloudEmbeddingCatalogSource.OPENROUTER_EMBEDDING_CATALOG, imageChoice.catalogSource)
    assertEquals("vendor/text-image-embed", imageChoice.openRouterModel?.id)
    assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE), imageChoice.model.capabilities.inputModalities)
    assertTrue(
      imageChoice.model.operationSupport[CloudOperation.EMBEDDINGS]?.evidenceNote
        ?.contains("already-hosted HTTPS URL") == true,
    )
  }

  @Test
  fun embeddingCapabilityGroupIsIndependentAndRequiresValidatedProviderAdapters() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
    try {
      val geminiModel = CloudModel(
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = "gemini-embedding-2",
        displayName = "Gemini Embedding 2",
        supportedGenerationMethods = setOf("embedContent"),
        generationMethodsReported = true,
      )
      val gemini = CloudEmbeddingModelProjection.fromGeminiCatalog(
        CloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER, listOf(geminiModel), 100L),
      ).single()
      val openRouter = CloudEmbeddingModelProjection.fromOpenRouterCatalog(
        OpenRouterEmbeddingCatalogSnapshot(
          retrievedAtEpochMillis = 100L,
          totalCount = 1,
          models = listOf(
            OpenRouterEmbeddingModel(
              "vendor/embed", null, "Embedding", null, null,
              setOf(com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality.TEXT),
              "0", setOf("/api/v1/embeddings"),
            ),
          ),
        ),
      ).single()

      listOf(gemini, openRouter).forEach { choice ->
        assertTrue(choice.galleryAdapterReady)
        assertTrue(choice.model.supportsCapabilityGroup(CloudCapabilityGroup.EMBEDDING))
        assertTrue(choice.model.supportsGalleryOperation(CloudOperation.EMBEDDINGS))
        assertFalse(choice.model.supportsCapabilityGroup(CloudCapabilityGroup.ANALYSIS))
      }
      assertEquals(setOf(CloudCapabilityGroup.EMBEDDING), CloudOperation.EMBEDDINGS.capabilityGroups)
    } finally {
      GalleryAdapterValidationEvidence.installForTest(null)
    }
  }

  @Test
  fun embeddingSelectionRequiresIndependentCredentialAccountConsentAndCostGates() {
    val model = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "vendor/paid-embed",
      displayName = "Paid embedding",
      pricing = CloudModelPricing(PricingClass.PAID),
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.EMBEDDING),
      ),
      modelType = CloudModelType.EMBEDDING,
    )
    val choice = CloudEmbeddingModelChoice(
      model = model,
      catalogSource = CloudEmbeddingCatalogSource.OPENROUTER_EMBEDDING_CATALOG,
      exactModelEvidence = CloudCapabilityEvidence(
        CloudEvidenceStatus.VERIFIED,
        "OPENROUTER:vendor/paid-embed",
        explanation = "Exact model and endpoint are cataloged.",
      ),
      galleryAdapterReady = true,
      galleryAdapterStatus = GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED,
      catalogIsStale = false,
    )
    fun access(
      credential: CapabilitySupport = CapabilitySupport.SUPPORTED,
      account: CapabilitySupport = CapabilitySupport.SUPPORTED,
      consent: CapabilitySupport = CapabilitySupport.SUPPORTED,
      cost: Boolean = true,
    ) = CloudEmbeddingOperationAccess(credential, account, consent, cost)

    assertTrue(CloudEmbeddingSelectionResolver.resolve(choice, access()) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(CloudEmbeddingSelectionResolver.resolve(choice, access(credential = CapabilitySupport.UNKNOWN)) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(CloudEmbeddingSelectionResolver.resolve(choice, access(account = CapabilitySupport.UNKNOWN)) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(CloudEmbeddingSelectionResolver.resolve(choice, access(consent = CapabilitySupport.UNKNOWN)) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(CloudEmbeddingSelectionResolver.resolve(choice, access(cost = false)) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(CloudEmbeddingSelectionResolver.resolve(choice.copy(galleryAdapterReady = false), access()) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(CloudEmbeddingSelectionResolver.resolve(choice.copy(catalogIsStale = true), access()) is CloudEmbeddingSelectionResolution.Resolved)
    assertFalse(
      CloudEmbeddingSelectionResolver.resolve(
        choice.copy(model = model.copy(capabilities = CloudModelCapabilities(
          inputModalities = emptySet(),
          outputModalities = setOf(ModelModality.EMBEDDING),
        ))),
        access(),
      ) is CloudEmbeddingSelectionResolution.Resolved,
    )
  }
}
