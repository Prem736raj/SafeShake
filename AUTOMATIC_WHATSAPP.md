# Automatic SOS WhatsApp — source 0.11.0

SafeShake now has two automatic sending transports. Both submit the location/private live page and separately opted-in GPS-camera JPEG to agreed saved WhatsApp numbers **without opening the mobile WhatsApp app, unlocking the sender phone, or tapping Send during SOS**. Recipients can use regular WhatsApp or WhatsApp Business. Manual sharing buttons remain optional conveniences and are not used by this automatic flow.

| Sender | One-time setup | Status |
|---|---|---|
| Official Cloud API | Business Platform account/sender, approved templates, server credentials and agreed recipients | Supported provider API; owner configuration still needed |
| **Linked-account relay** | Owner links a WhatsApp account once to a continuously running private Node/Chrome relay | **Experimental, unofficial**; no Business account/templates needed; can break or cause account restrictions |

The [latest source fixes](FIX_VERIFICATION.md) require an updated backend and Android client together. Every WhatsApp send must specify the approved transport. Upgrade both before enabling alerts. A changed sender mode fails closed. One disallowed number no longer prevents eligible numbers from being processed. No replacement APK was built. The Android 13 Redmi still runs 0.11.0. The updated relay reached a login prompt with a fresh profile, and the check stopped before pairing. No account has been linked or server deployed for this installation. Actual delivery is unverified.

## What runs during SOS

1. Before the emergency, grant chosen permissions, configure a sender and consented contacts, enable GPS photo/private photo sharing as desired, and arm while SafeShake is visible. Camera/location foreground access is prepared before locking; no permission prompt is requested during SOS.
2. Five full chops start the five-second cancel window. After it completes, selected calls/SMS, GPS and camera run independently. Automatic WhatsApp queues an initial alert with the available GPS fix/private live link. A GPS failure is labelled, never replaced by invented coordinates.
3. After one rear JPEG is captured/stamped and its separately authorized private upload completes, the photo worker automatically queues the image/caption to the same agreed numbers. It does not wait for the call to finish and cannot guarantee that an active call/another camera/privacy setting allows capture.
4. Network work checks active local SOS, original recipients, current opt-ins, sender mode, expiry and photo deletion again before submitting. An unavailable/unlinked relay is checked before reserving a send; work can retry while the original SOS is still active and unexpired. Sender-mode changes require fresh consent. Ledgers prevent blindly resending ambiguous attempts.

The initial message includes coordinates, accuracy/fix time, a map link and the private live page where available. The later message attaches the actual stamped JPEG. The live page updates while SOS remains active; this is not WhatsApp's native live-location attachment. Sender acceptance does not prove recipient receipt/read. A submitted message, WhatsApp copy or download cannot be recalled by ending SOS or deleting the app photo.

## Linked-account setup without a Business account

Use a machine you control that can stay awake and online, with persistent private storage, **Node.js 24+** and an updated **Google Chrome**. The Cloudflare Worker cannot itself run this browser; the relay is a separate process. Do not run Chromium as root or disable its sandbox to make hosting work.

1. In `whatsapp-relay`, run `npm ci --ignore-scripts`. Browser downloads/package scripts stay disabled. The pinned tree substitutes `puppeteer-core` and patched archive/parser dependencies; the owner supplies Chrome explicitly. See [whatsapp-relay/package.json](whatsapp-relay/package.json) and the lockfile. Browser/API compatibility must still be checked on the actual machine.
2. Copy `.env.example` to private `.env`. Set `SAFESHAKE_BACKEND_ORIGIN` to the real deployed HTTPS SafeShake origin, `CHROME_PATH` to the installed Chrome executable, and `WHATSAPP_ALLOWED_RECIPIENTS` to at most five agreed `+countrycode...` numbers. Do not use fake/example numbers for real sends.
3. Create a private random 32–256 character URL-safe `WHATSAPP_RELAY_KEY`; use it only between your backend and relay. Keep it separate from `WHATSAPP_GATEWAY_KEY`, which the phone uses for its configured backend. Never put either real secret, browser profile or `.env` into source control/chat/screenshots.
4. Run `npm start` from that directory. It listens on `127.0.0.1:8734` only. Its console shows state and the local path of `.data/link-qr.png` when linking is required; it does not print the QR contents or serve an account-login page publicly. Open that private image locally. In your owned WhatsApp account, use **Linked devices → Link a device** and scan it. This is the one-time setup that requires user interaction before an emergency. Never link an account you do not control.
5. Wait for **Owned WhatsApp account linked. Relay is ready.** The QR file is removed on connection where possible. The private browser profile under `.data/account` persists login/session data and can include chats/media. Restrict OS access to this directory and protect the machine. The ledger stores only request/event hashes, expiry and outcome, not a second media archive. Do not delete the profile or stop/sleep the machine if relying on it for alerts.
6. Place the loopback service behind an owner-operated HTTPS reverse proxy. Keep logs free of request bodies/authorization/reader links. For example, a Caddy host you control can proxy to `127.0.0.1:8734` with upstream Host `127.0.0.1:8734`. Do not expose the Node port directly, disable TLS, or publish its private data/QR directory. Configure `RELAY_PUBLIC_HOST` only if the proxy preserves that exact host. The relay accepts its own key, fixed backend and fixed recipients; it is not an arbitrary send-message endpoint.
7. On the SafeShake backend, set:

   ```text
   WHATSAPP_TRANSPORT=linked_device
   WHATSAPP_RELAY_ORIGIN=https://YOUR_OWN_RELAY_HOST
   WHATSAPP_RELAY_KEY=<private server-to-relay key>
   WHATSAPP_GATEWAY_KEY=<different private phone-to-backend key>
   WHATSAPP_ALLOWED_RECIPIENTS=<the same agreed international numbers>
   ```

   Keep both keys as deployment secrets. In this mode Meta access-token/sender-ID/template variables are not required. Apply the normal D1 migrations/private R2/expiry/cleanup configuration in [backend/README.md](backend/README.md), then deploy through the owner's accounts. This source work did not deploy anything.

8. Disarm SafeShake. Save/check the HTTPS backend under **Settings → Live location & server**. Enable SOS location and live sharing with consent. Under **Automatic WhatsApp alerts → Sender account & gateway setup**, save the phone-to-backend gateway key and tap **Check sender connection**. The result must identify the experimental linked account as connected. Read the warning and enable it. Selecting a different sender transport later needs fresh consent.
9. In Contacts, save the intended international numbers and enable **Automatic WhatsApp alerts** only after those people agree. Keep the backend and relay allowlists consistent. Enable **GPS photo during SOS** and **Share photo on SOS link**, allow Camera and arm visibly. Recipients do not pair a browser, install SafeShake or obtain a Business account for WhatsApp delivery.
10. Arrange an actual SOS test with consenting recipients after a build/device test is authorized. Verify the initial location/link and later JPEG on their phones, first open and then locked. Check failure/duplicate/stop/photo-delete behavior separately. The rehearsal screen deliberately performs no real sends or capture.

The server's `/v1/whatsapp/status` checks the linked relay connection with the configured phone-to-server key; a capability flag alone only confirms configuration. The Node relay's `/v1/status` and `/v1/send` require the separate relay key. These checks do not prove real recipient delivery.

## Limits and removal

- This library is [not affiliated with WhatsApp and warns of account blocking](https://docs.wwebjs.dev/). Do not treat the relay as a supported official integration. The [official Cloud API sender](https://www.postman.com/meta/whatsapp-business-platform/documentation/wlk6lh4/whatsapp-cloud-api) remains available if you need the supported provider route. Switching is explicit; the app never silently falls back to another sending account.
- Internet is required on the Android sender for GPS/photo uploads and on the relay for WhatsApp. Phone battery/OEM settings can interrupt the armed service; a camera-busy call, privacy toggle, revoked access or locked-screen OEM restriction can prevent the photo. No code can truthfully guarantee every feature on every locked phone.
- A timeout after submission can still produce an eventual message. It remains unconfirmed, and the system does not blindly retry that reserved event. It cannot retract a request already given to WhatsApp.
- Marking Safe/Stop prevents new locally authorized sends and closes the backend session when reachable; in-flight requests/recipient copies remain outside recall. Removing/unchecking a contact blocks future local submissions; remove it from both server allowlists as well. Link access retains its original two-hour expiry; local encrypted photo cleanup is seven days when maintenance runs.
- To disconnect the relay account, revoke its linked device in WhatsApp, stop the relay, and turn off automatic WhatsApp in SafeShake. Review/remove the private browser profile under the owner's OS controls when no longer needed. Profile/chat/media retention is separate from SafeShake's media/ledger cleanup.

See [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md) for code checks and unverified behavior, and [build notes](release/SafeShake-0.11.0-NOTES.md) for the newly authorized APK.
