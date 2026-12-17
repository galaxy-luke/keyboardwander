plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.keyboardwander.ime"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // STRICT AIR-GAP CONSTITUTION (AGENTS.md):
    // :ime MUST NOT depend on :app-settings, :offline_ai, networking, AdMob, Billing, Analytics, or Compose.
    implementation(project(":core-ffi"))
    implementation(project(":ipc-contract"))
}
