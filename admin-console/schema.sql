-- Keyboard-Wander (鍵盤漫遊) Zero-PII Operations D1 Schema (keyboardwander.kiliancraft.com)
-- Privacy invariant: ZERO client IP addresses, ZERO device IDs, ZERO keystrokes.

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
  payload_json TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'open'
);

CREATE TABLE IF NOT EXISTS contact_messages (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at_utc TEXT NOT NULL,
  category TEXT NOT NULL,
  sender_name TEXT NOT NULL DEFAULT '',
  reply_email TEXT NOT NULL DEFAULT '',
  message TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'new',
  admin_note TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS contact_attachments (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  contact_id INTEGER NOT NULL,
  r2_key TEXT NOT NULL,
  mime_type TEXT NOT NULL,
  size_bytes INTEGER NOT NULL,
  created_at_utc TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS web_section_stats_daily (
  day_utc TEXT NOT NULL,
  section_id TEXT NOT NULL,
  view_count INTEGER NOT NULL DEFAULT 0,
  dwell_seconds INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (day_utc, section_id)
);

CREATE TABLE IF NOT EXISTS web_event_stats_daily (
  day_utc TEXT NOT NULL,
  event_key TEXT NOT NULL,
  hit_count INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (day_utc, event_key)
);

CREATE TABLE IF NOT EXISTS contact_replies (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  contact_id INTEGER NOT NULL,
  to_email TEXT NOT NULL,
  subject TEXT NOT NULL,
  body TEXT NOT NULL,
  sent_via TEXT NOT NULL,
  provider_msg_id TEXT NOT NULL DEFAULT '',
  created_at_utc TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ios_wishlist (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at_utc TEXT NOT NULL,
  contact_label TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS pixel_catalog_items (
  item_id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  category TEXT NOT NULL DEFAULT 'custom',
  group_tag TEXT NOT NULL DEFAULT 'custom',
  safety_tier TEXT NOT NULL DEFAULT 'safe',
  selected_for_release INTEGER NOT NULL DEFAULT 0,
  sort_order INTEGER NOT NULL DEFAULT 100,
  zh_cols INTEGER NOT NULL,
  zh_rows INTEGER NOT NULL,
  en_cols INTEGER NOT NULL DEFAULT 0,
  en_rows INTEGER NOT NULL DEFAULT 0,
  frame_count INTEGER NOT NULL DEFAULT 1,
  duration_ms INTEGER NOT NULL DEFAULT 3000,
  item_json TEXT NOT NULL,
  updated_at_utc TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_pixel_catalog_order ON pixel_catalog_items(sort_order ASC, item_id ASC);
CREATE INDEX IF NOT EXISTS idx_pixel_catalog_selected ON pixel_catalog_items(selected_for_release DESC, sort_order ASC);
CREATE INDEX IF NOT EXISTS idx_pixel_catalog_safety ON pixel_catalog_items(safety_tier ASC, sort_order ASC);

CREATE INDEX IF NOT EXISTS idx_contact_replies_contact ON contact_replies(contact_id);
CREATE INDEX IF NOT EXISTS idx_ios_wishlist_created ON ios_wishlist(created_at_utc DESC);
CREATE UNIQUE INDEX IF NOT EXISTS idx_ios_wishlist_contact_lower ON ios_wishlist(LOWER(TRIM(contact_label)));

CREATE INDEX IF NOT EXISTS idx_debug_tickets_created ON debug_tickets(created_at_utc DESC);
CREATE INDEX IF NOT EXISTS idx_contact_messages_created ON contact_messages(created_at_utc DESC);
CREATE INDEX IF NOT EXISTS idx_contact_messages_status ON contact_messages(status);
CREATE INDEX IF NOT EXISTS idx_contact_attachments_contact ON contact_attachments(contact_id);
