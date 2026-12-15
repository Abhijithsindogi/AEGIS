# Build, install and launch AEGIS on the USB-connected phone.
# Usage:
#   .\scripts\run-device.ps1                 # build + install + launch
#   .\scripts\run-device.ps1 -SkipBuild      # install the existing debug APK
#   .\scripts\run-device.ps1 -Screenshot     # also save a screenshot next to the APK
param(
    [switch]$SkipBuild,
    [switch]$Screenshot
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Find-Adb {
    if ($env:ANDROID_HOME) {
        $candidate = Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"
        if (Test-Path $candidate) { return $candidate }
    }
    $local = Join-Path $root "local.properties"
    if (Test-Path $local) {
        $line = Select-String -Path $local -Pattern '^sdk\.dir=(.+)$' | Select-Object -First 1
        if ($line) {
            $sdk = $line.Matches[0].Groups[1].Value -replace '\\\\', '\' -replace '\\:', ':'
            $candidate = Join-Path $sdk "platform-tools\adb.exe"
            if (Test-Path $candidate) { return $candidate }
        }
    }
    $candidate = "D:\Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $candidate) { return $candidate }
    throw "adb.exe not found. Set ANDROID_HOME or install Android platform-tools."
}

function Find-Jdk([string]$major) {
    $roots = @("C:\Program Files\Microsoft", "C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium")
    foreach ($r in $roots) {
        if (-not (Test-Path $r)) { continue }
        $hit = Get-ChildItem $r -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match "^jdk-$major" -or $_.Name -match "^jdk$major" } |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($hit) { return $hit.FullName }
    }
    if ($env:JAVA_HOME -and ((& (Join-Path $env:JAVA_HOME "bin\java.exe") -version 2>&1 | Out-String) -match "version `"$major")) {
        return $env:JAVA_HOME
    }
    throw "JDK $major not found. Install it or set JAVA_HOME."
}

$adb = Find-Adb
$devices = & $adb devices | Select-Object -Skip 1 | Where-Object { $_ -match "\s+device$" }
if (-not $devices) { throw "No authorised device found. Connect the phone, enable USB debugging and approve the prompt." }
Write-Host "Device:" (& $adb shell getprop ro.product.model).Trim()

$apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"
if (-not $SkipBuild) {
    $env:JAVA_HOME = Find-Jdk 17
    & (Join-Path $root "gradlew.bat") --no-daemon :app:assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed." }
}
if (-not (Test-Path $apk)) { throw "APK missing: $apk. Run without -SkipBuild first." }

Write-Host "Installing $apk"
& $adb install -r $apk
if ($LASTEXITCODE -ne 0) { throw "Install failed." }

& $adb shell am force-stop in.aegis.mobile
& $adb shell am start -W -n in.aegis.mobile/org.aegis.mobile.MainActivity
Write-Host "AEGIS is running on the phone."
Write-Host "Useful while it is open:"
Write-Host "  & '$adb' shell uiautomator dump /sdcard/window.xml"
Write-Host "  & '$adb' shell cat /sdcard/window.xml"
Write-Host "  & '$adb' logcat -d -v brief | Select-String 'AndroidRuntime|FATAL|aegis'"

if ($Screenshot) {
    $out = Join-Path $root "app\build\outputs\apk\debug\aegis-screen.png"
    # cmd.exe redirection keeps PNG bytes intact; PowerShell redirection corrupts them.
    cmd /c "`"$adb`" exec-out screencap -p > `"$out`""
    Write-Host "Screenshot: $out"
}
