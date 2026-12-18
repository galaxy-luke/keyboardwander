import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
}

android {
    namespace = "com.keyboardwander.offlineai"
    compileSdk = 37
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1+"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":ipc-contract"))
    // Official prebuilt Apache-2.0 sherpa-onnx Android AAR (wrapped for AGP 8+ Release AAR compliance, isolated strictly in :offline_ai)
    implementation(project(":sherpa-onnx-prebuilt"))
    // Google ML Kit Digital Ink Recognition 19.0.0 (16 KB ELF page-size aligned!) & On-Device Translation (isolated strictly in :offline_ai, Clearcut stripped)
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:common:18.11.1")
    // Latest 2026/12 stable WorkManager (Android 14-17 / targetSdk 37 compliant, Apache-2.0)
    // Exposed via `api` strictly to `:app` so KeyboardWanderApplication can implement Configuration.Provider (:ime NEVER depends on :offline_ai)
    api("androidx.work:work-runtime:2.12.0")
}
