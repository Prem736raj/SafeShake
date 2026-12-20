# WhatsApp apps and optional Direct — updated for source 0.11.0

For unattended SOS without a Business account, see the new **experimental owner-linked account relay** in [AUTOMATIC_WHATSAPP.md](AUTOMATIC_WHATSAPP.md). It sends without mobile Send/unlock during SOS after prior owner linking, and has explicit unofficial/account-risk limitations. The mobile sharing interface described below still requires Send. Direct browser notifications remain a separate optional route.

**No new APK has been built.** These features are implemented in source for the next authorized build. Existing 0.8.0 APKs do not contain them. No public server, operational Web Push keys, recipient browser pairing or real notification delivery has been configured/tested here.

| Route | What happens | Initial setup |
|---|---|---|
| WhatsApp / WhatsApp Business mobile apps | Opens a contact chat, GPS/link message or stamped photo for review and Send; choose the app when both are installed | Install either app; a full international number for direct chat; Camera/location access for the selected source feature |
| **SafeShake Direct** | Automatically notifies paired contacts during SOS; a later notification announces an uploaded photo | Deploy the included HTTPS/Web Push server; each contact opens a one-use invite and enables notifications |
| Automatic WhatsApp gateway | Automatically submits approved location/link and image templates to saved numbers; recipient may use either WhatsApp app | Sending side: Business Platform account/sender, approved templates, Meta token/gateway key. Recipients: existing WhatsApp number, agreement and server allowlist; no Business account/browser pairing |

The supported automatic WhatsApp route is the configured sender gateway. It addresses a recipient's phone number, not a choice of receiving app. A person with different numbers in both apps can save/opt into each number; one number is not automatically sent twice. Installing the WhatsApp Business mobile app does not by itself configure a Cloud API sender. Building another SafeShake channel cannot add an unattended-send API to either mobile app.

Direct is an optional separate browser channel under advanced setup. It uses Web Push and the existing private page, not a WhatsApp chat or native WhatsApp live-location attachment. It is not required for recipients of the automatic WhatsApp gateway.

## Use regular WhatsApp

1. In **Contacts**, tap **WhatsApp** beside a saved contact. Choose WhatsApp or WhatsApp Business if both are installed. **Open chat** opens the validated `+countrycode...` number in that app. **Share my location** obtains a bounded location attempt and prepares labelled GPS/time/accuracy/map text. Grant Location in Safety setup first. Ordinary location sharing does not invent an emergency.
2. During active SOS, **Home → Share SOS in WhatsApp** prepares available SOS GPS/private-link text. It uses a recent available fix rather than waiting for new GPS. Choose a recipient and tap Send. The live-sharing card also has **Share link in WhatsApp**.
3. In **Saved → GPS photos**, tap **Share in WhatsApp** for a stamped photo. Choose the installed app if needed, select the chat and tap Send. Its caption uses that photo's own time/details, never a newer SOS's link. An encrypted photo is exposed only as a scoped temporary read-only content URI; a private cache copy is removed by deletion/retention work.

No Business Platform account, gateway key or server is required for a normal chat, standalone GPS message or local photo share. A live browser link still needs the tracking server. Missing apps/invalid numbers show an explanation. Opening a share is never reported as confirmed sending/delivery. No mobile sharing UI is launched automatically by SOS background work. Configure automatic sending under **Settings → Automatic WhatsApp alerts → Sender account & gateway setup** using [the backend guide](backend/README.md#starting-without-a-business-account).

## Set up automatic SafeShake Direct alerts

1. Deploy the included backend on an HTTPS origin you control. Apply **all seven D1 migrations**, including `0007_direct_alerts.sql`. Configure Web Push `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` and `VAPID_SUBJECT` following [backend/README.md](backend/README.md). Generate these through the established `web-push` library; keep the private key on the server. Photo sharing additionally needs private R2 and the documented cleanup/lifecycle configuration.
2. Disarm SafeShake. Save/check that origin under **Settings → Live location & server**, enable SOS location and consent to live sharing. The server must advertise `directAlerts: true`. No shared sender key is entered into the APK: the phone creates and encrypts its own independent, server-bound sender identity/secret during explicit setup.
3. Under **Contacts**, expand **Direct alerts → Invite** for each agreed contact. Create the private ten-minute, single-use invite. Share it through **Invite in WhatsApp** (regular WhatsApp, then Send) or the normal share sheet. Send it only to that contact; anyone claiming the invite can receive future SOS links until revoked.
4. The contact opens the link in a supported browser on their phone, verifies who sent it and taps **Enable SOS notifications**. They grant the browser's notification prompt. They do not need a Business account or another Android app. Some browsers/platforms may require adding the web app to the home screen. Permission, browser support and internet remain necessary.
5. Back in SafeShake, tap **Check** for the contact, then open **Settings → Live location & server → Advanced server setup → Optional browser alerts → Check paired contacts**. Confirm saved contacts are paired. Enable **SafeShake Direct** after consent. For image alerts, separately enable GPS photo and private photo sharing. These steps are for browser delivery only; automatic WhatsApp recipients skip them.
6. Arm from the visible app and arrange a test with an agreed recipient. Five full chops and the completed countdown queue an initial Direct alert. The sender need not open WhatsApp or touch the phone at SOS time. The contact's notification opens the original private GPS/media page; a photo-ready notification follows an authorized successful upload. The existing page lets them load the photo and acknowledge. Acknowledgement is not emergency dispatch or a guarantee of help.

Newly paired/replaced browsers do not receive an older SOS that started before that pairing. A Direct contact is an opaque ID; phone numbers and contact names are not uploaded for pairing. Browser subscriptions are scoped to the owner, and a session is bound to one sender. Provider acceptance, failure and unknown status are shown separately; unknown provider attempts are not blindly resent.

## Stop, revoke and retry

- Turn off **SafeShake Direct** to cancel future/queued Direct alerts when processed. Disabling SOS location/live sharing or changing servers resets its consent. Photo capture/upload remain separate choices.
- **Contacts → Direct alerts → Stop** persists a revocation immediately and blocks that contact locally while server removal retries. Removing a saved contact also persists this removal first. Keep the app/data until queued removal succeeds; check the action result after reconnecting. Repeated access errors may need fixing the server and tapping Stop again.
- The contact can use **Stop all saved SafeShake alerts** on the invite page or revoke site notification permission. The page retains removal controls if the server cannot confirm cancellation, so an offline failure is not described as completed.
- Queued initial notifications retry with internet only while the original session remains active, unexpired and consented. Work reuses stored credentials/recipient IDs; it never re-arms sensing or starts new location/camera capture. Pending photo notifications recheck local stop/deletion/current consent. Calls/SMS/other enabled channels continue independently of Direct failures.
- Initial/photo attempts are deduplicated per session/contact/event. No notification contains the JPEG itself or a second location history: it grants access to the existing expiring page. The notification preview stays generic.

Private SOS links expire within the original two-hour window. Already committed media can remain accessible until that deadline after Safe/Stop; an already submitted notification or downloaded image cannot be recalled. Recipient pairing remains until revoked or the sender has been inactive for 90 days and cleanup runs. Invitation/removal markers and attempt records have bounded cleanup. Clearing/uninstalling loses local sender/removal credentials; recipients can still unsubscribe and backend inactivity cleanup applies.

## Verify on actual phones

Check browser notification receipt with the tab closed, sender screen open/locked, network loss/recovery, permission denial/revocation, contact removal, duplicate requests, cancel/Safe, expired links and photo deletion. A configured HTTPS server and consented recipient are required for this acceptance test. Browser/OS/network settings can delay or block push; no guaranteed locked-phone capture, notification delivery, call connection or absolute silence is claimed. Keep configured carrier SMS/calling as additional routes.

The source checks and their limitations are recorded in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md). See [USER_GUIDE.md](USER_GUIDE.md) for the rest of the app and [SOS_PHOTO_SETUP.md](SOS_PHOTO_SETUP.md) for GPS-camera/Business configuration.
