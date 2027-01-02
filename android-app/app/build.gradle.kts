import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

// Optional Release signing credentials via env vars or local.properties (NEVER committed to git)
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun releaseProp(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseKeystorePath = releaseProp("KEYBOARDWANDER_KEYSTORE_PATH")
val releaseKeystorePassword = releaseProp("KEYBOARDWANDER_KEYSTORE_PASSWORD")
val releaseKeyAlias = releaseProp("KEYBOARDWANDER_KEY_ALIAS")
val releaseKeyPassword = releaseProp("KEYBOARDWANDER_KEY_PASSWORD")
val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank() &&
    File(releaseKeystorePath).isFile

android {
    namespace = "com.keyboardwander.app"
    compileSdk = 37
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.keyboardwander.ime"
        minSdk = 28
        targetSdk = 37
        versionCode = 173
        versionName = "1.5.94"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = File(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    bundle {
        abi { enableSplit = true }
        density { enableSplit = true }
        language { enableSplit = false }
    }

    // Keep dictionaries & tiny MIT Silero VAD uncompressed for zero-copy mmap / direct load
    androidResources {
        noCompress += listOf("fkdict", "txt", "ocd2", "json", "onnx")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
            // sherpa-onnx-jni.so only DT_NEEDEDs libonnxruntime.so; exclude 16.65 MB of unused C/C++ API wrappers!
            excludes += listOf(
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so",
            )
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
    // Thin packaging shell aggregating strictly isolated sibling modules
    implementation(project(":ipc-contract"))
    implementation(project(":ime"))
    implementation(project(":app-settings"))
    implementation(project(":offline_ai"))
}

// Stage compiled dictionaries from lexicon-pipeline/out into app assets before merging
val stageLexiconAssets = tasks.register<Copy>("stageLexiconAssets") {
    val pipelineOut = rootProject.file("../lexicon-pipeline/out")
    into(layout.projectDirectory.dir("src/main/assets"))
    from(pipelineOut) {
        include("data.txt", "associated-phrases-v2.txt", "fk_shorthand.fkdict", "fk_symspell_en.fkdict", "fk_stroke.txt", "fk_pinyin.fkdict")
        into("dicts")
    }
    from(File(pipelineOut, "vad")) {
        include("silero_vad.onnx")
        into("vad")
    }
    from(File(pipelineOut, "opencc")) {
        include(
            "tw2s.json", "tw2sp.json", "s2tw.json", "s2twp.json",
            "CJK_Compatibility_Ideographs.ocd2",
            "TSCharacters.ocd2", "TSCharactersExt.ocd2", "TSPhrases.ocd2",
            "TWVariantsRev.ocd2", "TWVariantsRevPhrases.ocd2", "TWPhrasesRev.ocd2",
            "STCharacters.ocd2", "STPhrases.ocd2",
            "STPhrases_GeneratedFromRegionalPhrases.ocd2",
            "TWVariants.ocd2", "TWPhrases.ocd2", "TWVariantsPhrases.ocd2"
        )
        into("opencc")
    }
}

val verifyLexiconAssets = tasks.register("verifyLexiconAssets") {
    mustRunAfter(stageLexiconAssets)
    val assets = layout.projectDirectory.dir("src/main/assets")
    doLast {
        listOf(
            "dicts/fk_pinyin.fkdict",
            "dicts/fk_stroke.txt",
            "dicts/fk_shorthand.fkdict",
            "dicts/fk_symspell_en.fkdict",
            "dicts/data.txt",
            "dicts/associated-phrases-v2.txt",
            "vad/silero_vad.onnx",
        ).forEach { rel ->
            require(assets.file(rel).asFile.let { it.isFile && it.length() > 0L }) {
                "Missing required lexicon asset $rel: run lexicon-pipeline to generate dictionaries (see docs/05 §3.1)"
            }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(stageLexiconAssets, verifyLexiconAssets)
}

// =========================================================================
// Gate 4 Automated Build-Time Air-Gap, Constitution & 16KB ELF Alignment Audit
// =========================================================================
fun runGate4Audit(variant: String) {
    val cap = variant.replaceFirstChar { it.uppercaseChar() }
    val isRelease = (variant == "release")

    // Layer A: XML DOM Manifest audit (exact component-level attribute verification!)
    val manifestFile = file("build/intermediates/merged_manifest/$variant/process${cap}MainManifest/AndroidManifest.xml")
    require(manifestFile.exists()) { "Merged manifest missing ($variant): $manifestFile" }
    val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(manifestFile)
    val androidNs = "http://schemas.android.com/apk/res/android"

    val appEl = doc.getElementsByTagName("application").item(0) as Element
    require(appEl.getAttributeNS(androidNs, "allowBackup") == "false") {
        "GATE 4A ($variant) FAIL: <application android:allowBackup> must be false!"
    }
    require(appEl.getAttributeNS(androidNs, "usesCleartextTraffic") == "false") {
        "GATE 4A ($variant) FAIL: <application android:usesCleartextTraffic> must be false!"
    }
    if (isRelease) {
        val dbgAttr = appEl.getAttributeNS(androidNs, "debuggable")
        require(dbgAttr != "true") {
            "GATE 4A (release) FAIL: Release manifest MUST NOT have android:debuggable=\"true\"!"
        }
    }

    val allComponents = listOf("activity", "service", "receiver", "provider").flatMap { tag ->
        val nodes = doc.getElementsByTagName(tag)
        (0 until nodes.length).map { nodes.item(it) as Element }
    }

    val imeService = allComponents.firstOrNull {
        it.tagName == "service" && it.getAttributeNS(androidNs, "name") == "com.keyboardwander.ime.KeyboardWanderImeService"
    }
    require(imeService != null) { "GATE 4A ($variant) FAIL: KeyboardWanderImeService missing from merged manifest!" }
    require(imeService.getAttributeNS(androidNs, "process") == ":ime") {
        "GATE 4A ($variant) FAIL: KeyboardWanderImeService must run in android:process=\":ime\"!"
    }
    require(imeService.getAttributeNS(androidNs, "directBootAware") == "true") {
        "GATE 4A ($variant) FAIL: KeyboardWanderImeService must declare android:directBootAware=\"true\"!"
    }

    for (comp in allComponents) {
        val name = comp.getAttributeNS(androidNs, "name")
        val proc = comp.getAttributeNS(androidNs, "process")
        require(!name.contains("datatransport")) {
            "GATE 4A ($variant) FAIL: Third-party Google Clearcut telemetry component '$name' must be removed!"
        }
        if (name.startsWith("androidx.work.") || name.startsWith("com.google.mlkit.") ||
            name.startsWith("com.keyboardwander.offlineai.") ||
            name.startsWith("androidx.room.") ||
            name.startsWith("androidx.startup.")
        ) {
            require(proc == ":offline_ai") {
                "GATE 4A ($variant) FAIL: Component '$name' must be pinned to android:process=\":offline_ai\" (found '$proc')!"
            }
        }
        if (name.startsWith("com.keyboardwander.offlineai.")) {
            require(comp.getAttributeNS(androidNs, "exported") == "false") {
                "GATE 4A ($variant) FAIL: :offline_ai component '$name' must declare android:exported=\"false\"!"
            }
            require(comp.getAttributeNS(androidNs, "directBootAware") != "true") {
                "GATE 4A ($variant) FAIL: :offline_ai component '$name' MUST NOT be directBootAware!"
            }
        }
    }
    println("[Gate 4A:$variant] PASS: XML DOM verified allowBackup=false, usesCleartextTraffic=false, :ime (directBootAware), 0 Clearcut telemetry, all MLKit/WorkManager/Room/Startup/offline_ai pinned & non-exported")

    // Layer C1: Bytecode scan across ALL compiled classes in air-gapped modules (per-module > 0 enforcement)
    val bannedBytecodeTokens = listOf(
        "java/net/Socket", "java/net/ServerSocket", "java/net/DatagramSocket", "java/net/URL",
        "java/net/InetAddress", "java/net/HttpURLConnection", "java/net/URLConnection",
        "java/nio/channels/SocketChannel", "java/nio/channels/ServerSocketChannel",
        "java/nio/channels/DatagramChannel", "javax/net/SocketFactory", "javax/net/ssl",
        "okhttp3/", "android/webkit/WebView", "android/net/ConnectivityManager",
        "android/app/DownloadManager", "java/lang/ProcessBuilder", "dalvik/system/DexClassLoader",
        "com/google/android/gms/ads", "com/android/billingclient/", "com/google/mlkit/",
        "com/google/android/datatransport/", "android/speech/SpeechRecognizer",
        "android/speech/RecognitionListener"
    )
    val moduleScanRoots = linkedMapOf(
        ":ime" to listOf(
            project(":ime").file("build/tmp/kotlin-classes/$variant"),
            project(":ime").file("build/intermediates/built_in_kotlinc/$variant"),
            project(":ime").file("build/intermediates/javac/$variant"),
        ),
        ":core-ffi" to listOf(
            project(":core-ffi").file("build/tmp/kotlin-classes/$variant"),
            project(":core-ffi").file("build/intermediates/built_in_kotlinc/$variant"),
            project(":core-ffi").file("build/intermediates/javac/$variant"),
        ),
        ":ipc-contract" to listOf(
            project(":ipc-contract").file("build/tmp/kotlin-classes/$variant"),
            project(":ipc-contract").file("build/intermediates/built_in_kotlinc/$variant"),
            project(":ipc-contract").file("build/intermediates/javac/$variant"),
        ),
        ":pixel-board" to listOf(
            project(":pixel-board").file("build/tmp/kotlin-classes/$variant"),
            project(":pixel-board").file("build/intermediates/built_in_kotlinc/$variant"),
            project(":pixel-board").file("build/intermediates/javac/$variant"),
        ),
        ":multilingual" to listOf(
            project(":multilingual").file("build/tmp/kotlin-classes/$variant"),
            project(":multilingual").file("build/intermediates/built_in_kotlinc/$variant"),
            project(":multilingual").file("build/intermediates/javac/$variant"),
        ),
    )
    var totalScanned = 0
    val moduleCounts = ArrayList<String>()
    for ((modName, roots) in moduleScanRoots) {
        var modCount = 0
        for (root in roots) {
            if (!root.exists()) continue
            root.walkTopDown().filter { it.extension == "class" }.forEach { cls ->
                modCount++
                val raw = cls.readBytes().toString(Charsets.ISO_8859_1)
                for (tok in bannedBytecodeTokens) {
                    require(!raw.contains(tok)) { "GATE 4C1 ($variant) FAIL: Banned token '$tok' found in ${cls.path}!" }
                }
            }
        }
        require(modCount > 0) { "GATE 4C1 ($variant) FAIL: Zero class files scanned for $modName!" }
        totalScanned += modCount
        moduleCounts.add("$modName=$modCount")
    }
    println("[Gate 4C1:$variant] PASS: Scanned $totalScanned class files (${moduleCounts.joinToString(", ")}), 0 banned network/telemetry/WebView/AdMob refs")

    // Layer C2: Dynamic ELF undefined symbol audit (llvm-nm -D -u works even on stripped release .so!)
    val sdkRootDir = System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }
        ?: System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty("sdk.dir")?.takeIf { it.isNotBlank() }
        ?: error("Android SDK path not found in ANDROID_SDK_ROOT / ANDROID_HOME / local.properties")
    val ndkDir = File(sdkRootDir, "ndk/${android.ndkVersion}")
    require(ndkDir.isDirectory) { "GATE 4C2 FAIL: NDK directory missing at $ndkDir" }
    val isWin = System.getProperty("os.name").lowercase().contains("win")
    val hostTag = if (isWin) "windows-x86_64" else if (System.getProperty("os.name").lowercase().contains("mac")) "darwin-x86_64" else "linux-x86_64"
    val llvmNm = File(ndkDir, "toolchains/llvm/prebuilt/$hostTag/bin/llvm-nm${if (isWin) ".exe" else ""}")
    val llvmReadelf = File(ndkDir, "toolchains/llvm/prebuilt/$hostTag/bin/llvm-readelf${if (isWin) ".exe" else ""}")
    require(llvmNm.exists()) { "GATE 4C2 FAIL: llvm-nm not found at $llvmNm" }
    require(llvmReadelf.exists()) { "GATE 4C3 FAIL: llvm-readelf not found at $llvmReadelf" }

    val bannedNativeRegex = Regex("""\b(socket|connect|getaddrinfo|getnameinfo|sendto|recvfrom|sendmsg|recvmsg|SSL_|curl_)\b""")
    val dynamicLoadRegex = Regex("""\b(dlopen|dlsym)\b""")
    val netCleanTargets = listOf(
        "libkeyboard_wander_jni.so",
        "libsqlcipher.so",
        "libkeyboard_wander_pcm_wipe.so",
        "libkeyboard_wander_tinyasr.so",
    )
    // Documented minimal allowlist for dlopen/dlsym (verified via arm64-v8a Release llvm-nm -D -u on d9ec7b8).
    val allowedDynamicLoad = mapOf(
        "libkeyboard_wander_jni.so" to "OpenCC PluginSegmentation / liboqs / libc++ runtime",
        "libsqlcipher.so" to "SQLite loadable-extension entrypoints",
        "libkeyboard_wander_tinyasr.so" to "Rust std panic_abort::android::android_set_abort_message (dlsym only; dlopen forbidden)",
    )
    val alignRegex = Regex("""^\s*LOAD\s+.*\s0x([0-9a-fA-F]+)\s*$""")

    for (abi in listOf("arm64-v8a", "x86_64")) {
        val abiDir = file("build/intermediates/merged_native_libs/$variant/merge${cap}NativeLibs/out/lib/$abi")
        require(abiDir.isDirectory) { "GATE 4C2/4C3 ($variant) FAIL: merged native libs dir missing: $abiDir" }

        for (targetName in netCleanTargets) {
            val targetSo = File(abiDir, targetName)
            require(targetSo.exists()) { "GATE 4C2 ($variant) FAIL: $targetName missing for $abi: $targetSo" }
            val proc = ProcessBuilder(llvmNm.absolutePath, "-D", "-u", targetSo.absolutePath).redirectErrorStream(true).start()
            val symOut = proc.inputStream.bufferedReader().readText()
            require(proc.waitFor() == 0) { "llvm-nm failed for $abi/$targetName: $symOut" }
            if (targetName != "libkeyboard_wander_pcm_wipe.so") {
                require(symOut.lines().any { it.contains(" U ") }) {
                    "GATE 4C2 ($variant) FAIL: llvm-nm -D -u returned no dynamic undefined symbols for $abi/$targetName!"
                }
            }
            val badMatch = bannedNativeRegex.find(symOut)
            require(badMatch == null) {
                "GATE 4C2 ($variant) FAIL: Banned native network symbol '${badMatch?.value}' in $abi/$targetName!"
            }
            val dlMatch = dynamicLoadRegex.find(symOut)
            if (dlMatch != null && targetName !in allowedDynamicLoad) {
                error("GATE 4C2 ($variant) FAIL: Disallowed dynamic-load symbol '${dlMatch.value}' in $abi/$targetName!")
            }
            if (targetName == "libkeyboard_wander_tinyasr.so" && Regex("""\bdlopen\b""").containsMatchIn(symOut)) {
                error("GATE 4C2 ($variant) FAIL: Disallowed dlopen symbol in $abi/$targetName!")
            }
        }
        if (isRelease) {
            val strippedJni = file("build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib/$abi/libkeyboard_wander_jni.so")
            require(strippedJni.exists()) { "GATE 4C2 (release) FAIL: stripped libkeyboard_wander_jni.so missing for $abi: $strippedJni" }
            val proc = ProcessBuilder(llvmNm.absolutePath, "-D", "-u", strippedJni.absolutePath).redirectErrorStream(true).start()
            val symOut = proc.inputStream.bufferedReader().readText()
            require(proc.waitFor() == 0) { "llvm-nm failed for stripped $abi/libkeyboard_wander_jni.so: $symOut" }
            val badMatch = bannedNativeRegex.find(symOut)
            require(badMatch == null) {
                "GATE 4C2 (release) FAIL: Banned native network symbol '${badMatch?.value}' in stripped $abi/libkeyboard_wander_jni.so!"
            }
        }
        println("[Gate 4C2:$variant] PASS: llvm-nm -D -u verified 0 POSIX network/TLS symbols across ${netCleanTargets.joinToString(", ")} ($abi) + dlopen/dlsym allowlist clean")

        // Layer C3: Android 15+ Google Play 16 KB ELF page-size alignment check across ALL merged .so files!
        val soFiles = abiDir.listFiles { f -> f.isFile && f.extension == "so" }.orEmpty().sortedBy { it.name }
        require(soFiles.isNotEmpty()) { "GATE 4C3 ($variant) FAIL: zero .so files found in $abiDir" }
        for (so in soFiles) {
            val reProc = ProcessBuilder(llvmReadelf.absolutePath, "-l", so.absolutePath).redirectErrorStream(true).start()
            val reOut = reProc.inputStream.bufferedReader().readText()
            require(reProc.waitFor() == 0) { "llvm-readelf failed for ${so.name}: $reOut" }
            val loadLines = reOut.lines().filter { it.trimStart().startsWith("LOAD") }
            require(loadLines.isNotEmpty()) { "GATE 4C3 ($variant) FAIL: no LOAD segments in ${so.name}" }
            for (line in loadLines) {
                val m = alignRegex.find(line)
                val alignVal = m?.groupValues?.get(1)?.toLongOrNull(16) ?: 0L
                require(alignVal >= 0x4000L) {
                    "GATE 4C3 ($variant) FAIL: $abi/${so.name} has LOAD alignment 0x${alignVal.toString(16)} (< 16KB 0x4000)!"
                }
            }
        }
        println("[Gate 4C3:$variant] PASS: All ${soFiles.size} ELF binaries in $abi verified >= 16 KB (0x4000) page-aligned")
    }
}

tasks.register("verifyStage0Isolation") {
    group = "verification"
    description = "Enforces AGENTS.md Gate 4 on Debug build (XML DOM, classpath, bytecode, ELF symbols, 16KB alignment)."
    dependsOn("assembleDebug", ":ime:verifyImeClasspathDebug")
    doLast { runGate4Audit("debug") }
}

val verifyReleaseArtifactsIsolation = tasks.register("verifyReleaseArtifactsIsolation") {
    group = "verification"
    description = "Enforces AGENTS.md Gate 4 + Google Play 16KB ELF alignment on shared Release artifacts (no duplicate APK build)."
    outputs.upToDateWhen { false }
    dependsOn(
        "processReleaseMainManifest",
        "mergeReleaseNativeLibs",
        "stripReleaseDebugSymbols",
        ":ime:verifyImeClasspathRelease",
        ":ime:compileReleaseKotlin",
        ":ime:compileReleaseJavaWithJavac",
        ":core-ffi:compileReleaseKotlin",
        ":core-ffi:compileReleaseJavaWithJavac",
        ":ipc-contract:compileReleaseKotlin",
        ":ipc-contract:compileReleaseJavaWithJavac",
        ":pixel-board:compileReleaseKotlin",
        ":pixel-board:compileReleaseJavaWithJavac",
        ":multilingual:compileReleaseKotlin",
        ":multilingual:compileReleaseJavaWithJavac",
    )
    doLast { runGate4Audit("release") }
}

tasks.register("verifyReleaseIsolation") {
    group = "verification"
    description = "Enforces AGENTS.md Gate 4 + Google Play 16KB ELF alignment on minified Release build."
    dependsOn("assembleRelease", verifyReleaseArtifactsIsolation)
}

tasks.matching { it.name == "bundleRelease" }.configureEach {
    finalizedBy(verifyReleaseArtifactsIsolation)
}

// =========================================================================
// Optional Google Play Console Automated Upload (Gradle Play Publisher)
// Strictly build-time on :app ONLY; never touches :ime or shipped APK/AAB.
// Configure locally in android-app/local.properties or env vars (NEVER commit JSON!):
//   KEYBOARDWANDER_PLAY_SERVICE_ACCOUNT_JSON=C:/path/to/play-service-account.json
//   KEYBOARDWANDER_PLAY_TRACK=alpha            (default: alpha = Closed Testing)
//   KEYBOARDWANDER_PLAY_RELEASE_STATUS=draft   (draft | completed | inProgress | halted)
// Usage: gradle :app:publishReleaseBundle
// =========================================================================
val playCredsPath = releaseProp("KEYBOARDWANDER_PLAY_SERVICE_ACCOUNT_JSON")
val playCredsFile = playCredsPath?.let { File(it) }?.takeIf { it.isFile }
if (playCredsFile != null) {
    apply(plugin = "com.github.triplet.play")
    val playTrack = releaseProp("KEYBOARDWANDER_PLAY_TRACK") ?: "alpha"
    val playReleaseStatus = when ((releaseProp("KEYBOARDWANDER_PLAY_RELEASE_STATUS") ?: "draft").lowercase()) {
        "completed" -> com.github.triplet.gradle.androidpublisher.ReleaseStatus.COMPLETED
        "inprogress", "in_progress" -> com.github.triplet.gradle.androidpublisher.ReleaseStatus.IN_PROGRESS
        "halted" -> com.github.triplet.gradle.androidpublisher.ReleaseStatus.HALTED
        else -> com.github.triplet.gradle.androidpublisher.ReleaseStatus.DRAFT
    }
    extensions.configure<com.github.triplet.gradle.play.PlayPublisherExtension>("play") {
        serviceAccountCredentials.set(playCredsFile)
        track.set(playTrack)
        releaseStatus.set(playReleaseStatus)
        defaultToAppBundles.set(true)
    }
    tasks.matching { it.name == "publishReleaseBundle" }.configureEach {
        dependsOn(verifyReleaseArtifactsIsolation)
    }
}
