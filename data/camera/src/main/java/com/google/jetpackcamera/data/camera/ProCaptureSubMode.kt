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
package com.google.jetpackcamera.data.camera

import android.content.Context
import androidx.camera.core.CameraInfo
import androidx.camera.lifecycle.ProcessCameraProvider
import com.google.jetpackcamera.core.camera.submode.CameraSessionBinding
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeFeatureKey
import com.google.jetpackcamera.core.camera.submode.CaptureSubModeProvider
import com.google.jetpackcamera.model.CaptureMode
import com.google.jetpackcamera.model.CaptureSubModeDescriptor
import com.google.jetpackcamera.model.CaptureSubModeId
import com.google.jetpackcamera.model.FILMMASTER_PRO_SUBMODE_ID
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.util.AbstractMap
import javax.inject.Provider

/** Sort orders at or above this put a photo-side mode at the right end of the strip. */
const val FILMMASTER_END_OF_STRIP_SORT_ORDER = 900

/**
 * FilmMaster: Pro mode. A normal photo session; the manual controls are drawn by the camera
 * screen and sent through the manual-control layer, so nothing about the session changes.
 */
internal class ProCaptureSubModeProvider : CaptureSubModeProvider {
    override val descriptor = CaptureSubModeDescriptor(
        id = FILMMASTER_PRO_SUBMODE_ID,
        parentCaptureMode = CaptureMode.IMAGE_ONLY,
        labelResId = R.string.capture_mode_pro,
        sortOrder = FILMMASTER_END_OF_STRIP_SORT_ORDER
    )

    override suspend fun isSupported(
        context: Context,
        cameraProvider: ProcessCameraProvider,
        cameraInfo: CameraInfo
    ): Boolean = true

    override val sessionBinding =
        CameraSessionBinding.SingleCamera { _, baseSelector -> baseSelector }
}

internal object ProCaptureSubModeKey : CaptureSubModeFeatureKey {
    override val id: CaptureSubModeId = FILMMASTER_PRO_SUBMODE_ID
}

@Module
@InstallIn(SingletonComponent::class)
internal object ProCaptureSubModeModule {
    @Provides
    @IntoSet
    fun provideProCaptureSubModeEntry(): Map.Entry<
        CaptureSubModeFeatureKey,
        @JvmSuppressWildcards Provider<CaptureSubModeProvider>
        > = AbstractMap.SimpleImmutableEntry(
        ProCaptureSubModeKey,
        Provider { ProCaptureSubModeProvider() }
    )
}
