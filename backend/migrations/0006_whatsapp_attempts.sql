-- Reserve before contacting Meta. An interrupted/ambiguous attempt remains
-- unknown and cannot automatically send a duplicate notification.
CREATE TABLE IF NOT EXISTS whatsapp_attempts (
  reader_hash TEXT NOT NULL,
  recipient_hash TEXT NOT NULL,
  kind TEXT NOT NULL CHECK(kind IN ('initial','photo')),
  attempted_at INTEGER NOT NULL,
  status TEXT NOT NULL DEFAULT 'unknown' CHECK(status IN ('accepted','failed','unknown')),
  PRIMARY KEY(reader_hash,recipient_hash,kind)
);
