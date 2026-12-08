# FilmMaster

Roger's personal Android camera app for his Pixel 10 Pro XL. It is built on Google's Jetpack Camera App (JCA) with CameraX, and styled after the Pixel Camera app. The goal is to replace the stock Google Camera app, with every Pixel Camera and Samsung Camera feature that a third-party app can do.

## Ground rules

- **Nothing may cost money.** No paid APIs, subscriptions or cloud services. Use free, on-device tools only: CameraX/Camera2, ML Kit (bundled models), MediaPipe. Gemini API features (Camera Coach, Photo Assist) are out of scope.
- Personal use only, on one phone. No Play Store concerns.
- American English spelling in UI text, comments and docs.
- At the start of each phase, show Roger the plan and get his OK before editing files.
- Commit each working feature with a clear message, so any step can be rolled back.

## Roadmap

Full feature lists and plan: https://claude.ai/artifact/1finNT3Kb6L9gDpxCdzTPW

| Phase | Features |
| --- | --- |
| 0 Foundations | Capability check screen (dump Camera2 characteristics: manual sensor, RAW, physical lenses, 50 MP max-res mode, high-speed video, extensions, HDR10+); per-mode settings; settings to keep; room for more modes in the strip; Camera2 interop layer for manual control |
| 1 Everyday controls | Timer 3/10 s; grid; level; volume-key and floating shutter; swipe to switch cameras; burst; 24 fps; photo while recording; HEVC and bitrate; HEIF; watermark; shutter sound and haptics; exposure slider with focus lock |
| 2 Pro photo and video | Pro mode (focus with peaking, shutter, ISO, white balance, exposure, histogram); RAW (DNG); 50 MP; lens picker; quick access dials; Pro Video with Log-style profile and LUT preview; presets; voice cleanup and wind filter |
| 3 Motion modes | Slow motion 120/240 fps; time lapse; night time lapse; hyperlapse with star trails; Long Exposure; Action Pan; Cinematic Pan |
| 4 Smart scanning | Document scanner; text, translate and identify; scene optimizer; food mode; shot suggestions; palm timer; voice commands; tracking autofocus; performer tracking; Guided Frame |
| 5 Computational | Portrait photo and video with lighting effects; Cinematic Blur; Panorama; Top Shot and Motion Photos; Single Take; Best Take; Add Me; Astro and Sky Guide; multi-frame RAW; virtual aperture and ND; macro switch; zoom stabilization; horizon lock; underwater; Director's View; Night auto-switch |
| 6 AI and polish | AI zoom upscaler; video and audio cleanup; filters and My Filters; AR doodle and stickers; teleprompter; Instant View strip; Content Credentials (self-signed) |

Phase 0's capability check decides what later phases can use. If the phone doesn't expose something, that feature becomes a FilmMaster-made version or is dropped.

**Status (Dec 8, 2026):** Phase 0 step 1 done: the capability check screen (Settings → Phone Check → This Phone's Cameras; `core/camera/.../capability/`, `feature/settings/.../capability/`). Results are in the roadmap doc. Key limits: no 50 MP mode (12.5 MP max); 6 physical back lenses that open only inside logical camera 0; HLG10 is the only HDR capture profile; Night is the only extension. Next: step 2, a scrolling mode strip with room for more modes.

## GitHub

- Repo: https://github.com/RMac0001/filmmaster (public). `origin` is that repo; `upstream` is google/jetpack-camera-app.
- `main` is FilmMaster. Local `jca-main` tracks `upstream/main`, for pulling in JCA changes later.
- Work on `claude/<feature>` branches and open a PR to `main`. CI (`.github/workflows/ci.yml`) builds the stable debug APK and keeps it as an artifact. Claude merges the PR (merge commit) once CI is green; Roger doesn't merge.

## Reference projects

Check these before starting a phase. CameraX 1.5+ already does slow motion / high-frame-rate video and RAW (DNG) capture, so use those APIs before writing Camera2 code.

- GrapheneOS Camera (MIT, copy freely): https://github.com/GrapheneOS/Camera. CameraX app closest to FilmMaster: QR, extension modes, gyroscope framing hints, volume-key shutter, photo while recording.
- LineageOS Aperture (check license): https://github.com/LineageOS/android_packages_apps_Aperture. CameraX app, modes and settings patterns.
- raw-camera (Apache-2.0): https://github.com/jvziyaoyao/raw-camera. Camera2 + Compose: RAW, HEIF, manual mode, filters, focus/brightness peaking, histogram.
- Google camera-samples (Apache-2.0): https://github.com/android/camera-samples. High-speed video, RAW, extensions.
- ML Kit samples (Apache-2.0): https://github.com/googlesamples/mlkit. Pose, selfie and subject segmentation with CameraX.
- c2pa-android (check license): https://github.com/contentauth/c2pa-android. Content Credentials signing.
- opencv-playground (check license): https://github.com/YarikSOffice/OpenCV-Playground. Panorama stitching with JavaCV.
- Photon Camera App by flaghinnka (Apache-2.0): LUTs and Motion Photos.
- Read for ideas only, never copy (GPL): Open Camera (https://opencamera.org.uk/; manual controls, zebras, peaking, log video, focus bracketing), FreeDcam (https://github.com/KillerInk/FreeDcam), PhotonCamera (https://github.com/eszdman/PhotonCamera; multi-frame HDR from RAW).

## Build, install, run (Windows)

Android Studio sets these itself; from a terminal set them first:

```
set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
set ANDROID_HOME=C:\Users\roger\AppData\Local\Android\Sdk
```

- Build: `gradlew.bat :app:assembleStableDebug` (the only flavor is `stable`). About 4 min cold, 20 s incremental.
- Build and install on the phone: `gradlew.bat :app:installStableDebug`
- adb: `C:\Users\roger\AppData\Local\Android\Sdk\platform-tools\adb.exe`; phone serial `58181FDCQ003GE` (USB debugging; Roger may need to accept the prompt again after reconnecting).
- Launch: `adb shell am start -n com.roger.filmmaster/com.google.jetpackcamera.MainActivity`
- Logs: `adb logcat -d -s <Tag>:*`. The debug build is debuggable, so app files can be pulled with `adb exec-out run-as com.roger.filmmaster cat cache/<file>`.
- Screenshot: `adb exec-out screencap -p > shot.png`
- Formatting (optional): `gradlew.bat spotlessApply --init-script gradle/init.gradle.kts`

## Code layout and conventions

- `applicationId` is `com.roger.filmmaster`; packages are still `com.google.jetpackcamera.*`.
- Key modules: `core/camera` (`CameraSession.kt` binds use cases; `mic/MicRouter.kt`), `core/model`, `core/settings`, `data/*`, `feature/preview`, `feature/postcapture` (saved-media viewer), `feature/settings`, `ui/components/capture` (viewfinder, `CaptureScaffold.kt`, controls), `ui/uistate*`, `ui/uistateadapter*`.
- New files get the Apache 2.0 header with `Copyright (C) 2026 Roger MacRae` (copy it from `MicStatusBadge.kt`). Mark changes inside JCA code with a `// FilmMaster:` comment.
- Dependencies go through `gradle/libs.versions.toml`.
- `.gemini/styleguide.md` holds JCA's code rules: tight visibility, `Tokens` objects instead of magic numbers, deferred reads of high-frequency state.
- Mode strip (`CaptureSubModeUiStateAdapter.kt`): Night | Photo | Video | Dual.
  - Photo = `CaptureMode.STANDARD` (tap for photo, hold for video), id `FILMMASTER_PHOTO_SUBMODE_ID`.
  - Video = `VIDEO_ONLY` (tap to record).
  - Night = CameraX Night extension under `IMAGE_ONLY`.
  - Dual = concurrent front and back cameras under `VIDEO_ONLY`; inset is placed before recording only.

## Lessons learned

- Photo mode already binds Preview + ImageCapture + VideoCapture. A fourth use case (such as ImageAnalysis) makes CameraX fall back to stream sharing, which can change video. Read frames from the viewfinder instead.
- Camera frames on a SurfaceView (`ImplementationMode.EXTERNAL`) can't be copied back: PixelCopy returns `ERROR_SOURCE_NO_DATA` (3). Photo mode therefore uses `ImplementationMode.EMBEDDED` (TextureView, `getBitmap()`) when the preview is SDR. The viewfinder type follows Photo mode only, not recording state, so the surface is never swapped mid-recording.
- Anything that must draw above the shutter and mode strip goes in `CaptureScaffold`'s `overlay` slot, not inside `PreviewDisplay` (the controls layer covers the viewfinder).
- Viewer gestures: `SwipeBrowseContainer` swipes only when the child doesn't consume the drag; `ZoomableMedia.kt` consumes when zoomed or with two fingers, and ignores touches a child (like the seek bar) already used.
- Bluetooth mics are deliberately not offered. `MicRouter` order: plugged-in mic, then phone mic, with a manual override.
- QR reader: `ui/components/capture/QrCodeScanner.kt`, bundled ML Kit `barcode-scanning` 17.3.0, runs only in Photo mode and not while recording.

## Testing

After each feature: build, install, launch, check logcat, and have Roger try it on the phone. Remove temporary debug logging before committing.
