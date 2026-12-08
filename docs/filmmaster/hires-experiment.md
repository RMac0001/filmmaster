# High-resolution experiment (Phase 0b)

**Result (Dec 8, 2026): no route to unbinned 50 MP was found.** The vendor binning key is accepted and does change the sensor mode, but both modes it picks are 4080×3072 with the full field of view. The official maximum-resolution route is rejected by the camera service before it reaches the sensor.

Phone: Pixel 10 Pro XL, Android 17, build DP21.261120.006. Main sensor: BOITATA, physical camera 2 behind logical camera 0.
Code: `core/camera/.../lab/HiResExperiment.kt`, debug-only screen Settings → Phone Check → Lab: High-Resolution Test. Raw results are saved on the phone in `cache/hires/` (`results.txt`, `results.json`, one grayscale preview per stream).

## Vendor keys

| Key | Found as | Request key | Session key |
| --- | --- | --- | --- |
| Binning mode | `com.google.internal.SensorBinningMode` (byte) | yes | yes |
| First-party app flag | `com.google.internal.IsCameraApp1P` (byte) | yes | yes |
| Binning factor result | `com.google.pixel.experimental2025.sensorBinningFactor` (byte) | result key | — |

The keys are set on logical camera 0's request and session parameters; none of them is a physical-camera request key.

## Trials

Each trial streamed physical camera 2 with a RAW_SENSOR and a YUV output, let auto exposure settle for 1.2 s, then captured one frame.

| Trial | Session | Image sizes | ISO (at 1/30 s) | Sensor mode chosen by the driver | Field of view |
| --- | --- | --- | --- | --- | --- |
| 1a no vendor keys | configured | RAW and YUV 4080×3072 | 333 | 15 (see note) | full |
| 1b SensorBinningMode=0 | configured | 4080×3072 | 333 | 15 (see note) | full |
| 1b SensorBinningMode=1 | configured | 4080×3072 | 814 | 0 (see note) | full |
| 1b SensorBinningMode=2 | configured | 4080×3072 | 846 | 0 | full |
| 2a IsCameraApp1P=1 | configured | 4080×3072 | 333 (1/24 s) | 15 | full |
| 2b SensorBinningMode=0 + 1P | configured | 4080×3072 | 333 (1/24 s) | 15 | full |
| 2b SensorBinningMode=1 + 1P | configured | 4080×3072 | 689 (1/24 s) | 0 | full |
| 2b SensorBinningMode=2 + 1P | configured | 4080×3072 | 706 (1/24 s) | 0 | full |
| 3a 8160×6144 RAW, max-resolution pixel mode | **rejected** | — | — | — | — |
| 3b same + 1P | **rejected** | — | — | — | — |
| 3c same + 1P + SensorBinningMode 0, 1, 2 | **rejected** | — | — | — | — |

Note: the driver log was captured from trial 1b (mode 2) onward. Mode 15 for 1a and 1b (mode 0), and mode 0 for 1b (mode 1), are inferred from trials with the same keys and the same ISO.

`sensorBinningFactor` was absent from both the logical and the physical capture results in every trial, and `SENSOR_RAW_BINNING_FACTOR_USED` was null.

## What the driver log shows

- With no key or `SensorBinningMode=0`, the driver gets `request_binning_mode = false` and picks sensor mode 15. With 1 or 2 it gets `request_binning_mode = true`, logs "disable Roshi in sensor binning mode" and picks sensor mode 0. Both modes are 4080×3072 at up to 30 fps.
- In binning mode, auto exposure needs about 2.5× the ISO for the same scene, so mode 15 is the more sensitive one. It is probably an in-sensor HDR or dual-gain mode ("Roshi"; the camera reports `in_sensor_hdr: 1`), not an unbinned mode.
- Every session reports the camera as `remosaic: 0, max_resolution: 0`. The driver has `is_high_resolution_mode` and `is_high_resolution_standalone_mode` flags, but nothing a third-party app can set turned them on.
- `IsCameraApp1P=1` changed only the exposure choice (1/24 s instead of 1/30 s at the same ISO). It did not unlock another sensor mode.

## Why the official route fails

The camera service rejects the 8160×6144 RAW stream before the session is created:

```
cameraserver: checkAndOverrideSensorPixelModesUsed: ANDROID_SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION set by client, but stream f: 32 size 8160 x 6144 isn't present in default stream configuration map
cameraserver: createConfiguredSurface: Camera 0: sensor pixel modes for stream with format 0x20 are not valid
```

It checks the stream against logical camera 0's size list. Only physical cameras 2, 5, 6 and 9 list the maximum-resolution sizes, and none of them can be opened on its own, so this check can't be passed. Adding the vendor keys does not change it.

## Conclusion for the roadmap

- 50 MP from a single capture is not available to FilmMaster on this build. The normal 12.5 MP path stays.
- "50 MP" in Phase 2 becomes a FilmMaster-made multi-frame super-resolution mode (several 12.5 MP frames merged), or is dropped.
- `SensorBinningMode=1` gives a second sensor mode without in-sensor HDR. It is only worth keeping in mind for Pro mode if mode 15's processing ever gets in the way; no feature needs it now.
- Untested: opening physical camera "2" directly with `openCamera`. It isn't listed in `cameraIdList`, so the framework is expected to refuse it, but one more trial would confirm it.
- Vendor keys are undocumented and may change with any Pixel update. Re-run the Lab after major updates.
