> Historical design/validation record. For the current implementation and evidence, see [README.md](README.md) and [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

# Phase 5 — opt-in SOS audio

Implemented locally on 8 October 2026. Android version **0.5.0**, versionCode **5**, minSdk **26**, target/compileSdk **36**. This phase extends Phase 4's expiring guardian link with audio; public hosting and physical-phone acceptance remain separate release work.

## User flow

1. Disarm Safety Mode and open Settings → Emergency audio.
2. Enable **Record audio during SOS**. Read the microphone/storage disclosure, then grant microphone permission when requested. Recording and backup are both off by default.
3. Optionally enable **Back up audio to my SOS link** after configuring live SOS sharing and a trusted server with audio support. Read and accept its separate disclosure.
4. Arm Safety Mode from the visible app. The notification reports microphone readiness. Arming prepares permission/service access; it does not open the microphone or create an audio file.
5. Five deliberate shakes start the usual five-second SOS countdown. The armed Home screen also offers **Start SOS countdown**, which triggers the same real alert flow. Cancelling the countdown does not record. Test gestures remain a separate simulation with no recording, SMS or cloud session.
6. After the countdown, opt-in SOS recording starts. The Home status and SOS notification report recording state; Android's microphone indicator applies. Recording can continue after leaving or locking the app while the prepared service remains running.
7. **I'm safe**, Stop SOS, disarming, or service destruction stops recording and attempts to save the final segment. Other SOS actions continue if the microphone fails.
8. Open the **Audio** tab to play or delete saved clips, inspect backup status, or retry pending uploads/deletions. Playback stops when leaving the screen or when SOS capture becomes active.

Changing microphone/backup settings requires disarming and re-arming. A denied permission, an unavailable microphone, Android's microphone privacy controls, or unprepared foreground access produces a recording message; it does not bypass those controls. If backup was requested but live sharing cannot establish a local session, capture remains local.

## Recording and local storage

| Property | Implemented behavior |
|---|---|
| Format | Mono AAC, 16 kHz, requested 32 kbit/s, MPEG-4 `.m4a` container |
| Segment target | About 60 seconds; ending SOS saves the current segment when possible |
| Session limit | 30 minutes; checked before starting each segment |
| Individual clip limit | 1 MiB |
| Storage budget | Reserve space before starting each clip against a 50 MiB local budget |
| Local retention | 7 days from capture; removal on app/library use or periodic cleanup |
| Completed clip storage | AES-GCM encrypted media and metadata together in private no-backup storage |
| Key storage | Android Keystore; not included in exported files or app backup |
| Temporary storage | Unfinished recorder output and playback copies are private plaintext files |
| Cloud default | Disabled; separate explicit opt-in required |

Recorder operations use a dedicated handler thread. Cancellation during native preparation/start is checked before recording continues. Callbacks from an older recorder cannot change the new recorder's state. Native microphone silencing interrupts capture and reports it. A siren may obscure speech, and calls or other microphone users can interrupt capture; the app does not promise to capture phone-call conversations.

Encrypted clip writes use AtomicFile. AES-GCM authenticates the full envelope, including capture time, duration, backup credentials and status. The Audio library labels damaged/key-unavailable clips and allows deletion. Files have validated UUID names. Completed recordings are not added to shared media storage and require no storage permission.

An unfinished clip may be lost if Android kills the process before the recorder finalizes it. Orphan recorder files and old playback copies are removed on recovery. Capture never automatically restarts after process death, reboot or force-stop. Previously completed local clips and queued network work survive normal process interruption. Uninstalling/clearing app storage removes local clips and keys; it cannot guarantee immediate deletion of an already uploaded server copy.

The 7-day rule is evaluated when cleanup actually runs. WorkManager timing depends on Android scheduling and force-stop behavior; it is not an exact deletion alarm. The periodic task is scheduled every 12 hours, and the app/library also runs cleanup. Storage cannot grow indefinitely through a single uninterrupted SOS.

## Optional backup and deletion

Audio backup uses the same independent reader/writer credentials and original two-hour expiry as the live SOS session. Each completed segment carries a snapshot of that session. It may upload after the sender marks safe or stops tracking, while the original link is valid. Ending SOS stops new capture and location collection; it does not immediately revoke already shared audio. This is disclosed before enabling backup and on the guardian page.

Release uploads require HTTPS, reject redirects and use the writer bearer token. Only debug builds permit the existing loopback HTTP development origins. WorkManager retries network failures while backup is enabled and the session remains valid. Consent and file existence are checked again before upload. Disabling backup cancels queued uploads when processed; it cannot recall a request already in progress or erase an uploaded copy. Terminal failures/expiry are shown in the local library.

Deleting a backed-up local clip first persists an encrypted remote-deletion request, then removes the local file. The worker prioritizes those requests, including when backup is disabled. The server retains a clip-deletion tombstone until session cleanup, so a delayed upload cannot recreate a deleted clip. Successful remote deletion removes the encrypted request and refreshes the library. Offline remote removal is delayed; reopening/reconnecting may be required after force-stop. Downloaded copies held by a guardian cannot be recalled.

Anyone holding the private reader link can list and listen to shared clips. The guardian page loads audio only on explicit button presses and does not autoplay. It clears players and revokes its blob URLs when the original deadline is reached; a late download cannot restore an expired player. The server independently enforces expiry on every request. Previously downloaded files outside the page remain with their recipients.

Cloud backup is encrypted in transit and R2 uses provider-managed encryption at rest. The Worker operator and authorized link holders can access audio; this is **not end-to-end encryption**. The local AES-GCM envelope is decrypted before upload so the browser can play the AAC media. Cloud audio must never be described as unreadable to the server operator.

## Backend additions

| Route | Credential | Behavior |
|---|---|---|
| `PUT /v1/audio/{clipUUID}` | Writer | Bounded, idempotent audio upload |
| `GET /v1/recordings` | Reader | Ready clip metadata and original session expiry |
| `GET /v1/audio/{clipUUID}` | Reader | Private clip response |
| `DELETE /v1/audio/{clipUUID}` | Writer | Delete object and retain retry-prevention tombstone |

Uploads require `Content-Type: audio/mp4`, integer `X-Clip-Duration-Ms` and `X-Clip-Created-At`. The server caps the streamed body at 1 MiB, checks basic MPEG-4 container identification, bounds duration/capture time and limits each session to 30 clip rows including deletions. This validates the upload contract; it is not a full media-malware scanner. The existing 120/minute session limiter also applies to audio routes. Reader credentials cannot write or delete; writer credentials cannot read through guardian routes.

R2 keys use a hashed reader identity and UUID. No public bucket URL is exposed. Responses carry no-store/no-referrer/nosniff protections; the guardian Content Security Policy permits its private blob media. Contacts and raw session credentials are not stored in backend rows or object keys. D1 stores capture metadata and hashed credentials; R2 stores playable AAC media.

Migrations now include:

- `0001_sessions.sql`: Phase 4 sessions.
- `0002_recordings.sql`: clip metadata, upload readiness and deletion tombstones.
- `0003_revoked_readers.sql`: hashed expired reader identities, preventing an old shared link from being claimed again after cleanup.

The 15-minute scheduled cleanup processes up to 100 expired sessions per run. It deletes associated R2 objects before deleting clip/session rows, and records expired reader hashes to prevent reuse. Access expires immediately even if cleanup is delayed or fails. Revoked hashes remain after session cleanup; their storage cost/abuse controls and provider historical retention need review before public rollout. No raw token or location is kept in those revocation rows.

Add an R2 lifecycle expiry rule as a secondary safeguard against orphan objects or missed scheduled cleanup. A one-day age rule is suitable for this dedicated two-hour-session bucket, but provider lifecycle deletion is asynchronous and does not replace API expiry or scheduled deletion. Audit deletion failures, cron capacity, provider backups/Time Travel and actual account retention when preparing the privacy policy.

## Hosting configuration

No Cloudflare account resources or public deployment were created in this phase. The D1 database ID in `backend/wrangler.jsonc` is still a placeholder. Follow Phase 4 for account/D1 configuration, then create the private audio bucket and apply **all** migrations before deploying the current Worker:

```powershell
cd backend
npm ci
npx wrangler login
# If no database exists yet:
npx wrangler d1 create safeshake-sessions
# Set the returned database_id in wrangler.jsonc.
npx wrangler r2 bucket create safeshake-emergency-audio
npx wrangler d1 migrations apply safeshake-sessions --remote
npx wrangler deploy
```

For an existing Phase 4 database, reuse its ID and apply the additional migrations. Keep this R2 bucket private, with no public `r2.dev` access or public custom domain. In Cloudflare R2 → bucket → Settings → Object Lifecycle Rules, add an expiry rule covering all objects after one day as the fallback described above. Configure account-appropriate rate-limit namespace IDs and leave credential/body logging disabled.

Set the deployed HTTPS Worker origin in app Settings. Enable SOS location, live sharing, recording and backup, then re-arm from the visible app. Use test data to verify create → capture → upload → guardian playback → safe end → delete → expiry and actual scheduled R2 cleanup before sharing real emergency data. Backend billing/abuse controls, account ownership and public privacy disclosures remain release preparation.

## Local verification

Requirements: Node 24+, Java 17, Android SDK and an emulator/device selected through adb. The SQLite/filesystem development adapter and real Wrangler local D1/R2 runtime use the same API handler. Their files are under ignored `backend/.data` and `backend/.wrangler` directories.

```powershell
# Backend terminal
cd backend
npm ci
npm test
npm run dev
```

```powershell
# Separate backend terminal, actual Worker runtime
npx wrangler d1 migrations apply safeshake-sessions --local
npx wrangler dev --local --port 8789 --ip 127.0.0.1
# Another terminal in backend
node test/http-smoke.mjs http://127.0.0.1:8789
npx wrangler deploy --dry-run --outdir .wrangler/dry-run
```

```powershell
# Project root. Adjust device ID; use -P 5038 for this workspace's adb server.
adb -s emulator-5560 reverse tcp:8787 tcp:8787
.\gradlew.bat connectedDebugAndroidTest
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Instrumentation enables recording only for its service test and restores its settings. SMS/siren/strobe/location are disabled in that recording test. HTTP upload fixtures in tests are deliberately small synthetic container bytes used to exercise network/auth/deletion contracts; the recorder test separately checks a native AAC clip with MediaExtractor.

Validation results are recorded below. API 34 emulator checks establish state, file and network behavior, not real microphone speech quality. Android's MediaRecorder guidance requires testing capture on real hardware. No physical phone, carrier, OEM battery policy or Android 12/13/15/16/17 recording acceptance is claimed.

## Physical-phone acceptance and next phase

- Verify audible speech and clip boundaries with the screen on, locked and app backgrounded; exercise stop/safe/disarm and rapid successive SOS sessions.
- Deny/revoke microphone permission, toggle microphone privacy, interrupt with a call/another recorder, fill storage, enable battery saver, kill the process and force-stop. Confirm clear state and no automatic microphone restart.
- Test with siren on/off, offline upload/deletion, reconnection before/after two-hour expiry and guardians on actual browsers. Confirm the configured public bucket is inaccessible directly.
- Profile battery/foreground service behavior and shake false positives on intended phones and supported OS versions, then complete Play permission declarations, privacy/Data Safety, release signing and internal testing in Phase 6.

## References

- [Android microphone foreground-service requirements](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android MediaRecorder and physical-device testing](https://developer.android.com/media/platform/mediarecorder)
- [Cloudflare R2 data security](https://developers.cloudflare.com/r2/reference/data-security/)
- [Cloudflare R2 object lifecycles](https://developers.cloudflare.com/r2/buckets/object-lifecycles/)

## Validation completed

- **18 Android JVM tests passed**, including 3 recording-policy checks for time/storage, retention and path validation.
- **18 backend/viewer tests passed**, including 5 audio API/storage checks and 3 guardian audio controls/expiry checks.
- **All 15 Android instrumentation tests passed together on Android 14 / API 34**, with no skipped tests. The 7 Phase 5 checks cover default-off settings, authenticated encrypted storage/tamper rejection, retention/interrupted files, denied preparation, visible microphone service preparation with background SOS capture and a decodable native AAC clip, offline backup/deletion retry, and consent cancellation.
- The recording lifecycle check also passed separately. An earlier complete run was terminated by an Android `No response to onStartJob` ANR during startup under host CPU/I/O pressure; after freeing build resources and restarting the emulator, the complete 15-test run passed. The failed run was investigated and is not included as a pass. Physical-device startup/battery profiling remains required.
- HTTP create/location/acknowledgement/safe-end and audio upload/list/download/delete/re-upload prevention passed against Wrangler's actual local Worker, D1 and R2 runtime. All three D1 migrations applied locally.
- Lint completed with **0 errors, 13 warnings** (existing dependency/KTX suggestions); no lint baseline or suppression was added.
- Debug APK and R8-minified/resource-shrunk unsigned release APK built successfully from the final Android sources.
- Wrangler deployment dry run accepted the Worker and D1/R2/rate-limit bindings. No public deployment was performed.
- npm audit reported **0 vulnerabilities**.
- Home navigation, the Audio empty state, both default-off recording switches, explanatory text and the microphone disclosure were visually checked on the emulator. The disclosure fits the screen and appears before requesting permission. The temporary local servers and headless emulator were stopped after verification.

Artifacts: `release/SafeShake-0.5.0-debug.apk` for local installation and `release/SafeShake-0.5.0-release-unsigned.apk` for the unsigned release build. A signed production AAB, configured public backend and physical-phone acceptance are still required before Play submission.
