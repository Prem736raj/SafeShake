param([string]$ManifestPath = 'app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml')
$ErrorActionPreference = 'Stop'
$taskRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$taskManifest = if ([IO.Path]::IsPathRooted($ManifestPath)) { $ManifestPath } else { Join-Path $taskRoot $ManifestPath }
if (!(Test-Path -LiteralPath $taskManifest -PathType Leaf)) { throw 'Build the release variant first; merged release manifest is missing.' }
[xml]$manifest = Get-Content -LiteralPath $taskManifest
$androidNs = 'http://schemas.android.com/apk/res/android'
$application = $manifest.manifest.application
if ($application.GetAttribute('debuggable', $androidNs) -eq 'true') { throw 'Release must not be debuggable.' }
if ($application.GetAttribute('allowBackup', $androidNs) -ne 'false') { throw 'App backup must remain disabled.' }
if ($application.GetAttribute('usesCleartextTraffic', $androidNs) -ne 'false') { throw 'Release must block cleartext traffic.' }
if ($application.GetAttribute('networkSecurityConfig', $androidNs)) { throw 'Unexpected release network configuration; debug loopback rules must not ship.' }
if ([int]$manifest.manifest.'uses-sdk'.GetAttribute('targetSdkVersion', $androidNs) -lt 36) { throw 'Target SDK must be at least 36.' }
$allowed = @('FOREGROUND_SERVICE','FOREGROUND_SERVICE_SPECIAL_USE','FOREGROUND_SERVICE_LOCATION','FOREGROUND_SERVICE_MICROPHONE','FOREGROUND_SERVICE_CAMERA','POST_NOTIFICATIONS','VIBRATE','ACCESS_COARSE_LOCATION','ACCESS_FINE_LOCATION','SEND_SMS','INTERNET','RECORD_AUDIO','ACCESS_NETWORK_STATE','WAKE_LOCK','RECEIVE_BOOT_COMPLETED','CAMERA','CALL_PHONE','MODIFY_AUDIO_SETTINGS','ACCESS_NOTIFICATION_POLICY') | ForEach-Object { "android.permission.$_" }
# WorkManager contributes network, wake/boot permissions and components for authorized retry work.
$ownDynamicPermission = 'com.premraj.safeshake.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
foreach ($permission in $manifest.manifest.'uses-permission') {
    $name = $permission.GetAttribute('name', $androidNs)
    if ($name -notin $allowed -and $name -ne $ownDynamicPermission) { throw "Unexpected release permission: $name" }
}
$monitor = $application.service | Where-Object { $_.GetAttribute('name', $androidNs) -eq 'com.premraj.safeshake.service.SafetyMonitoringService' }
if (!$monitor -or $monitor.GetAttribute('exported', $androidNs) -ne 'false') { throw 'Safety service must be internal.' }
if ($monitor.GetAttribute('foregroundServiceType', $androidNs) -ne 'specialUse|location|microphone|camera') { throw 'Review the safety service type declaration.' }
Write-Output 'Release manifest verified: target SDK, private safety service, permission allowlist, disabled backup and blocked cleartext.'
