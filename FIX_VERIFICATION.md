# SafeShake fixes since the 0.11.0 Redmi audit

**Packaged in 0.12.0.** The Android 13 Redmi Note 11 was updated in place from 0.11.0 to build 13. See the [build and device test record](release/SafeShake-0.12.0-NOTES.md) for results after installation. The sections below describe the original pre-installation checks.

## Redmi priorities

**SMS.** The phone reported telephony support, a working SMS service registration, an enabled SMS capability resource, SMS permission and default SMS subscription 1. Its separate messaging feature flag was false. The updated Home, setup test and dispatcher share the same check. They accept the messaging feature or a legacy telephony device that reports SMS capability. A missing permission, missing SMS capability or ambiguous SIM still blocks submission. Android can still reject a request, which the dispatcher reports. See [SMS readiness](app/src/main/java/com/premraj/safeshake/emergency/SmsReadiness.kt) and [Android's SMS API](https://developer.android.com/reference/android/telephony/SmsManager).

**Shakes.** The old detector rejected legitimate fast return strokes. A complete opposite stroke followed by an aligned new outward stroke can now qualify at 140 ms. Unpaired impacts keep the 220 ms minimum. Zero-only streams no longer keep the sensor watchdog alive. A stationary phone can legitimately report the same nonzero gravity vector, so seeing samples alone does not prove that motion is recognized.

| Full motion period | Earlier two shakes / five shakes | Revised two shakes / five shakes |
|---|---|---|
| 160, 180 or 200 ms | 0/35 and 0/35 each | 35/35 and 35/35 each |
| 220 ms | 25/35 and 15/35 | 35/35 and 35/35 |
| 240 ms | 34/35 and 35/35 | 35/35 and 35/35 |
| Other tested intervals from 260 to 950 ms | 35/35 and 35/35 | 35/35 and 35/35 |
| 1,100 ms | Neither triggered | Neither triggered, as expected with the one-second idle reset |

These are deterministic simulations. The [previous sweep](.validation/deep-cadence.log) and [new sweep](.validation/fix-cadence.log) used the same detector harness. A second [Redmi baseline check](.validation/fix-redmi-motion.log) observed no peaks or full strokes in 50 recent background accelerometer samples. Adding simulated motion across three axes at the app's requested 50 Hz passed all 540 examples. No raw phone motion trace was saved. These results cannot establish physical reliability, pocket false positives or battery endurance.

## Feature checks

| Area | Changed or checked | Still requires a device or live service |
|---|---|---|
| Setup, Home and Settings | Home waits for sensor readings, checks permissions, phone location and prepared services, and identifies missing WhatsApp recipients. Setup permissions can be retried. Sensitive setup and practice close during an SOS. | Recheck permission denials, MIUI battery restrictions and display layout after installation. |
| Flashlight and practice | The Test controller only releases a torch it switched on. Diagnostics separate light peaks from complete SOS motions and keep counters after Stop. Partial fifth shakes, vibration and single impacts have regression tests. | Verify the rear LED with the app visible and with a locked screen. |
| Monitoring and restart | Two hours remains the default on non-wake-up sensors. While disarmed, **Settings → Monitor beyond 2 hours** opts into renewal of the timed wake lock. This increases battery use. A sensor timeout no longer cancels the countdown or active SOS. | Verify long runs, stop notifications and power use. Android can kill the process. Re-arm manually after termination or reboot. |
| Countdown, Cancel and I'm safe | Policy tests cover expiry while active, cancellation, check-ins and recipient changes. Activation still follows five complete shakes and a five-second countdown. | Verify actions from the actual Redmi lock screen. |
| Contacts and calls | The first valid contact is primary. Invalid rows cannot become primary. Calling another contact no longer reports calling the primary. New contacts and primary changes are blocked during SOS. Local removal remains possible if the Direct pairing store fails. | Confirm picker, default calling SIM and actual connection with an agreed test contact. |
| SMS and GPS follow-up | An update waits for submission of the initial requests without waiting up to 20 seconds for their carrier callbacks. At most one useful update is requested. Removed, changed and newly added recipients are excluded from subsequent texts. | Verify carrier receipt, timing, charges and check-in. The phone's result is not a recipient receipt. |
| Location and live link | GPS gets time to improve a fast network fix. A worse or older fix cannot replace the original SMS pin. Stale point rejection no longer closes the live session. Live status checks the returned timestamp. Local session, acknowledgement and closure checks passed. | Physical GPS accuracy and live tracking on a deployed HTTPS server. |
| Camera and Saved photos | New photos store coordinates in encrypted metadata. **View on map** and the manual WhatsApp caption use those coordinates. Address formatting can use individual geocoder fields. Turning the clock back no longer causes immediate deletion. | Camera availability during a call, real geocoder results, and map app opening. No satellite thumbnail is embedded. No extra map provider receives coordinates automatically. |
| Recording and audio backup | Recording starts without waiting for the sharing server. Each completed clip can use the original session if it becomes ready during recording. An unavailable session leaves a local clip. Local HTTP media checks passed. | Verify audible recordings, playback, microphone conflicts during calls and real uploads. |
| Quiet mode, alarms, strobe and vibration | Home checks Do Not Disturb access. Startup defaults for siren and strobe are off. Restoration policy tests passed. | Verify every sound stream and restoration on the phone. Protected audio may remain audible. |
| Manual WhatsApp and Business | Both targets remain supported. Direct invitations now use the same app chooser. Contact consent requires a valid international number. | Hand-off into either installed app and manual Send. |
| Automatic WhatsApp | A disallowed contact no longer blocks other eligible contacts. Sender mode must match at submission. The experimental relay reached the login prompt in a clean anonymous browser session. The check stopped before pairing. | Update the Android client and backend together. Configure hosting, an authorized sender and agreed recipients. Actual GPS and JPEG delivery remains unverified. |
| Direct browser alerts | Mixed lists skip unpaired contacts. New sends recheck active SOS ownership, pending closure and revocation. Contact removal queues revocation across known origins. | Actual push receipt and revocation on paired browsers. |
| Media retries and privacy | Photo uploads require the same active SOS. Deletion can retry after it ends until expiry. Bundled and publication policy drafts match. | Production operator, privacy URL, release signing and deployment remain outside this source check. |

## Verification evidence

| Check | Result |
|---|---|
| [Android JVM tests and lint](.validation/fix-final.log) | 127 passed, zero failed or skipped. Lint found 0 errors and 14 warnings. |
| [Backend tests](.validation/fix-all-backend.log) | 102 passed, including mixed recipients, mode changes and duplicate submissions. |
| [Relay tests](.validation/fix-all-relay.log) | 22 passed. Test clients simulated delivery. |
| [Local HTTP check](.validation/fix-http.log) | Session, photo and audio operations passed, including deletion and rejected re-upload. |
| [Unlinked startup](.validation/fix-relay-probe.log) | Reached the login prompt. No QR was saved or published by the check. No account was linked. |
| Android instrumentation | 46 tests compiled only. Running the changed code needs a future APK and test APK. Earlier emulator results apply to the previous snapshot. |

The [machine-readable summary](.validation/fix-verification.json) records 251 passing automated tests. Extra motion and HTTP exercises are separate. See the [user guide](USER_GUIDE.md), [server and sender setup](AUTOMATIC_WHATSAPP.md) and [device test matrix](play-store/DEVICE_TEST_MATRIX.md). Do not rely on this installation as the only emergency route.
