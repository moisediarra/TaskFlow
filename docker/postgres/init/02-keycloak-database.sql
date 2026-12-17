-- Runs once, when the database volume is first initialised.
-- Keycloak keeps its realms, users and sessions in its own database on the same server.
CREATE DATABASE keycloak OWNER taskflow;
