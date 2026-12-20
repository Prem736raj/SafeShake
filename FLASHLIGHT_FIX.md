# Shake detection after the Redmi audit

See [current source verification](FIX_VERIFICATION.md) and [cadence results](.validation/fix-cadence.log). Quick paired shakes can use a shorter interval after an opposite stroke. Isolated impacts keep the longer debounce. The phone is running the earlier 0.11.0 APK. No new physical gesture test has been run.

## Historical 0.8.1 notes

The reported device is a Redmi Note 11, probably Android 13. Manual torch control works and Safety Mode is armed; shaking fails both visible and locked, and Test reports no peaks. These observations locate the failure before torch control, but do not identify whether the device is delivering samples without a trace.

## Source changes

- Flashlight detection has its own thresholds: Low 4.5, Normal 3.2, High 2.2 m/s². Previously it needed the SOS threshold (Normal 7.5). SOS thresholds remain unchanged; five gentle movements cannot start SOS.
- A torch chop and its opposite return stroke are paired. Slower return strokes no longer become extra shakes that invalidate an intended double shake.
- The torch lockout after resolution is shortened to 150 ms. A recent light toggle does not mask a strong SOS burst. Both streams must pause before the flashlight resolves, so threshold timing cannot make it flash during an ongoing five-shake SOS.
- Test and Safety Mode share a sensor source and gesture pipeline. The source requests readings without batching, tries the normal/other accelerometer when a registered sensor is silent for three seconds, discards late readings from previous sensors, and reports failure after exhaustion. A sensing failure during an existing SOS does not cancel already requested emergency actions.
- Timed partial wake locks cover the delayed light action and initial SOS dispatch, including wake-up sensor callbacks. They are bounded and released on cancellation/disarm. A separate four-second startup lease covers each initial sensor check. Non-wake-up sensing keeps its existing two-hour bound.
- Flashlight success vibration is removed so the app's own motor movement cannot feed new shake peaks.
- Advanced Test diagnostics retain the strongest motion and count sensor samples and detected movements, distinguishing no sensor data from insufficient motion. Home readiness now distinguishes sensor registration from received readings.

## Verification scope

The JVM suite covers gentle motion on all three axes at 25/50/100 Hz, slower return strokes, two consecutive toggles, tiny motion rejection, five gentle shakes, five strong SOS peaks, a recent torch toggle followed by SOS, pending-action cleanup, and simulated sensor registration/stall/fallback/exhaustion.

**49 JVM tests passed, 0 failures/errors; debug lint reported 0 errors and 10 warnings** (8 dependency-update notices and 2 existing KTX-style suggestions). Android test Kotlin compilation passed without packaging or running device tests. Final results are recorded in [.validation/flashlight-code-summary.json](.validation/flashlight-code-summary.json), [.validation/flashlight-code-checks.log](.validation/flashlight-code-checks.log) and checked by [.validation/verify-flashlight-code.py](.validation/verify-flashlight-code.py). **Final code validator: VERDICT: PASS.** The new Android wake-lock renewal test is compiled only; it is not claimed to have run on a phone.

## Packaging and acceptance

The user explicitly requested **no APK packaging until the fixes are finished**. Checks after that instruction use unit tests, lint and Kotlin compilation only. Existing APKs are older snapshots and do not validate this source. No updated APK is delivered here.

The user's Redmi is not connected to the workspace. These source and simulated-sensor tests do not prove real hand-motion behavior, OEM background policy or an actual LED toggle on that device. Real Redmi verification remains pending; do not describe this as physically confirmed or reuse the previous 0.8.0 emulator results as proof.
