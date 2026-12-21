-- Roles become configuration (app.roles) instead of a fixed list, so the column no longer names them.
-- Existing rows keep their role: the three TaskFlow ships with are configured out of the box.
ALTER TABLE users DROP CONSTRAINT ck_users_role;
ALTER TABLE users ALTER COLUMN role TYPE varchar(40);
