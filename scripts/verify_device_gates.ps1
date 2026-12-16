# Verifies Device Gates on connected POCO F7 Pro (Gate 3 RAM + Gate 4 zero-telemetry / offline netstats).
param(
    [switch]$AllowInitialDownloadTraffic
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$apk = Join-Path $root "android-app\app\build\outputs\apk\debug\app-debug.apk"
$pkg = "com.keyboardwander.ime"

Write-Output "=== Gate 4A: Verify Merged Manifest Zero-Telemetry & Process Isolation ==="
$manifestPath = Join-Path $root "android-app\app\build\intermediates\merged_manifest\debug\processDebugMainManifest\AndroidManifest.xml"
if (-not (Test-Path $manifestPath)) {
    throw "Merged manifest missing; run :app:verifyStage0Isolation first."
}
$manifest = Get-Content $manifestPath -Raw
if ($manifest -match "datatransport") {
    throw "GATE 4A FAIL: Google Clearcut datatransport telemetry detected in merged manifest!"
}
Write-Output "PASS: 0 Google Clearcut datatransport telemetry components in merged manifest."

Write-Output "`n=== Device Info ==="
& $adb shell "getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.fingerprint"
if ($LASTEXITCODE -ne 0) { throw "ADB device query failed!" }

Write-Output "`n=== Gate 3: Process Memory Snapshot (:ime & :offline_ai) ==="
Write-Output "--- com.keyboardwander.ime:ime ---"
& $adb shell "dumpsys meminfo ${pkg}:ime" | Select-String -Pattern "Native Heap|Dalvik Heap|Graphics|TOTAL|SwapPss|Private Dirty"
Write-Output "--- com.keyboardwander.ime:offline_ai ---"
& $adb shell "dumpsys meminfo ${pkg}:offline_ai" | Select-String -Pattern "No process|Native Heap|TOTAL|Private Dirty"

Write-Output "`n=== Gate 4D: UID Network Traffic Audit (dumpsys netstats) ==="
$uidLine = (& $adb shell "dumpsys package $pkg" | Select-String -Pattern "(?:appId|userId)=\d+" | Select-Object -First 1).Line
if (-not $uidLine -or $uidLine -notmatch "(?:appId|userId)=(\d+)") {
    throw "GATE 4D FAIL: Could not resolve package UID for $pkg!"
}
$uid = $Matches[1]
Write-Output "Resolved UID: $uid"
$net = & $adb shell "dumpsys netstats detail uid=$uid"
$rxTx = $net | Select-String -Pattern "rb=|tb="
if (-not $rxTx) {
    Write-Output "PASS: 0 bytes TX / 0 bytes RX recorded for UID $uid."
} else {
    Write-Output $rxTx
    if (-not $AllowInitialDownloadTraffic) {
        throw "GATE 4D FAIL: Non-zero network traffic recorded for UID $uid! (Pass -AllowInitialDownloadTraffic only if user explicitly downloaded the ~18MB handwriting model.)"
    }
}
