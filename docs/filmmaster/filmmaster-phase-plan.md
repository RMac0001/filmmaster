# FilmMaster phase plan: Phases 9 to 30

Written December 31, 2026. Covers sections 4 to 7 of "FilmMaster: next features writeup" (the writeup). Feature IDs such as A1 point to that document, which has the full detail. Code findings come from reading `main` at `9006e31` (pull request #83). Nothing was built or run.

**Status:** Roger settled all the decisions below on December 31, 2026. Progress is tracked by color in the FilmMaster Feature Roadmap doc (https://claude.ai/artifact/1finNT3Kb6L9gDpxCdzTPW), under "Build plan: Phases 9 to 30".

## Rules for every phase

1. Check for new stable library versions, then write a plan. Roger approves it before any file is edited.
2. Each feature is its own commit on a `claude/<feature>` branch, with a pull request and green CI.
3. Nothing may cost money. On-device only.
4. American English. Option names in Title Case.
5. No repeated code. Change JCA's own files as little as possible.
6. FilmMaster uses its own icons and names. Never copy Open Camera's code (GPL) or ZOOM FX's artwork.
7. A feature that can't work on this phone is dropped or replaced with a FilmMaster version.

**Done means:** it builds, passes CI, installs on the phone, shows no errors in the log, and comes with numbered test steps and expected results.

## Decisions

| # | Question | Recommendation | Status |
| --- | --- | --- | --- |
| 1 | Layout or JCA merge first | **JCA merge first, in two parts:** the 20 changes made before JCA moved to CameraX 1.8 now (Phase 9), and the other 25 once CameraX 1.8 is stable | Confirmed |
| 2 | How close to Pixel | As close as possible, including colors and motion, with FilmMaster's own icons and names. Where the two apps' features don't match, use best judgment and follow Pixel's style | Confirmed |
| 3 | Extra modes | Use the split in 6.2, plus a More entry on both mode rows | Confirmed |
| 4 | Photo shape | Open at 4:3 | Confirmed |
| 5 | Holding the shutter | Video by default, with Burst as a choice (Phase 16) | Confirmed |
| 6 | Double tap | One setting: Switch Camera (default), Take Photo or Zoom | Confirmed (Roger left the choice to Claude) |
| 7 | Photos while recording | Back in only if a stream test passes (Phase 24) | Confirmed |
| 8 | Kraken underwater housing | Skip; it can't be tested | Confirmed |
| 9 | WebM and 3GPP video | Skip | Confirmed |
| 10 | Watch | Pixel Watch 3. Photo and Video first, other modes later | Confirmed |

Decision 3 in detail:

- **Photo row:** Scan, Action Pan, Long Exposure, Add Me, Portrait, **Photo**, Night, Panorama, Widescreen, More (3D Scan, AR Doodle)
- **Video row:** Pan, Portrait, **Video**, Slow Motion, Time Lapse, Dual, More (Director's View)
- ND Filter goes inside Long Exposure, High Res inside Photo's resolution choice, and Astro inside Night.
- FanCam and Single Take stay under Style in Video settings.

---

## Part 1: Replace the stock camera

By the end of Phase 15, FilmMaster should be able to replace the stock camera day to day.

### Phase 9: JCA Merge and Groundwork

**Step 1: merge JCA up to `ce0494b4` (November 30, 2026).**

- This is 20 of the 45 newer changes: everything before JCA moved to CameraX 1.8 snapshots. FilmMaster stays on CameraX 1.7.0 stable.
- It brings the reworked screen: `CaptureSlots`, `CompactPortraitLayout`, side rails, the settings side sheet, the round settings button, and recording time in the mode row.
- A trial merge found conflicts in 7 files: `CameraSession.kt`, `CameraXCameraSystem.kt`, `CameraState.kt`, `ConcurrentCameraSession.kt`, `CaptureScreenComponents.kt`, `CaptureScaffold.kt` and the settings `strings.xml`. Merging all 45 conflicts in 27.
- The trial compared text only. Files that merge without a conflict can still fail to build or behave differently.
- JCA was on a 1.7.0 snapshot at that point, so check that everything it uses is in 1.7.0 stable.
- Run the full re-test list at the end of this plan before going on.

**Step 2: features, one pull request each.**

- **Bug 1:** a held recording didn't stop. Repeat it by hand after the merge, since the merge changes the shutter code. JCA's later change #679 (`4f3b884f`) also reworks the recording lock; read it before writing a fix.
- **A1** system camera shortcuts. The manifest has no `STILL_IMAGE_CAMERA` or `VIDEO_CAMERA` action and no DEFAULT category.
- **A2** opening over the lock screen. While locked, show only photos from that session; settings, sharing and older photos need an unlock.

**Test:** double-press the power button, both locked and unlocked, with FilmMaster set as the default. Android uses a separate secure camera request when locked, so A1 alone isn't enough. With several camera apps and no default chosen, Android asks for an unlock first.

### Phase 10: Main Screen

- Everything in 6.1: viewfinder, status icons, zoom pill, shutter, last photo and switch camera buttons, bottom row, Photo/Video switch
- **D5** level angle, highlight color and calibration

Details from the reference image (see "Reference pictures" at the end):

- Zoom choices come from the mode. Photo: 0.5, 1x, 2, 5, 10. Video: 0.5, 1x, 2, 5. Slow Motion: 1x, 2. Panorama: 1, 2x, 5.
- The bottom right button depends on the mode: Controls in most, the speed in Slow Motion, nothing in Panorama.
- Panorama hides the switch camera button.
- The level is one thin line with the degrees above it, not a line with ticks on each side.
- Leave the top right empty once Camera Tools moves.
- Remove the "Video Capture Success" message; the last photo button already shows the new clip.

Code notes:

- These describe the code after the Phase 9 merge.
- `CaptureScaffold` has slots for the shutter, zoom, Photo/Video switch, mode row, settings button, settings sheet and top bar. Fill them from FilmMaster's own files.
- There is no slot for the bottom right button. Add one to `CompactBottomToolbar` in `CompactPortraitLayout.kt`, and pass it through `CaptureSlots` and `CaptureScaffold`. Keep this edit small.
- JCA's top bar gains `topBarLeadingContent`, which suits the status icons.
- Match Pixel's colors and motion as closely as possible (decision 2).

**Screenshots (taken December 31, 2026):** recording and paused; the phone held sideways. Files: `recording.png`, `recording-paused.png`, `sideways.png`. The front camera wasn't captured; it is optional.

### Phase 11: Modes and Sheets

- 6.2 photo and video mode rows
- 6.3 settings sheets, each with two tabs
- 6.7: move the photo, video and mode rows out of Camera Tools

Details:

- Remove the Capture Mode row (Hybrid Capture). The Photo/Video switch replaces it. Keep hold-to-record in Photo.
- Keep Flash Auto as a fourth choice, though Pixel has no Auto.
- Keep 1:1 beside Pixel's two ratios. Leave room for a More button, since Phase 20 adds shapes.
- Motion Photo stays Off by default (Roger, December 24), though Pixel uses Auto. Give Top Shot its own switch.

**Screenshots (taken December 31, 2026):** Night Sight, Portrait and Time Lapse, each with its settings sheet. Files: `night-sight.png`, `portrait.png`, `time-lapse.png`, and the same names ending in `-settings.png`. `sideways-settings.png` shows a sheet with the phone held sideways.

### Phase 12: Controls Panel

- 6.4 Controls panel, including Shadows, the dial and the readout strip
- 6.5 quick access sliders
- Peaking, histogram, zebra and scopes at the end of the row
- A Looks button for Filter, Film Look, Grain, Stickers and Doodle
- **C4** focus choices
- **C7** white balance lock
- Remove the Camera Tools panel once every row has a new home

Details:

- The shutter row stays visible while the panel is open. Only the mode row and bottom buttons are replaced.
- Each dial has its own end icons.

**Test first:** Shadows must change the saved photo, not only the viewfinder. If it can't, move it to Phase 18.
**Screenshots (taken December 31, 2026):** the quick access sliders and the settings page that chooses them. Files: `quick-access-sliders.png`, `quick-access-controls.png`.

### Phase 13: Settings Page

- 6.6 regrouped settings, with homes for the later features
- **A6** Launch Mode
- **D8** keep the screen on
- **D9** full brightness
- **F11** back up and restore settings. Register every setting in one list, so later features are included automatically
- **G12** remember the last look
- **I1** choose and reorder tools
- Turn the grid off by default, like Pixel

**Screenshot (taken December 31, 2026):** the Video group on the full settings page. File: `camera-settings-video.png`.

### Phase 14: Quick Opening and Buttons

- **A3** Quick Settings tiles
- **A4** home screen widget
- **A5** app icon shortcuts
- **B11** more timer lengths, including 5 s
- **C1** volume button choices
- **C9** keyboard and Bluetooth shutter buttons

### Phase 15: Saving Files

Finish **F1** and **F2** before the rest.

- **F1** file name prefix and date pattern. The saving code checked so far already goes through `mediaFilename`; confirm nothing bypasses it.
- **F2** save folder and daily folders. Saving defaults to `DCIM/Camera` in `DefaultFilePathGenerator`, and `LocalMediaRepository` also searches by folder. Change both together.
- **F3** photo quality
- **F4** RAW only
- **F5** PNG and WebP
- **F12** keep a copy without the look

---

## Part 2: Capture

### Phase 16: Taps and Gestures

- **C10** focus first, then shoot (build before B12)
- **B12** tap to shoot
- **C11** double-tap and drag to zoom
- **C2** assignable gestures. Swipe up opens settings and sideways changes modes by default; a custom gesture replaces these only when chosen
- **C3** magnified view while focusing
- **B13** noise shutter. Only one feature can use the microphone at a time
- Decision 5: Burst as a choice when holding the shutter
- Decision 6: the double tap setting

**Test:** mode swipes and pinch zoom still work.

### Phase 17: Brackets and Intervals

- **B1** exposure bracketing
- **B5** focus bracketing
- **B10** interval photos
- **B15** review after each photo. Phase 19 reuses this screen

**Test:** memory and heat during long runs.

### Phase 18: HDR and Noise

- **C5** anti-flicker and **C6** noise reduction and sharpening strength (check phone support first)
- **B2** HDR merge (needs B1)
- **B3** dynamic range boost from one frame
- **B4** noise reduction mode

### Phase 19: Steady Shots and GIF

- **B6** Stable Shot, then **B18** shake warning (shared sensor code)
- **B7** Best Shot
- **B14** pre-shutter frames
- **B8** burst review, then **B9** Burst to GIF, also from interval photos

**Test:** GIF size and time to save.

---

## Part 3: Viewfinder and photo details

### Phase 20: Composition

- **B16** more shapes
- **B17** photo size
- **D1** more grids. JCA's later change #485 adds a grid overlay; check it first so the work isn't done twice
- **D2** crop guides
- **D3** ghost image
- **D12** lock photo orientation

### Phase 21: Screen Aids

- **C8** face boxes
- **D4** compass and pitch lines, then **F9** save direction and tilt (shared code)
- **D6** readouts
- **D7** histogram types and zebra colors
- **D10** hide everything except the picture
- **D11** left-handed layout
- **D13** border flash or shutter animation

### Phase 22: Photo Details

- **F6** fuller stamp
- **F7** artist and copyright tags
- **F8** remove phone details. It must also cover what F7 and F9 add
- **F10** wait for location
- **F13** default share message

---

## Part 4: Video

### Phase 23: Safe Recording

- **E1** start a new file at a limit (measure the gap between files)
- **E2** subtitle file
- **E5** stop safely on low battery
- **E6** blinking light
- **E8** lock the screen while recording

### Phase 24: Video Quality

- **E3** video profiles, using FilmMaster's own curves
- **E4** exact bitrate
- **E7** microphone source and mono or stereo. Bluetooth microphones stay out
- Photos while recording, if approved. Run the stream test by itself first, because an unsupported stream setup can restart the camera driver

---

## Part 5: Watch remote

### Phase 25: Watch Basics

**Watch:** Pixel Watch 3. Check its size (41 or 45 mm) and Wear OS version at the start of the phase.

**First, before any screens:** measure the preview delay over Bluetooth, starting at 320 px and 10 frames a second. If it's too slow, build the remote without live view.

- `wear` module, with the same package name and signing key as the phone app
- Live view, shutter, recording time, timer, zoom, camera switch, Photo/Video switch, vibration
- Commands go through `LocalRemoteShutter`

### Phase 26: Watch Extras

- Tap to focus
- Last photo with delete or retake
- Open FilmMaster on the phone
- Other modes
- Another preview method for HDR and video viewfinders, which block copying

---

## Part 6: Gallery and creative

### Phase 27: Gallery

- **H1** favorites
- **H2** grid view and multi-select
- **H3** edit any photo on the phone
- **H4** open the phone's own gallery

### Phase 28: Effects

One shared shader set for the camera and the editor. Test the live frame rate.

- **G1** distortions
- **G2** mirrors and kaleidoscope
- **G3** tilt-shift
- **G4** color splash
- **G5** sketch, comic, invert, X-ray, spectrum

### Phase 29: Frames and Combinations

- **G6** frames
- **G7** more textures
- **G8** vignette styles
- **G9** ready-made combinations and Random (build last)

### Phase 30: Collage

- **G10** collage (needs H2)
- **G11** blend photos inside a cell

---

## Floating phase: JCA Merge, Part 2

Do this between two phases once CameraX 1.8 is stable, separate from feature work. It covers the remaining 25 changes, plus any newer ones. CameraX 1.8 reached its first alpha on December 16, 2026. Version 1.7 took about eight months from first alpha to stable, so 1.8 may be stable around August 2027 (an estimate).

- A useful change can be taken earlier by itself if it builds on CameraX 1.7.0.
- Leave out JCA's new app icon.
- CameraX 1.8 alpha adds a check for ultra-high-resolution sensors (`isUltraHighResolutionSensorSupported`). Run it to retest 50 MP. The Phase 0b result, no route for other apps, stands until then.

## Re-test after the layout phases (10 to 13)

Photo, Video, Night, Portrait, Dual, Panorama, Slow Motion, Time Lapse, RAW, Pro controls, microphone choice and QR.

## Reference pictures

They are in `C:\Users\roger\AndroidStudioProjects\FilmMaster-reference`, a folder beside the project, on Roger's computer:

- `pixel-camera-layout-reference.png`: 18 labeled screens in one picture.
- `pixel-camera\`: Pixel Camera's screens at full size, some with an `.xml` file giving the position of each item. The screenshots for Phases 10 to 13 are here too, under the file names given in each phase.
- `filmmaster-dec-31\`: FilmMaster's own screens before the new layout.
- `README.md`: what each picture shows.

The pictures show the inside of a home and a person's face, and the repo is public. Never commit them or copy them into the project folder.

At the start of Phases 10 to 13, look at the phase's screenshots there. If the folder is missing, ask Roger.

## Open items for Roger

None. The screenshots for Phases 10 to 13 were taken on December 31, 2026.
