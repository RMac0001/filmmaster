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
package androidx.camera.video;

import android.annotation.SuppressLint;

import androidx.annotation.NonNull;
import androidx.camera.video.internal.audio.AudioStreamImpl;

import com.google.jetpackcamera.core.camera.mic.RoutedAudioStream;

/**
 * FilmMaster: gives CameraX's Recorder a microphone stream that records from the mic chosen by
 * MicRouter. Lives in CameraX's package because Recorder.Builder#setAudioStreamFactory is
 * package-private.
 */
// CameraX asks for the sound stream only once recording with sound is allowed.
@SuppressLint({"RestrictedApi", "MissingPermission"})
public final class FilmMasterAudio {
    private FilmMasterAudio() {
    }

    @NonNull
    public static Recorder.Builder routeMicrophone(@NonNull Recorder.Builder builder) {
        return builder.setAudioStreamFactory((settings, context) ->
                new RoutedAudioStream(new AudioStreamImpl(settings, context), context));
    }
}
