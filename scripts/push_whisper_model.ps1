# Pushes MIT Whisper-base int8 ONNX files into Keyboard-Wander's private internal storage on connected Android device.
param(
    [string]$ModelDir = ""
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $ModelDir) {
    $ModelDir = Join-Path $root "models\whisper-base-int8"
}
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$pkg = "com.keyboardwander.ime"
$required = @("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt")

foreach ($f in $required) {
    $p = Join-Path $ModelDir $f
    if (-not (Test-Path $p)) {
        throw "Missing required Whisper model file: $p"
    }
}

$tmpDir = "/data/local/tmp/fk_whisper"
try {
    & $adb shell "rm -rf $tmpDir && mkdir -p $tmpDir"
    if ($LASTEXITCODE -ne 0) { throw "Failed to prepare $tmpDir on device" }

    foreach ($f in $required) {
        $src = Join-Path $ModelDir $f
        Write-Output "Pushing $f..."
        & $adb push $src "$tmpDir/$f"
        if ($LASTEXITCODE -ne 0) { throw "adb push failed for $f" }
    }

    & $adb shell "run-as $pkg mkdir -p files/models/whisper-base-int8 && run-as $pkg cp $tmpDir/* files/models/whisper-base-int8/ && run-as $pkg ls -lh files/models/whisper-base-int8/"
    if ($LASTEXITCODE -ne 0) { throw "Failed to copy Whisper model into $pkg internal storage" }
    Write-Output "PASS: MIT Whisper-base int8 deployed cleanly to $pkg."
} finally {
    & $adb shell "rm -rf $tmpDir" 2>$null | Out-Null
}
