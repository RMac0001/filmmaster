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
package com.google.jetpackcamera.feature.preview.recording

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.jetpackcamera.feature.preview.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "BgRecordingService"
private const val CHANNEL_ID = "filmmaster_recording"
private const val NOTIFICATION_ID = 4210
private const val ACTION_STOP_RECORDING = "com.roger.filmmaster.action.STOP_RECORDING"

/**
 * Foreground service that keeps FilmMaster allowed to use the camera and microphone while a
 * video is recording, so recording continues after the user switches to another app.
 *
 * It is started when a recording begins (while the app is on screen, as Android requires) and
 * stops itself as soon as [RecordingSessionBus.isRecording] turns false.
 */
class BackgroundRecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_RECORDING) {
            Log.d(TAG, "Stop requested from notification")
            RecordingSessionBus.requestStop()
            return START_NOT_STICKY
        }
        if (!isForeground) {
            if (!goForeground()) {
                stopSelf()
                return START_NOT_STICKY
            }
            isForeground = true
            scope.launch {
                RecordingSessionBus.isRecording.first { !it }
                Log.d(TAG, "Recording finished, leaving foreground")
                ServiceCompat.stopForeground(
                    this@BackgroundRecordingService,
                    ServiceCompat.STOP_FOREGROUND_REMOVE
                )
                isForeground = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun goForeground(): Boolean {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.background_recording_channel))
                .build()
        )
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the background recording service", e)
            false
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_filmmaster_recording)
        .setContentTitle(getString(R.string.background_recording_title))
        .setContentText(getString(R.string.background_recording_text))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(true)
        .setUsesChronometer(true)
        .setWhen(System.currentTimeMillis())
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(openAppIntent())
        .addAction(0, getString(R.string.background_recording_stop), stopIntent())
        .build()

    private fun openAppIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        } ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this,
        1,
        Intent(this, BackgroundRecordingService::class.java).setAction(ACTION_STOP_RECORDING),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    companion object {
        /** Starts the service. Call this while the camera screen is visible. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, BackgroundRecordingService::class.java)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Could not start background recording", e)
            }
        }
    }
}
