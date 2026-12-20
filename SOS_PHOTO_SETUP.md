# SOS, GPS camera and automatic WhatsApp — updated for source 0.11.0

Automatic sending now supports an **experimental linked-account relay** as an alternative to the Cloud Business sender described below. It needs owner linking once and an always-on private Node/Chrome host, can break/cause account restrictions, and has no real delivery acceptance yet. Both automatic transports run without opening WhatsApp, unlocking or tapping Send during SOS after permissions/arming/setup. See [AUTOMATIC_WHATSAPP.md](AUTOMATIC_WHATSAPP.md).

Publisher: **realbon labs** • **realbonlabs@gmail.com**.

The 0.11.0 development APK predates these [source fixes](FIX_VERIFICATION.md). New photos with a fix have a map action in Saved, using the encrypted capture coordinates. Address availability depends on the phone geocoder. SafeShake does not automatically fetch third-party map tiles. Automatic sharing requires the updated backend and the approved sender. A recipient can use either WhatsApp app.

## What a real SOS does

1. Arm Safety Mode while SafeShake is visible. Two deliberate chops followed by a pause toggle the torch. Five **complete back-and-forth chops** in one continuous burst start the five-second cancellable SOS countdown. A return stroke belongs to its chop; it is not another shake. Gaps over about one second reset the burst.
2. At activation, the selected primary-contact call is requested independently. The app submits an initial SMS to valid contacts using a recent available fix, or explicitly says location is unavailable. New GPS acquisition and camera work do not delay that initial SMS.
3. The app can submit **one additional SMS** if a useful GPS fix or private live link becomes available. Each SMS may have multiple carrier parts/charges. Failed or unconfirmed submissions are not blindly resent. Submission status is separate from recipient delivery.
4. With camera consent and visible arming preparation, one rear photo is requested after the location attempt and a short best-effort address lookup. It does not wait for a phone call to finish. If location/camera is unavailable, the app reports that; calls and messages continue independently.
5. A separately opted-in upload queues the photo on the private SOS link. The configured gateway can automatically send one initial WhatsApp template and one later image template to each opted-in, server-allowlisted number, received in whichever WhatsApp app that number uses. Both phone and sending-server consent/configuration must be present.

The shared live location is SafeShake's browser page. SMS carries text/map links; it cannot automatically attach this JPEG. The Business template carries coordinates/time and the private page, followed by the actual stamped photo when available. This is not a native WhatsApp live-location attachment and does not silently control the personal WhatsApp app.

## Fix “Message: Off / Not ready” first

1. Disarm. Open **Settings → Safety setup & permissions**. Select automatic SMS, SOS location and any other desired actions.
2. Tap **Allow selected permissions**, grant SMS/location and return. Android requires user approval; it cannot grant these permissions at installation. No permission prompt is launched during real SOS.
3. Add a valid trusted contact under **Contacts**. Select the default SMS SIM in phone settings; on a dual-SIM phone, “ask every time” is not suitable for unattended sending. Confirm a working SIM, cellular service and carrier SMS access.
4. Return to Home. **Message** should be ready. A selected action whose permission was denied stays visibly unready instead of silently switching off.
5. In Settings, **Send setup SMS** is a separate real-message test: review the named recipient, confirm, and check their phone. It may incur charges. Gesture Test and SOS rehearsal never send real alerts.

An SMS failure now includes a useful reason when Android supplies it, such as no service, radio off, SIM/network trouble or blocked access. No callback within 20 seconds is labelled unconfirmed. Android submission callbacks are not delivery/read receipts.

## Enable the built-in GPS camera

1. While disarmed, grant Camera in Safety setup. Select **GPS photo**, or enable **Settings → GPS camera & photo sharing → GPS photo during SOS**, and review its consent.
2. Enable SOS location and phone location. Precise access improves the fix where available. Arm from the visible app so its camera/location foreground service is prepared before locking.
3. A real SOS requests one photo. The stamp uses actual capture date/time and UTC offset, coordinates, fix age, accuracy, Plus Code, and available address/altitude/travel bearing. Missing, stale or future-dated location is labelled. Address lookup is bounded and may be unavailable. No address, altitude or satellite map is invented or copied from the reference image.
4. Open **Saved → GPS photos** to view, manually share or delete the photo. Audio is under **Saved → Audio**. Completed photos and metadata are encrypted in private no-backup storage, limited to 20 photos/20 MiB, with seven-day cleanup when the app or scheduled work runs.

Android camera privacy controls, another camera app, an active call, OEM restrictions, revocation or process death can block capture. Arming while visible is required for prepared background access under [Android's foreground-service rules](https://developer.android.com/develop/background-work/services/fgs/service-types). Actual open/locked behavior on the reported Redmi Note 11 is unverified. The app does not bypass the lock screen or restart camera capture after force-stop/reboot.

## Configure private photo sharing

1. Deploy the included HTTPS backend using [backend/README.md](backend/README.md): actual D1 ID, **all six migrations**, private R2 binding and scheduled cleanup. Keep public bucket access disabled and configure the documented orphan-expiry safeguard.
2. Save the HTTPS origin under **Settings → Live location & server**, tap **Check server connection**, review consent and enable live sharing. A placeholder/sample origin is not a working deployment.
3. Under **GPS camera & photo sharing**, separately enable **Share photo on SOS link**. Photo capability must be ready for that server. This also prepares the stored photo for an optional WhatsApp image template.

Anyone holding the private reader link, and the configured server operator, can access shared media until the original two-hour deadline, including after “I'm safe”. Ending SOS stops further capture/location, but does not recall a sent message or delete an already shared photo immediately. Delete a photo under Saved to queue remote deletion using its original server credentials; offline deletion can be delayed. Current consent, contact opt-ins and deletion state are rechecked before forwarding. Already submitted external requests cannot be recalled.

## Start automatic WhatsApp without an existing Business account

Follow the complete [Business account and gateway walkthrough](backend/README.md#starting-without-a-business-account). The required owner steps are:

1. Create/select a Meta business portfolio, developer app, WhatsApp Business Account and controlled Business sender number using [Meta's Cloud API setup](https://www.postman.com/meta/whatsapp-business-platform/documentation/wlk6lh4/whatsapp-cloud-api). Record its **Phone number ID**, which is different from its visible phone number. Configure an appropriate ongoing messaging access token on the server.
2. Obtain approval for a text template and an image-header template. Both use exactly the three body parameters documented in the backend guide: location, fix time/accuracy and private SOS link. The photo template additionally uses an IMAGE header. Do not assume the sample names are approved.
3. Obtain recipient opt-in and add at most five full international `+countrycode...` numbers to the server's `WHATSAPP_ALLOWED_RECIPIENTS`. Business-initiated alerts must follow [WhatsApp's messaging policy](https://whatsappbusiness.com/policy/).
4. Configure the sender ID, Meta token, template names/language and Graph version on the server. Generate a private random **32–256 character URL-safe gateway key** (`A–Z`, `a–z`, digits, `_`, `-`). The Meta token stays server-only; the installation gateway key is saved encrypted and bound to the app's configured server origin.
5. Deploy, then verify the server advertises `tracking`, `photoBackup` and `whatsapp`. Capability checks validate local configuration/schema; they do not prove Meta approval or delivery.
6. In **Contacts**, enable **Automatic WhatsApp alerts** only for agreed numbers. Open **Settings → Automatic WhatsApp alerts → Sender account & gateway setup**, save the same gateway key, tap **Check gateway connection**, then review consent and enable alerts. For images, enable both GPS photo and private photo sharing. Recipients may use regular WhatsApp or WhatsApp Business; neither app needs a new recipient Business account.
7. Arrange a real SOS test with a consenting recipient and verify the initial alert, live page and stamped image on their phone. API-accepted, failed and unconfirmed/already attempted states are distinct. The server deduplicates attempts; an ambiguous provider timeout does not trigger a second Meta send.

Provider/template fees may apply. Meta and recipients receive the image, selected number, location/time and reader link. Deleting SafeShake's local/server photo does **not** recall WhatsApp messages, remove Meta's retained media or erase recipient copies. Without the required owner configuration, WhatsApp remains off/unconfigured; configured call/SMS/local-photo actions can still operate independently.

## Check before relying on the app

Use **Test → Start test** first: verify sensor sample count, movements and both gesture outcomes. Then test deliberate and ordinary movement open/locked on the actual phone, with contacts who agreed to a real SOS test. Verify physical torch, default SIMs, recipient SMS receipt, GPS accuracy, camera privacy, uploaded image, WhatsApp receipt and cancel/safe behavior separately. Quiet mode requests supported muting/restoration; Android-protected sounds and call audio can remain audible.

Code/backend checks and their exact limits are recorded in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md). No real calls, SMS or WhatsApp messages were sent by the automated checks, and no production resources were deployed.
