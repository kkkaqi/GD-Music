#Requires -Version 7.0
param(
    [string]$ApkDirectory = "$PSScriptRoot\app\build\outputs\apk\release"
)

$ErrorActionPreference = 'Stop'
$expected = '2dba83e2913880aa651d8f0d4367c7e4475c7259f8d5d25d0f6d113a0b4b400b'
$store = Join-Path $HOME '.android\gd-music-release'
$key = Join-Path $store 'gd-music-android.p12'
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$tools = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0'
$signer = Join-Path $tools 'lib\apksigner.jar'
$metadata = Get-Content -LiteralPath "$ApkDirectory\output-metadata.json" -Raw | ConvertFrom-Json
$version = $metadata.elements[0].versionName
if ($metadata.applicationId -cne 'org.gdmusic.android' -or $metadata.variantName -cne 'release' -or
    $metadata.elements.Count -ne 1 -or $version -notmatch '^\d+\.\d+\.\d+$') {
    throw 'Expected one GD Music release APK.'
}
$unsigned = Join-Path $ApkDirectory 'app-release-unsigned.apk'
$output = Join-Path $ApkDirectory "GD-Music-Android-$version.apk"
if (Test-Path -LiteralPath $output) { throw "Output already exists: $output" }
& "$tools\zipalign.exe" -c 4 $unsigned
if ($LASTEXITCODE) { throw 'APK alignment check failed.' }

# Pin the release certificate even when a different valid keystore is present.
$sealed = [IO.File]::ReadAllBytes("$store\password.dpapi")
$bytes = [Security.Cryptography.ProtectedData]::Unprotect($sealed, $null, 'CurrentUser')
$temp = Join-Path $ApkDirectory ("signing-" + [guid]::NewGuid() + '.apk')
try {
    $password = [Text.Encoding]::UTF8.GetString($bytes)
    $cert = [Security.Cryptography.X509Certificates.X509Certificate2]::new(
        $key, $password, [Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
    if (!$cert.HasPrivateKey -or $cert.GetCertHashString([Security.Cryptography.HashAlgorithmName]::SHA256) -ne $expected) {
        throw 'Wrong signing certificate. Restore the original release key.'
    }
    $password | & $java -jar $signer sign --ks $key --ks-key-alias gd-music-android --ks-pass stdin --v4-signing-enabled false --out $temp $unsigned
    if ($LASTEXITCODE) { throw 'APK signing failed.' }
    $report = & $java -jar $signer verify --verbose --print-certs $temp
    if ($LASTEXITCODE -or $report -notcontains "Signer #1 certificate SHA-256 digest: $expected" -or
        $report -notcontains 'Number of signers: 1') {
        throw 'APK signature verification failed.'
    }
    [IO.File]::Move($temp, $output)
    Get-FileHash -LiteralPath $output -Algorithm SHA256
} finally {
    if ($cert) { $cert.Dispose() }
    $password = $null
    [Array]::Clear($bytes, 0, $bytes.Length)
    if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp }
}
