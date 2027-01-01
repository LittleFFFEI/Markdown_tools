param(
    [string]$OutputDirectory = (
        Join-Path (
            [Environment]::GetFolderPath(
                [Environment+SpecialFolder]::MyDocuments
            )
        ) "MarkdownEditorSigning"
    ),
    [string]$KeyAlias = "markdown-editor",
    [switch]$WriteRecoveryFile
)

$ErrorActionPreference = "Stop"

$workspaceRoot = [System.IO.Path]::GetFullPath(
    (Join-Path $PSScriptRoot "..")
)
$keytool = "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"
$keystorePath = Join-Path $OutputDirectory "MarkdownEditor-release.jks"
$propertiesPath = Join-Path $workspaceRoot "keystore.properties"
$recoveryPath = Join-Path $OutputDirectory "SIGNING-CREDENTIALS.txt"

if (-not (Test-Path -LiteralPath $keytool)) {
    throw "Android Studio keytool was not found at $keytool."
}
if ($KeyAlias -notmatch '^[A-Za-z0-9._-]+$') {
    throw "KeyAlias may contain only letters, numbers, dot, underscore, and hyphen."
}
if (Test-Path -LiteralPath $keystorePath) {
    throw "Refusing to overwrite existing keystore: $keystorePath"
}
if (Test-Path -LiteralPath $propertiesPath) {
    throw "Refusing to overwrite existing signing configuration: $propertiesPath"
}
if ($WriteRecoveryFile -and (Test-Path -LiteralPath $recoveryPath)) {
    throw "Refusing to overwrite existing recovery file: $recoveryPath"
}

New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null

$passwordBytes = New-Object byte[] 32
$random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $random.GetBytes($passwordBytes)
} finally {
    $random.Dispose()
}
$password = [Convert]::ToBase64String($passwordBytes)
$password = $password.TrimEnd("=")
$password = $password.Replace("+", "-")
$password = $password.Replace("/", "_")

$passwordEnvironmentName = "MARKDOWN_EDITOR_SIGNING_PASSWORD"
[Environment]::SetEnvironmentVariable(
    $passwordEnvironmentName,
    $password,
    [EnvironmentVariableTarget]::Process
)
try {
    $keytoolArguments = @(
        "-genkeypair",
        "-keystore", $keystorePath,
        "-alias", $KeyAlias,
        "-storepass:env", $passwordEnvironmentName,
        "-keypass:env", $passwordEnvironmentName,
        "-dname", "CN=Markdown Editor, OU=Personal, O=Local, L=Hong Kong, ST=Hong Kong, C=HK",
        "-keyalg", "RSA",
        "-keysize", "4096",
        "-validity", "10000",
        "-storetype", "PKCS12",
        "-noprompt"
    )
    & $keytool @keytoolArguments
    if ($LASTEXITCODE -ne 0) {
        throw "keytool failed with exit code $LASTEXITCODE."
    }
} finally {
    [Environment]::SetEnvironmentVariable(
        $passwordEnvironmentName,
        $null,
        [EnvironmentVariableTarget]::Process
    )
}

function ConvertTo-PropertiesValue {
    param([Parameter(Mandatory = $true)][string]$Value)

    return $Value.Replace('\', '\\').Replace(':', '\:')
}

$properties = @(
    "storeFile=$(ConvertTo-PropertiesValue $keystorePath)",
    "storePassword=$password",
    "keyAlias=$KeyAlias",
    "keyPassword=$password"
) -join "`r`n"
[System.IO.File]::WriteAllText(
    $propertiesPath,
    "$properties`r`n",
    [System.Text.UTF8Encoding]::new($false)
)

if ($WriteRecoveryFile) {
    $createdAt = [DateTimeOffset]::Now.ToString("o")
    $recovery = @(
        "Markdown Editor release signing credentials",
        "Created: $createdAt",
        "Keystore: $keystorePath",
        "Alias: $KeyAlias",
        "Password: $password",
        "",
        "This file contains a plaintext password. Move it to a password manager",
        "and back it up separately from the keystore."
    ) -join "`r`n"
    [System.IO.File]::WriteAllText(
        $recoveryPath,
        "$recovery`r`n",
        [System.Text.UTF8Encoding]::new($false)
    )
}

Write-Output "Release keystore created: $keystorePath"
Write-Output "Ignored Gradle signing configuration created: $propertiesPath"
if ($WriteRecoveryFile) {
    Write-Output "Credential recovery file created: $recoveryPath"
}
Write-Output "The generated password was not printed to the terminal."
