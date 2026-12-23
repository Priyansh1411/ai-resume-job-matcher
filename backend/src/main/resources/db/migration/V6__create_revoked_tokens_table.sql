-- Durable logout revocation (replaces the in-memory list, which a backend
-- restart emptied). One row per logged-out JWT, keyed by the token's own
-- verified identifier - its "jti" claim, scoped by its "iss" claim - never
-- the token itself or a hash of it: only a validly signed token's claims
-- are ever looked up, and every encoding of the same token carries the
-- same jti. Purely additive; no existing table or row is touched.
CREATE TABLE revoked_tokens (
    issuer VARCHAR(100) NOT NULL COLLATE utf8mb4_bin,
    token_id VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    user_id VARCHAR(64) NOT NULL,
    -- The token's own "exp": once it passes, the JWT is rejected on its own
    -- and this row only exists until the cleanup job removes it.
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (issuer, token_id),
    INDEX idx_revoked_tokens_expires_at (expires_at)
) ENGINE=InnoDB;
