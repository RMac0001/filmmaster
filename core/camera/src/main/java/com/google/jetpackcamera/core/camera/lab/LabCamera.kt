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
package com.google.jetpackcamera.core.camera.lab

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

private const val STEP_MS = 5_000L
private const val WAIT_MS = 1_000L
private const val WAIT_TRIES = 20

/** FilmMaster: opening a camera and a session with plain Camera2, shared by the Lab tests and the laser. */
internal object LabCamera {
    /** After a driver restart the camera is gone for a few seconds; wait until it's back. */
    suspend fun waitFor(manager: CameraManager, id: String) {
        repeat(WAIT_TRIES) {
            if (runCatching { id in manager.cameraIdList }.getOrDefault(false)) return
            delay(WAIT_MS)
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun open(manager: CameraManager, id: String, handler: Handler): CameraDevice =
        withTimeout(STEP_MS) {
            suspendCancellableCoroutine { cont ->
                manager.openCamera(
                    id,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            if (cont.isActive) cont.resume(camera) else camera.close()
                        }

                        override fun onDisconnected(camera: CameraDevice) {
                            camera.close()
                            cont.fail("disconnected")
                        }

                        override fun onError(camera: CameraDevice, error: Int) {
                            camera.close()
                            cont.fail("camera error $error")
                        }
                    },
                    handler
                )
            }
        }

    suspend fun configure(
        device: CameraDevice,
        outputs: List<OutputConfiguration>,
        handler: Handler,
        parameters: CaptureRequest? = null
    ): CameraCaptureSession = withTimeout(STEP_MS) {
        suspendCancellableCoroutine { cont ->
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                { handler.post(it) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resume(session) else session.close()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) =
                        cont.fail("session configuration failed")
                }
            )
            parameters?.let { config.sessionParameters = it }
            device.createCaptureSession(config)
        }
    }

    private fun CancellableContinuation<*>.fail(why: String) {
        if (isActive) resumeWithException(IllegalStateException(why))
    }
}
