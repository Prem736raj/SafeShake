-- Optional SafeShake Direct browser-alert channels. Owner credentials are separate
-- from the deliberately short-lived SOS reader/writer credentials.
CREATE TABLE IF NOT EXISTS direct_owners (
  id TEXT PRIMARY KEY,
  secret_hash TEXT NOT NULL UNIQUE,
  created_at INTEGER NOT NULL,
  last_used INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS direct_owner_idle ON direct_owners(last_used);

CREATE TABLE IF NOT EXISTS direct_contacts (
  owner_id TEXT NOT NULL,
  contact_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  invite_hash TEXT,
  invite_expires_at INTEGER,
  subscription_json TEXT,
  subscription_hash TEXT,
  manage_hash TEXT UNIQUE,
  paired_at INTEGER,
  PRIMARY KEY(owner_id,contact_id)
);
CREATE TABLE IF NOT EXISTS direct_invites (
  invite_hash TEXT PRIMARY KEY,
  owner_id TEXT NOT NULL,
  contact_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  claimed_manage_hash TEXT,
  claimed_subscription_hash TEXT
);
CREATE INDEX IF NOT EXISTS direct_invite_expiry ON direct_invites(expires_at);

-- A recipient can cancel even while a subscribe request is in flight.
CREATE TABLE IF NOT EXISTS direct_revocations (
  manage_hash TEXT PRIMARY KEY,
  expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS direct_revocation_expiry ON direct_revocations(expires_at);
CREATE TABLE IF NOT EXISTS direct_sessions (
  reader_hash TEXT PRIMARY KEY,
  owner_id TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS direct_attempts (
  reader_hash TEXT NOT NULL,
  owner_id TEXT NOT NULL,
  contact_id TEXT NOT NULL,
  kind TEXT NOT NULL CHECK(kind IN ('initial','photo')),
  attempted_at INTEGER NOT NULL,
  status TEXT NOT NULL DEFAULT 'unknown' CHECK(status IN ('accepted','failed','unknown')),
  PRIMARY KEY(reader_hash,contact_id,kind)
);
