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
package com.google.jetpackcamera.core.camera.directors

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaRecorder
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.view.Surface
import com.google.jetpackcamera.core.common.mediaFilename
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One back lens Director's View can switch to. */
data class DirectorsLens(
    val label: String,
    val physicalId: String,
    val zoomRatio: Float,
    /**
     * True when this lens can stream its own tile. The main lens can't: the phone streams at most
     * two lenses beside the main picture, and one of them must be the main lens's own pipeline.
     */
    val live: Boolean
)

/** What Director's View shows besides the main picture. */
data class DirectorsState(
    val lenses: List<DirectorsLens> = emptyList(),
    val selected: Int = 1,
    val tiles: Map<String, Bitmap> = emptyMap(),
    val recordingSinceMillis: Long? = null,
    val error: String? = null,
    val lastSaved: Uri? = null
)

/**
 * FilmMaster: Director's View's camera, in Camera2 because CameraX can't stream separate lenses.
 * One session on the back logical camera holds the main picture (preview and recording, at the
 * chosen lens's zoom) and small live streams from the ultrawide and telephoto for the tiles. The
 * Lab's multi-lens test showed this phone streams two lenses beside the logical stream but not
 * three, so the main lens has no live tile. If the session refuses the tiles, it runs without.
 */
class DirectorsCamera(private val context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("DirectorsView").apply { start() }
    private val handler = Handler(thread.looper)

    private val _state = MutableStateFlow(DirectorsState())
    val state: StateFlow<DirectorsState> = _state.asStateFlow()

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var preview: Surface? = null
    private val recorderSurface: Surface = MediaCodec.createPersistentInputSurface()
    private var recorder: MediaRecorder? = null
    private var output: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private val readers = HashMap<String, ImageReader>()
    private val lastTileMillis = HashMap<String, Long>()
    private var zoomRange: Range<Float> = Range(1f, 1f)
    private var orientationHint = 90

    /** Opens the camera with [previewSurface] (1920x1080 buffers) as the main picture. */
    fun start(previewSurface: Surface) {
        preview = previewSurface
        handler.post {
            try {
                findLenses()
                prepareRecorderSurface()
                open()
            } catch (e: Exception) {
                fail("Couldn't start Director's View", e)
            }
        }
    }

    fun selectLens(index: Int) {
        handler.post {
            if (index !in _state.value.lenses.indices) return@post
            if (index == _state.value.selected) return@post
            val tilesBefore = tileIds()
            // The new main lens's tile stops streaming; the screen shows the main picture there.
            val newId = _state.value.lenses[index].physicalId
            _state.value = _state.value.copy(selected = index, tiles = _state.value.tiles - newId)
            // A lens must never stream a tile while it is also the main picture: the camera
            // driver's lens matcher then sees two frame sizes for it and aborts (camera error 4).
            // So the session is rebuilt with tiles only for the other lenses. The recording keeps
            // going; it has a short gap while the session changes.
            if (tileIds() != tilesBefore && session != null) {
                runCatching {
                    session?.stopRepeating()
                    session?.abortCaptures()
                }
                configure(withTiles = true)
            } else {
                repeat()
            }
        }
    }

    /** The lenses with live tiles: every lens that can stream one, except the main picture's. */
    private fun tileIds(): Set<String> {
        val st = _state.value
        val selectedId = st.lenses.getOrNull(st.selected)?.physicalId
        return st.lenses.filter { it.live && it.physicalId != selectedId }.map { it.physicalId }.toSet()
    }

    private var closed = false

    /** How far the phone is turned clockwise (0, 90, 180, 270), as OrientationEventListener says. */
    fun startRecording(deviceDegrees: Int) {
        handler.post {
            if (recorder != null || session == null) return@post
            try {
                orientationHint = (SENSOR_ORIENTATION + deviceDegrees) % 360
                val values = ContentValues().apply {
                    put(
                        MediaStore.Video.Media.DISPLAY_NAME,
                        mediaFilename("DirectorsView", ".mp4")
                    )
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore refused the video")
                outputUri = uri
                val fd = context.contentResolver.openFileDescriptor(uri, "w") ?: error("No file for $uri")
                output = fd
                recorder = newRecorder(fd, audio = true).apply { start() }
                _state.value = _state.value.copy(recordingSinceMillis = SystemClock.elapsedRealtime())
                repeat()
            } catch (e: Exception) {
                fail("Couldn't start recording", e)
                discardRecording()
            }
        }
    }

    fun stopRecording() {
        handler.post {
            val active = recorder ?: return@post
            recorder = null
            repeat()
            val uri = outputUri
            try {
                active.stop()
                output?.close()
                uri?.let {
                    context.contentResolver.update(
                        it,
                        ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                        null,
                        null
                    )
                }
                _state.value = _state.value.copy(recordingSinceMillis = null, lastSaved = uri)
            } catch (e: Exception) {
                // Stopping right after starting has no frames; nothing worth keeping.
                Log.w(TAG, "Recording didn't save", e)
                discardRecording()
                _state.value = _state.value.copy(recordingSinceMillis = null)
            } finally {
                active.release()
                output = null
                outputUri = null
            }
        }
    }

    fun close() {
        closed = true
        handler.post {
            if (recorder != null) stopRecordingNow()
            runCatching { session?.close() }
            runCatching { device?.close() }
            session = null
            device = null
            readers.values.forEach { it.close() }
            readers.clear()
            recorderSurface.release()
            thread.quitSafely()
        }
    }

    private fun stopRecordingNow() {
        val active = recorder ?: return
        recorder = null
        runCatching { active.stop() }
        active.release()
        output?.close()
        outputUri?.let {
            context.contentResolver.update(
                it,
                ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                null,
                null
            )
        }
    }

    private fun discardRecording() {
        recorder?.release()
        recorder = null
        output?.close()
        output = null
        outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        outputUri = null
    }

    private fun findLenses() {
        val logical = manager.getCameraCharacteristics(LOGICAL_ID)
        zoomRange = logical.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, 1f)
        // One lens per focal length, in the order the camera lists them (2 main, 3 ultrawide...).
        val byFocal = LinkedHashMap<Float, Pair<String, Float>>()
        for (id in logical.physicalCameraIds) {
            val c = manager.getCameraCharacteristics(id)
            val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: continue
            val width = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: continue
            if (focal !in byFocal) byFocal[focal] = id to focal / width
        }
        val sorted = byFocal.values.sortedBy { it.second }
        val main = byFocal.values.first()
        val lenses = sorted.map { (id, view) ->
            val zoom = (view / main.second).coerceIn(zoomRange.lower, zoomRange.upper)
            val isMain = id == main.first
            DirectorsLens(
                label = zoomLabel(zoom),
                physicalId = id,
                zoomRatio = if (isMain) 1f else zoom,
                live = !isMain
            )
        }
        _state.value = _state.value.copy(
            lenses = lenses,
            selected = lenses.indexOfFirst { it.zoomRatio == 1f }.coerceAtLeast(0)
        )
    }

    private fun zoomLabel(zoom: Float): String =
        if (zoom < 1f) ".${(zoom * 10).toInt()}x" else "${zoom.toInt()}x"

    /** A MediaRecorder prepared once allocates the persistent surface's buffers for the session. */
    private fun prepareRecorderSurface() {
        val tmp = java.io.File(context.cacheDir, "directors-warmup.mp4")
        newRecorder(null, audio = false, file = tmp).release()
        tmp.delete()
    }

    private fun newRecorder(fd: ParcelFileDescriptor?, audio: Boolean, file: java.io.File? = null): MediaRecorder =
        MediaRecorder(context).apply {
            if (audio) setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            if (fd != null) setOutputFile(fd.fileDescriptor) else setOutputFile(file)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoEncodingBitRate(VIDEO_BITRATE)
            setVideoFrameRate(FPS)
            setVideoSize(WIDTH, HEIGHT)
            if (audio) {
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(AUDIO_RATE)
                setAudioEncodingBitRate(AUDIO_BITRATE)
            }
            setOrientationHint(orientationHint)
            setInputSurface(recorderSurface)
            prepare()
        }

    @SuppressLint("MissingPermission")
    private fun open() {
        manager.openCamera(
            LOGICAL_ID,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    configure(withTiles = true)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    lost("disconnected")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    lost("error $error")
                }
            },
            handler
        )
    }

    /**
     * The camera went away (the driver restarts after a fault). Save any recording, then wait for
     * the camera to come back and open it again.
     */
    private fun lost(why: String) {
        Log.w(TAG, "Camera lost ($why); reconnecting")
        device = null
        session = null
        if (recorder != null) {
            stopRecordingNow()
            _state.value = _state.value.copy(recordingSinceMillis = null, lastSaved = outputUri)
            output = null
            outputUri = null
        }
        if (closed) return
        _state.value = _state.value.copy(error = "Reconnecting the camera…")
        reconnect(RECONNECT_TRIES)
    }

    private fun reconnect(triesLeft: Int) {
        if (closed) return
        handler.postDelayed({
            if (closed) return@postDelayed
            try {
                manager.getCameraCharacteristics(LOGICAL_ID)
                open()
                _state.value = _state.value.copy(error = null)
            } catch (e: Exception) {
                if (triesLeft > 0) reconnect(triesLeft - 1) else fail("The camera didn't come back", e)
            }
        }, RECONNECT_MS)
    }

    private fun configure(withTiles: Boolean) {
        val cam = device ?: return
        val main = preview ?: return
        // The old readers close once the new session is up; the old session may still use them.
        val oldReaders = readers.values.toList()
        readers.clear()
        val outputs = mutableListOf(OutputConfiguration(main), OutputConfiguration(recorderSurface))
        if (withTiles) {
            val ids = tileIds()
            for (lens in _state.value.lenses.filter { it.physicalId in ids }) {
                val reader = ImageReader.newInstance(TILE_WIDTH, TILE_HEIGHT, ImageFormat.YUV_420_888, 3)
                reader.setOnImageAvailableListener(
                    { r -> r.acquireLatestImage()?.use { onTile(lens.physicalId, it) } },
                    handler
                )
                readers[lens.physicalId] = reader
                outputs += OutputConfiguration(reader.surface).apply { setPhysicalCameraId(lens.physicalId) }
            }
        }
        val config = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputs,
            { handler.post(it) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    oldReaders.forEach { it.close() }
                    repeat()
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    oldReaders.forEach { it.close() }
                    if (withTiles) {
                        Log.w(TAG, "Session with live tiles refused; running without")
                        _state.value = _state.value.copy(
                            lenses = _state.value.lenses.map { it.copy(live = false) }
                        )
                        configure(withTiles = false)
                    } else {
                        fail("The camera refused Director's View", null)
                    }
                }
            }
        )
        cam.createCaptureSession(config)
    }

    private fun repeat() {
        val s = session ?: return
        val cam = device ?: return
        val st = _state.value
        val lens = st.lenses.getOrNull(st.selected)
        val request = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(preview ?: return)
            readers.values.forEach { addTarget(it.surface) }
            if (recorder != null) addTarget(recorderSurface)
            set(CaptureRequest.CONTROL_ZOOM_RATIO, lens?.zoomRatio ?: 1f)
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(FPS, FPS))
        }.build()
        runCatching { s.setRepeatingRequest(request, null, handler) }
            .onFailure { Log.w(TAG, "Repeating request failed", it) }
    }

    /** A tile's frame, about [TILE_FPS] times a second, as a small upright-ready bitmap. */
    private fun onTile(id: String, image: Image) {
        val now = SystemClock.elapsedRealtime()
        if (now - (lastTileMillis[id] ?: 0L) < 1000L / TILE_FPS) return
        lastTileMillis[id] = now
        val bitmap = yuvToBitmap(image)
        _state.value = _state.value.copy(tiles = _state.value.tiles + (id to bitmap))
    }

    private fun yuvToBitmap(image: Image): Bitmap {
        val w = image.width
        val h = image.height
        val y = image.planes[0]
        val u = image.planes[1]
        val v = image.planes[2]
        val out = IntArray(w * h)
        for (row in 0 until h) {
            for (col in 0 until w) {
                val yy = y.buffer.get(row * y.rowStride + col * y.pixelStride).toInt() and 0xFF
                val uu = (u.buffer.get((row / 2) * u.rowStride + (col / 2) * u.pixelStride).toInt() and 0xFF) - 128
                val vv = (v.buffer.get((row / 2) * v.rowStride + (col / 2) * v.pixelStride).toInt() and 0xFF) - 128
                val r = (yy + 1.402f * vv).toInt().coerceIn(0, 255)
                val g = (yy - 0.344f * uu - 0.714f * vv).toInt().coerceIn(0, 255)
                val b = (yy + 1.772f * uu).toInt().coerceIn(0, 255)
                out[row * w + col] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun fail(message: String, e: Exception?) {
        Log.e(TAG, message, e)
        _state.value = _state.value.copy(error = message)
    }

    companion object {
        private const val TAG = "DirectorsView"
        private const val LOGICAL_ID = "0"
        const val WIDTH = 1920
        const val HEIGHT = 1080
        private const val FPS = 30
        private const val VIDEO_BITRATE = 20_000_000
        private const val AUDIO_RATE = 48_000
        private const val AUDIO_BITRATE = 256_000
        private const val TILE_WIDTH = 320
        private const val TILE_HEIGHT = 240
        private const val TILE_FPS = 10
        private const val RECONNECT_MS = 1_500L
        private const val RECONNECT_TRIES = 10
        /** The back camera's sensor is mounted turned 90 degrees, as on most phones. */
        private const val SENSOR_ORIENTATION = 90
    }
}
