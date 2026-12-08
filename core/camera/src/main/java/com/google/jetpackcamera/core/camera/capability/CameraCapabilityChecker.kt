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
package com.google.jetpackcamera.core.camera.capability

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.concurrent.futures.await
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "CameraCapabilityChecker"

/** Diagonal of a 36 × 24 mm frame, for 35 mm-equivalent focal lengths. */
private const val FULL_FRAME_DIAGONAL_MM = 43.27f
private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val PIXELS_PER_MEGAPIXEL = 1_000_000.0

/** Codec profile values newer than some of the SDK levels FilmMaster builds for. */
private const val HEVC_MAIN10 = CodecProfileLevel.HEVCProfileMain10
private const val HEVC_MAIN10_HDR10 = CodecProfileLevel.HEVCProfileMain10HDR10
private const val HEVC_MAIN10_HDR10_PLUS = CodecProfileLevel.HEVCProfileMain10HDR10Plus
private const val MIME_APV = "video/apv"

/**
 * FilmMaster: reads what this phone's cameras open to third-party apps, for Phase 0's
 * capability check. It looks at every logical camera and every physical lens behind it, the
 * CameraX and Camera2 extensions, and the phone's video encoders.
 */
class CameraCapabilityChecker(private val context: Context) {

    private val cameraManager = context.getSystemService(CameraManager::class.java)

    private class CameraEntry(
        val id: String,
        val chars: CameraCharacteristics,
        val physical: List<CameraEntry>,
        val openableAlone: Boolean
    )

    suspend fun check(): CameraCapabilityReport = withContext(Dispatchers.IO) {
        val listedIds = cameraManager.cameraIdList.toList()
        val cameras = listedIds.map { id -> entryFor(id, listedIds) }
        val backCameras = cameras.filter { it.facing == CameraMetadata.LENS_FACING_BACK }
        val cameraXExtensions = cameraXExtensions()

        val sections = buildList {
            add(checklist(cameras, backCameras, cameraXExtensions))
            add(extensionsSection(cameras, cameraXExtensions))
            add(encodersSection())
            cameras.forEach { add(cameraSection(it)) }
        }

        CameraCapabilityReport(
            device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} " +
                "(API ${Build.VERSION.SDK_INT}), build ${Build.ID}",
            sections = sections,
            json = fullJson(cameras, cameraXExtensions).toString(2)
        )
    }

    private fun entryFor(id: String, listedIds: List<String>): CameraEntry {
        val chars = cameraManager.getCameraCharacteristics(id)
        val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chars.physicalCameraIds.sorted().map { physicalId ->
                CameraEntry(
                    id = physicalId,
                    chars = cameraManager.getCameraCharacteristics(physicalId),
                    physical = emptyList(),
                    openableAlone = physicalId in listedIds
                )
            }
        } else {
            emptyList()
        }
        return CameraEntry(id, chars, physical, openableAlone = true)
    }

    // ---------------------------------------------------------------------------------------
    // The FilmMaster checklist: one line per roadmap question, answered for the back cameras.
    // ---------------------------------------------------------------------------------------

    private fun checklist(
        cameras: List<CameraEntry>,
        back: List<CameraEntry>,
        cameraXExtensions: Map<String, List<String>>
    ): CapabilitySection {
        val backAll = back + back.flatMap { it.physical }
        val mainBack = back.firstOrNull()

        fun anyBack(capability: Int) = backAll.any { capability in it.capabilities }

        val items = buildList {
            add(
                CapabilityItem(
                    "Manual ISO and shutter speed",
                    anyBack(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR),
                    mainBack?.let { "${isoRange(it) ?: "?"}; ${shutterRange(it) ?: "?"}" }
                )
            )
            add(
                CapabilityItem(
                    "Manual focus",
                    anyBack(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) &&
                        (mainBack?.minFocusDiopters ?: 0f) > 0f,
                    mainBack?.let { focusDetail(it) }
                )
            )
            add(
                CapabilityItem(
                    "Manual white balance",
                    anyBack(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING),
                    mainBack?.let { "AWB modes: ${awbModes(it)}" }
                )
            )
            add(
                CapabilityItem(
                    "RAW (DNG)",
                    anyBack(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW),
                    mainBack?.map?.let { sizesDetail(it, ImageFormat.RAW_SENSOR) }
                )
            )
            add(
                CapabilityItem(
                    "50 MP full-sensor mode",
                    backAll.any { it.ultraHighRes },
                    backAll.firstNotNullOfOrNull { maxResDetail(it) }
                )
            )
            add(
                CapabilityItem(
                    "Separate lenses behind the back camera",
                    back.any { it.physical.isNotEmpty() },
                    back.joinToString("; ") { logical ->
                        "camera ${logical.id}: " + if (logical.physical.isEmpty()) {
                            "no physical lenses listed"
                        } else {
                            logical.physical.joinToString { lensSummary(it) }
                        }
                    }
                )
            )
            add(
                CapabilityItem(
                    "Each lens can be opened on its own",
                    back.flatMap { it.physical }.any { it.openableAlone },
                    back.flatMap { it.physical }.joinToString {
                        "${it.id}: ${if (it.openableAlone) "yes" else "no"}"
                    }.ifEmpty { null }
                )
            )
            add(
                CapabilityItem(
                    "High-speed video (slow motion)",
                    anyBack(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO),
                    backAll.firstNotNullOfOrNull { highSpeedDetail(it) }
                )
            )
            add(
                CapabilityItem(
                    "10-bit video",
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        anyBack(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT),
                    mainBack?.let { dynamicRangeDetail(it) }
                )
            )
            val profiles = mainBack?.let { dynamicRanges(it) }.orEmpty()
            add(CapabilityItem("HDR10 from the camera", "HDR10" in profiles))
            add(CapabilityItem("HDR10+ from the camera", "HDR10+" in profiles))
            add(
                CapabilityItem(
                    "Dolby Vision from the camera",
                    profiles.any { it.startsWith("Dolby") }
                )
            )
            add(
                CapabilityItem(
                    "Ultra HDR photos (JPEG_R)",
                    mainBack?.map?.let { hasJpegR(it) } ?: false
                )
            )
            add(
                CapabilityItem(
                    "HEIF photos from the camera",
                    mainBack?.map?.let { hasHeic(it) } ?: false
                )
            )
            add(
                CapabilityItem(
                    "Low Light Boost",
                    backAll.any { lowLightBoost(it) }
                )
            )
            add(
                CapabilityItem(
                    "Preview stabilization",
                    mainBack?.let { previewStabilization(it) } ?: false,
                    mainBack?.let { "modes: ${stabilizationModes(it)}" }
                )
            )
            add(
                CapabilityItem(
                    "Optical image stabilization",
                    backAll.any { it.hasOis }
                )
            )
            add(
                CapabilityItem(
                    "Front and back cameras at once",
                    concurrentCameras().isNotEmpty(),
                    concurrentCameras().joinToString("; ") { it.sorted().joinToString("+") }
                        .ifEmpty { null }
                )
            )
            add(
                CapabilityItem(
                    "Auto framing",
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        cameras.any {
                            it.chars.get(CameraCharacteristics.CONTROL_AUTOFRAMING_AVAILABLE) == true
                        }
                )
            )
            add(
                CapabilityItem(
                    "CameraX extensions (back)",
                    cameraXExtensions["back"].orEmpty().isNotEmpty(),
                    cameraXExtensions["back"].orEmpty().joinToString().ifEmpty { "none" }
                )
            )
            add(
                CapabilityItem(
                    "CameraX extensions (front)",
                    cameraXExtensions["front"].orEmpty().isNotEmpty(),
                    cameraXExtensions["front"].orEmpty().joinToString().ifEmpty { "none" }
                )
            )
        }
        return CapabilitySection("FilmMaster checklist", items)
    }

    // ---------------------------------------------------------------------------------------
    // Extensions and encoders
    // ---------------------------------------------------------------------------------------

    private suspend fun cameraXExtensions(): Map<String, List<String>> = try {
        val provider = ProcessCameraProvider.getInstance(context).await()
        val manager = ExtensionsManager.getInstanceAsync(context, provider).await()
        mapOf(
            "back" to CameraSelector.DEFAULT_BACK_CAMERA,
            "front" to CameraSelector.DEFAULT_FRONT_CAMERA
        ).mapValues { (_, selector) ->
            if (!provider.hasCamera(selector)) {
                emptyList()
            } else {
                CAMERAX_EXTENSION_MODES.filter { (mode, _) ->
                    manager.isExtensionAvailable(selector, mode)
                }.map { it.second }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not query CameraX extensions", e)
        emptyMap()
    }

    private fun camera2Extensions(id: String): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                cameraManager.getCameraExtensionCharacteristics(id).supportedExtensions
                    .map { CAMERA2_EXTENSION_NAMES[it] ?: "extension $it" }
            } catch (e: Exception) {
                Log.w(TAG, "Could not query Camera2 extensions for camera $id", e)
                emptyList()
            }
        } else {
            emptyList()
        }

    private fun extensionsSection(
        cameras: List<CameraEntry>,
        cameraXExtensions: Map<String, List<String>>
    ): CapabilitySection {
        val items = buildList {
            for ((side, modes) in cameraXExtensions) {
                add(
                    CapabilityItem(
                        "CameraX, $side camera",
                        modes.isNotEmpty(),
                        modes.joinToString().ifEmpty { "none" }
                    )
                )
            }
            for (camera in cameras) {
                val modes = camera2Extensions(camera.id)
                add(
                    CapabilityItem(
                        "Camera2, camera ${camera.id} (${facingName(camera.facing)})",
                        modes.isNotEmpty(),
                        modes.joinToString().ifEmpty { "none" }
                    )
                )
            }
        }
        return CapabilitySection("Extensions", items)
    }

    private fun encodersSection(): CapabilitySection {
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder }

        fun encodersFor(mime: String) = encoders.filter { info ->
            info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }

        fun hasProfile(mime: String, profile: Int) = encodersFor(mime).any { info ->
            info.getCapabilitiesForType(mime).profileLevels.any { it.profile == profile }
        }

        fun names(mime: String) = encodersFor(mime).joinToString { it.name }.ifEmpty { null }

        val items = listOf(
            CapabilityItem("H.264 (AVC)", encodersFor("video/avc").isNotEmpty(), names("video/avc")),
            CapabilityItem(
                "HEVC (H.265)",
                encodersFor("video/hevc").isNotEmpty(),
                names("video/hevc")
            ),
            CapabilityItem("HEVC 10-bit (Main10)", hasProfile("video/hevc", HEVC_MAIN10)),
            CapabilityItem("HEVC HDR10", hasProfile("video/hevc", HEVC_MAIN10_HDR10)),
            CapabilityItem("HEVC HDR10+", hasProfile("video/hevc", HEVC_MAIN10_HDR10_PLUS)),
            CapabilityItem(
                "AV1",
                encodersFor("video/av01").isNotEmpty(),
                names("video/av01")
            ),
            CapabilityItem(
                "APV (pro video codec)",
                encodersFor(MIME_APV).isNotEmpty(),
                names(MIME_APV)
            ),
            CapabilityItem(
                "AAC audio",
                encodersFor("audio/mp4a-latm").isNotEmpty(),
                names("audio/mp4a-latm")
            )
        )
        return CapabilitySection("Video and audio encoders", items)
    }

    // ---------------------------------------------------------------------------------------
    // Per-camera detail
    // ---------------------------------------------------------------------------------------

    private fun cameraSection(camera: CameraEntry): CapabilitySection {
        val items = buildList {
            addAll(cameraItems(camera))
            for (lens in camera.physical) {
                add(CapabilityItem("Physical lens ${lens.id}", null, lensSummary(lens)))
                add(
                    CapabilityItem(
                        "    Lens ${lens.id} capabilities",
                        null,
                        capabilityNames(lens).joinToString()
                    )
                )
                add(
                    CapabilityItem(
                        "    Lens ${lens.id} can be opened on its own",
                        lens.openableAlone
                    )
                )
                maxResDetail(lens)?.let {
                    add(CapabilityItem("    Lens ${lens.id} full-sensor mode", true, it))
                }
                lens.map?.let { map ->
                    add(
                        CapabilityItem(
                            "    Lens ${lens.id} RAW",
                            ImageFormat.RAW_SENSOR in map.outputFormats,
                            sizesDetail(map, ImageFormat.RAW_SENSOR)
                        )
                    )
                }
            }
        }
        return CapabilitySection(
            "Camera ${camera.id} · ${facingName(camera.facing)}",
            items
        )
    }

    private fun cameraItems(camera: CameraEntry): List<CapabilityItem> = buildList {
        add(CapabilityItem("Hardware level", null, hardwareLevel(camera)))
        add(CapabilityItem("Capabilities", null, capabilityNames(camera).joinToString()))
        add(CapabilityItem("Lens", null, lensSummary(camera)))
        isoRange(camera)?.let { add(CapabilityItem("ISO", null, it)) }
        shutterRange(camera)?.let { add(CapabilityItem("Shutter speed", null, it)) }
        add(CapabilityItem("Focus", null, focusDetail(camera)))
        camera.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { range ->
            val step = camera.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            add(CapabilityItem("Exposure compensation", null, "$range steps of $step EV"))
        }
        add(CapabilityItem("White balance modes", null, awbModes(camera)))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            camera.chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                add(CapabilityItem("Zoom ratio", null, "${it.lower}× to ${it.upper}×"))
            }
        }
        camera.map?.let { map ->
            add(CapabilityItem("JPEG", null, sizesDetail(map, ImageFormat.JPEG)))
            add(
                CapabilityItem(
                    "RAW",
                    ImageFormat.RAW_SENSOR in map.outputFormats,
                    sizesDetail(map, ImageFormat.RAW_SENSOR)
                )
            )
            add(CapabilityItem("Ultra HDR (JPEG_R)", hasJpegR(map)))
            add(CapabilityItem("HEIF", hasHeic(map)))
        }
        maxResDetail(camera)?.let { add(CapabilityItem("Full-sensor mode", true, it)) }
        add(CapabilityItem("Frame rate ranges", null, fpsRanges(camera)))
        highSpeedDetail(camera)?.let { add(CapabilityItem("High-speed video", true, it)) }
        add(CapabilityItem("Dynamic range profiles", null, dynamicRangeDetail(camera)))
        colorSpaces(camera)?.let { add(CapabilityItem("Color spaces", null, it)) }
        add(CapabilityItem("Stabilization", null, stabilizationModes(camera)))
        add(CapabilityItem("Optical stabilization", camera.hasOis))
        add(CapabilityItem("Low Light Boost", lowLightBoost(camera)))
        add(
            CapabilityItem(
                "Flash",
                camera.chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                torchStrength(camera)
            )
        )
        add(CapabilityItem("Face detection", null, faceDetectModes(camera)))
    }

    // ---------------------------------------------------------------------------------------
    // Readers for single characteristics
    // ---------------------------------------------------------------------------------------

    private val CameraEntry.facing: Int?
        get() = chars.get(CameraCharacteristics.LENS_FACING)

    private val CameraEntry.capabilities: IntArray
        get() = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)

    private val CameraEntry.map: StreamConfigurationMap?
        get() = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

    private val CameraEntry.minFocusDiopters: Float?
        get() = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)

    private val CameraEntry.hasOis: Boolean
        get() = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true

    private val CameraEntry.ultraHighRes: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in
            capabilities

    private fun isoRange(camera: CameraEntry): String? =
        camera.chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let {
            "ISO ${it.lower}–${it.upper}"
        }

    private fun shutterRange(camera: CameraEntry): String? =
        camera.chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let {
            "shutter ${shutterName(it.lower)} to ${shutterName(it.upper)}"
        }

    private fun shutterName(nanos: Long): String {
        val seconds = nanos / NANOS_PER_SECOND
        return if (seconds >= 1.0) {
            "${"%.1f".format(seconds)} s"
        } else {
            "1/${(1.0 / seconds).roundToInt()} s"
        }
    }

    private fun focusDetail(camera: CameraEntry): String {
        val diopters = camera.minFocusDiopters ?: 0f
        if (diopters <= 0f) return "fixed focus"
        val closestCm = (100f / diopters).roundToInt()
        val calibration =
            when (camera.chars.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)) {
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> "calibrated"
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> "approximate"
                else -> "uncalibrated"
            }
        return "closest about $closestCm cm ($diopters diopters, $calibration)"
    }

    private fun awbModes(camera: CameraEntry): String =
        camera.chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
            ?.joinToString { AWB_MODE_NAMES[it] ?: "mode $it" } ?: "unknown"

    private fun lensSummary(camera: CameraEntry): String {
        val focal = camera.chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull()
        val aperture = camera.chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.joinToString("/") { "f/$it" }
        val sensor = camera.chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val pixels = camera.chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val equivalent = if (focal != null && sensor != null) {
            val diagonal = sqrt(sensor.width * sensor.width + sensor.height * sensor.height)
            "${(focal * FULL_FRAME_DIAGONAL_MM / diagonal).roundToInt()} mm equiv."
        } else {
            null
        }
        return listOfNotNull(
            "${facingName(camera.facing)} ${camera.id}",
            focal?.let { "$it mm" },
            equivalent,
            aperture,
            pixels?.let { "${it.width}×${it.height} (${megapixels(it)} MP)" }
        ).joinToString(", ")
    }

    private fun maxResDetail(camera: CameraEntry): String? {
        if (!camera.ultraHighRes || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val array = camera.chars.get(
            CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION
        )
        val map = camera.chars.get(
            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION
        )
        val jpeg = map?.let { largest(it, ImageFormat.JPEG) }
        val raw = map?.let { largest(it, ImageFormat.RAW_SENSOR) }
        return listOfNotNull(
            "lens ${camera.id}",
            array?.let { "sensor ${it.width}×${it.height} (${megapixels(it)} MP)" },
            jpeg?.let { "JPEG up to ${it.width}×${it.height}" },
            raw?.let { "RAW up to ${it.width}×${it.height}" }
        ).joinToString(", ")
    }

    private fun highSpeedDetail(camera: CameraEntry): String? {
        if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO !in
            camera.capabilities
        ) {
            return null
        }
        val map = camera.map ?: return null
        val byFps = map.highSpeedVideoFpsRanges
            .filter { it.lower == it.upper }
            .map { it.upper }
            .distinct()
            .sorted()
            .map { fps ->
                val sizes = map.getHighSpeedVideoSizesFor(Range(fps, fps))
                "$fps fps up to ${sizes.maxByOrNull { it.width * it.height }?.let { sizeName(it) }}"
            }
        return "camera ${camera.id}: " + byFps.joinToString("; ").ifEmpty { "no fixed rates" }
    }

    private fun fpsRanges(camera: CameraEntry): String =
        camera.chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.joinToString { "${it.lower}–${it.upper}" } ?: "unknown"

    private fun dynamicRanges(camera: CameraEntry): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return emptyList()
        val profiles = camera.chars.get(
            CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES
        ) ?: return emptyList()
        return profiles.supportedProfiles.sorted().map { DYNAMIC_RANGE_NAMES[it] ?: "profile $it" }
    }

    private fun dynamicRangeDetail(camera: CameraEntry): String =
        dynamicRanges(camera).joinToString().ifEmpty { "standard only" }

    private fun colorSpaces(camera: CameraEntry): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val profiles = camera.chars.get(
            CameraCharacteristics.REQUEST_AVAILABLE_COLOR_SPACE_PROFILES
        ) ?: return null
        return profiles.getSupportedColorSpaces(ImageFormat.UNKNOWN).joinToString { it.name }
    }

    private fun stabilizationModes(camera: CameraEntry): String =
        camera.chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.joinToString { STABILIZATION_NAMES[it] ?: "mode $it" } ?: "unknown"

    private fun previewStabilization(camera: CameraEntry): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            camera.chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) ==
            true

    private fun lowLightBoost(camera: CameraEntry): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            camera.chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.contains(
                CameraMetadata.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY
            ) == true

    private fun torchStrength(camera: CameraEntry): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val max = camera.chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
        return max?.takeIf { it > 1 }?.let { "torch brightness levels: $it" }
    }

    private fun faceDetectModes(camera: CameraEntry): String =
        camera.chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
            ?.joinToString { FACE_DETECT_NAMES[it] ?: "mode $it" } ?: "unknown"

    private fun hardwareLevel(camera: CameraEntry): String =
        when (camera.chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "unknown"
        }

    private fun capabilityNames(camera: CameraEntry): List<String> =
        camera.capabilities.map { CAPABILITY_NAMES[it] ?: "capability $it" }

    private fun concurrentCameras(): Set<Set<String>> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            cameraManager.concurrentCameraIds
        } else {
            emptySet()
        }

    private fun hasJpegR(map: StreamConfigurationMap): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ImageFormat.JPEG_R in map.outputFormats

    private fun hasHeic(map: StreamConfigurationMap): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ImageFormat.HEIC in map.outputFormats

    private fun largest(map: StreamConfigurationMap, format: Int): Size? =
        if (format in map.outputFormats) {
            map.getOutputSizes(format)?.maxByOrNull { it.width.toLong() * it.height }
        } else {
            null
        }

    private fun sizesDetail(map: StreamConfigurationMap, format: Int): String =
        largest(map, format)?.let { "up to ${sizeName(it)}" } ?: "not offered"

    private fun sizeName(size: Size) = "${size.width}×${size.height} (${megapixels(size)} MP)"

    private fun megapixels(size: Size): String =
        "%.1f".format(size.width.toLong() * size.height / PIXELS_PER_MEGAPIXEL)

    private fun facingName(facing: Int?): String = when (facing) {
        CameraMetadata.LENS_FACING_BACK -> "back"
        CameraMetadata.LENS_FACING_FRONT -> "front"
        CameraMetadata.LENS_FACING_EXTERNAL -> "external"
        else -> "unknown"
    }

    // ---------------------------------------------------------------------------------------
    // Full JSON report
    // ---------------------------------------------------------------------------------------

    private fun fullJson(
        cameras: List<CameraEntry>,
        cameraXExtensions: Map<String, List<String>>
    ): JSONObject = JSONObject().apply {
        put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        put("android", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT)
        put("build", Build.DISPLAY)
        put("cameraXExtensions", JSONObject(cameraXExtensions.mapValues { JSONArray(it.value) }))
        put(
            "concurrentCameraIds",
            JSONArray(concurrentCameras().map { JSONArray(it.sorted()) })
        )
        put(
            "cameras",
            JSONArray(
                cameras.map { camera ->
                    cameraJson(camera).apply {
                        put("camera2Extensions", JSONArray(camera2Extensions(camera.id)))
                        put("physicalCameras", JSONArray(camera.physical.map { cameraJson(it) }))
                    }
                }
            )
        )
    }

    private fun cameraJson(camera: CameraEntry): JSONObject = JSONObject().apply {
        put("id", camera.id)
        put("openableAlone", camera.openableAlone)
        val characteristics = JSONObject()
        for (key in camera.chars.keys.sortedBy { it.name }) {
            val value = try {
                camera.chars.get(key)
            } catch (e: Exception) {
                "error: ${e.message}"
            }
            characteristics.put(key.name, describe(value))
        }
        put("characteristics", characteristics)
        camera.map?.let { put("streamConfigurationMap", it.toString()) }
    }

    private fun describe(value: Any?): String = when (value) {
        null -> "null"
        is IntArray -> value.contentToString()
        is LongArray -> value.contentToString()
        is FloatArray -> value.contentToString()
        is DoubleArray -> value.contentToString()
        is BooleanArray -> value.contentToString()
        is ByteArray -> value.contentToString()
        is Array<*> -> value.contentDeepToString()
        else -> value.toString()
    }

    private companion object {
        val CAMERAX_EXTENSION_MODES = listOf(
            ExtensionMode.AUTO to "Auto",
            ExtensionMode.BOKEH to "Bokeh",
            ExtensionMode.HDR to "HDR",
            ExtensionMode.NIGHT to "Night",
            ExtensionMode.FACE_RETOUCH to "Face Retouch"
        )

        // CameraExtensionCharacteristics.EXTENSION_* values.
        val CAMERA2_EXTENSION_NAMES = mapOf(
            0 to "Auto",
            1 to "Face Retouch",
            2 to "Bokeh",
            3 to "HDR",
            4 to "Night"
        )

        val CAPABILITY_NAMES = mapOf(
            0 to "BACKWARD_COMPATIBLE",
            1 to "MANUAL_SENSOR",
            2 to "MANUAL_POST_PROCESSING",
            3 to "RAW",
            4 to "PRIVATE_REPROCESSING",
            5 to "READ_SENSOR_SETTINGS",
            6 to "BURST_CAPTURE",
            7 to "YUV_REPROCESSING",
            8 to "DEPTH_OUTPUT",
            9 to "CONSTRAINED_HIGH_SPEED_VIDEO",
            10 to "MOTION_TRACKING",
            11 to "LOGICAL_MULTI_CAMERA",
            12 to "MONOCHROME",
            13 to "SECURE_IMAGE_DATA",
            14 to "SYSTEM_CAMERA",
            15 to "OFFLINE_PROCESSING",
            16 to "ULTRA_HIGH_RESOLUTION_SENSOR",
            17 to "REMOSAIC_REPROCESSING",
            18 to "DYNAMIC_RANGE_TEN_BIT",
            19 to "STREAM_USE_CASE",
            20 to "COLOR_SPACE_PROFILES"
        )

        val AWB_MODE_NAMES = mapOf(
            0 to "off (manual)",
            1 to "auto",
            2 to "incandescent",
            3 to "fluorescent",
            4 to "warm fluorescent",
            5 to "daylight",
            6 to "cloudy",
            7 to "twilight",
            8 to "shade"
        )

        val STABILIZATION_NAMES = mapOf(0 to "off", 1 to "on", 2 to "preview stabilization")

        val FACE_DETECT_NAMES = mapOf(0 to "off", 1 to "simple", 2 to "full")

        // DynamicRangeProfiles constants (API 33).
        val DYNAMIC_RANGE_NAMES = mapOf(
            DynamicRangeProfiles.STANDARD to "Standard",
            DynamicRangeProfiles.HLG10 to "HLG10",
            DynamicRangeProfiles.HDR10 to "HDR10",
            DynamicRangeProfiles.HDR10_PLUS to "HDR10+",
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF to "Dolby Vision 10-bit",
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF_PO to "Dolby Vision 10-bit PO",
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM to "Dolby Vision 10-bit OEM",
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM_PO to "Dolby Vision 10-bit OEM PO",
            DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF to "Dolby Vision 8-bit",
            DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF_PO to "Dolby Vision 8-bit PO",
            DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM to "Dolby Vision 8-bit OEM",
            DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM_PO to "Dolby Vision 8-bit OEM PO"
        )
    }
}
