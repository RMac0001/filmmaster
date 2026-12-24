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
import android.opengl.Matrix
import android.util.Size
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.jetpackcamera.core.camera.ardoodle.ArStage
import com.google.jetpackcamera.core.camera.portrait.EglCore
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * FilmMaster: Phase 8, Measure. Points are put where the middle of the screen meets something
 * real; every two of them make a measured line that stays in place in the room.
 */
class MeasureEngine(context: Context) : ArStage(context) {
    /** A measured line on the screen, as fractions of its width and height. */
    data class Line(
        val fromX: Float,
        val fromY: Float,
        val toX: Float,
        val toY: Float,
        val meters: Float,
        /** Whether its second point is still following the screen's middle. */
        val open: Boolean
    )

    data class State(
        val hint: String? = "Starting…",
        val ready: Boolean = false,
        /** How far away the thing in the middle is, or null when nothing was found there. */
        val away: Float? = null,
        val points: Int = 0,
        val lines: List<Line> = emptyList()
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    // GL thread only.
    private val points = ArrayList<Anchor>()
    private var aim: HitResult? = null
    private val both = FloatArray(16)

    /** Puts a point where the middle of the screen is aimed. */
    fun addPoint() {
        handler.post {
            aim?.let { hit ->
                // Between frames the thing it hit may have stopped being tracked.
                runCatching { hit.createAnchor() }.onSuccess(points::add)
            }
        }
    }

    fun undo() {
        handler.post { points.removeLastOrNull()?.detach() }
    }

    fun clear() {
        handler.post {
            points.forEach(Anchor::detach)
            points.clear()
        }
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

    override fun onFrame(session: Session, frame: Frame, camera: Camera, tracking: Boolean) {
        if (!tracking) {
            aim = null
            _state.update { it.copy(away = null, lines = emptyList(), points = points.size) }
            return
        }
        val hit = frame.hitTest(windowSize.width / 2f, windowSize.height / 2f).firstOrNull {
            val on = it.trackable
            it.distance < FARTHEST && (on !is Plane || on.isPoseInPolygon(it.hitPose))
        }
        aim = hit
        Matrix.multiplyMM(both, 0, projection, 0, view, 0)
        val places = points.map { it.pose.translation }
        val lines = places.chunked(2).mapNotNull { ends ->
            val end = ends.getOrNull(1) ?: hit?.hitPose?.translation ?: return@mapNotNull null
            line(ends[0], end, open = ends.size == 1)
        }
        _state.update { it.copy(away = hit?.distance, points = points.size, lines = lines) }
    }

    override fun draw(size: Size, tracking: Boolean) = drawPicture(size)

    private fun line(from: FloatArray, to: FloatArray, open: Boolean): Line? {
        val a = clip(from)
        val b = clip(to)
        // Cut the part behind the phone, which would otherwise land on the wrong side.
        if (a[3] < NEAREST && b[3] < NEAREST) return null
        val start = if (a[3] < NEAREST) between(a, b) else a
        val end = if (b[3] < NEAREST) between(b, a) else b
        return Line(
            (start[0] / start[3] + 1f) / 2f, (1f - start[1] / start[3]) / 2f,
            (end[0] / end[3] + 1f) / 2f, (1f - end[1] / end[3]) / 2f,
            sqrt((0..2).sumOf { ((from[it] - to[it]) * (from[it] - to[it])).toDouble() }).toFloat(),
            open
        )
    }

    private fun clip(point: FloatArray) = FloatArray(4).also {
        Matrix.multiplyMV(it, 0, both, 0, floatArrayOf(point[0], point[1], point[2], 1f), 0)
    }

    private fun between(behind: FloatArray, ahead: FloatArray): FloatArray {
        val share = (NEAREST - behind[3]) / (ahead[3] - behind[3])
        return FloatArray(4) { behind[it] + (ahead[it] - behind[it]) * share }
    }

    private companion object {
        const val FARTHEST = 10f
        const val NEAREST = 0.05f
    }
}

private const val METERS_PER_INCH = 0.0254f
private const val INCHES_PER_FOOT = 12

/** [meters] in inches or feet, and in centimeters or meters. */
fun lengthText(meters: Float): String {
    val inches = meters / METERS_PER_INCH
    val metric = if (meters < 1f) {
        "${(meters * 1000).roundToInt() / 10f} cm"
    } else {
        "${(meters * 100).roundToInt() / 100f} m"
    }
    val whole = inches.roundToInt()
    val customary = if (inches < INCHES_PER_FOOT) {
        "${(inches * 10).roundToInt() / 10f} in"
    } else {
        "${whole / INCHES_PER_FOOT} ft ${whole % INCHES_PER_FOOT} in"
    }
    return "$customary · $metric"
}
