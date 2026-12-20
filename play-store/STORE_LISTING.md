# SafeShake listing and assets — draft

Owner must approve the final brand, category, audience, support details and demonstrated compatibility before publication. No listing was uploaded.

## App name

SafeShake

## Short description

Shake flashlight shortcuts and opt-in SOS tools for trusted contacts.

## Full description

Prepare your phone before you go out. SafeShake lets you arm a visible Safety Mode so deliberate shake gestures can activate useful safety actions while monitoring remains running.

Two deliberate shakes toggle the flashlight on supported phones. Five shakes start an SOS countdown, with time to cancel an accidental trigger. Test gestures helps you try detection without sending messages or recording audio.

Choose the SOS tools you want:

- A local siren and flashlight strobe.
- Optional SMS to saved trusted contacts using your default SMS SIM.
- Optional location in an alert and an expiring private browser link.
- Direct contact calling and an optional automatic primary-contact call after SOS, with Phone access granted during setup.
- Optional SOS microphone recording, encrypted local clips and playback/deletion controls.
- Optional audio backup through the private SOS link, when a compatible trusted server is configured.
- Optional GPS-stamped rear SOS photo, encrypted local library and separately opted-in private photo sharing.
- Optional automatic WhatsApp Business alerts through a configured sender, approved text/image templates and agreed recipients; account/server setup is required.
- User-initiated chat, GPS/link and saved-photo sharing through regular WhatsApp or WhatsApp Business, with recipient review and Send in the selected app. Automatic gateway recipients may also use either app; only the sending side needs Platform setup.

SMS, location, recording and cloud sharing are off by default and explained before enabling. Arm Safety Mode from the app before relying on gestures. Android shows an ongoing notification; you can disarm and stop an SOS. After reboot, force-stop or permission changes, open the app and check its state again.

Audio/photo capture starts only during SOS with prior opt-in and Android's privacy controls. Shared links expire at their original two-hour deadline, including media after “I'm safe”. You can request media deletion; offline deletion may be delayed. Received/downloaded WhatsApp copies and Meta media cannot be recalled by app deletion.

Phone hardware, Android/OEM restrictions, permissions, battery, signal and internet affect availability. SMS charges may apply. Submission/guardian acknowledgement does not guarantee delivery or assistance. SafeShake does not dispatch police or emergency services. Use your phone's emergency calling functions when needed.

## Asset inventory and screenshot plan

`assets/store-icon-512.png` is a 512×512 32-bit PNG with an opaque alpha channel, derived from the app's shield/bolt identity. `assets/feature-graphic-1024x500.png` is a 1024×500 24-bit PNG without alpha. Both have editable SVG sources and a reproducible exporter in `tools/generate-store-assets.py`. Visually review the final brand/artwork before uploading. [Google Play graphic asset guidance](https://support.google.com/googleplay/android-developer/answer/9866151).

Suggested icon alt text: “SafeShake teal shield with a white lightning bolt.” Suggested feature graphic alt text: “SafeShake: Arm, shake and act, with two shakes for flashlight and five for SOS.”

Actual app screenshots captured during Phase 6 are development previews, not proof of physical-device acceptance or completed hosting. Five 1080×2160 RGB PNGs are in `assets/screenshots`: Home (disarmed), Test (idle), Phone checks (optional microphone/location off), Audio (empty), and Privacy (labelled development draft). See `assets/screenshots/README.md` for provenance and alt text. For the shipping listing, recapture Home/armed status, Test gestures, permission/phone checks and Audio from the signed final build. Use consenting dummy contact data and no private tokens/precise real locations. Do not add fake emergency-delivery confirmations or guarantee language to screenshots. A working configured server is needed before showcasing cloud features as ready to use.

Current 0.11.0 also includes an experimental owner-linked WhatsApp Web relay, requiring prior linking and an always-on private Node/Chrome host. It sends through the linked account without mobile UI interaction; it is unofficial, may break/cause account restrictions, and is not approved or validated for distribution. Assess that feature separately before including it in a shipping listing. Do not claim a guaranteed locked-phone image/call/delivery, absolute silence or a linked/deployed sender by default. No current APK is packaged. Advanced browser alerts are a separate channel, not WhatsApp messaging.
