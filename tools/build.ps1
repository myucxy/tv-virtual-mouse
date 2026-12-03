param([switch]$Online,[switch]$Instrumented,[switch]$CoreOnly)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$inventoryPath = 'D:\Dev\DEV_ENV_MANIFEST.json'
$gradle = Join-Path $projectRoot 'gradlew.bat'
$options = @('--project-dir',$projectRoot,'--console=plain','--no-daemon')
if (Test-Path -LiteralPath $inventoryPath) {
    $inventory = (Get-Content -Raw -LiteralPath $inventoryPath | ConvertFrom-Json).tools
    $required = @('gradle-8.14.3','android-platform-36','android-build-tools-35.0.0','android-sdk-platform-tools-37.0.3')
    $check = 'D:\Dev\Scripts\Ensure-DevEnv.ps1'
    if (Test-Path -LiteralPath $check) { & $check -ToolIds $required }
    foreach ($id in $required) {
        $entry = $inventory | Where-Object id -eq $id | Select-Object -First 1
        if (!$entry -or !(Test-Path -LiteralPath $entry.selectedPath)) { throw "Missing tool: $id" }
    }
    $gradle = Join-Path (($inventory | Where-Object id -eq 'gradle-8.14.3').selectedPath) 'bin\gradle.bat'
    $env:JAVA_HOME = 'D:\Dev\Env\jdk-17.0.17'
    $env:ANDROID_HOME = 'D:\Dev\Env\android-sdk'
    $env:GRADLE_USER_HOME = 'D:\Dev\Env\gradle-user-home'
    if (!(Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { throw 'Missing JDK 17' }
    if (!$Online) { $options += '--offline' }
    foreach ($cache in @{verifiedMavenDir='D:\Dev\Env\maven-verified'; robolectricSdkDir='D:\Dev\Env\robolectric-sdks'}.GetEnumerator()) {
        if (Test-Path -LiteralPath $cache.Value) { $options += "-P$($cache.Key)=$($cache.Value)" }
    }
}
$tasks = @('assembleDebug','lintDebug','testDebugUnitTest')
if ($CoreOnly) { $options += '-PcoreOnly' }
if ($Instrumented) { $tasks += 'assembleDebugAndroidTest' }
& $gradle @options @tasks
exit $LASTEXITCODE

