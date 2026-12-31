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
package com.google.jetpackcamera.ui.components.capture

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Build

/** FilmMaster: whether the lock screen is up, so only the camera opened over it can be used. */
val Context.isPhoneLocked: Boolean
    get() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

/**
 * FilmMaster: runs [action] at once on an unlocked phone; otherwise asks for the unlock first and
 * runs it after that, or [onCancel] if the phone stays locked.
 */
fun Activity.whenUnlocked(onCancel: () -> Unit = {}, action: () -> Unit) {
    if (!isPhoneLocked) {
        action()
        return
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        onCancel()
        return
    }
    getSystemService(KeyguardManager::class.java).requestDismissKeyguard(
        this,
        object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = action()

            override fun onDismissCancelled() = onCancel()

            override fun onDismissError() = onCancel()
        }
    )
}
