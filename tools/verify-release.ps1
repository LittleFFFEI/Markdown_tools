<#
Read-only checks for the APK corresponding to this checkout. Use the public signing
certificate fingerprint and the existing checksum. No keystore access is required.
#>
param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$BuildTools = '36.0.0',
    [string]$CertificateSha256 = '60C648383FB14C5DE57E8D64091AF1E44C4E99852AF9661C7B3582E99B6520F0'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (!$Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$tools = Join-Path $Sdk "build-tools\$BuildTools"
$gradle = Get-Content -LiteralPath "$root\app\build.gradle.kts" -Raw -Encoding utf8
$version = [regex]::Match($gradle, 'versionName\s*=\s*"([\d.]+)"').Groups[1].Value
$code = [regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value
$webVersion = (Get-Content "$root\preview-web\package.json" -Raw -Encoding utf8 | ConvertFrom-Json).version
if (!$version -or !$code -or $webVersion -ne $version) { throw 'Missing or inconsistent versions' }

$file = "MarkdownEditor-v$version.apk"
$apk = Join-Path $root "releases\$file"
$checksum = [IO.Path]::ChangeExtension($apk, '.sha256')
$sha = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
$line = ((Get-Content -LiteralPath $checksum -Raw).Trim() -split '\s+')
if ($line.Count -ne 2 -or $line[0] -ne $sha -or $line[1] -cne $file) { throw 'APK checksum mismatch' }

$signature = & "$tools\apksigner.bat" verify --verbose --print-certs $apk
if ($LASTEXITCODE) { throw 'APK verification failed' }
$signers = @($signature | Select-String '^Signer #\d+ certificate SHA-256 digest: (\w+)$')
if ($signers.Count -ne 1 -or $signers[0].Matches[0].Groups[1].Value -ne $CertificateSha256) {
    throw 'Unexpected signer'
}
$manifest = & "$tools\aapt2.exe" dump badging $apk
if ($LASTEXITCODE) { throw 'Cannot inspect package metadata' }
$expected = "package: name='com.example.markdowneditor' versionCode='$code' versionName='$version'"
if (!$manifest[0].StartsWith($expected) -or ($manifest -match 'application-debuggable')) {
    throw 'Unexpected package ID, version, or debug flag'
}
$permissions = & "$tools\aapt2.exe" dump permissions $apk
if ($LASTEXITCODE) { throw 'Cannot inspect permissions' }
if ($permissions -match 'android\.permission\.(INTERNET|[A-Z_]+EXTERNAL_STORAGE|READ_MEDIA_)') {
    throw 'Unexpected network or storage permission'
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($apk)
try {
    $dist = (Resolve-Path "$root\preview-web\dist").Path
    $assets = Join-Path $root 'app\src\main\assets\preview'
    $files = @(Get-ChildItem -LiteralPath $dist -File -Recurse)
    $entries = @($zip.Entries | Where-Object { $_.FullName -like 'assets/preview/*' })
    if (!$files.Count -or $entries.Count -ne $files.Count -or
        @(Get-ChildItem -LiteralPath $assets -File -Recurse).Count -ne $files.Count) {
        throw 'Different numbers of preview resources'
    }
    foreach ($item in $files) {
        $name = $item.FullName.Substring($dist.Length + 1).Replace('\', '/')
        $entry = $zip.GetEntry("assets/preview/$name")
        if (!$entry) { throw "Missing preview file $name" }
        $source = (Get-FileHash -LiteralPath $item.FullName).Hash
        $asset = (Get-FileHash -LiteralPath (Join-Path $assets $name)).Hash
        $stream = $entry.Open()
        try { $packaged = (Get-FileHash -InputStream $stream).Hash } finally { $stream.Dispose() }
        if ($asset -ne $source -or $packaged -ne $source) { throw "Stale preview file $name" }
    }
    [pscustomobject]@{
        File = $file
        Code = $code
        Bytes = (Get-Item -LiteralPath $apk).Length
        SHA256 = $sha
        Certificate = $CertificateSha256
        VerifiedAssets = $files.Count
        Woff2Fonts = @($files | Where-Object { $_.Extension -eq '.woff2' }).Count
    }
} finally {
    $zip.Dispose()
}
