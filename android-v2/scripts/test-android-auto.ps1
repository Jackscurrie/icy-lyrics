#Requires -Version 5.1
<#
.SYNOPSIS
Checks the installed GitHub edition and the phone prerequisites for Android Auto.
Use -CheckLaunch just after trying the car icon. Only fixed status messages
and event times are printed. No raw logs or phone identifiers are exported.
Use -StartDhu after starting the Android Auto head unit server on the unlocked
phone. Nothing is installed and the script never changes phone permissions.
#>
[CmdletBinding()]
param(
    [string]$Serial,
    [string]$SdkPath,
    [switch]$CheckLaunch,
    [switch]$StartDhu
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (!$SdkPath) { $SdkPath = $env:ANDROID_HOME }
if (!$SdkPath) { $SdkPath = $env:ANDROID_SDK_ROOT }
if (!$SdkPath) { $SdkPath = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$adb = Join-Path $SdkPath 'platform-tools\adb.exe'
if (!(Test-Path -LiteralPath $adb)) { throw 'Supply -SdkPath pointing to an Android SDK with platform-tools.' }
if (!$Serial) {
    $authorized = @(& $adb devices | ForEach-Object {
        if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] }
    })
    if ($authorized.Count -eq 0) { throw 'Connect a phone, unlock it and authorize USB debugging.' }
    if ($authorized.Count -gt 1) { throw 'Multiple devices connected. Use -Serial with the phone ID shown by adb devices.' }
    $Serial = $authorized[0]
}

function Invoke-IcyDeviceAdb {
    $output = & $adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed. Check the USB debugging connection." }
    return ($output -join [Environment]::NewLine).Trim()
}

$package = 'com.icy.lyrics.github'
$component = "$package/com.icy.lyrics.androidauto.IcyLyricsCarActivity"
$listener = "$package/com.icy.lyrics.media.IcyNotificationListenerService"
$api = [int](Invoke-IcyDeviceAdb shell getprop ro.build.version.sdk)
$androidAuto = Invoke-IcyDeviceAdb shell dumpsys package com.google.android.projection.gearhead
$installed = Invoke-IcyDeviceAdb shell dumpsys package $package
$version = [regex]::Match($installed, 'versionName=(\S+)').Groups[1].Value
$build = [regex]::Match($installed, 'versionCode=(\d+)').Groups[1].Value
$hostVersion = [regex]::Match($androidAuto, 'versionName=(\S+)').Groups[1].Value
$issues = @()
Write-Output "Phone API $api"
if ($api -lt 35) { $issues += 'Android 15 or newer is required for the parked screen.' }
if ($hostVersion) { Write-Output "Android Auto $hostVersion" }
if (!$hostVersion -or $hostVersion -match 'stub') {
    $issues += 'Install or update Android Auto through Google Play on the phone. A placeholder cannot project apps.'
}
if (!$version) {
    $issues += 'Install the GitHub APK. The Play Store package has no car screen.'
} else {
    Write-Output "Icy Lyrics GitHub $version (build $build)"
    $car = Invoke-IcyDeviceAdb shell cmd package resolve-activity --components -a android.intent.action.MAIN -c android.intent.category.CAR_LAUNCHER -p $package
    $browser = Invoke-IcyDeviceAdb shell cmd package query-services --components -a android.media.browse.MediaBrowserService -p $package
    if ($car -eq $component -and !$browser.Contains("$package/")) {
        Write-Output 'Dedicated car launcher present. No stock media browser.'
    } else {
        $issues += 'The full-screen launcher is missing or the old media browser is still installed. Update the GitHub APK.'
    }
    $enabled = Invoke-IcyDeviceAdb shell settings get secure enabled_notification_listeners
    if (($enabled -split ':') -contains $listener) {
        Write-Output 'Notification access is enabled.'
    } else {
        Write-Warning 'Open the GitHub edition and grant notification access to follow Spotify.'
    }
}
if ($CheckLaunch) {
    # Read only Icy's display record, and only emit geometry and public state.
    # A display can be OFF while the process and the phone session are alive.
    $displays = Invoke-IcyDeviceAdb shell dumpsys display
    $projected = @($displays -split '\r?\n' | Where-Object {
        $_.Contains('DisplayDeviceInfo{') -and $_.Contains($component) -and
        $_.Contains('virtual:com.google.android.projection.gearhead,')
    })
    if ($projected.Count -eq 0) {
        Write-Output 'No current Icy car window reported. The host may not have opened it or may have removed the display.'
    } else {
        foreach ($surface in $projected) {
            if ($surface -match ', (\d+) x (\d+), modeId.*?, state (\w+)') {
                $width = $Matches[1]
                $height = $Matches[2]
                $displayState = $Matches[3]
                Write-Output "Current Icy car window $width x $height, display $displayState."
                if ($displayState -eq 'OFF') {
                    Write-Output 'Android Auto has switched off this display. Reopen from the car app grid when parked.'
                }
            }
        }
    }
    $userId = Invoke-IcyDeviceAdb shell am get-current-user
    $userState = [regex]::Match($installed, "(?m)^\s*User ${userId}:.*$").Value
    if ($userState -match '\bsuspended=true\b') {
        Write-Warning 'Android has paused this installation. Open the GitHub app on your phone to see the reason before trying the car again.'
    }
    # Check only Icy launcher routes. A second installation can have the same name and artwork.
    $routes = @(
        Invoke-IcyDeviceAdb shell cmd package query-activities --components -a android.intent.action.MAIN -c android.intent.category.CAR_LAUNCHER
        Invoke-IcyDeviceAdb shell cmd package query-services --components -a android.media.browse.MediaBrowserService
    )
    $otherRoute = $routes -split '\r?\n' | Where-Object {
        $_ -match '^com\.icy\.lyrics(?:\.[\w.]+)?/' -and !$_.StartsWith("$package/")
    }
    if ($otherRoute) {
        Write-Warning 'Another Icy Lyrics package has a car entry. Check Customize launcher for duplicate icons. Keep saved work on both installs.'
    }

    $hostId = [regex]::Match((Invoke-IcyDeviceAdb shell cmd package list packages -U com.google.android.projection.gearhead),
        'com\.google\.android\.projection\.gearhead uid:(\d+)').Groups[1].Value
    $events = [ordered]@{}
    # Android Auto can keep retrying a retired service even after a successful launch.
    # Do not infer current vehicle state or a failed launch from historic events.
    $recent = Invoke-IcyDeviceAdb logcat -d -v threadtime -e 'com[.]icy[.]lyrics[.]github|VEHICLE_' -s ActivityTaskManager:I InputManager-JNI:I GH.MediaBCConnection:W GH.AppInfo:W GH.AvailableAppFinder:I GH.InteractionModerator:D
    foreach ($line in $recent -split '\r?\n') {
        if ($line -notmatch '^(\d\d-\d\d \d\d:\d\d:\d\d)') { continue }
        $time = $Matches[1]
        if ($line -match 'GH\.InteractionModerator: .*VEHICLE_(PARKED|DRIVING)\b') {
            $events["Recorded $($Matches[1]) event"] = $time
        } elseif ($line.Contains($component) -and $line.Contains('virtual:com.google.android.projection.gearhead,') -and
            $line.Contains('InputManager-JNI: Viewport') -and $line.Contains('isActive: true')) {
            $events['Android Auto activated a display for Icy (not proof of rendering)'] = $time
        } elseif ($line.Contains("$package/") -and $line.Contains('IcyLyricsCarMediaService') -and
            $line -match 'GH\.(MediaBCConnection|AppInfo): .*(onConnectionFailed|Unable to find component)') {
            $events['Old media connection failed'] = $time
        } elseif ($line.Contains("$package/") -and $line -match 'GH\.AvailableAppFinder: .*due to a conflict') {
            $events['Conflicting Icy launcher entries'] = $time
        } elseif ($hostId -and $line.Contains($component) -and $line.Contains('android.intent.category.CAR_LAUNCHER') -and
            $line -match "ActivityTaskManager: START .*from uid ${hostId}\b") {
            $events['Android Auto requested the Icy screen'] = $time
            if ($line -match 'result code=(102|-\d+)\b') {
                $events['Android did not start the requested car activity'] = "$time  (result $($Matches[1]))"
            }
        }
    }
    Write-Output 'Recent events (phone clock, may include earlier connections). These are not live vehicle status.'
    foreach ($entry in $events.GetEnumerator() | Sort-Object Value) { Write-Output "  $($entry.Value)  $($entry.Key)" }
    if ($projected.Count -eq 0 -and !$events.Contains('Android Auto requested the Icy screen') -and !$events.Contains('Android Auto activated a display for Icy (not proof of rendering)')) {
        Write-Output 'No matching Android Auto launch in the available logs. The phone preview does not count. Logs may be incomplete.'
    }
    if ($events.Contains('Old media connection failed')) {
        Write-Output 'A cached media shortcut was retried. Disconnect and reconnect while parked, then use the full app grid. This can also occur in the background.'
    }
}
foreach ($issue in $issues) { Write-Warning $issue }
if ($issues.Count -gt 0) {
    if ($StartDhu) { throw 'Resolve the Android Auto prerequisites above before starting the head unit.' }
    return
}
Write-Output 'Check Android Auto > Customize launcher while parked. Only the host can confirm visibility.'
if (!$StartDhu) { return }

$dhu = Join-Path $SdkPath 'extras\google\auto\desktop-head-unit.exe'
$config = Join-Path $SdkPath 'extras\google\auto\config\default.ini'
if (!(Test-Path -LiteralPath $dhu) -or !(Test-Path -LiteralPath $config)) {
    throw 'Install Android Auto Desktop Head Unit Emulator in Android Studio SDK Tools.'
}
# Let ADB allocate a fresh local port so existing developer forwards stay intact.
$port = Invoke-IcyDeviceAdb forward tcp:0 tcp:5277
if ($port -notmatch '^\d+$') { throw 'ADB did not return a local port.' }
try {
    Write-Output 'Keep your phone unlocked. Check for Android Auto setup prompts.'
    & $dhu "--config=$config" "--adb=$port"
    if ($LASTEXITCODE -ne 0) {
        throw 'In Android Auto developer mode, tap Start head unit server and retry with the phone unlocked.'
    }
} finally {
    Invoke-IcyDeviceAdb forward --remove "tcp:$port" | Out-Null
}
