# SafeShake permissions and review demonstration — draft

Owner must tailor and submit the actual Console declarations. These statements describe the implemented behavior; approval has not been obtained.

## SEND_SMS exception rationale

SafeShake's core safety workflow lets a user save up to five trusted contacts and deliberately arm gesture monitoring before going out. After an SOS gesture or the armed SOS button, a cancellable five-second countdown completes before optional automated SMS is submitted. An initial message does not wait for new GPS; at most one useful location/link update can follow. Location is included only when separately enabled/available. SMS is off by default, disclosed before permission, uses the default SMS SIM and may incur multipart charges. Test gestures and SOS rehearsal never send SMS. A separate disarmed setup-SMS tool requires explicit confirmation with recipient/charges. An optional check-in is sent only after the user presses “I'm safe” during active SOS and enabled that option. The app does not read inboxes, call logs or SMS history, and failed/unconfirmed SMS is not blindly resent.

Request the physical safety/emergency alert exception for **SEND_SMS only**. Google's exception listing includes that use case, but reviewers determine eligibility. [Restricted SMS permission policy](https://support.google.com/googleplay/android-developer/answer/10208820).

If rejected, the current automatic SMS feature cannot ship unchanged on Play. Remove SEND_SMS and its dispatcher/UI/disclosures and provide a user-initiated compose/share route, then rebuild and re-test. Do not add default-SMS-handler or accessibility-service behavior just to obtain the permission.

## Foreground service rationale

| Declared type | User-visible purpose | Start / stop |
|---|---|---|
| specialUse | Deliberate accelerometer shake monitoring in user-armed Safety Mode, including locked screen | Starts from visible Arm; persistent notification with Disarm; no automatic monitoring restart |
| location | Opt-in SOS current/live fixes after visible arming prepares while-in-use access | No idle armed collection; stops at SOS end/disarm, interruption or fixed live-link expiry |
| microphone | Opt-in SOS AAC recording after visible arming prepares while-in-use access | No recording while merely armed or during countdown/Test; ends on SOS end/disarm/interruption, bounded to 30 minutes |
| camera | Separately opted-in one-shot rear SOS photo, stamped with actual location/time when available | Prepared from visible Arm with Camera access; no idle/countdown/Test capture; bounded request, cancellation and cleanup; no background restart |

Explain why the intended feature needs an already prepared foreground service when the phone is locked. Android/Play can still restrict or reject a specific service use; only tested behavior should appear in the listing. Declaring types in the manifest is not approval. [FGS declaration requirements](https://support.google.com/googleplay/android-developer/answer/13392821).

No BACKGROUND_LOCATION, READ_CONTACTS, SMS-read, call-log, accessibility, exact-alarm or full-screen-intent permission is requested. CAMERA serves torch control and separately opted-in SOS images. CALL_PHONE supports direct and selected automatic primary-contact calls through TelecomManager with prior setup consent. MODIFY_AUDIO_SETTINGS/ACCESS_NOTIFICATION_POLICY support opt-in quiet mode. The app declares WAKE_LOCK: it prefers a wake-up accelerometer and otherwise holds a timed partial wake lock for two hours by default. The user can opt into renewal during an active monitoring session with healthy readings. Extended monitoring can significantly increase battery use. Monitoring expiry does not cancel an ongoing SOS. WorkManager uses boot/network/wake capabilities for authorized retries/cleanup; it never re-arms sensing or capture.

## Reviewer walkthrough / video outline

Use a physical phone, consenting test recipients and a working HTTPS test backend. Do not include real private tokens, passwords, contact details or precise home locations in a public demo.

1. Show a fresh install with SMS/location/recording/backup off. Open Phone checks and the bundled/published privacy policy.
2. Add a consenting test contact manually or via the system picker. Show that no broad contact permission is requested.
3. Show SMS/location/camera/microphone/live-sharing/media/Business WhatsApp disclosures before enabling. Deny a permission and demonstrate unready state/fallback.
4. Arm from the visible app. Show the persistent notification, microphone readiness without capture, and double-shake flashlight on/off on supported hardware.
5. Show a five-shake countdown and cancellation without messages or recording. Demonstrate Test gestures separately, emphasizing simulation.
6. Run a real SOS with test settings. Show chosen SMS submission status, labelled location and the test guardian page. Explain that submission/acknowledgement is not recipient delivery/help dispatch.
7. Show Android's microphone/camera indicators, a saved clip and GPS-stamped image. Demonstrate guardian media loading only after a manual click when separate backup consent is enabled. Test actual Business WhatsApp only with approved templates and agreed allowlisted recipients; do not imply personal WhatsApp UI automation.
8. Press “I'm safe”, show capture/location stopping, guardian state and the original audio/link expiry. Demonstrate deleting a clip and offline deletion retry.
9. Disarm; disable notifications and show arming refusal/phone-settings help. Revoke sensitive permission, reopen and re-arm explicitly; no background restart should be promised.

Attach a working backend origin and step-by-step configuration in app-access instructions. No login is needed. Record platform/device/version, actual observations and reviewer access separately. Never claim Android 12–17/OEM coverage from the API 34 emulator.

## Direct calls, camera, quiet mode and Business sharing

- CAMERA / FOREGROUND_SERVICE_CAMERA: torch plus separately opted-in one-shot SOS JPEG. No idle monitoring photos or videos. Visible arming prepares while-in-use access; OS privacy/OEM rules remain active. Optional camera hardware declarations avoid excluding devices unnecessarily.
- CALL_PHONE: explicit setup consent enables direct contact calls and one automatic primary-contact call after SOS countdown. No call-log/history permission; use TelecomManager.placeCall, not a background activity or overlay. Default calling SIM/device policy can require user input; verify locked-screen behavior on physical devices.
- MODIFY_AUDIO_SETTINGS and ACCESS_NOTIFICATION_POLICY: opt-in quiet emergency lowers supported streams and requests Do Not Disturb. Special access is granted in Android settings before arming. Quiet mode suppresses the app siren/strobe, restores controlled values on end and retains a local recovery record until restoration. Protected sounds cannot be guaranteed silent.
- First-run setup requests selected dangerous permissions after a user action. It cannot grant permissions at installation and never requests them during a real SOS.
- Optional Business WhatsApp uses HTTPS internet access to the owner's gateway, not accessibility or personal-WhatsApp UI control. Sender/templates/allowlist/Meta token are server-side; the phone stores an encrypted origin-bound installation key and per-contact opt-in. Location/photo/selected numbers are transferred to Meta and recipients only with this separate setup. External received copies cannot be recalled by app deletion.
- Regular WhatsApp/WhatsApp Business mobile sharing uses user-selected, package-pinned SEND/VIEW intents and scoped read-only FileProvider access. Only these two packages are queried; no broad app inventory permission, accessibility service, lock-screen bypass or automatic Send click is added. Recipients of the automatic sender gateway may use either app and need no Business Platform account.
- Optional advanced Direct browser notifications use existing HTTPS/WorkManager capabilities, an independent encrypted sender key and recipient browser notification consent. They never start sensing/capture, open WhatsApp or add an Android background-location permission. Describe pairing/revocation and browser-provider processing separately if shipping this feature.
- Version 0.11.0 adds an optional experimental owner-linked WhatsApp Web relay on a separately controlled Node/Chrome host. No new Android permission, accessibility/overlay/lock-screen bypass or mobile Send automation is added. Owner linking/permissions/consent happen before arming; automatic sends use authenticated HTTPS requests and bounded WorkManager retries while that SOS remains active. On Android12+ initial/photo work requests expedited scheduling with ordinary-work fallback if quota is unavailable; OS/network limits still apply. Cloud API remains a distinct supported transport. Review the unofficial relay's account/platform-distribution compatibility, browser-profile access and data flows separately before shipping it; no approval is claimed.
