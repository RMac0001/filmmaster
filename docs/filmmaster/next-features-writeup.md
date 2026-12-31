# FilmMaster: next features writeup

Written December 31, 2026, for planning the next phases in Claude chat. Attach `pixel-camera-layout-reference.png` with it.

**What to ask Claude chat for:** a phase plan that covers every feature in sections 4 to 7, puts dependencies in the right order, keeps each phase small enough to build and test on the phone, and settles the decisions in section 9.

---

## 1. The project in short

- FilmMaster is Roger's personal Android camera app for one phone, a Pixel 10 Pro XL on Android 17. The goal is to replace the stock camera app.
- It is written in Kotlin and Jetpack Compose, built on Google's Jetpack Camera App (JCA) with CameraX 1.7.0, plus Camera2, ML Kit, LiteRT, ARCore and Media3.
- Phases 0 to 8 are finished. No later phase is planned yet.
- Package: `com.roger.filmmaster`. Repo: https://github.com/RMac0001/filmmaster (public).

### Rules the plan must follow

1. Nothing may cost money: no paid APIs, subscriptions or cloud services. On-device only.
2. Personal use on one phone. No Play Store concerns.
3. American English. Option names in Title Case.
4. No repeated code. Shared code goes in one function. Upstream JCA code stays as it is, so later merges don't conflict.
5. Each phase starts with a check for new stable library versions, then a plan Roger approves before any file is edited.
6. Every feature is its own commit, on a `claude/<feature>` branch, with a pull request and green CI.
7. FilmMaster uses its own icons and names, not Google's artwork.
8. A feature that can't work on this phone is dropped or replaced with a FilmMaster version.

---

## 2. What Roger asked for

1. **All the missing features** found in Open Camera and Camera ZOOM FX.
2. **The Wear OS watch remote.**
3. **Burst to GIF.** This reverses the December 11 decision against it.
4. **FilmMaster's layout to match Pixel Camera's.**

### How the comparison was done

- Open Camera 1.57.1 and Camera ZOOM FX 7.1.1: their built-in text, settings and effect lists were read from the copies on the phone. Neither app was operated, so this says what they offer, not how well it works. Open Camera's help and version history pages were also read.
- Pixel Camera 11.3: opened on the phone, with its screens and menus captured.
- FilmMaster: its code was searched for each feature.

---

## 3. What FilmMaster already has (don't plan these again)

- **Photo:** RAW and multi-frame RAW, HEIF, Ultra HDR, burst, timer 3/10 s, palm timer, repeat 3/5/10, Motion Photos, Top Shot, Best Take, Add Me, multiple exposure, macro chip, Night, Portrait, Panorama, 65:24 Widescreen, AI Zoom.
- **Motion:** Long Exposure, ND Filter, Action Pan, High Res (about 24 MP), Astro with Sky Guide.
- **Video:** 24/30/60 fps, HEVC, high bitrate, HDR, Flat profile, Cinematic Pan, Cinematic Blur, FanCam, Single Take, Horizon Lock, Director's View, Dual, Slow Motion, Time Lapse, Hyperlapse, Star Trails, teleprompter, wind filter, voice cleanup, pause, a maximum duration setting.
- **Pro:** ISO, shutter, white balance, focus, exposure, lens picker, focus peaking, histogram, zebra, waveform, RGB parade, presets.
- **On screen:** thirds grid, level, floating shutter, exposure slider with focus lock, filters, film looks, grain, stickers, doodle, AR Doodle.
- **Smart:** document/text/identify scanning, QR, translation, voice commands, tracking autofocus, Guided Frame, scene optimizer, shot suggestions, dirty lens warning.
- **Other:** location tagging, front camera mirroring, earbud shutter, underwater mode, 3D scanning and measuring, photo and video editors, factory reset.

---

## 4. New features

"From" shows which app has it: **OC** is Open Camera, **ZF** is Camera ZOOM FX. "Now" is what FilmMaster has today. Build notes are proposals, not tested work.

### A. Opening FilmMaster as the phone's camera

This is the biggest gap. The phone lists Google Camera, Open Camera and ZOOM FX as apps that can open as the camera. It doesn't list FilmMaster.

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| A1 | Offered as a camera app for system camera shortcuts | OC, ZF | Missing | Handle `STILL_IMAGE_CAMERA` and `VIDEO_CAMERA`, with the DEFAULT category. Test whether the power button double press can be pointed at it on this phone |
| A2 | Opens over the lock screen | OC | Missing | Handle `STILL_IMAGE_CAMERA_SECURE` and show when locked. While locked, the viewer may show only photos taken in that session; settings, sharing and older photos need an unlock |
| A3 | Quick Settings tiles: Photo, Video, Selfie | OC | Missing | Three tile services that open the matching mode |
| A4 | Home screen widget that takes a photo | OC | Missing | Opens FilmMaster and presses the shutter |
| A5 | Long-press app icon shortcuts | OC | Missing | Photo, Video, Selfie, Scan |
| A6 | Launch Mode: open in Photo, Video or last used | ZF, Pixel | Partial: Settings to Keep can remember the mode | Fits Pixel's "Launch mode" row |

**Known limit:** when another app asks for a photo, Android offers only the built-in camera. The phone listed Google Camera alone for that request, even with Open Camera installed. FilmMaster can't change that.

### B. Shooting

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| B1 | Exposure bracketing: set the number of frames and stops apart, RAW optional | OC | Missing | Camera2 manual exposure through the existing manual layer |
| B2 | HDR merge from bracketed frames, with contrast choices and the option to keep the originals | OC, ZF | Missing as a mode | Reuse the GPU frame alignment from Long Exposure. Must handle movement between frames |
| B3 | Dynamic range boost from one frame (DRO) | OC | Partial: Scene Optimizer and editor sliders | Local tone mapping on the GPU |
| B4 | Noise reduction mode: merges several frames | OC | Partial: High Res, RAW Frames, Night | Could be a 12 MP option on High Res |
| B5 | Focus bracketing: near and far distance, up to 150 frames, optional infinity frame, RAW optional | OC | Missing | Manual focus steps exist. Merging the stack on the phone would go beyond both apps |
| B6 | Stable Shot: fires when the phone is held still, with a steadiness meter, sensitivity and hold time | ZF | Missing | Gyroscope; `GyroPath` already reads rotation |
| B7 | Best Shot: takes several, keeps the steadiest | ZF | Partial: Top Shot | Rank frames by sharpness |
| B8 | Burst review: pick which frames to keep, steadiest already ticked | ZF | Missing | Leads into B9 |
| B9 | **Burst to GIF**, also from interval photos | ZF | Missing | Android has no built-in GIF writer, so FilmMaster needs a small one. Limit size and frame count |
| B10 | Interval photos: separate stills from no delay to 2 hours apart, up to 500 or unlimited | OC, ZF | Partial: Repeat stops at 10; Time Lapse makes video | Extend Repeat. Keep the screen dim and show frames left |
| B11 | More timer lengths: 1 s to 5 min, with beep and spoken countdown | OC | Partial: 3 s, 10 s, Palm | Pixel also has 5 s |
| B12 | Tap or double-tap anywhere to shoot | OC, ZF | Missing | Clashes with tap to focus and with double tap, which switches cameras now |
| B13 | Shutter fired by a loud noise, adjustable | OC, ZF | Missing | Voice Commands already uses the microphone; only one can listen at a time |
| B14 | Pre-shutter frames: saves about a dozen viewfinder frames from before each shot | OC | Partial: Top Shot and Motion Photos | Reuse the Motion Photos buffer |
| B15 | Review each photo right after taking it: keep, share or delete | OC, ZF | Partial: Instant View | Optional auto-continue |
| B16 | More shapes: 3:2, 5:4, 7:5, 2:1, 21:9 and others | ZF | Partial: 3:4, 9:16, 1:1, Widescreen | Crop after capture |
| B17 | Photo size choice | OC, ZF | Missing | Smaller than 12 MP only |
| B18 | Shake warning | ZF | Missing | Shares B6's sensor code |

### C. Focus, exposure and controls

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| C1 | Volume button choices: shutter, zoom, focus, exposure, phone volume, nothing | OC, ZF | Shutter only | Fits Pixel's "Volume key action" |
| C2 | Assignable gestures: four swipes, pinch, spread, long press | ZF | Fixed gestures | Must not break mode swipes or pinch zoom |
| C3 | Magnified view while focusing by hand | OC, Pixel | Missing | Small zoomed picture-in-picture |
| C4 | Focus choices: infinity, locked, macro | OC | Partial: Pro focus dial, macro chip | Quick buttons on the dial |
| C5 | Anti-flicker: 50 Hz, 60 Hz, auto | OC | Missing | Camera2 anti-banding. Check phone support |
| C6 | Noise reduction and sharpening strength | OC | Missing | Camera2 edge and noise modes. Check phone support |
| C7 | White balance lock button | OC | Partial: only in the debug Lab screen | Move into Controls |
| C8 | Face boxes on the viewfinder | OC | Missing | Camera2 face detection |
| C9 | Keyboard and Bluetooth shutter button support | OC | Partial: volume keys and earbuds | Add camera, Enter and Space keys. Many Bluetooth shutter buttons act as a volume key and should already work; not tested |
| C10 | Focus first, then shoot | ZF | Missing | Short focus pass before capture |
| C11 | Double-tap and drag to zoom | OC | Missing | Shares the double-tap conflict in B12 |

### D. Viewfinder aids

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| D1 | More grids: 4x4, 4x2, golden ratio, golden spiral (4 turns), golden triangles, diagonals, crosshair, circle, center square, rabatment | OC, ZF | Thirds only | One grid drawing component with a type list |
| D2 | Crop guides: 1:1 through 3:1, including 65:24 | OC | Missing | Outline only; the photo isn't cut |
| D3 | Ghost image: last photo or a chosen photo, adjustable strength | OC | Only inside Add Me | Reuse `AddMeGuide` |
| D4 | Compass direction and pitch lines | OC | Compass only in Sky Guide | Reuse Sky Guide's math |
| D5 | Level angle number, highlight color and calibration | OC, Pixel | Level line only | Pixel shows the degrees above the line |
| D6 | Readouts: battery, time, free storage, zoom, ISO | OC | ISO and shutter in Pro only | Off by default to keep the screen clean |
| D7 | Brightness histogram types and zebra color choices | OC | One histogram, fixed zebra | Small addition |
| D8 | Keep the screen on | OC | Not found on the main camera screen | Simple switch |
| D9 | Full brightness in sunlight | OC, ZF | Missing | Simple switch |
| D10 | Hide everything except the picture | OC | Missing | Controls return on a tap |
| D11 | Left-handed layout | OC | Missing | Mirrors the shutter row |
| D12 | Lock photo orientation | OC | Missing | For shooting straight down |
| D13 | Border flash or shutter animation when a photo is taken | OC, ZF | Partial: haptics and sound | Three ZF animation styles |

### E. Video

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| E1 | Start a new file automatically at a time or size limit | OC | Partial: stops at a maximum duration | Check for a gap between files |
| E2 | Subtitle file (.srt) with date, time and optional location | OC | Missing | A separate file; the picture stays clean |
| E3 | Video profiles: five log strengths, gamma, Rec. 709, sRGB, JTLog, JTLog2, JTVideo | OC | One Flat profile | Add tone curves. Write FilmMaster's own; Open Camera is GPL |
| E4 | Exact bitrate choice | OC | Partial: High Bitrate switch | List up to what the phone's encoder allows |
| E5 | Stop safely when the battery is nearly empty | OC | Missing | Protects the file |
| E6 | Light blinks while recording | OC | Missing | Visible from a distance |
| E7 | Microphone source and mono/stereo choice | OC | Partial: plugged-in or phone mic | Bluetooth mics stay out, as decided before |
| E8 | Lock the screen while recording | OC | Partial: Underwater Lock | Reuse that lock |

### F. Saving and file details

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| F1 | File name prefix and date pattern | OC, ZF | Fixed `PXL_` names | Change `mediaFilename` once, in one place |
| F2 | Choose the save folder; a new folder each day | OC, ZF | Always DCIM/Camera | The viewer and filmstrip must find the new folders |
| F3 | Photo quality setting | OC, ZF | Missing | JPEG and HEIF |
| F4 | RAW only, without a JPEG | OC | RAW plus JPEG only | The viewer needs a DNG preview |
| F5 | PNG and WebP photos | OC | JPEG, HEIF, Ultra HDR | Converted from the finished photo, so no extra quality |
| F6 | Fuller stamp: location, address, own text, date format, 12/24 hour, color, size, font style, shadow or outline | OC, ZF | Date and time only | Address lookup may need internet. Location stays off by default |
| F7 | Artist and copyright tags | OC | Missing | Written to the photo's details |
| F8 | Remove phone details from photos, or keep only the date | OC | Missing | Applied when saving |
| F9 | Save compass direction and tilt in the photo | OC | Missing | Shares D4 |
| F10 | Only shoot once location is ready | OC | Missing | Off by default |
| F11 | Back up and restore settings to a file | OC | Missing | Include Pro presets, My Filters and stickers |
| F12 | Keep a copy without the look | ZF | Partial: an untouched original is kept inside the app | Offer it as a real second photo |
| F13 | Default message when sharing | ZF | Missing | Small addition |

### G. Creative looks

ZOOM FX has 29 color looks, 23 effects, 6 vignettes, 15 frames, 13 textures and 13 ready-made combinations. FilmMaster must make its own versions, artwork and names.

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| G1 | Distortions: fisheye, pinch in/out, twirl, frosted, light tunnel, mosaic, tiled, offset, stretch | ZF | Missing | GPU shaders in the live look and the editor, one shared set |
| G2 | Mirrors (8 directions) and kaleidoscope | ZF | Missing | Same shader set |
| G3 | Tilt-shift: horizontal, vertical, round | ZF | Missing | Reuse Portrait's blur |
| G4 | Color splash: one color stays, the rest is black and white | ZF | Missing | Pick the color by tapping |
| G5 | Pencil sketch, comic, invert, X-ray, spectrum | ZF | Missing | Edge-detection shaders |
| G6 | Frames: thin, thick, rounded, elegant, grungy, film strip, instant print | ZF | Missing | 15 in ZF |
| G7 | More light leaks, bokeh overlays and scratches | ZF | Partial: Paper, Dust, Light Leak | Extend Texture |
| G8 | Vignette styles | ZF | One slider in the editor | Six in ZF |
| G9 | Ready-made combinations and Random | ZF | Partial: My Filters | One tap applies look, effect, frame and texture |
| G10 | Collage: up to 6 photos from the camera or gallery, layouts, border, background, shuffle | ZF | Missing | Its own screen |
| G11 | Blend photos inside a collage cell | ZF | Partial: Multiple Exposure in the camera | Part of G10 |
| G12 | Remember the last look | ZF | Missing: only saved My Filters are kept | Add to Settings to Keep |

### H. Gallery

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| H1 | Favorites with a filter | ZF | Missing | Use Android's own favorite flag so other gallery apps see it |
| H2 | Select several photos to share, delete, collage or make a GIF | ZF | Missing | Needs a grid view; the viewer has only a filmstrip |
| H3 | Edit any photo on the phone | ZF | Only through FilmMaster's viewer | Photo picker, plus "Edit with FilmMaster" from other apps |
| H4 | Open the phone's own gallery instead | OC, ZF | Missing | Simple switch |

### I. Customizing

| ID | Feature | From | Now | Build notes |
| --- | --- | --- | --- | --- |
| I1 | Choose and reorder what's in the tool row and quick settings | ZF | Only Pro dials can be reordered | Best designed together with the new layout |

---

## 5. Wear OS watch remote

**From:** Camera ZOOM FX, which has a watch remote with live preview.

The phone has the Wear OS companion app and two watch-related apps installed. The watch model, size and Wear OS version aren't known yet.

### What it should do

- Live viewfinder on the watch
- Shutter button, including start and stop for video, with recording time
- Timer: off, 3, 5, 10 s
- Zoom with the crown or bezel
- Switch front and back cameras
- Switch Photo and Video, and later the other modes
- Tap the watch picture to focus
- Show the last photo after a shot, with delete or retake
- Vibration when a photo is taken
- Open FilmMaster on the phone from the watch

### How it would be built

- A new `wear` module in the same project, using Compose for Wear OS. The project has no Wear code now.
- Phone and watch talk through Google Play services' Wearable Data Layer, which is free. Both apps must have the same package name and signing key.
- Commands go as messages. Preview frames go through a channel as small JPEGs; start low, such as 320 px at 10 frames a second, then measure.
- Watch buttons should press the shutter through the existing `LocalRemoteShutter`, so the timer and mode rules still apply.
- Preview frames should come from the viewfinder, not a new camera stream. Photo mode has no room for another stream.
- FilmMaster's shared preview code can't read frames from every viewfinder type. HDR and video viewfinders block copying, so those modes need another method.

### Risks

- Preview delay over Bluetooth is unknown. Test this first, before building the watch screens.
- Installing on the watch needs wireless debugging.
- Android limits opening an app from the background, so starting FilmMaster from the watch may need the phone unlocked or a notification tap.
- Battery use on both devices.

---

## 6. Matching Pixel Camera's layout

Measured from Pixel Camera 11.3.038 on this phone. The screen is 1080 x 2404 pixels, or about 443 dp wide. Sizes are rounded. The back, home and recents buttons are on, so space at the bottom is tighter than with gestures.

### 6.1 Pixel's main screen, top to bottom (Photo)

| Part | Pixel Camera | FilmMaster now | Change |
| --- | --- | --- | --- |
| Top left | Small status icons, such as 12MP; Video shows 4K and Speech Enhancement | Flash icon when flash isn't off | Row of status icons |
| Top right | Camera Coach and Help, 48 dp each | Camera Tools button | Camera Tools moves to the bottom right |
| Viewfinder | Starts 73 dp down, full width, square corners. 4:3 in Photo | Starts 66 dp down, rounded corners. Was set to 9:16 | Square corners, 4:3 by default in Photo, new position |
| Mic label | None | "Phone mic" on the viewfinder | Status icon at the top left |
| Level | Short line with degrees above it | Line without degrees | Match, with D5 |
| Zoom | Pill 240 x 48 dp, inside the bottom of the viewfinder: 0.5, 1x, 2, 5, 10. Round highlight | Pill with .5, 1x, 2, 5. Rounded-square highlight | Add 10, write 0.5, round highlight |
| Shutter | 86 dp, solid white 74 dp center with a gray ring. Mode icon in the center for special modes | White ring with an empty center | Solid center with mode icons |
| Last photo and switch camera | 56 dp rounded squares, on black, left and right of the shutter | Same idea, overlapping the picture in 9:16 | New spacing; gray background |
| Mode row | Scrolling text; selected mode in a 32 dp pill | Same style | Split into photo and video rows |
| Bottom left | 48 dp round settings button | Same place, slightly taller | Make it round |
| Bottom center | Photo/Video switch, 92 x 48 dp | Missing. Photo and Video are modes in the row | Add. JCA already has a slot for it |
| Bottom right | 48 dp round Controls button. In Slow Motion it shows the speed, 1/4x | Empty | Controls button; mode choice where it fits |

In Video, Pixel's viewfinder is 9:16, runs down behind the zoom, shutter and mode row, and only the bottom button row sits on black. Panorama has its own shorter viewfinder with a small preview at the top.

### 6.2 Mode rows

Pixel Camera, left to right:

- **Photo side:** Action Pan, Long Exposure, Add Me, Portrait, **Photo**, Night Sight, Panorama
- **Video side:** Pan, Portrait, **Video**, Night Sight, Slow Motion, Time Lapse

FilmMaster now has one row: Scan, Motion, Night, Widescreen, Portrait, Photo, Video, Slow Motion, Time Lapse, Dual, Panorama.

**Proposed split:**

- **Photo side:** Scan, Action Pan, Long Exposure, Add Me, Portrait, **Photo**, Night, Panorama, Widescreen
- **Video side:** Pan, Portrait, **Video**, Slow Motion, Time Lapse, Dual

What moves:

- Motion splits into Action Pan and Long Exposure. ND Filter and High Res become choices inside Long Exposure and Photo. Astro goes under Night.
- Add Me leaves the Group row and becomes a mode.
- Cinematic Pan and Cinematic Blur leave the Style row and become Pan and Portrait on the video side.
- FanCam and Single Take have no Pixel match. They could stay as a Style row in Video settings.
- A Night video mode doesn't exist in FilmMaster. It would be new work.

### 6.3 Settings sheet

Pixel opens a sheet from the bottom left button, or by swiping up on the viewfinder according to a guide. It has a title, a three-dot button to the full settings, and two tabs. Each row has the name and current choice on the left and round icon buttons on the right.

| Sheet | Pixel's rows | FilmMaster match |
| --- | --- | --- |
| Photo, General | More Light (none, Night Sight, flash), Top Shot, Motion Photo, Timer (off, 3, 5, 10), Macro Focus, Ratio | All possible. Top Shot and Motion Photos share one switch now. Macro has only a chip |
| Photo, Pro | Resolution (12/50 MP), RAW/JPEG, Lens Selection | RAW and lens: yes. 50 MP isn't possible for FilmMaster; offer 12 MP and High Res (24 MP) |
| Video, General | Flash, Video Boost, Resolution (FHD, 4K, 8K), FPS (24, 30, 60), Macro Focus | Flash, resolution, FPS: yes. Video Boost uses Google's cloud: no. 8K: not checked |
| Video, More | Video Stabilization (locked, standard, active), Speech Enhancement | Stabilization and Voice Cleanup: yes |

### 6.4 Controls panel

- **Photo:** replaces the mode row and bottom buttons with a scrolling row of 56 dp icon buttons: Reset All, Shadows, Exposure, White Balance, Focus, Shutter Speed, ISO.
- **Video:** Reset All, Exposure, White Balance.
- The chosen control appears as a horizontal dial where the zoom pill was, with its value in a bubble above.
- A strip across the top of the viewfinder shows lens, focus, shutter speed and ISO. An "A" marks automatic values.
- It closes by dragging the panel down.

FilmMaster has all of these except **Shadows**, which is new. Peaking, histogram, zebra and scopes would be added at the end of this row.

### 6.5 Quick access controls

Up to four sliders on the sides of the viewfinder, two on each side, shown after a tap. They're off by default. The app describes white balance, exposure and shadows. They weren't captured on screen, so their look needs a screenshot. FilmMaster has one exposure slider with focus lock.

### 6.6 Full settings page

Pixel's groups, in order:

1. **General:** Save Location, Camera Sounds, Device Storage, Scan Suggestions, Model Download, Content Credentials
2. **Composition:** Framing Hints, Grid Type, Keep Selfies as Seen, Guided Frame, Camera Coach
3. **Fast Access:** Quick Access Controls, Launch Mode, Volume Key Action, Palm Timer
4. **Photo:** Rich Color, Ultra HDR, Auto Best Take, Depth Features, Frequent Faces, Astrophotography
5. **Video:** Video Stabilization, a few rows not captured, Optimize FPS
6. **Advanced Capture:** Timer Light, Dirty Lens Warning, Underwater
7. **Help and Feedback**

FilmMaster's Settings, Camera Extras and Settings to Keep would be regrouped under these headings. New FilmMaster features need homes too:

| Pixel group | FilmMaster settings to add there |
| --- | --- |
| General | File names, folders, quality, stamp, tags, privacy, backup, reset |
| Composition | Grids, crop guides, ghost image, readouts, left-handed layout |
| Fast Access | Volume buttons, gestures, tiles, watch remote, launch mode |
| Photo | Bracketing options, review, shake warning, looks |
| Video | Profiles, bitrate, splitting files, subtitles, microphone |

### 6.7 Where today's Camera Tools go

Camera Tools is one long panel now. In Pixel's layout it breaks up:

| Today's rows | New place |
| --- | --- |
| Timer, Repeat, Burst, Group, Multiple Exposure | Photo settings, General |
| RAW, RAW Frames, Lens | Photo settings, Pro |
| Horizon Lock, Flat profile, Style, Teleprompter | Video settings, More |
| Pro dials, Peaking, Histogram, Zebra, Scope | Controls panel |
| Filter, Film Look, Grain, Stickers, Doodle | A Looks button in the Controls panel |
| Grid, Underwater | Full settings page, with an optional shortcut |
| 3D Scan, AR Doodle, Director's View | A More entry at the end of the mode row |
| Portrait, Motion, Time Lapse and Widescreen choices | That mode's own settings sheet, with the main one at the bottom right |

### 6.8 Pixel things FilmMaster can't or won't copy

- 50 MP photos: tested in Phase 0b, no route for other apps.
- Video Boost and Video Night Sight processing: Google's own.
- Camera Coach: uses Gemini online; out of scope.
- Content Credentials: dropped by Roger on December 24.
- Google's icons and names.

### 6.9 Not captured yet

Take these screenshots in Pixel Camera if the plan needs them (where to save them: "Reference pictures" in `filmmaster-phase-plan.md`):

1. While recording a video, and while recording is paused
2. After tapping the viewfinder with Quick access controls on
3. Night Sight, Portrait and Time Lapse, each with its settings sheet
4. The front camera
5. The phone held sideways
6. The Video group on the full settings page

### 6.10 Upstream warning

Google's JCA has 45 newer changes that FilmMaster hasn't taken. Many rework this same screen: rotation, side rails, the settings side sheet, the mode row and a grid. They move to CameraX 1.8 snapshot builds, and FilmMaster waits for 1.8 stable.

Building the new layout first means a harder merge later. Waiting means the layout waits on Google. A middle way is to put FilmMaster's layout in its own files through JCA's existing slots, and change JCA's files as little as possible. This is decision 1.

---

## 7. Bug found while checking

**Bug 1: a held recording didn't stop.** In Photo mode with Camera Tools open, a quick upward swipe that began on the shutter started a video. It kept recording after the touch ended, with the lock icon still open. A tap stopped it. This was seen once, using a simulated swipe, so it needs to be repeated by hand. The test clip ran about 20 seconds and has been deleted.
**Not a bug, but worth knowing:** file names switched from UTC to local time on December 31 (commit `d9b7bdde` and after). Older `PXL_` files carry UTC times, so sorting by name mixes them slightly.

---

## 8. What depends on what

- **Layout before most settings.** Sections B to F add dozens of switches. If they're built first, each needs moving later.
- **Bug 1 before the layout**, since the shutter is being rebuilt.
- **A1 before A2 to A6.**
- **B1 before B2.** HDR needs bracketed frames.
- **B8 before B9**, and B9's GIF writer also serves B10 and H2.
- **B6 and B18** share sensor code.
- **G1 to G5** share one shader set. The camera and the editor should both use it.
- **H2 before G10**, so collages can pick photos.
- **F1 and F2 before anything else that writes files.**
- **The watch preview test before the watch app**, and the layout's mode names before the watch's mode list.

### A starting order, to change as needed

| Phase | Contents |
| --- | --- |
| 9 Pixel layout | Bug 1; main screen, Photo/Video switch, mode rows, settings sheet, Controls panel, regrouped settings; D5, I1 |
| 10 Everyday camera | A1–A6; C1, C2, C9; D8, D9; F1–F3; B11 |
| 11 Capture | B1–B8, B10, B12–B18; C3–C8, C10, C11 |
| 12 Aids and saving | D1–D4, D6, D7, D10–D13; F4–F13 |
| 13 Video | E1–E8 |
| 14 Watch remote | Preview test first, then section 5 |
| 15 Creative and gallery | B9; G1–G12; H1–H4 |

---

## 9. Decisions for Roger

1. **Layout and the JCA merge:** build the layout now in separate files (suggested), or wait for CameraX 1.8 and merge first?
2. **How close to Pixel:** the same positions and behavior with FilmMaster's icons (suggested), or also Pixel's colors and motion?
3. **Extra modes:** is the split in 6.2 right for Scan, Widescreen, Dual, ND Filter, High Res, Astro, FanCam and Single Take?
4. **Starting mode shape:** should Photo open at 4:3 like Pixel?
5. **Holding the shutter:** Photo mode records a video on hold, as Pixel does. ZOOM FX shoots a burst. Keep video?
6. **Double tap:** switch cameras (now), take a photo (B12) or zoom (C11)?
7. **Photos while recording:** Open Camera has it, and Roger turned it down on December 11. He has now asked for all features. Is it back in?
8. **Underwater housing remote:** Open Camera supports a Kraken Bluetooth housing. Without that housing it can't be tested. Include or skip?
9. **WebM and 3GPP video:** Open Camera's WebM has no sound, and both are worse than what FilmMaster has. Skip?
10. **Watch:** which model, and does it need every mode or just Photo and Video at first?

### Open Camera features left out, and why

- X-Auto, X-HDR, X-Bokeh and X-Beauty: these need camera extensions this phone doesn't offer to other apps. Only Night is offered, and FilmMaster has it.
- Old scene modes and color effects: covered by Scene Optimizer and Filters.
- Choosing between the old and new Camera API, forcing 4K, and Samsung fixes: not needed on this phone.
- Saving through Android's storage picker: for SD cards and cloud folders. F2 covers folder choice.

---

## 10. Technical limits to plan around

- Photo mode already uses three camera streams. A fourth makes CameraX share streams, which can change the video. Features that need frames should read the viewfinder.
- HDR viewfinders can't be copied back, so frame-reading features need the standard one.
- Photos top out at 12.5 MP; more comes only from combining frames.
- Only one feature can use the microphone at a time.
- The camera driver can restart when given an unsupported stream setup. Test new combinations alone first.
- Heavy work on 12 MP frames belongs on the GPU.
- Every native library must support 16 KB memory pages.
- Open Camera is GPL. Read it for ideas only and never copy its code. ZOOM FX's artwork and looks are its own.

---

## 11. Done means

For each feature: builds, passes CI, installs on the phone, shows no errors in the log, and comes with numbered test steps and the expected result. Existing modes get a quick re-test after the layout change: Photo, Video, Night, Portrait, Dual, Panorama, Slow Motion, Time Lapse, RAW, Pro controls, microphone choice and QR.
