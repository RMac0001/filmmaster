/*
 * Copyright (C) 2023 The Android Open Source Project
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
package com.google.jetpackcamera.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.jetpackcamera.BuildConfig
import com.google.jetpackcamera.feature.postcapture.PostCaptureScreen
import com.google.jetpackcamera.feature.preview.ardoodle.ArDoodleScreen
import com.google.jetpackcamera.feature.preview.directors.DirectorsViewScreen
import com.google.jetpackcamera.feature.preview.navigation.navigateToPreview
import com.google.jetpackcamera.feature.preview.navigation.previewScreen
import com.google.jetpackcamera.feature.preview.navigation.returnToPreview
import com.google.jetpackcamera.feature.preview.scan3d.Scan3dScreen
import com.google.jetpackcamera.model.CaptureEvent
import com.google.jetpackcamera.model.DebugSettings
import com.google.jetpackcamera.model.ExternalCaptureMode
import com.google.jetpackcamera.permissions.navigation.PermissionsRoute
import com.google.jetpackcamera.permissions.navigation.isPermissionsRoute
import com.google.jetpackcamera.permissions.navigation.navigateToPermissions
import com.google.jetpackcamera.permissions.navigation.permissionsScreen
import com.google.jetpackcamera.permissions.navigation.popUpToPermissions
import com.google.jetpackcamera.settings.DefaultCameraSettings
import com.google.jetpackcamera.settings.SettingsScreen
import com.google.jetpackcamera.settings.VersionInfoHolder
import com.google.jetpackcamera.settings.capability.CameraCapabilitiesScreen
import com.google.jetpackcamera.settings.capability.HiResLabScreen
import com.google.jetpackcamera.settings.keep.CameraExtrasScreen
import com.google.jetpackcamera.settings.keep.SettingsToKeepScreen
import com.google.jetpackcamera.ui.Routes.AR_DOODLE_ROUTE
import com.google.jetpackcamera.ui.Routes.CAMERA_CAPABILITIES_ROUTE
import com.google.jetpackcamera.ui.Routes.CAMERA_EXTRAS_ROUTE
import com.google.jetpackcamera.ui.Routes.DIRECTORS_VIEW_ROUTE
import com.google.jetpackcamera.ui.Routes.HIRES_LAB_ROUTE
import com.google.jetpackcamera.ui.Routes.POST_CAPTURE_ROUTE
import com.google.jetpackcamera.ui.Routes.SCAN_3D_ROUTE
import com.google.jetpackcamera.ui.Routes.SETTINGS_ROUTE
import com.google.jetpackcamera.ui.Routes.SETTINGS_TO_KEEP_ROUTE
import com.google.jetpackcamera.ui.components.capture.UnderwaterLock
import com.google.jetpackcamera.ui.components.capture.turnUpright
import com.google.jetpackcamera.ui.components.capture.whenUnlocked
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

@Composable
fun JcaApp(
    externalCaptureMode: ExternalCaptureMode,
    shouldReviewAfterCapture: Boolean,
    captureUris: List<Uri>,
    debugSettings: DebugSettings,
    onRequestWindowColorMode: (Int) -> Unit,
    onFirstFrameCaptureCompleted: () -> Unit,
    openAppSettings: () -> Unit,
    onStoragePermissionGranted: () -> Unit,
    onCaptureEvent: (CaptureEvent) -> Unit,
    modifier: Modifier = Modifier,
    isDarkTheme: Boolean = true,
    onCloseCamera: () -> Unit = {},
    // FilmMaster: each item closes whatever is open over the camera screen.
    returnToCamera: Flow<*> = emptyFlow<Unit>()
) {
    JetpackCameraNavHost(
        modifier = modifier,
        externalCaptureMode = externalCaptureMode,
        shouldReviewAfterCapture = shouldReviewAfterCapture,
        captureUris = captureUris,
        debugSettings = debugSettings,
        onOpenAppSettings = openAppSettings,
        onStoragePermissionGranted = onStoragePermissionGranted,
        onRequestWindowColorMode = onRequestWindowColorMode,
        onFirstFrameCaptureCompleted = onFirstFrameCaptureCompleted,
        onCaptureEvent = onCaptureEvent,
        isDarkTheme = isDarkTheme,
        onCloseCamera = onCloseCamera,
        returnToCamera = returnToCamera
    )
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun JetpackCameraNavHost(
    modifier: Modifier = Modifier,
    externalCaptureMode: ExternalCaptureMode,
    shouldReviewAfterCapture: Boolean,
    captureUris: List<Uri>,
    debugSettings: DebugSettings,
    onOpenAppSettings: () -> Unit,
    onStoragePermissionGranted: () -> Unit,
    onRequestWindowColorMode: (Int) -> Unit,
    onFirstFrameCaptureCompleted: () -> Unit,
    onCaptureEvent: (CaptureEvent) -> Unit,
    isDarkTheme: Boolean = true,
    onCloseCamera: () -> Unit = {},
    returnToCamera: Flow<*> = emptyFlow<Unit>(),
    navController: NavHostController = rememberNavController()
) {
    // A single owner for system bar visibility, driven by the destination that is currently on top
    // of the back stack. This must live above the NavHost: during a transition both the outgoing
    // and the incoming destination are composed, so a per-screen effect would let the outgoing
    // screen's cleanup run last and undo the incoming screen's request.
    // The preview screen's layout reports when the window is too short for the navigation bar to
    // stay visible. The report is only applied while the preview destination is on top, so it
    // stays owned by this policy rather than by the screen.
    val backStackEntry by navController.currentBackStackEntryAsState()
    var previewRequiresImmersive by remember { mutableStateOf(false) }
    // FilmMaster: Underwater Lock hides the navigation bar too.
    val underwaterLock by UnderwaterLock.on.collectAsState()
    SystemBarsPolicyEffect(
        systemBarsPolicyFor(
            backStackEntry?.destination?.route,
            previewRequiresImmersive || underwaterLock
        ),
        isDarkTheme = isDarkTheme
    )

    // FilmMaster: camera shortcuts. The camera screen must start upright.
    val activity = LocalActivity.current
    var shortcutCount by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(returnToCamera, activity) {
        returnToCamera.collect {
            activity?.turnUpright()
            navController.returnToPreview()
            shortcutCount++
        }
    }

    CameraPermissionGuard(navController)
    StoragePermissionGuard(onStoragePermissionGranted)

    NavHost(
        navController = navController,
        startDestination = PermissionsRoute.toString(),
        modifier = modifier
    ) {
        val requestablePermissions = buildList {
            add(android.Manifest.permission.CAMERA)
            if (externalCaptureMode == ExternalCaptureMode.Standard) {
                add(android.Manifest.permission.RECORD_AUDIO)
                add(android.Manifest.permission.ACCESS_FINE_LOCATION)
                add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                    add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
        }
        permissionsScreen(
            requestablePermissions = requestablePermissions,
            onAllPermissionsGranted = {
                navController.navigateToPreview {
                    popUpToPermissions()
                }
            },
            onOpenAppSettings = onOpenAppSettings
        )

        previewScreen(
            shortcutCount = { shortcutCount },
            externalCaptureMode = externalCaptureMode,
            shouldCacheReview = shouldReviewAfterCapture,
            captureUris = captureUris,
            debugSettings = debugSettings,
            onRequestWindowColorMode = onRequestWindowColorMode,
            onFirstFrameCaptureCompleted = onFirstFrameCaptureCompleted,
            onNavigateToSettings = {
                // FilmMaster: over the lock screen, Settings needs an unlock.
                activity?.whenUnlocked { navController.navigate(SETTINGS_ROUTE) }
            },
            onNavigateToDirectorsView = { navController.navigate(DIRECTORS_VIEW_ROUTE) },
            onNavigateToArDoodle = { navController.navigate(AR_DOODLE_ROUTE) },
            onNavigateToScan3d = { navController.navigate(SCAN_3D_ROUTE) },
            onNavigateToPostCapture = { navController.navigate(POST_CAPTURE_ROUTE) },
            onCaptureEvent = onCaptureEvent,
            onCloseCamera = onCloseCamera,
            onRequiresImmersiveChange = { previewRequiresImmersive = it }
        )

        composable(
            route = SETTINGS_ROUTE,
            enterTransition = {
                fadeIn(
                    animationSpec = tween(easing = LinearEasing)
                ) + slideIntoContainer(
                    animationSpec = tween(easing = EaseIn),
                    towards = AnimatedContentTransitionScope.SlideDirection.Start
                )
            },
            exitTransition = {
                slideOutOfContainer(
                    animationSpec = tween(easing = EaseOut),
                    towards = AnimatedContentTransitionScope.SlideDirection.End
                )
            }
        ) {
            SettingsScreen(
                versionInfo = VersionInfoHolder(
                    versionName = BuildConfig.VERSION_NAME,
                    buildType = BuildConfig.BUILD_TYPE
                ),
                onNavigateBack = { navController.popBackStack() },
                onOpenAppSettings = onOpenAppSettings,
                // FilmMaster: capability check.
                onOpenCameraCapabilities = { navController.navigate(CAMERA_CAPABILITIES_ROUTE) },
                onOpenHiResLab = if (BuildConfig.DEBUG) {
                    { navController.navigate(HIRES_LAB_ROUTE) }
                } else {
                    null
                },
                // FilmMaster: Settings to keep.
                onOpenSettingsToKeep = { navController.navigate(SETTINGS_TO_KEEP_ROUTE) },
                onOpenCameraExtras = { navController.navigate(CAMERA_EXTRAS_ROUTE) },
                cameraSettingsSlot = {
                    DefaultCameraSettings(
                        customEffectSlot = {
                            JcaEffectsSetting()
                        }
                    )
                }
            )
        }

        // FilmMaster: Phase 0 capability check.
        composable(CAMERA_CAPABILITIES_ROUTE) {
            CameraCapabilitiesScreen(onNavigateBack = { navController.popBackStack() })
        }

        // FilmMaster: Settings to keep.
        composable(CAMERA_EXTRAS_ROUTE) {
            CameraExtrasScreen(onNavigateBack = { navController.popBackStack() })
        }
        composable(SETTINGS_TO_KEEP_ROUTE) {
            SettingsToKeepScreen(onNavigateBack = { navController.popBackStack() })
        }

        // FilmMaster: Phase 0b high-resolution Lab, debug builds only.
        if (BuildConfig.DEBUG) {
            composable(HIRES_LAB_ROUTE) {
                HiResLabScreen(onNavigateBack = { navController.popBackStack() })
            }
        }

        // FilmMaster: Director's View runs its own Camera2 session.
        composable(DIRECTORS_VIEW_ROUTE) {
            DirectorsViewScreen(onNavigateBack = { navController.popBackStack() })
        }

        // FilmMaster: 3D Scan and Measure run their own camera sessions.
        composable(SCAN_3D_ROUTE) {
            Scan3dScreen(onNavigateBack = { navController.popBackStack() })
        }
        // FilmMaster: AR Doodle runs its own ARCore session.
        composable(AR_DOODLE_ROUTE) {
            ArDoodleScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(
            POST_CAPTURE_ROUTE
        ) {
            PostCaptureScreen(onNavigateBack = { navController.popBackStack() })
        }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun CameraPermissionGuard(navController: NavHostController) {
    val cameraPermissionState = rememberPermissionState(android.Manifest.permission.CAMERA)
    val currentDestination = navController.currentBackStackEntryAsState().value?.destination

    // Automatically navigate to permissions screen when camera permission revoked
    LaunchedEffect(cameraPermissionState.status, currentDestination) {
        if (currentDestination?.isPermissionsRoute() == false &&
            !cameraPermissionState.status.isGranted
        ) {
            navController.navigateToPermissions {
                popUpTo(navController.graph.id) {
                    inclusive = true
                }
            }
        }
    }
}

/**
 * Invokes [onStoragePermissionGranted] whenever storage permission becomes granted on API levels
 * that require it to read the MediaStore (<= P).
 *
 * Unlike [CameraPermissionGuard], this does not navigate. Storage permission is optional, but the
 * MediaStore does not send a change notification when permission is granted, so data that was
 * queried before the grant (e.g. the last captured media) must be refreshed explicitly.
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun StoragePermissionGuard(onStoragePermissionGranted: () -> Unit) {
    if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) return

    val storagePermissionState =
        rememberPermissionState(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
    val currentOnStoragePermissionGranted by rememberUpdatedState(onStoragePermissionGranted)

    LaunchedEffect(storagePermissionState.status) {
        if (storagePermissionState.status.isGranted) {
            currentOnStoragePermissionGranted()
        }
    }
}
