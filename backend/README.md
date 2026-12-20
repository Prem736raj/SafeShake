# SafeShake tracking, private media, Direct alerts and WhatsApp gateway

Requires Node 24+. The Worker uses D1, a private R2 bucket, and the two rate-limit
bindings in `wrangler.jsonc`. Deployment still requires the owner's real D1 ID,
Cloudflare resources and access; the checked-in database ID is a placeholder.

## Local checks

```powershell
cd backend
npm ci
npm test
npm audit
npm run dev
```

The development server binds only to `127.0.0.1:8787`; its SQLite/media files are
under ignored `.data/`. In another terminal, `npm run test:http` exercises it.
`npm test` also runs the HTTP lifecycle against an ephemeral loopback server,
alongside the policy, browser, expiry, cleanup, photo and audio tests. The
WhatsApp and Direct suites inject mock transports and never contact Meta,
browser push services or real recipients. Direct tests use ephemeral in-memory
library fixture keys, never deployment credentials.
These checks use synthetic media containers, not camera decoding, real speech
or a production account.

For the actual local Worker/D1/R2 runtime:

```powershell
npx wrangler d1 migrations apply safeshake-sessions --local
npx wrangler dev --local --port 8789 --ip 127.0.0.1
# Another terminal:
node test/http-smoke.mjs http://127.0.0.1:8789
```

Apply **all seven migrations**, including `0005_photos.sql`,
`0006_whatsapp_attempts.sql` and `0007_direct_alerts.sql`, before using all
features. D1 tracks migrations
itself. The Node adapter has its own
transactional migration ledger so reopening an existing local database does not
rerun `ALTER TABLE` statements. Previously applied migrations 1–3 are idempotent
and can be adopted into that ledger.

## Setup readiness

`GET /health` is a process-liveness check. `GET /v1/capabilities` separately probes
the required DB schema, rate-limit bindings and R2 list access without writing
test media, contacting Meta or returning object metadata. Example without
optional WhatsApp/Direct credentials:

```json
{
  "apiVersion": 1,
  "ready": true,
  "capabilities": {"tracking": true, "audioBackup": true, "photoBackup": true, "whatsapp": false, "directAlerts": false},
  "photo": {"maxBytes": 2097152, "maxPerSession": 1},
  "whatsapp": {"maxRecipients": 5, "maxInitialPerRecipient": 1, "maxPhotosPerRecipient": 1, "acceptedMeaning": "api_accepted_not_delivery"},
  "direct": {"maxContacts": 5, "acceptedMeaning": "provider_accepted_not_delivery"},
  "session": {"maxDurationMs": 7200000, "maxClockSkewMs": 60000, "tokenVersion": 1},
  "checks": {"database": "ok", "audio": "ok", "photoSchema": "ok", "whatsappSchema": "ok", "whatsapp": "unconfigured", "directSchema": "ok", "direct": "unconfigured", "limits": "ok"}
}
```

The endpoint returns 503 when full readiness fails, with safe status codes such
as `unconfigured` or `unavailable` and individual capability flags. For example,
DB/rate limits can support tracking while unavailable R2 disables photo/audio
backup. A missing photo or WhatsApp migration has its own capability flag and
does not disable tracking/audio. Unconfigured optional WhatsApp does not make
otherwise ready tracking/media fail; configured WhatsApp with a missing ledger
does return partial readiness. Its flag confirms local configuration/schema,
not business approval, token validity, provider availability or delivery.
Readiness does not replace end-to-end acceptance on the deployed service.

Direct is separately optional: missing Direct configuration/schema sets
`directAlerts: false` and does not disable existing tracking or media readiness.
Neither a capability probe nor provider acceptance confirms recipient delivery.

## SafeShake Direct: automatic alerts without WhatsApp Business

Direct is SafeShake's own opted-in **browser notification channel**. Contacts
open a private invite once and choose to enable alerts. A real SOS then submits
a generic push notification with the existing private live-location/photo link.
It does not send inside personal WhatsApp or require a Meta/Firebase project.
The owner still needs this compatible HTTPS server and its actual resources.
Regular WhatsApp can be used to share the invitation manually during setup.

The implementation uses pinned `web-push` **4.0.0** for standard request
generation/encryption and `fetch` for bounded, no-redirect provider submission.
The established [Cloudflare Web Push example](https://github.com/cloudflare/agents/blob/main/docs/agents/push-notifications.md)
describes VAPID/service-worker setup. Browser/OS notification permission, push
service, internet and battery restrictions affect availability; a closed tab is
supported, but force-stop, revocation, offline devices and expiry can prevent
delivery. Read the [Push API documentation](https://developer.mozilla.org/en-US/docs/Web/API/Push_API).

### Owner setup

1. Configure the real D1 ID/private R2 bucket, apply all seven migrations, and
   keep the existing 15-minute cleanup schedule. The checked-in D1 ID remains
   a placeholder; local code does not provision or deploy an account.
2. Generate the service's VAPID key pair in the owner's controlled environment:

   ```powershell
   npx --no-install web-push generate-vapid-keys --json
   ```

   This is an **owner-run setup command**, not something the app performs.
   Preserve the pair privately; changing its public key invalidates existing
   browser subscriptions and requires re-pairing. Never paste the private key
   into Android, source control, screenshots or public chat.
3. Set `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` and `VAPID_SUBJECT` on the server.
   The subject may be `mailto:realbonlabs@gmail.com`. Provision the private key
   with `npx wrangler secret put VAPID_PRIVATE_KEY`; set the public key/subject
   through owner-controlled deployment configuration. Local Node/Wrangler read
   the ignored `.dev.vars`; `.dev.vars.example` contains blank placeholders.
4. Deploy the owner's configured service. `GET /v1/capabilities` should show
   `directAlerts: true`, and `GET /v1/direct/config` should return only
   `{ "enabled": true, "publicKey": "<public VAPID key>" }`. These checks
   confirm local configuration/schema, not delivery.
5. In SafeShake, save/check that HTTPS origin and enable live location/photo
   sharing as desired. Enable Direct alerts separately. The app creates its
   own random per-installation owner ID/secret and stores them encrypted for
   that origin. This is not a shared global sender key and does not reuse an
   SOS's two-hour reader/writer tokens.
6. For each intended trusted contact, create a Direct invitation and share it
   privately, for example through regular WhatsApp during setup. Invitations
   expire after **10 minutes**, are single-use, and must reach the intended
   person. Possession of an invitation is not proof of telephone identity.
   A replacement invalidates its old invite while preserving an already paired
   browser until the new recipient explicitly claims it.
7. The contact opens the invite in a supported HTTPS browser, taps the page's
   enable button and chooses Allow for notifications. The page confirms the
   pairing only after the server confirms enrollment. Contacts can reopen
   `/direct` on that browser to stop their saved alerts. No permission is
   requested merely by opening the link.
8. Arrange an SOS acceptance test with consenting recipients, first open and
   then with phones locked/tab closed. Check provider status, actual
   notification, private location page, photo, acknowledgement, revocation
   and two-hour expiry separately. The gesture rehearsal sends nothing.

No operational VAPID keys, real subscriptions, deployment or actual push
delivery have been supplied/performed by the local implementation work.

### Direct API and credential separation

Owner IDs/contact IDs are canonical lowercase UUIDs. Owner, invite and recipient
management secrets are independent 43-character URL-safe random credentials.
Owner/contact names and phone numbers are not uploaded by Direct. The owner
secret and invite/manage credentials are stored as hashes in D1; subscriptions
include the private push endpoint and public browser key/auth material needed
for delivery and stay in private provider-managed storage. Server operators can
access this state; it is sensitive and must not appear in logs.

| Request | Authentication | Result |
| --- | --- | --- |
| `POST /v1/direct/owners` | JSON `{id, secret}` | Idempotent owner registration; creation rate-limited |
| `GET /v1/direct/owners/{ownerId}/contacts` | Owner Bearer | `{contacts:[{id,status:"invited"\|"paired",expiresAt?}]}` |
| `POST /v1/direct/owners/{ownerId}/contacts/{contactId}/invite` | Owner Bearer; JSON `{}` | `{inviteUrl,expiresAt}`; maximum five active channels |
| `DELETE /v1/direct/owners/{ownerId}/contacts/{contactId}` | Owner Bearer | Revoke channel and its pending invites |
| `GET /v1/direct/config` | Public | Public VAPID key only when Direct is configured and schema ready |
| `POST /v1/direct/subscribe` | Invite Bearer; JSON `{subscription,manageToken}` | `{contactId,manageToken}` after explicit recipient opt-in |
| `DELETE /v1/direct/subscription` | Recipient manage-token Bearer | Idempotent recipient cancellation |
| `POST /v1/sessions/{readerToken}/direct` | Session writer Bearer plus `X-Direct-Key: ownerSecret` | Submit selected paired channels for this active SOS |

All JSON request bodies require `Content-Type: application/json` and are bounded
to 4096 bytes, including streaming bodies. A supplied `Origin` must exactly
match the server origin; there is no cross-origin cookie/CORS enrollment route.
The browser stores its random management token **before** enrollment. An
identical invite/subscription/manage-token retry can confirm a response lost in
transit without creating a second pairing. Different claimants cannot reuse
the invite. Recipient cancellation first writes an 11-minute tombstone, so an
in-flight/unknown claim cannot publish after cancellation. Revocation remains
available if VAPID sending configuration is removed.

Direct SOS submission body:

```json
{"ownerId":"owner-uuid","contactIds":["contact-uuid"],"photoId":"optional-committed-photo-uuid"}
```

Use real UUIDs in requests. Omit `photoId` for the initial notification. The
server derives the private link from this authenticated SOS, rejects arbitrary
messages/URLs/destinations, binds the SOS to one owner, and accepts only that
owner's currently paired channels. The pairing must predate the reader token's
embedded issuance time; newly paired contacts cannot receive a queued old SOS.
Legacy unversioned SOS links remain readable but cannot send Direct alerts.

An atomic ledger reserves one initial and one photo event per session/contact
**before** provider contact. Replies contain
`{results:[{contactId,status,previousStatus?}],acceptedMeaning:"provider_accepted_not_delivery"}`.
In mixed batches, IDs without eligible pairings return `not_paired` and do not
consume attempts. Eligible contacts still get their own result. If no ID is
eligible the request returns 403. Other statuses are `accepted`, `failed`,
`unknown` or `already_attempted`. A provider
timeout, 5xx/429, process interruption or ambiguous response is not blindly
resent; duplicate client requests return the reserved result. HTTP acceptance
does not confirm device receipt or help. Dead provider 404/410 subscriptions are
removed without disturbing another contact's subscription.

Only recognized HTTPS push service endpoints are accepted: FCM, Mozilla,
Apple Web Push and Windows notification service, with restricted host/path
shapes, bounded keys/URLs and no redirect following. No arbitrary server URL
or phone number can become an outbound notification destination.

The final outbound snapshot rechecks owner/channel/revocation, active session,
original expiry and committed/non-deleted photo. Push carries a bounded generic
title/body, version/event ID, original deadline and `<origin>/track#reader` link;
it does **not** duplicate GPS or JPEG media into a push archive. No raw reader
credential is persisted by Direct. The service worker uses generic previews,
opens only a validated same-origin private link after a tap, and rejects expired
payloads/clicks. Already submitted notifications and recipient copies cannot be
recalled. Existing media access/privacy/expiry rules still apply.

Owner API activity refreshes `last_used`. An owner inactive for **90 days** and
its pairings are removed by scheduled cleanup; re-pairing is then required.
Expired invites/revocation tombstones and attempts for removed SOS sessions are
pruned in bounded batches, with interrupted cleanup reconciled. The recipient
page retains only its revocation controls in browser storage, not a history of
reader links or media. Keep actual provider retention and operational failures
in the published policy/acceptance records.

## Private emergency photo API

The app captures and GPS-stamps its JPEG on-device. The server stores it without
calling an external map, geocoder or image processor. Use the existing SOS
session and reader/writer credentials; creation must succeed before uploading.

| Request | Authentication | Result |
| --- | --- | --- |
| `PUT /v1/sessions/{readerToken}/photos/{uuid}` | Writer Bearer | Reserve/upload one JPEG |
| `GET /v1/sessions/{readerToken}/photos` | Reader Bearer | Photo metadata and relative API URL |
| `GET /v1/sessions/{readerToken}/photos/{uuid}` | Reader Bearer | Private JPEG bytes |
| `DELETE /v1/sessions/{readerToken}/photos/{uuid}` | Writer Bearer | Delete bytes and retain terminal tombstone |

Upload with `Content-Type: image/jpeg`, `X-Captured-At` in epoch milliseconds,
and the JPEG bytes as the body. Both declared and streamed sizes are capped at
2 MiB. Capture time must be within the previous two hours, with 60 seconds of
future clock tolerance. Only an active, unexpired SOS accepts a new upload.
The endpoint checks JPEG boundary markers; it does not certify the scene,
embedded coordinates, GPS accuracy or authenticity of the image.

There is one reserved photo UUID per session. A retry must match the original
UUID, capture time, size and content. Owner deletion is terminal even if it
arrives before the upload: a delayed retry cannot restore the photo or switch
to a different UUID. Photo storage shares the private `AUDIO` R2 binding under
`photos/{reader_hash}/{uuid}`. The binding name preserves existing deployments;
its bucket must stay private.

Metadata responses have this shape:

```json
{"expiresAt": 1234567890000, "photos": [{"id": "uuid", "capturedAt": 1234567800000, "bytes": 150000, "url": "/v1/sessions/readerToken/photos/uuid"}]}
```

An SMS cannot carry this JPEG through the automatic text-only SMS API. The SMS
contains the same private SOS link; its page has a manual **Load emergency
photo** button. It never fetches image bytes before a click. Authentication,
no-store responses, a restrictive CSP and blob-only image rendering protect the
viewer. The page removes image bytes/URLs on expiry and rejects downloads or
metadata that finish after expiry.

Safe/Stopped ends live position updates. A photo already committed remains
available until the original SOS expiry, just like shared audio. An unfinished
photo upload cannot publish after Safe/Stopped. Owner deletion removes the
server object immediately; expiry denies further reads and cleanup removes
stored bytes/metadata. Recipients' existing downloads cannot be recalled.

## Optional automatic WhatsApp gateway

Source 0.11.0 also has an **experimental owner-linked WhatsApp Web relay** for
automatic SOS without a Business account. Set `WHATSAPP_TRANSPORT=linked_device`
with `WHATSAPP_RELAY_ORIGIN` (HTTPS origin only) and separate server-only
`WHATSAPP_RELAY_KEY`. The phone gateway key and fixed recipient allowlist still
apply. Meta access token/sender/templates are not required in that mode.
Follow [AUTOMATIC_WHATSAPP.md](../AUTOMATIC_WHATSAPP.md) and
[whatsapp-relay/README.md](../whatsapp-relay/README.md) for linking, private
always-on Node/Chrome hosting, risks, retention and disconnection. It is
unofficial, can break or cause account restrictions, and has not been linked
or tested for actual delivery. `cloud_api` remains the default supported route.
The Business setup below applies specifically to Cloud API mode.

`GET /v1/whatsapp/status` requires `X-Alert-Gateway-Key` and reports the selected
transport and readiness. Cloud readiness is configuration-only; linked readiness
checks the relay client connection, not recipient delivery. Capabilities also
identify the selected mode/experimental status, without secrets or live probing.
An unlinked/offline relay returns 503 before a send reservation so an active
authorized SOS can retry. After reservation, ambiguous sends are never blindly
resubmitted. The relay independently verifies the authenticated backend reader
page/photo state before client submission. It accepts only the fixed backend,
allowlisted recipients and a bounded structured initial/photo event, not arbitrary
messages or fetched media URLs.

The recipient can use **regular WhatsApp or WhatsApp Business** with the saved
international number. No recipient Business Platform account or browser pairing
is needed. The credentials/templates below belong to the **sending side**.
The API addresses a phone number; it has no separate receiving-app selector.
Installing either mobile app alone does not provision an unattended Cloud API
sender. Manual Android sharing supports both installed apps and still needs Send.

This uses the official WhatsApp Business Platform Cloud API and sends from the
owner's business number. It requires a business portfolio, WhatsApp Business
Account, business phone number and appropriate access token, as described in
[Meta's Cloud API collection](https://www.postman.com/meta/whatsapp-business-platform/documentation/wlk6lh4/whatsapp-cloud-api).
Recipients must have opted in and the owner must obtain approved initiating
message templates under the [WhatsApp Business Messaging Policy](https://whatsappbusiness.com/policy/).

### Starting without a Business account

The integration is implemented, but automatic WhatsApp becomes usable only
after the owner completes this account/server setup. Installing the WhatsApp
Business mobile app alone does not supply the Cloud API credentials.

1. Open the [Meta developer dashboard](https://developers.facebook.com/apps/)
   and follow the WhatsApp Cloud API setup linked in
   [Meta's official collection](https://www.postman.com/meta/whatsapp-business-platform/documentation/wlk6lh4/whatsapp-cloud-api).
   Create/select a business portfolio, a developer app with WhatsApp enabled,
   and a WhatsApp Business Account. Use the owner's accurate business details.
2. Follow the dashboard's sender-number onboarding. For production, use a
   number the owner controls and complete Meta's verification/billing requests.
   A test sender, if provided by Meta, is for arranged evaluation with agreed
   recipients. No sender or account is provisioned by the SafeShake source.
3. In the WhatsApp API setup page, record the sender's **Phone number ID**.
   This numeric API ID differs from the visible telephone number and Business
   Account ID. Create a suitable system-user access token for ongoing use;
   keep the token on the server.
4. In WhatsApp Manager, create two templates, for example `safeshake_alert`
   and `safeshake_photo`, in the same supported language. Use this three-field
   body for both, with an IMAGE header on the photo template:

   ```text
   SafeShake SOS. Last reported position: {{1}}.
   GPS record: {{2}}. Private emergency link: {{3}}.
   Please contact the sender directly.
   ```

   Supply sample values/media when Meta requests them and wait for approval.
   A generic sample template with no parameters cannot replace this contract.
5. Ask the intended contacts to agree to alerts from this Business sender,
   including location/photo sharing. Add at most five agreed numbers to
   `WHATSAPP_ALLOWED_RECIPIENTS` in full `+countrycode...` form. Keep Meta's test
   recipient restrictions, where applicable, consistent with that allowlist.
6. Prepare the included HTTPS backend with its real D1 database, all seven
   migrations, private R2 bucket and cleanup schedule. Configure the variables
   in the table below, including both approved template names and language.
   Generate a random URL-safe gateway key of 32–256 characters and save the
   same key privately on the server and the owner's phone. The Meta access
   token remains server-only.
7. Deploy the configured backend through the owner's Cloudflare account.
   Check `GET https://your-server/v1/capabilities`: `tracking`, `photoBackup`
   and `whatsapp` should be `true` for location plus photo alerts. This check
   confirms local setup; a real agreed test is still needed to verify the
   account, templates and delivery.
8. While SafeShake is disarmed, save that HTTPS origin in **Settings → Live
   location & server**, check the connection, then enable SOS location/live
   sharing. In **Contacts**, add the matching international numbers and mark
   WhatsApp opt-in only for people who agreed.
9. Open **Settings → Automatic WhatsApp alerts → Sender account & gateway setup**, save the
     gateway key, tap **Check gateway connection**, and enable **Automatic
   WhatsApp alerts** after reviewing consent. For images, also enable **GPS
   photo during SOS** and **Share photo on SOS link** under **GPS camera &
   photo sharing**, with Camera permission prepared before arming.
10. Arrange an end-to-end SOS test with an agreed recipient. Verify the initial
    template, private live link and later GPS-stamped photo, then mark Safe.
    The rehearsal screen simulates SOS; carrier/WhatsApp delivery requires an
    arranged real test. API acceptance remains distinct from recipient
    delivery, and a failed or unknown attempt does not automatically resend.

Until these owner-controlled steps are complete, calls/SMS and local GPS photos
can use their configured phone permissions, and the app reports WhatsApp as
unconfigured. No Business account, approved template or public server can be
inferred from the publisher name/email alone.

The app's SOS link and JPEG stay usable without WhatsApp configuration. Set the
following only when the owner is ready to enable this optional gateway:

| Server variable | Requirement |
| --- | --- |
| `WHATSAPP_GATEWAY_KEY` | 32–256 random URL-safe characters (`A-Z`, `a-z`, digits, `_`, `-`); provision privately to the owner's app |
| `WHATSAPP_ACCESS_TOKEN` | Server-side Meta system-user token with messaging access; never place it in the Android app |
| `WHATSAPP_PHONE_NUMBER_ID` | Numeric sender phone-number ID from Meta |
| `WHATSAPP_ALLOWED_RECIPIENTS` | Comma-separated opted-in E.164 numbers, at most five, for example `+15555550123,+15555550124` |
| `WHATSAPP_TEMPLATE_NAME` | Approved template with three text body parameters |
| `WHATSAPP_PHOTO_TEMPLATE_NAME` | Separate approved template with the same three body parameters and an IMAGE header |
| `WHATSAPP_TEMPLATE_LANGUAGE` | Approved language code, for example `en_US` |
| `WHATSAPP_GRAPH_VERSION` | Pinned Graph version; defaults to `v26.0`; validate the owner's supported version during deployment |

Both templates must have exactly these body parameters in this order:

1. Latest reported coordinates, or `Location pending` before the first fix.
2. Recorded UTC time and accuracy, with `STALE` when applicable, or no-fix text.
3. The private SOS viewing link generated from this server origin and session.

The photo template additionally has an image header supplied by a Meta media ID.
Create/approve the templates through the owner's WhatsApp Manager; this code
does not create them or assume approval. The request format follows
[Meta's media-template example](https://www.postman.com/meta/whatsapp-business-platform/request/2qbotrb/send-message-template-media).

For local development, copy `.dev.vars.example` to the ignored `.dev.vars` and
fill in the owner's values. Both `npm run dev` and Wrangler local read that
file. Keep it out of source control. For production, store credentials using
Wrangler secrets or the Cloudflare dashboard rather than committed config:

```powershell
npx wrangler secret put WHATSAPP_GATEWAY_KEY
npx wrangler secret put WHATSAPP_ACCESS_TOKEN
```

Set the remaining variables and allowlist through the owner's deployment
configuration. No account credentials, templates, public deployment, real API
sends or recipient verification have been supplied/applied by this local work.

The Android client calls:

```http
POST /v1/sessions/{readerToken}/whatsapp
Authorization: Bearer {writerToken}
X-Alert-Gateway-Key: {ownerGatewayKey}
Content-Type: application/json

{"transport":"cloud_api","recipients":["+15555550123"],"point":{"latitude":12.9,"longitude":77.6,"accuracyMeters":20,"timestampEpochMs":1234567800000}}
```

**Update the backend and Android client together.** Use the transport the user
approved (`cloud_api` or `linked_device`) in every initial and photo POST.
The authenticated status endpoint advertises `requiresTransport: true`. A
missing or changed transport returns 409 before any sender attempt. A mixed
batch skips non-allowlisted numbers with status `not_allowed`. Eligible
numbers proceed independently. If none are eligible, the API returns 403.
Malformed or duplicate numbers still invalidate the request.

Omit `point` when unavailable. A validated body fix is used only before the
session has a stored position; stored session data takes precedence. For the
second notification, add `"photoId":"captured-photo-uuid"` after that SOS's
photo upload is committed. Call only for contacts who opted in. The server
accepts no arbitrary message, storage key, template override or destination URL.

Each recipient can have one initial and one photo attempt per SOS. An atomic
hashed ledger reserves the attempt before any external POST. Concurrent calls,
HTTP retries and application restarts cannot silently send duplicates. An
operator changing the allowlist cannot exceed five distinct recipients for an
existing SOS. The ledger contains recipient hashes and outcome categories,
without phone numbers, tokens or provider message contents, and is pruned with
session expiry cleanup.

Responses contain per-recipient `accepted`, `failed`, `unknown` or
`already_attempted` statuses. Repeated attempts include `previousStatus`.
`accepted` means Meta accepted an API request, **not delivery**. This gateway
does not currently receive delivery-status webhooks. Definite API rejection is
`failed`; timeouts, server errors, interrupted execution and ambiguous provider
responses remain `unknown`. Neither failed nor unknown attempts are
automatically resent. Keep independent call/SMS channels available.

For photos, the gateway reads only this authenticated SOS's committed JPEG,
bounds the read, uploads multipart media to Meta, then sends the approved image
template. Meta receives the recipient number, reported location/time/accuracy,
private SOS link and photo. A successful media upload can remain with Meta even
if the later message fails or the sender marks Safe. Meta's media copy has its
own retention (uploaded media is described as persisting for 30 days unless
deleted in [Meta's media integration guide](https://whatsappbusiness.com/blog/media-messages-via-app/)).
This implementation expires/deletes its own private R2 copy and attempt ledger;
it does not recall WhatsApp messages, delete Meta media copies or erase
recipients' saved images. Disclose this data flow in the deployed privacy
policy before enabling the gateway.

## Session and token contract

JSON API fields and the 43-character URL-safe credential shape are unchanged.
New sessions require v1 reader **and** writer credentials. Decode each credential
to 32 bytes:

- Byte 0: version `0x01`.
- Bytes 1–4: unsigned Unix epoch seconds, big-endian.
- Bytes 5–31: 27 cryptographically random bytes (216 bits of random entropy).

New creation rejects noncanonical credentials and unsupported versions. A clock
up to 60 seconds ahead is tolerated; issuance already two hours old is expired.
Keep phone clocks accurate. The effective expiry returned by creation is the
earliest of the requested deadline, each credential's issuance plus two hours,
and server time plus two hours. Clients must use a returned earlier expiry.
This bounds the server lifetime even with tolerated client clock skew. Requests
for substantially longer deadlines are rejected; the former six-hour server
maximum is removed.

Known legacy sessions are looked up before issuance validation: existing links
can still be read, acknowledged and closed until their original expiry, and
matching retries remain idempotent. Unknown legacy credentials cannot create a
new session. Older app builds must be updated before starting new sharing.

Versioned revocation hashes remain until that reader's issuance-based creation
eligibility ends. After pruning, the same expired credential still cannot
create a session and reader requests still return expiry. Legacy revocation
hashes have no trustworthy embedded issuance deadline, so migration preserves
them indefinitely rather than allowing previously shared links to be reused.
Review that legacy retention with the operator and privacy policy.

## Cleanup and retention safeguards

Uploads verify a live parent session when inserting metadata and when finalizing
object writes. Uploads crossing expiry/cleanup cannot resurrect a deleted
session; late objects are removed. Scheduled cleanup independently handles up to
100 expired sessions and 100 orphan metadata entries per media type per run, so one failed
storage deletion does not block the rest. Failed work remains retryable.

The 15-minute cron emits aggregate `cleanup_summary` records: selected, cleaned,
failed, orphan removals, revocations pruned, remaining expired sessions and oldest
backlog age. A top-level storage failure emits only `cleanup_failed` with a safe
code. Invocation logs are disabled; application logs include no tokens, reader
hashes, locations, contact information, photos, gateway secrets or audio. Keep
request/invocation logging disabled: photo API paths contain the reader token.
Configure account alerts for
failures and backlog age/size, including a missing-cron heartbeat. Configure log
retention and costs for the actual account.

**Required deployment safeguard:** use a dedicated private R2 bucket and add an
all-object expiry lifecycle rule after one day. This protects against objects
whose metadata was lost during an interrupted operation. In the R2 dashboard,
open the bucket's Settings → Object Lifecycle Rules and add the rule. The pinned
Wrangler also supports the following owner-run account change:

```powershell
npx wrangler r2 bucket lifecycle add safeshake-emergency-audio safeshake-orphan-fallback --expire-days 1
```

This account setting is not represented by the Worker binding configuration and
has not been applied by a local build. Verify the installed rule and keep public
`r2.dev`/custom-domain access disabled. Lifecycle removal is asynchronous and
does not replace API expiry or the regular cleanup job. Provider historical
retention and recipients' downloaded copies require separate disclosure.

After replacing the D1 placeholder, the owner must apply migrations remotely,
configure the bucket/lifecycle/alerts, deploy, and test capabilities → SOS session
→ location → photo/audio → safe closure → deletion → expiry against real
resources, plus an opted-in WhatsApp acceptance test if that gateway is enabled.
For Direct, also test invitation opt-in, actual browser push, replacement and
revocation, closed-tab/locked behavior, expired notification clicks and idle
owner cleanup. A passing mocked transport is not a real delivery test.
Local tests and `wrangler deploy --dry-run` do not certify those external gates.

## Toolchain

Wrangler is pinned to `4.172.1` with the committed lockfile. Its current dependency
chain supplies the required `sharp` version, so the old override was removed.
Run a fresh `npm audit` during each release; historical audit results are dated
evidence, not a permanent assertion about today's advisories.
Web Push request generation uses exact `web-push` version `4.0.0`; upgrade it
through the same code/runtime tests and audit rather than changing protocol
or cryptographic internals in this app.
