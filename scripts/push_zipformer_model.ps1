# Pushes Apache-2.0 Zipformer-small bilingual zh-en int8 ONNX files into Keyboard-Wander's private internal storage.
param(
    [string]$ModelDir = ""
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $ModelDir) {
    $ModelDir = Join-Path $root "models\zipformer-small-zh-en"
}
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$pkg = "com.keyboardwander.ime"

if (-not (Test-Path $ModelDir)) {
    throw "Zipformer model directory missing: $ModelDir"
}
$enc = Get-ChildItem $ModelDir -Filter "*encoder*.onnx" | Select-Object -First 1
$dec = Get-ChildItem $ModelDir -Filter "*decoder*.onnx" | Select-Object -First 1
$join = Get-ChildItem $ModelDir -Filter "*joiner*.onnx" | Select-Object -First 1
$tok = Join-Path $ModelDir "tokens.txt"
if (-not $enc -or -not $dec -or -not $join -or -not (Test-Path $tok)) {
    throw "Incomplete Zipformer model files in $ModelDir (need encoder*.onnx, decoder*.onnx, joiner*.onnx, tokens.txt)"
}

$filesToPush = @($enc.FullName, $dec.FullName, $join.FullName, $tok)
$tmpDir = "/data/local/tmp/fk_zipformer"
try {
    & $adb shell "rm -rf $tmpDir && mkdir -p $tmpDir"
    if ($LASTEXITCODE -ne 0) { throw "Failed to prepare $tmpDir on device" }

    foreach ($src in $filesToPush) {
        $name = Split-Path -Leaf $src
        Write-Output "Pushing $name..."
        & $adb push $src "$tmpDir/$name"
        if ($LASTEXITCODE -ne 0) { throw "adb push failed for $name" }
    }

    & $adb shell "run-as $pkg mkdir -p files/models/zipformer-small-zh-en && run-as $pkg cp $tmpDir/* files/models/zipformer-small-zh-en/ && run-as $pkg ls -lh files/models/zipformer-small-zh-en/"
    if ($LASTEXITCODE -ne 0) { throw "Failed to copy Zipformer model into $pkg internal storage" }
    Write-Output "PASS: Apache-2.0 Zipformer-small deployed cleanly to $pkg."
} finally {
    & $adb shell "rm -rf $tmpDir" 2>$null | Out-Null
}
