import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
}

android {
    namespace = "com.keyboardwander.ipc"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        val multilingualEnabled = (providers.gradleProperty("kw.multilingual").orNull ?: "false")
            .toBooleanStrictOrNull() ?: false
        buildConfigField("boolean", "MULTILINGUAL_ENABLED", multilingualEnabled.toString())
    }

    buildFeatures {
        aidl = true
        buildConfig = true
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
    implementation("net.zetetic:sqlcipher-android:4.22.0")
    implementation("androidx.sqlite:sqlite:2.7.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}
