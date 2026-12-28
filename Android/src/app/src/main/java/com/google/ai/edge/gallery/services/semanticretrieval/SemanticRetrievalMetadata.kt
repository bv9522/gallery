/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.services.semanticretrieval

/**
 * Escapes user metadata keys that collide with MediaPipe's SQLite VectorStore columns.
 *
 * Kept independent of any embedding provider or index implementation so Local and Cloud indexes
 * apply identical project metadata filtering semantics.
 */
object SemanticRetrievalMetadata {
  val SQLITE_RESERVED_METADATA_KEYS =
    setOf(
      "ROWID",
      "text",
      "embeddings",
      "record_id",
      "content_type",
      "parent_id",
      "parent_text",
      "child_ids",
      "metadata",
    )

  const val USER_METADATA_KEY_PREFIX = "_user_"

  fun encodeForStore(metadata: Map<String, String>): Map<String, String> =
    metadata.mapKeys { (key, _) ->
      if (key in SQLITE_RESERVED_METADATA_KEYS || key.startsWith(USER_METADATA_KEY_PREFIX)) {
        "$USER_METADATA_KEY_PREFIX$key"
      } else {
        key
      }
    }

  fun decodeFromStore(metadata: Map<String, String>): Map<String, String> = buildMap {
    for ((key, value) in metadata) {
      if (
        !key.startsWith(USER_METADATA_KEY_PREFIX) && "$USER_METADATA_KEY_PREFIX$key" !in metadata
      ) {
        put(key, value)
      }
    }
    for ((key, value) in metadata) {
      if (key.startsWith(USER_METADATA_KEY_PREFIX)) {
        put(key.removePrefix(USER_METADATA_KEY_PREFIX), value)
      }
    }
  }
}
