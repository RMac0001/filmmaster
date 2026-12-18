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
package com.google.jetpackcamera.core.camera.timelapse

import android.media.Image
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

/**
 * A camera frame held as planar YUV 4:2:0, so it can wait while later frames are looked at
 * (Hyperlapse keeps the best frame of each time slot). Not thread safe.
 */
internal class YuvFrame {
    var width = 0
        private set
    var height = 0
        private set
    var rotationDegrees = 0
        private set

    private var y = ByteArray(0)
    private var u = ByteArray(0)
    private var v = ByteArray(0)

    fun copyFrom(image: ImageProxy) {
        val w = image.width and 1.inv()
        val h = image.height and 1.inv()
        if (w != width || h != height) {
            width = w
            height = h
            y = ByteArray(w * h)
            u = ByteArray(w * h / 4)
            v = ByteArray(w * h / 4)
        }
        rotationDegrees = image.imageInfo.rotationDegrees
        val planes = image.planes
        copyPlane(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride,
            ByteBuffer.wrap(y), w, 1, w, h)
        copyPlane(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride,
            ByteBuffer.wrap(u), w / 2, 1, w / 2, h / 2)
        copyPlane(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride,
            ByteBuffer.wrap(v), w / 2, 1, w / 2, h / 2)
    }

    fun writeTo(dst: Image) {
        val planes = dst.planes
        copyPlane(ByteBuffer.wrap(y), width, 1, planes[0].buffer, planes[0].rowStride,
            planes[0].pixelStride, width, height)
        copyPlane(ByteBuffer.wrap(u), width / 2, 1, planes[1].buffer, planes[1].rowStride,
            planes[1].pixelStride, width / 2, height / 2)
        copyPlane(ByteBuffer.wrap(v), width / 2, 1, planes[2].buffer, planes[2].rowStride,
            planes[2].pixelStride, width / 2, height / 2)
    }
}
