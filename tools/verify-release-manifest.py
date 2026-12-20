"""Read-only release-manifest checks; works on Windows, macOS and Linux."""
import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
ANDROID = "{http://schemas.android.com/apk/res/android}"
ALLOWED = {
    "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE", "FOREGROUND_SERVICE_LOCATION",
    "FOREGROUND_SERVICE_MICROPHONE", "FOREGROUND_SERVICE_CAMERA", "POST_NOTIFICATIONS", "VIBRATE", "ACCESS_COARSE_LOCATION",
    "ACCESS_FINE_LOCATION", "SEND_SMS", "INTERNET", "RECORD_AUDIO", "ACCESS_NETWORK_STATE",
    "WAKE_LOCK", "RECEIVE_BOOT_COMPLETED",
    "CAMERA", "CALL_PHONE", "MODIFY_AUDIO_SETTINGS", "ACCESS_NOTIFICATION_POLICY",
}


def verify(path: Path) -> None:
    manifest = ET.parse(path).getroot()
    app = manifest.find("application")
    if app is None:
        raise ValueError("Application declaration is missing")
    for name, expected in (("allowBackup", "false"), ("usesCleartextTraffic", "false")):
        if app.get(ANDROID + name) != expected:
            raise ValueError(f"Release {name} must be {expected}")
    if app.get(ANDROID + "debuggable") == "true" or app.get(ANDROID + "networkSecurityConfig"):
        raise ValueError("Release includes debugging or a debug network configuration")
    sdk = manifest.find("uses-sdk")
    if sdk is None or int(sdk.get(ANDROID + "targetSdkVersion", "0")) < 36:
        raise ValueError("Release target SDK must be at least 36")
    for permission in manifest.findall("uses-permission"):
        name = permission.get(ANDROID + "name", "")
        if name == "com.premraj.safeshake.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION":
            continue
        if name not in {"android.permission." + value for value in ALLOWED}:
            raise ValueError(f"Unexpected permission: {name}")
    monitor = next((service for service in app.findall("service")
                    if service.get(ANDROID + "name") == "com.premraj.safeshake.service.SafetyMonitoringService"), None)
    if monitor is None or monitor.get(ANDROID + "exported") != "false":
        raise ValueError("The monitoring service must remain private")
    if set(monitor.get(ANDROID + "foregroundServiceType", "").split("|")) != {"specialUse", "location", "microphone", "camera"}:
        raise ValueError("Unexpected monitoring foreground-service types")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", nargs="?", type=Path,
                        default=ROOT / "app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml")
    args = parser.parse_args()
    try:
        verify(args.manifest)
    except (OSError, ET.ParseError, ValueError) as error:
        print(f"VERDICT: FAIL -- {error}", file=sys.stderr)
        sys.exit(1)
    print("VERDICT: PASS -- release manifest permissions, service isolation, backup and network policy")
