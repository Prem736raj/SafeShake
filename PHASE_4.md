> Historical design/validation record. For the current implementation and evidence, see [README.md](README.md) and [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

# Phase 4 — live emergency sessions

Phase 5 extends this backend with private audio storage and additional database migrations. Use [PHASE_5.md](PHASE_5.md) alongside this guide when configuring the current app/backend. The current Worker configuration requires an R2 bucket as well as D1, including for a deployment intended to use only location initially.

Status: implemented locally, 8 October 2026. Version 0.4.0 (versionCode 4). Public hosting is not configured. This is a development build, not a Play Store release.

## Behaviour

- Live sharing and safe check-in SMS are off by default. Each has a separate in-app disclosure and explicit enable action. Configure the deployed server address before enabling live sharing; SOS location must also be enabled.
- Visible arming prepares a location foreground service. During an active SOS the service requests a position and sends the latest fix, normally about every 20–32 seconds including acquisition. A failed connection backs off up to 2 minutes. It never captures location through a background retry worker.
- SOS SMS includes the private tracking URL if live sharing started. SMS remains independent of internet availability. If offline, the URL activates after a successful session creation; the viewer retries while it is unavailable. Home also offers an Android share-sheet action for the private link.
- Each link expires 2 hours after SOS starts. Local siren, strobe and call controls remain available after the link expires. A new SOS creates a new link; expiry is never extended by retries.
- The browser shows coordinates, fix time, approximate accuracy, and a clearly labelled stale position after 90 seconds. Maps opens only when the viewer chooses it. No external script, font, analytics or embedded map is loaded.
- A contact can press **I saw this alert**. The phone receives the acknowledgement on its next successful cycle. It means a link holder pressed the button; it neither identifies the person nor confirms help is coming.
- **I'm safe** stops local tracking and requests a remote `safe` ending. If separately enabled with automatic SOS SMS, it sends one check-in SMS to each saved contact. Cancelling a countdown and disarming do not send a safe check-in.
- Disarm, service destruction and recovery after process interruption request `stopped`, distinct from `safe`. Ended sessions cannot reopen and their current position is removed from the active database row.

## Connection loss and interruption

The retry file holds credentials and only the newest position for each session, encrypted with an Android Keystore AES-GCM key and written with AtomicFile in no-backup storage. It does not hold a location history. Sequence numbers prevent delayed updates from replacing a newer point. Fixes older than 15 minutes are not transmitted.

Stopping first persists the requested ending and removes the queued point. WorkManager retries closures with connectivity constraints and exponential backoff. A periodic 15-minute recovery task and app reopening detect interrupted sessions. A saved active session without its live foreground owner is converted to `stopped`; recovery never resumes location collection or sends its queued position. Pending endings are bounded to 32 sessions; reaching the limit blocks another live session while the ordinary SOS flow continues.

**An offline stop is immediate on the phone, but remote closure is delayed.** The last position can remain accessible until the server receives the ending or the link expires. Android force-stop can suspend all retry work until the app is reopened. Device clock errors, disabled phone location, missing permissions, OEM process killing and internet loss can delay updates. The UI reports pending closure and offers a retry action. SMS is never automatically retried and recipient delivery remains unconfirmed.

## Backend

`backend/src/worker.mjs` implements the Cloudflare Workers API. D1 stores the latest position, expiry, sequence, state, acknowledgement time and SHA-256 hashes of two independent 256-bit tokens. It does not store contacts or raw tokens.

| Route | Authentication | Purpose |
|---|---|---|
| `POST /v1/sessions` | New random reader/writer tokens in body | Idempotent creation, bounded expiry |
| `PUT /v1/session` | Writer bearer token | Latest point or `safe` / `stopped` ending |
| `GET /v1/view` | Reader bearer token | Current state, latest point and acknowledgement |
| `POST /v1/ack` | Reader bearer token | Idempotent acknowledgement |
| `GET /track#readerToken` | Fragment read by page | Private guardian viewer |
| `GET /health` | None | Readiness probe |

The viewer token is in the URL fragment, which is not sent in the page request. API calls carry it in the Authorization header. Viewing credentials cannot update location or end a session; writing credentials cannot read through the viewer route. End requests take precedence over delayed position writes. Responses use no-store, no-referrer, nosniff and a restrictive Content Security Policy. No credential/body logging is implemented. Cloudflare infrastructure and the server operator still process requests and location; this is not end-to-end encryption.

Creation is limited to 10 requests per minute per connecting IP; viewer/ack requests to 120 per minute per session. Cloudflare rate limits are per location, not a globally exact quota. Shared carrier IP addresses may hit the creation cap. Before public rollout evaluate rate limits and abuse/cost controls at expected load. Use unique rate-limit namespace IDs in the deployment account. Request bodies are capped at 2 KiB and positions are validated. Expired sessions are inaccessible immediately and deleted from active rows by a 15-minute scheduled cleanup. Provider backups/Time Travel can retain historical data separately; configure and describe that retention before release.

## Local run and emulator verification

Requirements: Node 24+, Java 17 and the Android SDK configured in local.properties. The local server uses built-in SQLite and the same API handler and SQL migration as the Worker.

From the backend directory:

```powershell
npm ci
npm test
npm run dev
```

Local endpoint: `http://localhost:8787`. Persistent test data is under `backend/.data`, ignored by Git. Bind address is 127.0.0.1. It is a local development endpoint, not a public link contacts can use from their phones.

In another terminal:

```powershell
# Replace emulator-5560 with the selected adb device ID.
adb -s emulator-5560 reverse tcp:8787 tcp:8787
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
.\gradlew.bat connectedDebugAndroidTest
```

Use port `-P 5038` when using this workspace's separate adb server. The Android integration suite requires the local backend running and adb reverse. It checks default-off settings, encrypted queue persistence, latest-fix coalescing, stop precedence, Android HTTP create/update/view/ack/end, interrupted-owner recovery and an offline safe ending that succeeds after reconnecting. It sends no SMS to real contacts.

Only debug builds allow HTTP on localhost, 127.0.0.1 or 10.0.2.2. Release accepts HTTPS server origins, rejects credentials/paths/query/fragments, disallows redirects and blocks cleartext network traffic.

## Hosting setup — required before real guardian links

Wrangler is pinned in backend/package.json and package-lock.json. Its transitive sharp dependency is overridden to 0.35.5 to resolve the dependency-audit advisory; deployment packaging was rechecked with that override. No Cloudflare account, D1 instance or public endpoint has been created by this phase.

From the backend directory, when ready to configure hosting:

```powershell
npx wrangler login
npx wrangler d1 create safeshake-sessions
# Put the returned database_id in wrangler.jsonc.
npx wrangler d1 migrations apply safeshake-sessions --remote
npx wrangler r2 bucket create safeshake-emergency-audio
npx wrangler deploy
```

Set the returned HTTPS Worker origin in app Settings, enable SOS location and live sharing, then re-arm from the visible app with phone location switched on. Check `/health` and the complete create → update → acknowledge → end flow against the deployed endpoint using test data before sharing real location. Keep request-body/header logging disabled; publish an accurate privacy policy and Data Safety declaration covering backend location processing and provider retention.

Local packaging can be checked without deployment:

```powershell
$env:WRANGLER_SEND_METRICS = 'false'
npx wrangler deploy --dry-run --outdir .wrangler/dry-run
```

The actual local Worker/D1 runtime can also be checked:

```powershell
npx wrangler d1 migrations apply safeshake-sessions --local
npx wrangler dev --local --port 8789 --ip 127.0.0.1
# From a second terminal in backend:
node test/http-smoke.mjs http://127.0.0.1:8789
```

## Acceptance before public release

- Validate location updates with the phone locked on physical devices, including Android 14–16 and intended OEMs.
- Drop internet during tracking and ending; check latest-fix coalescing, pending closure, reconnection and fixed expiry.
- Kill the process and force-stop; confirm no tracking restarts and the remote page shows stopped after recovery or becomes inaccessible at expiry.
- Exercise carrier/default-SIM SMS behaviour and both opt-in check-in outcomes on real phones.
- Validate the public HTTPS Worker, D1 migrations, scheduled cleanup, viewer accessibility and multi-contact polling under realistic load.
- Complete Play foreground-service/SMS declarations and location disclosures, update the privacy policy/Data Safety mapping and sign an AAB for internal testing. Automatic Play approval is not implied by these local checks.

## References

- [Android foreground-service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Cloudflare D1 database API](https://developers.cloudflare.com/d1/worker-api/d1-database/)
- [Worker Web Crypto](https://developers.cloudflare.com/workers/runtime-apis/web-crypto/)
- [Worker rate-limit bindings](https://developers.cloudflare.com/workers/runtime-apis/bindings/rate-limit/)

## Validation completed

- 15 Android JVM tests passed (including 4 new tracking policy tests).
- 10 Node backend/viewer tests passed against the real SQLite migration and browser-script state transitions.
- All 8 Android instrumentation tests passed on Android 14 / API 34; the 5 Phase 4 tests passed again after the pending-closure recovery update.
- Android HTTP integration passed against the localhost server through adb reverse, including a failed safe ending retained in encrypted storage and completed on reconnection.
- The same create → location → acknowledgement → safe-end HTTP smoke passed in Wrangler's actual local Worker/D1 runtime; local D1 migration applied successfully.
- Lint: 0 errors, 13 warnings (12 dependency-update suggestions and 1 existing KTX suggestion). No lint baseline or suppression was introduced.
- Debug APK and R8-minified, resource-shrunk unsigned release APK built successfully.
- Wrangler deployment dry run accepted the Worker bundle and D1/rate-limit bindings. This was packaging validation, not public deployment.
- npm dependency audit reported 0 vulnerabilities after applying the pinned sharp override.
- The new sharing settings were visually checked on the emulator; server configuration and both default-off switches are readable. Temporary local verification servers and the headless emulator were stopped after testing.

Artifacts: `release/SafeShake-0.4.0-debug.apk` for local installation and `release/SafeShake-0.4.0-release-unsigned.apk` as the unsigned release build. A signed production AAB, public backend and physical-device acceptance testing remain required before Play Store submission.
