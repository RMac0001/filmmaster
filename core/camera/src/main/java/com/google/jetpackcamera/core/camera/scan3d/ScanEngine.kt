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

import android.content.Context
import android.media.Image
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.jetpackcamera.core.camera.ardoodle.ArStage
import com.google.jetpackcamera.core.camera.portrait.EglCore
import com.google.jetpackcamera.core.camera.portrait.framebuffer
import com.google.jetpackcamera.core.camera.portrait.texture2d
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "Scan3d"

/** How big the thing being scanned is: [voxel] is the detail and [reach] the range, in meters. */
enum class ScanSize(val label: String, val voxel: Float, val reach: Float) {
    SMALL("Small Object", 0.005f, 1f),
    MEDIUM("Furniture", 0.01f, 2.5f),
    ROOM("Room", 0.03f, 5f)
}

/**
 * FilmMaster: Phase 8, 3D Scan. ARCore works out distances from the phone's movement; a
 * [VoxelGrid] fuses them with the camera's colors, and the surface so far is shown over the
 * camera picture. Free, and all on the phone.
 */
class ScanEngine(context: Context) : ArStage(context) {
    data class State(
        val hint: String? = "Starting…",
        val ready: Boolean = false,
        val supported: Boolean = true,
        val scanning: Boolean = false,
        /** Whether the finished model is being made. */
        val finishing: Boolean = false,
        val triangles: Int = 0,
        val full: Boolean = false,
        /** Whether no distances have come in for a while. */
        val waiting: Boolean = false,
        val result: ScanMesh? = null,
        /** Whether the last scan ended with nothing in it. */
        val empty: Boolean = false
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val workerThread = HandlerThread("FilmMasterScan").apply { start() }
    private val worker = Handler(workerThread.looper)
    private val busy = AtomicBoolean()

    @Volatile
    private var fresh: ScanMesh? = null

    // Worker thread only.
    private var grid: VoxelGrid? = null
    private var meshedAt = 0L

    // GL thread only.
    private var size: ScanSize? = null
    private var anchor: Anchor? = null
    private var lastDepth = 0L
    private var lastDepthAt = 0L
    private var painter: MeshPainter? = null
    private var target = 0
    private var targetSize = Size(0, 0)
    private var targetTexture = 0
    private var targetDepth = 0
    private val model = FloatArray(16)
    private val modelView = FloatArray(16)

    fun start(scanSize: ScanSize) {
        handler.post {
            anchor?.detach()
            anchor = null
            size = scanSize
            lastDepthAt = SystemClock.elapsedRealtime()
            fresh = null
            painter?.clear()
            worker.post { grid = VoxelGrid(scanSize.voxel) }
            _state.update {
                it.copy(
                    scanning = true, triangles = 0, full = false, waiting = false,
                    result = null, empty = false
                )
            }
        }
    }

    /** Ends the scan; the finished model arrives in [State.result]. */
    fun finish() {
        handler.post {
            if (size == null) return@post
            size = null
            _state.update { it.copy(scanning = false, finishing = true) }
            worker.post {
                val mesh = try {
                    grid?.mesh()?.finished()?.takeIf { it.triangles.isNotEmpty() }
                } catch (e: Exception) {
                    Log.e(TAG, "Couldn't make the model", e)
                    null
                }
                grid = null
                _state.update { it.copy(finishing = false, result = mesh, empty = mesh == null) }
            }
        }
    }

    /** Back to the start, dropping the model. */
    fun reset() {
        handler.post {
            size = null
            fresh = null
            painter?.clear()
            worker.post { grid = null }
            _state.update { it.copy(scanning = false, result = null, triangles = 0) }
        }
    }

    fun release() {
        close()
        workerThread.quitSafely()
    }

    override fun configure(session: Session, config: Config) {
        val supported = session.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY)
        if (supported) config.depthMode = Config.DepthMode.RAW_DEPTH_ONLY
        config.planeFindingMode = Config.PlaneFindingMode.DISABLED
        _state.update { it.copy(supported = supported) }
    }

    override fun onCore(core: EglCore) {
        painter = MeshPainter()
        target = 0
        targetSize = Size(0, 0)
    }

    override fun onStatus(hint: String?, ready: Boolean) =
        _state.update { it.copy(hint = hint, ready = ready) }

    override fun onFrame(session: Session, frame: Frame, camera: Camera, tracking: Boolean) {
        fresh?.let {
            fresh = null
            painter?.load(it)
        }
        val scan = size ?: return
        if (!tracking) return
        val home = anchor ?: session.createAnchor(
            // Kept level, so the model stands the way the room does.
            Pose.makeTranslation(camera.pose.translation)
        ).also { anchor = it }
        val quiet = SystemClock.elapsedRealtime() - lastDepthAt > WAITING_MS
        if (quiet != _state.value.waiting) _state.update { it.copy(waiting = quiet) }
        if (!busy.compareAndSet(false, true)) return
        var handedOver = false
        try {
            val depth = readDepth(frame, camera) ?: return
            val color = readColor(frame, camera)
            val pose = FloatArray(16)
            home.pose.inverse().compose(camera.pose).toMatrix(pose, 0)
            handedOver = worker.post { fuse(depth, color, pose, scan) }
        } finally {
            if (!handedOver) busy.set(false)
        }
    }

    private fun fuse(depth: DepthPicture, color: ColorPicture?, pose: FloatArray, scan: ScanSize) {
        try {
            val into = grid ?: return
            into.add(depth, color, pose, scan.reach)
            val now = SystemClock.elapsedRealtime()
            if (now - meshedAt > MESH_EVERY_MS) {
                val mesh = into.mesh()
                // A big scan takes longer to draw, so it is redrawn less often.
                meshedAt = SystemClock.elapsedRealtime()
                fresh = mesh
                _state.update { it.copy(triangles = mesh.triangles.size / 3, full = into.full) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame not added", e)
        } finally {
            busy.set(false)
        }
    }

    /** ARCore's newest unsmoothed distances, or null when there are no new ones. */
    private fun readDepth(frame: Frame, camera: Camera): DepthPicture? = try {
        frame.acquireRawDepthImage16Bits().use { depth ->
            if (depth.timestamp == lastDepth) return null
            frame.acquireRawDepthConfidenceImage().use { sureness ->
                lastDepth = depth.timestamp
                val w = depth.width
                val h = depth.height
                val distances = ShortArray(w * h)
                val plane = depth.planes[0]
                val shorts = plane.buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                for (y in 0 until h) {
                    shorts.position(y * plane.rowStride / 2)
                    shorts.get(distances, y * w, w)
                }
                val sure = rows(sureness)
                // While the phone is still, pictures keep coming but have nothing in them.
                if (sure.count { it.toInt() and 255 >= VoxelGrid.MIN_SURENESS } > w * h / 50) {
                    lastDepthAt = SystemClock.elapsedRealtime()
                }
                DepthPicture(distances, sure, camera.textureIntrinsics.lens().scaledTo(w, h))
            }
        }
    } catch (_: NotYetAvailableException) {
        // Distances need the phone to have moved a little.
        null
    }

    private fun rows(image: Image): ByteArray {
        val plane = image.planes[0]
        val bytes = ByteArray(image.width * image.height)
        for (y in 0 until image.height) {
            plane.buffer.position(y * plane.rowStride)
            plane.buffer.get(bytes, y * image.width, image.width)
        }
        return bytes
    }

    private fun readColor(frame: Frame, camera: Camera): ColorPicture? = try {
        frame.acquireCameraImage().use { image ->
            val light = rows(image)
            val width = image.width
            val blue = image.planes[1]
            val red = image.planes[2]
            val row = blue.rowStride
            val pixel = blue.pixelStride
            val u = ByteArray(blue.buffer.remaining()).also(blue.buffer::get)
            val v = ByteArray(red.buffer.remaining()).also(red.buffer::get)
            ColorPicture(camera.imageIntrinsics.lens()) { x, y ->
                val at = y / 2 * row + x / 2 * pixel
                rgb(light[y * width + x].toInt() and 255, u[at].toInt() and 255, v[at].toInt() and 255)
            }
        }
    } catch (_: NotYetAvailableException) {
        null
    }

    private fun rgb(y: Int, u: Int, v: Int): Int {
        val r = y + 1.402f * (v - 128)
        val g = y - 0.344f * (u - 128) - 0.714f * (v - 128)
        val b = y + 1.772f * (u - 128)
        fun byte(value: Float) = value.roundToInt().coerceIn(0, 255)
        return byte(r) shl 16 or (byte(g) shl 8) or byte(b)
    }

    private fun CameraIntrinsics.lens(): Lens = Lens(
        focalLength[0], focalLength[1], principalPoint[0], principalPoint[1],
        imageDimensions[0], imageDimensions[1]
    )

    override fun draw(size: Size, tracking: Boolean) {
        val home = anchor
        if (!tracking || home == null || this.size == null) {
            drawPicture(size)
            return
        }
        // The window has no depth buffer, so the scan is drawn beside it and copied over.
        prepareTarget(size)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
        drawPicture(size)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        home.pose.toMatrix(model, 0)
        Matrix.multiplyMM(modelView, 0, view, 0, model, 0)
        painter?.draw(modelView, projection, OVERLAY, OVERLAY_CLAY)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, target)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
        GLES30.glBlitFramebuffer(
            0, 0, size.width, size.height, 0, 0, size.width, size.height,
            GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun prepareTarget(size: Size) {
        if (target != 0 && targetSize == size) return
        if (target != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(target), 0)
            GLES30.glDeleteTextures(1, intArrayOf(targetTexture), 0)
            GLES30.glDeleteRenderbuffers(1, intArrayOf(targetDepth), 0)
        }
        targetTexture = texture2d(
            GLES30.GL_RGBA8, size.width, size.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE
        )
        target = framebuffer(targetTexture)
        val ids = IntArray(1)
        GLES30.glGenRenderbuffers(1, ids, 0)
        targetDepth = ids[0]
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, targetDepth)
        GLES30.glRenderbufferStorage(
            GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, size.width, size.height
        )
        GLES30.glFramebufferRenderbuffer(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, targetDepth
        )
        targetSize = size
    }

    private companion object {
        const val MESH_EVERY_MS = 600L
        const val WAITING_MS = 4_000L
        const val OVERLAY = 0.75f
        const val OVERLAY_CLAY = 0.45f
    }
}
