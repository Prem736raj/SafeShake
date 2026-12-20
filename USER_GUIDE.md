# SafeShake user guide

Publisher: **realbon labs** • Support: **realbonlabs@gmail.com**. Android 8 or newer. This is a development build; real-phone acceptance and public release configuration are still required.

This guide covers **0.12.1**. See [Redmi fixes](FIX_VERIFICATION.md) and the [test record](release/SafeShake-0.12.1-NOTES.md). Automatic WhatsApp needs a configured sender and matching backend. See [sender setup](AUTOMATIC_WHATSAPP.md), [GPS camera](SOS_PHOTO_SETUP.md) and [manual apps and Direct](DIRECT_ALERTS.md).

## Start here

1. Install the matching debug APK as an update, open SafeShake, then review the saved actions. Uninstalling removes your local data.
2. In **Safety setup**, select your actions. Tap **Allow selected permissions** and accept Android prompts. Android cannot grant sensitive permissions automatically during installation.
3. For a discreet emergency, enable **Quiet emergency**, open **Allow quiet access**, select SafeShake in Android settings, allow Do Not Disturb access, then return. Tap **Save setup**. Selections remain visible. Actions without the required access cannot run.
4. In **Contacts**, add a trusted person's name and full phone number, preferably with country code. The first valid contact is primary. Choose the star button to change the primary contact.
5. Select a default calling SIM and default SMS SIM in Android settings. Turn phone location on.
6. In **Test**, try **Test flashlight on / off**, **Start test**, and **Start safe SOS rehearsal** while disarmed. The hardware flashlight button operates the real torch; gesture practice and SOS rehearsal do not send messages, call, collect location or record audio.
7. Return **Home**, review your action tiles, then tap **Arm Safety Mode**. Check the persistent notification. You can now lock your phone.

## Choose a shake mode on Home

- **Start flashlight only** enables two shakes without arming SOS. Pause for just over a second after each pair. Five shakes cannot start SOS in this mode. Tap **Stop flashlight mode** before gesture practice.
- **Arm Safety Mode** enables five-shake SOS. To reserve armed mode for SOS, turn off **Settings → Flashlight while armed**. The separate flashlight-only button will still work.
- **Disarm Safety Mode** stops monitoring. To keep using just the flashlight, tap **Start flashlight only**. Both modes require a visible ongoing notification. Reopen the app and select a mode after updating or restarting the phone.

For five shakes, move the phone firmly out and back five times in one continuous sequence within 4.5 seconds. Avoid a one-second pause midway. Practice in **Test → Start test** while both modes are off. Confirm the five-shake counter increases before relying on it. Never rehearse with active contact alerts.

## Gestures and emergency actions

| Control | What happens | What you need |
|---|---|---|
| Two deliberate shakes, then pause | Toggles flashlight on/off after a short pause | Flashlight-only mode or armed mode with the flashlight setting on, Camera permission and available rear flash |
| Five full back-and-forth chops | Starts a 5-second cancellable SOS countdown | Armed mode, continuous burst and enabled notifications |
| Automatic call | Requests one system phone call to the primary valid contact after countdown | Selected action, Phone permission, voice-capable device, default calling SIM and service |
| Automatic SOS SMS | Sends an emergency text to every valid saved contact | Selected action, SMS permission, default SMS SIM and cellular service; carrier charges may apply |
| GPS in SOS | Adds latitude/longitude, fix time, accuracy and Maps link to SMS | Selected action, location permission and phone location enabled before arming |
| Quiet emergency | Suppresses SafeShake's siren/strobe; requests Do Not Disturb and lowers supported volumes from countdown | Selected action and notification-policy access granted in setup |
| Live location | Shares an expiring private browser link with updates during SOS | SOS location, a compatible deployed server, checked connection, consent and internet |
| SOS recording | Starts private microphone recording after countdown | Optional opt-in, microphone permission and service prepared before arming |
| Audio backup | Uploads completed clips to your private SOS link | Separate opt-in, recording, live sharing and compatible audio server |
| GPS camera | Requests one rear photo with actual location/time details during SOS | Camera opt-in/permission, visible arming and available camera; GPS is separately optional |
| Photo sharing | Uploads the stamped JPEG to the private SOS link | Separate opt-in, live sharing, compatible photo server and internet |
| Automatic WhatsApp alerts | Submits initial GPS/link text and later stamped JPEG without mobile Send/unlock during SOS | Configured Cloud API sender or explicitly opted-in experimental linked-account relay; agreed allowlisted numbers and separate photo/upload consent |
| WhatsApp app sharing | Opens chats, GPS/link text and saved photos in regular WhatsApp or WhatsApp Business | Either installed app; choose if both, then review and Send; no Cloud API setup for manual sharing |
| Optional Direct browser alerts | Notifies separately paired browsers with the expiring live/photo page | Advanced server Web Push setup and recipient invite/notification permission; separate from WhatsApp |

Two shakes wait about one second after the last movement so a five-shake SOS does not first toggle the torch. Five full chops must be in one continuous burst; gaps over about one second reset the count. Torch and SOS use separate sensitivity thresholds; a return stroke is not counted twice. Start with Normal sensitivity. Test deliberate movements and ordinary walking on your phone. Change **Settings → Shake sensitivity** to High for missed movements or Low for false detections. Synthetic tests do not establish physical Redmi reliability.

After the countdown, prepared automatic actions can run without reopening the app while its service remains active and Android permits access. The call request runs independently of GPS, SMS and camera. The initial SMS uses an available recent fix or says location unavailable; it does not wait for new GPS. A useful fix/private link can produce at most one additional SMS. Location acquisition can take about 12 seconds. A cached fix is labelled **Last known**. No position is invented.

A call request is not a confirmed connection. Android, OEM policy, missing SIM defaults, carrier service, dual-SIM selection or lock-screen rules may block or require input. SafeShake does not enable speakerphone. Test with a consenting contact before relying on it. Special emergency-service short codes are not supported as trusted contact numbers.

Automatic SMS uses Android's SMS API; it does not require opening your messaging app. Select SMS and grant access in Safety setup, add valid contacts and choose a default SMS SIM before arming. Home explains Off/Not ready states. **Settings → Check real SMS sending** offers a separately confirmed setup SMS to the primary contact; it may incur charges. The app reports phone-confirmed sent, failed or unconfirmed attempts with available error reasons. These are not recipient delivery/read receipts. Blind automatic resend is not provided. Initial and GPS-update messages can each have multiple chargeable carrier parts. Messages already submitted cannot be recalled.

Manual sharing opens either installed WhatsApp app and requires Send. Contacts offers chat/location, active Home offers SOS sharing, and Saved offers photo sharing. Automatic SOS uses a configured server transport instead: official Cloud API or experimental owner-linked account relay. It does not open those mobile share screens. Saved recipients can use either app and need no new account/browser pairing. Initial text includes available GPS/time/live page; the later send attaches the stamped JPEG after capture/upload. This is not native WhatsApp live-location. SMS carries text/map/private links, not a JPEG attachment. See [automatic sender setup](AUTOMATIC_WHATSAPP.md).

## Stop or cancel

- Tap **Cancel SOS** in the countdown notification or the always-visible app control to stop before activation.
- Tap **I'm safe — stop SOS** after activation to stop capture/sharing and request sound restoration. An outgoing phone call already placed is managed by the system Phone app; ending SOS does not hang it up.
- **Disarm Safety Mode** stops monitoring and ends SOS without a safe check-in.
- Enable **SMS when I mark I'm safe** under live-location settings if you want a separate carrier SMS after explicitly marking safe. Cancelling or disarming does not send it.

Quiet mode lowers music, alarm, ring, notification, system, DTMF and available voice/accessibility streams to their supported minimums. Android can keep protected sounds or call audio audible, and some phones have fixed-volume outputs. This is not a guarantee of absolute silence. Ending/cancelling restores levels still matching the app's applied levels; manual volume changes are respected. If the process is interrupted, reopening SafeShake attempts recovery. If restoration fails or quiet access was revoked, check volumes and Do Not Disturb in Android settings manually. Android 15+ uses an app-owned implicit Do Not Disturb rule.

## Five app tabs

**Home:** large arm/disarm control, 2/5-shake cards, call/message/location/quiet readiness, action results and expandable readiness details. During real SOS it offers a direct call and location link. **Practice safely** opens Test. The cancel/safe control remains above navigation across every tab.

**Contacts:** pick one phone contact without broad address-book access, or enter a name/number. Up to five validated contacts, with duplicate/full-list errors. Star selects the primary caller; bin removes; Call requests a permitted system call. **WhatsApp** opens chat/GPS sharing in the selected installed app. **Automatic WhatsApp alerts** is a separate per-number opt-in after recipient agreement; recipient app type does not matter. Existing contacts start with consent off. Optional browser-pairing controls appear only for Direct-enabled configuration. Invalid old numbers are excluded; drafts survive tab changes/rotation.

**Test:** **Test flashlight on / off** checks the real torch only while disarmed and turns it off when leaving the screen. **Start test** uses actual sensor readings to show two/five-shake outcomes without running SOS actions. Advanced diagnostics shows samples, flashlight peaks, complete SOS motions, acceleration and strongest motion. Stop test keeps the counters on screen until the next test. No samples means sensor delivery is failing; samples with no movements means motion did not cross the selected flashlight threshold. Test and Safety Mode share the same source/detector. **SOS rehearsal** practices countdown, Cancel and I'm safe without emergency actions. Tests stop in the background.

**Saved:** choose **Audio** or **GPS photos**. Audio lists completed encrypted clips with play/stop, delete and retry backup/deletion. Playback stops when leaving and is unavailable during recording. GPS photos offers view, manual share, delete and retry authorized transfers/deletions. Empty/pending/expired/error states are labelled. Remote deletion can remain pending offline; received/downloaded copies cannot be recalled.

**Settings:** reopen **Safety setup & permissions**, preview a GPS SMS without sending it, explicitly confirm a separate real setup SMS, and adjust sensitivity/flashlight. Expand phone/privacy, siren/strobe, live server, GPS camera/photo sharing, automatic WhatsApp or audio setup as needed. Quiet mode overrides the app's siren/strobe. Disarm before sensitive changes, then re-arm so service permissions are prepared.

## Configure live location

No public tracking server is bundled. SMS coordinates work without that server; the browser live link requires one.

1. Deploy the included backend using [backend/README.md](backend/README.md), with its D1 migrations, private R2 binding and scheduled cleanup.
2. While disarmed, open **Settings → Live location & server → Advanced server setup**.
3. Save the HTTPS server origin only, for example `https://your-server.workers.dev`. No path, query, login or fragment. Debug builds additionally allow local development origins; release builds require HTTPS.
4. Tap **Check server connection**. Enable **Live location during SOS** after reading the disclosure. Enable GPS in Safety setup first.
5. With automatic SMS enabled, the private link is added to the emergency SMS when available. A contact can open it in a browser, see the latest fix/time/accuracy, and acknowledge.

Internet is required for uploads and viewing. Links expire within two hours of the original session start. An acknowledgement only means a link holder pressed a button, not that help is coming. Treat the link as private: anyone holding it can view the session and opted-in photo/audio. Disabling or changing servers resets dependent media/WhatsApp consents. Offline ending may leave the last position available until reconnection, closure or expiry. **Retry pending sharing closures** requests another retry. Workers close/retry existing sessions; they never start new background location/camera capture after process death.

## Recording and storage

Enable **Record during SOS** in Safety setup, or **Settings → Emergency audio & backup → Record audio during SOS**, and allow microphone before arming. Recording begins after a real countdown, not during idle monitoring or rehearsal. Android displays its microphone indicator. Phone calls, another recorder, device privacy controls or siren noise can interrupt/obscure audio.

Completed AAC clips are encrypted using an Android Keystore key in private no-backup storage. Clips are roughly one minute, limited to 1 MiB each; recording stops after 30 minutes or the 50 MiB local budget. Unfinished recording and playback use private temporary plaintext files. An interrupted process can lose the unfinished clip. Local clips older than seven days are removed when the app/cleanup actually runs; Android can delay work.

Audio backup requires a separately trusted, audio-enabled server and explicit consent. Completed clips retry uploads while enabled until original session expiry. Anyone holding the SOS link may listen until that expiry, including after I'm safe. Provider-managed cloud encryption is not end-to-end encryption. Disabled backup cancels pending uploads when processed. Delete in Audio to request remote removal; offline removal is delayed. Damaged deletion requests are isolated so other audio remains usable; encrypted recovery records expire after seven days when cleanup runs.

## GPS photos and automatic WhatsApp

Enable **GPS photo during SOS** with Camera access while disarmed, then arm from the visible app. A real SOS requests one rear image after the location attempt; it does not wait for a call to finish. The stamp includes real capture date/time/UTC offset, coordinates, fix age, accuracy, Plus Code and available address/altitude/travel direction. Missing or stale fields are labelled; address lookup may fail and no satellite map is fabricated.

Photos and metadata are encrypted locally, with a 20-photo/20 MiB budget and seven-day cleanup when app/scheduled maintenance runs. **Saved → GPS photos** offers view, share and delete. For new photos with a location, **View on map** opens the saved coordinates in a map app or browser. Manual WhatsApp sharing includes the same map link. Manual sharing creates a private JPEG cache copy, removed by deletion or cleanup after one hour when maintenance runs; Android can delay work.

**Share photo on SOS link** needs a separate opt-in and a checked photo-capable server. Queued uploads retry only while the same SOS remains active on this phone and before the original link expires. Deletion can retry after the SOS ends. Current opt-outs and deletion tombstones are rechecked before forwarding. Uploaded photos remain available until the original two-hour deadline, including after marking safe, unless deleted earlier. Local deletion queues remote removal using the original server credentials.

Automatic WhatsApp is off until the owner configures a sender and checks its connection. Choose official Cloud API (Business sender/templates) or explicitly consent to an **experimental linked-account relay** (owned WhatsApp account linked once on a continuously running private Node/Chrome host; no Business account/templates). The relay is unofficial, can break or cause account restrictions, and has not been linked/delivery-tested. Recipients can use either WhatsApp app and need no new Business account/browser pairing. Enable **Automatic WhatsApp alerts**, agreed contact numbers and separate GPS-photo/upload opt-ins before visibly arming. During SOS, alerts/JPEGs submit without any mobile Send/unlock action. Retries require that same active/consented SOS; process death stops ownership rather than restarting it. Ambiguous reserved events are not blindly resent. Sender acceptance is not receipt; external copies cannot be recalled. Follow [AUTOMATIC_WHATSAPP.md](AUTOMATIC_WHATSAPP.md).

Optional Direct browser alerts live under **Live location & server → Advanced server setup → Optional browser alerts**. They require a Web Push server and recipient opt-in, and never send into WhatsApp. See [DIRECT_ALERTS.md](DIRECT_ALERTS.md) for pairing, revocation, bounded retry and privacy details.

## Monitoring, permissions and battery

Monitoring is opt-in and visible. SafeShake prefers a wake-up accelerometer. On phones such as the Redmi Note 11, the default is a two-hour session and Home shows the deadline. For a longer session, disarm, turn on **Settings → Monitor beyond 2 hours**, then arm again. This renews the CPU wake lock while sensor readings continue and may substantially increase battery usage. An ongoing countdown or SOS can continue when sensing expires. This setting does not extend a live link or recording. After low-memory shutdown, reboot, force-stop or permission changes, reopen the app and re-arm. Check for the armed notification after sensor readings begin.

Notifications are required, including both app channels. On Android 13+, allow notification permission. Camera access serves the torch and separately opted-in SOS photos. Phone permission allows direct calls. SMS/location/microphone apply to selected features. No broad contacts, SMS history, call log, overlay, accessibility-service or background-location permissions are requested. Quiet access is a separate Android settings approval. After permission revocation, disarm, review setup and re-arm. Camera privacy/OEM rules, another camera app or a call can block capture even with permission; no universal locked-screen guarantee is claimed.

## Privacy, deletion and limitations

Contact names/numbers and preferences stay in ordinary private DataStore until removed/cleared. Motion samples are neither retained as history nor uploaded. The most recent SOS result/location link stays until replaced or cleared in **Phone checks & privacy**. No account, ads or analytics SDK. Android app backup is disabled. Read the bundled policy there; the public policy URL is still pending.

Uninstall/clear data removes local contacts, preferences, recordings, photos and keys; it does not recall SMS/WhatsApp, already placed calls, Meta media or downloaded copies. Remote deletion/closure may need retained credentials and reconnection. Backend expiry denies link access at the deadline, while physical cleanup/provider backups can take longer.

| Problem | Check |
|---|---|
| Torch fails | Allow Camera in setup; close camera apps; verify physical flash; try Test flashlight; arm and try two deliberate shakes then pause |
| Gestures missed | Armed notification, sensor, sensitivity, battery restrictions, two-hour fallback deadline |
| Call blocked | Phone access, valid primary contact, voice-capable phone, default calling SIM, signal and lock-screen/OEM behavior |
| SMS unavailable | SMS access, valid contacts, default SMS SIM, signal/carrier permission and charges |
| GPS missing | Location permission, precise access if desired, phone location on before arming; test outdoors |
| Live link absent | Deployed server, checked capability, consent, GPS prepared and internet |
| Quiet incomplete | Notification-policy access, protected/fixed-volume sounds; inspect phone DND and volumes |
| Recording missing | Optional recording enabled, mic privacy/access, prepared service, free space, calls/other recording apps |
| Photo missing | Camera opt-in/access, visibly re-armed service, camera privacy toggle, another camera app/call, free storage; check action result |
| Photo not shared | Separate photo sharing enabled, checked server capability, all migrations/private R2, active link and internet |
| WhatsApp not sent | Matching backend, Cloud credentials/templates or paired relay, gateway key, opted-in contacts on the server allowlist, active session and internet |

Automated and emulator evidence is reported in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md). Physical torch/gesture calibration, locked-screen calling, real carrier delivery, battery endurance and accessibility/OEM acceptance still require real devices. SafeShake is not an emergency-service dispatch guarantee.
