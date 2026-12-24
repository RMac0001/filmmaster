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
package com.google.jetpackcamera.core.camera.scan3d

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/** FilmMaster: Phase 8, a finished 3D scan to turn, move and zoom with the fingers. */
@SuppressLint("ViewConstructor")
class ModelView(context: Context, private val mesh: ScanMesh) : GLSurfaceView(context) {
    private val low = mesh.bounds().first
    private val high = mesh.bounds().second
    private val extent = (0..2).maxOf { high[it] - low[it] }.coerceAtLeast(0.01f)

    @Volatile
    private var turn = 30f

    @Volatile
    private var tilt = 20f

    @Volatile
    private var away = extent * START_AWAY

    @Volatile
    private var slideX = 0f

    @Volatile
    private var slideY = 0f

    /** Shows the bare shape instead of the colors. */
    @Volatile
    var clay = false
        set(value) {
            field = value
            requestRender()
        }

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(Painter())
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** One finger's movement, in pixels. */
    fun turnBy(x: Float, y: Float) {
        turn += x * DEGREES_PER_PIXEL
        tilt = (tilt + y * DEGREES_PER_PIXEL).coerceIn(-90f, 90f)
        requestRender()
    }

    /** Two fingers' movement in pixels, and how much they spread. */
    fun moveBy(x: Float, y: Float, zoom: Float) {
        away = (away / zoom).coerceIn(extent * 0.1f, extent * 8f)
        val scale = away / max(1, height)
        slideX += x * scale
        slideY -= y * scale
        requestRender()
    }

    private inner class Painter : Renderer {
        private var painter: MeshPainter? = null
        private val projection = FloatArray(16)
        private val modelView = FloatArray(16)
        private var aspect = 1f

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            painter = MeshPainter().also { it.load(mesh) }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES30.glViewport(0, 0, width, height)
            aspect = width.toFloat() / height
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES30.glClearColor(0.08f, 0.08f, 0.09f, 1f)
            GLES30.glDepthMask(true)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            Matrix.perspectiveM(projection, 0, FIELD, aspect, away * 0.02f, away + extent * 4f)
            Matrix.setIdentityM(modelView, 0)
            Matrix.translateM(modelView, 0, slideX, slideY, -away)
            Matrix.rotateM(modelView, 0, tilt, 1f, 0f, 0f)
            Matrix.rotateM(modelView, 0, turn, 0f, 1f, 0f)
            Matrix.translateM(
                modelView, 0,
                -(low[0] + high[0]) / 2f, -(low[1] + high[1]) / 2f, -(low[2] + high[2]) / 2f
            )
            painter?.draw(modelView, projection, 1f, if (clay) 1f else 0f)
        }
    }

    private companion object {
        const val START_AWAY = 3.6f
        const val FIELD = 45f
        const val DEGREES_PER_PIXEL = 0.3f
    }
}
