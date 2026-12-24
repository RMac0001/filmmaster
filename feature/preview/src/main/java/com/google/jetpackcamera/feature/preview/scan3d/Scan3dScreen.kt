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
package com.google.jetpackcamera.feature.preview.scan3d

import android.content.Intent
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.jetpackcamera.core.camera.ardoodle.ArDoodleEngine
import com.google.jetpackcamera.core.camera.scan3d.LaserMeter
import com.google.jetpackcamera.core.camera.scan3d.MeasureEngine
import com.google.jetpackcamera.core.camera.scan3d.MeshFormat
import com.google.jetpackcamera.core.camera.scan3d.ModelView
import com.google.jetpackcamera.core.camera.scan3d.ObjectEngine
import com.google.jetpackcamera.core.camera.scan3d.ObjectSize
import com.google.jetpackcamera.core.camera.scan3d.ScanEngine
import com.google.jetpackcamera.core.camera.scan3d.ScanMesh
import com.google.jetpackcamera.core.camera.scan3d.ScanSize
import com.google.jetpackcamera.core.camera.scan3d.lengthText
import com.google.jetpackcamera.core.camera.scan3d.saveMesh
import com.google.jetpackcamera.feature.preview.ardoodle.ArSurface
import com.google.jetpackcamera.feature.preview.ardoodle.rememberActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object Scan3dTokens {
    val Back = Color(0xAA000000)
    val Selected = Color(0xFFFFD54F)
    val Record = Color(0xFFE53935)
    const val NOTE_MILLIS = 3_000L
    const val LASER_ASPECT = 3f / 4f
}

private enum class Scan3dTab(val label: String) {
    SCAN("Scan"),
    OBJECT("Object"),
    MEASURE("Measure"),
    LASER("Laser")
}

/** FilmMaster: Phase 8, 3D Scan and Measure (Camera Tools). Each tab runs its own camera session. */
@Composable
fun Scan3dScreen(onNavigateBack: () -> Unit) {
    var tab by remember { mutableStateOf(Scan3dTab.SCAN) }
    // A scan or its model shouldn't be lost to a stray tap on another tab.
    var working by remember { mutableStateOf(false) }
    BackHandler(onBack = onNavigateBack)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (tab) {
            Scan3dTab.SCAN -> ScanTab(onWorking = { working = it })
            Scan3dTab.OBJECT -> ObjectTab(onWorking = { working = it })
            Scan3dTab.MEASURE -> MeasureTab()
            Scan3dTab.LASER -> LaserTab()
        }
        if (!working) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp)
            ) {
                Scan3dTab.entries.forEach { Chip(it.label, it == tab) { tab = it } }
                Chip("Close", false, onNavigateBack)
            }
        }
    }
}

// ---- 3D Scan ------------------------------------------------------------------------------------

@Composable
private fun BoxScope.ScanTab(onWorking: (Boolean) -> Unit) {
    val context = LocalContext.current
    val activity = rememberActivity()
    val engine = remember { ScanEngine(context.applicationContext) }
    val state by engine.state.collectAsState()
    var size by remember { mutableStateOf(ScanSize.MEDIUM) }
    DisposableEffect(Unit) {
        onDispose {
            onWorking(false)
            engine.release()
        }
    }
    val result = state.result
    LaunchedEffect(state.scanning, state.finishing, result) {
        onWorking(state.scanning || state.finishing || result != null)
    }
    if (result != null) {
        ModelResult(result, onAgain = engine::reset)
        return
    }
    LifecycleResumeEffect(Unit) {
        activity?.let { engine.resume(it) }
        onPauseOrDispose { engine.pause() }
    }
    BackHandler(enabled = state.scanning) { engine.reset() }
    ArSurface(
        engine,
        Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(ArDoodleEngine.ASPECT)
    )
    Note(
        when {
            !state.supported -> "This phone's ARCore has no distances to scan with"
            state.finishing -> "Making the model…"
            state.hint != null -> state.hint
            state.scanning && state.full -> "The scan is full. Tap to finish."
            state.scanning && state.waiting -> "Keep the phone moving. Distances come from movement."
            state.scanning -> "Move slowly around it · ${state.triangles / 1000}k triangles"
            state.empty -> "Nothing was scanned. Move around more next time."
            else -> "Pick a size, tap the button, then walk around it"
        },
        Modifier.align(Alignment.TopCenter).padding(top = if (state.scanning) 0.dp else 48.dp)
    )
    Controls {
        if (!state.scanning && !state.finishing) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScanSize.entries.forEach { Chip(it.label, it == size) { size = it } }
            }
        }
        Round(
            description = if (state.scanning) "Finish 3D scan" else "Start 3D scan",
            active = state.scanning,
            enabled = state.supported && !state.finishing && (state.ready || state.scanning)
        ) {
            if (state.scanning) engine.finish() else engine.start(size)
        }
    }
}

/**
 * Turns the finished model with the fingers, and saves or shares it. [onSavePhotos] saves the
 * photos it was made from; null when it wasn't made from photos.
 */
@Composable
private fun BoxScope.ModelResult(
    mesh: ScanMesh,
    onAgain: () -> Unit,
    onSavePhotos: (() -> Uri?)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clay by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember(mesh) { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var view by remember(mesh) { mutableStateOf<ModelView?>(null) }
    LaunchedEffect(note) {
        if (note != null && !saving) {
            delay(Scan3dTokens.NOTE_MILLIS)
            note = null
        }
    }

    fun save(work: () -> Uri?, then: (Uri) -> Unit = {}) {
        if (saving) return
        saving = true
        note = "Saving…"
        scope.launch {
            val uri = withContext(Dispatchers.IO) { work() }
            saving = false
            saved = saved || uri != null
            note = if (uri != null) "Saved to Documents/FilmMaster" else "Couldn't save it"
            uri?.let(then)
        }
    }

    fun leave() {
        if (saved || note == LEAVING) onAgain() else note = LEAVING
    }
    BackHandler { leave() }
    LifecycleResumeEffect(view) {
        view?.onResume()
        onPauseOrDispose { view?.onPause() }
    }
    AndroidView(
        factory = { ModelView(it, mesh).also { made -> view = made } },
        update = { it.clay = clay },
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(mesh) {
                awaitEachGesture {
                    awaitFirstDown()
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.count { it.pressed }
                        if (down == 0) break
                        val pan = event.calculatePan()
                        if (down == 1) {
                            view?.turnBy(pan.x, pan.y)
                        } else {
                            view?.moveBy(pan.x, pan.y, event.calculateZoom())
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
            }
    )
    val (low, high) = remember(mesh) { mesh.bounds() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.align(Alignment.TopCenter)
    ) {
        Note(
            note ?: ("${lengthText(high[0] - low[0])} wide\n" +
                "${lengthText(high[1] - low[1])} high\n${lengthText(high[2] - low[2])} deep")
        )
    }
    Controls {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Color", !clay) { clay = false }
            Chip("Shape", clay) { clay = true }
            Chip("Share", false) {
                save({ saveMesh(context, mesh, MeshFormat.GLB) }) { uri ->
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("model/gltf-binary")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Share 3D scan"))
                }
            }
            Chip("New Scan", false) { leave() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MeshFormat.entries.forEach { format ->
                Chip("Save ${format.name}", false) { save({ saveMesh(context, mesh, format) }) }
            }
            onSavePhotos?.let { Chip("Photos", false) { save(it) } }
        }
    }
}

private const val LEAVING = "Not saved. Do that again to drop this model."

// ---- Object -------------------------------------------------------------------------------------

@Composable
private fun BoxScope.ObjectTab(onWorking: (Boolean) -> Unit) {
    val context = LocalContext.current
    val activity = rememberActivity()
    val scope = rememberCoroutineScope()
    val engine = remember { ObjectEngine(context.applicationContext) }
    val state by engine.state.collectAsState()
    var size by remember { mutableStateOf(ObjectSize.SMALL) }
    var photosNote by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            onWorking(false)
            engine.release()
        }
    }
    val result = state.result
    val building = state.building
    LaunchedEffect(state.shooting, building == null, result) {
        onWorking(state.shooting || building != null || result != null)
    }
    if (result != null) {
        ModelResult(result, onAgain = engine::reset, onSavePhotos = engine::savePhotos)
        return
    }
    if (building != null) {
        // The camera rests, so the phone's graphics chip can do nothing but the model.
        BackHandler {}
        KeepScreenOn()
        Text(
            "Making the model… ${(building * 100).toInt()}%",
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.align(Alignment.Center)
        )
        return
    }
    LifecycleResumeEffect(Unit) {
        activity?.let { engine.resume(it) }
        onPauseOrDispose { engine.pause() }
    }
    BackHandler(enabled = state.shooting) { engine.reset() }
    Box(Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(ArDoodleEngine.ASPECT)) {
        ArSurface(engine, Modifier.fillMaxSize())
        Crosshair(state.aimed || state.shooting, Modifier.align(Alignment.Center))
    }
    Note(
        photosNote ?: when {
            state.hint != null -> state.hint
            state.shooting -> when (state.advice) {
                ObjectEngine.Advice.AIM -> "Keep the object in the middle"
                ObjectEngine.Advice.SLOWER -> "Slower, for sharp photos"
                ObjectEngine.Advice.FULL -> "That's plenty. Tap to finish."
                else -> "Walk around it, low and then higher · ${state.photos} photos"
            }
            state.failed -> "No model came out. Try more photos, and an object with more pattern."
            state.aimed -> "Put the ring on the object and tap the button"
            else -> "Move the phone slowly until the ring turns yellow"
        },
        Modifier.align(Alignment.TopCenter).padding(top = if (state.shooting) 0.dp else 48.dp)
    )
    Controls {
        if (state.shooting) {
            Coverage(state.covered, state.at)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ObjectSize.entries.forEach { Chip(it.label, it == size) { size = it } }
                if (state.failed) {
                    Chip("Save Photos", false) {
                        scope.launch {
                            val uri = withContext(Dispatchers.IO) { engine.savePhotos() }
                            photosNote =
                                if (uri != null) "Saved to Documents/FilmMaster" else "Couldn't save them"
                            delay(Scan3dTokens.NOTE_MILLIS)
                            photosNote = null
                        }
                    }
                }
            }
        }
        Round(
            description = if (state.shooting) "Finish object photos" else "Start object photos",
            active = state.shooting,
            enabled = if (state.shooting) {
                state.photos >= ObjectEngine.MIN_PHOTOS
            } else {
                state.ready && state.aimed
            }
        ) {
            if (state.shooting) engine.finish() else engine.start(size)
        }
    }
}

/** Which sides have photos, seen from above: the outer ring from low down, the inner from higher. */
@Composable
private fun Coverage(covered: List<Boolean>, at: Int?) = Canvas(
    Modifier
        .size(110.dp)
        .clip(CircleShape)
        .background(Scan3dTokens.Back)
        .semantics { contentDescription = "Sides photographed" }
) {
    val sides = ObjectEngine.SIDES
    val slice = 360f / sides
    covered.forEachIndexed { i, done ->
        val width = 12.dp.toPx()
        val inset = 10.dp.toPx() + if (i >= sides) width * 1.5f else 0f
        drawArc(
            color = when {
                i == at -> Color.White
                done -> Scan3dTokens.Selected
                else -> Color.DarkGray
            },
            // From the front, which is at the bottom, counterclockwise as seen from above.
            startAngle = 90f - (i % sides + 1) * slice + 2f,
            sweepAngle = slice - 4f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            style = stroke(width)
        )
    }
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

// ---- Measure ------------------------------------------------------------------------------------

@Composable
private fun BoxScope.MeasureTab() {
    val context = LocalContext.current
    val activity = rememberActivity()
    val engine = remember { MeasureEngine(context.applicationContext) }
    val state by engine.state.collectAsState()
    DisposableEffect(Unit) { onDispose { engine.close() } }
    LifecycleResumeEffect(Unit) {
        activity?.let { engine.resume(it) }
        onPauseOrDispose { engine.pause() }
    }
    BoxWithConstraints(
        Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(ArDoodleEngine.ASPECT)
    ) {
        ArSurface(engine, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            state.lines.forEach { line ->
                val from = Offset(line.fromX * size.width, line.fromY * size.height)
                val to = Offset(line.toX * size.width, line.toY * size.height)
                drawLine(Color.Black, from, to, 6.dp.toPx(), StrokeCap.Round)
                drawLine(Scan3dTokens.Selected, from, to, 3.dp.toPx(), StrokeCap.Round)
                drawCircle(Color.White, 5.dp.toPx(), from)
                if (!line.open) drawCircle(Color.White, 5.dp.toPx(), to)
            }
        }
        state.lines.forEach { line ->
            Label(
                lengthText(line.meters),
                Modifier.offset(
                    x = maxWidth * ((line.fromX + line.toX) / 2f).coerceIn(0.05f, 0.7f),
                    y = maxHeight * ((line.fromY + line.toY) / 2f).coerceIn(0.1f, 0.85f)
                )
            )
        }
        Crosshair(state.away != null, Modifier.align(Alignment.Center))
    }
    Note(
        state.hint ?: state.away?.let { "${lengthText(it)} away" }
            ?: "Move the phone slowly until the ring turns yellow",
        Modifier.align(Alignment.TopCenter).padding(top = 48.dp)
    )
    Controls {
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Chip("Undo", false, engine::undo)
            Round("Add measuring point", active = false, enabled = state.away != null) {
                engine.addPoint()
            }
            Chip("Clear", false, engine::clear)
        }
    }
}

// ---- Laser --------------------------------------------------------------------------------------

@Composable
private fun BoxScope.LaserTab() {
    val context = LocalContext.current
    val meter = remember { LaserMeter(context) }
    val reading by meter.reading.collectAsState()
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    LaunchedEffect(texture, resumed) {
        texture?.takeIf { resumed }?.let { meter.run(it) }
    }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                keepScreenOn = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(made: SurfaceTexture, w: Int, h: Int) {
                        texture = made
                    }

                    override fun onSurfaceTextureSizeChanged(made: SurfaceTexture, w: Int, h: Int) =
                        Unit

                    override fun onSurfaceTextureDestroyed(made: SurfaceTexture): Boolean {
                        texture = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(made: SurfaceTexture) = Unit
                }
            }
        },
        modifier = Modifier
            .align(Alignment.Center)
            .fillMaxWidth()
            .aspectRatio(Scan3dTokens.LASER_ASPECT)
    )
    Crosshair(reading is LaserMeter.Reading.Distance, Modifier.align(Alignment.Center))
    Controls {
        Text(
            when (val now = reading) {
                LaserMeter.Reading.Starting -> "Starting…"
                LaserMeter.Reading.Nothing -> "Nothing in range"
                LaserMeter.Reading.Unavailable -> "The laser isn't available. Use Measure."
                is LaserMeter.Reading.Distance -> lengthText(now.meters)
            },
            color = Color.White,
            style = MaterialTheme.typography.headlineMedium
        )
        Text(
            "From the back of the phone to what is in the middle",
            color = Color.LightGray,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ---- Pieces -------------------------------------------------------------------------------------

@Composable
private fun BoxScope.Controls(content: @Composable () -> Unit) = Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding()
        .padding(bottom = 24.dp)
) { content() }

@Composable
private fun Crosshair(found: Boolean, modifier: Modifier) = Canvas(modifier.size(36.dp)) {
    val color = if (found) Scan3dTokens.Selected else Color.White
    drawCircle(Color.Black, size.minDimension / 2f, style = stroke(4.dp.toPx()))
    drawCircle(color, size.minDimension / 2f, style = stroke(2.dp.toPx()))
    drawCircle(color, 2.dp.toPx())
}

private fun stroke(width: Float) = androidx.compose.ui.graphics.drawscope.Stroke(width)

@Composable
private fun Note(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    Text(
        text,
        color = Color.White,
        modifier = modifier
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Scan3dTokens.Back)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

@Composable
private fun Label(text: String, modifier: Modifier) = Text(
    text,
    color = Color.White,
    style = MaterialTheme.typography.labelLarge,
    modifier = modifier
        .clip(CircleShape)
        .background(Scan3dTokens.Back)
        .padding(horizontal = 10.dp, vertical = 4.dp)
)

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) = Text(
    label,
    color = if (selected) Color.Black else Color.White,
    style = MaterialTheme.typography.labelLarge,
    modifier = Modifier
        .clip(CircleShape)
        .background(if (selected) Scan3dTokens.Selected else Scan3dTokens.Back)
        .clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 8.dp)
)

@Composable
private fun Round(description: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) = Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
        .size(72.dp)
        .clip(CircleShape)
        .background(if (enabled) Color.White else Color.Gray)
        .clickable(enabled = enabled, onClick = onClick)
        .semantics { contentDescription = description }
) {
    if (active) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Scan3dTokens.Record)
        )
    }
}
