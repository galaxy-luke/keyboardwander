import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.fongkey.app"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.fongkey.ime"
        minSdk = 28
        targetSdk = 35
        versionCode = 40
        versionName = "1.0.5-stage1a-vaultfix"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Thin packaging shell aggregating strictly isolated sibling modules
    implementation(project(":ime"))
    implementation(project(":app-settings"))
    implementation(project(":offline_ai"))
}

// Stage compiled dictionaries from lexicon-pipeline/out into app assets before merging
val stageLexiconAssets by tasks.registering(Copy::class) {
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

tasks.named("preBuild") {
    dependsOn(stageLexiconAssets)
}

// =========================================================================
// Gate 4 Automated Build-Time Air-Gap & Constitution Audit (verifyStage0Isolation)
// =========================================================================
tasks.register("verifyStage0Isolation") {
    group = "verification"
    description = "Enforces AGENTS.md Gate 4 via XML DOM manifest audit, full :ime classpath/bytecode scan, and dynamic ELF symbol audit."
    dependsOn("assembleDebug")

    doLast {
        // Layer A: XML DOM Manifest audit (exact component-level attribute verification!)
        val manifestFile = file("build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml")
        require(manifestFile.exists()) { "Merged manifest missing: $manifestFile" }
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifestFile)
        val androidNs = "http://schemas.android.com/apk/res/android"

        val appEl = doc.getElementsByTagName("application").item(0) as Element
        require(appEl.getAttributeNS(androidNs, "allowBackup") == "false") {
            "GATE 4A FAIL: <application android:allowBackup> must be false!"
        }

        val allComponents = listOf("service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { nodes.item(it) as Element }
        }

        val imeService = allComponents.firstOrNull {
            it.tagName == "service" && it.getAttributeNS(androidNs, "name") == "com.fongkey.ime.FongKeyImeService"
        }
        require(imeService != null) { "GATE 4A FAIL: FongKeyImeService missing from merged manifest!" }
        require(imeService.getAttributeNS(androidNs, "process") == ":ime") {
            "GATE 4A FAIL: FongKeyImeService must run in android:process=\":ime\"!"
        }
        require(imeService.getAttributeNS(androidNs, "directBootAware") == "true") {
            "GATE 4A FAIL: FongKeyImeService must declare android:directBootAware=\"true\"!"
        }

        for (comp in allComponents) {
            val name = comp.getAttributeNS(androidNs, "name")
            val proc = comp.getAttributeNS(androidNs, "process")
            require(!name.contains("datatransport")) {
                "GATE 4A FAIL: Third-party Google Clearcut telemetry component '$name' must be removed!"
            }
            if (name.startsWith("androidx.work.") || name.startsWith("com.google.mlkit.") ||
                name.startsWith("com.fongkey.offlineai.")
            ) {
                require(proc == ":offline_ai") {
                    "GATE 4A FAIL: Component '$name' must be pinned to android:process=\":offline_ai\" (found '$proc')!"
                }
            }
        }
        println("[Gate 4A] PASS: XML DOM verified allowBackup=false, :ime (directBootAware), 0 Clearcut telemetry, all MLKit/WorkManager pinned to :offline_ai")

        // Layer B: :ime Gradle runtimeClasspath DAG guard (STRICT air-gap: 0 network / ML Kit / GMS / ads)
        val imeProj = project(":ime")
        val imeRuntime = imeProj.configurations.getByName("debugRuntimeClasspath")
        val bannedDeps = listOf(
            "okhttp", "retrofit", "ktor", "gms", "play-services", "mlkit", "datatransport",
            "billing", "firebase", "compose", "app-settings", "offline_ai", "sherpa-onnx"
        )
        val imeComponents = imeRuntime.incoming.resolutionResult.allComponents.map {
            it.id.displayName.lowercase()
        }
        for (comp in imeComponents) {
            for (bad in bannedDeps) {
                require(!comp.contains(bad)) { "GATE 4B FAIL: Banned dependency '$comp' leaked into :ime classpath!" }
            }
        }
        println("[Gate 4B] PASS: :ime runtime classpath clean (${imeComponents.size} components, 0 network/ad/billing/UI-bloat deps)")

        // Layer C1: Bytecode scan across ALL compiled classes in :ime, :core-ffi, and :ipc-contract (Kotlin + Java)
        val bannedBytecodeTokens = listOf(
            "java/net/Socket", "java/net/ServerSocket", "java/net/DatagramSocket", "java/net/URL",
            "java/net/InetAddress", "java/net/HttpURLConnection", "java/net/URLConnection",
            "javax/net/ssl", "okhttp3/", "android/webkit/WebView", "com/google/android/gms/ads",
            "com/google/mlkit/", "com/google/android/datatransport/"
        )
        val scanRoots = listOf(
            project(":ime").file("build/tmp/kotlin-classes/debug"),
            project(":ime").file("build/intermediates/javac/debug"),
            project(":core-ffi").file("build/tmp/kotlin-classes/debug"),
            project(":ipc-contract").file("build/tmp/kotlin-classes/debug"),
        )
        var scannedCount = 0
        for (root in scanRoots) {
            if (!root.exists()) continue
            root.walkTopDown().filter { it.extension == "class" }.forEach { cls ->
                scannedCount++
                val raw = cls.readBytes().toString(Charsets.ISO_8859_1)
                for (tok in bannedBytecodeTokens) {
                    require(!raw.contains(tok)) { "GATE 4C1 FAIL: Banned token '$tok' found in ${cls.path}!" }
                }
            }
        }
        require(scannedCount > 0) { "GATE 4C1 FAIL: Zero class files scanned!" }
        println("[Gate 4C1] PASS: Scanned $scannedCount :ime/:core-ffi/:ipc-contract class files, 0 banned network/telemetry/WebView/AdMob refs")

        // Layer C2: Dynamic ELF undefined symbol audit (llvm-nm -D -u works even on stripped release .so!)
        val ndkDir = android.ndkDirectory
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val hostTag = if (isWin) "windows-x86_64" else if (System.getProperty("os.name").lowercase().contains("mac")) "darwin-x86_64" else "linux-x86_64"
        val llvmNm = File(ndkDir, "toolchains/llvm/prebuilt/$hostTag/bin/llvm-nm${if (isWin) ".exe" else ""}")
        require(llvmNm.exists()) { "GATE 4C2 FAIL: llvm-nm not found at $llvmNm" }
        val bannedNativeRegex = Regex("""\b(socket|connect|getaddrinfo|sendto|recvfrom|SSL_|curl_)\b""")
        for (abi in listOf("arm64-v8a", "x86_64")) {
            val jniSo = rootProject.file("core-ffi/build/intermediates/merged_native_libs/debug/mergeDebugNativeLibs/out/lib/$abi/libfongkey_jni.so")
            require(jniSo.exists()) { "GATE 4C2 FAIL: libfongkey_jni.so missing for $abi: $jniSo" }
            val proc = ProcessBuilder(llvmNm.absolutePath, "-D", "-u", jniSo.absolutePath).redirectErrorStream(true).start()
            val symOut = proc.inputStream.bufferedReader().readText()
            require(proc.waitFor() == 0) { "llvm-nm failed for $abi: $symOut" }
            require(symOut.lines().any { it.contains(" U ") }) {
                "GATE 4C2 FAIL: llvm-nm -D -u returned no dynamic undefined symbols for $abi (cannot verify)!"
            }
            val badMatch = bannedNativeRegex.find(symOut)
            require(badMatch == null) { "GATE 4C2 FAIL: Banned native network symbol '${badMatch?.value}' in $abi/libfongkey_jni.so!" }
            println("[Gate 4C2] PASS: llvm-nm -D -u verified 0 POSIX network/TLS dynamic symbols in $abi/libfongkey_jni.so")
        }
    }
}
