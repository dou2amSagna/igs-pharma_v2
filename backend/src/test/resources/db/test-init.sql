-- Rôle applicatif non propriétaire (la RLS s'applique), comme en production.
CREATE ROLE igs_app LOGIN PASSWORD 'igs_app' NOSUPERUSER NOBYPASSRLS;
GRANT CONNECT ON DATABASE igs_test TO igs_app;
