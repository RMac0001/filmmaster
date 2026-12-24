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

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.jetpackcamera.core.camera.ardoodle.ArStage
import com.google.jetpackcamera.core.camera.portrait.EglCore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "Object3d"

/** How big the object is: whatever is within [radius] meters of its middle is part of it. */
enum class ObjectSize(val label: String, val radius: Float) {
    SMALL("Up To 1 ft", 0.18f),
    MEDIUM("Up To 2 ft", 0.35f),
    LARGE("Up To 4 ft", 0.7f)
}

/**
 * FilmMaster: Phase 8, Object mode. Takes photos by itself while the phone goes around an object,
 * then makes a model of it on the phone. The photos can also be saved for free PC tools.
 */
class ObjectEngine(context: Context) : ArStage(context) {
    data class State(
        val hint: String? = "Starting…",
        val ready: Boolean = false,
        /** Whether something to scan was found in the middle of the screen. */
        val aimed: Boolean = false,
        val shooting: Boolean = false,
        val photos: Int = 0,
        /** Sides with a photo: [SIDES] seen from low down, then [SIDES] from higher up. */
        val covered: List<Boolean> = List(SIDES * 2) { false },
        /** Which of [covered] the phone is at, or null. */
        val at: Int? = null,
        val advice: Advice? = null,
        /** How far the model is, 0 to 1, or null when none is being made. */
        val building: Float? = null,
        val result: ScanMesh? = null,
        val failed: Boolean = false
    )

    enum class Advice { AIM, SLOWER, KEEP_GOING, FULL }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val workerThread = HandlerThread("FilmMasterObject").apply { start() }
    private val worker = Handler(workerThread.looper)
    private val saving = AtomicBoolean()
    private val folder = File(context.cacheDir, "object3d")

    /** Written by the worker thread; read there and for saving. */
    @Volatile
    private var photos: List<ObjectPhoto> = emptyList()

    // GL thread only.
    private var aim: HitResult? = null
    private var home: Anchor? = null
    private var center = FloatArray(3)
    private var size = ObjectSize.SMALL
    private val taken = ArrayList<FloatArray>()
    private var before: Pose? = null
    private var beforeAt = 0L

    override val sharpPhotos = true

    fun start(objectSize: ObjectSize) {
        handler.post {
            val hit = aim ?: return@post
            val place = runCatching { hit.hitPose }.getOrNull() ?: return@post
            size = objectSize
            home?.detach()
            home = null
            taken.clear()
            // The hit is on the front of the object; its middle is further in.
            val eye = lastEye
            val into = ObjectBuilder.direction(eye, place.translation)
            val middle = FloatArray(3) { place.translation[it] + into[it] * objectSize.radius * 0.4f }
            center = middle
            worker.post {
                photos = emptyList()
                folder.deleteRecursively()
                folder.mkdirs()
            }
            _state.update {
                State(hint = it.hint, ready = it.ready, aimed = true, shooting = true)
            }
        }
    }

    /** Ends the photos and makes the model, which arrives in [State.result]. */
    fun finish() {
        handler.post {
            if (!_state.value.shooting) return@post
            _state.update { it.copy(shooting = false, building = 0f) }
            val radius = size.radius
            worker.post {
                val mesh = try {
                    ObjectBuilder.build(photos, FloatArray(3), radius) { done ->
                        _state.update { it.copy(building = done) }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Couldn't make the model", e)
                    null
                }
                _state.update { it.copy(building = null, result = mesh, failed = mesh == null) }
            }
        }
    }

    fun reset() {
        handler.post {
            home?.detach()
            home = null
            taken.clear()
            _state.update { State(hint = it.hint, ready = it.ready) }
        }
    }

    /** Saves the photos with their places in Documents/FilmMaster. Not for the main thread. */
    fun savePhotos(): Uri? {
        val all = photos
        if (all.isEmpty()) return null
        val resolver = context.contentResolver
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val uri = resolver.insert(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "Scan3D-photos-$stamp.zip")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Documents/FilmMaster")
            }
        ) ?: return null
        return try {
            resolver.openOutputStream(uri)!!.buffered().use { writePhotoZip(all, it) }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't save the photos", e)
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun release() {
        close()
        worker.post { folder.deleteRecursively() }
        workerThread.quitSafely()
    }

    override fun configure(session: Session, config: Config) {
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
        if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
            config.depthMode = Config.DepthMode.AUTOMATIC
        }
    }

    override fun onCore(core: EglCore) = Unit

    override fun onStatus(hint: String?, ready: Boolean) =
        _state.update { it.copy(hint = hint, ready = ready) }

    private var lastEye = FloatArray(3)

    override fun onFrame(session: Session, frame: Frame, camera: Camera, tracking: Boolean) {
        if (!tracking) {
            aim = null
            return
        }
        lastEye = camera.pose.translation
        if (!_state.value.shooting) {
            aim = frame.hitTest(windowSize.width / 2f, windowSize.height / 2f).firstOrNull {
                val on = it.trackable
                it.distance < FARTHEST && (on !is Plane || on.isPoseInPolygon(it.hitPose))
            }
            val aimed = aim != null
            if (aimed != _state.value.aimed) _state.update { it.copy(aimed = aimed) }
            return
        }
        val base = home ?: session.createAnchor(Pose.makeTranslation(center)).also { home = it }
        val pose = base.pose.inverse().compose(camera.pose)
        val eye = pose.translation
        val from = ObjectBuilder.direction(FloatArray(3), eye)
        val side = side(from)
        val full = taken.size >= MAX_PHOTOS
        val forward = pose.rotateVector(floatArrayOf(0f, 0f, -1f))
        val looking = ObjectBuilder.angle(forward, FloatArray(3) { -from[it] }) < AIM_DEGREES
        val steady = steady(pose, frame.timestamp)
        val fresh = taken.none { ObjectBuilder.angle(it, from) < STEP_DEGREES }
        val advice = when {
            full -> Advice.FULL
            !looking -> Advice.AIM
            fresh && !steady -> Advice.SLOWER
            else -> Advice.KEEP_GOING
        }
        _state.update { if (it.at == side && it.advice == advice) it else it.copy(at = side, advice = advice) }
        if (full || !looking || !fresh || !steady) return
        if (!saving.compareAndSet(false, true)) return
        var handedOver = false
        try {
            val picture = frame.acquireCameraImage().use { YuvPicture(it) }
            val lens = camera.imageIntrinsics.lens()
            val matrix = FloatArray(16).also { pose.toMatrix(it, 0) }
            taken += from
            _state.update { state ->
                state.copy(
                    photos = taken.size,
                    covered = state.covered.mapIndexed { i, had -> had || i == side }
                )
            }
            handedOver = worker.post { keep(picture, lens, matrix) }
        } catch (_: NotYetAvailableException) {
            // The next frame will do.
        } finally {
            if (!handedOver) saving.set(false)
        }
    }

    /** Whether the phone moved little enough since the last frame for a sharp photo. */
    private fun steady(pose: Pose, nanos: Long): Boolean {
        val last = before
        val seconds = (nanos - beforeAt) / 1e9f
        before = pose
        beforeAt = nanos
        if (last == null || seconds <= 0f || seconds > 0.2f) return false
        val moved = ObjectBuilder.distance(last.translation, pose.translation) / seconds
        val ahead = floatArrayOf(0f, 0f, -1f)
        val turned = ObjectBuilder.angle(last.rotateVector(ahead), pose.rotateVector(ahead)) / seconds
        return moved < MAX_SPEED && turned < MAX_TURN
    }

    private fun side(from: FloatArray): Int {
        val turn = (atan2(from[0], from[2]) / (2 * PI) + 1.0) % 1.0
        val high = Math.toDegrees(asin(from[1].toDouble().coerceIn(-1.0, 1.0))) > HIGH_DEGREES
        return (turn * SIDES).toInt().coerceAtMost(SIDES - 1) + if (high) SIDES else 0
    }

    private fun keep(picture: YuvPicture, fullLens: Lens, pose: FloatArray) {
        try {
            val file = File(folder, "${photos.size}.jpg")
            file.outputStream().buffered().use { picture.writeJpeg(it, JPEG_QUALITY) }
            val shrink = max(1, (picture.width / WORK_WIDTH).roundToInt())
            val w = picture.width / shrink
            val h = picture.height / shrink
            val light = ByteArray(w * h)
            val colors = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var sum = 0
                    for (j in 0 until shrink) {
                        for (i in 0 until shrink) sum += picture.light(x * shrink + i, y * shrink + j)
                    }
                    val average = sum / (shrink * shrink)
                    light[y * w + x] = average.toByte()
                    colors[y * w + x] =
                        picture.rgb(average, x * shrink + shrink / 2, y * shrink + shrink / 2)
                }
            }
            photos = photos + ObjectPhoto(light, colors, fullLens.scaledTo(w, h), pose, file, fullLens)
        } catch (e: Exception) {
            Log.e(TAG, "Photo not kept", e)
        } finally {
            saving.set(false)
        }
    }

    override fun draw(size: Size, tracking: Boolean) = drawPicture(size)

    companion object {
        const val SIDES = 12
        const val MIN_PHOTOS = 8
        private const val MAX_PHOTOS = 60
        private const val STEP_DEGREES = 11f
        private const val AIM_DEGREES = 16f
        private const val HIGH_DEGREES = 32f
        private const val FARTHEST = 4f

        /** Meters and degrees a second. */
        private const val MAX_SPEED = 0.25f
        private const val MAX_TURN = 25f
        private const val JPEG_QUALITY = 95
        private const val WORK_WIDTH = 640f
    }
}
