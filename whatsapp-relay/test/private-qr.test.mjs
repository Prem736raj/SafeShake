import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rmdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { PrivateQrFile } from '../private-qr.mjs';

async function fixture(t) {
  const directory = await mkdtemp(join(tmpdir(), 'safeshake-qr-test-'));
  const qr = new PrivateQrFile(join(directory, 'qr.png'));
  t.after(async () => { await qr.clear(); await rmdir(directory); });
  return qr;
}
test('cancelling a delayed QR write cannot recreate a private login token', async t => {
  const qr = await fixture(t); let finish;
  const encoding = new Promise(resolve => { finish = resolve; });
  const pending = qr.replace('synthetic', () => encoding);
  const cleared = qr.clear(); finish(Buffer.from('synthetic-only'));
  assert.equal(await pending, false); await cleared;
  await assert.rejects(readFile(qr.path), { code: 'ENOENT' });
});
test('a rotated QR replaces only its own private file and cleanup removes both paths', async t => {
  const qr = await fixture(t);
  await qr.replace('first', async value => Buffer.from(value));
  await qr.replace('second', async value => Buffer.from(value));
  assert.equal(await readFile(qr.path, 'utf8'), 'second');
  await qr.clear(); await assert.rejects(readFile(qr.path), { code: 'ENOENT' });
});
