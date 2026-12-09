param([switch]$Development)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'android-tools.ps1')
$workspaceRoot = Split-Path $PSScriptRoot -Parent
if (Test-Path "$workspaceRoot\.tools\jdk") { $env:JAVA_HOME = "$workspaceRoot\.tools\jdk" }
if (Test-Path "$workspaceRoot\.tools\sdk") { $env:ANDROID_HOME = "$workspaceRoot\.tools\sdk" }
if ($env:ANDROID_HOME) { Write-EnergySdkLocation -SdkPath $env:ANDROID_HOME -OutputPath "$workspaceRoot\local.properties" }
# A release carries two signatures (see Android signing in the README); Gradle stops if the release
# key, the previous key or the lineage file is missing. There is no fallback to a debug-signed release.
$variant = if ($Development) { 'debug' } else { 'publish' }
$buildTask = if ($Development) { ':androidApp:assembleDebug' } else { ':androidApp:publishableApk' }
$builtName = if ($Development) { 'androidApp-debug.apk' } else { 'androidApp-release.apk' }
$apkName = if ($Development) { 'energy-tracker-development.apk' } else { 'energy-tracker.apk' }
Push-Location $workspaceRoot
try {
    .\gradlew.bat :shared:jvmTest $buildTask --no-daemon
    if ($LASTEXITCODE -ne 0) { throw 'Android build or tests failed' }
    New-Item -ItemType Directory -Force releases | Out-Null
    Copy-Item -LiteralPath "androidApp\build\outputs\apk\$variant\$builtName" -Destination "releases\$apkName"
    $hash = Get-EnergyFileSha256 -LiteralPath "releases\$apkName"
    "$hash  $apkName" | Set-Content -Encoding ascii "releases\$apkName.sha256"
    Write-Output "APK: $workspaceRoot\releases\$apkName"
} finally { Pop-Location }
