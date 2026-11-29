#!/bin/bash
# Création des rôles PostgreSQL d'IGS Pharma (exécuté au premier démarrage du conteneur).
#  - igs_owner : propriétaire du schéma, utilisé par Flyway pour les migrations
#  - igs_app   : rôle applicatif SANS privilège de propriétaire -> la Row Level Security s'applique
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
    DO \$\$
    BEGIN
        IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '${DB_OWNER_USER:-igs_owner}') THEN
            CREATE ROLE ${DB_OWNER_USER:-igs_owner} LOGIN PASSWORD '${DB_OWNER_PASSWORD:-igs_owner}';
        END IF;
        IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '${DB_APP_USER:-igs_app}') THEN
            CREATE ROLE ${DB_APP_USER:-igs_app} LOGIN PASSWORD '${DB_APP_PASSWORD:-igs_app}' NOSUPERUSER NOBYPASSRLS;
        END IF;
    END
    \$\$;
    GRANT ALL ON DATABASE "$POSTGRES_DB" TO ${DB_OWNER_USER:-igs_owner};
    ALTER SCHEMA public OWNER TO ${DB_OWNER_USER:-igs_owner};
    GRANT CONNECT ON DATABASE "$POSTGRES_DB" TO ${DB_APP_USER:-igs_app};
EOSQL
