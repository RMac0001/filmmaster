# Phase 5 test steps

Each test says where to go, what to do, and what you should see if it works. "Camera Tools" is
the button at the top of the camera screen. "Settings" is opened the same way as for Camera
Extras. Saved photos and videos are in Google Photos (or the Files app, DCIM/Camera).

After a test, tell Claude which ones you tried and what you saw. If something fails, Claude reads
the phone's log, so test while it's plugged in when you can.

## Night chip, Macro and Underwater

**Night chip**
1. Open Photo mode in a dark room (lights off, a little light from a hallway).
2. Wait 2–3 seconds without moving.
3. Expected: a white "☾ Night" chip appears low on the viewfinder. Tap it: the camera switches to
   Night mode. Tap ✕ instead to dismiss it.

**Macro**
1. Photo mode, 1x zoom. Hold the phone about 5 cm (2 in) from a flower, coin or printed text.
2. Expected: within a second a yellow "✿ Macro" chip appears at the top and the picture becomes
   sharp (the phone switched to the ultrawide lens for close focus).
3. Take a photo: it should be sharp. Tap "✿ Macro" to turn it off: the picture goes back to the
   main lens.

**Underwater**
1. Photo or Video, open Camera Tools, Underwater: On.
2. Point the camera at something blue or green (a blue towel, or a photo of the sea on a screen).
3. Expected: over a second or two the blue-green tint fades toward neutral gray. Off brings it
   back.

## Portrait

1. Swipe the mode strip to Portrait (between Night and Photo).
2. Have a person stand 1–2 m (3–6 ft) away with the room behind them.
3. Expected: the background is blurred live, the person stays sharp.
4. Open Camera Tools and try each row:
   - Aperture: lower numbers (f/1.4) blur more, higher (f/8) blur less.
   - Light: each option relights the face differently.
   - Retouch: On smooths skin slightly.
5. Take a photo. Expected: the saved photo has the same blur, with clean edges around hair and
   shoulders.

## Cinematic Blur

1. Video mode, Camera Tools, Style: Cinematic Blur. Set Aperture to f/2.
2. Point at a person 1–2 m away, record 10 seconds, stop.
3. Expected: the saved video has the background blurred and the person sharp throughout,
   right side up.

## Motion Photos and Top Shot

1. Settings, Camera Extras, Motion Photos and Top Shot: On (it's already on).
2. Photo mode: take a photo of someone moving or talking.
3. Open it in Google Photos. Expected: a "Motion" (or play) button; pressing it plays about 3
   seconds around the moment you pressed the shutter.
4. Top Shot: take a photo of a person while they blink. Expected: a few seconds later a second
   photo named `PXL_….topshot.jpg` appears with their eyes open.

## Single Take

1. Video mode, Camera Tools, Style: Single Take.
2. Press record and film something lively. It stops by itself after 10 seconds.
3. Expected: the video is saved, and about 20–30 seconds later 4 extra photos named
   `PXL_….singletake.jpg` appear: the sharpest moments, at least 1.5 s apart.

## Best Take

1. Photo mode, Camera Tools, Group: Best Take.
2. Photograph two or more people. Ask one to blink right as you press the shutter.
3. Expected: the normal photo saves at once. About a second later a second photo named
   `PXL_….besttake.jpg` appears with the blinker's eyes open (their face taken from a frame just
   after). If everyone looked fine, no extra photo is made.

## Add Me

1. Photo mode, Camera Tools, Group: Add Me.
2. Take a photo of one or more people, with a space left for you.
3. Expected: that photo shows small at the top left with "Swap places, line up, shoot".
4. Hand the phone to someone in the first photo. You step into the space. They line the view up
   with the small photo and take the second shot.
5. Expected: a few seconds later a photo named `PXL_….addme.jpg` shows everyone together. Both
   originals are kept. ✕ on the small photo starts over.

## Panorama

1. Swipe the mode strip to Panorama (the last mode, after Dual).
2. Tap the shutter. Turn slowly to the right on the spot, keeping the yellow dot on the line.
3. If "Slow down" shows, turn more slowly.
4. Tap Done (or stop moving for 2 seconds).
5. Expected: "Stitching…" for a few seconds, then a wide photo named `PXL_….Panorama.jpg`
   with no breaks or doubled edges.
6. Repeat turning to the left. Expected: also saved, reading left to right correctly.

## Motion mode: High Res and ND Filter

**High Res**
1. Swipe the mode strip to Motion, Camera Tools, Style: High Res.
2. Point at something detailed (a bookshelf or a printed page), hold still, tap the shutter.
3. Expected: "Processing…" for a few seconds, then a photo of about 5,730 × 4,300 pixels
   (about 24 MP; Google Photos shows the size under the ⓘ info). Zoomed in, fine text should
   look cleaner than in a normal Photo-mode shot.

**ND Filter**
1. Motion mode, Camera Tools, Style: ND Filter.
2. Rest the phone on something steady, aimed at moving water, a busy street or a fan.
3. Tap the shutter and hold still for the 8-second countdown.
4. Expected: still things are sharp; moving water turns silky, people walking blur away.

## Multi-frame RAW

1. Photo mode, Camera Tools, Pro section, RAW: On.
2. A new row appears: RAW Frames. Choose 4.
3. In a dim room, hold still and take a photo. It takes about 2 seconds (4 pictures in a row).
4. Expected: the JPEG saves at once; a few seconds later a `.dng` file with the same name
   appears (Files app, DCIM/Camera). Opened in Lightroom or Snapseed and brightened, it should
   show less grain than a RAW Frames 1 shot of the same scene.
5. Try 8 as well. Set RAW back to Off when done.

## Astro and Sky Guide

**Astro** (needs a clear night sky away from street lights)
1. Motion mode, Camera Tools, Style: Astro.
2. Lean the phone against something steady (a tripod, a car roof, a rock), aimed at the sky.
3. Tap the shutter. Don't touch the phone for about a minute (the countdown shows the time
   left).
4. Expected: "Processing…", then a photo with many more stars than you can see, and much less
   grain than a single Night-mode shot. Afterward the viewfinder goes back to normal brightness.

**Sky Guide**
1. Motion mode, Camera Tools, Style: Astro, then Sky Guide: On. Close Camera Tools.
2. Point the phone at the sky (works indoors too, aimed through a wall or the ceiling).
3. Expected: constellation lines with names (Orion, Big Dipper…), bright star names, and yellow
   N / E / S / W marks on the horizon. Turning the phone moves them smoothly. Outdoors at night,
   the lines should sit on the real stars (within a few degrees).

## Zoom Stabilization

1. Settings, Camera Extras: Zoom Stabilization is On (the default).
2. Photo mode, zoom to 10x or more on something far away (a sign or a roof).
3. Expected: the picture zooms in slightly when you pass 5x, and hand shake moves it much less
   than before. A slow, deliberate turn still pans the view.
4. Turn the switch Off and compare: the view should shake more.

## Horizon Lock

1. Video mode, Camera Tools, Horizon Lock: On (Style must be Normal).
2. Record about 10 seconds while slowly tilting the phone left and right (up to about 10°).
3. Expected: the original video saves at once. About as long as the video later, a second video
   named `PXL_….HorizonLock.mp4` appears with the horizon staying level and the picture
   slightly zoomed in.

## Portrait: Reflector light

1. Open Portrait mode with a person in front of the camera, ideally lit from one side.
2. Open Camera Tools, Light: Reflector.
3. Expected: the shadow side of the face gets lighter and a little warmer, the bright side
   stays the same, and the background is blurred as usual.
4. Take a photo. Expected: the saved photo has the same fill light.

## Multiple Exposure

1. Photo mode, open Camera Tools, Multiple Exposure: Average. Close Camera Tools.
2. Take a photo of something bright, like a lamp or a window.
3. Expected: a small copy appears at the top left with "1 photo" and ✕.
4. Point at something else and take a second photo. Expected: "2 photos" and Done; the small
   copy shows both pictures layered.
5. Tap Done. Expected: "Multiple Exposure saved", and a photo named `PXL_….multiexposure.jpg`
   in Photos. The two single photos are kept too.
6. Try Bright (light trails or a lamp over a dark scene) and Dark (a silhouette against the sky).
7. ✕ starts over without saving. Switching away from Photo turns it Off.

## Director's View

1. Video mode, open Camera Tools, Director's View: Open.
2. Expected: a full-screen camera with "Director's View" at the top and three tiles at the
   bottom (.5x, 1x, 5x). The .5x and 5x tiles show live pictures; 1x has a yellow border.
3. Tap the .5x tile: the main picture switches to the ultrawide. Tap 5x: telephoto. Tap 1x: back.
4. Tap the red button to record. The timer at the top counts. Switch tiles while recording.
5. Tap the button again to stop. Expected: "Saved to Photos", and a video named
   `PXL_….DirectorsView.mp4` that changes lens where you tapped, with sound.
6. Tap ‹ Back: you're back in Video mode and its camera works normally.

## Lab: Multi-Lens Test (for Director's View)

1. Settings, scroll to the bottom, Phone Check, Lab: High-Resolution Test.
2. Tap Run Multi-Lens Test. Keep FilmMaster's camera screen closed during the test (it uses the
   camera itself).
3. Wait about 30 seconds until a list of results appears.
4. Expected: lines like `2 + 3 + 4: 2=30 fps, 3=30 fps, 4=30 fps` or `FAILED …`. Tell Claude
   when it's done (Claude reads the same results from the log).
