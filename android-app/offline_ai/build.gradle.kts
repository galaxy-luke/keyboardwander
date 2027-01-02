import java.io.File
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
}

val localProps = Properties().apply {
    val lp = rootProject.file("local.properties")
    if (lp.isFile) lp.inputStream().use { load(it) }
}
val isWinHost = System.getProperty("os.name").lowercase().contains("win")
val ndkHostTag = when {
    isWinHost -> "windows-x86_64"
    System.getProperty("os.name").lowercase().contains("mac") -> "darwin-x86_64"
    else -> "linux-x86_64"
}
val sdkRootPath: String? = System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }
    ?: localProps.getProperty("sdk.dir")?.takeIf { it.isNotBlank() }
val ndkBinDir: File? = sdkRootPath?.let {
    File(it, "ndk/30.0.16248370/toolchains/llvm/prebuilt/$ndkHostTag/bin")
}
val tinyAsrRepoDir: File = rootProject.projectDir.parentFile.resolve("third_party/tinyasr")
val tinyAsrBuildDir = layout.buildDirectory.dir("tinyasr-rust")
val tinyAsrTargetDir = tinyAsrBuildDir.map { it.dir("target") }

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
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DTINYASR_RUST_LIB_DIR=${tinyAsrBuildDir.get().asFile.absolutePath.replace('\\', '/')}",
                    "-DTINYASR_INCLUDE_DIR=${tinyAsrRepoDir.resolve("include").absolutePath.replace('\\', '/')}",
                )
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

fun registerTinyAsrRustTask(taskName: String, abi: String, triple: String, envPrefix: String) =
    tasks.register<Exec>(taskName) {
        group = "build"
        description = "Builds pure-Rust libtinyasr.a for $abi ($triple)"
        val manifestFile = tinyAsrRepoDir.resolve("Cargo.toml")
        val srcDir = tinyAsrRepoDir.resolve("src")
        val headerFile = tinyAsrRepoDir.resolve("include/tinyasr.h")
        val outLib = tinyAsrBuildDir.map { it.file("$abi/libtinyasr.a") }
        inputs.file(manifestFile)
        inputs.dir(srcDir)
        inputs.file(headerFile)
        outputs.file(outLib)

        doFirst {
            val bin = ndkBinDir ?: error("Android SDK / NDK 30.0.16248370 bin directory not found")
            val clangExt = if (isWinHost) ".cmd" else ""
            val exeExt = if (isWinHost) ".exe" else ""
            val linker = File(bin, "${triple}28-clang$clangExt")
            val ar = File(bin, "llvm-ar$exeExt")
            require(linker.exists()) { "NDK linker missing: $linker" }
            require(ar.exists()) { "NDK llvm-ar missing: $ar" }
            environment("CARGO_TARGET_${envPrefix}_LINKER", linker.absolutePath)
            environment("CARGO_TARGET_${envPrefix}_AR", ar.absolutePath)
            environment("PATH", "${bin.absolutePath}${File.pathSeparator}${System.getenv("PATH") ?: ""}")
            outLib.get().asFile.parentFile.mkdirs()
            commandLine(
                if (isWinHost) "cargo.exe" else "cargo",
                "build",
                "--release",
                "--features", "c-api",
                "--manifest-path", manifestFile.absolutePath,
                "--target", triple,
                "--target-dir", tinyAsrTargetDir.get().asFile.absolutePath,
            )
        }
        doLast {
            val built = tinyAsrTargetDir.get().file("$triple/release/libtinyasr.a").asFile
            require(built.isFile) { "Expected Rust staticlib missing: $built" }
            val dest = outLib.get().asFile
            dest.parentFile.mkdirs()
            built.copyTo(dest, overwrite = true)
        }
    }

val buildTinyAsrRustArm64 = registerTinyAsrRustTask(
    taskName = "buildTinyAsrRustArm64",
    abi = "arm64-v8a",
    triple = "aarch64-linux-android",
    envPrefix = "AARCH64_LINUX_ANDROID",
)
val buildTinyAsrRustX86_64 = registerTinyAsrRustTask(
    taskName = "buildTinyAsrRustX86_64",
    abi = "x86_64",
    triple = "x86_64-linux-android",
    envPrefix = "X86_64_LINUX_ANDROID",
)
val buildTinyAsrRust = tasks.register("buildTinyAsrRust") {
    group = "build"
    description = "Builds pure-Rust libtinyasr.a for all Android ABIs"
    dependsOn(buildTinyAsrRustArm64, buildTinyAsrRustX86_64)
}

tasks.matching {
    it.name.startsWith("configureCMake") ||
        it.name.startsWith("buildCMake") ||
        it.name.startsWith("externalNativeBuild")
}.configureEach {
    dependsOn(buildTinyAsrRust)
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
