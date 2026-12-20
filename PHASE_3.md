> Historical design/validation record. For the current implementation and evidence, see [README.md](README.md) and [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

# Phase 3 — location, emergency SMS and contact calling

Implemented: 7 October 2026. App version: 0.3.0, version code: 3.

## Behavior

Add up to five trusted contacts. The first contact is the primary call contact; use **Make primary** to change it.

In Settings, enable **Automatic SOS SMS** and/or **Include SOS location**. Both are off by default. Each feature has its own disclosure and Android permission request. Approximate location is supported. Disarm before changing these options, then arm again while the app is visible and phone location services are on.

Safety Mode starts with the location foreground-service type when location is enabled and permitted. This prepares location access before the user locks the phone. Actual location requests run only during an SOS or the visible location-message preview. This build does not request background-location permission and does not track journeys continuously.

Five deliberate shakes start the five-second cancellation window. After it finishes:

1. Siren/strobe run independently of location and messaging.
2. GPS and network location requests compete within a twelve-second budget.
3. A fix no more than one minute old is labelled **Recent**; otherwise a cached fix no more than fifteen minutes old may be labelled **Last known**. Future/stale fixes are rejected using elapsed time. The message includes fix time and approximate accuracy.
4. Enabled SMS sends the alert to all contacts even if no location is available. The SMS includes a Maps link when a usable fix exists.
5. Each multipart message waits up to twenty seconds for Android's sent callbacks. The status reports phone-confirmed sending, failed sending, or unconfirmed results. It does not claim recipient receipt.
6. **Call primary contact** opens Android's dialer with the saved number. The user places the call there; no automatic background calling or CALL_PHONE permission is used.

Cancel during the countdown prevents this SOS from sending messages. Stop during active SOS cancels pending location/callback work and the local alarm. Messages already handed to the mobile network cannot be recalled. This build does not retry SMS automatically, to avoid duplicates.

## Failure handling

- Missing/denied/revoked SMS permission: reports missing permission; local alarm and call shortcut remain available.
- No contacts: reports that contacts must be added.
- No telephony messaging support: reports that SMS is unavailable.
- No default SMS SIM, including an ambiguous dual-SIM configuration: asks the user to select a default SMS SIM in phone settings.
- No usable GPS/network fix: sends an alert that explicitly says location is unavailable.
- Location not prepared when arming: asks the user to disarm, enable location and re-arm. The service does not add a location foreground type from a locked/background state.
- Permission changes while starting the service: location can fall back to monitoring-only; startup errors stop the service rather than leave a false armed state.
- Process death: armed/countdown/active state is held in process memory, never restored from old preferences. Safety Mode must be armed again after Android stops the process. The service is intentionally not sticky.

## Testing

Validation completed 7 October 2026:

- 11 JVM unit tests passed (zero failures).
- 3 Android smoke tests passed on the Android 14 audit34 emulator (zero failures).
- Android lint passed with zero errors. Eleven non-blocking warnings remain: ten dependency-update suggestions and one Kotlin URI-extension suggestion.
- Debug APK and unsigned release APK built successfully; release shrinking with R8 passed.
- Versioned APK copies are in release/SafeShake-0.3.0-debug.apk and release/SafeShake-0.3.0-release-unsigned.apk.

Build checks: `gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease`.

Unit tests cover location freshness boundaries, unavailable-location message construction, cached-location labelling/time/accuracy, SMS uncertainty wording, Maps URL generation and the existing gesture burst rules.

Android smoke tests: `gradlew.bat connectedDebugAndroidTest`. They check opt-in defaults, no sending with an empty contact list, and visible arming/disarming with the location foreground-service type on an emulator. They never send SMS to real contacts.

Real-device acceptance still requires a SIM phone:

- Add consenting test contacts, enable the options, arm, lock the phone, trigger five shakes and verify the received text/Maps link.
- Cancel before countdown expiry and verify no SMS is sent.
- Test GPS disabled, indoors, no service, dual SIM without a default, approximate location, permission revocation and stopping during a pending fix.
- Confirm the call action opens the correct primary number.
- Verify normal pocket movement does not trigger SOS across supported phone models.

Test Gesture mode and the location-message preview do not send SMS. Live location sharing, cloud sessions and voice/camera recording remain later phases.

## Play submission preparation

The SEND_SMS implementation is for the physical-safety/emergency-alert exception. Eligibility is subject to Google's review; implementation alone does not establish approval. Submit the permission declaration, a demonstration video of onboarding/options/arming/countdown/SMS, and consistent store-listing/privacy disclosures before publishing.

Declare both foreground-service purposes: specialUse for armed shake monitoring and location for enabled SOS location sharing. Explain that the location type is prepared during a visible, user-initiated arm action and GPS is requested during SOS, rather than continuously while armed.

Permission declarations are limited to notifications, vibration, foreground services, coarse/fine location and SEND_SMS. No READ_SMS, call-log, broad contact, CALL_PHONE or ACCESS_BACKGROUND_LOCATION permission is used.

The Play Data Safety form must accurately describe that opted-in SOS sends location/message data to trusted contacts via the carrier. Publish a privacy-policy URL and supply developer contact information before store submission. The release APK produced here is unsigned; production signing and an AAB are still release work.

Official references checked 7 October 2026:

- [Android foreground-service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android SMS manager and sent callbacks](https://developer.android.com/reference/android/telephony/SmsManager)
- [Google Play SMS permission exceptions](https://support.google.com/googleplay/android-developer/answer/10208820)
