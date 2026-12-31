/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.google.jetpackcamera.di

import android.content.Context
import com.google.jetpackcamera.core.common.FilePathGenerator
import com.google.jetpackcamera.data.camera.CameraLaunchConfigProvider
import com.google.jetpackcamera.data.media.LocalMediaRepository
import com.google.jetpackcamera.data.media.MediaRepository
import com.google.jetpackcamera.data.media.mediaGeneration
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.ActivityRetainedLifecycle
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Provider
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher

/**
 * Dagger [Module] for Media dependencies.
 */
@Module
@InstallIn(SingletonComponent::class)
internal object MediaModule {

    @Provides
    @Singleton
    fun provideLocalMediaRepository(
        @ApplicationContext context: Context,
        @IODispatcher ioDispatcher: CoroutineDispatcher,
        filePathGenerator: FilePathGenerator
    ): LocalMediaRepository {
        return LocalMediaRepository(context, ioDispatcher, filePathGenerator)
    }
}

/**
 * FilmMaster: gives each camera screen its [MediaRepository]. The one over the lock screen gets its
 * own, which knows only the shots taken since it opened.
 */
@Module
@InstallIn(ActivityRetainedComponent::class)
internal object SessionMediaModule {

    @Provides
    @ActivityRetainedScoped
    fun provideSessionMediaRepository(
        everything: Provider<LocalMediaRepository>,
        launchConfig: CameraLaunchConfigProvider,
        lifecycle: ActivityRetainedLifecycle,
        @ApplicationContext context: Context,
        @IODispatcher ioDispatcher: CoroutineDispatcher,
        filePathGenerator: FilePathGenerator
    ): MediaRepository {
        if (!launchConfig.config.value.overLockScreen) return everything.get()
        val session = LocalMediaRepository(
            context,
            ioDispatcher,
            filePathGenerator,
            hideUpTo = mediaGeneration(context)
        )
        lifecycle.addOnClearedListener { session.close() }
        return session
    }
}
