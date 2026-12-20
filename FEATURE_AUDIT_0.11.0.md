# SafeShake 0.11.0 feature audit

**Verdict — incomplete emergency delivery on the Redmi Note 11.** SafeShake blocks SMS on this handset. Automatic WhatsApp, live links and remote media sharing are unconfigured. The physical phone had no monitoring service running during the checks. The app should not be relied on as the only way to get help.

This audit covers the distributed debug APK, version code 12. The Redmi ran Android 13. All active SOS exercises used an isolated Android 16 emulator with synthetic sensor input and GPS, no saved recipients, calls and SMS off, and no external sharing. No emergency was triggered on the Redmi. No private photo, message or contact number was retrieved from it. No app or server behavior changed.

## What worked and what still needs verification

I opened all five tabs on the emulator. After unlocking I selected **I'm safe**, verified that Home returned to armed mode, disarmed, opened **Saved → GPS photos → View**, and completed a separate safe rehearsal through the simulated active and safe states. The [saved virtual-camera image](.validation/deep-virtual-camera.png) shows date, time, UTC offset, coordinates, fix age, accuracy, altitude, bearing and Plus Code. The emulator GPS service reported the same coordinates as the stamp, although they differed from the emulator console's requested test point. This verifies the display of the provider value only. There was no resolved street address or map thumbnail. No physical location or real photo was used.

| Feature | Result | Evidence and limits |
|---|---|---|
| Installation and setup | Passed with caveats | The Redmi runs 0.11.0. Camera, microphone, precise location, notifications, calling and SMS permissions were granted. Location was on. Setup selections persist separately from grants. DND access needs its own check. |
| Arm, monitoring and disarm | Passed on emulator, inactive on Redmi at inspection | Foreground service creation and disarm passed. No running SafeShake service was listed on repeated Redmi checks. The phone recorded two low-memory exits, with no evidence linking them to a particular gesture or version. |
| Lock screen and battery | Partial | The Redmi exposes a non-wake-up accelerometer. This triggers the two-hour fallback. Process death, reboot and force-stop require manual re-arming. The timeout can also interrupt an ongoing SOS. |
| Two-shake flashlight | Passed at moderate speed on emulator | The PIN-locked emulator logged the torch turning on and off with two pairs at about 480 ms per cycle. The user previously reported the flashlight button worked on the Redmi. Physical gestures remain unverified. |
| Five-shake SOS | Passed at moderate speed, failed at fast speed | Five 480 ms cycles on the locked emulator produced the five-second countdown and active SOS. Both detectors missed the fast sequences described below. |
| Test and diagnostics | Partial | Test uses the shared detector. Its movement counter counts flashlight peaks. It does not show completed SOS motions individually. Stopping clears counts. A flat stream of finite sensor values can still be marked as receiving. |
| Cancel and safe check-in | Partial | Automated countdown cancellation prevented recording. Local server tests covered acknowledgement and safe/stop closure. Real check-in SMS is blocked by the same Redmi SMS check. Stopping does not hang up a call already requested. |
| Trusted contacts | Passed core tests | Add, validation, duplicate rejection, capacity, primary selection and old-contact WhatsApp consent were tested. One contact was present on the Redmi. The Android contacts picker and a live recipient handoff remain unverified. |
| Manual and automatic calling | Unverified on Redmi | Enabled with permission and a saved contact. Tests cover invalid input and missing permission. No call was placed. The UI reports a request, not a confirmed connection. The manual result always says primary, even for a different contact. |
| SOS SMS, test SMS, GPS update and safe SMS | **Blocked on Redmi** | General telephony returned true, messaging feature returned false, default SMS subscription was 1. Both readiness and dispatch require that missing feature. The default SIM and permission alone cannot resolve it. |
| GPS and map links | Partial | The emulator reported a simulated fix with about 5 m accuracy during locked SOS. Formatting, missing GPS and freshness have tests. Real indoor GPS, reverse geocoding, message receipt and map opening remain unverified. |
| Quiet mode and recovery | Partial | Selected on Redmi. Emulator tests passed for switching quiet mode, muting and restoring media and clearing the recovery record. Alarm, ringtone, notification, accessibility and in-call sound were not individually verified on Redmi. |
| Siren, strobe and vibration | Unverified on hardware | Siren and strobe were off on the Redmi. Quiet mode suppresses both. No physical sound, vibration or strobe test was run. |
| GPS camera | Passed on virtual camera | The PIN-locked emulator saved one photo with a location available, while still asleep. Stamp decoding, missing GPS, unprepared camera and encrypted storage passed tests. Redmi camera availability while locked or calling is unknown. Capture waits for a location attempt, not call completion. |
| Audio recording and playback | Partial | Enabled on Redmi. Background SOS produced a decodable AAC clip in the emulator test. Playback copies, damaged files, cleanup and deletion were tested. Actual voice intelligibility during a phone call was not tested. |
| Saved media and privacy | Partial | Encrypted storage and cleanup tests passed. Local photo retention has a clock rollback defect. Privacy policy opened offline. A downloaded or shared copy cannot be recalled. |
| Live tracking and acknowledgements | Local tests passed, unavailable on Redmi | No server configured. Local tests created, updated, acknowledged and closed sessions, including recovery after interruption. No public server or cross-device live session was verified. |
| Photo and audio backup | Local tests passed, disabled on Redmi | Local HTTP tests covered upload, read, list, delete and blocked re-upload. Audio retry tests passed. Remote media delivery and long offline gaps remain unverified. |
| Regular WhatsApp and WhatsApp Business sharing | Partial | Both package targets, direct chat URLs and scoped photo permissions passed Android tests. Only Business was detected on this phone. Manual sharing requires Send. Neither mobile app received a real message. |
| Automatic WhatsApp GPS and JPEG | **Unavailable** | No active server, no opted-in contact, no active sender. The last live linked-account setup timed out before QR. The 18 relay tests used simulated dependencies. Neither a successful pairing nor delivery has been established. |
| SafeShake Direct browser alerts | Local tests only | Registration, pairing, retry, revocation and deletion logic have tests. No live push was sent. A mixed paired/unpaired contact list can block delivery. |
| Release readiness | Development build | The APK checksum matches the delivered artifact. Lint reported zero errors and 14 warnings. Production signing, public privacy URL and deployed services were not certified. |

## Reproduced gesture limits

The extra [cadence test](.validation/Cadence.java) used the compiled detector, Normal sensitivity, 10 m/s² sinusoidal lateral acceleration and 25, 50 and 100 Hz sampling. Each row combines 35 sampling offsets per gesture. These are deterministic cases, not a measured success rate for a person shaking a phone.

| Time per complete out-and-back motion | Two-shake light | Five-shake SOS |
|---|---:|---:|
| 160, 180 or 200 ms | 0/35 each | 0/35 each |
| 220 ms | 25/35 | 15/35 |
| 240 ms | 34/35 | 35/35 |
| 260, 300, 340, 400, 450, 500, 600, 720, 850 or 950 ms | 35/35 each | 35/35 each |
| 1,100 ms | 0/35 | 0/35 |

Use **Test → Start test** while disarmed for safe practice. Try complete back-and-forth movements around 0.4–0.6 seconds each. Pause for more than a second after two. For five, keep the movements continuous. Do not practice five shakes while armed with real contacts. Changing sensitivity changes the force threshold, not the 220 ms minimum spacing.

The initial slow emulator input run delivered cycles several seconds apart and correctly produced no SOS. The repeat used the emulator console at measured 480–482 ms intervals. The [locked run log](.validation/deep-lockedconsole.log) shows the secure keyguard, sleeping display, torch transitions, countdown, active state, location and saved photo count.

## Fix order and acceptance checks

The Redmi SMS flag and the synthetic gesture failures were reproduced. The remaining issues below come from source review unless otherwise indicated. Android paths are relative to [the app package](app/src/main/java/com/premraj/safeshake/).

1. **Restore SMS compatibility.** `ui/PhoneChecks.kt:104–110` and `emergency/EmergencyAlertDispatcher.kt:34–36` reject a missing `android.hardware.telephony.messaging` feature. The Redmi reports general telephony but lacks this flag. Older Android versions can also lack the flag. Use a shared, version-aware capability check, retain permission and SIM checks, and handle platform failures. Verify the same result in Home, the confirmed setup test, initial SMS, follow-up and safe check-in. Test carrier receipt only with an agreed recipient.
2. **Keep an emergency running through monitoring expiry.** `service/SafetyMonitoringService.kt:266–269,315–320,380–395,600–618` calls the stop path that cancels the countdown, capture and live session. The sensor failure path at lines 147–158 already treats active emergencies differently. Test expiry mid-countdown, mid-capture and while an upload is pending. Require a clear warning when idle monitoring ends.
3. **Retest quick movements and silent sensors.** `sensor/ShakeDetector.kt:96–105,152` consumes crossings within 220 ms. `sensor/GestureBurstInterpreter.kt:22–24,66–70` resets after a long gap. Separate the two gesture counters in Test, show when readings are missing or flat, and check ordinary walking and accidental impacts before tuning. Home currently says armed before the first reading. A torch observer in `ui/SafeShakeApp.kt:675,718–722` can turn off a torch it did not switch on when leaving Test.
4. **Keep recipients consistent.** `service/SafetyMonitoringService.kt:499,531–538,623–625` retains the original list for a GPS update but reads a new list for safe SMS. Contacts remain editable during SOS. Exclude removed contacts before each new send and avoid adding new recipients mid-session. Test edits while the initial SMS is awaiting a callback, which can take 20 seconds.
5. **Isolate recipient failures.** `sharing/WhatsAppGateway.kt:104–115` batches everyone. `backend/src/whatsapp.mjs:120–126` rejects the whole batch if one recipient is missing from the allowlist. Direct similarly queues all saved IDs at service lines 552 and 587, while `backend/src/direct.mjs:229–234` rejects any unpaired ID. Validate each recipient separately without weakening the server checks. Demonstrate that eligible contacts still receive a single alert when another contact is ineligible.
6. **Make readiness accurate.** `ui/SafeShakeApp.kt:289,355–361` can show enabled location without device GPS, quiet mode without policy access, and WhatsApp without an opted-in contact. Show prepared, unavailable and unverified states. Correct the Business-only instructions in `ui/FirstRunSetup.kt:109` and `ui/EmergencySetup.kt:52`. The optional Direct invitation at `ui/DirectAlertsSetup.kt:133–134` defaults to regular WhatsApp even when only Business is installed.
7. **Protect GPS quality.** `core/EmergencyLocationManager.kt:37–55` accepts the first usable provider. `emergency/SosLocationUpdatePolicy.kt:10–11` accepts any changed coordinates, even if older or less accurate. Test out-of-order fixes and loss of GPS. `tracking/LiveTrackingController.kt:62–85` may report an update for a skipped fix and closes the session on HTTP 400. Test expiry of a stale point in transit without losing subsequent updates.
8. **Protect media and cancellation.** `photo/PhotoPolicy.kt:31` and `photo/PhotoVault.kt:135–146` can discard a recent photo after the system clock moves backwards. The audio backup request at service lines 519–520 can lose backup for the recording if local session preparation exceeds a second. `sharing/PhotoTransferWorker.kt:77,176` stops queued uploads when local SOS ownership ends, while the settings imply retries until expiry. Clarify the actual consent boundary. `sharing/DirectAlertWorker.kt:27–35,77–81` checks stored active state without the live ownership and pending-stop checks used by WhatsApp. Test a delayed Direct send racing with Stop and process death.

## Evidence and remaining release checks

| Check | Outcome |
|---|---|
| [Android unit tests and lint](.validation/deep-android.log) | 104 unit tests passed. [Lint](app/build/reports/lint-results-debug.txt) reported 0 errors, 14 warnings. |
| [Android instrumentation](.validation/deep-instrumentation.log) | 45 tests passed on the emulator against the distributed APK. |
| [Backend](.validation/deep-backend.log) | 99 tests passed. A separate local HTTP smoke run also passed for session, photo and audio operations. |
| [WhatsApp relay](.validation/deep-relay.log) | 18 tests passed. Real sender activation remains blocked. |
| [Extra detector sweep](.validation/deep-cadence.log) | 16 cadences, 35 sample offsets per cadence per gesture. Includes failures. |

The **266 passing automated tests** exclude the additional gesture sweep and manual checks. They do not certify emergency delivery. A final device acceptance run still needs physical shaking on the Redmi while open and PIN-locked, quiet-mode restoration across sound streams, real camera and microphone operation during a call, and a consenting recipient who can confirm the initial text, map, follow-up, photo and check-in. WhatsApp also needs a working server, a linked or configured sender, contact opt-in and a matching allowed number. No live alert was sent during this audit.
