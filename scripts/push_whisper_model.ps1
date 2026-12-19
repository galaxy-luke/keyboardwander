# Pushes v13 3-tier offline voice model ONNX files into Keyboard-Wander's private internal storage on a connected Android device.
param(
    [ValidateSet("zipformer", "whisper", "firered")]
    [string]$Pack = "zipformer",
    [string]$ModelDir = ""
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

switch ($Pack) {
    "zipformer" {
        $relDir = "models/zipformer-ctc-zh-2025"
        $defaultDir = "models\zipformer-ctc-zh-2025"
        $required = @("model.int8.onnx", "tokens.txt")
        $label = "Zipformer-CTC 2025 (Apache-2.0)"
    }
    "whisper" {
        $relDir = "models/whisper-small-int8"
        $defaultDir = "models\whisper-small-int8"
        $required = @("small-encoder.int8.onnx", "small-decoder.int8.onnx", "small-tokens.txt")
        $label = "Whisper-small int8 (MIT)"
    }
    "firered" {
        $relDir = "models/firered-asr2-ctc-zh-en"
        $defaultDir = "models\firered-asr2-ctc-zh-en"
        $required = @("model.int8.onnx", "tokens.txt")
        $label = "FireRedASR2-CTC zh_en (Apache-2.0)"
    }
}

if (-not $ModelDir) {
    $ModelDir = Join-Path $root $defaultDir
}
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$pkg = "com.keyboardwander.ime"

foreach ($f in $required) {
    $p = Join-Path $ModelDir $f
    if (-not (Test-Path $p)) {
        throw "Missing required $label model file: $p"
    }
}

$tmpDir = "/data/local/tmp/fk_voice_$Pack"
try {
    & $adb shell "rm -rf $tmpDir && mkdir -p $tmpDir"
    if ($LASTEXITCODE -ne 0) { throw "Failed to prepare $tmpDir on device" }

    foreach ($f in $required) {
        $src = Join-Path $ModelDir $f
        Write-Output "Pushing $f..."
        & $adb push $src "$tmpDir/$f"
        if ($LASTEXITCODE -ne 0) { throw "adb push failed for $f" }
    }

    & $adb shell "run-as $pkg mkdir -p files/$relDir && run-as $pkg cp $tmpDir/* files/$relDir/ && run-as $pkg ls -lh files/$relDir/"
    if ($LASTEXITCODE -ne 0) { throw "Failed to copy $label model into $pkg internal storage" }
    Write-Output "PASS: $label deployed cleanly to $pkg ($relDir)."
} finally {
    & $adb shell "rm -rf $tmpDir" 2>$null | Out-Null
}
