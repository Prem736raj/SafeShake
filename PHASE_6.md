> Historical design/validation record. For the current implementation and evidence, see [README.md](README.md) and [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

# Phase 6 — reliability and Play release preparation

Version **0.6.0 / code 6**, prepared locally on 8 October 2026. **Production release gates remain open:** no physical-device/carrier acceptance, real battery profile, signing key, public privacy URL/backend or Play declaration approval has been supplied. This phase builds and verifies the local hardening and release pack; it does not publish the app.

## App changes

- Home now checks for an actual accelerometer instead of displaying unconditional readiness. Sensor/foreground-start/torch failures produce a visible explanation.
- Arming checks app notification permission and the Safety Mode/SOS notification channels. A blocked channel is handled through phone settings rather than repeated permission prompts. The running service checks notifications every 30 seconds and stops monitoring/SOS if they become blocked; Android can also terminate the process after permission revocation.
- Missing microphone/location permission while the service survives stops the affected action and explains how to disarm/re-enable/re-arm. No background permission bypass or automatic sensing restart was added.
- Phone checks shows notification/sensor/location/microphone readiness, current battery charge/saver state, links to phone notification/battery settings, app version and the bundled privacy policy. Readings refresh on return to the app; these checks are not battery-performance measurements or delivery guarantees.
- Shake detection requires acceleration to fall below a re-arm threshold before another peak is accepted. A sustained jolt cannot count repeatedly as a multi-shake gesture. Non-finite sensor samples are ignored. Physical calibration across hand/pocket/bag/OEM movement is still required.
- Expected storage-read failures fall back to unavailable optional data with a visible message. UI and service coroutine failures report that an action could not complete. There is no new remote crash telemetry, exception-body logging or blanket uncaught-exception recovery mechanism.
- An internal offline Privacy policy screen explains actual local/cloud processing, opt-in controls, retention, plaintext temporary audio, provider/guardian access and delayed deletion. Publisher/support/public URL fields can be supplied through local Gradle properties. Default text remains a clearly labelled development draft.
- Settings can clear the recent local SOS submission result and Maps link after confirmation, while preserving audio and pending remote closure/deletion work. Optional-feature switches have explicit spoken labels for accessibility.
- Upload signing uses four environment variables, with partial configuration rejected. A separate `verifyPlayRelease` task rejects unsigned development configuration, missing publisher/privacy details and the draft policy. Local unsigned builds remain available for verification.

## Release pack

- [Release checklist and signing](play-store/RELEASE_CHECKLIST.md)
- [Privacy policy draft](play-store/PRIVACY_POLICY.md) — mirrors `app/src/main/assets/privacy_policy.txt`
- [Data Safety mapping](play-store/DATA_SAFETY.md)
- [SMS/foreground-service declaration and reviewer demo notes](play-store/PERMISSION_DECLARATIONS.md)
- [Physical-device, battery, gesture and accessibility matrix](play-store/DEVICE_TEST_MATRIX.md)
- [Listing draft and asset inventory](play-store/STORE_LISTING.md)
- `play-store/assets/store-icon-512.png`, `feature-graphic-1024x500.png` and editable SVG sources, derived from the existing app identity.
- `tools/build-play-release.ps1`, `tools/verify-release-manifest.ps1` and `tools/generate-store-assets.py`.

The production owner must finalize identity/support/policy/operator facts and keep the bundled and public policy consistent. The configuration task validates local inputs only; it does not verify ownership, public accessibility, backend reliability or Play policy approval. The default draft deliberately prevents the guarded Play build from succeeding.

## Verification workflow

From the project root, with the Node backend running on localhost:8787 and adb reverse configured for the test device:

```powershell
.\gradlew.bat --no-daemon --max-workers=2 testDebugUnitTest lintDebug lintRelease assembleDebug assembleRelease bundleRelease
.\tools\verify-release-manifest.ps1
.\gradlew.bat --no-daemon --max-workers=2 connectedDebugAndroidTest
```

Run instrumentation apart from R8/release optimization on a resource-constrained host. The suite covers previous recording/tracking checks plus countdown cancellation with recording opted in, local-result clearing and offline policy access. Notification denial/revocation is checked separately through adb, because revocation can terminate both the app and its instrumentation process. Changing the notification AppOp alone is not a runtime-permission-denial test on the API 34 image. It uses no real recipient SMS.

For a Play upload after external configuration, use `tools/build-play-release.ps1`. Preserve the mapping file and verify signatures independently. The local AAB is unsigned and must not be presented as an upload-ready production bundle.

## Validation

- Final build: `testDebugUnitTest lintDebug lintRelease assembleDebug assembleDebugAndroidTest assembleRelease bundleRelease` succeeded. **22 JVM tests passed**. Debug and release lint each report **0 errors / 12 dependency-update warnings**.
- Backend: **18 Node tests passed**; full `npm audit` reports **0 vulnerabilities** for the current lockfile.
- Final Android run: installed the rebuilt app/test APKs on the owned API 34 emulator and ran `am instrument -w -r com.premraj.safeshake.test/androidx.test.runner.AndroidJUnitRunner`. **18 tests passed**, with `OK (18 tests)` in `.validation/phase6-instrumentation-final.log`. Earlier Gradle Android HTML reports reflect a superseded failed run; the final adb log is the evidence for this build. No ANR occurred during the final instrumentation run.
- Separate host/UI notification checks passed: real runtime denial refused arming; blocking the Safety Mode channel stopped the running service at its periodic check; a blocked channel refused re-arming with settings guidance; revoking `POST_NOTIFICATIONS` terminated the service and reopening stayed disarmed. Evidence: `.validation/phase6-permission-checks.log` and associated UI XML captures.
- After the automated run, resizing the emulator for screenshots produced System UI/Bluetooth failure dialogs; a GMS service ANR also appeared in system diagnostics. These are recorded as environment failures, not a clean system-wide reliability pass. Physical startup/ANR/OEM acceptance remains open.
- Home, Test, Phone checks, Audio and the offline policy were visually inspected. Home/Settings were also inspected at font scale 1.3; settings actions remained reachable by scrolling. Font scale was restored. This is limited visual QA, not TalkBack or a full accessibility acceptance test.
- Five actual development screenshots were exported as **1080×2160 RGB PNGs**, without content retouching, in `play-store/assets/screenshots`. The policy screenshot includes the development-draft label; recapture the signed final build for publication.
- The merged release manifest verification passed. APK metadata confirms package `com.premraj.safeshake`, code **6**, version **0.6.0**, target **36**. `jarsigner -verify` confirms the local AAB is unsigned. The guarded Play configuration check correctly rejected missing upload signing; it did not approve a production upload.

Local artifacts:

- `release/SafeShake-0.6.0-debug.apk` — installable development build, approximately 10.40 MiB.
- `release/SafeShake-0.6.0-release-unsigned.apk` — optimized local release APK, approximately 1.30 MiB; requires signing to install.
- `release/SafeShake-0.6.0-release-unsigned.aab` — local bundle, approximately 3.05 MiB; requires owner-controlled signing before Play upload.
- `release/SafeShake-0.6.0-SHA256.txt` — checksums for these three files.

Build reports and the release R8 mapping remain under `app/build`; preserve the final signed build's mapping when preparing the actual upload. No signing key, production resource, public policy site or Play listing was created.

## Still required before public release

Execute the physical-device matrix and inspect real sensor accuracy, audible microphone quality, carrier/default-SIM delivery, startup/ANRs, power use, Android/OEM restrictions and TalkBack/large-text accessibility. Configure/test the HTTPS backend, real D1/R2 resources, expiry/cleanup, operator retention and rate/cost controls. Finalize/publish privacy details, create an owner-controlled upload key and complete Play account verification, sensitive-permission declarations, actual listing screenshots, internal/closed testing and any account-specific production-access requirement.

Official documentation checked for this phase:

- [Target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- [SMS exception policy](https://support.google.com/googleplay/android-developer/answer/10208820)
- [Foreground-service declarations](https://support.google.com/googleplay/android-developer/answer/13392821)
- [Data Safety form](https://support.google.com/googleplay/android-developer/answer/10787469)
- [Personal-account testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)
- [Android app signing](https://developer.android.com/studio/publish/app-signing)
