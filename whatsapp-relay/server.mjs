import http from 'node:http';
import { mkdir, writeFile, rename } from 'node:fs/promises';
import { resolve, join } from 'node:path';
import { Readable } from 'node:stream';
import { MAX_BODY_BYTES } from './policy.mjs';
import { createRelay, RelayLedger } from './core.mjs';
import { runtimeOptions } from './runtime-config.mjs';
import { PrivateQrFile } from './private-qr.mjs';
import { createBootstrap, INITIALIZATION_LIMIT_MS } from './bootstrap.mjs';

// Load .env only for this explicit owner-run process; never start it from tests/builds.
try { process.loadEnvFile(); } catch (error) { if (error.code !== 'ENOENT') throw error; }
const { linkOnly, chromePath, config } = runtimeOptions(process.argv.slice(2), process.env);
const data = resolve(process.env.RELAY_DATA_DIR || '.data');
await mkdir(data, { recursive: true, mode: 0o700 });
const { default: library } = await import('whatsapp-web.js');
const { default: qr } = await import('qrcode');
let state = 'initializing';
let statusWrites = Promise.resolve();
const statusPath = join(data, 'status.json');
function publishStatus() {
  const value = { mode: linkOnly ? 'link-only' : 'relay', state, ready: !linkOnly && state === 'connected', pid: process.pid, updatedAt: Date.now() };
  statusWrites = statusWrites.then(async () => {
    const temp = statusPath + '.tmp';
    await writeFile(temp, JSON.stringify(value) + '\n', { mode: 0o600 }); await rename(temp, statusPath);
  }).catch(() => { console.error('Relay setup status could not be written. Check private storage.'); });
}
publishStatus();
const { client, diagnostic, stopObserving } = createBootstrap(library, chromePath, data);
const qrPath = join(data, 'link-qr.png');
const qrFile = new PrivateQrFile(qrPath);
await qrFile.clear();
let linkingDeadline = null, qrExpiry = null;
let initializationDeadline = setTimeout(() => {
  console.error('WhatsApp Web could not start. ' + diagnostic());
  close('startup_failed').finally(() => process.exit(1));
}, INITIALIZATION_LIMIT_MS);
client.on('qr', async value => {
  if (closing) return;
  state = 'link_required';
  clearTimeout(initializationDeadline); initializationDeadline = null;
  if (linkingDeadline == null) linkingDeadline = setTimeout(() => {
    console.error('Linking window expired. Restart linking-only setup to obtain a fresh QR.');
    close('link_expired').finally(() => process.exit(1));
  }, 10 * 60_000);
  clearTimeout(qrExpiry);
  publishStatus();
  try {
    if (await qrFile.replace(value, text => qr.toBuffer(text), () => state === 'link_required')) {
      console.log('Link required. Open the private QR image:', qrPath);
      qrExpiry = setTimeout(() => qrFile.clear().catch(() => {}), 90_000);
    }
  }
  catch { console.error('Could not write private linking QR. Check relay storage.'); }
});
client.on('ready', () => {
  if (closing) return;
  clearTimeout(initializationDeadline); clearTimeout(linkingDeadline); clearTimeout(qrExpiry);
  state = 'connected'; publishStatus(); qrFile.clear().catch(() => {});
  if (linkOnly) {
    console.log('Owned account linked. Saving the private session; sending remains disabled.');
    setTimeout(() => close('linked_not_running').finally(() => process.exit(0)), 2000);
  } else console.log('Owned WhatsApp account linked. Relay is ready.');
});
client.on('auth_failure', () => {
  if (closing) return;
  state = 'auth_failed'; publishStatus(); qrFile.clear().catch(() => {});
  console.error('WhatsApp authentication failed. Owner must relink before alerts can send.');
  if (linkOnly && !closing) close('auth_failed').finally(() => process.exit(1));
});
client.on('disconnected', () => {
  if (closing) return;
  state = 'disconnected'; publishStatus(); qrFile.clear().catch(() => {});
  console.error('WhatsApp link disconnected. Owner must check Linked devices and restart/relink.');
  if (linkOnly) close('disconnected').finally(() => process.exit(1));
});
let ledger = null, server = null;
if (!linkOnly) {
const adapter = { ready: () => state === 'connected', state: () => state,
  resolve: async number => (await client.getNumberId(number))?._serialized,
  send: (recipient, caption, bytes) => bytes
    ? client.sendMessage(recipient, new library.MessageMedia('image/jpeg', bytes.toString('base64'), 'safeshake-sos.jpg', bytes.length), { caption, sendSeen: false })
    : client.sendMessage(recipient, caption, { sendSeen: false }),
};
ledger = new RelayLedger(join(data, 'attempts.sqlite'));
const handle = createRelay({ config, ledger, client: adapter });
const port = Number(process.env.PORT || 8734);
if (!Number.isInteger(port) || port < 1024 || port > 65535) throw Error('Invalid relay port.');
const allowedHosts = new Set([`127.0.0.1:${port}`, `localhost:${port}`]);
if (process.env.RELAY_PUBLIC_HOST && /^[a-z0-9.-]+(?::\d{1,5})?$/.test(process.env.RELAY_PUBLIC_HOST)) allowedHosts.add(process.env.RELAY_PUBLIC_HOST);
server = http.createServer({ requestTimeout: 15000, headersTimeout: 10000, maxHeaderSize: 8192 }, async (req, res) => {
  try {
    if (!allowedHosts.has(req.headers.host) || !req.url?.startsWith('/') || req.url.startsWith('//')) { res.writeHead(400); res.end(); return; }
    if (Number(req.headers['content-length'] || 0) > MAX_BODY_BYTES) { res.writeHead(413); res.end(); return; }
    const request = new Request(`http://127.0.0.1:${port}${req.url}`, { method: req.method, headers: req.headers,
      ...(!['GET', 'HEAD'].includes(req.method) ? { body: Readable.toWeb(req), duplex: 'half' } : {}) });
    const response = await handle(request);
    res.writeHead(response.status, Object.fromEntries(response.headers));
    res.end(Buffer.from(await response.arrayBuffer()));
  } catch { if (!res.headersSent) res.writeHead(500); res.end(); }
});
server.on('error', () => { console.error('Relay listener could not start. Check the configured local port.'); close('startup_failed').finally(() => process.exit(1)); });
server.listen(port, '127.0.0.1', () => console.log('Experimental SafeShake WhatsApp relay listening on loopback port', port));
} else console.log('Linking-only setup: HTTP server and message sending are disabled.');
let closing = false;
client.initialize().catch(error => {
  if (closing) return;
  console.error('WhatsApp Web could not start. ' + diagnostic(error));
  close('startup_failed').finally(() => process.exit(1));
});
async function close(finalState = 'stopped') {
  if (closing) return; closing = true; state = 'disconnected';
  stopObserving();
  clearTimeout(initializationDeadline); clearTimeout(linkingDeadline); clearTimeout(qrExpiry);
  await qrFile.clear().catch(() => {});
  server?.close(); await client.destroy().catch(() => {}); ledger?.close();
  state = finalState; publishStatus(); await statusWrites;
}
process.on('SIGINT', () => { close().finally(() => process.exit(0)); });
process.on('SIGTERM', () => { close().finally(() => process.exit(0)); });
