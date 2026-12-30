import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
}

android {
    namespace = "com.keyboardwander.ime"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // STRICT AIR-GAP CONSTITUTION (AGENTS.md):
    // :ime MUST NOT depend on :app-settings, :offline_ai, networking, AdMob, Billing, Analytics, or Compose.
    implementation(project(":core-ffi"))
    implementation(project(":ipc-contract"))
    implementation(project(":pixel-board"))
    implementation(project(":multilingual"))
    testImplementation("junit:junit:4.13.2")
}

// Layer B: :ime Gradle runtimeClasspath DAG guard (STRICT air-gap: 0 network / ML Kit / GMS / ads)
for (variant in listOf("debug", "release")) {
    val cap = variant.replaceFirstChar { it.uppercaseChar() }
    tasks.register("verifyImeClasspath$cap") {
        group = "verification"
        description = "Enforces Gate 4B :ime $variant runtime classpath air-gap inside :ime project lock."
        doLast {
            val imeRuntime = configurations.getByName("${variant}RuntimeClasspath")
            val bannedDeps = listOf(
                "okhttp", "retrofit", "ktor", "gms", "play-services", "mlkit", "datatransport",
                "billing", "firebase", "compose", "app-settings", "offline_ai", "sherpa-onnx"
            )
            val imeComponents = imeRuntime.incoming.resolutionResult.allComponents.map {
                it.id.displayName.lowercase()
            }
            for (comp in imeComponents) {
                for (bad in bannedDeps) {
                    require(!comp.contains(bad)) {
                        "GATE 4B ($variant) FAIL: Banned dependency '$comp' leaked into :ime classpath!"
                    }
                }
            }
            println("[Gate 4B:$variant] PASS: :ime runtime classpath clean (${imeComponents.size} components, 0 network/ad/billing/UI-bloat deps)")
        }
    }
}
