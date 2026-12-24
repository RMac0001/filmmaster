/*
 * Copyright (C) 2026 Roger MacRae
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

import com.google.jetpackcamera.core.camera.motion.MotionSubModeProvider
import com.google.jetpackcamera.core.camera.panorama.PanoramaSubModeKey
import com.google.jetpackcamera.core.camera.panorama.PanoramaSubModeProvider
import com.google.jetpackcamera.core.camera.motion.MotionSubModeKey
import com.google.jetpackcamera.core.camera.scan.ScanSubModeKey
import com.google.jetpackcamera.core.camera.portrait.PortraitSubModeKey
import com.google.jetpackcamera.core.camera.portrait.PortraitSubModeProvider
import com.google.jetpackcamera.core.camera.scan.ScanSubModeProvider
import com.google.jetpackcamera.core.camera.timelapse.TimeLapseSubModeProvider
import com.google.jetpackcamera.core.camera.timelapse.TimeLapseSubModeKey
import com.google.jetpackcamera.core.camera.slowmo.SlowMotionSubModeKey
import com.google.jetpackcamera.core.camera.slowmo.SlowMotionSubModeProvider
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeProvider
import com.google.jetpackcamera.core.camera.widescreen.WidescreenSubModeKey
import com.google.jetpackcamera.core.camera.widescreen.WidescreenSubModeProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.util.AbstractMap
import javax.inject.Provider

/** FilmMaster's own capture modes for the mode strip (Phase 3 motion modes, Phase 4 Scan). */
@Module
@InstallIn(SingletonComponent::class)
internal object FilmMasterModesModule {
    @Provides
    @IntoSet
    fun provideSlowMotionEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            SlowMotionSubModeKey,
            Provider { SlowMotionSubModeProvider() }
        )

    @Provides
    @IntoSet
    fun provideMotionEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            MotionSubModeKey,
            Provider { MotionSubModeProvider() }
        )

    @Provides
    @IntoSet
    fun providePanoramaEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            PanoramaSubModeKey,
            Provider { PanoramaSubModeProvider() }
        )

    @Provides
    @IntoSet
    fun provideTimeLapseEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            TimeLapseSubModeKey,
            Provider { TimeLapseSubModeProvider() }
        )

    @Provides
    @IntoSet
    fun providePortraitEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            PortraitSubModeKey,
            Provider { PortraitSubModeProvider() }
        )

    @Provides
    @IntoSet
    fun provideWidescreenEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            WidescreenSubModeKey,
            Provider { WidescreenSubModeProvider() }
        )

    @Provides
    @IntoSet
    fun provideScanEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > =
        AbstractMap.SimpleImmutableEntry(
            ScanSubModeKey,
            Provider { ScanSubModeProvider() }
        )
}
