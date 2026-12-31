-- Account deletion (DELETE /api/account) deletes a user's resumes and the
-- user in one transaction. This migration makes the database enforce the
-- same rule for any other deletion of a users row: its resumes go with it
-- (and, through the V2 and V3 cascades, their profiles and skills), instead
-- of staying behind with owner_id set to NULL, as V5's ON DELETE SET NULL did.
--
-- One ALTER statement, so the old foreign key is dropped and the new one
-- added together (MySQL DDL is not transactional). The existing index on
-- owner_id is kept and reused.
--
-- Existing rows are not changed. Resumes whose owner_id is already NULL
-- (uploaded before V5, or left behind by a users row deleted by hand under
-- V5) stay as they are: deleting them is a separate operator decision, see
-- docs/privacy.md, "Resumes without an owner".
ALTER TABLE resumes
    DROP FOREIGN KEY fk_resumes_owner,
    ADD CONSTRAINT fk_resumes_owner_cascade FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE;
