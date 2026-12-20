# SafeShake source verification

For the fixes since the 0.11.0 Redmi audit, see [current results](FIX_VERIFICATION.md). The following packaging and test records describe previous snapshots.

## Historical 0.11.0 packaging and tests

**Packaging update:** the user subsequently requested a new APK. `testDebugUnitTest lintDebug assembleDebug` passed; the 0.11.0/code12 development APK was signature/ZIP-alignment/privacy/version checked and copied to the connected Redmi's Downloads folder. Its SHA-256 on the phone matches the built file, and its signing certificate matches the installed0.8.0 app. No app was installed or real alert sent. [APK](release/SafeShake-0.11.0-debug.apk), [build notes](release/SafeShake-0.11.0-NOTES.md), [packaging evidence](.validation/update-0.11-apk-summary.json).

The physical device was read as Android13 with SafeShake0.8.0 and granted camera/location/SMS/call/notification permissions. The saved backend origin is blank and live sharing off. Relay linking-only setup was attempted using dedicated private storage and a Chrome159-compatible driver, but timed out before QR generation; no account is linked or automatic sending enabled. New setup-mode/QR cleanup tests passed17 checks before the final redacted-diagnostic addition; source checks below are historical and do not establish live delivery. Locked-phone SOS/photo/WhatsApp acceptance remains pending after installing the update and completing setup.

Version code **12**. The automatic gateway supports **official Cloud API** and an **experimental owner-linked WhatsApp account relay**. The relay uses the pinned established WhatsApp Web client library on a separate always-on private Node/Chrome host, with one-time owner QR linking before the emergency. No Business account/templates are required in that relay mode. It can submit GPS text/map/private live link and the separately opted-in stamped JPEG to agreed saved WhatsApp numbers without a mobile unlock/Send action during SOS. Recipients may use either WhatsApp app. It is unofficial, can break or cause account restrictions, and has not been linked or tested for real delivery.

Initial WhatsApp alerts now have encrypted durable retry state with original recipients, GPS snapshot, sender mode and two-hour expiry. Android 12+ work requests expedited scheduling with ordinary-work quota fallback. Sender readiness is checked before reservation; app, backend and relay recheck active SOS, consent, recipient selection, photo state and expiry before submitting. Safe/Stop, owner process death and transport changes cannot resume a new local WhatsApp submission. Unknown reserved sends are not blindly repeated. The relay has a fixed backend/recipient allowlist, separate authenticated server key and hash-only idempotency ledger. Its browser profile can retain account/chats/media; that is separate from the app's photo expiry and is disclosed in setup/policy.

Final validation: **104 JVM tests passed, 99 backend/browser tests passed, 12 relay tests passed**; **zero lint errors** (14 warnings: eight dependency notices, five KTX suggestions, one platform ExifInterface advisory). Android tests, including isolated encrypted queue/storage checks, **compiled only**. The gateway/relay interoperability scenario verifies backend reader/photo authorization with a **fake WhatsApp client**, not recipient receipt. Installed library Client/LocalAuth/MessageMedia entry points and constructor were checked without launching Chrome or linking. Patched pinned dependency overrides resolve the detected advisories; the relay audit reports **zero known vulnerabilities**. Their actual browser/account compatibility remains an acceptance item. The Cloudflare backend dry-run bundle passed without deployment.

Evidence: [.validation/handsfree-whatsapp-code-summary.json](.validation/handsfree-whatsapp-code-summary.json), [Android code checks](.validation/handsfree-whatsapp-code-checks.log), [backend tests](.validation/handsfree-whatsapp-backend-tests.log), [relay tests](.validation/handsfree-whatsapp-relay-tests.log), [relay audit](.validation/whatsapp-relay-audit.json), [backend dry run](.validation/handsfree-whatsapp-worker-dry-run.log). The final validator passed source freshness, privacy-draft sync, service/provider isolation and **unchanged APK/AAB hashes/timestamps**.

**No APK built, real account linked, operational key/QR generated, production deployment or real message submitted.** The owner still needs an always-on HTTPS relay/backend (or Cloud sender), linking, agreed allowlisted numbers, app permissions/consents and visibly armed camera/location access. Physical Redmi gestures, locked-camera behavior, network/OEM interruptions and actual recipient delivery remain unverified. No emergency reliability or universal locked-phone capture guarantee is claimed. Manual share controls are optional and are not part of this automatic flow.

Owner setup: [AUTOMATIC_WHATSAPP.md](AUTOMATIC_WHATSAPP.md), [relay guide](whatsapp-relay/README.md), [backend guide](backend/README.md), [feature guide](USER_GUIDE.md). The following sections preserve historical source evidence.

---

# Previous source: 0.10.0 WhatsApp apps and optional Direct alerts (historical)

Version code **11**. Regular WhatsApp and WhatsApp Business are explicit installed-app sharing targets, with a chooser when both are installed. Contact chat/location, active SOS link/text and Saved GPS-photo sharing use validated numbers, encoded links and scoped temporary photo read grants. They require the user's Send action in the selected app and never claim delivery merely because an app opened.

The automatic WhatsApp gateway addresses the saved opted-in phone number; the recipient may use either mobile app and needs no Business account/browser pairing. Only the sending side needs Business Platform credentials, approved templates and a deployed gateway. No silent consumer/mobile-app sending or locked-screen UI automation is implemented or claimed. The owner has not supplied the sender/server setup, so actual WhatsApp sending is not activated.

SafeShake Direct is also implemented as a separate **optional advanced browser channel**: per-install encrypted origin-bound sender credentials, ten-minute one-use invites, recipient opt-in/revocation, five contacts, deduplicated initial/photo-ready notifications, local stop/deletion/current-consent checks, encrypted retry/removal work, optional migration 0007 and bounded backend cleanup. It opens the existing two-hour live/photo page and does not send into WhatsApp. Its setup is under Live location & server → Advanced server setup → Optional browser alerts, not the main WhatsApp flow.

Final checks: **101 JVM tests passed**, **92 backend/browser tests passed**, **zero lint errors** (14 warnings: eight dependency notices, five KTX suggestions and one platform ExifInterface advisory). Android tests compiled successfully and were not executed. The backend dependency audit reports zero vulnerabilities and the local Cloudflare Worker dry-run bundle passed; neither is production delivery acceptance.

Code evidence: [.validation/direct-whatsapp-code-checks.log](.validation/direct-whatsapp-code-checks.log), [.validation/direct-whatsapp-backend-tests.log](.validation/direct-whatsapp-backend-tests.log) and [.validation/direct-whatsapp-code-summary.json](.validation/direct-whatsapp-code-summary.json). The final validator passed source freshness, manifest/provider isolation, privacy-draft synchronization and unchanged APK/AAB hashes/timestamps. The [intent security report](.validation/whatsapp-intent-security-report.md) records scoped app/URI changes. No real calls, SMS, WhatsApp or push notifications were sent, no deployment/operational keys were created, and no APK was packaged. Android device tests are compile-only; real Redmi, open/locked behavior, both installed WhatsApp apps and carrier/provider delivery still need acceptance testing. Existing packaged artifacts are historical.

Usage/setup: [DIRECT_ALERTS.md](DIRECT_ALERTS.md), [USER_GUIDE.md](USER_GUIDE.md), [SOS_PHOTO_SETUP.md](SOS_PHOTO_SETUP.md), [backend/README.md](backend/README.md). The following 0.9.0/older sections preserve earlier evidence only.

---

# Previous source: 0.9.0 SOS, GPS camera and WhatsApp integration (historical)

Version code **10**. Current code checks pass: **81 JVM tests, 55 backend tests, zero lint errors**, and Android test Kotlin compilation. Lint has 13 warnings: eight dependency-update notices, four KTX suggestions and one platform ExifInterface advisory. Android instrumentation was **compiled only**, not run for this source. No current UI/device/carrier acceptance is claimed.

The source includes the flashlight sensor fallback/diagnostics; revised five-full-chop recognition and waveform regressions; explicit SMS readiness/default-SIM help and separately confirmed setup SMS; initial SOS SMS independent of new GPS plus one useful GPS/link update; one opt-in encrypted GPS-stamped rear photo; a Saved photo/audio library; private photo upload/deletion/expiry; and an optional official WhatsApp Business gateway with approved text/image templates, recipient consent, allowlist, server-bound key and duplicate prevention. Upload/forwarding rechecks current consent and deletion state. Scheduled maintenance cleans local photo retention and temporary manual-share copies without starting capture.

Evidence: [.validation/sos-photo-code-checks.log](.validation/sos-photo-code-checks.log), [.validation/sos-photo-backend-tests.log](.validation/sos-photo-backend-tests.log), and the generated code summary in `.validation/sos-photo-code-summary.json`. Backend Meta requests are mocked; real loopback HTTP media tests do not prove a deployed service. No real SMS, calls, WhatsApp sends or production deployment were performed.

**No APK/AAB was built or replaced.** Existing packaged files are unchanged from the pre-fix baseline and do not contain 0.9.0. Physical Redmi Note 11 gesture/LED, open/locked camera, default/dual-SIM calls, actual recipient delivery, sound controls and OEM/battery behavior remain unverified. The owner has no Business account/sender yet; automatic WhatsApp cannot operate until account/templates/credentials, agreed contacts and an HTTPS deployment are configured. Public privacy URL, signing and store review remain owner-controlled release work.

See [SOS_PHOTO_SETUP.md](SOS_PHOTO_SETUP.md), [USER_GUIDE.md](USER_GUIDE.md) and [backend/README.md](backend/README.md) for use and account/server setup. The following sections preserve historical evidence only.

---

# Previous source: 0.8.1 flashlight correction (historical)

The user reported manual torch control working on a Redmi Note 11 (likely Android 13), while shaking failed both open and locked and Test detected no peaks. The focused source correction is described in [FLASHLIGHT_FIX.md](FLASHLIGHT_FIX.md). Its code checks pass: 49 JVM tests, no lint errors, and Android test Kotlin compilation. These do not replace physical Redmi validation. No APK is packaged after the latest instruction; existing APKs/AABs and Android runtime evidence below belong to earlier source, not this correction. Physical Redmi acceptance remains unverified.

---

# Previous 0.8.0 implementation and verification (historical)

Publisher: **realbon labs** • **realbonlabs@gmail.com**. Package `com.premraj.safeshake`, version code 8, minimum API 26, target API 36.

The previously delivered 0.8.0 source included the UI, gesture, permission and hands-free emergency changes. Its recorded local checks and optimized packaging passed at that time. Physical-phone and public-release acceptance remain separate. [USER_GUIDE.md](USER_GUIDE.md) describes every current feature and how to use it.

## Feature status

| Feature | Implemented behavior | Verification and limits |
|---|---|---|
| Visual interface | Native vector icons, large arm/SOS controls, 2/5-shake cards, four readiness tiles, concise text and expandable advanced details across five tabs | Five tabs and setup inspected; native vector controls, large text and corrected dark system bars observed |
| First-run setup | Select torch/call/SMS/GPS/quiet and optional audio; batch request selected dangerous permissions; separate Android DND settings; denied actions stay off; saved preferences reopen from Settings | No install-time grants or permission requests during real SOS; setup/permission/settings-return flow inspected on API 36 |
| Two-shake torch | Time-based gravity filter, consumed debounce crossings, dynamic camera lookup, hardware-state callback; explicit real torch test while disarmed | Waveform JVM tests pass at 25/50/100 Hz; physical torch and calibration still need a phone |
| Five-shake SOS | Existing 5-second cancel window, notification checks, active safe/stop control on every tab | Service tests and actual virtual-sensor countdown/active/safe flow passed |
| Direct and automatic calls | Contact Call buttons use system Telecom; SOS requests one primary-contact call independently of GPS/SMS | Permission/number guards passed. With the screen asleep, five virtual movements triggered a native Telecom connection attempt to a reserved fictional number; simulated radio disconnected. No real call or carrier connection confirmed; physical/OEM acceptance remains external |
| Automatic SMS | Native carrier submission to all valid saved contacts, independent per-recipient errors and explicit sent/failed/unconfirmed results | No real SMS sent in this session; charges and recipient delivery require consenting-recipient tests |
| Current GPS message | Coordinates, accuracy, fix time and Maps link; stale fallback clearly labelled; preview sends no SMS | Existing freshness/message tests pass; physical GPS accuracy and availability remain external |
| Live location | Encrypted local retry state, expiring private browser link, checked server capability, acknowledge, safe/stop closure | Backend suite passes; no deployed public server configured |
| Quiet emergency | Suppresses app siren/strobe; lowers supported streams, requests DND; records originals before changes, restores controlled values and recovers on reopening | Four-stream mute/restore test passed with alarm raised above minimum; operation ordering and DND-hidden indices corrected. Force-stop/reopen restored media and cleared recovery state; protected sounds remain OS controlled |
| Optional local audio | Explicit opt-in, microphone prepared before arming, encrypted completed clips, segmented capture, bounded retention/storage, playback/delete | Recording/storage Android tests passed; physical speech/call interference remain external |
| Optional audio backup | Separate consent, capability probe, retries, cloud deletion, expired access denied and damaged deletion isolation | Backend suite passes; configured production server and provider retention remain external |
| Contacts/settings/privacy | Up to five validated normalized contacts, primary selection, picker/manual entry, saved drafts, recent-result clearing, offline policy, system light/dark | Contact policies/instrumentation passed; create/remove/call guard, all tabs, rehearsal, large text and dark-bar checks observed |
| Background sensing | User-armed foreground service; wake-up accelerometer preferred; otherwise two-hour bounded partial wake lock | Existing lifecycle/time policy coverage; hardware battery/endurance and OEM acceptance remain external |

## Local evidence

- JVM: **37 passed, 0 failures/errors**, including two/five-chop waveforms and restoration ownership policy.
- Backend: **29 passed, 0 failed/skipped** in [.validation/handsfree-backend-tests.log](.validation/handsfree-backend-tests.log).
- Dependency audit: **0 vulnerabilities**, [.validation/handsfree-audit.json](.validation/handsfree-audit.json).
- Android integration: **28 passed, 0 failed** on Android 16 / API 36, including media/alarm/ring/notification restoration. [.validation/handsfree-instrumentation.log](.validation/handsfree-instrumentation.log). During development, two sound-control issues were caught and corrected (volume writes after DND, and ownership checks before DND unmuting). Earlier failed logs remain as handsfree-instrumentation-first.log and handsfree-instrumentation-alarm-check.log; they do not represent the final result.
- Debug/test builds passed after the last code change in [.validation/handsfree-alarm-fix-build.log](.validation/handsfree-alarm-fix-build.log). Final optimized release APK/AAB packaging and both lint variants passed in [.validation/handsfree-release-final.log](.validation/handsfree-release-final.log).
- Lint: no errors. Ten warnings per variant: eight dependency-update notices and two KTX style suggestions. The two direct SharedPreferences commits intentionally check the Boolean persistence result before muting or deleting recovery state.
- Final manifest/privacy sync and release 16 KB ZIP alignment passed. Eight native ELF libraries meet 16 KB alignment. The source/artifact freshness and SHA-256 checks passed in [.validation/handsfree-verification-summary.json](.validation/handsfree-verification-summary.json).

**Final validator: VERDICT: PASS.** Proof is collected by [.validation/verify-handsfree.py](.validation/verify-handsfree.py); it checks test counts, failures, source/artifact freshness, lint, backend audit, ELF alignment and hashes. Prior 0.7.0 evidence is historical and does not certify new changes.

## Runtime walkthrough

[UI and runtime observations](.validation/handsfree-ui-summary.md) links the emulator evidence: all five tabs, first-run Android access, virtual torch on/off while asleep, automatic Telecom attempt, four-stream sound restoration and force-stop recovery. No real carrier call/SMS or physical LED was tested.

## Build artifacts

- [Installable development APK](release/SafeShake-0.8.0-debug.apk), debug signed.
- [Optimized unsigned APK](release/SafeShake-0.8.0-release-unsigned.apk) and [unsigned AAB](release/SafeShake-0.8.0-release-unsigned.aab); not Play upload-ready.
- [SHA-256 checksums](release/SafeShake-0.8.0-SHA256.txt).

## External release gates

1. Physical phone tests for torch on/off, two/five-shake calibration, locked-screen calling, default/dual SIMs, actual SMS receipt, GPS, protected sounds, battery/OEM restrictions and speech recording.
2. Accessibility/TalkBack and supported Android/OEM matrix acceptance.
3. A compatible deployed public tracking/audio server with D1/R2 migrations and scheduled cleanup; trusted operator/actual provider retention disclosures.
4. Public HTTPS privacy-policy URL, publisher upload signing, final store screenshots and Play SMS/foreground-service review. Unsigned APK/AAB artifacts are not upload-ready.

Android requires sensitive permissions and special sound-control access to be granted by the user during setup. WhatsApp's sharing links require a manual Send; automatic alerts use SMS. Android controls protected sounds/call audio and may block or require input for calls. No emergency dispatch, absolute silence or delivery guarantee is claimed.
