import { randomBytes } from 'node:crypto';

export function token(now = Date.now()) {
  const bytes = randomBytes(32);
  bytes[0] = 1;
  bytes.writeUInt32BE(Math.floor(now / 1000), 1);
  return bytes.toString('base64url');
}
