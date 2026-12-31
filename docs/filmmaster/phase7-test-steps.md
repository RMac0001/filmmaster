# Phase 7 test steps

To open the editor: tap the round thumbnail beside the shutter, swipe to a photo or video, then tap
Edit at the bottom. Edits always save a new copy; your original stays as it was. In both editors,
Undo and Redo are at the top, and holding a finger on the picture shows the original.

After a test, tell Claude which ones you tried and what you saw.

## Photo editor: Crop, Adjust, Filters

1. Open a photo, tap Edit, then Crop. Tap 1:1, then drag the frame's corners.
2. Tap Rotate, then Flip. Move the Straighten slider.
3. Expected: the picture follows each change, and the frame never shows an empty corner.
4. Tap Adjust, choose Exposure, and move the slider. Try Shadows and Warmth.
5. Tap Filters, choose Golden, and set Strength to about 50%.
6. Hold a finger on the picture. Expected: the original shows until you let go.
7. Tap Undo twice, then Redo once. Expected: one step comes back.
8. Tap Save Copy. Expected: the viewer moves to a new photo named `PXL_….edit.jpg`. The original is
   next to it, unchanged.

## Erase

1. Open a photo with something small to remove (a sign, a stain, a person far away). Tap Edit, Erase.
2. Brush over it with a finger, or tap the object. Expected: the marked area is tinted.
3. Tap Erase. Expected: "Erasing…" for a few seconds, then the object is gone.
4. Do the same with something large. Expected: also gone, but the filled area looks softer.
5. Tap Undo. Expected: the object is back.

## Background and cutouts

1. Open a photo of a person or an object. Tap Edit, Background.
2. Expected: "Finding the subject…", then the choices Original, Blur, Color, Photo, Transparent.
3. Tap Blur and move the slider. Expected: only the background blurs.
4. Tap Color, then Blue. Expected: a plain blue background, with clean edges around the subject.
5. Tap Photo and pick another photo. Expected: the subject stands in front of that photo.
6. If there are several subjects, tap one. Expected: it's left out. Tap it again to put it back.
7. Tap Save Cutout. Expected: a photo named `PXL_….cutout.png` with a see-through background.
8. Tap Add to My Stickers. Expected: "Added as My Sticker …".

## Stickers

1. Open any photo, tap Edit, Stickers. Tap your new sticker.
2. Drag it with one finger; pinch and twist with two. Expected: it moves, resizes and turns.
3. Tap Save Copy. Expected: the sticker is in the copy.

## Video editor

1. Open a video, tap Edit. It opens on Trim. Drag both ends of the bar inward.
2. Expected: the picture shows the frame at the end you're moving, and the times under it change.
3. Tap Play. Expected: only the part you kept plays.
4. Tap Crop and choose 1:1. Tap Filters and choose Golden. Tap Play. Expected: both show live.
5. Tap Trim, then Mute if you want no sound. Tap Save Copy.
6. Expected: "Saving a copy…" with a percentage, then a video named `PXL_….Edit.mp4`.
7. Repeat with an HDR video. Expected: the copy is still HDR and as bright as the original.

## Eye Contact

1. Video mode, switch to the front camera. Record about 15 seconds: look straight at the lens for
   3 seconds, then read something on the screen, blink a few times, and glance to the side once.
2. Open the video, tap Edit, then Eye Contact (the last tool; swipe the row to reach it).
3. Tap Auto. Expected: "Finding where the eyes look…" for a few seconds, then your eyes sit a
   little higher, toward the lens. Strength starts at 60%.
4. Tap Play. Expected: blinks look normal, and the side glance is left alone.
5. Hold a finger on the picture to compare with the original.
6. Pause while you're looking straight at the lens. Tap Looking at Lens Here. Tap Play.
   Expected: the reading part moves toward the look you chose.
7. If your eyes are still too low, set Strength to 100%, or tap Up / Down and move the slider.
8. Tap Save Copy. Expected: it takes about twice the video's length, then the copy opens. The
   original is still there.

Tell Claude whether the eyes look natural, and whether anything flickers during blinks. So far
this has only been tried on portraits turned into test clips, not on a real person talking.
