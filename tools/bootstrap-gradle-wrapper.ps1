param(
    [string]$GradleVersion = "9.5.0"
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$studioJava = "C:\Program Files\Android\Android Studio\jbr"
if (-not (Test-Path -LiteralPath "$studioJava\bin\java.exe")) {
    throw "Android Studio bundled JDK was not found at $studioJava."
}

$setupRoot = Join-Path $env:TEMP "markdown-editor-gradle-$GradleVersion"
$archive = Join-Path $setupRoot "gradle.zip"
$distributionUrl = "https://services.gradle.org/distributions/gradle-$GradleVersion-bin.zip"
$checksumUrl = "$distributionUrl.sha256"
$expanded = Join-Path $setupRoot "expanded"

New-Item -ItemType Directory -Force -Path $setupRoot | Out-Null
Invoke-WebRequest -Uri $checksumUrl -OutFile "$archive.sha256"
$expectedHash = (Get-Content -LiteralPath "$archive.sha256" -Raw).Trim().ToLowerInvariant()

if (-not (Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -Uri $distributionUrl -OutFile $archive
}
$actualHash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actualHash -ne $expectedHash) {
    throw "Gradle distribution checksum mismatch: $actualHash"
}

if (-not (Test-Path -LiteralPath "$expanded\gradle-$GradleVersion\bin\gradle.bat")) {
    if (Test-Path -LiteralPath $expanded) {
        Remove-Item -LiteralPath $expanded -Recurse -Force
    }
    Expand-Archive -LiteralPath $archive -DestinationPath $expanded
}

$env:JAVA_HOME = $studioJava
$gradle = "$expanded\gradle-$GradleVersion\bin\gradle.bat"
& $gradle wrapper "--gradle-version=$GradleVersion" --distribution-type=bin
if ($LASTEXITCODE -ne 0) {
    throw "Gradle wrapper generation failed with code $LASTEXITCODE."
}

Write-Output "Gradle wrapper $GradleVersion generated."
