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
package com.google.jetpackcamera.ui.components.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.view.TextureView
import android.view.View
import android.view.ViewGroup

/**
 * FilmMaster: the camera viewfinder's TextureView, the largest ready one in this window. Photo,
 * Video and Scan draw the viewfinder with a TextureView (SDR only) so frames can be read back.
 */
internal fun findViewfinder(root: View): TextureView? {
    var best: TextureView? = null
    fun visit(v: View) {
        if (v is TextureView) {
            if (v.isShown && v.isAvailable && v.width > 0 && v.height > 0 &&
                v.width * v.height > (best?.let { it.width * it.height } ?: 0)
            ) {
                best = v
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) visit(v.getChildAt(i))
        }
    }
    visit(root.rootView)
    return best
}

/**
 * FilmMaster: copies the current viewfinder picture as shown, shrunk so its long side is at
 * most [maxSide] px. Null if the surface has gone away (camera switching, app closing).
 */
internal fun copyFrame(textureView: TextureView, maxSide: Int): Bitmap? {
    val scale = minOf(1f, maxSide.toFloat() / maxOf(textureView.width, textureView.height))
    return try {
        textureView.getBitmap(
            (textureView.width * scale).toInt().coerceAtLeast(1),
            (textureView.height * scale).toInt().coerceAtLeast(1)
        )
    } catch (e: RuntimeException) {
        null
    }
}

/**
 * FilmMaster: like [copyFrame], but upright and framed as on screen. [TextureView.getBitmap]
 * returns the camera buffer stretched to the view without the view's transform (which turns it
 * upright), so the transform is applied here. For text and labels, which care about rotation.
 */
internal fun copyFrameAsShown(textureView: TextureView, maxSide: Int): Bitmap? {
    val transform = textureView.getTransform(null)
    if (transform.isIdentity) {
        // The Compose viewfinder turns a landscape-sized view upright on screen while its
        // picture is already upright, so getBitmap() at the view's size squashes it. Ask for
        // the window's shape instead.
        val root = textureView.rootView
        val viewWide = textureView.width > textureView.height
        val windowWide = root.width > root.height
        if (viewWide != windowWide) {
            val scale = minOf(1f, maxSide.toFloat() / maxOf(textureView.width, textureView.height))
            return try {
                textureView.getBitmap(
                    (textureView.height * scale).toInt().coerceAtLeast(1),
                    (textureView.width * scale).toInt().coerceAtLeast(1)
                )
            } catch (e: RuntimeException) {
                null
            }
        }
        return copyFrame(textureView, maxSide)
    }
    val raw = copyFrame(textureView, maxSide) ?: return null
    val scale = raw.width.toFloat() / textureView.width
    // The part of the turned picture that lies inside the view: its size can differ from the
    // view's own, as when a landscape-sized view is turned upright by its transform.
    val shown = RectF(0f, 0f, textureView.width.toFloat(), textureView.height.toFloat())
    transform.mapRect(shown)
    if (!shown.intersect(0f, 0f, textureView.width.toFloat(), textureView.height.toFloat())) {
        return raw
    }
    val matrix = Matrix().apply {
        setScale(1f / scale, 1f / scale)
        postConcat(transform)
        postTranslate(-shown.left, -shown.top)
        postScale(scale, scale)
    }
    val upright = Bitmap.createBitmap(
        (shown.width() * scale).toInt().coerceAtLeast(1),
        (shown.height() * scale).toInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888
    )
    Canvas(upright).drawBitmap(raw, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
    raw.recycle()
    return upright
}
