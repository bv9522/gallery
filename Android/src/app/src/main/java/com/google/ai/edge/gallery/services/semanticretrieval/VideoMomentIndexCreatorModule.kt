/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.services.semanticretrieval

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class VideoMomentIndexCreatorModule {
  @Binds
  abstract fun bindVideoMomentIndexCreator(
    factory: VideoMomentIndexFactory,
  ): VideoMomentIndexCreator
}
