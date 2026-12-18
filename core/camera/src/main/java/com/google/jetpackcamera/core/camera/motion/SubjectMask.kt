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
package com.google.jetpackcamera.core.camera.motion

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions

private const val TAG = "Motion"

/**
 * How sure ML Kit is that each pixel of [sideways] (as the sensor sees it; [rotationDegrees]
 * turns it upright) belongs to the main subject, 0 to 1, in the same layout as [sideways]. Null
 * if ML Kit can't run, for example before Play services has the model. Blocking: call off the
 * main thread.
 */
internal fun subjectMask(sideways: Bitmap, rotationDegrees: Int): FloatArray? {
    val sw = sideways.width
    val sh = sideways.height
    // ML Kit finds subjects best the right way up.
    val upright = if (rotationDegrees == 0) {
        sideways
    } else {
        Bitmap.createBitmap(
            sideways, 0, 0, sw, sh,
            Matrix().apply { postRotate(rotationDegrees.toFloat()) },
            true
        )
    }
    val segmenter = SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
    )
    val confidence = try {
        Tasks.await(segmenter.process(InputImage.fromBitmap(upright, 0)))
            .foregroundConfidenceMask
    } catch (e: Exception) {
        Log.w(TAG, "Subject segmentation failed", e)
        null
    } finally {
        segmenter.close()
        if (upright !== sideways) upright.recycle()
    } ?: return null

    // Back to the sensor's layout. Turning (x, y) of a w x h picture by the rotation lands at:
    // 90: (h - 1 - y, x); 180: (w - 1 - x, h - 1 - y); 270: (y, w - 1 - x).
    val uw = if (rotationDegrees % 180 == 0) sw else sh
    val mask = FloatArray(sw * sh)
    confidence.rewind()
    for (y in 0 until sh) {
        for (x in 0 until sw) {
            val (u, v) = when (rotationDegrees) {
                90 -> (sh - 1 - y) to x
                180 -> (sw - 1 - x) to (sh - 1 - y)
                270 -> y to (sw - 1 - x)
                else -> x to y
            }
            mask[y * sw + x] = confidence.get(v * uw + u)
        }
    }
    return mask
}
