-- One reserved photo UUID per SOS. A deleted row is also a terminal tombstone,
-- including when deletion reaches the server before the upload does.
CREATE TABLE IF NOT EXISTS photos (
  reader_hash TEXT PRIMARY KEY,
  id TEXT NOT NULL,
  object_key TEXT NOT NULL,
  captured_at INTEGER NOT NULL,
  bytes INTEGER NOT NULL CHECK(bytes >= 0 AND bytes <= 2097152),
  content_hash TEXT NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0 CHECK(deleted IN (0,1)),
  ready INTEGER NOT NULL DEFAULT 0 CHECK(ready IN (0,1))
);
