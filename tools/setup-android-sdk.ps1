param(
    [string]$SdkRoot = "$env:LOCALAPPDATA\Android\Sdk",
    [switch]$InstallEmulators
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$studioJava = "C:\Program Files\Android\Android Studio\jbr"
if (-not (Test-Path -LiteralPath "$studioJava\bin\java.exe")) {
    throw "Android Studio bundled JDK was not found at $studioJava."
}

$commandLineToolsUrl = "https://dl.google.com/android/repository/commandlinetools-win-15859902_latest.zip"
$commandLineToolsSha256 = "90ae805d20434428bffcb699c290860f19bb5f66a67e6b330067e3de801fb04a"
$setupRoot = Join-Path $env:TEMP "markdown-editor-android-sdk"
$archive = Join-Path $setupRoot "commandlinetools.zip"
$expanded = Join-Path $setupRoot "expanded"
$latest = Join-Path $SdkRoot "cmdline-tools\latest"

New-Item -ItemType Directory -Force -Path $setupRoot | Out-Null

if (-not (Test-Path -LiteralPath "$latest\bin\sdkmanager.bat")) {
    Invoke-WebRequest -Uri $commandLineToolsUrl -OutFile $archive
    $actualHash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -ne $commandLineToolsSha256) {
        throw "Android command-line tools checksum mismatch: $actualHash"
    }

    if (Test-Path -LiteralPath $expanded) {
        Remove-Item -LiteralPath $expanded -Recurse -Force
    }
    Expand-Archive -LiteralPath $archive -DestinationPath $expanded
    New-Item -ItemType Directory -Force -Path $latest | Out-Null
    Copy-Item -Path "$expanded\cmdline-tools\*" -Destination $latest -Recurse -Force
}

$env:JAVA_HOME = $studioJava
$env:ANDROID_HOME = $SdkRoot
$sdkManager = "$latest\bin\sdkmanager.bat"

$licenseInput = (1..32 | ForEach-Object { "y" }) -join "`r`n"
$licenseInput | & $sdkManager "--sdk_root=$SdkRoot" --licenses | Out-Host

$packages = @(
    "platform-tools",
    "platforms;android-31",
    "platforms;android-36",
    "build-tools;36.0.0"
)

if ($InstallEmulators) {
    $packages += @(
        "emulator",
        "system-images;android-31;google_apis;x86_64",
        "system-images;android-36;google_apis;x86_64"
    )
}

& $sdkManager "--sdk_root=$SdkRoot" $packages
if ($LASTEXITCODE -ne 0) {
    throw "sdkmanager exited with code $LASTEXITCODE."
}

$escapedSdkRoot = $SdkRoot.Replace('\', '\\').Replace(':', '\:')
$localProperties = "sdk.dir=$escapedSdkRoot`r`n"
Set-Content -LiteralPath (Join-Path $PSScriptRoot "..\local.properties") -Value $localProperties -Encoding ASCII

Write-Output "Android SDK configured at $SdkRoot"
