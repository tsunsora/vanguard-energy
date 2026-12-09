param([switch]$Development)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'android-tools.ps1')
$workspaceRoot = Split-Path $PSScriptRoot -Parent
if (Test-Path "$workspaceRoot\.tools\jdk") { $env:JAVA_HOME = "$workspaceRoot\.tools\jdk" }
if (Test-Path "$workspaceRoot\.tools\sdk") { $env:ANDROID_HOME = "$workspaceRoot\.tools\sdk" }
if ($env:ANDROID_HOME) { Write-EnergySdkLocation -SdkPath $env:ANDROID_HOME -OutputPath "$workspaceRoot\local.properties" }
if (-not $Development) {
    # A release is signed only with the private release key; there is no fallback to the Android debug key.
    $missing = 'ENERGY_KEYSTORE_PATH', 'ENERGY_KEYSTORE_PASSWORD', 'ENERGY_KEY_ALIAS', 'ENERGY_KEY_PASSWORD' |
        Where-Object { -not [Environment]::GetEnvironmentVariable($_) }
    if ($missing) { throw "Set the release signing variables before building a release: $($missing -join ', '). See README, Build on Windows." }
    if (-not (Test-Path -LiteralPath $env:ENERGY_KEYSTORE_PATH)) { throw "Release keystore not found: $env:ENERGY_KEYSTORE_PATH" }
}
$variant = if ($Development) { 'debug' } else { 'release' }
$buildTask = if ($Development) { ':androidApp:assembleDebug' } else { ':androidApp:assembleRelease' }
$apkName = if ($Development) { 'energy-tracker-development.apk' } else { 'energy-tracker.apk' }
Push-Location $workspaceRoot
try {
    .\gradlew.bat :shared:jvmTest $buildTask --no-daemon
    if ($LASTEXITCODE -ne 0) { throw 'Android build or tests failed' }
    New-Item -ItemType Directory -Force releases | Out-Null
    Copy-Item -LiteralPath "androidApp\build\outputs\apk\$variant\androidApp-$variant.apk" -Destination "releases\$apkName"
    $hash = Get-EnergyFileSha256 -LiteralPath "releases\$apkName"
    "$hash  $apkName" | Set-Content -Encoding ascii "releases\$apkName.sha256"
    Write-Output "APK: $workspaceRoot\releases\$apkName"
} finally { Pop-Location }
