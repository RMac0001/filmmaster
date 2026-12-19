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
package com.google.jetpackcamera.feature.preview.smart

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** FilmMaster: Sky Guide's switch, in Motion's Camera Tools while Astro is chosen. */
object SkyGuide {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(value: Boolean) {
        _on.value = value
    }
}

private object SkyGuideTokens {
    /** The viewfinder's width, in degrees, at 1x in portrait (the main lens's short side). */
    const val VIEW_DEGREES = 56.0
    val Line = Color(0x99FFFFFF)
    val Star = Color(0xFFFFFFFF)
    val Compass = Color(0xFFFFD54F)
    const val LINE_DP = 1.5f
    const val STAR_DP = 2.5f
    const val LABEL_SP = 13f
    const val NAME_SP = 11f
}

/** Turns sky positions (right ascension, declination) into directions for a place and time. */
internal object SkyMath {
    private const val J2000 = 2451545.0
    private const val UNIX_EPOCH_JD = 2440587.5
    private const val MS_PER_DAY = 86_400_000.0

    /** Local sidereal time in degrees. */
    fun siderealDegrees(timeMillis: Long, longitude: Double): Double {
        val jd = timeMillis / MS_PER_DAY + UNIX_EPOCH_JD
        val gmst = 280.46061837 + 360.98564736629 * (jd - J2000)
        return ((gmst + longitude) % 360.0 + 360.0) % 360.0
    }

    /** Altitude and azimuth (from north, toward east), both in radians. */
    fun altAz(raHours: Double, decDegrees: Double, latitude: Double, lstDegrees: Double): Pair<Double, Double> {
        val ha = Math.toRadians(lstDegrees - raHours * 15.0)
        val dec = Math.toRadians(decDegrees)
        val lat = Math.toRadians(latitude)
        val alt = asin(sin(dec) * sin(lat) + cos(dec) * cos(lat) * cos(ha))
        val az = atan2(-cos(dec) * sin(ha), sin(dec) * cos(lat) - cos(dec) * sin(lat) * cos(ha))
        return alt to az
    }
}

/**
 * FilmMaster: constellation lines over the viewfinder, from the phone's rotation sensor, its
 * last known location and the time. Shown in Motion's Astro style when Sky Guide is on.
 */
@Composable
internal fun SkyGuideOverlay(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val location = remember { lastLocation(context) }
    var rotation by remember { mutableStateOf<FloatArray?>(null) }
    DisposableEffect(Unit) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val m = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(m, event.values)
                rotation = m
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sensors?.unregisterListener(listener) }
    }
    Box(modifier.fillMaxSize()) {
        if (location == null) {
            Text(
                "Sky Guide needs your location: turn on Location, then open Google Maps once",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xAA000000))
                    .padding(12.dp)
            )
            return@Box
        }
        val declination = remember(location) {
            GeomagneticField(
                location.latitude.toFloat(),
                location.longitude.toFloat(),
                location.altitude.toFloat(),
                System.currentTimeMillis()
            ).declination.toDouble()
        }
        val r = rotation ?: return@Box
        Canvas(Modifier.fillMaxSize()) {
            drawSky(r, location, declination)
        }
    }
}

private fun DrawScope.drawSky(r: FloatArray, location: Location, declination: Double) {
    val lst = SkyMath.siderealDegrees(System.currentTimeMillis(), location.longitude)
    val f = (size.width / 2f) / tan(Math.toRadians(SkyGuideTokens.VIEW_DEGREES / 2)).toFloat()
    val cx = size.width / 2f
    val cy = size.height / 2f

    // Where a direction (altitude, true azimuth) lands on screen, or null behind the camera.
    fun project(alt: Double, trueAz: Double): Offset? {
        val az = trueAz - Math.toRadians(declination)
        val e = cos(alt) * sin(az)
        val n = cos(alt) * cos(az)
        val u = sin(alt)
        // Device = R^T * world; the back camera looks along the device's -Z.
        val dx = r[0] * e + r[3] * n + r[6] * u
        val dy = r[1] * e + r[4] * n + r[7] * u
        val dz = r[2] * e + r[5] * n + r[8] * u
        val forward = -dz
        if (forward < 0.15) return null
        return Offset((cx + f * dx / forward).toFloat(), (cy - f * dy / forward).toFloat())
    }

    val points = HashMap<String, Offset?>()
    fun star(name: String): Offset? = points.getOrPut(name) {
        val s = SkyCatalog.stars[name] ?: return@getOrPut null
        val (alt, az) = SkyMath.altAz(s.raHours, s.decDegrees, location.latitude, lst)
        project(alt, az)
    }

    val lineWidth = SkyGuideTokens.LINE_DP * density
    val labelPaint = Paint().apply {
        color = android.graphics.Color.WHITE
        textSize = SkyGuideTokens.LABEL_SP * density
        typeface = Typeface.DEFAULT_BOLD
        isAntiAlias = true
        setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK)
    }
    val namePaint = Paint(labelPaint).apply {
        textSize = SkyGuideTokens.NAME_SP * density
        typeface = Typeface.DEFAULT
    }
    for (c in SkyCatalog.constellations) {
        val seen = ArrayList<Offset>()
        for ((a, b) in c.lines) {
            val pa = star(a) ?: continue
            val pb = star(b) ?: continue
            drawLine(SkyGuideTokens.Line, pa, pb, lineWidth)
            seen += pa
            seen += pb
        }
        if (seen.isNotEmpty()) {
            val x = seen.map { it.x }.average().toFloat()
            val y = seen.maxOf { it.y } + labelPaint.textSize * 1.4f
            if (x in 0f..size.width && y in 0f..size.height) {
                drawContext.canvas.nativeCanvas.drawText(
                    c.name, x - labelPaint.measureText(c.name) / 2, y, labelPaint
                )
            }
        }
    }
    for (s in SkyCatalog.stars.values) {
        val p = star(s.name) ?: continue
        if (p.x !in 0f..size.width || p.y !in 0f..size.height) continue
        drawCircle(SkyGuideTokens.Star, SkyGuideTokens.STAR_DP * density, p)
        if (s.named) {
            drawContext.canvas.nativeCanvas.drawText(s.name, p.x + 8 * density, p.y - 6 * density, namePaint)
        }
    }
    // The horizon's compass points, to find your way to a constellation.
    val compassPaint = Paint(labelPaint).apply { color = 0xFFFFD54F.toInt() }
    listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (label, deg) ->
        val p = project(0.0, Math.toRadians(deg)) ?: return@forEach
        if (p.x in 0f..size.width && p.y in 0f..size.height) {
            drawCircle(SkyGuideTokens.Compass, 3 * density, p)
            drawContext.canvas.nativeCanvas.drawText(label, p.x + 6 * density, p.y - 6 * density, compassPaint)
        }
    }
}

@SuppressLint("MissingPermission")
private fun lastLocation(context: Context): Location? {
    val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    if (!granted) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    return manager.getProviders(true)
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
}
