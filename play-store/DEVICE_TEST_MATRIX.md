# SafeShake device acceptance and battery/gesture protocol

**No physical-device acceptance has been completed in this workspace.** API 34 emulator tests verify mechanics; emulated recording and battery values do not validate real speech, sensor false positives, carrier delivery or battery consumption. Record actual evidence below before release.

| Device / OS | Locked gestures | SOS cancel/end | Mic speech / interruptions | Location / offline end | SIM / SMS | Battery / OEM | Accessibility | Evidence |
|---|---|---|---|---|---|---|---|---|
| API 34 audit34 emulator | Synthetic mechanics only | 18 tests passed | AAC container/lifecycle only | Local API/retry checks | No real carrier | Not a battery measurement; system QA failures recorded | Visual Home/Settings font scale 1.3; TalkBack pending | .validation/phase6-instrumentation-final.log; PHASE_6.md |
| Pixel / Android 14–16 physical | Not run | Not run | Not run | Not run | Not run | Not run | Not run | Pending |
| Samsung / supported Android physical | Not run | Not run | Not run | Not run | Not run | Not run | Not run | Pending |
| Xiaomi/OnePlus/Vivo/Oppo/Realme intended phones | Not run | Not run | Not run | Not run | Not run | Not run | Not run | Pending |
| Android 8–13 minimum/legacy acceptance | Not run | Not run | Not run | Not run | Not run | Not run | Not run | Pending |
| Other supported/latest OS versions | Not run | Not run | Not run | Not run | Not run | Not run | Not run | Pending |

Choose the actual supported/tested device set before launch. The SDK minimum does not prove every supported OS/OEM is reliable. If a capability is unreliable on a tested device, fix it, disable it with an explanation, or narrow the stated compatibility.

## Gesture calibration

Use Test gestures first; use real SOS only with consenting test recipients/settings. For each sensitivity, record 20 double-shake and 20 five-shake attempts in hand, pocket and bag with screen on/off/locked. Record intended gesture, detected result, latency, false triggers and cooldown behavior. Then record at least 30 minutes each of walking, running, stairs, vehicle movement and routine phone handling. Include sustained movement and a single jolt. The Phase 6 detector now requires a valley before counting another peak; synthetic tests cannot establish real-world accuracy.

Record misses/false triggers as counts and denominators. Current 0.10.0 retains full back-and-forth chop grouping, separate torch/SOS thresholds and the one-second burst gap. Retest the reported Redmi Note 11 no-peaks failure with sample/movement diagnostics and screen on/off. Historical peak-detector results do not certify this detector. Set targets using physical data; no accuracy percentage is asserted. Do not collect personal emergency media/location as a gesture dataset.

## Battery and lifecycle

Compare disarmed versus armed idle for at least two matched two-hour runs at similar charge, radios, screen state, background apps and temperature. Measure separately with location/microphone options prepared but no active SOS, and during test SOS. Record start/end battery %, duration, app background time and settings; repeat instead of attributing all drain from one run to SafeShake.

On a dedicated test phone, capture `adb shell dumpsys batterystats` / Android Studio power/CPU traces. Reset batterystats only if the test owner intends it; never do this on a user's everyday phone without authorization. SafeShake prefers a wake-up accelerometer. On phones with only a non-wake-up accelerometer, verify that idle monitoring disarms after two hours by default and shows a warning. Repeat during countdown and active SOS. The ongoing emergency must continue. Separately enable Monitor beyond 2 hours and verify that the existing service renews the timed wake lock before expiry. Check battery use, stop on disarm, and loss of sensor readings. No battery exemption is requested. Test battery saver and each OEM's default background restrictions, removal from Recents, process kill, force-stop and reboot. Confirm UI never silently promises monitoring after the owner process is gone; recovery workers may perform already authorized network retries but cannot re-arm capture.

## Permissions, interruption and storage

Test first denial, repeated denial, notification channel/app disable, approximate-only location, phone location off, microphone privacy toggle, revocation while armed, another recorder/call, full storage and process death mid-segment. Confirm explanatory states, SOS isolation, no recording during countdown/Test and no automatic sensing restart. Verify seven-day cleanup scheduling/delays, deletion after offline backup, key loss and reader expiry against a deployed test backend.

## Carrier and accessibility

Use consenting recipients and record default/no/default-choice SIM, dual SIM, no signal and multipart message outcomes. Submission is not delivery; verify recipient receipt separately and record both. Test TalkBack focus/labels, 1.3×/2× font scale, display enlargement, landscape and long contact names. Check that Cancel/Disarm/I'm safe remain reachable; inspect Play pre-launch report findings before closed testing.

## Evidence log template

Date • tester • device/model • OS/build • app version/signature • settings • scenario • expected behavior • actual result • pass/fail • screenshot/log/trace path • issue/fix/retest. Redact contacts, coordinates and reader/writer credentials before sharing evidence.

## Version 0.8.0 physical acceptance additions

- Test two chops at different strengths/orientations/rates; verify physical torch on, off, busy-camera recovery, lock-screen operation, and no flashlight during five-shake SOS. Emulator waveforms are not hardware acceptance.
- On a consenting recipient's phone, pre-grant Phone/SMS/location/quiet access, choose default SIMs, arm and lock the sender. Trigger SOS and verify a single primary call plus SMS GPS coordinates/time/accuracy/map. Repeat with missing default SIM, dual SIM, airplane mode, denied/revoked access and no signal. Do not call emergency service numbers as tests.
- Verify quiet countdown, alarm/music/ring/notification behavior, protected outputs, cancellation/end restoration, manual volume changes, revocation and force-stop/reopen recovery. Preserve pre-existing DND rules on Android 15+.
- Check every tab, first-run setup, TalkBack, landscape and large text in light/dark themes. Confirm persistent Cancel/I'm safe controls.

## Version 0.9.0 acceptance additions — pending

- Do not install/reuse a historical APK as evidence for the source-only changes. Current Android tests are compiled only; no new APK is authorized yet.
- Verify five complete chops over rates/axes/strengths, four chops, incomplete return strokes, pauses, walking/stairs, sensor-source fallback and torch/SOS priority on the actual Redmi, open and locked.
- Verify Message Off/Not ready recovery, explicit setup-SMS confirmation, initial SMS without GPS delay and at most one useful GPS/link update. Test missing/default/dual SIM, radio/service errors and recipient receipt separately from phone callbacks.
- Opt into camera visibly before arming. Verify one photo open/locked, GPS stamp/missing/stale details, permission/privacy denial, camera busy, active call, cancellation/late callbacks, full storage, encrypted library and seven-day cleanup. No photo during idle/countdown/rehearsal or after process restart.
- With a dedicated deployed backend, verify all six migrations/private R2, photo upload/read/delete/tombstone/expiry, opt-out and deletion during delayed upload, retained deletion credentials, manual-share URI revocation and delayed cache cleanup.
- Configure a real approved Business sender/templates and consenting allowlisted contacts. Check initial/template-photo delivery, opt-out/contact removal while waiting, provider failure/ambiguous timeout/duplicate prevention, Safe/expiry during upload and no WhatsApp forwarding after a pending photo deletion. API acceptance and recipient receipt are separate. No real sends occurred in automated tests.

## Version 0.10.0 acceptance additions — pending

- On phones with regular WhatsApp only, Business only, both or neither, verify chat/GPS/photo hand-offs, chooser cancellation, missing/disabled apps, encoded numbers/text, landscape/large text and no unsolicited foreground launch after a delayed location request. Review and Send must remain visible in the selected app; no share-opened event may claim delivery.
- With an agreed receiving number on either WhatsApp app, verify automatic initial/location and stamped-photo templates from a configured sending account. Installing Business mobile alone does not configure that sender; recipient app type must not require a new Business account/browser pairing. Different accounts/numbers are tested separately.
- If enabling optional advanced browser alerts, verify one-use invitation, user notification opt-in, retry/cancellation/revocation, local removal blocking while offline, original credentials after server changes, per-contact deduplication, private link expiry and photo deletion. Test actual browser receipt separately from mocked provider acceptance, including locked/closed-tab and battery restrictions. No current APK, physical recipient, sender account or operational push deployment has been validated.

## Version 0.11.0 hands-free WhatsApp acceptance — pending

- A current authorized APK and real consenting recipients are required; no APK was built here. Configure Cloud API or explicitly consent to an owner-linked experimental relay. Verify both initial GPS text/live link and actual stamped JPEG arrive without any sender-phone unlock or Send action after the five-chop countdown.
- For the relay, test one-time owner linking, Chrome/profile permissions, TLS proxy/auth/allowlists, restart/session expiry, offline readiness and reconnection, patched dependency/browser compatibility, QR-file removal, unlinking and operator-retention controls. No real relay client/browser/account was started by automated tests. Treat unofficial-client breakage/account restrictions as distinct from phone/camera behavior.
- Test no internet before activation, reconnect during active SOS, end/stop while waiting/connecting, process death/reboot, contact opt-out/removal, transport changes, photo deletion during upload and ambiguous response loss. A reserved unknown event must never blindly duplicate; no old SOS is replayed after local active ownership is gone. Check Android12+ expedited-work quota fallback and older-OS scheduling separately.
- Check physical Redmi camera while locked, privacy toggles, busy camera/active call, GPS indoors/outdoors and battery/OEM restrictions. Sender acceptance/status is separate from actual recipient receipt. Never certify reliability using mocked clients or unchanged 0.8.0 artifacts.
