-- Keycloak became the identity provider: it owns credentials, sign-in, self-registration and password
-- resets, so TaskFlow no longer stores password hashes, refresh tokens or reset links. Each account is
-- linked to its realm user by keycloak_id; rows that predate this migration are linked at the owner's next
-- sign-in, by verified email address.

ALTER TABLE users ADD COLUMN keycloak_id varchar(36);
ALTER TABLE users ADD CONSTRAINT uk_users_keycloak_id UNIQUE (keycloak_id);

-- "Sign out everywhere" no longer counts sessions: Keycloak's own sessions are ended, and any access token
-- it issued beforehand is refused here. Access tokens are short-lived, so the window this closes is small.
ALTER TABLE users DROP COLUMN session_version;
ALTER TABLE users ADD COLUMN sessions_revoked_at timestamptz;

ALTER TABLE users DROP COLUMN password_hash;

DROP TABLE refresh_tokens;
DROP TABLE password_reset_tokens;
