# FilmMaster

Roger's personal Android camera app for his Pixel 10 Pro XL. It is built on Google's Jetpack Camera App (JCA) with CameraX, and styled after the Pixel Camera app. The goal is to replace the stock Google Camera app, with every Pixel Camera and Samsung Camera feature that a third-party app can do.

## Ground rules

- **Nothing may cost money.** No paid APIs, subscriptions or cloud services. Use free, on-device tools only: CameraX/Camera2, ML Kit (bundled models), MediaPipe. Gemini API features (Camera Coach, Photo Assist) are out of scope.
- Personal use only, on one phone. No Play Store concerns.
- American English spelling in UI text, comments and docs.
- No repeated code (Roger's rule, Dec 31, 2026). Before writing something, look for a shared function that already does it; when a second place needs the same code, move it into one shared function and use it in both. Code that comes from upstream JCA stays as it is, so merges don't conflict. Shared pieces to use: `mediaFilename` and `saveNewFile` (`core/common`), `exportVideo`, `RecordingSamples`, `LiveProcessor`, `EglCore` and `frameStream` (`core/camera`), `SingleCameraSubMode` for modes, `PanelChip` and `findViewfinder`/`copyFrame` (`ui/components/capture`), `NameField` (`feature/preview`), `EditorViewModel` (`feature/postcapture`).
- At the start of each phase, show Roger the plan and get his OK before editing files.
- Commit each working feature with a clear message, so any step can be rolled back.

## Roadmap

Full feature lists and plan: https://claude.ai/artifact/1finNT3Kb6L9gDpxCdzTPW

| Phase | Features |
| --- | --- |
| 0 Foundations | Capability check screen (dump Camera2 characteristics: manual sensor, RAW, physical lenses, 50 MP max-res mode, high-speed video, extensions, HDR10+); per-mode settings; settings to keep; room for more modes in the strip; Camera2 interop layer for manual control |
| 0b High-resolution experiment | Lab test screen that tries Google's vendor request keys to get unbinned 50 MP from the main sensor (see "High-resolution experiment" below) |
| 1 Everyday controls | Timer 3/10 s; grid; level; volume-key and floating shutter; swipe to switch cameras; burst (GIF comes in Phase 19); 24 fps; HEVC and bitrate; HEIF; date/time stamp on photos and videos; shutter sound and haptics; exposure slider with focus lock |
| 2 Pro photo and video | Pro controls in Photo and Video (focus with peaking, shutter, ISO, white balance, exposure, histogram); RAW (DNG); lens picker; quick access dials; Flat (Log-style) video profile with normal-looking preview; presets; voice cleanup and wind filter (APV dropped: the phone's encoder is disabled) |
| 3 Motion modes | Slow motion 120/240 fps; time lapse; night time lapse; hyperlapse with star trails; Long Exposure; Action Pan; Cinematic Pan |
| 4 Smart scanning | Document scanner; text, translate and identify; scene optimizer; food mode; shot suggestions; palm timer; voice commands; tracking autofocus; performer tracking; Guided Frame |
| 5 Computational | Portrait photo and video with lighting effects; Cinematic Blur; Panorama; Top Shot and Motion Photos; Single Take; Best Take; Add Me; Astro and Sky Guide; multi-frame RAW and 24/50 MP from several 12.5 MP frames; virtual aperture and ND; macro switch; zoom stabilization; horizon lock; underwater; Director's View; Night auto-switch |
| 6 AI and polish | AI zoom upscaler; video and audio cleanup; filters and My Filters; AR doodle and stickers; teleprompter; Instant View strip (Content Credentials dropped, Roger's decision, Dec 24, 2026) |
| 7 Photo and video editor | Magic Eraser-style object removal (on-device big-LaMa inpainting); background removal and sticker cutouts (ML Kit subject segmentation); filters on saved photos and videos; trim, crop, rotate, adjust; eye contact correction on saved videos (MediaPipe face and iris models + the gaze-warping model from https://github.com/berkayozdemr/icontact, MIT or Apache-2.0; after recording, not live; keeps the original, hold to compare). Free and offline only: no cloud generative edits |
| 8 iPhone features and 3D scanning (after Phase 7) | Zebra stripes; waveform and RGB parade scopes; repeat timer (N photos, a countdown before each); dirty lens warning; earbud play/pause button as remote shutter (button only, still no Bluetooth mic); Center Stage-style selfie framing (face-tracked crop of the front camera, zooms out for groups); change blur and focus after recording (save subject masks with Portrait and Cinematic Blur); Scan mode flyer to calendar (ML Kit Entity Extraction) and Ask (Gemini Nano via ML Kit Prompt API, on-device and free, alpha); grain and texture looks that stay editable; slow-motion range edit; 3D Scan mode: Lab test first (LDAF vendor keys `com.google.pixel.experimental2023.rangingDistanceEnabled`/`tofZoneMode`/`tofSampleRate`/`tofIntegrationTime` with result `rangingDistance` on logical camera 0, and the phase-detect depth stream on the main lens), then ARCore Raw Depth fused into a mesh in its own screen (export OBJ/PLY/GLB), photogrammetry object mode, LDAF for scale and a Measure tool. Vendor keys must fall back cleanly. Added Dec 24, 2026 (Roger): Reset to Factory Settings (confirm first, then every setting back to default and the camera fully automatic; ask Roger whether it also clears Pro presets, My Filters and My Stickers); the photo viewer plays Motion Photos by itself (read the photo's Motion Photo XMP and play the embedded clip with Media3); the photo viewer redesigned to look and work like Pixel Camera's viewer (filmstrip, swipe down to close, swipe up for photo details, bottom action bar, FilmMaster's own icons, not Google's). Added Dec 24, 2026 from OnePlus (Roger): 65:24 widescreen mode (crop of the main camera, two framings, film-negative developing animation, FilmMaster's own name, not "XPan"); live film-look presets (LUTs in the preview, saved as an editable look; check overlap with Phase 7 filters); underwater lock (touch off, volume up/down for shutter and zoom; apps can't use the power button); lens-character blur styles in Portrait (swirly, oval, soft glow bokeh shapes for the virtual aperture, generic names, no real lens names). Not planned unless Roger asks: Live Photo Loop/Bounce, View Outside the Frame. Details in the roadmap doc's iPhone and 3D scanning sections |
| 9 JCA merge and groundwork (done Dec 31, 2026) | First 20 newer JCA changes; Bug 1 (held recording didn't stop); A1 camera shortcuts; A2 opening over the lock screen. Built with: Merge up to JCA `ce0494b4`, staying on CameraX 1.7.0; new camera intents in the manifest; show-when-locked with a session-only viewer. Size: Large |
| 10 Main screen | Pixel's viewfinder, status icons, zoom pill, shutter, bottom row and Photo/Video switch; D5 level angle. Built with: FilmMaster files in JCA's layout slots; one new slot for the bottom right button. Size: Large |
| 11 Modes and sheets | Photo and video mode rows with a More entry; two-tab settings sheets; photo and video rows move out of Camera Tools. Built with: Compose, on JCA's settings sheet. Size: Large |
| 12 Controls panel | Control row, dials and readout strip; Shadows; quick access sliders; Looks button; C4 focus choices; C7 white balance lock. Built with: Existing manual-control layer; GPU tone curve for Shadows. Size: Large |
| 13 Settings page | Pixel-style groups; A6 Launch Mode; D8 keep screen on; D9 full brightness; F11 backup and restore; G12 remember look; I1 reorder tools. Built with: One list of every setting, which backup reads. Size: Medium |
| 14 Quick opening and buttons | A3 Quick Settings tiles; A4 widget; A5 icon shortcuts; B11 more timers; C1 volume button choices; C9 keyboard and Bluetooth buttons. Built with: Android tile services, app widget and shortcuts. Size: Medium |
| 15 Saving files | F1 file names; F2 folders; F3 photo quality; F4 RAW only; F5 PNG and WebP; F12 copy without the look. Built with: Shared `mediaFilename` and `DefaultFilePathGenerator`; the viewer finds the new folders. Size: Medium |
| 16 Taps and gestures | C10 focus first; B12 tap to shoot; C11 double-tap zoom; C2 assignable gestures; C3 magnified focus; B13 noise shutter; burst when holding the shutter. Built with: Compose gestures; viewfinder frames; the shared microphone. Size: Medium |
| 17 Brackets and intervals | B1 exposure bracketing; B5 focus bracketing; B10 interval photos; B15 review after each photo. Built with: Camera2 manual exposure and focus; an extended Repeat. Size: Medium |
| 18 HDR and noise | C5 anti-flicker; C6 noise reduction and sharpening; B2 HDR merge; B3 dynamic range boost; B4 noise reduction mode. Built with: GPU frame alignment from Long Exposure; Camera2 options if the phone supports them. Size: Large |
| 19 Steady shots and GIF | B6 Stable Shot; B18 shake warning; B7 Best Shot; B14 pre-shutter frames; B8 burst review; B9 Burst to GIF. Built with: Gyroscope; the Motion Photos buffer; FilmMaster's own GIF writer. Size: Large |
| 20 Composition | B16 more shapes; B17 photo size; D1 more grids; D2 crop guides; D3 ghost image; D12 orientation lock. Built with: One grid component; the guide from Add Me. Size: Medium |
| 21 Screen aids | C8 face boxes; D4 compass and pitch; F9 save direction; D6 readouts; D7 histogram and zebra choices; D10 hide controls; D11 left-handed layout; D13 capture flash. Built with: Camera2 face detection; Sky Guide's compass math. Size: Medium |
| 22 Photo details | F6 fuller stamp; F7 artist tags; F8 remove phone details; F10 wait for location; F13 share message. Built with: Photo details written when saving. Size: Medium |
| 23 Safe recording | E1 split files; E2 subtitle file; E5 low battery stop; E6 blinking light; E8 screen lock. Built with: CameraX recorder limits; the lock from Underwater. Size: Medium |
| 24 Video quality | E3 video profiles; E4 exact bitrate; E7 microphone choice; photos while recording, if a stream test passes. Built with: FilmMaster's own tone curves on the GPU. Size: Medium |
| 25 Watch basics | Live view; shutter and recording time; timer; zoom; camera and Photo/Video switches; vibration. Built with: Preview delay test first; Compose for Wear OS; Wearable Data Layer. Size: Large |
| 26 Watch extras | Tap to focus; last photo with delete or retake; open on the phone; other modes. Built with: A separate preview method for HDR and video. Size: Medium |
| 27 Gallery | H1 favorites; H2 grid view and multi-select; H3 edit any photo; H4 phone gallery switch. Built with: Android's favorite flag; photo picker. Size: Medium |
| 28 Effects | G1 distortions; G2 mirrors and kaleidoscope; G3 tilt-shift; G4 color splash; G5 sketch and comic. Built with: One GPU shader set for the camera and the editor. Size: Large |
| 29 Frames and combinations | G6 frames; G7 textures; G8 vignettes; G9 combinations and Random. Built with: FilmMaster's own artwork; the existing Texture tool. Size: Medium |
| 30 Collage | G10 collage; G11 blending inside a cell. Built with: Its own screen, fed by the gallery's multi-select. Size: Medium |
| JCA merge, part 2 | The remaining 25 JCA changes, plus newer ones. When: Between two phases, once CameraX 1.8 is stable. Size: Large |

The plan for Phases 9 to 30, with the rules for every phase, Roger's decisions and the details of each phase, is `docs/filmmaster/filmmaster-phase-plan.md`. Read it before planning a phase. The Pixel Camera reference pictures for Phases 10 to 13 are outside the repo, in `C:\Users\roger\AndroidStudioProjects\FilmMaster-reference`; they are private, so never commit them.

Codes such as A1 in Phases 9 to 30 point to the features writeup, `docs/filmmaster/next-features-writeup.md`.

Phase 0's capability check decides what later phases can use. If the phone doesn't expose something, that feature becomes a FilmMaster-made version or is dropped.

**Status (Dec 8, 2026):** Phase 0 steps 1 (capability check), 2 (mode strip edge fade), 3 (per-mode settings and Settings to keep, `data/settings/.../keep/`) and 4 (Camera2 manual-control layer, `core/camera/.../manual/`, debug M panel) are merged; Phase 0 is done. Phase 0b ran: no unbinned 50 MP; results in `docs/filmmaster/hires-experiment.md` and the roadmap doc. Key limits: 12.5 MP max; 6 physical back lenses that open only inside logical camera 0; HLG10 is the only HDR capture profile; Night is the only extension.

**Status (Dec 11, 2026):** Phase 1 is done (PRs #6–#11): grid and level, timer, shutter sound and haptics, swipe to switch cameras, exposure slider with AE/AF lock, 24 fps, HEVC and high bitrate, burst, floating shutter, date/time stamp (photos and SDR video) and HEIF photos. Decisions (Dec 11, 2026, Roger): no photo while recording; no "Shot on FilmMaster" watermark (an on/off date/time stamp on photos and videos replaces it); no burst-to-GIF, and burst uses a top-bar Burst button plus a held shutter rather than Samsung's swipe shutter (a swipe would clash with JCA's hold-and-drag zoom and video lock). Changed Dec 31, 2026 (Roger): Burst to GIF is back in, in Phase 19, and photos while recording are back in, in Phase 24, if a stream test passes. The watermark and the swipe shutter stay out unless Roger asks. The on/off switches live on Settings > Camera Extras (`feature/settings/.../keep/CameraExtrasScreen.kt`, stored in `SettingsToKeepStore`); camera-screen pieces are in `ui/components/capture/.../CaptureExtras.kt` and `ExposureAdjust.kt`; photo and video processing in `core/camera/.../FilmMasterPhoto.kt`, `FilmMasterVideo.kt` and `TimestampOverlay.kt`. Next: Phase 2, pro photo and video.

**Status (Dec 12, 2026):** Phase 2 is done (PRs #15–#18). Decision (Dec 12, 2026, Roger): no separate Pro or Pro Video modes; the Pro controls live in the Camera Tools panel (`feature/preview/.../tools/CameraToolsPanel.kt`, `pro/ProControls.kt`, `pro/ProPresets.kt`) in Photo and Video, start on Auto and reset to Auto on any mode change. Roger also wants a clean screen: the top bar has only the Camera Tools button, and new controls go in that panel, not on the viewfinder. Photo has RAW (DNG, `ProCaptureOptions`) and the lens picker; Video has the Flat profile (Camera2 tone curve in `manual/ManualCamera2.kt`, viewfinder corrected in `pro/ProAnalysis.kt`). Presets and the dial order are stored in `SettingsToKeepStore`; Voice Cleanup (NoiseSuppressor in `mic/MicRouter.kt`) and Wind Filter (`WindFilter.kt`) are Camera Extras switches. APV isn't offered: `c2.android.apv.encoder` is disabled on the phone. Dual keeps recording across a front/back swap by pausing the recording during the swap (CameraX hands a reused VideoCapture a closed surface otherwise). Lesson: anything that restarts the camera mid-press (RAW plus a held video does) must not drop the shutter's touch handling. Next: Phase 3, motion modes.

**Status (Dec 18, 2026):** Phase 3 is done (PRs #21–#29). Mode strip: Motion | Night | Photo | Video | Slow Motion | Time Lapse | Dual.
- Slow Motion (`slowmo/`): CameraX high-speed session, 4x (120 fps) and 8x (240 fps) at 1080p, back camera only, no sound.
- Time Lapse (`timelapse/`): binds an ImageAnalysis stream instead of VideoCapture and encodes frames itself (`TimeLapseEncoder`, MediaCodec + MediaMuxer). Styles in Camera Tools: Standard and Hyperlapse (Auto, 5x–120x), Night and Star Trails (long shutters up to 16 s through Camera2 options, 4K, Star Trails also saves a lighten-blended still). Hyperlapse turns on preview stabilization and keeps the steadiest frame of each slot by the game rotation vector (`GyroPath`).
- Cinematic Pan (`cinematic/`): a Pans row in Video; records 60 fps stabilized without sound, then remuxes the video track at half speed (no re-encode) and replaces the original.
- Motion mode (`motion/`): Preview + a 4032x3024 YUV ImageAnalysis, with no ImageCapture (with it the YUV stream drops to 1600x1200) and no preview stabilization (not allowed with that stream). `takePicture` goes to `Motion.takePhoto`. Frames are averaged on the GPU (`Gl.kt`, `LongExposure.kt`; RGBA16F running average with sub-pixel shifts found on the CPU from a 1/8-size copy), about 24 fps; the CPU-only version managed 3–7. Long Exposure: 3 s, aligned on the whole frame. Action Pan: 1 s, aligned on the subject from ML Kit subject segmentation (`play-services-mlkit-subject-segmentation` 16.0.0-beta1, the only version; model fetched by Play services), then the first frame's subject is laid on top. Burst is hidden in Motion mode.
- Also fixed in this phase (PR #21): the rear flash now fires (Photo mode binds photo only while the back flash is On or Auto), a flash icon shows at the top left, and deleting in the viewer moves to the next item.
- Lessons: `gh pr checks` exits nonzero while CI is pending, so never chain a merge on it. Heavy per-pixel work at 12 MP belongs on the GPU; the CPU cores throttle and parallel streams barely help. Not yet tried by Roger in the field: Star Trails under a real night sky, and walking with Hyperlapse.
- Next: Phase 4, smart scanning, starting with the Jetpack update check that was skipped for Phase 3.

**Status (Dec 18, 2026):** Phase 4 is done (PRs #31–#40). Mode strip: Scan | Motion | Night | Photo | Video | Slow Motion | Time Lapse | Dual.
- Deps: CameraX 1.7.0 stable (was a nightly snapshot; the androidx.dev repo is gone from `settings.gradle.kts`). Compose BOM and other AndroidX upgrades, and the upstream JCA merge (41 commits, mostly a layout rework), were put off for a separate pass.
- Scan mode (`core/camera/.../scan/`, `ui/components/capture/.../scan/`): Document (Play services document scanner; pages to DCIM, PDF to Documents/FilmMaster), Text (ML Kit text recognition; copy, share, translate with ML Kit Translate, about 30 MB per language on first use) and Identify (image labeling). The shutter goes to `ShutterOverride.handler`. Photo mode shows a Scan Document chip when a page fills the frame (`DocumentChip.kt`).
- Camera Extras switches, all off by default: Scene Optimizer (`SceneOptimizer.kt`; the look, `core/camera/.../SceneLook.kt`, is applied to the saved photo by `FilmMasterPhoto`), Shot Suggestions (`ShotSuggestions.kt`), Voice Commands (`VoiceCommands.kt`, on-device SpeechRecognizer; can't stop a recording because the recorder holds the mic), Tracking Autofocus (`TrackingFocus.kt`; ML Kit object tracking, focus moved with `FocusMeteringAction` locking mode 0 so continuous AF keeps running) and Guided Frame (`GuidedFrame.kt`, TextToSpeech hints, either camera).
- Palm timer: Camera Tools > Timer > Palm (`PalmTimer.kt`), ML Kit pose detection; the gesture is a hand raised above the head (works across a room). Hands-free shutters press through `LocalRemoteShutter`, so the self-timer still applies.
- FanCam (`core/camera/.../fancam/`): Video's Camera Tools Style row (Normal | Cinematic Pan | FanCam). Records 4K SDR; the tracker's boxes are timed against `VideoRecordEvent` recorded durations; after saving, Media3 Transformer (`media3-transformer`/`-effect`, same version as the project's Media3) makes a 1080p copy with a time-varying crop matrix. The original is kept and shown first.
- 16 KB pages: ML Kit pose detection 17.0.0 bundled a 4 KB-aligned `libxeno_native.so`; 18.0.0-beta5 (Roger's OK) fixed it. Check every new native dependency: each `.so` LOAD segment must be 16 KB aligned.
- Lessons: CI can fail on outside hiccups (a corrupted NDK download, Maven Central HTTP 429); read the log and re-run the failed job before changing code. Don't drive the phone with adb taps while Roger may be holding it.
- Not yet tried by Roger in the field: FanCam at a real performance, Guided Frame outdoors.
- Next: Phase 5, computational photos and video, starting with the Jetpack update check.

**Status (Dec 19, 2026):** Phase 5 is done (PRs #42–#54). Mode strip: Scan | Motion | Night | Portrait | Photo | Video | Slow Motion | Time Lapse | Dual | Panorama.
- Deps: Media3 1.11.1 (was 1.9.0-alpha01). New: ML Kit selfie segmentation 16.0.0-beta6 (only version; 16 KB aligned). `android:largeHeap="true"` (512 MB instead of 256 MB) for 12 MP multi-frame work.
- Photo: Night chip when it's dark, Macro chip, Underwater (Camera Tools); Camera Tools > Group (Off | Best Take | Add Me, `core/camera/.../group/`); Multiple Exposure (Off | Average | Bright | Dark, `MultiExposure.kt`, Done saves `PXL_….multiexposure.jpg`); Motion Photos and Top Shot (Camera Extras switch); RAW Frames 1/4/8 when RAW is on (`RawStack.kt` merges into one DNG). Group and Multiple Exposure reset to Off outside Photo.
- Portrait mode (`portrait/`): live GPU blur from selfie segmentation, Light (Natural | Studio | Stage | High-Key Mono | Reflector), virtual aperture f/1.4–f/16, Retouch.
- Video Camera Tools: Style (Normal | Cinematic Pan | FanCam | Cinematic Blur | Single Take), Horizon Lock (saves a leveled copy, `horizon/HorizonLock.kt`), Director's View (Open).
- Motion styles: Long Exposure | ND Filter (8 s) | Action Pan | High Res (about 24 MP from 0.6 s of frames) | Astro (about 1 min of 4 s exposures, with Sky Guide overlay).
- Panorama (`panorama/`): gyro-picked frames, cylindrical warp, FilmMaster's own stitcher; no OpenCV.
- Zoom Stabilization (Camera Extras, on by default): steadies the viewfinder past 5x by moving it with the gyro.
- Director's View (`directors/DirectorsCamera.kt`, `feature/preview/.../directors/`): its own Camera2 screen, because CameraX can't stream separate lenses. The Lab multi-lens test showed the back logical camera streams two physical lenses beside the logical stream (about 28 fps), but not three (lens-only streams of three abort the camera driver, which restarts). A lens must never stream its own tile while it is also the main picture (driver abort `arcore_feature_extractor` size check, camera error 4), so each switch rebuilds the session with tiles only for the other lenses; the selected tile mirrors the main picture.
- Lessons: the phone runs a beta build (DP21) and its camera driver aborts rather than refusing some stream setups; a crash shows as camera error 4 or "unknown device 0" for a few seconds, so Camera2 code should wait and reopen. Keep TIFF/DNG merges in the camera's own header (copy the first DNG, replace pixels).
- Not yet tried by Roger in the field: Best Take, Add Me, Top Shot, Portrait with a person, High Res, ND Filter, RAW Frames, Astro and Sky Guide under a real sky, Zoom Stabilization, Horizon Lock, Reflector, Multiple Exposure. Test steps: `docs/filmmaster/phase5-test-steps.md`.
- Next: Phase 6, AI and polish, starting with the Jetpack update check.

**Status (Dec 24, 2026):** Phase 6 is done (PRs #57–#62). Decision (Dec 24, 2026, Roger): no Content Credentials (self-signed files show as unverified, for a 37 MB library). Don't add it back unless Roger asks.
- Deps: ARCore 1.58.0; LiteRT 2.1.4 with `isTransitive = false` (2.2.0 and 2.5.0 don't fit: Kotlin version and a namespace clash). Models in `core/camera/src/main/assets/models/`: Real-ESRGAN general x4v3 and DPDFNet 48 kHz. CameraX stays at 1.7.0 (newest stable); the upstream JCA merge waits for 1.8 stable only for the last 25 changes. The first 20, up to `ce0494b4`, came before JCA moved to CameraX 1.8, so Phase 9 merges those and stays on 1.7.0 (corrected Dec 31, 2026).
- Filters, My Filters, Stickers and Doodle (`core/camera/.../looks/`, `tools/FilterSection.kt`, `tools/DoodlePad.kt`): live GL effect, also applied to photos and videos.
- AR Doodle (`core/camera/.../ardoodle/`, `feature/preview/.../ardoodle/`): its own ARCore screen, opened from the Doodle row in Camera Tools.
- Teleprompter (`tools/Teleprompter.kt`), a Video row in Camera Tools. Instant View (`smart/InstantView.kt`) and AI Zoom (`core/camera/.../ai/`) are Camera Extras switches, off by default. AI Zoom makes a second photo from about 12x; 3–12 s on the GPU, and the gain is modest.
- Clean Up (`core/camera/.../cleanup/`, `feature/postcapture/.../CleanUpPanel.kt`): a viewer button on videos. The voice model runs on the CPU without XNNPACK (faster that way), in 10 s pieces on 4 threads: 25 s of sound takes about 11 s. HDR videos come out SDR when the picture is changed.
- Lessons: a back-flash photo within about 3 s of the camera rebinding after a held video makes the Pixel's camera driver ask for a 16 s exposure, lock up and restart (10 s lost), so `CameraXCameraSystem` holds that photo until 4 s have passed. `MediaMetadataRetriever`'s bitrate can be missing: work it out from size and length. `uiautomator` can't read the screen while Zoom Stabilization moves the viewfinder.
- Not yet tried by Roger in the field: AR Doodle while walking around a drawing, stickers in landscape, Teleprompter with the front camera, AI Zoom on far subjects, Clean Up on noisy speech. Test steps: `docs/filmmaster/phase6-test-steps.md`.
- Next: Phase 7, photo and video editor.

**Status (Dec 24, 2026):** Phase 7 is done (PRs #63–#67). Edit is a button in the viewer for photos and videos; every edit saves a copy.
- Update check: nothing upgraded. CameraX 1.7.0 and Media3 1.11.1 are still right; LiteRT stays at 2.1.4. MediaPipe tasks-vision pulls in a clashing LiteRT, so its models run directly through `CompiledModel` instead.
- Code: `core/camera/.../edit/` (edit model, shaders, eraser, backdrops, My Stickers, video effect, eyes) and `feature/postcapture/.../edit/` (screens, view models, undo in `EditSteps.kt`).
- Photo editor: Crop, Adjust, Filters, Erase, Background, Stickers. Saves `PXL_….edit.jpg` and `PXL_….cutout.png`.
- Eraser: big-LaMa at 512x512 (`big_lama_512.tflite`, GPU with CPU fallback). Large fills look soft.
- Video editor: Trim (with Mute), Crop, Adjust, Filters, Eye Contact. Saves `PXL_….Edit.mp4`; HLG videos stay HDR.
- Eye Contact (`FaceFinder.kt`, `EyeGeometry.kt`, `EyeTurner.kt`): MediaPipe face detector, mesh and iris models find the gaze; Icontact's warp model moves full-resolution pixels. All on the CPU, about 60 ms a frame, so a save takes nearly twice the video's length. Icontact beat the 2019 gaze-correction-cam model, which blurred the eyes. Known limit: on a clip with a known 8° drop, 100% strength brought back 2 to 6° of it, because the models under-read up and down; the Up / Down slider makes up the rest.
- Lessons: set a player's video effects once and let them read a live edit (swapping them stalls ExoPlayer); a paused frame redraws only after a seek to a different millisecond. `gh` defaults to the upstream repo, so pass `--repo RMac0001/filmmaster`.
- Phone lesson: after a long day of installs and test runs, the graphics driver refused every new session (`eglCreateContext failed`, "Failed to create logical device"), and then Android restarted by itself. The cause isn't known. If the editor or Portrait suddenly can't start, look for that in logcat before changing code; restarting the phone should clear it.
- Not yet tried by Roger: all of it. Eye Contact has not been tried on a real person's video, nor on HDR video. Test steps: `docs/filmmaster/phase7-test-steps.md`.

**Status (Dec 24, 2026):** Phase 8 is done (PRs #69–#80), and with it the whole roadmap. Mode strip: Scan | Motion | Night | Widescreen | Portrait | Photo | Video | Slow Motion | Time Lapse | Dual | Panorama.
- Update check: nothing upgraded. New: ML Kit Entity Extraction 16.0.0-beta6 (beta only, Roger's OK) and ML Kit GenAI Prompt 1.0.0. The Gemini Nano model is downloaded on the phone.
- Settings: Reset to Factory Settings keeps Pro presets, My Filters, My Stickers and the Teleprompter script unless its box is ticked (`FactoryReset`).
- Viewer: filmstrip, swipe down to close, swipe up for details, bottom action bar; Motion Photos play once by themselves.
- Camera Tools: Zebra, Scope (`pro/Scopes.kt`), Repeat, Underwater Lock, Selfie Framing (front camera), Framing (Widescreen, `core/camera/.../widescreen/`), Blur Style, Film Look, Grain, 3D Scan. Camera Extras, off by default: Dirty Lens Warning, Earbud Shutter.
- Editable after the shot: Portrait, Cinematic Blur and filtered photos keep an untouched original in app storage. Editors gained Blur, Texture and (Slow Motion videos) Slow Motion.
- Scan mode: Calendar in the Text tool, and Ask (Gemini Nano).
- 3D (`core/camera/.../scan3d/`, `feature/preview/.../scan3d/`): its own ARCore screen with Scan (raw depth fused in `VoxelGrid`, meshed by `Mesher`), Object, Measure and Laser. `ardoodle/ArStage.kt` is the ARCore base class shared with AR Doodle. Models save as GLB, OBJ or PLY in Documents/FilmMaster.
- Object mode: photos are taken by themselves, then `PlaneSweep` (GPU stereo), `PoseFixer` (corrects ARCore's camera places by matching spots) and `VoxelGrid` build the model. A made-up scene of 32 photos with 2 mm and 0.2° tracking errors took 52 s on the phone; without `PoseFixer` it came out full of holes. Photos can be saved as a COLMAP project.
- Lessons: ARCore's raw depth is 160x90 and empty while the phone is still. The laser only works as a session parameter, so it can't run beside ARCore and doesn't scale the scans. A depth stream without a picture stream aborts the camera driver. Details: `docs/filmmaster/depth-sensors.md`.
- Not yet tried by hand: a real 3D scan, Object with real photos, Measure, the laser against a tape measure, a printed flyer, Selfie Framing with a group, Widescreen sideways, real earbuds, water. Test steps: `docs/filmmaster/phase8-test-steps.md`.
- Next: Phase 9, JCA merge and groundwork, starting with the Jetpack update check. Keep fixing what Roger's tests turn up. The CameraX 1.8 upgrade and JCA merge part 2 wait for 1.8 stable.

**Status (Dec 31, 2026):** Kotlin 2.3.21 and LiteRT 2.5.0 (Roger asked; before Phase 9). This replaces the older notes that say LiteRT stays at 2.1.4.
- LiteRT 2.5.0 is built with Kotlin 2.4, which a Kotlin 2.3 compiler can read. Don't go to Kotlin 2.4 or later until a Hilt release can read it: Hilt 2.59.2 to 2.61 stop at 2.3.
- LiteRT now comes in three parts, `litert`, `litert-api` and `litert-gpu`, each with `isTransitive = false`. Without `litert-gpu` the models quietly run on the CPU, about 9 to 15 times slower.
- The Eraser needs `GpuOptions(constantTensorSharing = true)`, or 2.5.0 takes 23 s to load big-LaMa instead of 2 s.
- Eye Contact's models take about 0.2 s a frame on a 4K video, so the editor's preview runs them on their own thread (`EyeFollower`) and moves the newest answer along with the head. Before that the preview played about 4 frames a second and looked stuck. A paused frame waits for its own answer, and saving still works out every frame.
- After changing LiteRT, run `AiModelsTest` and `EditModelsTest` (`core/camera/src/androidTest`) on the phone: they check that AI Zoom uses the GPU and how long the Eraser takes to load.
- The Android plugin brings its own older Kotlin, so the root `build.gradle.kts` names ours. Context receivers are gone (JCA's `c84db108`, taken early).

**Status (Dec 31, 2026):** Phase 9 is done (PRs #86–#90).
- JCA is merged up to `ce0494b4` (`jca-main` stays there), still on CameraX 1.7.0. Nothing was upgraded. The other 25 changes wait for JCA merge part 2.
- JCA ignores a photo request while 4 are in progress, so Burst waits for a free place.
- Scan: opening the document scanner used to remove the Scan screen, along with the code that saves the pages. Fixed in PR #86.
- Shutter (Bug 1): a touch cut short by a swipe now cancels the hold timer, and one tap stops any video nobody is holding.
- The viewer turns with the phone; the camera, the editors and Clean Up stay upright. Anything that goes back to the camera calls `Activity.turnUpright()` (`ui/components/capture/.../TurnUpright.kt`).
- A1: `STILL_IMAGE_CAMERA` opens Photo and `VIDEO_CAMERA` opens Video (`CameraLaunchConfig.kt`). When FilmMaster is already open, it goes back to the camera and switches mode; a recording carries on.
- A2: `LockScreenCameraActivity` answers `STILL_IMAGE_CAMERA_SECURE`. Each opening is a new session in a task of its own (`documentLaunchMode="always"`), and the screen turning off ends it, after the last shot has saved.
  - Its `MediaRepository` leaves out everything added before it opened. `MediaRepository` is now scoped to the activity (`di/MediaModule.kt`), so inject it, never make another one.
  - Anything that opens another app goes through its `startActivityForResult`, which asks for an unlock first. A new in-app screen that shows older or private things must be gated by hand: use `whenUnlocked` or `isPhoneLocked` (`PhoneLock.kt`), and clear process-wide leftovers in `forgetEarlierUse()`.
  - Known gap: an extra copy still being made when it opens (AI Zoom, for example) counts as one of its shots.
- Lesson: when testing on the phone with adb, check that FilmMaster has the focus (`dumpsys window | grep mCurrentFocus`) before every tap. The lock screen's PIN pad can be on top while FilmMaster is still the top activity.
- Known, not fixed: Dual misses about 1.5 s while the cameras swap; "Image Capture Success" stays up for over a minute after a burst; Camera Tools rows hide choices off the right edge.
- Next: Phase 10, main screen, starting with the Jetpack update check.

## Roadmap doc upkeep

When a phase (or a big piece of one) is done, update the roadmap doc (https://claude.ai/artifact/1finNT3Kb6L9gDpxCdzTPW, doc id `05680331-d4b2-4c0b-8b42-0175da878109`) with the Claude Docs tools, all four places:
1. The Pixel and Samsung feature tables: change finished rows to "Have", partly done rows to "Partial: ...", and dropped rows to "Dropped (Roger's decision, <date>)".
2. The build plan table: mark the phase "(done <date>)" and list what shipped.
3. The summary paragraph's counts (have or partly have / still to build / FilmMaster versions / not possible / skipped for cost / dropped). They must add up to 84.
4. The roadmap drawing (widget node `a3257a2c-6368`):
   - Phase colors: in the widget code each phase is drawn with `{band(N, '<state>')}`, where state is `'done'` (green), `'next'` (blue, the next phase to build) or `'todo'` (plain). Change them with a `draft-edit` on the widget, then `publish`. Exactly one phase is `'next'`.
   - Words: change label text by id with the widget's text edit: `p<N>-name` (e.g. "Phase 3 · Motion modes · done Dec 20"), `p<N>-line` (what shipped), and `title` (e.g. "Phases 0–3 are done; Phase 4, smart scanning, is next"). Also update the svg `aria-label` to match the title in the same draft-edit.
   - Check it with a widget screenshot read before publishing.

For Phases 9 to 30, use the table and drawing under the doc's "Build plan: Phases 9 to 30" heading instead of those in steps 2 and 4:
- The drawing is widget node `98c04e05-8988`. Band states (`'done'`, `'next'`, `'todo'`) and label ids (`p9-name`, `p9-line` and so on) work the same way, and the number in `band()` is the phase number.
- When a phase is done, set its band to `'done'`, add the date to its `p<N>-name`, set the following phase to `'next'`, and update the `title` text and the svg `aria-label`.
- JCA merge part 2 is the row `{band(31.33, 'todo')}`, with labels `jca2-name` and `jca2-line`.

## High-resolution experiment (Phase 0b)

**Result (Dec 8, 2026): no route to unbinned 50 MP.** `SensorBinningMode` 1/2 only switches the driver from sensor mode 15 to mode 0, both 4080×3072 full view; the max-resolution RAW stream is rejected by cameraserver because 8160×6144 isn't in logical camera 0's stream map. Details: `docs/filmmaster/hires-experiment.md`. Lab code: `core/camera/.../lab/HiResExperiment.kt` (debug builds only).

Source: `adb shell dumpsys media.camera`, saved at `docs/filmmaster/camera_dump_2026-12-08.txt`.

What the hardware report shows:
- Only 2 camera devices (0 back, 1 front), both "normal": nothing is hidden as system-only.
- Logical 0 groups physical back cameras 2, 3, 4, 5, 6, 9; logical 1 groups front 7, 8.
- Physical 2 (main, 6.9 mm, 9.79 x 7.37 mm sensor) and 5 (6.9 mm, half the sensor size, so it appears to be a 2x center crop of the main sensor) list `availableStreamConfigurationsMaximumResolution` RAW_SENSOR 8160x6144, `pixelArraySizeMaximumResolution` 8160x6144, `binningFactor` 2x2. Physical 6 (17.9 mm telephoto focal length) and 9 (2.02 mm focal length) list 8064x6048 the same way; 4 (telephoto) and 3 (ultrawide) list no maximum-resolution mode. Which physical ID matches which lens in the app should be confirmed on the phone.
- No camera lists the `ULTRA_HIGH_RESOLUTION_SENSOR` capability, so the official `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` route is probably rejected by the framework.
- These Google vendor tags are in `availableRequestKeys` AND `availableSessionKeys` (open to any app):
  - `com.google.internal.SensorBinningMode` (byte)
  - `com.google.internal.IsCameraApp1P` (byte)
  - Result key `com.google.pixel.experimental2025.sensorBinningFactor` (byte) reports the binning actually used.

The experiment (debug-only "Lab" screen under Settings → Phone Check; never in normal modes until proven):
1. Logical camera 0, physical 2. Set `SensorBinningMode` (try 0, 1, 2) as a session parameter and request key. Capture RAW_SENSOR + YUV at 4080x3072. Log session success, the `sensorBinningFactor` result, image size, and whether the field of view is full or a center crop (compare against a normal frame).
2. Repeat with `IsCameraApp1P` = 1 added.
3. With raw Camera2: try an 8160x6144 RAW_SENSOR output with `OutputConfiguration.setSensorPixelModeUsed(SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)` and the request key `SENSOR_PIXEL_MODE` = MAXIMUM_RESOLUTION, with and without the vendor tags. Expect a framework error; log the exact message.
4. Write results to `docs/filmmaster/hires-experiment.md` and the roadmap doc.

Rules: vendor tags are undocumented and may change with any Pixel update, so any feature built on them must detect failure and fall back to the normal 12.5 MP path. If the camera service errors, close and reopen the camera; nothing here can harm the phone. Don't change normal capture paths during the experiment.

## GitHub

- Repo: https://github.com/RMac0001/filmmaster (public). `origin` is that repo; `upstream` is google/jetpack-camera-app.
- `main` is FilmMaster. Local `jca-main` tracks `upstream/main`, for pulling in JCA changes later.
- Work on `claude/<feature>` branches and open a PR to `main`. CI (`.github/workflows/ci.yml`) builds the stable debug APK and keeps it as an artifact, and runs every unit test beside it (since Dec 24, 2026; locally: `gradlew.bat testStableDebugUnitTest testDebugUnitTest --continue`). When a change alters what a test expects, update the test in the same PR. Claude merges the PR (merge commit) once CI is green; Roger doesn't merge.

## Keeping Jetpack up to date

At the start of each phase, before the plan is shown to Roger:

1. Check for newer **stable** releases of CameraX and the other Jetpack/AndroidX libraries in `gradle/libs.versions.toml`, plus new commits on `upstream/main` (fetch and compare with `jca-main`). Alpha, beta and RC versions only if Roger asks.
2. Read the release notes for each update and list any breaking changes, deprecations or behavior changes that touch FilmMaster code (especially `CameraSession.kt`, `manual/`, `mic/MicRouter.kt`, Dual mode and the stream-sharing limits in Lessons learned).
3. Put the findings in the phase plan: what's new, what it would fix or unlock, what might break, and a recommendation (upgrade now, later, or skip).

Upgrading, once Roger OKs it:

- Do it on its own `claude/deps-<name>` branch, separate from feature work, one library (or one tightly linked group, like all CameraX artifacts) at a time.
- No breaking changes to existing features. If an update would remove or change something FilmMaster relies on, don't upgrade; note it and tell Roger.
- After each upgrade: build, install, and re-test the existing modes on the phone (Photo, Video, Night, Dual, RAW, Pro controls, mic routing, QR), not just the new feature. CI must be green before merging.
- Pull JCA changes into `jca-main` first, then merge into `main` on a branch. Keep FilmMaster's `// FilmMaster:` changes when resolving conflicts.
- Record the versions and any lessons in the phase status notes.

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
- Mode strip (`CaptureSubModeUiStateAdapter.kt`): Scan | Motion | Night | Portrait | Photo | Video | Slow Motion | Time Lapse | Dual | Panorama.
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
