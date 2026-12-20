# Experimental SafeShake linked WhatsApp relay

Owner-linked WhatsApp Web transport for automatic SOS GPS text and stamped JPEGs, with no mobile Send/unlock step during SOS. This is **unofficial and experimental**, can break or cause account restrictions, and is not a delivery guarantee. No account is linked by installation or tests.

Follow [AUTOMATIC_WHATSAPP.md](../AUTOMATIC_WHATSAPP.md) for owner-only linking, always-on hosting, private HTTPS proxy, two separate keys, recipient allowlists, app consent, account-profile retention and removal. Node24+, persistent private storage and an owner-managed sandboxed Chrome executable are required. The exact patched Puppeteer/archive overrides are recorded in package.json/lockfile; their live browser/account compatibility remains unverified until an arranged owner test.

```powershell
npm ci --ignore-scripts
# Copy .env.example to private .env and fill in real owner values.
# npm start is an explicit owner action; do not run it in CI/code checks.
npm test
```

`npm test` uses mock clients and pages, an uninitialized Client for library configuration checks, in-memory SQLite and mocked backend verification. It never starts Chrome, displays a real QR, connects WhatsApp, reads messages or submits alerts. Keep the Chromium sandbox enabled. No APK is built by this package.

## Diagnosing a startup failure before the QR

The pinned client used to override modern Chrome with a Mac Chrome 101 user agent. The relay now leaves browser identification to Chrome using the [client's native user-agent option](https://docs.wwebjs.dev/Client.js.html). Startup allows 60 seconds for browser launch, 90 seconds for an individual authentication wait and 180 seconds overall before a QR or successful connection. The overall limit also covers navigation.

The prior `TimeoutError: Waiting failed: 60000ms exceeded` matches the pinned client's wait for the login state after the Web runtime loads. It does not prove why the wait stalled. Public HTTPS reachability alone cannot confirm a working Web session. No live pairing or delivery was verified by the automated tests.

For an owner-run setup check, stop any existing relay using this directory, confirm that the private directory belongs only to the owner, set `CHROME_PATH`, then run `npm run link`. This command can create a private login QR and save a linked profile. It opens no sending endpoint and exits after successful linking. Keep the QR and account directory private. Only an explicitly configured `npm start` can enable the relay.

| Startup phase | What to check |
|---|---|
| `chrome_launch` | Check the installed Chrome executable, its compatibility with the pinned Puppeteer version, profile ownership, disk space and whether another relay has the profile open. |
| `web_navigation` or `web_runtime` | Check internet access and browser ability to load WhatsApp Web and its scripts on this host. A resource hint reports a DNS, TLS, blocking, HTTP status or network symptom for a document or script. It can be incidental. Resolve certificate or policy issues with the host administrator. |
| `web_loaded` or `login_state` | Confirm that this network supports WhatsApp Web including secure WebSockets. If the official client works but the relay still stalls, review the pinned library's compatibility with the current Web release. Keep automatic WhatsApp disabled until an owner test succeeds. |
| `login_prompt` | The client requested authentication. Check private storage permissions and the client version if a private QR never becomes available. |
| `sync` | Authentication completed. Allow the owner session time to sync and check its status under Linked devices. |

Do not disable browser security, replace a trusted certificate check or copy another browser's account profile to get past a timeout.
