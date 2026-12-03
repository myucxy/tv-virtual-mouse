param([Parameter(Mandatory)][ValidatePattern('^emulator-\d+$')][string]$Serial, [string]$AdbPath)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (!$AdbPath) {
    $command = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command) { $AdbPath = $command.Source }
    else {
        foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, 'D:\Dev\Env\android-sdk')) {
            if (!$sdk) { continue }
            $candidate = Join-Path $sdk 'platform-tools\adb.exe'
            if (Test-Path -LiteralPath $candidate) { $AdbPath = $candidate; break }
        }
    }
}
if (!$AdbPath) { throw 'ADB not found. Add Android SDK Platform-Tools to PATH or pass -AdbPath.' }
if ((& $AdbPath -s $Serial get-state) -ne 'device') { throw "Emulator $Serial is unavailable" }
& $AdbPath -s $Serial emu avd name
if ($LASTEXITCODE -ne 0) { throw 'ADB target did not respond to the emulator console' }
foreach ($apk in @('app\build\outputs\apk\debug\app-debug.apk','app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk')) {
    & $AdbPath -s $Serial install -r (Join-Path $root $apk)
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
$result = & $AdbPath -s $Serial shell am instrument -w -r io.github.livingroomcontrols.test/io.github.livingroomcontrols.AndroidSmokeTest
$result
if ($LASTEXITCODE -ne 0 -or -not ($result -match '^INSTRUMENTATION_CODE: -1\s*$')) { exit 1 }



