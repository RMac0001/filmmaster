# 3D sensor lab test (Phase 8)

Run on December 24, 2026, on the Pixel 10 Pro XL (Android 17, build DP21.261204.009), from
Settings > Lab: High-Resolution Test > Run 3D Sensor Test (debug builds only). Code:
`core/camera/.../lab/DepthSensorExperiment.kt`.

## Laser autofocus sensor: works

Google's undocumented keys, `com.google.pixel.experimental2023.*`, on logical camera 0:

| Setup | Frames with a distance |
| --- | --- |
| Keys left out | 0 of 69 |
| `rangingDistanceEnabled` = 1 on requests only | 0 of 64 |
| The same, also as a session parameter | 64 of 70 |
| Plus `tofZoneMode` 1 or 2 | 60 of 68, 65 of 72 |
| Plus `tofSampleRate` 30 | 60 of 66 |
| Plus `tofIntegrationTime` 33 | 0 of 67 |

- The result key `rangingDistance` (float) looks like millimeters. With a desk edge in front of a
  room, a run settled near 2,000 or near 3,900. Zone modes 1 and 2 gave the longer reading in both
  runs, but `tofSampleRate` 30 gave about 2,000 in one run and 3,800 in the next, so the reading
  can jump between surfaces and shouldn't be trusted alone.
- Not checked against a tape measure.
- The key has to be a **session parameter**. Leave the integration time alone.
- These keys can change with any update, so everything that uses them must work without them.

## Phase-detect depth streams: real, but not used

`ImageFormat.RAW_DEPTH10` (0x1003, hidden from apps, but `ImageReader` takes the number):

| Lens | Size | Result |
| --- | --- | --- |
| 2, main | 4080x768 | 24 fps |
| 4, telephoto | 4032x756 | 14 to 22 fps |
| 5, 2x crop of main | 2032x384 | No frames |

- Packed 10-bit. Even and odd columns look like the left and right views of the dual pixels, over
  the lens's full view. Far things shifted 0.1 to 0.3 pixels; the edge of a close desk up to 1.8.
- **Without a normal picture stream beside it, the camera driver aborts** ("configuration has no
  supported streams") and restarts, so the lab test always adds one.
- Turning such small shifts into distances needs calibration per focus position, and plain
  surfaces give nothing. ARCore also needs the camera for itself.

## What 3D Scan and Measure use

ARCore's depth and motion tracking, which are already in real-world units. The laser has its own
tab, because it needs the camera to itself, and says so when an update has taken the keys away. It
isn't used to scale the scans. The phase-detect stream isn't used.

ARCore's raw depth is 160x90 and stays empty while the phone is still.
