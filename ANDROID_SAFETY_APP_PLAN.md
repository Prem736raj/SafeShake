> Historical design/validation record. For the current implementation and evidence, see [README.md](README.md) and [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

# Android Personal Safety App — Product & Engineering Plan

Status: **Phases 0–5 implemented locally. Phase 6 adds local reliability improvements, privacy/release documentation and APK/AAB preparation. Public hosting, physical-device/carrier/battery acceptance, signing and Play review gates remain open.**

Date: 4 October 2026

## 1. Product idea

Build an Android personal-safety utility that can be **armed before the user goes out** and can react to physical phone gestures even when the screen is off or the phone is locked.

The core value is fast access to useful safety actions without navigating through the phone UI during a stressful situation.

Working product direction:

- **Double shake** → toggle flashlight ON/OFF.
- **Emergency shake pattern** → trigger an SOS workflow.
- SOS can share the user's current/live location with trusted contacts.
- SOS can notify trusted contacts by SMS and optionally initiate a call.
- SOS can start a visible emergency recording flow where Android permits it.
- User can optionally enable siren, flashlight strobe, vibration feedback, and periodic location updates.
- Everything should work with the smallest set of permissions possible and remain suitable for Google Play review.

The app should be positioned as a **personal safety / emergency assistance tool**, not as a surveillance or hidden-recording app.

## 2. Important Android reality

Android 9+ does not continuously deliver accelerometer/gyroscope events to a normal background app. Shake detection therefore needs to run while an explicit **Safety Mode foreground service** is active.

The intended UX is:

1. User opens the app.
2. User taps **Arm Safety Mode**.
3. Android shows a persistent, clear notification such as `Safety Mode armed`.
4. The foreground service listens to accelerometer events.
5. User may lock the phone and put it in a pocket/bag.
6. Shake gestures can now be detected while the service remains armed.
7. User can disarm it from the app or the persistent notification.

This gives the app a reliable and reviewable reason for long-running foreground work.

For Android 14+ the monitoring service will likely require the `specialUse` foreground-service type with a clear Play Console declaration explaining that it provides user-initiated physical-safety gesture monitoring. This must be validated during implementation and Play review preparation.

## 3. Proposed gesture model

### Flashlight gesture

**2 deliberate shakes within a short window** → toggle flashlight.

Requirements:

- Detect direction/magnitude, not every tiny movement.
- Add a cooldown after successful detection.
- Ignore normal walking/running movement as much as possible.
- Give short vibration feedback after successful toggle.
- Allow sensitivity adjustment: Low / Normal / High.
- Allow user to disable this gesture independently.

### SOS gesture

Use a gesture that is difficult to trigger accidentally.

Recommended default: **5 deliberate shakes within ~3 seconds**.

Reason: double shake is already reserved for the flashlight and an SOS must have a much lower false-positive rate.

SOS sequence:

1. Detect SOS pattern.
2. Vibrate strongly to confirm recognition.
3. Start a short configurable countdown, default 5 seconds.
4. Show a high-priority notification with **Cancel SOS**.
5. If not cancelled, start the emergency workflow.

Settings can later offer 4-shake / 5-shake / custom sensitivity options, but the MVP should have one safe default.

## 4. Emergency workflow

When SOS fires, the orchestrator should execute independent actions so one failure does not stop the others.

### Priority 1 — obtain location

- Get the best available current location.
- Keep a live-location session running during an active emergency if the user enabled it.
- Generate a shareable maps link.
- If GPS is temporarily unavailable, fall back to the most recent sufficiently fresh location and continue retrying.

### Priority 2 — alert trusted contacts

Initial message example:

> EMERGENCY ALERT: I triggered my safety alert. My location: [maps link]. This is an automated message from my safety app.

For live tracking, include a secure session link that contacts can open in a browser.

The emergency contact list should come from the Android system contact picker or manual entry so the app does not need broad contacts access.

### Priority 3 — call

Offer an emergency-call action for one configured primary contact.

Implementation must follow the Android version's call/background-launch rules. If fully automatic calling is not permitted/reliable on a device, surface a prominent call action from the emergency notification.

The app must never silently call arbitrary numbers.

### Priority 4 — local evidence recording

Audio recording is useful, but Android treats microphone access as a while-in-use sensitive permission. Android 14+ restricts creating microphone foreground services while an app is already in the background.

Therefore recording will be designed as an explicitly enabled **Armed Recording capability** associated with Safety Mode, with clear permission/disclosure and a visible Android indicator/notification.

MVP target:

- Start/continue audio capture during SOS only when the OS permission/service state supports it reliably.
- Store recordings locally first.
- Encrypt sensitive metadata at rest where practical.
- Upload only when the user has enabled secure emergency backup.
- Retry uploads with WorkManager when connectivity returns.

No hidden/covert recording behavior should be used.

### Camera/photo/video

Android's modern background camera restrictions are stronger than the flashlight restrictions. A shake received while the phone is locked/backgrounded cannot simply launch a new camera foreground service on every modern device.

Therefore automatic background camera capture is **not an MVP promise**.

Phase 2 can test a user-visible camera emergency mode across Android 12–17. It will ship only if it is reliable and Play-compliant. The core safety flow must never depend on camera capture.

## 5. MVP feature set

The first Play Store candidate should focus on reliability:

1. Onboarding explaining how Safety Mode works.
2. Add 1–5 trusted contacts.
3. Contact selection through Android picker/manual phone number.
4. Arm / Disarm Safety Mode.
5. Persistent `Safety Mode armed` notification.
6. Accelerometer-based shake engine.
7. Double-shake flashlight toggle.
8. Five-shake SOS trigger.
9. SOS countdown + cancel action.
10. Current location acquisition.
11. Emergency SMS with maps location link, subject to Google Play restricted-permission approval.
12. Emergency call action.
13. Optional siren.
14. Optional flashlight strobe during SOS.
15. Local emergency event history.
16. Battery / service status screen.
17. Test Mode so users can verify gestures without contacting anyone.
18. Clear privacy policy + permission explanations.

## 6. Phase 2 features

- Live location sharing through a browser link.
- Secure emergency session backend.
- Periodic location updates while SOS is active.
- Audio recording during SOS where the armed foreground-service state supports it.
- Encrypted cloud backup of an emergency recording, opt-in only.
- `I'm Safe` action that stops tracking/recording and notifies trusted contacts.
- Guardian acknowledgement: contact can mark `I saw this alert`.
- Low-battery warning while Safety Mode is armed.
- Offline queue: save emergency event and transmit when connectivity returns.
- Optional fake-call screen that is clearly user-triggered and local.
- Home-screen / lock-screen notification actions for arm, disarm and test.

## 7. Phase 3 ideas

Only after the core app proves reliable:

- Device-to-device guardian companion experience.
- Safe journey timer: alert contacts if user does not check in before a deadline.
- Scheduled safety sessions, e.g. `Arm for next 90 minutes`.
- Optional geofenced check-ins.
- Wear OS trigger/support.
- Bluetooth emergency button integration.
- Emergency profile containing user-selected medical/contact information.
- Camera capture if Android/Play policy allows a reliable, visible flow.

## 8. Features deliberately excluded from the first release

These add high policy, reliability or privacy risk and should not block launch:

- Secret camera recording.
- Secret microphone recording.
- Reading SMS history.
- Reading call logs.
- Broad contact-book harvesting.
- Accessibility Service merely to bypass background restrictions.
- Continuous location tracking when Safety Mode is not active.
- Always-on cloud audio/video streaming.
- Any feature marketed as guaranteed police/emergency-service dispatch.

## 9. Android technical stack

### Core

- Kotlin
- Jetpack Compose
- Material 3
- Coroutines + Flow
- AndroidX Lifecycle
- Hilt for dependency injection if module size justifies it
- Room for emergency event history / queued records
- DataStore for user preferences
- WorkManager for retryable uploads/network work
- Fused Location Provider for location
- Android SensorManager for accelerometer input
- CameraManager torch API for flashlight
- MediaRecorder / modern supported audio stack for recording phase

### SDK targets

- `targetSdk`: **36 (Android 16) or higher** for a new Google Play submission in October 2026.
- Proposed `minSdk`: **26** unless testing shows a compelling reason to support older devices.

Supporting API 26+ keeps the compatibility surface manageable while still covering many active Android devices.

## 10. Suggested module/package structure

```text
app/
  core/
    permissions/
    notification/
    location/
    security/
    util/
  data/
    contacts/
    emergency/
    settings/
    tracking/
  feature/
    onboarding/
    home/
    safety_mode/
    contacts/
    sos/
    history/
    settings/
  service/
    SafetyMonitoringService
    EmergencySessionService
  sensor/
    ShakeDetector
    ShakeClassifier
  emergency/
    SosOrchestrator
    AlertDispatcher
    LocationSessionManager
```

Keep the first implementation simpler than a large Clean Architecture template. Add abstraction only where it improves testing or isolates Android APIs.

## 11. Core state model

```text
DISARMED
   |
   | user taps Arm
   v
ARMED
   | \
   |  \ double shake -> FLASHLIGHT_TOGGLE -> ARMED
   |
   \---- 5 shakes -> SOS_COUNTDOWN
                       |      \
                       |       \ cancel -> ARMED
                       v
                    SOS_ACTIVE
                       |
                       | I'm Safe / Stop
                       v
                     ARMED

ARMED -> user disarms -> DISARMED
```

The service and UI should derive from the same state source so the app never shows `armed` when monitoring is actually dead.

## 12. Shake-detection approach

Do not implement shake detection using a single fixed acceleration threshold alone; that will false-trigger while running, on a bike, or while dropping the phone onto a bed.

Initial algorithm:

1. Read accelerometer x/y/z values.
2. Remove or compensate for gravity.
3. Compute acceleration magnitude.
4. Detect a strong peak above the calibrated threshold.
5. Require a minimum spacing between peaks.
6. Count peaks within a sliding time window.
7. Reject impossible/noisy patterns.
8. Apply cooldown after a recognized gesture.
9. Tune values with real-device recordings from pocket, hand, walking and running scenarios.

Later improvement: lightweight gesture classifier trained from collected labelled samples, only if threshold-based detection is insufficient.

The model/algorithm should run entirely on-device.

## 13. Permission strategy

Request permissions progressively, only when the related feature is enabled.

Likely permissions/APIs:

| Capability | Permission / mechanism | Strategy |
|---|---|---|
| Foreground monitoring | `FOREGROUND_SERVICE`, likely `FOREGROUND_SERVICE_SPECIAL_USE` | Only while user has armed Safety Mode |
| Notifications | `POST_NOTIFICATIONS` where required | Needed for clear armed/SOS status |
| Current location | `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Explain before request |
| Background/live location | `ACCESS_BACKGROUND_LOCATION` if truly required | Request only for live SOS tracking and submit Play declaration |
| SMS alert | `SEND_SMS` | Physical-safety/emergency-alert use is a documented Google Play exception, but requires declaration/review |
| Phone call | `CALL_PHONE` if direct calling is implemented | Prefer user-configured single emergency contact |
| Microphone | `RECORD_AUDIO`, microphone FGS type | Only for explicitly enabled emergency recording |
| Camera | `CAMERA`, camera FGS type | Phase 2 only if reliable under modern background restrictions |
| Contacts | Android contact picker | Avoid broad `READ_CONTACTS` |

Avoid requesting SMS read permissions, call-log permissions, storage permissions, or broad contacts access.

## 14. Google Play constraints we must design around

As of 4 October 2026:

- New Google Play apps and app updates must target **Android 16 / API 36 or higher** from 31 August 2026.
- Background location must be central to core functionality, clearly disclosed, and may require a Play Console permission declaration and demonstration video.
- Foreground service types must be declared correctly for Android 14+ and are reviewed by Google Play.
- A `specialUse` FGS requires a manifest explanation of the exact use case.
- Google Play documents **physical safety / emergency SMS alerts** as an exception where `SEND_SMS` can be eligible, subject to review/approval.
- Android 14+ strongly restricts creating camera/microphone/location foreground services from an already-backgrounded app because those resources use while-in-use permissions.
- A foreground service started from a visible user action can continue appropriate work in the background, which is why the product has an explicit `Arm Safety Mode` step.
- Google Play is introducing tighter contacts-permission rules from 27 January 2027; using the system contact picker from day one avoids unnecessary broad contact access.

## 15. Play Store approval strategy

The listing, screenshots, in-app disclosures and implementation must tell the same story:

> The user deliberately arms a personal-safety monitoring mode. While armed, the app runs a visible foreground notification so shake gestures can activate flashlight or a user-configured emergency alert.

Before production submission we will prepare:

- In-app privacy policy link.
- Public privacy policy URL.
- Data Safety form mapping.
- Background location declaration if live tracking uses it.
- Foreground Service declaration.
- `SEND_SMS` permission declaration if we ship automatic emergency SMS.
- Demo video showing why each sensitive permission is required.
- Screenshots showing armed state and active SOS state.
- Clear user controls to stop Safety Mode and stop an active emergency session.

## 16. Privacy and security design

Safety data is highly sensitive. Default behavior should minimize collection.

- Emergency contacts stay on-device unless backend sharing is required.
- Location is collected only for a requested safety feature.
- No advertising SDK gets location, contacts, audio or emergency-event data.
- No recordings are uploaded unless the user enabled backup/sharing.
- Use HTTPS/TLS for network communication.
- Use cryptographically random, unguessable emergency-session tokens for live tracking links.
- Emergency live links should expire automatically.
- Provide manual delete for recordings/event history.
- If accounts are introduced, provide account deletion in-app and on the web as required by Play policy.
- Never expose private location in notification text visible on a locked screen by default.

## 17. Backend recommendation for live tracking

The flashlight/current-location SMS MVP can be built without a custom backend.

Live tracking requires a backend so trusted contacts can open one URL and see location updates.

Recommended lightweight architecture:

```text
Android App
   |
   | HTTPS + short-lived session token
   v
Emergency Session API
   |
   +---- latest location + timestamp
   +---- session status
   +---- guardian acknowledgement
   |
   v
Public emergency tracking page
```

Cloudflare Workers + D1/KV is a reasonable low-cost option for this product, but backend selection should happen after the local MVP is proven.

No login should be required merely to open an emergency tracking link. Security should come from an unguessable, expiring token and strict rate limits.

## 18. UI direction

The app should feel calm and trustworthy rather than dramatic.

Home screen hierarchy:

```text
Safety Mode
[ DISARMED / ARMED ]

[ Arm Safety Mode ]

Quick status
✓ Emergency contacts: 3
✓ Location: ready
✓ Notifications: ready
○ Emergency recording: off

[ Test gestures ]

Emergency setup
Trusted contacts
SOS actions
Gesture sensitivity
Privacy & data
```

When armed:

```text
SAFETY MODE ARMED
Shake monitoring is active

2 shakes  -> Flashlight
5 shakes  -> SOS

[ Disarm ]
```

Avoid clutter, maps on every screen, fear-based imagery, and excessive red. Reserve urgent styling for an actual SOS state.

## 19. Reliability requirements

This category cannot rely only on happy-path testing.

Before release test:

- Screen on / screen off.
- Phone locked.
- App in foreground / background / removed from Recents.
- Battery saver enabled.
- No internet.
- GPS disabled then enabled.
- SIM present / absent.
- Dual SIM.
- Permission denied / revoked.
- Device reboot.
- OEM battery killers (Samsung, Xiaomi, OnePlus, Vivo/Oppo/Realme, Pixel).
- Walking, running, riding in a vehicle and phone in bag/pocket.
- Camera already in use by another app.
- Flashlight already in use.
- Network loss during live tracking.
- SOS triggered multiple times rapidly.
- User cancels during countdown.

We should maintain a device/Android compatibility matrix for the exact capabilities that work under each OS version.

## 20. Development phases

### Phase 0 — foundation

- Create Android project.
- Package/application naming.
- Compose theme/design system.
- Navigation shell.
- DataStore settings.
- Permission coordinator.
- Notification channels.

### Phase 1 — shake + flashlight

- SafetyMonitoringService.
- Persistent armed notification.
- SensorManager integration.
- ShakeDetector.
- Double-shake torch toggle.
- Sensitivity + cooldown.
- Test Mode.
- Battery/restart behavior validation.

### Phase 2 — trusted contacts + SOS

- **Implemented 5 October 2026 — pending real-device validation.**
- Contact picker/manual number.
- Emergency contact model.
- Five-shake SOS trigger.
- Countdown/cancel flow.
- Siren/strobe options.
- Emergency notification state machine.

### Phase 3 — location + messaging

- **Implemented 7 October 2026. See PHASE_3.md for behavior, validation and device acceptance requirements.**
- Current location manager.
- Location freshness/fallback logic.
- Maps link generation.
- SMS alert implementation.
- SMS declaration-ready UX/documentation.
- Call action.

### Phase 4 — emergency sessions

- **Implemented locally 8 October 2026. See PHASE_4.md for configuration, privacy, recovery and validation. Public hosting remains to be configured.**
- Live location foreground flow.
- Backend API.
- Expiring tracking URL.
- Offline/retry queue.
- Guardian acknowledgement.
- `I'm Safe` ending flow.

### Phase 5 — recording

- **Implemented locally 8 October 2026. See PHASE_5.md for recording consent, storage/deletion, optional cloud backup and validation limits.**
- Microphone permission/disclosure.
- Prepare microphone foreground access at visible arming; capture only during SOS.
- Local recording.
- Secure optional upload.
- Storage lifecycle / deletion controls.
- Physical-device service and microphone validation across supported Android versions remains a release gate.

### Phase 6 — Play production hardening

- **Local hardening/release preparation implemented 8 October 2026. See PHASE_6.md and play-store/RELEASE_CHECKLIST.md. Production acceptance and Play submission are not complete.**
- Crash handling.
- Battery profiling.
- False-positive shake testing.
- Permission-denial UX.
- Privacy policy + Data Safety.
- Play permission declarations.
- Accessibility/readability pass.
- Internal/closed testing.
- Store listing assets.

## 21. MVP acceptance criteria

The first build should not be called complete until all of these are true:

- User can arm and disarm monitoring intentionally.
- The OS always shows that monitoring is active.
- Double shake toggles torch reliably on supported devices while screen is locked.
- Walking and ordinary phone movement do not frequently trigger it.
- Five-shake SOS has a clearly cancellable countdown.
- SOS can obtain a fresh/current location or explicitly show that it could not.
- At least one trusted-contact alert route works without opening the main app UI.
- Loss of one SOS action does not stop the remaining actions.
- No sensitive permission is requested before its feature is explained.
- Test Mode can verify the entire trigger flow without contacting real people.
- The app can recover gracefully after process/service interruption.

## 22. Decisions to lock before coding

Recommended defaults for the first implementation:

| Decision | Recommended choice |
|---|---|
| Working app name | **SafeShake** (placeholder; branding can change later) |
| Platform | Android only |
| UI | Kotlin + Jetpack Compose |
| Target SDK | API 36+ |
| Min SDK | API 26 |
| Flashlight trigger | 2 shakes |
| SOS trigger | 5 shakes |
| SOS countdown | 5 seconds |
| Monitoring | User-armed foreground service |
| Emergency contacts | Up to 5 |
| Contact access | System contact picker/manual entry |
| First alert | Location + SMS/call route |
| Live tracking | Phase 2/4 after core reliability |
| Microphone | Opt-in emergency feature after service-state validation |
| Camera | Later experimental/validated feature |
| Backend | None for initial local MVP; Cloudflare candidate for live tracking |

## 23. Current official references used for this plan

Android / Google Play documentation checked on 4 October 2026:

- Google Play target API requirements: https://support.google.com/googleplay/android-developer/answer/11926878
- Android sensor background restrictions: https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview
- Android foreground-service background-start restrictions: https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- Android foreground-service types: https://developer.android.com/develop/background-work/services/fgs/service-types
- Google Play foreground-service policy: https://support.google.com/googleplay/android-developer/answer/13392821
- Google Play background-location policy: https://support.google.com/googleplay/android-developer/answer/9799150
- Google Play SMS / Call Log permissions: https://support.google.com/googleplay/android-developer/answer/10208820
- Google Play sensitive-permission policy: https://support.google.com/googleplay/android-developer/answer/16558241

## 24. Build gate

**Approved by the user on 4 October 2026.**

Phase 0 + Phase 1 are implemented. Phase 2 now adds trusted-contact storage and phone picker/manual entry, five-shake SOS recognition, a five-second cancellation window, emergency notifications, local siren/strobe actions, active/cancelled SOS state, and in-app emergency controls.

Phase 3 adds opt-in location and SMS permissions, prepares location foreground access at visible arming, requests a bounded location fix during SOS, labels cached fixes, builds a Maps link, sends multipart SMS with sent-callback status and adds a primary-contact dialer action. See PHASE_3.md.

Phase 4 adds live SOS sharing, expiring private guardian links, a Cloudflare Worker/D1 backend, encrypted latest-fix and ending persistence, connection-loss retry, acknowledgement and the I'm safe flow. See PHASE_4.md.

Phase 5 adds separate default-off recording/backup settings, microphone preparation at visible arming, SOS-only AAC capture, authenticated local encryption, Audio playback/deletion, bounded storage and retention, retryable cloud backup/deletion, private R2 storage and guardian audio controls. See PHASE_5.md.

Phase 6 adds accurate hardware/notification diagnostics, notification-loss handling, shake valley gating, battery status, storage/action failure feedback, an offline privacy policy, local SOS-result deletion, accessibility switch labels, owner-supplied upload signing, a guarded Play build, release manifest verification, an unsigned AAB and the Play release/document/asset pack. See PHASE_6.md. Public hosting, physical phone/carrier/power acceptance, publisher/privacy details, signing and Play review are explicit remaining production gates.
