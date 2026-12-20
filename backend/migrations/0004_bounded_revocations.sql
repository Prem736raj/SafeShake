-- Existing sessions and revocation hashes are legacy and remain valid/retained.
-- A v1 reader can no longer create a session after reader_valid_until, so its
-- revocation hash may safely be removed at that same deadline.
ALTER TABLE sessions ADD COLUMN token_version INTEGER NOT NULL DEFAULT 0;
ALTER TABLE sessions ADD COLUMN reader_valid_until INTEGER;
ALTER TABLE revoked_readers ADD COLUMN expires_at INTEGER;
CREATE INDEX revoked_readers_expiry ON revoked_readers(expires_at)
  WHERE expires_at IS NOT NULL;
