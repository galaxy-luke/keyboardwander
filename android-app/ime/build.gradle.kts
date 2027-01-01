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

// Layer B: :ime Gradle runtimeClasspath DAG guard (STRICT air-gap allowlist: 0 network / ML Kit / GMS / ads)
for (variant in listOf("debug", "release")) {
    val cap = variant.replaceFirstChar { it.uppercaseChar() }
    tasks.register("verifyImeClasspath$cap") {
        group = "verification"
        description = "Enforces Gate 4B :ime $variant runtime classpath air-gap allowlist inside :ime project lock."
        doLast {
            val imeRuntime = configurations.getByName("${variant}RuntimeClasspath")
            val allowedImeCoords = listOf(
                Regex("""^project '?:(ime|core-ffi|ipc-contract|pixel-board|multilingual)'?$"""),
                Regex("""^net\.zetetic:sqlcipher-android:"""),
                Regex("""^androidx\.sqlite:sqlite(-android)?:"""),
                Regex("""^androidx\.annotation:annotation(-jvm)?:"""),
                Regex("""^org\.jetbrains\.kotlin:kotlin-stdlib"""),
                Regex("""^org\.jetbrains:annotations:"""),
            )
            val imeComponents = imeRuntime.incoming.resolutionResult.allComponents.map {
                it.id.displayName.lowercase()
            }
            for (comp in imeComponents) {
                require(allowedImeCoords.any { it.containsMatchIn(comp) }) {
                    "GATE 4B ($variant) FAIL: Unexpected dependency '$comp' in :ime runtime classpath!"
                }
            }
            println("[Gate 4B:$variant] PASS: :ime runtime classpath allowlist clean (${imeComponents.size} components, 0 unexpected deps)")
        }
    }
}
