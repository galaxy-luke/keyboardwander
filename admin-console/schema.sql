-- FongKey Zero-PII Serverless Operations D1 Schema
-- Strictly NO IP addresses, NO User-Agent fingerprints, NO device IDs, NO user text!

CREATE TABLE IF NOT EXISTS pack_downloads_daily (
  pack_id TEXT NOT NULL,
  version TEXT NOT NULL,
  day_utc TEXT NOT NULL,
  download_count INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (pack_id, version, day_utc)
);

CREATE TABLE IF NOT EXISTS debug_tickets (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at_utc TEXT NOT NULL,
  app_version TEXT NOT NULL,
  android_sdk INTEGER NOT NULL,
  device_model TEXT NOT NULL,
  payload_json TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_debug_tickets_created
ON debug_tickets(created_at_utc DESC);
