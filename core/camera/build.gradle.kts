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

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.google.jetpackcamera.core.camera"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testOptions.targetSdk = libs.versions.targetSdk.get().toInt()
        lint.targetSdk = libs.versions.targetSdk.get().toInt()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        @Suppress("UnstableApiUsage")
        externalNativeBuild {
            val versionScript = file("src/main/cpp/jni.lds").absolutePath
            cmake {
                cppFlags += listOf(
                    "-std=c++17",
                    "-O3",
                    "-flto",
                    "-fPIC",
                    "-fno-exceptions",
                    "-fno-rtti",
                    "-fomit-frame-pointer",
                    "-fdata-sections",
                    "-ffunction-sections"
                )
                arguments += listOf(
                    "-DCMAKE_VERBOSE_MAKEFILE=ON",
                    "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,--gc-sections " +
                        "-Wl,--version-script=${versionScript}"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            version = libs.versions.cmake.get()
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    flavorDimensions += "flavor"
    productFlavors {
        create("stable") {
            dimension = "flavor"
            isDefault = true
        }
    }

    @Suppress("UnstableApiUsage")
    testOptions {
        unitTests.isIncludeAndroidResources = true
        managedDevices {
            localDevices {
                create("pixel2Api28") {
                    device = "Pixel 2"
                    apiLevel = 28
                }
                create("pixel8Api34") {
                    device = "Pixel 8"
                    apiLevel = 34
                    systemImageSource = "aosp_atd"
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        jvmToolchain(17)
    }
}

dependencies {
    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.rules)
    androidTestImplementation(libs.androidx.exifinterface)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.truth)
    androidTestImplementation(project(":core:common:testing"))
    androidTestImplementation(project(":core:camera:postprocess:postprocess-di"))
    testImplementation(project(":core:camera:testing"))

    // Futures
    implementation(libs.futures.ktx)

    // LiveData
    implementation(libs.androidx.lifecycle.livedata)

    // CameraX
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    // FilmMaster: FanCam crops the recorded video with Media3 Transformer.
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)
    // FilmMaster: Top Shot awaits ML Kit face detection.
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.camera.video)
    // FilmMaster: the capability check asks CameraX which extensions this phone offers.
    implementation(libs.camera.extensions)
    // FilmMaster: Action Pan finds its subject with ML Kit (model from Play services, free).
    implementation(libs.mlkit.subject.segmentation)
    // FilmMaster: Portrait's live people mask.
    implementation(libs.mlkit.selfie.segmentation)
    implementation(libs.mlkit.face.detection)
    // FilmMaster: AR Doodle (Google's free ARCore) and the on-device AI Zoom and Clean Up models.
    implementation(libs.arcore)
    // LiteRT comes in three parts; without litert-gpu the models quietly run on the slow CPU. They
    // are named one by one so that LiteRT doesn't also raise AndroidX Lifecycle and Guava.
    implementation(libs.litert) { isTransitive = false }
    implementation(libs.litert.api) { isTransitive = false }
    implementation(libs.litert.gpu) { isTransitive = false }
    // FilmMaster: date/time stamp on photos and HEIF photos.
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.heifwriter)

    // Tracing
    implementation(libs.androidx.tracing)
    implementation(libs.kotlinx.atomicfu)

    implementation("javax.inject:javax.inject:1")
    implementation(libs.androidx.core.ktx)
    implementation(project(":core:settings"))
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:camera:low-light"))
    implementation(project(":core:camera:postprocess"))


}

