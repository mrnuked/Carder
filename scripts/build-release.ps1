[CmdletBinding()]
param(
    [switch]$InitializeSigning,
    [switch]$Offline,
    [string]$Version = '0.5.0',
    [string]$GithubRepository
)

$ErrorActionPreference = 'Stop'
if ($Version -notmatch '^(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})$' -or $Version -eq '0.0.0') {
    throw 'Use a positive X.Y.Z version with up to three digits per part.'
}
$project = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$localDir = Join-Path $project '.local'
$signDir = Join-Path $localDir 'signing'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
if (!$sdk) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
$apksigner = Join-Path $sdk 'build-tools\35.0.0\apksigner.bat'
if (!(Test-Path -LiteralPath $apksigner -PathType Leaf)) { throw 'Install Android build-tools 35.0.0.' }
$keytool = (Get-Command keytool.exe -ErrorAction Stop).Source
$jarsigner = (Get-Command jarsigner.exe -ErrorAction Stop).Source

function New-WalletSigningIdentity {
    New-Item -ItemType Directory -Force -Path $localDir | Out-Null
    $staging = (New-Item -ItemType Directory -Path (Join-Path $localDir ('signing-new-' + [Guid]::NewGuid().ToString('N')))).FullName
    if ((Split-Path $staging -Parent) -ne $localDir -or (Split-Path $signDir -Parent) -ne $localDir) {
        throw 'Invalid signing directory.'
    }
    # A failed initialization leaves the temporary folder intact for inspection.
    $security = Get-Acl -LiteralPath $staging
    $security.SetAccessRuleProtection($true, $false)
    $userSid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
    $rule = [System.Security.AccessControl.FileSystemAccessRule]::new($userSid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow')
    $security.AddAccessRule($rule)
    Set-Acl -LiteralPath $staging -AclObject $security
    $bytes = [byte[]]::new(32)
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $env:CARDS_STORE_PASSWORD = [Convert]::ToBase64String($bytes)
    $stagedKey = Join-Path $staging 'release.p12'
    & $keytool -genkeypair -alias cards -keyalg RSA -keysize 3072 -validity 20000 -storetype PKCS12 -keystore $stagedKey -dname 'CN=Cards Android Release' -storepass:env CARDS_STORE_PASSWORD -keypass:env CARDS_STORE_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'Could not generate signing identity.' }
    [IO.File]::WriteAllText((Join-Path $staging 'store-password.txt'), $env:CARDS_STORE_PASSWORD)
    # Directory.Move fails if another invocation installed an identity first.
    [IO.Directory]::Move($staging, $signDir)
}

$environmentNames = @('CARDS_KEYSTORE', 'CARDS_STORE_PASSWORD', 'CARDS_KEY_ALIAS', 'CARDS_KEY_PASSWORD')
$previous = @{}
foreach ($name in $environmentNames) { $previous[$name] = [Environment]::GetEnvironmentVariable($name) }
Push-Location -LiteralPath $project
try {
    if (!(Test-Path -LiteralPath $signDir)) {
        if (!$InitializeSigning) { throw 'Restore the signing directory from backup, or use -InitializeSigning for the very first release.' }
        New-WalletSigningIdentity
    }
    $key = Join-Path $signDir 'release.p12'
    $password = Join-Path $signDir 'store-password.txt'
    if (!(Test-Path -LiteralPath $key -PathType Leaf) -or !(Test-Path -LiteralPath $password -PathType Leaf)) {
        throw 'Signing setup is incomplete. Restore the original directory from backup.'
    }
    $env:CARDS_KEYSTORE = $key
    $env:CARDS_STORE_PASSWORD = [IO.File]::ReadAllText($password).Trim()
    $env:CARDS_KEY_ALIAS = 'cards'
    $env:CARDS_KEY_PASSWORD = $env:CARDS_STORE_PASSWORD
    & $keytool -list -storetype PKCS12 -alias cards -keystore $key -storepass:env CARDS_STORE_PASSWORD | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Cannot read the original signing key. Check the project backup.' }
    $options = @('--no-daemon', ':app:assembleRelease', ':app:bundlePlay', "-PcardsVersion=$Version")
    if ($Offline) { $options += '--offline' }
    if ($GithubRepository) { $options += "-PgithubRepository=$GithubRepository" }
    & .\gradlew.bat @options
    if ($LASTEXITCODE -ne 0) { throw 'Release build failed.' }
    $apk = Join-Path $project 'app\build\outputs\apk\release\app-release.apk'
    $aab = Join-Path $project 'app\build\outputs\bundle\play\app-play.aab'
    & $apksigner verify --verbose --print-certs $apk
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
    & $jarsigner -verify -strict -keystore $key -storetype PKCS12 -storepass:env CARDS_STORE_PASSWORD $aab cards
    if ($LASTEXITCODE -ne 0) { throw 'AAB signature verification failed.' }
    $outDir = Join-Path $project 'dist'
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null
    foreach ($artifact in @($apk, $aab)) {
        $fileName = "carder-$Version" + [IO.Path]::GetExtension($artifact)
        $out = Join-Path $outDir $fileName
        Copy-Item -LiteralPath $artifact -Destination $out
        $hash = (Get-FileHash -LiteralPath $out -Algorithm SHA256).Hash.ToLowerInvariant()
        [IO.File]::WriteAllText("$out.sha256", "$hash  $fileName" + [char]10)
        Write-Output $out
    }
} finally {
    Pop-Location
    foreach ($name in $environmentNames) { [Environment]::SetEnvironmentVariable($name, $previous[$name]) }
}
