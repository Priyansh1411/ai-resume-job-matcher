-- Retention for the public demo (P0-3). An account registered while the
-- public demo mode is on (public-demo.enabled) gets expires_at: seven days
-- after registration, in UTC. From that instant it can't sign in or be used,
-- and the retention job deletes it with its resumes.
--
-- NULL means the account never expires. Every existing row gets NULL, so this
-- migration changes no row's data and makes no existing account expire:
-- existing records are never purged by this mechanism, and deciding about
-- them is the repository owner's (docs/privacy.md, "Public demo mode").
--
-- DATETIME(6) rather than TIMESTAMP: no session time zone conversion and no
-- 2038 limit. The application always writes and compares UTC values, and
-- never relies on the database clock for this column.
--
-- The index serves the retention job's "expires_at <= :now" scans. Adding a
-- nullable column and a secondary index is done in place by InnoDB, without
-- copying the table, and doesn't block reads or writes for long.
ALTER TABLE users
    ADD COLUMN expires_at DATETIME(6) NULL,
    ADD INDEX idx_users_expires_at (expires_at);
