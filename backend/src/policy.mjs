export const SESSION_MS = 2 * 60 * 60 * 1000;
export const CLOCK_SKEW_MS = 60_000;
export const TOKEN_VERSION = 1;
export const tokenPattern = /^[A-Za-z0-9_-]{43}$/;

// v1 keeps the original URL-safe 32-byte shape: version, uint32 Unix seconds
// in network byte order, then 27 random bytes. Existing DB rows remain valid;
// only creation of a previously unknown session requires this version.
export function issuedToken(token, now) {
  if (!tokenPattern.test(token || '')) return null;
  let bytes;
  try {
    bytes = Uint8Array.from(atob(token.replace(/-/g, '+').replace(/_/g, '/') + '='), c => c.charCodeAt(0));
  } catch { return null; }
  if (bytes.length !== 32 || bytes[0] !== TOKEN_VERSION) return null;
  // Reject alternate encodings of the same bytes as well as malformed padding.
  const canonical = btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  if (canonical !== token) return null;
  const issuedAt = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength).getUint32(1, false) * 1000;
  if (issuedAt > now + CLOCK_SKEW_MS) return null;
  return { issuedAt, validUntil: issuedAt + SESSION_MS, expired: issuedAt + SESSION_MS <= now };
}

export function clockOf(value = Date.now) {
  return typeof value === 'function' ? value : () => value;
}
