#Requires -Version 5.1
<#
.SYNOPSIS
Builds, verifies, and packages the signed TV APK/AAB, R8 mapping, and checksums.
Nothing is uploaded. Existing artifacts with different bytes are never replaced.
.PARAMETER SdkPath
Optional Android SDK path; otherwise uses ANDROID_HOME, ANDROID_SDK_ROOT, or local.properties.
.PARAMETER BundletoolPath
Path to the official bundletool JAR, used to validate the actual AAB manifest.
#>
[CmdletBinding()]
param(
    [string]$SdkPath,
    [string]$BundletoolPath = (Join-Path $PSScriptRoot '../../builds/bundletool-all-1.18.3.jar')
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$androidRoot = Split-Path -Parent $PSScriptRoot
$repositoryRoot = Split-Path -Parent $androidRoot
$outputDirectory = Join-Path $repositoryRoot 'builds'
# Public certificate fingerprint, not signing material. Keep the established upload identity.
$releaseCertificate = '497773407858792FADD57EE16819DE6B34557E55019785AA3F2607F885A156F8'

function Invoke-CheckedTool {
    param([string]$Executable, [string[]]$Arguments, [switch]$StdoutOnly)
    if ($StdoutOnly) {
        # XML consumers must receive stdout verbatim. Newer JDKs print runtime
        # warnings to stderr even when bundletool succeeds; never splice those
        # warnings into the XML, or try to guess which XML lines to discard.
        $stderrPath = [IO.Path]::GetTempFileName()
        try {
            $ErrorActionPreference = 'Continue'
            $result = & $Executable @Arguments 2> $stderrPath
            $exitCode = $LASTEXITCODE
            $ErrorActionPreference = 'Stop'
            $stderrText = Get-Content -LiteralPath $stderrPath -Raw
            if ($exitCode -ne 0) {
                throw "$(Split-Path -Leaf $Executable) failed (exit $exitCode): $($result -join [Environment]::NewLine)$([Environment]::NewLine)$stderrText"
            }
            if (![string]::IsNullOrWhiteSpace($stderrText)) { Write-Verbose $stderrText }
            return ($result -join [Environment]::NewLine)
        } finally {
            Remove-Item -LiteralPath $stderrPath -Force -ErrorAction SilentlyContinue
        }
    }
    $ErrorActionPreference = 'Continue'
    $result = & $Executable @Arguments 2>&1
    $exitCode = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($exitCode -ne 0) {
        throw "$(Split-Path -Leaf $Executable) failed (exit $exitCode): $($result -join [Environment]::NewLine)"
    }
    return ($result -join [Environment]::NewLine)
}

function Resolve-JdkTool {
    param([string]$Name)
    if ($env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME "bin/$Name.exe"
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    $command = Get-Command "$Name.exe" -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw "JDK tool $Name is required. Configure JAVA_HOME or PATH."
}

$releaseProperties = Get-Content -LiteralPath (Join-Path $androidRoot 'tv-release.properties') -Raw
$versionMatch = [regex]::Match($releaseProperties, '(?m)^versionName\s*=\s*(\d+\.\d+\.\d+)\s*$')
$codeMatch = [regex]::Match($releaseProperties, '(?m)^versionCode\s*=\s*(\d+)\s*$')
if (!$versionMatch.Success -or !$codeMatch.Success) { throw 'Invalid tv-release.properties.' }
$versionName = $versionMatch.Groups[1].Value
$versionCode = [int]$codeMatch.Groups[1].Value

if (!$SdkPath) { $SdkPath = $env:ANDROID_HOME }
if (!$SdkPath) { $SdkPath = $env:ANDROID_SDK_ROOT }
if (!$SdkPath) {
    $localProperties = Join-Path $androidRoot 'local.properties'
    if (Test-Path -LiteralPath $localProperties) {
        $sdkMatch = [regex]::Match((Get-Content -LiteralPath $localProperties -Raw), '(?m)^sdk\.dir\s*=\s*(.+)$')
        if ($sdkMatch.Success) {
            $SdkPath = [regex]::Replace($sdkMatch.Groups[1].Value.Trim(), '\\([\\: =])', '$1')
        }
    }
}
if (!$SdkPath -or !(Test-Path -LiteralPath $SdkPath -PathType Container)) {
    throw 'Android SDK not found. Supply -SdkPath or configure ANDROID_HOME/local.properties.'
}
if (!(Test-Path -LiteralPath $BundletoolPath -PathType Leaf)) {
    throw 'Official bundletool JAR not found. Supply -BundletoolPath.'
}
$BundletoolPath = (Resolve-Path -LiteralPath $BundletoolPath).Path
$buildTools = Get-ChildItem -LiteralPath (Join-Path $SdkPath 'build-tools') -Directory |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' } |
    Sort-Object { [version]$_.Name } -Descending |
    Where-Object {
        (Test-Path -LiteralPath (Join-Path $_.FullName 'apksigner.bat')) -and
        (Test-Path -LiteralPath (Join-Path $_.FullName 'aapt2.exe')) -and
        (Test-Path -LiteralPath (Join-Path $_.FullName 'zipalign.exe'))
    } | Select-Object -First 1
if (!$buildTools) { throw 'Installed Android build-tools with apksigner, aapt2, and zipalign are required.' }
$apkSigner = Join-Path $buildTools.FullName 'apksigner.bat'
$aapt = Join-Path $buildTools.FullName 'aapt2.exe'
$zipAlign = Join-Path $buildTools.FullName 'zipalign.exe'
$java = Resolve-JdkTool 'java'
$jarSigner = Resolve-JdkTool 'jarsigner'
$keyTool = Resolve-JdkTool 'keytool'

Push-Location $androidRoot
try {
    & (Join-Path $androidRoot 'gradlew.bat') ':app:assembleTvReleasePackage' '--no-daemon' '--max-workers=2' '--no-parallel'
    if ($LASTEXITCODE -ne 0) { throw "TV release build failed (exit $LASTEXITCODE)." }
} finally { Pop-Location }

$apkDirectory = Join-Path $androidRoot 'app/build/outputs/apk/tv/release'
$metadata = Get-Content -LiteralPath (Join-Path $apkDirectory 'output-metadata.json') -Raw | ConvertFrom-Json
if ($metadata.applicationId -ne 'com.icy.lyrics' -or $metadata.variantName -ne 'tvRelease' -or
    @($metadata.elements).Count -ne 1) {
    throw 'TV APK metadata must describe one universal com.icy.lyrics tvRelease APK.'
}
$element = $metadata.elements[0]
if ($element.versionName -ne $versionName -or $element.versionCode -ne $versionCode -or
    [IO.Path]::GetFileName($element.outputFile) -ne $element.outputFile) {
    throw 'TV APK metadata does not match tv-release.properties or has an unexpected output path.'
}
$apk = Join-Path $apkDirectory $element.outputFile
$bundle = Join-Path $androidRoot 'app/build/outputs/bundle/tvRelease/app-tv-release.aab'
$mapping = Join-Path $androidRoot 'app/build/outputs/mapping/tvRelease/mapping.txt'
foreach ($path in @($apk, $bundle, $mapping)) {
    if (!(Test-Path -LiteralPath $path -PathType Leaf) -or (Get-Item -LiteralPath $path).Length -eq 0) {
        throw "Required release output missing or empty: $path"
    }
}
$buildConfig = Get-Content -LiteralPath (Join-Path $androidRoot 'app/build/generated/source/buildConfig/tv/release/com/icy/lyrics/BuildConfig.java') -Raw
if ($buildConfig -notmatch 'TEST_BUILD_LABEL\s*=\s*""\s*;' -or
    $buildConfig -notmatch 'boolean DEBUG\s*=\s*false\s*;' -or
    $buildConfig -notmatch 'boolean ANDROID_AUTO_INCLUDED\s*=\s*false\s*;') {
    throw 'TV is labelled as a test/debug build or includes Android Auto.'
}
$badging = Invoke-CheckedTool $aapt @('dump', 'badging', $apk)
$package = [regex]::Match($badging, "(?m)^package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'")
# aapt2 nests features beneath feature-group and indents their lines. Only the
# required uses-feature spelling qualifies, never uses-feature-not-required.
$requiredLeanbackPattern = "(?m)^[ \t]*uses-feature:[ \t]+name='android\.software\.leanback'[ \t]*\r?$"
if (!$package.Success -or $package.Groups[1].Value -ne 'com.icy.lyrics' -or
    $package.Groups[2].Value -ne "$versionCode" -or $package.Groups[3].Value -ne $versionName -or
    $badging -match '(?m)^application-debuggable' -or
    $badging -notmatch $requiredLeanbackPattern) {
    throw 'TV APK version, identity, debuggable state, or required Leanback feature is invalid.'
}
$apkManifest = Invoke-CheckedTool $aapt @('dump', 'xmltree', '--file', 'AndroidManifest.xml', $apk)
$forbiddenMarkers = @(
    'android.intent.category.LAUNCHER', 'android.intent.category.CAR_LAUNCHER',
    'com.google.android.gms.car.application', 'androidx.car.', 'androidauto.',
    'LyricsOverlayService', 'android.permission.SYSTEM_ALERT_WINDOW',
    'android.permission.FOREGROUND_SERVICE_SPECIAL_USE', 'screenOrientation'
)
foreach ($marker in $forbiddenMarkers) {
    if ($apkManifest.Contains($marker)) { throw "Forbidden TV APK manifest entry: $marker" }
}
if (!$apkManifest.Contains('android.intent.category.LEANBACK_LAUNCHER')) {
    throw 'TV APK has no Leanback launcher.'
}
Invoke-CheckedTool $zipAlign @('-c', '-P', '16', '-v', '4', $apk) | Out-Null
$signature = Invoke-CheckedTool $apkSigner @('verify', '--verbose', '--print-certs', $apk)
$certificates = [regex]::Matches($signature, '(?m)^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})\s*$')
if ($signature -match '(?i)CN\s*=\s*Android Debug' -or $certificates.Count -ne 1 -or
    $certificates[0].Groups[1].Value.ToUpperInvariant() -ne $releaseCertificate) {
    throw 'TV APK must use the established non-debug release signing certificate.'
}

Invoke-CheckedTool $java @('-jar', $BundletoolPath, 'validate', "--bundle=$bundle") | Out-Null
$bundleManifestText = Invoke-CheckedTool -Executable $java -Arguments @(
    '-jar', $BundletoolPath, 'dump', 'manifest', "--bundle=$bundle", '--module=base'
) -StdoutOnly
[xml]$bundleManifest = $bundleManifestText
$namespace = 'http://schemas.android.com/apk/res/android'
$manifest = $bundleManifest.DocumentElement
if ($manifest.GetAttribute('package') -ne 'com.icy.lyrics' -or
    $manifest.GetAttribute('versionName', $namespace) -ne $versionName -or
    $manifest.GetAttribute('versionCode', $namespace) -ne "$versionCode") {
    throw 'TV AAB manifest does not match the release identity/version.'
}
$application = $manifest.SelectSingleNode('application')
if ($null -eq $application -or $application.GetAttribute('debuggable', $namespace) -eq 'true') {
    throw 'TV AAB application is missing or debuggable.'
}
$leanback = @($manifest.SelectNodes('uses-feature') | Where-Object {
    $_.GetAttribute('name', $namespace) -eq 'android.software.leanback' -and
    $_.GetAttribute('required', $namespace) -ne 'false'
})
if ($leanback.Count -ne 1 -or !$bundleManifestText.Contains('android.intent.category.LEANBACK_LAUNCHER')) {
    throw 'TV AAB must require Leanback and expose its TV launcher.'
}
$launcherActivities = @($application.SelectNodes('activity') | Where-Object {
    @($_.SelectNodes('intent-filter/category') | Where-Object {
        $_.GetAttribute('name', $namespace) -eq 'android.intent.category.LEANBACK_LAUNCHER'
    }).Count -gt 0
})
if ($launcherActivities.Count -ne 1 -or
    $launcherActivities[0].GetAttribute('resizeableActivity', $namespace) -ne 'true' -or
    $launcherActivities[0].HasAttribute('minAspectRatio', $namespace) -or
    $launcherActivities[0].HasAttribute('maxAspectRatio', $namespace)) {
    throw 'TV AAB launcher must be explicitly resizable without aspect-ratio restrictions.'
}
foreach ($marker in $forbiddenMarkers) {
    if ($bundleManifestText.Contains($marker)) { throw "Forbidden TV AAB manifest entry: $marker" }
}
$jarVerification = Invoke-CheckedTool $jarSigner @('-J-Duser.language=en', '-J-Duser.country=US', '-verify', $bundle)
if ($jarVerification -notmatch 'jar verified\.' -or $jarVerification -match '(?i)unsigned entries|jar is unsigned') {
    throw 'TV AAB is unsigned or contains unverified entries.'
}
$bundleCertificate = Invoke-CheckedTool $keyTool @('-J-Duser.language=en', '-J-Duser.country=US', '-printcert', '-jarfile', $bundle)
$bundleDigest = [regex]::Match($bundleCertificate, '(?m)^\s*SHA256:\s*([0-9A-Fa-f:]+)\s*$')
if (!$bundleDigest.Success -or
    $bundleDigest.Groups[1].Value.Replace(':', '').ToUpperInvariant() -ne $releaseCertificate) {
    throw 'TV AAB must use the same established release certificate as the APK.'
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::OpenRead($bundle)
try {
    $entry = $archive.GetEntry('BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map')
    if ($null -eq $entry -or $entry.Length -eq 0) { throw 'TV AAB has no embedded R8 mapping.' }
    $stream = $entry.Open()
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try { $embeddedHash = ([BitConverter]::ToString($sha256.ComputeHash($stream))).Replace('-', '') }
    finally { $sha256.Dispose(); $stream.Dispose() }
    if ($embeddedHash -ne (Get-FileHash -LiteralPath $mapping -Algorithm SHA256).Hash) {
        throw 'External TV R8 mapping does not match the mapping embedded in the AAB.'
    }
} finally { $archive.Dispose() }

$prefix = "Icy-Lyrics-Android-TV-v$versionName-build$versionCode"
Invoke-CheckedTool 'python' @(
    (Join-Path $PSScriptRoot 'verify-native-release.py'), $apk, $bundle,
    '--report', (Join-Path $androidRoot 'app/build/reports/native-tv-release.json')
) | Write-Output
$artifacts = @(
    [pscustomobject]@{ Source = $apk; Name = "$prefix.apk" },
    [pscustomobject]@{ Source = $bundle; Name = "$prefix.aab" },
    [pscustomobject]@{ Source = $mapping; Name = "$prefix-mapping.txt" }
)
$checksumLines = @()
foreach ($artifact in $artifacts) {
    $hash = (Get-FileHash -LiteralPath $artifact.Source -Algorithm SHA256).Hash.ToLowerInvariant()
    $checksumLines += "$hash  $($artifact.Name)"
    $destination = Join-Path $outputDirectory $artifact.Name
    if ((Test-Path -LiteralPath $destination) -and
        (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -ne $hash) {
        throw "Refusing to replace different existing artifact: $destination. Increment the release version/code."
    }
}
$checksumPath = Join-Path $outputDirectory "$prefix-SHA256SUMS.txt"
$checksumText = ($checksumLines -join "`n") + "`n"
if ((Test-Path -LiteralPath $checksumPath) -and
    (Get-Content -LiteralPath $checksumPath -Raw) -cne $checksumText) {
    throw "Refusing to replace different existing checksums: $checksumPath."
}
[IO.Directory]::CreateDirectory($outputDirectory) | Out-Null
foreach ($artifact in $artifacts) {
    $destination = Join-Path $outputDirectory $artifact.Name
    if (!(Test-Path -LiteralPath $destination)) { [IO.File]::Copy($artifact.Source, $destination, $false) }
    if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -ne
        (Get-FileHash -LiteralPath $artifact.Source -Algorithm SHA256).Hash) {
        throw "Copied artifact checksum mismatch: $destination"
    }
    Write-Output $destination
}
if (!(Test-Path -LiteralPath $checksumPath)) {
    $stream = [IO.File]::Open($checksumPath, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
    try {
        $bytes = [Text.UTF8Encoding]::new($false).GetBytes($checksumText)
        $stream.Write($bytes, 0, $bytes.Length)
    } finally { $stream.Dispose() }
}
Write-Output $checksumPath
Write-Output "Verified TV release $versionName ($versionCode). Nothing was uploaded."
